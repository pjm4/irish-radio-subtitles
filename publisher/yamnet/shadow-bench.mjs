import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  resolveChildPlaylistUrl,
  parseHlsMediaPlaylist,
  parseHlsAacSegment,
  createTritonAdTracker,
  detectSpokenIrish,
  classifyYamnetOutcome,
} from "../hls-publisher.mjs";
import { classifyAacWithYamnet, closeYamnet } from "./yamnet-gate.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, "..", "..");

const RNAG_HLS_URL = process.env.RNAG_HLS_URL || "https://www.rte.ie/manifests/rnag.m3u8";
const LOG_PATH =
  process.env.YAMNET_SHADOW_LOG_PATH ||
  path.join(ROOT_DIR, "public", "data", "yamnet_shadow.jsonl");

const argCount = Number(process.argv[2]);
const TARGET_SEGMENTS = Number.isFinite(argCount) && argCount > 0 ? Math.min(120, Math.floor(argCount)) : 8;
const SKIP_GEMINI = process.argv.includes("--yamnet-only");

async function main() {
  if (!SKIP_GEMINI && !(process.env.GEMINI_API_KEY || process.env.GEMINI_KEY || "").trim()) {
    console.error("Missing GEMINI_API_KEY in .env (or pass --yamnet-only to benchmark YAMNet alone).");
    process.exit(1);
  }

  console.log(
    `YAMNet shadow live benchmark | target=${TARGET_SEGMENTS} broadcast segments | ` +
    `gemini=${SKIP_GEMINI ? "off" : "on"} | abair=off (0 ABAIR tokens)`
  );

  const childUrl = await resolveChildPlaylistUrl(RNAG_HLS_URL);
  const sessionClock = { knownStartBySeq: new Map(), lastSeq: -1, lastEndUtcMs: NaN };
  const adTracker = createTritonAdTracker();
  let lastSeq = -1;
  let collected = 0;

  const counts = {
    agree_speech: 0,
    agree_music: 0,
    gemini_fallback: 0,
    FALSE_SPEECH: 0,
    FALSE_MUSIC: 0,
    yamnet_only: 0,
  };
  const decodeTimes = [];
  const inferTimes = [];
  const totalTimes = [];
  const geminiTimes = [];
  let peakRssMb = 0;

  fs.mkdirSync(path.dirname(LOG_PATH), { recursive: true });

  while (collected < TARGET_SEGMENTS) {
    const plRes = await fetch(childUrl, {
      headers: { "User-Agent": "CloisFeicGaeilgeYamnetBench/1.0" },
      signal: AbortSignal.timeout(10000),
    });
    if (!plRes.ok) {
      throw new Error(`Playlist HTTP ${plRes.status}`);
    }
    const { segments } = parseHlsMediaPlaylist(await plRes.text(), childUrl, sessionClock);
    if (!segments.length) {
      await new Promise((r) => setTimeout(r, 2000));
      continue;
    }

    // On first poll, process all segments currently in the playlist window to get instant coverage
    const fresh = lastSeq === -1 ? segments : segments.filter((s) => s.seq > lastSeq);
    if (!fresh.length) {
      await new Promise((r) => setTimeout(r, 2500));
      continue;
    }

    for (const seg of fresh) {
      if (collected >= TARGET_SEGMENTS) break;
      lastSeq = seg.seq;

      const segRes = await fetch(seg.url, {
        headers: { "User-Agent": "CloisFeicGaeilgeYamnetBench/1.0" },
        signal: AbortSignal.timeout(12000),
      });
      if (!segRes.ok) continue;
      const rawBuf = Buffer.from(await segRes.arrayBuffer());
      const parsed = parseHlsAacSegment(rawBuf);

      const isActiveAd = adTracker.isSegmentActiveAd({
        isAdTitle: seg.isAdTitle,
        parsed,
        durSec: seg.durSec,
      });
      if (isActiveAd) {
        console.log(`Segment #${seg.seq}: skipped active Triton pre-roll ad (0 tokens)`);
        continue;
      }

      const durSec = Math.max(1, (seg.endUtcMs - seg.startUtcMs) / 1000);
      const tG = performance.now();
      const [yamnet, gate] = await Promise.all([
        classifyAacWithYamnet(parsed.audioBytes, durSec),
        SKIP_GEMINI ? Promise.resolve(null) : detectSpokenIrish(parsed.audioBytes, "audio/aac", durSec),
      ]);
      const gateMs = SKIP_GEMINI ? 0 : Math.round(performance.now() - tG);

      collected++;
      decodeTimes.push(yamnet.decodeMs);
      inferTimes.push(yamnet.inferMs);
      totalTimes.push(yamnet.totalMs);
      if (!SKIP_GEMINI) geminiTimes.push(gateMs);
      if (yamnet.rssMb > peakRssMb) peakRssMb = yamnet.rssMb;

      const outcome = SKIP_GEMINI ? "yamnet_only" : classifyYamnetOutcome(yamnet, gate);
      counts[outcome] = (counts[outcome] || 0) + 1;

      const record = {
        ts: new Date().toISOString(),
        source: "shadow-bench",
        seq: seg.seq,
        startUtcMs: seg.startUtcMs,
        endUtcMs: seg.endUtcMs,
        outcome,
        yamnet,
        gemini: gate ? { ...gate, gateMs } : null,
      };
      fs.appendFileSync(LOG_PATH, `${JSON.stringify(record)}\n`, "utf8");

      const m = yamnet.metrics;
      const topStr = yamnet.topClasses.map((t) => `${t.name}:${t.score}`).join(", ");
      const gStr = gate
        ? `gemini=${gate.category}(${gate.hasSpokenIrish ? "speech" : "skip"} ${gate.speechStartSec ?? "-"}..${gate.speechEndSec ?? "-"}s ${gateMs}ms)`
        : "gemini=off";
      console.log(
        `[${collected}/${TARGET_SEGMENTS}] #${seg.seq} ${outcome} | ` +
        `y=${yamnet.decision}(${yamnet.reason} ${yamnet.speechStartSec ?? "-"}..${yamnet.speechEndSec ?? "-"}s) ` +
        `sp=${m.meanSpeech}/${m.maxSpeech} mu=${m.meanMusic} sg=${m.maxSinging} rms=${m.rmsDb}dB | ` +
        `${gStr} | ${yamnet.totalMs}ms (dec=${yamnet.decodeMs} inf=${yamnet.inferMs}) rss=${yamnet.rssMb}MB | top=[${topStr}]`
      );
    }
  }

  const avg = (arr) => (arr.length ? Math.round(arr.reduce((a, b) => a + b, 0) / arr.length) : 0);
  const localHandled = counts.agree_speech + counts.agree_music + counts.FALSE_SPEECH + counts.FALSE_MUSIC;
  const geminiBypassPct = collected ? Math.round((localHandled / collected) * 100) : 0;

  console.log("\n=== YAMNet Shadow Summary ===");
  console.log(`Segments: ${collected} | Peak RSS: ${peakRssMb} MB`);
  console.log(
    `YAMNet latency avg: ${avg(totalTimes)}ms (decode=${avg(decodeTimes)}ms, infer=${avg(inferTimes)}ms)` +
    (geminiTimes.length ? ` vs Gemini gate avg: ${avg(geminiTimes)}ms` : "")
  );
  if (!SKIP_GEMINI) {
    console.log(
      `Outcomes: agree_speech=${counts.agree_speech}, agree_music=${counts.agree_music}, ` +
      `gemini_fallback=${counts.gemini_fallback}, FALSE_SPEECH=${counts.FALSE_SPEECH}, FALSE_MUSIC=${counts.FALSE_MUSIC}`
    );
    console.log(`Estimated Gemini gate bypass: ${geminiBypassPct}% (${localHandled}/${collected} handled locally)`);
  }
  console.log(`Shadow log appended: ${LOG_PATH}`);

  await closeYamnet();
}

main().catch(async (err) => {
  console.error("Benchmark failed:", err?.message || err);
  await closeYamnet();
  process.exit(1);
});
