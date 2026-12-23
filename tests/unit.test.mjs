import test from "node:test";
import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { normalizeClientIp, safeParseGeminiJson } from "../server.mjs";
import {
  createAdSubtitleCache,
  extractAdFingerprints,
  findFingerprintMatchInEntries,
  indexAdtsHashes,
  parseAdtsFrames,
  sliceAdtsIntoChunks,
} from "../ad-cache.mjs";
import {
  classifyYamnetOutcome,
  computeSpeechSpanUtcMs,
  detectBroadcastAdFromText,
  extractAdtsFingerprints,
  nextModelCooldownMs,
  parseHlsMediaPlaylist,
  trimPausedBufferForBehindMs,
} from "../publisher/hls-publisher.mjs";
import { computeLogRmsEnvelope, scoreYamnetFrames } from "../publisher/yamnet/yamnet-gate.mjs";

function makeSyntheticAdtsFrames(count, { sampleRateIdx = 4, payloadLen = 40 } = {}) {
  // sampleRateIdx: 3 = 48000 Hz, 4 = 44100 Hz, 5 = 32000 Hz
  const frameLen = 7 + payloadLen;
  const out = Buffer.alloc(count * frameLen);
  for (let i = 0; i < count; i++) {
    const base = i * frameLen;
    out[base] = 0xff;
    out[base + 1] = 0xf1; // MPEG-4 ADTS, layer=00, protection_absent=1
    out[base + 2] = 0x40 | ((sampleRateIdx & 0x0f) << 2); // AAC-LC + sampleRateIdx
    out[base + 3] = 0x80 | ((frameLen >> 11) & 0x03);
    out[base + 4] = (frameLen >> 3) & 0xff;
    out[base + 5] = ((frameLen & 0x07) << 5) | 0x1f;
    out[base + 6] = 0xfc;
    for (let p = 0; p < payloadLen; p++) {
      out[base + 7 + p] = (i * 31 + (i >> 8) * 13 + p) & 0xff;
    }
  }
  return out;
}

test("safeParseGeminiJson parses valid JSON and recovers truncated responses without fallback clobbering", () => {
  assert.deepEqual(safeParseGeminiJson('{"ga":"Dia dhuit","en":"Hello"}'), {
    ga: "Dia dhuit",
    en: "Hello",
  });

  const truncated = '{"hasSpokenIrish": false, "category": "music", "ga": "Ceol';
  const recovered = safeParseGeminiJson(truncated, {
    hasSpokenIrish: true,
    category: "spoken_irish",
  });
  assert.equal(recovered.hasSpokenIrish, false);
  assert.equal(recovered.category, "music");
  assert.equal(recovered.ga, "Ceol");
});

test("normalizeClientIp strips IPv4-mapped prefix and normalizes IPv6 addresses to /64", () => {
  assert.equal(normalizeClientIp("::ffff:203.0.113.42"), "203.0.113.42");
  assert.equal(normalizeClientIp("198.51.100.7"), "198.51.100.7");
  assert.equal(normalizeClientIp("2001:db8:abcd:12::dead:beef"), "2001:0db8:abcd:0012::/64");
  assert.equal(normalizeClientIp("2001:0db8:abcd:0012:1111:2222:3333:4444"), "2001:0db8:abcd:0012::/64");
  assert.equal(normalizeClientIp("fe80::1%eth0"), "fe80:0000:0000:0000::/64");
  assert.equal(normalizeClientIp(""), "unknown");
});

test("ad-cache parses 48 kHz ADTS, slices proportionally by sample rate, matches fingerprints, and evicts LRU > 80", () => {
  // 1. 48 kHz synthetic stream (~15 seconds = 703 frames)
  const buf48k = makeSyntheticAdtsFrames(703, { sampleRateIdx: 3, payloadLen: 48 });
  const parsed = parseAdtsFrames(buf48k);
  assert.equal(parsed.sampleRate, 48000);
  assert.equal(parsed.frames.length, 703);

  const slices = sliceAdtsIntoChunks(parsed.buf, parsed.frames, parsed.sampleRate);
  assert.equal(slices.length, 2);
  // First 10s slice at 48 kHz should be ~10000ms (469 frames), NOT ~9173ms (430 frames)
  assert.ok(slices[0].endMs >= 9900 && slices[0].endMs <= 10100, `Unexpected 48kHz slice endMs: ${slices[0].endMs}`);

  // 2. Fingerprint extraction + consensus match
  const fps = extractAdFingerprints(parsed.buf, parsed.frames, parsed.sampleRate);
  assert.ok(fps.length >= 4, `Expected >= 4 fingerprints, got ${fps.length}`);
  const hashIndex = indexAdtsHashes(parsed.buf, parsed.frames, parsed.sampleRate);
  const match = findFingerprintMatchInEntries([{ cacheKey: "k1", fingerprints: fps }], hashIndex, 2);
  assert.ok(match, "Expected fingerprint consensus match");
  assert.equal(match.entry.cacheKey, "k1");
  assert.equal(match.deltaMs, 0);

  // 3. Cross-language 64-bit FNV-1a parity against Android HlsRamBufferParsingTest
  const parityBuf = makeSyntheticAdtsFrames(5, { sampleRateIdx: 4, payloadLen: 40 });
  const parityParsed = parseAdtsFrames(parityBuf);
  const parityMap = indexAdtsHashes(parityParsed.buf, parityParsed.frames, parityParsed.sampleRate);
  assert.equal(parityMap.has("e4bfddf168c3674d"), true);
  assert.equal(parityMap.has("4b30ea264f5965ed"), true);

  // 4. Atomic disk persistence, zero leftover tmp files, and LRU eviction above 80 entries
  const tmpDir = fs.mkdtempSync(path.join(os.tmpdir(), "clois-ad-lru-"));
  const cacheFile = path.join(tmpDir, "ad_cache.json");
  try {
    const cache = createAdSubtitleCache(cacheFile);
    for (let i = 0; i < 85; i++) {
      cache.upsert({
        adId: `ad-${i}`,
        tlenMs: 15000,
        durationMs: 15000,
        status: "non_irish",
        fingerprints: [[0, i.toString(16).padStart(16, "0")]],
        cues: [],
      });
    }
    assert.equal(cache.size(), 80, "Expected ad cache to evict to MAX_AD_CACHE_ENTRIES (80)");
    const files = fs.readdirSync(tmpDir);
    assert.deepEqual(files, ["ad_cache.json"], "Expected atomic write to leave no .tmp files behind");

    const reloaded = createAdSubtitleCache(cacheFile);
    assert.equal(reloaded.size(), 80);
  } finally {
    fs.rmSync(tmpDir, { recursive: true, force: true });
  }
});

test("hls-publisher playlist PDT, speech spans, ad text detection, YAMNet outcome, and backoff work accurately", () => {
  // 1. Per-segment PDT & discontinuity parsing (no double-counting across discontinuities)
  const playlist = [
    "#EXTM3U",
    "#EXT-X-VERSION:3",
    "#EXT-X-MEDIA-SEQUENCE:100",
    "#EXT-X-PROGRAM-DATE-TIME:2026-12-23T12:00:00Z",
    "#EXTINF:10.000,Advertisement",
    "ad1.aac",
    "#EXT-X-DISCONTINUITY",
    "#EXT-X-PROGRAM-DATE-TIME:2026-12-23T12:00:10Z",
    "#EXTINF:9.985,Live",
    "live1.aac",
    "#EXTINF:9.985,Live",
    "live2.aac",
  ].join("\n");
  const parsed = parseHlsMediaPlaylist(playlist, "https://cdn.example/live/playlist.m3u8");
  assert.equal(parsed.segments.length, 3);
  assert.equal(parsed.segments[0].isAdTitle, true);
  assert.equal(parsed.segments[1].isDiscontinuity, true);
  assert.equal(parsed.segments[1].startUtcMs, Date.parse("2026-12-23T12:00:10Z"));
  assert.equal(parsed.segments[2].startUtcMs, parsed.segments[1].endUtcMs);

  // 2. Publisher extractAdtsFingerprints parity with Android HlsRamBufferParsingTest
  const parityBuf = makeSyntheticAdtsFrames(5, { sampleRateIdx: 4, payloadLen: 40 });
  const pubFps = extractAdtsFingerprints(parityBuf, 4);
  const pubHashes = pubFps.map((p) => p[1]);
  assert.ok(pubHashes.includes("e4bfddf168c3674d"), `Expected e4bfddf168c3674d in ${JSON.stringify(pubHashes)}`);
  assert.ok(pubHashes.includes("4b30ea264f5965ed"), `Expected 4b30ea264f5965ed in ${JSON.stringify(pubHashes)}`);

  // 3. Speech span clamping and guardrails
  const span = computeSpeechSpanUtcMs({
    startUtcMs: 10_000,
    endUtcMs: 20_000,
    speechStartSec: 2.0,
    speechEndSec: 8.0,
    gaText: "Dia dhuit a chairde, tá fáilte romhaibh anseo ar maidin.",
  });
  assert.equal(span.speechStartUtcMs, 12_000);
  assert.equal(span.speechEndUtcMs, 18_000);

  // Too-short span (0.5s) for long text gets safely widened to minimum plausible speaking duration
  const guarded = computeSpeechSpanUtcMs({
    startUtcMs: 10_000,
    endUtcMs: 20_000,
    speechStartSec: 4.5,
    speechEndSec: 5.0,
    gaText: "Tá nuacht náisiúnta agus idirnáisiúnta againn daoibh anois ar RTÉ Raidió na Gaeltachta ó Bhaile Átha Cliath.",
  });
  assert.ok(
    guarded.speechEndUtcMs - guarded.speechStartUtcMs >= 4000,
    `Expected widened duration >= 4000ms, got ${guarded.speechEndUtcMs - guarded.speechStartUtcMs}`
  );
  assert.ok(guarded.speechStartUtcMs >= 10_000 && guarded.speechEndUtcMs <= 20_000);

  // 4. Broadcast ad text detection & YAMNet outcome classification
  assert.equal(detectBroadcastAdFromText("Tabhair cuairt ar www.example.ie le haghaidh tuilleadh eolais."), true);
  assert.equal(detectBroadcastAdFromText("Bhí aimsir bhreá againn i gConamara inniu."), false);
  assert.equal(classifyYamnetOutcome({ decision: "music" }, { hasSpokenIrish: false }), "agree_music");
  assert.equal(classifyYamnetOutcome({ decision: "music" }, { hasSpokenIrish: true }), "FALSE_MUSIC");
  assert.equal(classifyYamnetOutcome({ decision: "speech" }, { hasSpokenIrish: true }), "agree_speech");
  assert.equal(classifyYamnetOutcome({ decision: "speech" }, { hasSpokenIrish: false }), "FALSE_SPEECH");
  assert.equal(classifyYamnetOutcome({ decision: "borderline" }, { hasSpokenIrish: true }), "gemini_fallback");

  // 5. Paused buffer trimming & exponential Gemini model cooldown
  const buf = Array.from({ length: 12 }, (_, i) => ({
    seq: i,
    durSec: 10,
    endUtcMs: 1_700_000_000_000 + (i + 1) * 10_000,
  }));
  const dropped = trimPausedBufferForBehindMs(buf, 30_000);
  assert.ok(dropped > 0 && buf.length < 12, "Expected paused buffer trim when listener is near live");

  const c1 = nextModelCooldownMs("unit-test-model");
  const c2 = nextModelCooldownMs("unit-test-model");
  const c3 = nextModelCooldownMs("unit-test-model");
  assert.ok(c1 >= 15000 && c1 < 18000, `Expected first backoff ~15-18s, got ${c1}`);
  assert.ok(c2 >= 30000 && c2 < 33000, `Expected second backoff ~30-33s, got ${c2}`);
  assert.ok(c3 >= 60000 && c3 < 63000, `Expected third backoff ~60-63s, got ${c3}`);
});

test("yamnet-gate computeLogRmsEnvelope and scoreYamnetFrames classify silence, music, singing, speech, and borderline", () => {
  // 1. 1s of silence at 16 kHz -> 20 bins of 0 at 50 ms hop
  const silencePcm = new Float32Array(16000);
  const silB64 = computeLogRmsEnvelope(silencePcm, 16000, 50);
  const silBins = Buffer.from(silB64, "base64");
  assert.equal(silBins.length, 20);
  assert.equal(silBins[0], 0);
  assert.equal(silBins[19], 0);

  // 2. 1s of full-scale 440 Hz sine -> ~20 bins near 242 (-3 dBFS)
  const sinePcm = new Float32Array(16000);
  for (let i = 0; i < sinePcm.length; i++) {
    sinePcm[i] = Math.sin((2 * Math.PI * 440 * i) / 16000);
  }
  const sineBins = Buffer.from(computeLogRmsEnvelope(sinePcm, 16000, 50), "base64");
  assert.equal(sineBins.length, 20);
  assert.ok(sineBins[5] >= 235 && sineBins[5] <= 250, `Expected ~242 bin for full-scale sine, got ${sineBins[5]}`);

  // 3. scoreYamnetFrames decisions
  const names = new Array(521).fill("");
  names[0] = "Speech";
  names[24] = "Singing";
  names[132] = "Music";
  names[494] = "Silence";
  const makeScores = (numFrames, fillFn) => {
    const arr = new Float32Array(numFrames * 521);
    for (let f = 0; f < numFrames; f++) fillFn(arr, f * 521, f);
    return arr;
  };

  // Clear silence via low RMS
  const silRes = scoreYamnetFrames(makeScores(10, (a, o) => { a[o + 494] = 0.9; }), 10, names, -55, 5);
  assert.equal(silRes.decision, "music");
  assert.equal(silRes.reason, "clear_silence");
  assert.equal(silRes.category, "silence");

  // Clear music
  const musRes = scoreYamnetFrames(makeScores(10, (a, o) => { a[o + 132] = 0.85; a[o + 0] = 0.05; }), 10, names, -18, 5);
  assert.equal(musRes.decision, "music");
  assert.equal(musRes.reason, "clear_music");
  assert.equal(musRes.hasSpokenIrish, false);

  // Clear unaccompanied singing (sean-nós)
  const singRes = scoreYamnetFrames(makeScores(10, (a, o) => { a[o + 24] = 0.85; a[o + 0] = 0.40; }), 10, names, -18, 5);
  assert.equal(singRes.decision, "music");
  assert.equal(singRes.reason, "clear_singing");

  // Clear speech with includeTopClasses=false (hybrid mode optimization)
  const spRes = scoreYamnetFrames(
    makeScores(10, (a, o) => { a[o + 0] = 0.85; a[o + 132] = 0.05; }),
    10,
    names,
    -18,
    5,
    { includeTopClasses: false }
  );
  assert.equal(spRes.decision, "speech");
  assert.equal(spRes.reason, "clear_speech");
  assert.equal(spRes.hasSpokenIrish, true);
  assert.deepEqual(spRes.topClasses, []);

  // Borderline mixed speech + music -> routed to Gemini
  const mixRes = scoreYamnetFrames(makeScores(10, (a, o) => { a[o + 0] = 0.42; a[o + 132] = 0.38; }), 10, names, -18, 5);
  assert.equal(mixRes.decision, "borderline");
  assert.equal(mixRes.reason, "mixed_speech_music");
  assert.equal(mixRes.hasSpokenIrish, null);
});
