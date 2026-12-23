import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createAdSubtitleCache, parseAdtsFrames } from "../ad-cache.mjs";
import {
  createTritonAdTracker,
  encodeR2UriPath,
  parseHlsAacSegment,
} from "../publisher/hls-publisher.mjs";
import presenceWorker from "../cloudflare-worker/presence-worker.js";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, "..");

async function startTestServer(extraEnv = {}) {
  const port = 36000 + Math.floor(Math.random() * 20000);
  const tmpUsage = path.join(os.tmpdir(), `clois-gemini-usage-${port}-${Date.now()}.json`);
  const tmpAdCache = path.join(os.tmpdir(), `clois-ad-cache-${port}-${Date.now()}.json`);
  const tmpWordCache = path.join(os.tmpdir(), `clois-word-cache-${port}-${Date.now()}.json`);
  const child = spawn(process.execPath, [path.join(REPO_ROOT, "server.mjs")], {
    cwd: REPO_ROOT,
    env: {
      ...process.env,
      PORT: String(port),
      HOST: "127.0.0.1",
      NODE_ENV: "production",
      ALLOW_PUBLIC_TRANSCRIBE: "false",
      PUBLIC_HLS_FEED: "false",
      APP_SECRET: "",
      ADMIN_KEY: "",
      INTERNAL_PUBLISHER_TOKEN: "",
      ABAIR_KEY: "",
      GEMINI_API_KEY: "",
      GEMINI_USAGE_PATH: tmpUsage,
      AD_CACHE_PATH: tmpAdCache,
      WORD_CACHE_PATH: tmpWordCache,
      ...extraEnv,
    },
    stdio: ["ignore", "pipe", "pipe"],
  });

  const baseUrl = `http://127.0.0.1:${port}`;
  let stderr = "";
  child.stderr.on("data", (d) => {
    stderr += d.toString();
  });

  const deadline = Date.now() + 8000;
  while (Date.now() < deadline) {
    if (child.exitCode !== null) {
      throw new Error(`server.mjs exited early (${child.exitCode}): ${stderr}`);
    }
    try {
      const r = await fetch(`${baseUrl}/healthz`);
      if (r.ok) break;
    } catch {}
    await new Promise((r) => setTimeout(r, 100));
  }

  return {
    baseUrl,
    child,
    async stop() {
      if (child.exitCode === null) {
        child.kill("SIGTERM");
        await new Promise((resolve) => {
          const t = setTimeout(() => {
            try { child.kill("SIGKILL"); } catch {}
            resolve();
          }, 3000);
          child.once("exit", () => {
            clearTimeout(t);
            resolve();
          });
        });
      }
      for (const f of [tmpUsage, tmpAdCache, tmpWordCache]) {
        try { fs.unlinkSync(f); } catch {}
      }
    },
  };
}

test("public server blocks path traversal, case-bypass data leaks, dead routes, Live DVR in prod, and CSRF", async () => {
  const srv = await startTestServer();
  try {
    // 1. Security headers + strict script-src CSP on /, plus extracted CSS/JS assets
    const homeRes = await fetch(`${srv.baseUrl}/`);
    assert.equal(homeRes.status, 200);
    assert.equal(homeRes.headers.get("x-content-type-options"), "nosniff");
    assert.equal(homeRes.headers.get("x-frame-options"), "DENY");
    assert.equal(homeRes.headers.get("referrer-policy"), "no-referrer");
    const csp = homeRes.headers.get("content-security-policy") || "";
    assert.ok(csp.includes("object-src 'none'"));
    assert.ok(csp.includes("script-src 'self';"), `Expected strict script-src 'self', got: ${csp}`);
    assert.equal((await fetch(`${srv.baseUrl}/styles.css`)).status, 200);
    assert.equal((await fetch(`${srv.baseUrl}/app.js`)).status, 200);

    // 2. Malformed URL & null-byte path return 400 (not 500)
    assert.equal((await fetch(`${srv.baseUrl}/%E0%A4%A`)).status, 400);
    assert.equal((await fetch(`${srv.baseUrl}/index.html%00.txt`)).status, 400);

    // 3. Path traversal & static non-GET methods blocked
    assert.equal((await fetch(`${srv.baseUrl}/%2e%2e/server.mjs`)).status, 404);
    assert.equal((await fetch(`${srv.baseUrl}/..%5c.env`)).status, 404);
    assert.equal((await fetch(`${srv.baseUrl}/index.html`, { method: "POST" })).status, 405);

    // 4. Internal state files (including case variants and temp files) blocked by strict allowlist
    for (const badPath of [
      "/data/abair_jobs.json",
      "/data/gemini_usage.json",
      "/data/GEMINI_USAGE.JSON",
      "/DATA/word_translations_cache.json",
      "/data/ad_subtitles_cache.json",
      "/data/live_hls_subtitles.json.tmp.1234",
      "/data/live_hls_subtitles.json.tmp.1234.abc",
    ]) {
      assert.equal((await fetch(`${srv.baseUrl}${badPath}`)).status, 404, `Expected 404 for ${badPath}`);
    }

    // 5. Removed routes & production-disabled Live DVR return 404
    for (const [method, p] of [
      ["POST", "/api/translate-segments"],
      ["GET", "/api/presets"],
      ["POST", "/api/abair/subtitles/start"],
      ["POST", "/api/abair/subtitles/poll"],
      ["POST", "/api/live/start"],
      ["GET", "/api/live/poll"],
      ["GET", "/api/live/stream.mp3"],
    ]) {
      const r = await fetch(`${srv.baseUrl}${p}`, {
        method,
        headers: method === "POST" ? { "Content-Type": "application/json" } : {},
        body: method === "POST" ? "{}" : undefined,
      });
      assert.equal(r.status, 404, `Expected 404 for ${method} ${p}`);
    }

    // 6. Public server blocks /api/ads/submit
    const adSubRes = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ adId: "test", tlenMs: 10000, audioBase64: "AAAA" }),
    });
    assert.equal(adSubRes.status, 403);

    // 7. Cross-site browser POST (including Origin: null) blocked by CSRF guard when APP_SECRET is unset
    const csrfRes = await fetch(`${srv.baseUrl}/api/hls/presence/ping?cid=attacker`, {
      method: "POST",
      headers: { "Sec-Fetch-Site": "cross-site", Origin: "https://evil.example" },
    });
    assert.equal(csrfRes.status, 403);

    const nullOriginCsrf = await fetch(`${srv.baseUrl}/api/hls/presence/ping?cid=attacker`, {
      method: "POST",
      headers: { Origin: "null" },
    });
    assert.equal(nullOriginCsrf.status, 403);

    // 8. Presence ping requires explicit cid
    const noCidPing = await fetch(`${srv.baseUrl}/api/hls/presence/ping`, { method: "POST" });
    assert.equal(noCidPing.status, 400);

    // 9. JSON endpoints enforce Content-Type: application/json
    const badCt = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "text/plain" },
      body: JSON.stringify({ word: "Dia" }),
    });
    assert.equal(badCt.status, 415);

    // 10. /api/translate-word rejects oversized (>4 KB) payload and invalid non-letter word
    const hugeWord = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ word: "a".repeat(6000) }),
    });
    assert.equal(hugeWord.status, 413);
  } finally {
    await srv.stop();
  }
});

test("APP_SECRET, PUBLIC_HLS_FEED scoping, and internal/admin /api/ads/submit authorization", async () => {
  const secret = "test-super-secret-value-12345";
  const internalToken = "test-internal-pub-token-67890";
  const srv = await startTestServer({
    APP_SECRET: secret,
    INTERNAL_PUBLISHER_TOKEN: internalToken,
    PUBLIC_HLS_FEED: "true",
    ABAIR_KEY: "dummy-abair",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    // 1. /healthz exempt and minimal
    const hz = await fetch(`${srv.baseUrl}/healthz`);
    assert.equal(hz.status, 200);
    assert.deepEqual(await hz.json(), { ok: true });

    // 2. PUBLIC_HLS_FEED=true allows GET /data/live_hls_subtitles.json only (not /api/config or sibling /data/*)
    assert.equal((await fetch(`${srv.baseUrl}/data/live_hls_subtitles.json`)).status, 200);
    assert.equal((await fetch(`${srv.baseUrl}/api/config`)).status, 401);
    assert.equal((await fetch(`${srv.baseUrl}/data/gemini_usage.json`)).status, 401);

    // 3. Query param ?secret= rejected (header-only auth)
    assert.equal((await fetch(`${srv.baseUrl}/api/config?secret=${encodeURIComponent(secret)}`)).status, 401);

    // 4. Valid X-App-Secret accepted on /api/config
    const okAuth = await fetch(`${srv.baseUrl}/api/config`, {
      headers: { "X-App-Secret": secret },
    });
    assert.equal(okAuth.status, 200);
    const cfg = await okAuth.json();
    assert.equal(cfg.enableLiveDvr, false);
    assert.equal(cfg.allowPublicTranscribe, false);

    // 5. APP_SECRET alone does NOT bypass ALLOW_PUBLIC_TRANSCRIBE=false on /api/ads/submit
    const blockedAd = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-App-Secret": secret },
      body: JSON.stringify({
        adId: "short-test",
        tlenMs: 1000,
        audioBase64: Buffer.from("not-valid-aac").toString("base64"),
      }),
    });
    assert.equal(blockedAd.status, 403);

    // 6. Loopback internal publisher token authorizes /api/ads/submit; invalid audio returns 400 without crashing
    const badAd = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-App-Secret": secret,
        "X-Internal-Token": internalToken,
      },
      body: JSON.stringify({
        adId: "short-test",
        tlenMs: 1000,
        audioBase64: Buffer.from("not-valid-aac").toString("base64"),
      }),
    });
    assert.equal(badAd.status, 400);

    // 7. /api/translate-word rejects non-letter word with 400 before hitting Gemini
    const badWord = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "application/json", "X-App-Secret": secret },
      body: JSON.stringify({ word: "!!! --- 123" }),
    });
    assert.equal(badWord.status, 400);

    // Verify server is still alive
    assert.equal((await fetch(`${srv.baseUrl}/healthz`)).status, 200);
    assert.equal(srv.child.exitCode, null);
  } finally {
    await srv.stop();
  }
});

test("TRUST_PROXY behind non-Fly proxy ignores spoofed Fly-Client-IP headers for rate limiting", async () => {
  const srv = await startTestServer({
    TRUST_PROXY: "true",
    TRUST_FLY_PROXY: "false",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    let hit429 = false;
    // /api/gemini/usage limit is 30 req/min/IP; rotating Fly-Client-IP must NOT bypass it
    for (let i = 0; i < 35; i++) {
      const r = await fetch(`${srv.baseUrl}/api/gemini/usage`, {
        headers: { "Fly-Client-IP": `203.0.113.${i + 1}` },
      });
      if (r.status === 429) {
        hit429 = true;
        break;
      }
    }
    assert.equal(hit429, true, "Expected rate limiter to trigger 429 despite rotating Fly-Client-IP");
  } finally {
    await srv.stop();
  }
});

test("ad-cache caps alias adIds, caps lookupCandidates, and parseAdtsFrames rejects MP3 & 96kHz ADTS", () => {
  const tmpFile = path.join(os.tmpdir(), `clois-ad-cache-test-${Date.now()}.json`);
  try {
    const cache = createAdSubtitleCache(tmpFile);
    const entry = cache.upsert({
      adId: "ad-0",
      tlenMs: 20000,
      durationMs: 20000,
      status: "non_irish",
      fingerprints: [[0, "0000000000000001"], [1000, "0000000000000002"]],
      cues: [],
    });
    for (let i = 1; i <= 25; i++) {
      cache.recordHit(entry.cacheKey, `ad-${i}`);
    }
    const candidates = cache.lookupCandidates({ adId: "ad-25", tlenMs: 20000 });
    assert.equal(candidates.length, 1);
    assert.ok(candidates[0].adIds.length <= 12, `Expected <= 12 adIds, got ${candidates[0].adIds.length}`);

    // Insert 30 entries with the same adId to verify lookupCandidates stays capped at <= 20
    for (let i = 0; i < 30; i++) {
      cache.upsert({
        adId: "shared-ad",
        tlenMs: 20000,
        durationMs: 20000,
        status: "non_irish",
        fingerprints: [[i * 100, `00000000000000${String(i).padStart(2, "0")}`]],
        cues: [],
      });
    }
    const many = cache.lookupCandidates({ adId: "shared-ad", tlenMs: 20000 });
    assert.ok(many.length <= 20, `Expected <= 20 candidates, got ${many.length}`);

    // MP3 frame sync (0xFF 0xFB, layer=01) must NOT parse as ADTS
    const fakeMp3 = Buffer.alloc(200, 0x00);
    fakeMp3[0] = 0xff;
    fakeMp3[1] = 0xfb;
    fakeMp3[2] = 0x50;
    fakeMp3[3] = 0x00;
    fakeMp3[4] = 0x04;
    fakeMp3[5] = 0x00;
    assert.equal(parseAdtsFrames(fakeMp3).frames.length, 0);

    // 96 kHz ADTS frame (srIdx=0 -> byte2 bits 5..2 = 0000) must be rejected (non-broadcast rate)
    const fake96k = Buffer.alloc(64, 0x11);
    fake96k[0] = 0xff;
    fake96k[1] = 0xf1; // MPEG-4 ADTS, layer=00, protection_absent=1
    fake96k[2] = 0x40; // profile=LC, srIdx=0 (96000 Hz)
    fake96k[3] = 0x80;
    fake96k[4] = 0x04; // frameLen = 32
    fake96k[5] = 0x1f;
    fake96k[6] = 0xfc;
    assert.equal(parseAdtsFrames(fake96k).frames.length, 0);
  } finally {
    try { fs.unlinkSync(tmpFile); } catch {}
  }
});

test("cloudflare presence-worker fails closed without APP_SECRET and throttles stop KV writes", async () => {
  const store = new Map();
  let writes = 0;
  const mockKv = {
    async get(k) { return store.get(k) ?? null; },
    async put(k, v) { writes++; store.set(k, v); },
    async delete(k) { writes++; store.delete(k); },
  };

  // 1. Missing APP_SECRET fails closed with 503
  const unconfigured = await presenceWorker.fetch(
    new Request("https://presence.example/ping", { method: "POST" }),
    { PRESENCE_KV: mockKv }
  );
  assert.equal(unconfigured.status, 503);

  // 2. Wrong secret rejected with 401
  const badAuth = await presenceWorker.fetch(
    new Request("https://presence.example/ping", {
      method: "POST",
      headers: { "X-App-Secret": "wrong" },
    }),
    { PRESENCE_KV: mockKv, APP_SECRET: "real-secret" }
  );
  assert.equal(badAuth.status, 401);

  // 3. Alternating ping and immediate stop=1 must NOT burn extra KV delete writes
  const env = { PRESENCE_KV: mockKv, APP_SECRET: "real-secret" };
  for (let i = 0; i < 5; i++) {
    const p = await presenceWorker.fetch(
      new Request("https://presence.example/ping", { method: "POST", headers: { "X-App-Secret": "real-secret" } }),
      env
    );
    assert.equal(p.status, 200);
    const s = await presenceWorker.fetch(
      new Request("https://presence.example/ping?stop=1", { method: "POST", headers: { "X-App-Secret": "real-secret" } }),
      env
    );
    assert.equal(s.status, 200);
  }
  assert.equal(writes, 1, `Expected 1 throttled KV write across 5 rapid ping/stop pairs, got ${writes}`);
});

test("publisher helpers encode R2 URIs, strip stacked ID3 tags, and track 90s ads + discontinuities", () => {
  // 1. RFC 3986 SigV4 URI path encoding
  assert.equal(
    encodeR2UriPath("my-bucket", "live/sub titles+v1!/(test).json"),
    "/my-bucket/live/sub%20titles%2Bv1%21/%28test%29.json"
  );

  // 2. Stacked ID3v2 headers stripped cleanly
  const makeId3 = (bodyLen) => {
    const b = Buffer.alloc(10 + bodyLen, 0x20);
    b.write("ID3", 0, "ascii");
    b[3] = 4;
    b[6] = (bodyLen >> 21) & 0x7f;
    b[7] = (bodyLen >> 14) & 0x7f;
    b[8] = (bodyLen >> 7) & 0x7f;
    b[9] = bodyLen & 0x7f;
    return b;
  };
  const payload = Buffer.from([0xff, 0xf1, 0x50, 0x80, 0x01, 0x1f, 0xfc]);
  const stacked = Buffer.concat([makeId3(8), makeId3(6), payload]);
  const parsed = parseHlsAacSegment(stacked);
  assert.equal(parsed.id3Bytes, 34);
  assert.deepEqual(parsed.audioBytes, payload);

  // 3. Triton ad tracker supports >60s ads (up to 90s) and resets ID-less ad on discontinuity
  const tracker = createTritonAdTracker();
  assert.equal(
    tracker.isSegmentActiveAd({
      isAdTitle: true,
      parsed: { isAd: true, cueId: "long-ad", adId: "", privMs: 0, tlenMs: 75000 },
      durSec: 10,
    }),
    true
  );
  assert.equal(
    tracker.isSegmentActiveAd({
      isAdTitle: true,
      parsed: { isAd: true, cueId: "long-ad", adId: "", privMs: 65000, tlenMs: 75000 },
      durSec: 10,
    }),
    true
  );
  assert.equal(
    tracker.isSegmentActiveAd({
      isAdTitle: true,
      parsed: { isAd: true, cueId: "long-ad", adId: "", privMs: 75000, tlenMs: 75000 },
      durSec: 10,
    }),
    false
  );

  // ID-less ad resets cleanly across #EXT-X-DISCONTINUITY
  assert.equal(
    tracker.isSegmentActiveAd({
      isAdTitle: true,
      parsed: { isAd: true, cueId: "", adId: "", privMs: 100000, tlenMs: 20000 },
      durSec: 10,
    }),
    true
  );
  assert.equal(
    tracker.isSegmentActiveAd({
      isAdTitle: true,
      parsed: { isAd: true, cueId: "", adId: "", privMs: 119000, tlenMs: 20000 },
      durSec: 10,
      isDiscontinuity: true,
    }),
    true
  );
});

test("hls-publisher stays alive while idle and exits promptly on SIGTERM", async () => {
  const port = 58000 + Math.floor(Math.random() * 4000);
  const child = spawn(process.execPath, [path.join(REPO_ROOT, "publisher", "hls-publisher.mjs")], {
    cwd: REPO_ROOT,
    env: {
      ...process.env,
      ABAIR_KEY: "dummy-abair",
      GEMINI_API_KEY: "dummy-gemini",
      PRESENCE_URL: `http://127.0.0.1:${port}/status`,
      YAMNET_MODE: "off",
    },
    stdio: ["ignore", "pipe", "pipe"],
  });
  await new Promise((r) => setTimeout(r, 600));
  assert.equal(child.exitCode, null, "Expected publisher to stay running while idle");
  const exitPromise = new Promise((resolve) => {
    const t = setTimeout(() => {
      try { child.kill("SIGKILL"); } catch {}
      resolve("TIMEOUT");
    }, 3000);
    child.once("exit", (exitCode, sig) => {
      clearTimeout(t);
      resolve({ exitCode, sig });
    });
  });
  const t0 = Date.now();
  child.kill("SIGTERM");
  const result = await exitPromise;
  const elapsed = Date.now() - t0;
  assert.notEqual(result, "TIMEOUT", "Expected publisher to exit cleanly on SIGTERM within 3s");
  assert.ok(elapsed < 2000, `Expected graceful exit < 2000ms, took ${elapsed}ms`);
});

test("ADMIN_KEY authorizes /api/ads/submit and public /api/ads/lookup cannot mutate cached aliases", async () => {
  const adminKey = "admin-super-key-999";
  const tmpAdCache = path.join(os.tmpdir(), `clois-ad-admin-test-${Date.now()}.json`);
  const seed = createAdSubtitleCache(tmpAdCache);
  const seeded = seed.upsert({
    adId: "orig-ad",
    tlenMs: 15000,
    durationMs: 15000,
    status: "irish",
    fingerprints: [[0, "00000000000000aa"], [1000, "00000000000000bb"]],
    cues: [{ id: 1, startMs: 0, endMs: 5000, ga: "Dia dhuit", en: "Hello" }],
  });
  seed.flush();

  const srv = await startTestServer({
    ADMIN_KEY: adminKey,
    AD_CACHE_PATH: tmpAdCache,
    ABAIR_KEY: "dummy-abair",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    // 1. Public lookup with hitCacheKey must NOT attach an attacker-controlled alias adId
    const pubLookup = await fetch(`${srv.baseUrl}/api/ads/lookup`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({
        adId: "spoofed-alias-id",
        tlenMs: 15000,
        hitCacheKey: seeded.cacheKey,
      }),
    });
    assert.equal(pubLookup.status, 200);
    const pubData = await pubLookup.json();
    const matched = pubData.candidates.find((c) => c.cacheKey === seeded.cacheKey);
    assert.ok(matched, "Expected seeded ad entry in lookup candidates");
    assert.ok(
      !matched.adIds.includes("spoofed-alias-id"),
      "Public /api/ads/lookup must not mutate adIds via hitCacheKey"
    );

    // 2. X-Admin-Key authorizes /api/ads/submit even when ALLOW_PUBLIC_TRANSCRIBE=false (400 on bad audio, not 403)
    const adminSubmit = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-Admin-Key": adminKey,
      },
      body: JSON.stringify({
        adId: "admin-test",
        tlenMs: 10000,
        audioBase64: Buffer.from("invalid-aac").toString("base64"),
      }),
    });
    assert.equal(adminSubmit.status, 400);
  } finally {
    await srv.stop();
    try { fs.unlinkSync(tmpAdCache); } catch {}
  }
});

test("hard daily Gemini budget caps fail closed with 429 and /api/translate-word rejects bad JSON and long words", async () => {
  const tmpUsage = path.join(os.tmpdir(), `clois-budget-cap-${Date.now()}.json`);
  const today = new Date().toISOString().slice(0, 10);
  fs.writeFileSync(
    tmpUsage,
    JSON.stringify({
      date: today,
      requestsToday: 5,
      wordRequestsToday: 1,
      adRequestsToday: 0,
      promptTokens: 500,
      outputTokens: 100,
      totalTokens: 600,
    }),
    "utf8"
  );

  const srv = await startTestServer({
    GEMINI_API_KEY: "dummy-gemini",
    GEMINI_USAGE_PATH: tmpUsage,
    WORD_TRANSLATE_DAILY_MAX_CALLS: "1",
    GEMINI_DAILY_MAX_CALLS: "100",
  });
  try {
    // 1. Blank word rejected with 400 before Gemini budget check
    const blankWord = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ word: "   " }),
    });
    assert.equal(blankWord.status, 400);

    // 2. Malformed JSON rejected with 400
    const badJson = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: "{not-valid-json",
    });
    assert.equal(badJson.status, 400);

    // 3. Valid word hits persistent daily word-lookup cap and fails closed with 429 (0 outbound calls)
    const capped = await fetch(`${srv.baseUrl}/api/translate-word`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ word: "Gaeilge", contextGa: "Tá Gaeilge álainn." }),
    });
    assert.equal(capped.status, 429);
  } finally {
    await srv.stop();
    try { fs.unlinkSync(tmpUsage); } catch {}
  }
});

test("TRUST_CLOUDFLARE prioritizes CF-Connecting-IP and normalizes IPv6 /64 prefixes against rate-limit rotation", async () => {
  const srv = await startTestServer({
    TRUST_PROXY: "true",
    TRUST_CLOUDFLARE: "true",
    TRUST_FLY_PROXY: "true",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    let hit429 = false;
    // Rotate IPv6 interface IDs inside the same /64 and rotate Fly-Client-IP; must still hit 429
    for (let i = 1; i <= 35; i++) {
      const r = await fetch(`${srv.baseUrl}/api/gemini/usage`, {
        headers: {
          "CF-Connecting-IP": `2001:db8:aaaa:bbbb::${i.toString(16)}`,
          "Fly-Client-IP": `198.51.100.${i}`,
        },
      });
      if (r.status === 429) {
        hit429 = true;
        break;
      }
    }
    assert.equal(hit429, true, "Expected IPv6 /64 normalization on CF-Connecting-IP to trigger 429");
  } finally {
    await srv.stop();
  }
});

test("ENABLE_LIVE_DVR=true enforces auth on /api/live/start and prevents /api/live/poll from registering unknown viewers", async () => {
  const srv = await startTestServer({
    ENABLE_LIVE_DVR: "true",
    ALLOW_PUBLIC_TRANSCRIBE: "false",
    ABAIR_KEY: "dummy-abair",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    // 1. /api/live/start still blocked when ALLOW_PUBLIC_TRANSCRIBE=false
    const startBlocked = await fetch(`${srv.baseUrl}/api/live/start`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ cid: "viewer-1" }),
    });
    assert.equal(startBlocked.status, 403);

    // 2. /api/live/poll with unknown cid must NOT register a viewer
    const pollRes = await fetch(`${srv.baseUrl}/api/live/poll?cid=unknown-viewer-${"x".repeat(200)}`);
    assert.equal(pollRes.status, 200);
    const pollJson = await pollRes.json();
    assert.equal(pollJson.active, false);
    assert.equal(pollJson.viewerCount, 0);
  } finally {
    await srv.stop();
  }
});
