import test from "node:test";
import assert from "node:assert/strict";
import crypto from "node:crypto";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { buildGuardedAdCues, normalizeClientIp, safeParseGeminiJson, sanitizeAbairStatus } from "../server.mjs";
import {
  createAdSubtitleCache,
  extractAdFingerprints,
  findFingerprintMatchInEntries,
  indexAdtsHashes,
  parseAdtsFrames,
  sliceAdtsIntoChunks,
} from "../ad-cache.mjs";
import {
  buildTranslationPrompt,
  classifyYamnetOutcome,
  computeSpeechSpanUtcMs,
  detectBroadcastAdFromText,
  extractAdtsFingerprints,
  formatUtterancesForTranslation,
  nextModelCooldownMs,
  normalizeAbairSubtitlesTranscript,
  parseHlsMediaPlaylist,
  selectTranslationContext,
  trimPausedBufferForBehindMs,
  validatePrevEnRevision,
} from "../publisher/hls-publisher.mjs";
import {
  SLICER_DEFAULTS,
  createPauseSegmentSlicer,
  findOptimalPauseCut,
  sliceAdtsBufferAtMs,
} from "../publisher/segment-slicer.mjs";
import { alignSegmentWords, estimateIrishWordWeight } from "../publisher/word-align.mjs";
import { computeLogRmsEnvelope, computeVocalBandEnvelope, scoreYamnetFrames } from "../publisher/yamnet/yamnet-gate.mjs";
import siteWorker from "../cloudflare-worker/site-worker.js";
import {
  buildTrackReleasePayload,
  createPlayApiClient,
  createServiceAccountJwt,
  fetchAccessToken,
  parseCliArgs,
  parsePropertiesFile,
  parseReleaseNoteEntries,
  resolveConfig,
  validateListingFields,
} from "../android/scripts/play-release.mjs";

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

test("sanitizeAbairStatus preserves ABAIR v4 quota fields and strips sensitive key metadata", () => {
  const out = sanitizeAbairStatus({
    key: { tier: "basic", status: "active", description: "secret-label", expires_at: "2027-01-01" },
    quota: { daily_cap: 100000, tokens_spent_today: 49881, tokens_left: 50119, seconds_until_reset: 13204 },
    tier: "basic",
    status: "active",
    tokens_spent_today: 49881,
    daily_cap: 100000,
    tokens_left: 50119,
    seconds_until_reset: 13204,
    description: "abair-key-1",
    expires_at: "2027-11-27T01:20:38Z",
  });
  assert.deepEqual(out, {
    tier: "basic",
    status: "active",
    tokens_spent_today: 49881,
    daily_cap: 100000,
    tokens_left: 50119,
    seconds_until_reset: 13204,
  });
  assert.equal("description" in out, false);
  assert.equal("key" in out, false);
});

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

test("buildGuardedAdCues prevents premature Gemini speechEndSec cutoff on dense closing cues while keeping real trailing music trims", () => {
  // Dense 40s RSA closing cue where Gemini stopped at a 0.7s mid-ad pause (36.6s) before the final tagline
  const rsaCues = buildGuardedAdCues(
    [
      { id: 1, startMs: 0, endMs: 10008, ga: "An bhfuil tú ag foghlaim na tiomána?", en: "Are you learning to drive?", notes: [] },
      {
        id: 2,
        startMs: 30023,
        endMs: 39938,
        ga: "Ach amháin má tá ceadúnas iomlán bailí tiomána agat. Tuilleadh eolais ag RSA ponc i.e. Teachtaireacht ón Údarás um Shábháilteacht ar Bhóithre.",
        en: "Unless you have a full valid driving license.",
        notes: ["ach amháin = except / unless"],
      },
    ],
    { overallStartMs: 0, overallEndMs: 36600 }
  );
  assert.equal(rsaCues[1].speechStartMs, 30023);
  assert.equal(rsaCues[1].speechEndMs, 39938);

  // Genuine trailing silence/jingle on a 25s ad inside a 30s block stays trimmed at 24.5s
  const saorviewCues = buildGuardedAdCues(
    [
      {
        id: 1,
        startMs: 20016,
        endMs: 29954,
        ga: "Ach uair amháin chun an seirbhís seo a fháil beidh ceadúnas teilifíse agus aeróg ag teastáil.",
        en: "But once to get this service a TV license and aerial will be needed.",
        notes: [],
      },
    ],
    { overallStartMs: 0, overallEndMs: 24500 }
  );
  assert.equal(saorviewCues[0].speechStartMs, 20016);
  assert.equal(saorviewCues[0].speechEndMs, 24500);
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

test("computeVocalBandEnvelope attenuates bass rumble and passes speech formants at 25ms hop", () => {
  const sr = 16000;
  const bassPcm = new Float32Array(sr);
  const vocalPcm = new Float32Array(sr);
  for (let i = 0; i < sr; i++) {
    bassPcm[i] = 0.5 * Math.sin((2 * Math.PI * 80 * i) / sr);
    vocalPcm[i] = 0.5 * Math.sin((2 * Math.PI * 1000 * i) / sr);
  }
  const bassEnv = computeVocalBandEnvelope(bassPcm, sr, 25);
  const vocalEnv = computeVocalBandEnvelope(vocalPcm, sr, 25);
  assert.equal(bassEnv.hopMs, 25);
  assert.equal(bassEnv.db.length, 40);
  assert.equal(vocalEnv.db.length, 40);
  // 1000 Hz vocal signal should stay at least 15 dB hotter than 80 Hz bass rumble
  assert.ok(
    vocalEnv.db[20] - bassEnv.db[20] >= 15,
    `Expected >=15 dB vocal/bass separation, got vocal=${vocalEnv.db[20]} bass=${bassEnv.db[20]}`
  );
});

test("word-align uses Irish syllables, ABAIR /subtitles utterances, pause-to-punctuation DP, and active-speech warping", () => {
  // 1. Irish syllable weighting reduces digraph/lenition inflation vs multi-syllable/currency words
  assert.ok(estimateIrishWordWeight("chomh") < estimateIrishWordWeight("Gaeltachta"));
  assert.ok(estimateIrishWordWeight("beidh") < estimateIrishWordWeight("deontas"));
  assert.ok(estimateIrishWordWeight("fhéin") < 1.6);
  assert.ok(estimateIrishWordWeight("€8,000") >= 4.5);
  assert.ok(estimateIrishWordWeight("RTÉ") >= 3.0);

  // 2. normalizeAbairSubtitlesTranscript sorts, clamps, and joins utterances
  const norm = normalizeAbairSubtitlesTranscript(
    [
      { startTimeSeconds: 5.0, endTimeSeconds: 10.4, text: "Bhfuil sibh réidh?", speaker: "SPEAKER_01" },
      { startTimeSeconds: 0.03, endTimeSeconds: 3.4, text: "Dia dhuit a chairde.", speaker: "SPEAKER_00" },
      { startTimeSeconds: 4.0, endTimeSeconds: 4.2, text: "   ", speaker: "SPEAKER_00" },
    ],
    10.0
  );
  assert.equal(norm.utterances.length, 2);
  assert.equal(norm.utterances[0].startSec, 0.03);
  assert.equal(norm.utterances[1].endSec, 10.0);
  assert.equal(norm.text, "Dia dhuit a chairde. Bhfuil sibh réidh?");

  // 3. Multi-utterance alignment preserves exact inter-utterance gap (3.4s -> 5.0s) and speaker turns
  const multi = alignSegmentWords({
    startUtcMs: 100_000,
    endUtcMs: 110_000,
    utterances: norm.utterances,
  });
  const tokensMulti = multi.ga.split(/\s+/);
  assert.equal(multi.wt.length, tokensMulti.length * 2);
  // Word #3 ("chairde.") ends at <= 3400ms; word #4 ("Bhfuil") starts at >= 5000ms
  assert.ok(multi.wt[3 * 2 + 1] <= 3450, `Expected utterance 0 end <= 3450ms, got ${multi.wt[7]}`);
  assert.ok(multi.wt[4 * 2] >= 4950, `Expected utterance 1 start >= 4950ms, got ${multi.wt[8]}`);
  assert.deepEqual(multi.st, [[0, 0], [4, 1]]);

  // Same speaker across consecutive utterances merges into a single turn (st stays empty)
  const monoSpeaker = alignSegmentWords({
    startUtcMs: 100_000,
    endUtcMs: 110_000,
    utterances: [
      { startSec: 0.1, endSec: 4.0, text: "Dia dhuit a chairde.", speaker: "SPEAKER_00" },
      { startSec: 4.6, endSec: 9.2, text: "Tá fáilte romhaibh.", speaker: "SPEAKER_00" },
    ],
  });
  assert.deepEqual(monoSpeaker.st, []);

  // Multi-speaker translation prompt preserves em-dash turn lines and merges adjacent same-speaker lines
  const trMulti = formatUtterancesForTranslation("ignored", [
    { text: "An bhfuil stiúideo agat?", speaker: "SPEAKER_00" },
    { text: "Tá cinnte.", speaker: "SPEAKER_01" },
    { text: "Bím ag obair ann.", speaker: "SPEAKER_01" },
    { text: "Iontach ar fad.", speaker: "SPEAKER_00" },
  ]);
  assert.equal(trMulti.hasMultiSpeaker, true);
  assert.equal(
    trMulti.text,
    "— An bhfuil stiúideo agat?\n— Tá cinnte. Bím ag obair ann.\n— Iontach ar fad."
  );

  // 4. Pause-to-punctuation DP snapping inside a single 10s utterance with a 600ms silence at 6.0s-6.6s
  // 400 bins @ 25ms = 10,000ms
  const dbWithPause = new Float32Array(400).fill(-14);
  for (let b = 240; b < 264; b++) dbWithPause[b] = -52; // 6000ms..6600ms acoustic pause
  const snapped = alignSegmentWords({
    startUtcMs: 200_000,
    endUtcMs: 210_000,
    gaText: "Tá an aimsir go breá anseo i gConamara inniu. Beidh fearthainn ann amárach.",
    vocalEnv: { hopMs: 25, db: dbWithPause },
  });
  const snappedTokens = snapped.ga.split(/\s+/);
  const periodIdx = snappedTokens.indexOf("inniu.");
  assert.equal(snapped.wt.length, snappedTokens.length * 2);
  const beforePeriodEnd = snapped.wt[periodIdx * 2 + 1];
  const afterPeriodStart = snapped.wt[(periodIdx + 1) * 2];
  assert.ok(
    beforePeriodEnd >= 5850 && beforePeriodEnd <= 6150,
    `Expected period word to end near pause onset 6000ms, got ${beforePeriodEnd}`
  );
  assert.ok(
    afterPeriodStart >= 6450 && afterPeriodStart <= 6750,
    `Expected next sentence to start near pause end 6600ms, got ${afterPeriodStart}`
  );

  // 5. Unpunctuated mid-clause breath/hesitation (4.0s-5.0s) warps speech clock around silence
  const dbWithBreath = new Float32Array(400).fill(-14);
  for (let b = 160; b < 200; b++) dbWithBreath[b] = -52; // 1000ms breath with zero punctuation
  const warped = alignSegmentWords({
    startUtcMs: 250_000,
    endUtcMs: 260_000,
    gaText: "Tá an aimsir go breá anseo i gConamara inniu",
    vocalEnv: { hopMs: 25, db: dbWithBreath },
  });
  const unwarped = alignSegmentWords({
    startUtcMs: 250_000,
    endUtcMs: 260_000,
    gaText: "Tá an aimsir go breá anseo i gConamara inniu",
  });
  assert.equal(warped.wt.length, 18);
  // Pre-breath word #5 stays before the 4.0s silence; post-breath word #7 jumps past 5.0s silence
  assert.ok(warped.wt[5 * 2] < 4000, `Expected pre-breath word before 4000ms, got ${warped.wt[10]}`);
  assert.ok(
    warped.wt[7 * 2] > 5000 && warped.wt[7 * 2] > unwarped.wt[7 * 2] + 200,
    `Expected active-speech warping to jump past 4.0-5.0s breath, warped=${warped.wt[14]} unwarped=${unwarped.wt[14]}`
  );

  // 6. Loud constant music bed (low dynamic range < 6 dB) degrades safely with monotonic timings
  const flatMusicDb = new Float32Array(400).fill(-12);
  const safeFlat = alignSegmentWords({
    startUtcMs: 300_000,
    endUtcMs: 310_000,
    gaText: "Tá fáilte romhaibh go dtí an clár seo anocht",
    vocalEnv: { hopMs: 25, db: flatMusicDb },
  });
  assert.equal(safeFlat.wt.length, 18);
  for (let i = 0; i < 9; i++) {
    assert.ok(safeFlat.wt[i * 2 + 1] >= safeFlat.wt[i * 2]);
    if (i > 0) assert.ok(safeFlat.wt[i * 2] >= safeFlat.wt[(i - 1) * 2 + 1]);
  }
});

test("cloudflare site-worker serves real app icons, tactile theme switch, valid CSP hashes, and /privacy without duplicate eyebrow", async () => {
  for (const route of ["/", "/privacy"]) {
    const res = await siteWorker.fetch(new Request(`https://cloisfeicgaeilge.eu${route}`));
    assert.equal(res.status, 200);
    const csp = res.headers.get("Content-Security-Policy") || "";
    const html = await res.text();

    // Every inline <script> must match a sha256 hash in Content-Security-Policy
    const scripts = [...html.matchAll(/<script>([\s\S]*?)<\/script>/g)].map((m) => m[1]);
    assert.equal(scripts.length, 2, `Expected 2 inline scripts on ${route}`);
    for (const src of scripts) {
      const digest = crypto.createHash("sha256").update(src, "utf8").digest("base64");
      assert.ok(csp.includes(`'sha256-${digest}'`), `Missing CSP hash for script on ${route}: 'sha256-${digest}'`);
    }

    assert.ok(html.includes('id="theme-control"') && html.includes('role="radiogroup"'), `Expected 3-way theme radiogroup on ${route}`);
    for (const mode of ["light", "system", "dark"]) {
      assert.ok(html.includes(`data-theme-value="${mode}"`), `Expected ${mode} theme radio button on ${route}`);
    }
    const nav = html.match(/<nav[\s\S]*?<\/nav>/)?.[0] || "";
    assert.ok(!nav.includes('theme-control'), `Theme control must live outside main nav on ${route}`);
    const headerTop = html.match(/<div class="header-top">[\s\S]*?<\/div>\s*<nav/)?.[0] || "";
    assert.ok(headerTop.includes('id="theme-control"'), `Expected theme control inside header-top beside brand on ${route}`);
    assert.ok(!html.includes('>GitHub</a>'), `Did not expect external GitHub pill in top nav on ${route}`);
    const footer = html.match(/<footer[\s\S]*?<\/footer>/)?.[0] || "";
    assert.ok(!footer.includes('/privacy'), `Did not expect duplicate Privacy Policy link in footer on ${route}`);
    if (route === "/privacy") {
      assert.ok(!footer.includes("<a "), "Did not expect duplicate footer links on /privacy");
    } else {
      assert.ok(footer.includes("Source Code") && footer.includes('data-contact="text"'));
    }
    assert.ok(html.includes('src="/favicon.png"') && html.includes('src="/favicon-dark.jpg"'));
    assert.ok(html.includes('property="og:image" content="https://cloisfeicgaeilge.eu/og-preview.png"'), `Expected og:image meta tag on ${route}`);
    assert.ok(html.includes('property="og:image:width" content="2640"') && html.includes('property="og:image:height" content="1386"'), `Expected og:image dimensions on ${route}`);
    assert.ok(html.includes('name="twitter:card" content="summary_large_image"'), `Expected twitter:card meta tag on ${route}`);
    assert.ok(csp.includes("img-src 'self' data: https://raw.githubusercontent.com"), `Expected raw GitHub img-src in CSP on ${route}`);
    if (route === "/") {
      assert.ok(!html.includes('class="actions"'));
      assert.ok(!html.includes('class="eyebrow"'));
      assert.ok(html.includes("<h1>") && html.includes("Landscape Mode") && html.includes("English or Irish"));
      assert.ok(html.includes("https://groups.google.com/g/clois-gaeilge-feic-gaeilge"), "Expected Google Group closed-test CTA on /");
      assert.ok(html.includes("https://play.google.com/apps/testing/eu.cloisfeicgaeilge"), "Expected Play testing CTA on /");
      assert.ok(!html.includes("store/apps/details?id=eu.cloisfeicgaeilge"), "Do not expose pre-opt-in 404 Play Store link on /");
      assert.ok(!html.includes(".apk"), "Do not include direct APK sideload link while collecting Play closed testers");
      assert.ok(html.includes('id="lightbox"') && html.includes('class="shots"'));
      const screenshotFiles = fs
        .readdirSync(new URL("../docs/screenshots", import.meta.url))
        .filter((f) => f.endsWith(".png"));
      assert.equal(screenshotFiles.length, 8, "Expected 8 screenshot PNGs in docs/screenshots");
      for (const file of screenshotFiles) {
        assert.ok(
          html.includes(`https://raw.githubusercontent.com/pjm4/irish-radio-subtitles/main/docs/screenshots/${file}`),
          `Expected screenshot ${file} on /`
        );
      }
    }
    if (route === "/privacy") {
      assert.ok(!html.includes('id="lightbox"'));
      assert.ok(!html.includes("Join the Android Closed Test"));
      assert.ok(!html.includes('<span class="eyebrow">Privacy Policy</span>'));
      assert.ok(!html.includes("Android Package"));
      assert.ok(!html.includes("allowBackup"));
      assert.ok(!html.includes("/api/hls/presence/ping"));
      assert.ok(!html.includes("word_translations_cache.json"));
    }
  }

  const lightFile = fs.readFileSync(new URL("../cloudflare-worker/icon-light.png", import.meta.url));
  assert.deepEqual([...lightFile.subarray(0, 4)], [0x89, 0x50, 0x4e, 0x47]); // PNG magic
  const darkFile = fs.readFileSync(new URL("../cloudflare-worker/icon-dark.jpg", import.meta.url));
  assert.deepEqual([...darkFile.subarray(0, 2)], [0xff, 0xd8]); // JPEG magic
  const ogFile = fs.readFileSync(new URL("../cloudflare-worker/og-preview.png", import.meta.url));
  assert.deepEqual([...ogFile.subarray(0, 4)], [0x89, 0x50, 0x4e, 0x47]); // PNG magic
  assert.equal(ogFile.readUInt32BE(16), 2640, "Expected og-preview.png width 2640");
  assert.equal(ogFile.readUInt32BE(20), 1386, "Expected og-preview.png height 1386");

  const origFetch = globalThis.fetch;
  let simulateOg404 = false;
  globalThis.fetch = async (targetUrl) => {
    const u = String(targetUrl);
    if (u.endsWith("/cloudflare-worker/icon-light.png")) return new Response(lightFile, { status: 200 });
    if (u.endsWith("/cloudflare-worker/icon-dark.jpg")) return new Response(darkFile, { status: 200 });
    if (u.includes("/cloudflare-worker/og-preview.png")) {
      return simulateOg404 ? new Response("not found", { status: 404 }) : new Response(ogFile, { status: 200 });
    }
    if (u.endsWith("/docs/screenshots/live-light.png")) return new Response(lightFile, { status: 200 });
    return new Response("not found", { status: 404 });
  };
  try {
    const lightIcon = await siteWorker.fetch(new Request("https://cloisfeicgaeilge.eu/favicon.png"));
    assert.equal(lightIcon.status, 200);
    assert.equal(lightIcon.headers.get("Content-Type"), "image/png");
    const pngBytes = new Uint8Array(await lightIcon.arrayBuffer());
    assert.deepEqual([...pngBytes.slice(0, 4)], [0x89, 0x50, 0x4e, 0x47]);

    const darkIcon = await siteWorker.fetch(new Request("https://cloisfeicgaeilge.eu/favicon-dark.jpg"));
    assert.equal(darkIcon.status, 200);
    assert.equal(darkIcon.headers.get("Content-Type"), "image/jpeg");
    const jpgBytes = new Uint8Array(await darkIcon.arrayBuffer());
    assert.deepEqual([...jpgBytes.slice(0, 2)], [0xff, 0xd8]);

    const ogPreview = await siteWorker.fetch(new Request("https://cloisfeicgaeilge.eu/og-preview.png"));
    assert.equal(ogPreview.status, 200);
    assert.equal(ogPreview.headers.get("Content-Type"), "image/png");
    assert.ok((ogPreview.headers.get("Cache-Control") || "").includes("s-maxage=604800"));
    const ogBytes = new Uint8Array(await ogPreview.arrayBuffer());
    assert.deepEqual([...ogBytes.slice(0, 4)], [0x89, 0x50, 0x4e, 0x47]);

    simulateOg404 = true;
    const ogFallback = await siteWorker.fetch(new Request("https://cloisfeicgaeilge.eu/og-preview.png"));
    assert.equal(ogFallback.status, 200);
    assert.equal(ogFallback.headers.get("Cache-Control"), "no-store");
  } finally {
    globalThis.fetch = origFetch;
  }

  const oldSvg = await siteWorker.fetch(new Request("https://cloisfeicgaeilge.eu/favicon.svg"));
  assert.equal(oldSvg.status, 301);
  assert.equal(oldSvg.headers.get("Location"), "https://cloisfeicgaeilge.eu/favicon.png");
});

test("play-release parses Java properties, resolves config precedence, and validates release payloads", () => {
  const props = parsePropertiesFile([
    "# comment",
    "sdk.dir=C\\:\\\\Users\\\\phili\\\\AppData\\\\Local\\\\Android\\\\Sdk",
    "CLOIS_PLAY_SERVICE_ACCOUNT_KEY=C\\:\\\\keys\\\\play-release.json",
    "CLOIS_PLAY_PACKAGE=eu.cloisfeicgaeilge",
  ].join("\n"));
  assert.equal(props["sdk.dir"], "C:\\Users\\phili\\AppData\\Local\\Android\\Sdk");
  assert.equal(props.CLOIS_PLAY_SERVICE_ACCOUNT_KEY, "C:\\keys\\play-release.json");

  const fromProps = resolveConfig({}, {}, props);
  assert.equal(fromProps.keyPath, "C:\\keys\\play-release.json");
  assert.equal(fromProps.packageName, "eu.cloisfeicgaeilge");

  const fromCli = resolveConfig(
    { key: "/cli/key.json", package: "eu.example.app" },
    { CLOIS_PLAY_SERVICE_ACCOUNT_KEY: "/env/key.json" },
    props
  );
  assert.equal(fromCli.keyPath, "/cli/key.json");
  assert.equal(fromCli.packageName, "eu.example.app");

  const notes = parseReleaseNoteEntries(["en-GB=Improved sync", "ga=Sioncronú feabhsaithe"]);
  assert.deepEqual(notes, [
    { language: "en-GB", text: "Improved sync" },
    { language: "ga", text: "Sioncronú feabhsaithe" },
  ]);
  assert.throws(() => parseReleaseNoteEntries([`en-GB=${"a".repeat(501)}`]), /500-character limit/);

  const staged = buildTrackReleasePayload({
    versionCodes: [7],
    rollout: "0.25",
    releaseName: "7 (0.1.6)",
    releaseNotes: notes,
  });
  assert.deepEqual(staged, {
    versionCodes: ["7"],
    status: "inProgress",
    userFraction: 0.25,
    name: "7 (0.1.6)",
    releaseNotes: notes,
  });
  assert.throws(() => buildTrackReleasePayload({ versionCodes: [7], status: "inProgress" }), /requires --rollout/);
  assert.throws(() => buildTrackReleasePayload({ versionCodes: [7], status: "draft", rollout: "0.5" }), /only be used with status "inProgress"/);

  assert.throws(() => validateListingFields({ title: "x".repeat(31) }), /exceeds 30 chars/);
  assert.throws(() => validateListingFields({ shortDescription: "x".repeat(81) }), /exceeds 80 chars/);
  assert.throws(() => validateListingFields({ fullDescription: "x".repeat(4001) }), /exceeds 4000 chars/);

  const parsed = parseCliArgs([
    "upload",
    "--track",
    "alpha",
    "--note",
    "en-GB=Bug fixes",
    "--note=ga=Ceartúcháin",
    "--no-review",
    "--validate-only",
  ]);
  assert.equal(parsed.command, "upload");
  assert.equal(parsed.opts.track, "alpha");
  assert.deepEqual(parsed.opts.note, ["en-GB=Bug fixes", "ga=Ceartúcháin"]);
  assert.equal(parsed.opts.noReview, true);
  assert.equal(parsed.opts.validateOnly, true);
});

test("play-release signs verifiable RS256 JWTs and calls Play Developer API v3 endpoints cleanly", async () => {
  const { publicKey, privateKey } = crypto.generateKeyPairSync("rsa", {
    modulusLength: 2048,
    publicKeyEncoding: { type: "spki", format: "pem" },
    privateKeyEncoding: { type: "pkcs8", format: "pem" },
  });
  const serviceAccount = {
    clientEmail: "play-release@clois-feic-gaeilge.iam.gserviceaccount.com",
    privateKey,
    tokenUri: "https://oauth2.googleapis.com/token",
  };
  const jwt = createServiceAccountJwt(serviceAccount, 1_800_000_000);
  const [h, p, s] = jwt.split(".");
  assert.ok(h && p && s);
  const claims = JSON.parse(Buffer.from(p, "base64url").toString("utf8"));
  assert.equal(claims.iss, serviceAccount.clientEmail);
  assert.equal(claims.scope, "https://www.googleapis.com/auth/androidpublisher");
  assert.equal(claims.aud, serviceAccount.tokenUri);
  assert.equal(claims.exp, 1_800_003_600);

  const verifier = crypto.createVerify("RSA-SHA256");
  verifier.update(`${h}.${p}`);
  verifier.end();
  assert.equal(verifier.verify(publicKey, s, "base64url"), true);

  const calls = [];
  const mockFetch = async (url, init) => {
    calls.push({ url: String(url), method: init?.method || "GET", headers: init?.headers || {}, body: init?.body });
    if (String(url) === serviceAccount.tokenUri) {
      return new Response(JSON.stringify({ access_token: "tok_test_123" }), { status: 200 });
    }
    if (String(url).endsWith("/edits")) {
      return new Response(JSON.stringify({ id: "edit-42" }), { status: 200 });
    }
    if (String(url).includes("/upload/") && String(url).includes("/bundles?uploadType=media")) {
      return new Response(JSON.stringify({ versionCode: 7, sha256: "abc" }), { status: 200 });
    }
    if (String(url).endsWith("/edits/edit-42:commit?changesNotSentForReview=true")) {
      return new Response(JSON.stringify({ id: "edit-42" }), { status: 200 });
    }
    return new Response(JSON.stringify({ ok: true }), { status: 200 });
  };

  const token = await fetchAccessToken(serviceAccount, mockFetch);
  assert.equal(token, "tok_test_123");

  const client = createPlayApiClient({ packageName: "eu.cloisfeicgaeilge", accessToken: token, fetchImpl: mockFetch });
  const edit = await client.insertEdit();
  assert.equal(edit.id, "edit-42");
  const uploaded = await client.uploadBundle(edit.id, Buffer.from("PK\x03\x04dummy"));
  assert.equal(uploaded.versionCode, 7);
  await client.commitEdit(edit.id, { changesNotSentForReview: true });
  assert.equal(calls.length, 4);
  assert.equal(calls[2].headers.Authorization, "Bearer tok_test_123");
  assert.equal(calls[2].headers["Content-Type"], "application/octet-stream");
});

test("translation context selection, prompt building, and prevEn boundary stitch guardrails enforce continuity safely", () => {
  const now = 1_700_000_050_000;
  const card1 = {
    startUtcMs: now - 30_000,
    endUtcMs: now - 20_000,
    ga: "Bhí cruinniú mór i nGaillimh inné.",
    en: "There was a big meeting in Galway yesterday.",
    isAd: false,
    hasMultiSpeaker: false,
  };
  const card2 = {
    startUtcMs: now - 20_000,
    endUtcMs: now - 10_000,
    ga: "Dúirt an tAire go raibh plean nua a bhí",
    en: "The Minister said there was a new plan that was",
    isAd: false,
    hasMultiSpeaker: false,
  };

  // 1. Contiguous fresh cards enable both 2-card context and prevEn boundary stitch
  const ctx = selectTranslationContext([card1, card2], { curStartUtcMs: now - 10_000, nowMs: now });
  assert.equal(ctx.priorContext.length, 2);
  assert.equal(ctx.allowPrevStitch, true);
  assert.equal(ctx.stitchTargetStartUtcMs, card2.startUtcMs);

  // 2. Gap > 2.5s resets context completely
  const gapped = selectTranslationContext([card1, card2], { curStartUtcMs: now - 5_000, nowMs: now });
  assert.equal(gapped.priorContext.length, 0);
  assert.equal(gapped.allowPrevStitch, false);

  // 3. Stale prev1 (> 34s past endUtcMs) keeps forward context but disables retroactive stitch
  const stale = selectTranslationContext([card1, card2], { curStartUtcMs: now - 10_000, nowMs: now + 30_000 });
  assert.equal(stale.priorContext.length, 2);
  assert.equal(stale.allowPrevStitch, false);
  assert.equal(stale.stitchTargetStartUtcMs, 0);

  // 4. Multi-speaker prev1 keeps forward context but disables retroactive stitch
  const multiPrev = selectTranslationContext(
    [card1, { ...card2, hasMultiSpeaker: true }],
    { curStartUtcMs: now - 10_000, nowMs: now }
  );
  assert.equal(multiPrev.priorContext.length, 2);
  assert.equal(multiPrev.allowPrevStitch, false);

  // 5. Ad resets context
  const adCtx = selectTranslationContext([card1, card2], { curStartUtcMs: now - 10_000, curIsAd: true, nowMs: now });
  assert.equal(adCtx.priorContext.length, 0);

  // 6. Prompt shapes: standalone, context-only, and context + stitch
  const standalone = buildTranslationPrompt({ gaText: "Dia dhuit ar maidin." });
  assert.equal(standalone.allowPrevStitch, false);
  assert.ok(standalone.prompt.includes("mid-clause"));
  assert.ok(standalone.prompt.includes("complete English words"));
  assert.ok(!standalone.prompt.includes("prevEn"));

  const ctxOnly = buildTranslationPrompt({
    gaText: "acu le foilsiú an tseachtain seo chugainn.",
    priorContext: [card1, card2],
    allowPrevStitch: false,
  });
  assert.equal(ctxOnly.allowPrevStitch, false);
  assert.ok(ctxOnly.prompt.includes("[Earlier]") && ctxOnly.prompt.includes("[Previous card]"));
  assert.ok(ctxOnly.prompt.includes("never split an English word"));
  assert.ok(ctxOnly.prompt.includes("capitalize the start"));
  assert.ok(!ctxOnly.prompt.includes('"prevEn"'));

  const withStitch = buildTranslationPrompt({
    gaText: "acu le foilsiú an tseachtain seo chugainn.",
    priorContext: [card1, card2],
    allowPrevStitch: true,
  });
  assert.equal(withStitch.allowPrevStitch, true);
  assert.ok(withStitch.prompt.includes('"prevEn"'));
  assert.ok(withStitch.prompt.includes(card2.ga));

  // 7. validatePrevEnRevision guardrails
  assert.equal(
    validatePrevEnRevision(
      "The Minister said there was a new plan that was.",
      "The Minister said there was a new plan they had",
      "to publish next week."
    ),
    "The Minister said there was a new plan they had"
  );
  // Reject unchanged or empty
  assert.equal(validatePrevEnRevision("Hello world.", "Hello world.", "Next."), "");
  assert.equal(validatePrevEnRevision("Hello world.", "", "Next."), "");
  // Reject truncated tail-only fragment
  assert.equal(
    validatePrevEnRevision(
      "The Minister spoke at length about housing and said there was a new plan that was",
      "plan they had",
      "to publish next week."
    ),
    ""
  );
  // Reject runaway revision that swallows current card's translation
  assert.equal(
    validatePrevEnRevision(
      "The Minister said there was a plan.",
      "The Minister said there was a plan to publish next week in Galway for all local councils.",
      "to publish next week in Galway for all local councils."
    ),
    ""
  );
  // Reject unexpected multi-speaker dashes on single-speaker card
  assert.equal(
    validatePrevEnRevision("The Minister spoke clearly.", "— The Minister spoke clearly.", "Next."),
    ""
  );
});

test("segment-slicer splits raw ADTS at vocal pauses, preserves bit-exact fingerprints, and pads short pre-music carryovers", () => {
  // 1. Synthetic 430-frame 44.1 kHz ADTS segment (~9985ms)
  const makeAdtsWithSeed = (count, seed) => {
    const frameLen = 7 + 40;
    const out = Buffer.alloc(count * frameLen);
    for (let i = 0; i < count; i++) {
      const base = i * frameLen;
      out[base] = 0xff;
      out[base + 1] = 0xf1;
      out[base + 2] = 0x40 | (4 << 2); // 44.1 kHz
      out[base + 3] = 0x80 | ((frameLen >> 11) & 0x03);
      out[base + 4] = (frameLen >> 3) & 0xff;
      out[base + 5] = ((frameLen & 0x07) << 5) | 0x1f;
      out[base + 6] = 0xfc;
      out[base + 7] = seed & 0xff;
      out[base + 8] = i & 0xff;
      out[base + 9] = (i >> 8) & 0xff;
      for (let p = 3; p < 40; p++) {
        out[base + 7 + p] = (seed * 97 + i * 31 + p * 7) & 0xff;
      }
    }
    return out;
  };

  const seg1Audio = makeAdtsWithSeed(430, 1);
  const seg2Audio = makeAdtsWithSeed(430, 2);
  const seg3MusicAudio = makeAdtsWithSeed(430, 3);
  const segDurMs = parseAdtsFrames(seg1Audio).durationMs; // 9985ms

  // Exact ADTS frame split check
  const split = sliceAdtsBufferAtMs(seg1Audio, 8200);
  assert.ok(split);
  assert.equal(split.headBytes.length + split.tailBytes.length, seg1Audio.length);
  assert.equal(
    parseAdtsFrames(split.headBytes).frames.length + parseAdtsFrames(split.tailBytes).frames.length,
    430
  );
  assert.ok(Math.abs(split.actualCutMs - 8200) <= 25);

  // 2. findOptimalPauseCut scenarios
  // (a) 400ms silence valley at 8.0s-8.4s followed by active speech -> cuts inside valley
  const dbPause = new Float32Array(400).fill(-14);
  for (let b = 320; b < 336; b++) dbPause[b] = -52; // 8000ms..8400ms
  const cutA = findOptimalPauseCut({ vocalEnv: { hopMs: 25, db: dbPause }, segDurMs });
  assert.equal(cutA.reason, "pause_valley");
  assert.ok(cutA.cutMs >= 8050 && cutA.cutMs <= 8350, `Unexpected cutMs: ${cutA.cutMs}`);

  // (b) Trailing silence at 9.6s-10.0s -> keeps full segment (trailing_pause)
  const dbTrailing = new Float32Array(400).fill(-14);
  for (let b = 384; b < 400; b++) dbTrailing[b] = -52;
  const cutB = findOptimalPauseCut({ vocalEnv: { hopMs: 25, db: dbTrailing }, segDurMs });
  assert.equal(cutB.cutMs, segDurMs);
  assert.equal(cutB.reason, "trailing_pause");

  // (c) Speech ended early (6.5s) -> keeps full segment
  const cutC = findOptimalPauseCut({
    vocalEnv: { hopMs: 25, db: dbPause },
    segDurMs,
    speechEndSec: 6.5,
  });
  assert.equal(cutC.cutMs, segDurMs);
  assert.equal(cutC.reason, "speech_ended_early");

  // (d) Low dynamic range music bed -> keeps full segment when within MAX_EMIT_MS
  const dbFlat = new Float32Array(400).fill(-15);
  const cutD = findOptimalPauseCut({ vocalEnv: { hopMs: 25, db: dbFlat }, segDurMs });
  assert.equal(cutD.cutMs, segDurMs);
  assert.equal(cutD.reason, "low_dynamic_range");

  // 3. Stateful createPauseSegmentSlicer: Speech #1 -> Speech #2 -> Music #3
  const slicer = createPauseSegmentSlicer();
  const baseUtc = 1_700_000_000_000;
  const envB64 = Buffer.alloc(200, 180).toString("base64");

  const out1 = slicer.pushSpeechSegment({
    seq: 10,
    startUtcMs: baseUtc,
    endUtcMs: baseUtc + segDurMs,
    audioBytes: seg1Audio,
    isDiscontinuity: false,
    gate: { hasSpokenIrish: true, category: "spoken_irish", speechStartSec: 0, speechEndSec: 10 },
    envB64,
    vocalEnv: { hopMs: 25, db: dbPause },
  });
  assert.equal(out1.length, 1);
  assert.equal(slicer.hasCarryover(), true);
  assert.equal(out1[0].startUtcMs, baseUtc);
  assert.ok(out1[0].endUtcMs > baseUtc + 8000 && out1[0].endUtcMs < baseUtc + 8400);

  // Seg #2 has a pause at 8.7s-9.1s (leaving ~1.1s short carryover < 2.2s before Music #3!)
  const dbLatePause = new Float32Array(400).fill(-14);
  for (let b = 348; b < 364; b++) dbLatePause[b] = -52; // 8700ms..9100ms
  const out2 = slicer.pushSpeechSegment({
    seq: 11,
    startUtcMs: baseUtc + segDurMs,
    endUtcMs: baseUtc + segDurMs * 2,
    audioBytes: seg2Audio,
    isDiscontinuity: false,
    gate: { hasSpokenIrish: true, category: "spoken_irish", speechStartSec: 0, speechEndSec: 10 },
    envB64,
    vocalEnv: { hopMs: 25, db: dbLatePause },
  });
  assert.equal(out2.length, 1);
  assert.equal(out2[0].startUtcMs, out1[0].endUtcMs, "Chunk 2 must start seamlessly where Chunk 1 ended");
  assert.ok(out2[0].endUtcMs - out2[0].startUtcMs >= 10000 && out2[0].endUtcMs - out2[0].startUtcMs <= SLICER_DEFAULTS.MAX_EMIT_MS);

  // Verify ADTS fingerprint UTC parity on spliced Chunk #2 against raw original segments!
  const splicedFps = extractAdtsFingerprints(out2[0].audioBytes, 4);
  assert.equal(splicedFps.length, 4);
  const raw1Parsed = parseAdtsFrames(seg1Audio);
  const raw2Parsed = parseAdtsFrames(seg2Audio);
  const raw1Idx = indexAdtsHashes(raw1Parsed.buf, raw1Parsed.frames, raw1Parsed.sampleRate);
  const raw2Idx = indexAdtsHashes(raw2Parsed.buf, raw2Parsed.frames, raw2Parsed.sampleRate);
  let matchedRawCount = 0;
  for (const [offMs, hashHex] of splicedFps) {
    const chunkUtc = out2[0].startUtcMs + offMs;
    if (raw1Idx.has(hashHex)) {
      const origUtc = baseUtc + raw1Idx.get(hashHex);
      assert.ok(Math.abs(chunkUtc - origUtc) <= 2, `Chunk 2 fp drift vs seg1: ${chunkUtc - origUtc}ms`);
      matchedRawCount++;
    } else if (raw2Idx.has(hashHex)) {
      const origUtc = baseUtc + segDurMs + raw2Idx.get(hashHex);
      assert.ok(Math.abs(chunkUtc - origUtc) <= 2, `Chunk 2 fp drift vs seg2: ${chunkUtc - origUtc}ms`);
      matchedRawCount++;
    }
  }
  assert.ok(matchedRawCount >= 3, `Expected >=3 exact raw ADTS fp matches across splice, got ${matchedRawCount}`);

  // Seg #3 is Music while carryover is ~1.0s (< 2.2s MIN_SAFE_FLUSH_MS) -> pads carryover safely >= 2.2s!
  const out3 = slicer.pushMusicSegment({
    seq: 12,
    startUtcMs: baseUtc + segDurMs * 2,
    endUtcMs: baseUtc + segDurMs * 3,
    audioBytes: seg3MusicAudio,
    isDiscontinuity: false,
    gate: { hasSpokenIrish: false, category: "music", speechStartSec: 0, speechEndSec: 0 },
    envB64,
    vocalEnv: { hopMs: 25, db: dbFlat },
    category: "music",
  });
  assert.equal(out3.length, 2);
  assert.equal(out3[0].kind, "speech");
  assert.equal(out3[1].kind, "music");
  assert.equal(out3[0].startUtcMs, out2[0].endUtcMs);
  assert.equal(out3[1].startUtcMs, out3[0].endUtcMs);
  assert.equal(out3[1].endUtcMs, baseUtc + segDurMs * 3);
  assert.ok(
    out3[0].endUtcMs - out3[0].startUtcMs >= SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS,
    `Expected padded flush >= ${SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS}ms, got ${out3[0].endUtcMs - out3[0].startUtcMs}ms`
  );
  assert.ok(out3[0].gate.speechEndSec < (out3[0].endUtcMs - out3[0].startUtcMs) / 1000);
  assert.equal(slicer.hasCarryover(), false);

  // 4. Discontinuity flushes prior carryover cleanly without merging across gap
  slicer.pushSpeechSegment({
    seq: 20,
    startUtcMs: baseUtc + 100_000,
    endUtcMs: baseUtc + 100_000 + segDurMs,
    audioBytes: seg1Audio,
    isDiscontinuity: false,
    gate: { hasSpokenIrish: true, category: "spoken_irish", speechStartSec: 0, speechEndSec: 10 },
    envB64,
    vocalEnv: { hopMs: 25, db: dbPause },
  });
  assert.equal(slicer.hasCarryover(), true);
  const discOut = slicer.pushSpeechSegment({
    seq: 25,
    startUtcMs: baseUtc + 150_000,
    endUtcMs: baseUtc + 150_000 + segDurMs,
    audioBytes: seg2Audio,
    isDiscontinuity: true,
    gate: { hasSpokenIrish: true, category: "spoken_irish", speechStartSec: 0, speechEndSec: 10 },
    envB64,
    vocalEnv: { hopMs: 25, db: dbTrailing },
  });
  assert.equal(discOut.length, 2);
  assert.equal(discOut[0].endUtcMs, baseUtc + 100_000 + segDurMs);
  assert.equal(discOut[1].startUtcMs, baseUtc + 150_000);
});
