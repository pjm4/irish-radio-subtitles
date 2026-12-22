import test from "node:test";
import assert from "node:assert/strict";
import { spawn } from "node:child_process";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { createAdSubtitleCache } from "../ad-cache.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const REPO_ROOT = path.resolve(__dirname, "..");

async function startTestServer(extraEnv = {}) {
  const port = 36000 + Math.floor(Math.random() * 20000);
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
      ABAIR_KEY: "",
      GEMINI_API_KEY: "",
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
    },
  };
}

test("public server blocks path traversal, uploads, dead routes, internal files, and CSRF", async () => {
  const srv = await startTestServer();
  try {
    // 1. Security headers + CSP on /
    const homeRes = await fetch(`${srv.baseUrl}/`);
    assert.equal(homeRes.status, 200);
    assert.equal(homeRes.headers.get("x-content-type-options"), "nosniff");
    assert.equal(homeRes.headers.get("x-frame-options"), "DENY");
    assert.equal(homeRes.headers.get("referrer-policy"), "no-referrer");
    assert.ok(homeRes.headers.get("content-security-policy")?.includes("object-src 'none'"));

    // 2. Malformed URL returns 400 (not 500)
    const badUriRes = await fetch(`${srv.baseUrl}/%E0%A4%A`);
    assert.equal(badUriRes.status, 400);

    // 3. Internal state files blocked from static serving
    const jobsRes = await fetch(`${srv.baseUrl}/data/abair_jobs.json`);
    assert.equal(jobsRes.status, 404);
    const usageRes = await fetch(`${srv.baseUrl}/data/gemini_usage.json`);
    assert.equal(usageRes.status, 404);

    // 4. Removed /api/translate-segments returns 404
    const deadTrRes = await fetch(`${srv.baseUrl}/api/translate-segments`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ segments: [] }),
    });
    assert.equal(deadTrRes.status, 404);

    // 5. Removed preset routes return 404
    const presetsRes = await fetch(`${srv.baseUrl}/api/presets`);
    assert.equal(presetsRes.status, 404);

    const startRes = await fetch(`${srv.baseUrl}/api/abair/subtitles/start`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ presetId: "nuacht-naisiunta" }),
    });
    assert.equal(startRes.status, 404);

    const pollRes = await fetch(`${srv.baseUrl}/api/abair/subtitles/poll`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ jobId: "12345", fileName: "../../publisher/yamnet/package" }),
    });
    assert.equal(pollRes.status, 404);

    // 6. Public read-only server blocks /api/ads/submit
    const adSubRes = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ adId: "test", tlenMs: 10000, audioBase64: "AAAA" }),
    });
    assert.equal(adSubRes.status, 403);

    // 7. Cross-site browser POST blocked by CSRF guard when APP_SECRET is unset
    const csrfRes = await fetch(`${srv.baseUrl}/api/hls/presence/ping?cid=attacker`, {
      method: "POST",
      headers: { "Sec-Fetch-Site": "cross-site", Origin: "https://evil.example" },
    });
    assert.equal(csrfRes.status, 403);
  } finally {
    await srv.stop();
  }
});

test("APP_SECRET enforces header-only auth and invalid /api/ads/submit does not crash process", async () => {
  const secret = "test-super-secret-value-12345";
  const srv = await startTestServer({
    APP_SECRET: secret,
    ABAIR_KEY: "dummy-abair",
    GEMINI_API_KEY: "dummy-gemini",
  });
  try {
    // 1. /healthz exempt and minimal
    const hz = await fetch(`${srv.baseUrl}/healthz`);
    assert.equal(hz.status, 200);
    assert.deepEqual(await hz.json(), { ok: true });

    // 2. Missing header rejected
    const noAuth = await fetch(`${srv.baseUrl}/api/config`);
    assert.equal(noAuth.status, 401);

    // 3. Query param ?secret= rejected (header-only auth)
    const queryAuth = await fetch(`${srv.baseUrl}/api/config?secret=${encodeURIComponent(secret)}`);
    assert.equal(queryAuth.status, 401);

    // 4. Valid X-App-Secret accepted
    const okAuth = await fetch(`${srv.baseUrl}/api/config`, {
      headers: { "X-App-Secret": secret },
    });
    assert.equal(okAuth.status, 200);

    // 5. Invalid / short /api/ads/submit returns error WITHOUT crashing Node 22 via unhandled rejection
    const badAd = await fetch(`${srv.baseUrl}/api/ads/submit`, {
      method: "POST",
      headers: {
        "Content-Type": "application/json",
        "X-App-Secret": secret,
      },
      body: JSON.stringify({
        adId: "short-test",
        tlenMs: 1000,
        audioBase64: Buffer.from("not-valid-aac").toString("base64"),
      }),
    });
    assert.equal(badAd.status, 400);

    // Verify server is still alive after rejection
    const hzAfter = await fetch(`${srv.baseUrl}/healthz`);
    assert.equal(hzAfter.status, 200);
    assert.equal(srv.child.exitCode, null);
  } finally {
    await srv.stop();
  }
});

test("ad-cache caps alias adIds per entry", () => {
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
  } finally {
    try { fs.unlinkSync(tmpFile); } catch {}
  }
});
