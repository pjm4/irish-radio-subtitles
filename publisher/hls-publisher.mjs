import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { findFingerprintMatchInEntries, indexAdtsHashes, parseAdtsFrames } from "../ad-cache.mjs";
import { writeFileAtomicAsync, writeFileAtomicSync } from "../lib/atomic-fs.mjs";
import { computeBuildInfo } from "../lib/build-info.mjs";
import { alignSegmentWords } from "./word-align.mjs";
import { createPauseSegmentSlicer } from "./segment-slicer.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, "..");

function computePublisherBuildInfo() {
  const info = computeBuildInfo({
    rootDir: ROOT_DIR,
    filePath: __filename,
    dirtyScopePath: "publisher",
  });
  return {
    id: info.id,
    startedAtMs: info.startedAtMs,
  };
}

const PUBLISHER_BUILD = computePublisherBuildInfo();

const RNAG_HLS_URL =
  process.env.RNAG_HLS_URL || "https://www.rte.ie/manifests/rnag.m3u8";
const ABAIR_API_KEY = (process.env.ABAIR_API_KEY || process.env.ABAIR_KEY || "").trim();
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || process.env.GEMINI_KEY || "").trim();
const APP_SECRET = (process.env.APP_SECRET || "").trim();
const ADMIN_KEY = (process.env.ADMIN_KEY || "").trim();
const INTERNAL_PUBLISHER_TOKEN = (process.env.INTERNAL_PUBLISHER_TOKEN || "").trim();
const LOCAL_SERVER_BASE = (
  process.env.LOCAL_SERVER_URL || `http://127.0.0.1:${process.env.PORT || 3456}`
).replace(/\/+$/, "");
const SERVER_AD_CACHE_ENABLED =
  process.env.PUBLISHER_AD_CACHE !== "false" &&
  Boolean(INTERNAL_PUBLISHER_TOKEN || ADMIN_KEY);
const ABAIR_BASE = "https://api.abair.ie/v4";

const shutdownController = new AbortController();

function fetchSignal(timeoutMs, extraSignal = null) {
  const signals = [AbortSignal.timeout(timeoutMs), shutdownController.signal];
  if (extraSignal) signals.push(extraSignal);
  return AbortSignal.any(signals);
}

function sleepAbortable(ms, extraSignal = null) {
  if (shutdownController.signal.aborted || extraSignal?.aborted || ms <= 0) {
    return Promise.resolve();
  }
  return new Promise((resolve) => {
    let done = false;
    const onAbort = () => {
      if (done) return;
      done = true;
      clearTimeout(timer);
      if (extraSignal) extraSignal.removeEventListener("abort", onAbort);
      shutdownController.signal.removeEventListener("abort", onAbort);
      resolve();
    };
    const timer = setTimeout(() => {
      if (done) return;
      done = true;
      if (extraSignal) extraSignal.removeEventListener("abort", onAbort);
      shutdownController.signal.removeEventListener("abort", onAbort);
      resolve();
    }, ms);
    shutdownController.signal.addEventListener("abort", onAbort, { once: true });
    if (extraSignal) extraSignal.addEventListener("abort", onAbort, { once: true });
  });
}

// R2 S3-compatible upload config (optional — if unset, publishes only to LOCAL_OUT_PATH for LAN testing)
const R2_ACCOUNT_ID = (process.env.R2_ACCOUNT_ID || "").trim();
const R2_ACCESS_KEY_ID = (process.env.R2_ACCESS_KEY_ID || "").trim();
const R2_SECRET_ACCESS_KEY = (process.env.R2_SECRET_ACCESS_KEY || "").trim();
const R2_BUCKET = (process.env.R2_BUCKET || "").trim();
const R2_OBJECT_KEY = (process.env.R2_OBJECT_KEY || "live/subtitles.json").replace(/^\/+/, "");
const R2_ENABLED = Boolean(R2_ACCOUNT_ID && R2_ACCESS_KEY_ID && R2_SECRET_ACCESS_KEY && R2_BUCKET);

// Local output file (served directly by server.mjs at /data/live_hls_subtitles.json for local Android testing)
const LOCAL_OUT_PATH =
  process.env.HLS_LOCAL_OUT_PATH ||
  path.join(ROOT_DIR, "public", "data", "live_hls_subtitles.json");

// Presence endpoint (GET returns { activeListeners: number }).
// Defaults to local server.mjs presence endpoint so ABAIR/Gemini spend 0 tokens unless a phone is actively playing.
// Set PRESENCE_URL=none to force always-on publishing.
const RAW_PRESENCE_ENV = (process.env.PRESENCE_URL || "").trim();
const PRESENCE_URL =
  RAW_PRESENCE_ENV.toLowerCase() === "none"
    ? ""
    : RAW_PRESENCE_ENV ||
      (!R2_ENABLED ? `http://127.0.0.1:${process.env.PORT || 3456}/api/hls/presence/status` : "");

// Number of 10s HLS segments to group per transcription call (1 = ~10s low latency, 2 = ~20s fewer Gemini calls)
const HLS_PAIR_SEGMENTS = Math.max(1, Math.min(2, Number(process.env.HLS_PAIR_SEGMENTS || 1)));
const MIN_ABAIR_SEGMENT_TOKENS = Math.max(380, HLS_PAIR_SEGMENTS * 380);
const MAX_CONCURRENT_BATCHES = Math.max(1, Math.min(3, Number(process.env.HLS_CONCURRENCY || 3)));
const MAX_RETAINED_SEGMENTS = Math.max(20, Number(process.env.HLS_MAX_SEGMENTS || 120));
const POLL_INTERVAL_MS = 2000;
const DRY_RUN = process.argv.includes("--dry-run");
const RAW_YAMNET_MODE = String(process.env.YAMNET_MODE || "").trim().toLowerCase();
const YAMNET_MODE =
  RAW_YAMNET_MODE === "hybrid" || RAW_YAMNET_MODE === "shadow" || RAW_YAMNET_MODE === "off"
    ? RAW_YAMNET_MODE
    : /^(1|true|yes)$/i.test(process.env.YAMNET_SHADOW || "")
      ? "shadow"
      : "off";
const PAUSE_SLICING_ENABLED =
  process.env.PAUSE_SLICING !== "false" &&
  YAMNET_MODE === "hybrid" &&
  HLS_PAIR_SEGMENTS === 1 &&
  !DRY_RUN;
const TRANSLATION_CONTEXT_MAX_GAP_MS = 2500;
const PREV_STITCH_MAX_END_AGE_MS = 34000;
const MAX_OLDER_CONTEXT_CHARS = 200;
const YAMNET_SHADOW_LOG_PATH =
  process.env.YAMNET_SHADOW_LOG_PATH ||
  path.join(ROOT_DIR, "public", "data", "yamnet_shadow.jsonl");

let yamnetModulePromise = null;
let yamnetFatalReason = "";
let yamnetConsecutiveErrors = 0;
let yamnetCooldownUntilMs = 0;
const YAMNET_MAX_CONSECUTIVE_ERRORS = 5;
const YAMNET_ERROR_COOLDOWN_MS = 5 * 60 * 1000;

async function runYamnetClassifier(aacBuf, durationSec, signal = null) {
  if (YAMNET_MODE === "off" || yamnetFatalReason) return null;
  if (yamnetCooldownUntilMs > 0 && Date.now() < yamnetCooldownUntilMs) return null;
  let mod;
  try {
    if (!yamnetModulePromise) {
      yamnetModulePromise = import("./yamnet/yamnet-gate.mjs");
    }
    mod = await yamnetModulePromise;
  } catch (err) {
    yamnetFatalReason = err?.message || String(err);
    console.warn(`[YAMNet ${YAMNET_MODE}] Fatal init error (disabled): ${yamnetFatalReason}`);
    return null;
  }
  try {
    const result = await mod.classifyAacWithYamnet(aacBuf, durationSec, {
      includeTopClasses: YAMNET_MODE === "shadow",
      signal: signal || shutdownController.signal,
    });
    yamnetConsecutiveErrors = 0;
    yamnetCooldownUntilMs = 0;
    return result;
  } catch (err) {
    if (shutdownController.signal.aborted || signal?.aborted) {
      return null;
    }
    const msg = err?.message || String(err);
    yamnetConsecutiveErrors++;
    if (yamnetConsecutiveErrors >= YAMNET_MAX_CONSECUTIVE_ERRORS) {
      yamnetCooldownUntilMs = Date.now() + YAMNET_ERROR_COOLDOWN_MS;
      yamnetConsecutiveErrors = 0;
      console.warn(
        `[YAMNet ${YAMNET_MODE}] ${YAMNET_MAX_CONSECUTIVE_ERRORS} consecutive segment errors — ` +
        `falling back to Gemini for ${Math.round(YAMNET_ERROR_COOLDOWN_MS / 60000)}m (${msg})`
      );
    } else {
      console.warn(
        `[YAMNet ${YAMNET_MODE}] Segment error (${yamnetConsecutiveErrors}/${YAMNET_MAX_CONSECUTIVE_ERRORS}, falling back to Gemini for this segment): ${msg}`
      );
    }
    return null;
  }
}

async function closeYamnetIfLoaded() {
  if (!yamnetModulePromise) return;
  try {
    const mod = await yamnetModulePromise;
    if (typeof mod?.closeYamnet === "function") {
      await mod.closeYamnet();
    }
  } catch {}
}

export function classifyYamnetOutcome(yamnet, geminiGate) {
  if (!yamnet || !geminiGate) return "unknown";
  if (yamnet.decision === "borderline") return "gemini_fallback";
  const gSpeech = Boolean(geminiGate.hasSpokenIrish);
  if (yamnet.decision === "speech") return gSpeech ? "agree_speech" : "FALSE_SPEECH";
  if (yamnet.decision === "music") return !gSpeech ? "agree_music" : "FALSE_MUSIC";
  return "unknown";
}

function recordYamnetShadow({ seq, startUtcMs, endUtcMs, yamnet, gate, gateMs, gaRaw = "" }) {
  if (!yamnet || !gate) return;
  const outcome = classifyYamnetOutcome(yamnet, gate);
  const record = {
    ts: new Date().toISOString(),
    seq,
    startUtcMs,
    endUtcMs,
    outcome,
    yamnet: {
      decision: yamnet.decision,
      reason: yamnet.reason,
      speechStartSec: yamnet.speechStartSec,
      speechEndSec: yamnet.speechEndSec,
      decodeMs: yamnet.decodeMs,
      inferMs: yamnet.inferMs,
      totalMs: yamnet.totalMs,
      rssMb: yamnet.rssMb,
      metrics: yamnet.metrics,
      topClasses: yamnet.topClasses,
    },
    gemini: {
      hasSpokenIrish: gate.hasSpokenIrish,
      category: gate.category,
      speechStartSec: gate.speechStartSec,
      speechEndSec: gate.speechEndSec,
      gateMs,
    },
    gaPreview: gaRaw ? gaRaw.slice(0, 80) : "",
  };
  try {
    fs.mkdirSync(path.dirname(YAMNET_SHADOW_LOG_PATH), { recursive: true });
    try {
      if (fs.existsSync(YAMNET_SHADOW_LOG_PATH) && fs.statSync(YAMNET_SHADOW_LOG_PATH).size > 4 * 1024 * 1024) {
        const lines = fs.readFileSync(YAMNET_SHADOW_LOG_PATH, "utf8").trim().split("\n");
        fs.writeFileSync(YAMNET_SHADOW_LOG_PATH, `${lines.slice(-2000).join("\n")}\n`, "utf8");
      }
    } catch {}
    fs.appendFileSync(YAMNET_SHADOW_LOG_PATH, `${JSON.stringify(record)}\n`, "utf8");
  } catch (err) {
    console.warn(`[YAMNet shadow] Failed to append log: ${err?.message || err}`);
  }
  const m = yamnet.metrics || {};
  console.log(
    `[YAMNet shadow #${seq}] ${outcome} | y=${yamnet.decision}(${yamnet.reason}) ` +
    `sp=${m.meanSpeech ?? "?"}/${m.maxSpeech ?? "?"} mu=${m.meanMusic ?? "?"} sg=${m.maxSinging ?? "?"} ` +
    `vs gemini=${gate.category}(${gate.hasSpokenIrish ? "speech" : "skip"}) | ` +
    `${yamnet.totalMs}ms (${yamnet.decoder || "aac"}=${yamnet.decodeMs}ms inf=${yamnet.inferMs}ms) rss=${yamnet.rssMb}MB`
  );
}

function parseNonNegInt(raw, fallback) {
  if (raw === undefined || raw === null || String(raw).trim() === "") return fallback;
  const n = Number(raw);
  return Number.isFinite(n) && n >= 0 ? Math.floor(n) : fallback;
}

const IS_PROD = process.env.NODE_ENV === "production";
const GEMINI_ALLOW_FLASH_FALLBACK = process.env.GEMINI_ALLOW_FLASH_FALLBACK === "true";
const DEFAULT_GEMINI_MODELS = [
  "gemini-3.1-flash-lite-preview",
  "gemini-3.1-flash-lite",
  "gemini-flash-lite-latest",
  ...(GEMINI_ALLOW_FLASH_FALLBACK ? ["gemini-3-flash-preview"] : []),
];
const GEMINI_FALLBACK_MODELS = (() => {
  const raw = String(process.env.GEMINI_MODELS || "").trim();
  if (!raw) return DEFAULT_GEMINI_MODELS;
  const parsed = raw
    .split(",")
    .map((s) => s.trim())
    .filter((s) => /^[a-zA-Z0-9._-]+$/.test(s));
  return parsed.length > 0 ? parsed : DEFAULT_GEMINI_MODELS;
})();

const GEMINI_DAILY_MAX_CALLS = parseNonNegInt(process.env.GEMINI_DAILY_MAX_CALLS, IS_PROD ? 4000 : 0);
const GEMINI_DAILY_MAX_TOKENS = parseNonNegInt(process.env.GEMINI_DAILY_MAX_TOKENS, IS_PROD ? 1_500_000 : 0);

function resolvePublisherUsagePath() {
  const envPath = (process.env.PUBLISHER_GEMINI_USAGE_PATH || "").trim();
  if (envPath) return envPath;
  try {
    if (fs.existsSync("/data") && fs.statSync("/data").isDirectory()) {
      fs.accessSync("/data", fs.constants.W_OK);
      return "/data/publisher_gemini_usage.json";
    }
  } catch {}
  return path.join(ROOT_DIR, "public", "data", "publisher_gemini_usage.json");
}

const PUBLISHER_GEMINI_USAGE_FILE = resolvePublisherUsagePath();
function loadPublisherGeminiUsage() {
  const today = new Date().toISOString().slice(0, 10);
  try {
    if (fs.existsSync(PUBLISHER_GEMINI_USAGE_FILE)) {
      const saved = JSON.parse(fs.readFileSync(PUBLISHER_GEMINI_USAGE_FILE, "utf8"));
      if (saved?.date === today) {
        return {
          date: today,
          requestsToday: Number(saved.requestsToday || 0),
          totalTokens: Number(saved.totalTokens || 0),
        };
      }
    }
  } catch {}
  return { date: today, requestsToday: 0, totalTokens: 0 };
}
const publisherGeminiUsage = loadPublisherGeminiUsage();

function rollPublisherGeminiUsageDay() {
  const today = new Date().toISOString().slice(0, 10);
  if (publisherGeminiUsage.date !== today) {
    publisherGeminiUsage.date = today;
    publisherGeminiUsage.requestsToday = 0;
    publisherGeminiUsage.totalTokens = 0;
  }
}

function assertPublisherGeminiBudget() {
  rollPublisherGeminiUsageDay();
  if (GEMINI_DAILY_MAX_CALLS > 0 && publisherGeminiUsage.requestsToday >= GEMINI_DAILY_MAX_CALLS) {
    const err = new Error(`Publisher daily Gemini request cap reached (${GEMINI_DAILY_MAX_CALLS})`);
    err.source = "gemini";
    err.httpStatus = 429;
    err.isRateLimit = true;
    err.isBudgetCap = true;
    throw err;
  }
  if (GEMINI_DAILY_MAX_TOKENS > 0 && publisherGeminiUsage.totalTokens >= GEMINI_DAILY_MAX_TOKENS) {
    const err = new Error(`Publisher daily Gemini token cap reached (${GEMINI_DAILY_MAX_TOKENS})`);
    err.source = "gemini";
    err.httpStatus = 429;
    err.isRateLimit = true;
    err.isBudgetCap = true;
    throw err;
  }
}

function recordPublisherGeminiUsage(usageMeta) {
  rollPublisherGeminiUsageDay();
  const p = Number(usageMeta?.promptTokenCount || 0);
  const c = Number(usageMeta?.candidatesTokenCount || 0);
  const tot = Number(usageMeta?.totalTokenCount || p + c);
  publisherGeminiUsage.requestsToday += 1;
  publisherGeminiUsage.totalTokens += tot;
  try {
    writeFileAtomicSync(PUBLISHER_GEMINI_USAGE_FILE, JSON.stringify(publisherGeminiUsage), "utf8");
  } catch {}
}

const rateLimitedModels = new Map();
const modelBackoffCount = new Map();
let nextGeminiStartMs = 0;
let cachedAbairQuota = null;
let cachedAbairQuotaAt = 0;

function computeAbairResetUtcMs(quotaSnap = null) {
  const sec = Number(quotaSnap?.secondsUntilReset);
  if (Number.isFinite(sec) && sec > 0) {
    const baseMs = Number(quotaSnap?.updatedAtMs) || Date.now();
    return baseMs + Math.ceil(sec) * 1000 + 5000;
  }
  const now = new Date();
  return Date.UTC(now.getUTCFullYear(), now.getUTCMonth(), now.getUTCDate() + 1, 0, 0, 5);
}

function isAbairQuotaDepleted(quotaSnap, minTokens = MIN_ABAIR_SEGMENT_TOKENS) {
  if (!quotaSnap) return false;
  if (quotaSnap.status && !/^(active|ok)$/i.test(quotaSnap.status)) return true;
  if (quotaSnap.cap > 0 && quotaSnap.left < minTokens) return true;
  return false;
}

async function fetchAbairQuotaSummary(force = false) {
  if (!ABAIR_API_KEY) return null;
  const now = Date.now();
  if (!force && cachedAbairQuota && now - cachedAbairQuotaAt < 15000) {
    return cachedAbairQuota;
  }
  try {
    const res = await fetch(`${ABAIR_BASE}/apikey/status`, {
      headers: { "abair-api-key": ABAIR_API_KEY },
      signal: fetchSignal(6000),
    });
    if (!res.ok) return cachedAbairQuota;
    const data = await res.json();
    const spent = Number(data.tokens_spent_today ?? data.tokensSpentToday ?? data.quota?.tokens_spent_today ?? 0);
    const cap = Number(data.daily_cap ?? data.dailyCap ?? data.quota?.daily_cap ?? 100000);
    const rawLeft = Number(data.tokens_left ?? data.quota?.tokens_left);
    const left = Number.isFinite(rawLeft) ? Math.max(0, rawLeft) : Math.max(0, cap - spent);
    const rawResetSec = Number(data.seconds_until_reset ?? data.quota?.seconds_until_reset);
    const rawStatus = String(data.status || "active");
    const effectiveStatus =
      cap > 0 && left < MIN_ABAIR_SEGMENT_TOKENS ? "exhausted" : rawStatus;
    cachedAbairQuota = {
      tier: String(data.type || data.tier || "Basic").toUpperCase(),
      status: effectiveStatus,
      spent,
      cap,
      left,
      leftMinutesEst: Math.floor(left / (33 * 60)),
      secondsUntilReset: Number.isFinite(rawResetSec) && rawResetSec > 0 ? rawResetSec : null,
      updatedAtMs: Date.now(),
    };
    cachedAbairQuotaAt = Date.now();
    return cachedAbairQuota;
  } catch {
    return cachedAbairQuota;
  }
}

const ADTS_SAMPLE_RATES = [
  96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
];
const FNV64_OFFSET = 0xcbf29ce484222325n;
const FNV64_PRIME = 0x100000001b3n;
const FNV64_MASK = 0xffffffffffffffffn;

function hashAdtsFrameWindow64(audioBytes, frames, startIdx) {
  let h = FNV64_OFFSET;
  for (let k = 0; k < 4; k++) {
    const f = frames[startIdx + k];
    const len = f.payloadEnd - f.payloadStart;
    h = ((h ^ BigInt(len & 0xff)) * FNV64_PRIME) & FNV64_MASK;
    h = ((h ^ BigInt((len >> 8) & 0xff)) * FNV64_PRIME) & FNV64_MASK;
    for (let p = f.payloadStart; p < f.payloadEnd; p++) {
      h = ((h ^ BigInt(audioBytes[p])) * FNV64_PRIME) & FNV64_MASK;
    }
  }
  return h.toString(16).padStart(16, "0");
}

function payloadsEqual(buf, a, b) {
  const lenA = a.payloadEnd - a.payloadStart;
  const lenB = b.payloadEnd - b.payloadStart;
  if (lenA !== lenB) return false;
  for (let i = 0; i < lenA; i++) {
    if (buf[a.payloadStart + i] !== buf[b.payloadStart + i]) return false;
  }
  return true;
}

// Extract up to 4 compact 4-frame ADTS audio fingerprints ([offsetMs, fnv64Hex]) so clients on
// independent Triton HLS sessions can lock onto exact broadcast time (+/-23ms) despite integer-second
// PDT rounding, CDN clock skew, or pause/resume reconnects.
export function extractAdtsFingerprints(audioBytes, maxPoints = 4) {
  const frames = [];
  let pos = 0;
  let sampleRate = 44100;
  while (pos + 7 <= audioBytes.length) {
    if (audioBytes[pos] === 0xff && (audioBytes[pos + 1] & 0xf0) === 0xf0) {
      const protectionAbsent = audioBytes[pos + 1] & 0x01;
      const headerLen = protectionAbsent ? 7 : 9;
      const srIdx = (audioBytes[pos + 2] >> 2) & 0x0f;
      const sr = ADTS_SAMPLE_RATES[srIdx];
      const frameLen =
        ((audioBytes[pos + 3] & 0x03) << 11) |
        (audioBytes[pos + 4] << 3) |
        ((audioBytes[pos + 5] >> 5) & 0x07);
      if (!sr || frameLen <= headerLen || pos + frameLen > audioBytes.length) {
        pos++;
        continue;
      }
      sampleRate = sr;
      frames.push({ payloadStart: pos + headerLen, payloadEnd: pos + frameLen });
      pos += frameLen;
    } else {
      pos++;
    }
  }
  if (frames.length < 4) return [];

  const isDistinctWindow = (idx) => {
    for (let k = 0; k < 4; k++) {
      const f = frames[idx + k];
      if (f.payloadEnd - f.payloadStart < 32) return false;
    }
    return !payloadsEqual(audioBytes, frames[idx], frames[idx + 1]);
  };

  const maxStart = frames.length - 4;
  const targets = [0.15, 0.38, 0.62, 0.85].slice(0, maxPoints);
  const chosen = [];
  const used = new Set();
  for (const frac of targets) {
    const center = Math.max(0, Math.min(maxStart, Math.round(maxStart * frac)));
    let picked = -1;
    for (let d = 0; d <= 24; d++) {
      const c1 = center + d;
      if (c1 <= maxStart && !used.has(c1) && isDistinctWindow(c1)) {
        picked = c1;
        break;
      }
      const c2 = center - d;
      if (d > 0 && c2 >= 0 && !used.has(c2) && isDistinctWindow(c2)) {
        picked = c2;
        break;
      }
    }
    if (picked >= 0) {
      used.add(picked);
      const offsetMs = Math.round((picked * 1024 * 1000) / sampleRate);
      chosen.push([offsetMs, hashAdtsFrameWindow64(audioBytes, frames, picked)]);
    }
  }
  return chosen;
}

function decodeId3Text(buf, start, end) {
  if (start >= end) return "";
  const enc = buf[start];
  const body = buf.subarray(start + 1, end);
  if (enc === 3) return body.toString("utf8").replace(/\0+$/, "").trim();
  if (enc === 1 || enc === 2) {
    // Strip optional UTF-16 BOM and decode best-effort ASCII/UTF-16LE
    const hasBom = body.length >= 2 && ((body[0] === 0xff && body[1] === 0xfe) || (body[0] === 0xfe && body[1] === 0xff));
    const slice = hasBom ? body.subarray(2) : body;
    if (enc === 1 && (!hasBom || body[0] === 0xff)) {
      return slice.toString("utf16le").replace(/\0+$/, "").trim();
    }
    // UTF-16BE: swap bytes into LE
    const swapped = Buffer.alloc(slice.length - (slice.length % 2));
    for (let i = 0; i + 1 < slice.length; i += 2) {
      swapped[i] = slice[i + 1];
      swapped[i + 1] = slice[i];
    }
    return swapped.toString("utf16le").replace(/\0+$/, "").trim();
  }
  return body.toString("latin1").replace(/\0+$/, "").trim();
}

// Parse stacked ID3v2 headers + frames (PRIV pts, TXXX cue_type/ad_id/cue_id/ad_vast, TLEN, TIT2)
// and strip all leading ID3v2 tags so downstream ASR gets clean ADTS AAC audio.
export function parseHlsAacSegment(buf) {
  let id3End = 0;
  let isAd = false;
  let privMs = null;
  let cueId = "";
  let adId = "";
  let tlenMs = null;

  while (
    id3End + 10 <= buf.length &&
    buf[id3End] === 0x49 &&
    buf[id3End + 1] === 0x44 &&
    buf[id3End + 2] === 0x33
  ) {
    const tagStart = id3End;
    const version = buf[tagStart + 3];
    const tagSize =
      ((buf[tagStart + 6] & 0x7f) << 21) |
      ((buf[tagStart + 7] & 0x7f) << 14) |
      ((buf[tagStart + 8] & 0x7f) << 7) |
      (buf[tagStart + 9] & 0x7f);
    const nextEnd = Math.min(buf.length, tagStart + 10 + tagSize);
    if (nextEnd <= tagStart + 10) {
      id3End = Math.min(buf.length, tagStart + 10);
      break;
    }

    let pos = tagStart + 10;
    while (pos + 10 <= nextEnd) {
      if (buf[pos] === 0) break;
      const frameId = buf.subarray(pos, pos + 4).toString("latin1");
      const frameSize =
        version >= 4
          ? ((buf[pos + 4] & 0x7f) << 21) |
            ((buf[pos + 5] & 0x7f) << 14) |
            ((buf[pos + 6] & 0x7f) << 7) |
            (buf[pos + 7] & 0x7f)
          : buf.readUInt32BE(pos + 4);
      const dataStart = pos + 10;
      if (frameSize <= 0 || frameSize > nextEnd - dataStart) break;
      const dataEnd = dataStart + frameSize;

      if (frameId === "PRIV") {
        const nul = buf.indexOf(0, dataStart);
        if (nul >= dataStart && nul < dataEnd) {
          const owner = buf.subarray(dataStart, nul).toString("latin1");
          if (owner === "com.apple.streaming.transportStreamTimestamp" && nul + 1 + 8 <= dataEnd) {
            let pts90k = 0n;
            for (let i = 0; i < 8; i++) {
              pts90k = (pts90k << 8n) | BigInt(buf[nul + 1 + i]);
            }
            privMs = Number(pts90k / 90n);
          }
        }
      } else if (frameId === "TLEN") {
        const val = Number(decodeId3Text(buf, dataStart, dataEnd));
        if (Number.isFinite(val) && val > 0) tlenMs = val;
      } else if (frameId === "TIT2") {
        if (/advertisement/i.test(decodeId3Text(buf, dataStart, dataEnd))) {
          isAd = true;
        }
      } else if (frameId === "TXXX") {
        const enc = buf[dataStart];
        const isUtf16 = enc === 1 || enc === 2;
        let sep = -1;
        if (isUtf16) {
          for (let p = dataStart + 1; p + 1 < dataEnd; p += 2) {
            if (buf[p] === 0 && buf[p + 1] === 0) {
              sep = p;
              break;
            }
          }
        } else {
          sep = buf.indexOf(0, dataStart + 1);
          if (sep >= dataEnd) sep = -1;
        }
        if (sep > dataStart) {
          const desc = decodeId3Text(buf, dataStart, sep).toLowerCase();
          const valStart = sep + (isUtf16 ? 2 : 1);
          const valBuf = Buffer.concat([Buffer.from([enc]), buf.subarray(valStart, dataEnd)]);
          const val = decodeId3Text(valBuf, 0, valBuf.length);
          if (desc === "ad_vast" || (desc === "cue_type" && /^ad$/i.test(val))) {
            isAd = true;
          } else if (desc === "cue_id" && val) {
            cueId = val;
          } else if (desc === "ad_id" && val) {
            adId = val;
          }
        }
      }
      pos = dataEnd;
    }

    if (!isAd && nextEnd > tagStart + 10) {
      const id3Text = buf.subarray(tagStart, nextEnd).toString("latin1");
      if (
        id3Text.includes("ad_vast") ||
        /cue_type[^\x20-\x7e]*ad\b/i.test(id3Text) ||
        /advertisement/i.test(id3Text)
      ) {
        isAd = true;
      }
    }
    id3End = nextEnd;
  }

  return {
    isAd,
    privMs,
    cueId,
    adId,
    tlenMs,
    id3Bytes: id3End,
    audioBytes: buf.subarray(id3End),
  };
}

// Tracks Triton Digital pre-roll ads per HLS session using cue_id/ad_id + TLEN + PRIV PTS.
// Triton leaves #EXTINF:...,Advertisement and ID3 ad_vast/cue_type=ad frozen on live broadcast
// segments indefinitely after a pre-roll ad finishes, so ads must expire once TLEN elapses.
export function createTritonAdTracker() {
  const MAX_EXPIRED_AD_KEYS = 200;
  let activeAdKey = "";
  let activeAdEndPtsMs = null;
  let activeAdSegmentsSeen = 0;
  let activeAdMaxSegments = 4;
  let hasSeenAnySegment = false;
  const expiredAdKeys = new Set();

  const rememberExpired = (key) => {
    if (!key) return;
    expiredAdKeys.delete(key);
    expiredAdKeys.add(key);
    while (expiredAdKeys.size > MAX_EXPIRED_AD_KEYS) {
      const oldest = expiredAdKeys.keys().next().value;
      if (oldest === undefined) break;
      expiredAdKeys.delete(oldest);
    }
  };

  return {
    reset() {
      activeAdKey = "";
      activeAdEndPtsMs = null;
      activeAdSegmentsSeen = 0;
      activeAdMaxSegments = 4;
      hasSeenAnySegment = false;
      expiredAdKeys.clear();
    },
    isSegmentActiveAd({ isAdTitle, parsed, durSec = 9.98458, isDiscontinuity = false }) {
      const isFirst = !hasSeenAnySegment;
      hasSeenAnySegment = true;
      const hasAdTag = Boolean(isAdTitle || parsed.isAd);
      if (!hasAdTag) {
        if (activeAdKey) {
          rememberExpired(activeAdKey);
          activeAdKey = "";
          activeAdEndPtsMs = null;
        }
        return false;
      }

      const adKey = parsed.cueId || parsed.adId || "default_ad";
      // On an explicit HLS discontinuity, allow a fresh ID-less ad break to track cleanly
      if (isDiscontinuity && adKey === "default_ad" && activeAdKey === "default_ad") {
        activeAdKey = "";
        activeAdEndPtsMs = null;
        activeAdSegmentsSeen = 0;
      }
      if (expiredAdKeys.has(adKey)) {
        return false;
      }

      const durationMs = Math.max(10000, Math.min(90000, parsed.tlenMs || 35000));
      const ptsMs = parsed.privMs;
      const segDurMs = Math.max(1000, Math.round((durSec || 9.98458) * 1000));

      if (adKey !== activeAdKey) {
        if (activeAdKey) rememberExpired(activeAdKey);
        activeAdKey = adKey;
        activeAdSegmentsSeen = 1;
        activeAdMaxSegments = Math.max(1, Math.round(durationMs / segDurMs));
        if (ptsMs !== null && Number.isFinite(ptsMs)) {
          const elapsedIntoFirst = isFirst && ptsMs >= 0 && ptsMs < durationMs ? ptsMs : 0;
          activeAdEndPtsMs = (ptsMs - elapsedIntoFirst) + durationMs;
        } else {
          activeAdEndPtsMs = null;
        }
        return true;
      }

      activeAdSegmentsSeen++;
      const expiredByPts =
        ptsMs !== null &&
        Number.isFinite(ptsMs) &&
        activeAdEndPtsMs !== null &&
        ptsMs >= activeAdEndPtsMs - 1500;
      const expiredByCount = activeAdEndPtsMs === null && activeAdSegmentsSeen > activeAdMaxSegments;

      if (expiredByPts || expiredByCount) {
        rememberExpired(adKey);
        activeAdKey = "";
        activeAdEndPtsMs = null;
        return false;
      }
      return true;
    },
  };
}

// Parse HLS media playlist into UTC-anchored segments using per-segment #EXT-X-PROGRAM-DATE-TIME,
// #EXT-X-DISCONTINUITY, and #EXT-X-MEDIA-SEQUENCE.
// Pass sessionClock ({ knownStartBySeq: Map<number, number>, lastSeq: number, lastEndUtcMs: number })
// so refreshes where Triton omits #EXT-X-PROGRAM-DATE-TIME continue sample-exact from the session anchor,
// while post-ad discontinuities with a fresh PDT re-anchor without double-counting pre-roll ads.
export function parseHlsMediaPlaylist(playlistText, playlistUrl, sessionClock = null) {
  const lines = String(playlistText || "").split(/\r?\n/);
  const mediaSeqMatch = playlistText.match(/#EXT-X-MEDIA-SEQUENCE:(\d+)/);
  const mediaSeq = mediaSeqMatch ? Number(mediaSeqMatch[1]) : 0;

  let hasProgramDateTime = false;
  let pendingPdtMs = NaN;
  let pendingDiscontinuity = false;
  let pendingDurSec = 0;
  let pendingIsAdTitle = false;
  const rawItems = [];
  let idx = 0;

  for (const rawLine of lines) {
    const line = rawLine.trim();
    if (!line) continue;
    if (line.startsWith("#EXT-X-PROGRAM-DATE-TIME:")) {
      const parsed = Date.parse(line.slice("#EXT-X-PROGRAM-DATE-TIME:".length).trim());
      if (Number.isFinite(parsed)) {
        pendingPdtMs = parsed;
        hasProgramDateTime = true;
      }
      continue;
    }
    if (line === "#EXT-X-DISCONTINUITY") {
      pendingDiscontinuity = true;
      continue;
    }
    if (line.startsWith("#EXTINF:")) {
      const rest = line.slice("#EXTINF:".length);
      const commaIdx = rest.indexOf(",");
      pendingDurSec = parseFloat(commaIdx >= 0 ? rest.slice(0, commaIdx) : rest) || 0;
      const title = commaIdx >= 0 ? rest.slice(commaIdx + 1).trim() : "";
      pendingIsAdTitle = /advertisement|\bad\b/i.test(title);
      continue;
    }
    if (line.startsWith("#")) continue;

    rawItems.push({
      seq: mediaSeq + idx,
      name: line,
      url: new URL(line, playlistUrl).toString(),
      durSec: pendingDurSec,
      isAdTitle: pendingIsAdTitle,
      explicitPdtMs: pendingPdtMs,
      isDiscontinuity: pendingDiscontinuity,
    });
    idx++;
    pendingPdtMs = NaN;
    pendingDiscontinuity = false;
    pendingDurSec = 0;
    pendingIsAdTitle = false;
  }

  // Establish initial timeline cursor for item 0 from sessionClock, item 0's PDT, or back-calculated from first PDT
  let cursorMs = NaN;
  if (rawItems.length > 0) {
    const first = rawItems[0];
    const knownFirst = sessionClock?.knownStartBySeq.get(first.seq);
    if (Number.isFinite(knownFirst) && !first.isDiscontinuity) {
      if (Number.isFinite(first.explicitPdtMs) && Math.abs(first.explicitPdtMs - knownFirst) > 2500) {
        cursorMs = first.explicitPdtMs;
      } else {
        cursorMs = knownFirst;
      }
    } else if (Number.isFinite(first.explicitPdtMs)) {
      cursorMs = first.explicitPdtMs;
    } else if (sessionClock && Number.isFinite(sessionClock.lastEndUtcMs) && sessionClock.lastSeq >= 0) {
      const gapSegs = first.seq - (sessionClock.lastSeq + 1);
      const avgDurMs = (first.durSec || 9.98458) * 1000;
      cursorMs = sessionClock.lastEndUtcMs + gapSegs * avgDurMs;
    } else {
      const pdtIdx = rawItems.findIndex((it) => Number.isFinite(it.explicitPdtMs));
      if (pdtIdx > 0) {
        let backDurMs = 0;
        for (let k = 0; k < pdtIdx; k++) {
          backDurMs += (rawItems[k].durSec || 9.98458) * 1000;
        }
        cursorMs = rawItems[pdtIdx].explicitPdtMs - backDurMs;
      }
    }
  }

  const segments = [];
  for (let i = 0; i < rawItems.length; i++) {
    const item = rawItems[i];
    const durMs = (item.durSec || 9.98458) * 1000;
    const knownStart = sessionClock?.knownStartBySeq.get(item.seq);
    let startExact = cursorMs;

    if (i > 0) {
      if (Number.isFinite(knownStart) && !item.isDiscontinuity) {
        if (Number.isFinite(item.explicitPdtMs) && Math.abs(item.explicitPdtMs - knownStart) > 2500) {
          startExact = item.explicitPdtMs;
        } else {
          startExact = knownStart;
        }
      } else if (Number.isFinite(item.explicitPdtMs)) {
        // Re-anchor on discontinuity or large clock jump (>2s); ignore +/-1s integer-second rounding jitter
        if (!Number.isFinite(startExact) || item.isDiscontinuity || Math.abs(item.explicitPdtMs - startExact) > 2000) {
          startExact = item.explicitPdtMs;
        }
      }
    }

    if (!Number.isFinite(startExact)) {
      startExact = Date.now();
    }
    const endExact = startExact + durMs;
    cursorMs = endExact;

    if (sessionClock && Number.isFinite(startExact)) {
      sessionClock.knownStartBySeq.set(item.seq, startExact);
      if (item.seq > sessionClock.lastSeq) {
        sessionClock.lastSeq = item.seq;
        sessionClock.lastEndUtcMs = endExact;
      }
      if (sessionClock.knownStartBySeq.size > 300) {
        const oldestKey = sessionClock.knownStartBySeq.keys().next().value;
        sessionClock.knownStartBySeq.delete(oldestKey);
      }
    }
    segments.push({
      seq: item.seq,
      name: item.name,
      url: item.url,
      durSec: item.durSec,
      isAdTitle: item.isAdTitle,
      isDiscontinuity: item.isDiscontinuity,
      startUtcMs: Math.round(startExact),
      endUtcMs: Math.round(endExact),
    });
  }

  return { mediaSeq, hasProgramDateTime, segments };
}

export async function resolveChildPlaylistUrl(masterUrl) {
  const res = await fetch(masterUrl, {
    headers: { "User-Agent": "CloisFeicGaeilgePublisher/1.0" },
    signal: fetchSignal(10000),
  });
  if (!res.ok) throw new Error(`Master playlist HTTP ${res.status}`);
  const text = await res.text();
  if (text.includes("#EXTINF:")) {
    return res.url || masterUrl;
  }
  const childLine = text
    .split(/\r?\n/)
    .map((l) => l.trim())
    .find((l) => l && !l.startsWith("#"));
  if (!childLine) throw new Error("No child playlist URL found in master manifest");
  return new URL(childLine, res.url || masterUrl).toString();
}

async function waitGeminiSpacing(signal = null) {
  const now = Date.now();
  const target = Math.max(now, nextGeminiStartMs);
  nextGeminiStartMs = target + 350;
  const waitMs = target - now;
  if (waitMs > 0) {
    await sleepAbortable(waitMs, signal);
  }
}

export function nextModelCooldownMs(model) {
  const prevCount = modelBackoffCount.get(model) || 0;
  const nextCount = Math.min(5, prevCount + 1);
  modelBackoffCount.set(model, nextCount);
  const baseMs = Math.min(300000, 15000 * (2 ** (nextCount - 1)));
  const jitterMs = Math.floor(Math.random() * 3000);
  return baseMs + jitterMs;
}

async function callGemini(bodyObj, signal = null) {
  assertPublisherGeminiBudget();
  await waitGeminiSpacing(signal);
  if (shutdownController.signal.aborted || signal?.aborted) {
    throw new Error("Gemini request aborted");
  }
  const now = Date.now();
  const active = GEMINI_FALLBACK_MODELS.filter((m) => (rateLimitedModels.get(m) || 0) < now);
  if (active.length === 0) {
    const earliest = Math.min(...GEMINI_FALLBACK_MODELS.map((m) => rateLimitedModels.get(m) || now + 15000));
    const retryAfterMs = Math.max(1000, earliest - now);
    const err = new Error(`All Gemini models in cooldown; retry in ${Math.ceil(retryAfterMs / 1000)}s`);
    err.source = "gemini";
    err.httpStatus = 429;
    err.isRateLimit = true;
    err.retryAfterMs = retryAfterMs;
    throw err;
  }
  let firstErr = "";
  let lastErr = "No Gemini model succeeded";
  let lastStatus = 0;

  for (const model of active) {
    if (shutdownController.signal.aborted || signal?.aborted) {
      throw new Error("Gemini request aborted");
    }
    try {
      const reqBody = bodyObj?.generationConfig && !bodyObj.generationConfig.thinkingConfig
        ? {
            ...bodyObj,
            generationConfig: {
              ...bodyObj.generationConfig,
              ...(/^gemini-3/i.test(model)
                ? { thinkingConfig: { thinkingLevel: "minimal" } }
                : /^gemini-2\.5-|flash-lite-latest/i.test(model)
                  ? { thinkingConfig: { thinkingBudget: 0 } }
                  : {}),
            },
          }
        : bodyObj;
      const res = await fetch(
        `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(model)}:generateContent`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": GEMINI_API_KEY,
          },
          body: JSON.stringify(reqBody),
          signal: fetchSignal(15000, signal),
        }
      );
      if (res.ok) {
        modelBackoffCount.delete(model);
        const json = await res.json();
        recordPublisherGeminiUsage(json.usageMetadata);
        return json;
      }
      const errText = await res.text();
      lastStatus = res.status;
      lastErr = `Gemini (${model}) HTTP ${res.status}: ${errText.slice(0, 180)}`;
      if (!firstErr) firstErr = lastErr;
      if (res.status === 404) {
        rateLimitedModels.set(model, Date.now() + 3600000);
        continue;
      }
      if (res.status === 429 || res.status === 503) {
        if (/spend.?cap|monthly spending cap/i.test(errText)) {
          const capUntil = Date.now() + 3600000;
          for (const m of GEMINI_FALLBACK_MODELS) rateLimitedModels.set(m, capUntil);
          const capErr = new Error(lastErr);
          capErr.source = "gemini";
          capErr.httpStatus = res.status;
          capErr.isRateLimit = true;
          capErr.isSpendCap = true;
          throw capErr;
        }
        rateLimitedModels.set(model, Date.now() + nextModelCooldownMs(model));
        continue;
      }
      const fatal = new Error(lastErr);
      fatal.source = "gemini";
      fatal.httpStatus = res.status;
      throw fatal;
    } catch (err) {
      if (err?.isSpendCap || err?.isBudgetCap || (err?.source === "gemini" && err?.httpStatus && err.httpStatus !== 429 && err.httpStatus !== 503)) {
        throw err;
      }
      lastErr = err?.message || String(err);
      if (!firstErr) firstErr = lastErr;
      rateLimitedModels.set(model, Date.now() + nextModelCooldownMs(model));
    }
  }
  const combinedMsg = firstErr && firstErr !== lastErr ? `${firstErr} | last: ${lastErr}` : lastErr;
  const err = new Error(combinedMsg);
  err.source = "gemini";
  err.httpStatus = lastStatus;
  err.isRateLimit = lastStatus === 429 || lastStatus === 503 || /429|rate.?limit|spend.?cap/i.test(combinedMsg);
  throw err;
}

export async function detectSpokenIrish(audioBuf, mimeType, durationSec = 10, signal = null) {
  const durLabel = Number(durationSec || 10).toFixed(1);
  const json = await callGemini({
    contents: [
      {
        parts: [
          { inlineData: { mimeType, data: audioBuf.toString("base64") } },
          {
            text:
              `Classify this ${durLabel}-second Irish radio clip.\n` +
              `Set "hasSpokenIrish": true if ANY part of the clip (even just the last 1-2 seconds after a song fades out, or a presenter talking over a music bed/outro) contains a human SPEAKING Irish (Gaeilge) talk/news/interview/announcement/advertisement (even with background music or occasional English names).\n` +
              `Set "hasSpokenIrish": false ONLY if the ENTIRE clip is singing/song lyrics, instrumental music, a musical jingle without speech, silence, or purely spoken English.\n` +
              `If "hasSpokenIrish" is true, also estimate when the spoken Irish starts and ends within 0.0 to ${durLabel} seconds ("speechStartSec" and "speechEndSec", to 1 decimal place), excluding leading or trailing music-only / silence-only sections. If speech spans the whole clip, return 0.0 and ${durLabel}.\n` +
              `Return ONLY valid JSON: {"hasSpokenIrish": boolean, "category": "spoken_irish" | "music" | "spoken_english" | "silence", "speechStartSec": number, "speechEndSec": number}`,
          },
        ],
      },
    ],
    generationConfig: {
      responseMimeType: "application/json",
      temperature: 0.0,
      maxOutputTokens: 180,
    },
  }, signal);
  const raw = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
  try {
    const parsed = JSON.parse(raw);
    const sStart = Number(parsed.speechStartSec);
    const sEnd = Number(parsed.speechEndSec);
    const category = parsed.category || (parsed.hasSpokenIrish === false ? "music" : "spoken_irish");
    const isNonSpeechCategory = /^(music|silence|spoken_english)$/i.test(String(category));
    return {
      hasSpokenIrish: parsed.hasSpokenIrish !== false && !isNonSpeechCategory,
      category,
      speechStartSec: Number.isFinite(sStart) ? sStart : null,
      speechEndSec: Number.isFinite(sEnd) ? sEnd : null,
    };
  } catch {
    return { hasSpokenIrish: true, category: "spoken_irish", speechStartSec: null, speechEndSec: null };
  }
}

// Compute safe UTC [speechStartUtcMs, speechEndUtcMs] within a segment so word highlighting
// tracks actual spoken Irish at natural pace instead of stretching across leading/trailing music.
export function computeSpeechSpanUtcMs({
  startUtcMs,
  endUtcMs,
  speechStartSec = null,
  speechEndSec = null,
  gaText = "",
  prevIsMusic = false,
  nextIsMusic = false,
}) {
  const segDurMs = Math.max(1000, Math.round(endUtcMs - startUtcMs));
  const letters = String(gaText || "").replace(/[^\p{L}\p{N}]+/gu, "").length;
  const minPlausibleDurMs = Math.min(segDurMs, Math.max(1200, Math.round(letters * 52)));
  const naturalDurMs = Math.min(segDurMs, Math.max(1500, Math.round(letters * 82 + 500)));

  let sMs = Number.isFinite(speechStartSec) ? Math.round(speechStartSec * 1000) : 0;
  let eMs = Number.isFinite(speechEndSec) ? Math.round(speechEndSec * 1000) : segDurMs;
  sMs = Math.max(0, Math.min(segDurMs, sMs));
  eMs = Math.max(0, Math.min(segDurMs, eMs));

  if (eMs <= sMs + 300) {
    sMs = 0;
    eMs = segDurMs;
  }

  // Snap edges within 0.8s so continuous speech segments flow seamlessly without dead gaps
  if (sMs < 800) sMs = 0;
  if (eMs > segDurMs - 800) eMs = segDurMs;

  // Fallback for sparse segments right after or before music if Gemini returned the full 0..10s clip
  if (sMs === 0 && eMs === segDurMs && letters > 0 && naturalDurMs < segDurMs - 1800) {
    if (prevIsMusic && !nextIsMusic) {
      sMs = Math.max(0, segDurMs - naturalDurMs);
    } else if (nextIsMusic && !prevIsMusic) {
      eMs = Math.min(segDurMs, naturalDurMs);
    }
  }

  // Enforce minimum plausible speaking duration so words never race unreadably fast
  if (eMs - sMs < minPlausibleDurMs) {
    if (sMs === 0) {
      eMs = Math.min(segDurMs, minPlausibleDurMs);
    } else if (eMs === segDurMs) {
      sMs = Math.max(0, segDurMs - minPlausibleDurMs);
    } else {
      const mid = (sMs + eMs) / 2;
      sMs = Math.max(0, Math.round(mid - minPlausibleDurMs / 2));
      eMs = Math.min(segDurMs, sMs + minPlausibleDurMs);
      sMs = Math.max(0, eMs - minPlausibleDurMs);
    }
  }

  return {
    speechStartUtcMs: startUtcMs + sMs,
    speechEndUtcMs: startUtcMs + eMs,
  };
}

function isAbairQuotaOrAuthError(status, message = "", data = null) {
  const combined = `${message || ""} ${data?.message || ""} ${data?.error || ""} ${data?.detail || ""}`.toLowerCase();
  if (status === 402 || status === 429) return true;
  if (/(quota|daily.?cap|token.?limit|out of tokens|limit exceeded|cap reached|insufficient|exhausted|rate.?limit)/i.test(combined)) {
    return true;
  }
  return status === 401 || status === 403;
}

export function normalizeAbairSubtitlesTranscript(rawTranscript, durationSec = 10) {
  const maxSec = Math.max(0.5, Number(durationSec) || 10);
  if (!Array.isArray(rawTranscript) || rawTranscript.length === 0) {
    return { text: "", utterances: [] };
  }
  const utterances = [];
  for (let i = 0; i < rawTranscript.length; i++) {
    const seg = rawTranscript[i];
    const text = String(seg?.text || "").trim();
    if (!text) continue;
    const rawStart = Number(seg?.startTimeSeconds);
    const rawEnd = Number(seg?.endTimeSeconds);
    const startSec = Number.isFinite(rawStart) ? Math.max(0, Math.min(maxSec, rawStart)) : 0;
    const endSec = Number.isFinite(rawEnd)
      ? Math.max(startSec + 0.05, Math.min(maxSec, rawEnd))
      : maxSec;
    utterances.push({
      startSec: Number(startSec.toFixed(3)),
      endSec: Number(Math.min(maxSec, endSec).toFixed(3)),
      text,
      speaker: String(seg?.speaker || "").trim(),
    });
  }
  utterances.sort((a, b) => a.startSec - b.startSec);
  const text = utterances.map((u) => u.text).join(" ").trim();
  return { text, utterances };
}

let abairSubtitlesQueue = Promise.resolve();

function enqueueAbairSubtitles(fn, signal = null) {
  const run = abairSubtitlesQueue.then(async () => {
    if (shutdownController.signal.aborted || signal?.aborted) {
      throw new Error("ABAIR subtitles request aborted");
    }
    return await fn();
  });
  abairSubtitlesQueue = run.catch(() => {});
  return run;
}

async function deleteAbairSubtitleJob(jobId, fileName) {
  if (jobId === undefined || jobId === null || jobId === "") return;
  try {
    await fetch(`${ABAIR_BASE}/subtitles/delete`, {
      method: "POST",
      headers: {
        "abair-api-key": ABAIR_API_KEY,
        "Content-Type": "application/json",
      },
      body: JSON.stringify({ id: jobId, name: fileName }),
      signal: AbortSignal.timeout(2500),
    });
  } catch {}
}

async function transcribeWithAbairSubtitles(audioBuf, fileName, mimeType, durationSec = 10, signal = null) {
  // Serialize /v4/subtitles jobs (1 in-flight per API key) because ABAIR's async Fotheidil
  // queue stalls when multiple jobs are submitted concurrently while solo jobs finish in ~4-6s.
  return enqueueAbairSubtitles(async () => {
    const form = new FormData();
    form.append("file", new Blob([audioBuf], { type: mimeType }), fileName);
    form.append("fileName", fileName);
    const postRes = await fetch(`${ABAIR_BASE}/subtitles`, {
      method: "POST",
      headers: { "abair-api-key": ABAIR_API_KEY },
      body: form,
      signal: fetchSignal(10000, signal),
    });
    const postData = await postRes.json().catch(() => ({}));
    if (!postRes.ok) {
      const msg = postData?.message || postData?.error || `ABAIR /subtitles HTTP ${postRes.status}`;
      const err = new Error(msg);
      err.source = "abair";
      err.httpStatus = postRes.status;
      err.isQuotaError = isAbairQuotaOrAuthError(postRes.status, msg, postData);
      throw err;
    }
    const jobId = postData?.id;
    if (jobId === undefined || jobId === null || jobId === "") {
      const err = new Error("ABAIR /subtitles returned no job id");
      err.source = "abair";
      throw err;
    }

    try {
      const pollDeadlineMs = Date.now() + 12000;
      let finalStatus = null;
      let earlyTranscript = null;
      while (Date.now() < pollDeadlineMs) {
        await sleepAbortable(400, signal);
        if (shutdownController.signal.aborted || signal?.aborted) {
          throw new Error("ABAIR subtitles poll aborted");
        }
        const pRes = await fetch(`${ABAIR_BASE}/subtitles/${encodeURIComponent(String(jobId))}`, {
          headers: { "abair-api-key": ABAIR_API_KEY },
          signal: fetchSignal(6000, signal),
        });
        const pData = await pRes.json().catch(() => ({}));
        if (!pRes.ok) {
          const msg = pData?.message || pData?.error || `ABAIR /subtitles status HTTP ${pRes.status}`;
          const err = new Error(msg);
          err.source = "abair";
          err.httpStatus = pRes.status;
          err.isQuotaError = isAbairQuotaOrAuthError(pRes.status, msg, pData);
          throw err;
        }
        finalStatus = pData;
        if (pData.status === "completed") break;
        if (pData.status === "error") {
          const err = new Error(pData?.error || "ABAIR /subtitles job failed");
          err.source = "abair";
          throw err;
        }
        // Once ASR reaches 100%, probe /transcript immediately instead of waiting on unused .webm
        // audio extraction (which can stall at ext=99 even after recognition finished).
        if (Number(pData.recognition_progress) >= 100) {
          const earlyRes = await fetch(`${ABAIR_BASE}/subtitles/${encodeURIComponent(String(jobId))}/transcript`, {
            headers: { "abair-api-key": ABAIR_API_KEY },
            signal: fetchSignal(6000, signal),
          });
          if (earlyRes.ok) {
            const earlyData = await earlyRes.json().catch(() => null);
            if (earlyData && Array.isArray(earlyData.transcript)) {
              earlyTranscript = earlyData;
              break;
            }
          } else if (earlyRes.status !== 409) {
            const errData = await earlyRes.json().catch(() => ({}));
            const msg = errData?.message || errData?.error || `ABAIR /subtitles transcript HTTP ${earlyRes.status}`;
            const err = new Error(msg);
            err.source = "abair";
            err.httpStatus = earlyRes.status;
            err.isQuotaError = isAbairQuotaOrAuthError(earlyRes.status, msg, errData);
            throw err;
          }
        }
      }

      if (!earlyTranscript && finalStatus?.status !== "completed") {
        const err = new Error(
          `ABAIR /subtitles poll timed out (status=${finalStatus?.status ?? "none"}, ` +
          `ext=${finalStatus?.audio_extraction_progress ?? "?"}, rec=${finalStatus?.recognition_progress ?? "?"})`
        );
        err.source = "abair";
        throw err;
      }

      let tData = earlyTranscript;
      if (!tData) {
        const tRes = await fetch(`${ABAIR_BASE}/subtitles/${encodeURIComponent(String(jobId))}/transcript`, {
          headers: { "abair-api-key": ABAIR_API_KEY },
          signal: fetchSignal(6000, signal),
        });
        tData = await tRes.json().catch(() => ({}));
        if (!tRes.ok) {
          const msg = tData?.message || tData?.error || `ABAIR /subtitles transcript HTTP ${tRes.status}`;
          const err = new Error(msg);
          err.source = "abair";
          err.httpStatus = tRes.status;
          err.isQuotaError = isAbairQuotaOrAuthError(tRes.status, msg, tData);
          throw err;
        }
      }

      const norm = normalizeAbairSubtitlesTranscript(tData?.transcript, durationSec);
      return { text: norm.text, utterances: norm.utterances, source: "subtitles" };
    } finally {
      await deleteAbairSubtitleJob(jobId, fileName);
    }
  }, signal);
}

async function transcribeWithAbairBatch(audioBuf, fileName, mimeType, signal = null) {
  for (let attempt = 0; attempt < 2; attempt++) {
    if (shutdownController.signal.aborted || signal?.aborted) {
      throw new Error("ABAIR request aborted");
    }
    try {
      const form = new FormData();
      form.append("file", new Blob([audioBuf], { type: mimeType }), fileName);
      form.append("captpunct", "true");
      const res = await fetch(`${ABAIR_BASE}/recognition/batch`, {
        method: "POST",
        headers: { "abair-api-key": ABAIR_API_KEY },
        body: form,
        signal: fetchSignal(18000, signal),
      });
      const data = await res.json().catch(() => ({}));
      if (!res.ok) {
        const msg = data?.message || data?.error || `ABAIR HTTP ${res.status}`;
        const err = new Error(msg);
        err.source = "abair";
        err.httpStatus = res.status;
        err.isQuotaError = isAbairQuotaOrAuthError(res.status, msg, data);
        throw err;
      }
      return { text: String(data.text || "").trim(), utterances: [], source: "batch" };
    } catch (err) {
      if (shutdownController.signal.aborted || signal?.aborted) throw err;
      if (err && !err.source) err.source = "abair";
      if (attempt === 0 && !err?.isQuotaError && (!err?.httpStatus || err.httpStatus >= 500)) {
        await sleepAbortable(600, signal);
        continue;
      }
      throw err;
    }
  }
  return { text: "", utterances: [], source: "batch" };
}

async function transcribeWithAbair(audioBuf, fileName, mimeType, durationSec = 10, signal = null) {
  try {
    return await transcribeWithAbairSubtitles(audioBuf, fileName, mimeType, durationSec, signal);
  } catch (subErr) {
    if (shutdownController.signal.aborted || signal?.aborted || subErr?.isQuotaError) {
      throw subErr;
    }
    console.warn(
      `ABAIR /subtitles fallback to /recognition/batch (${fileName}): ${subErr?.message || subErr}`
    );
    return await transcribeWithAbairBatch(audioBuf, fileName, mimeType, signal);
  }
}

export function formatUtterancesForTranslation(gaText, utterances = []) {
  if (!Array.isArray(utterances) || utterances.length < 2) {
    return { text: gaText, hasMultiSpeaker: false };
  }
  const speakerSet = new Set();
  const turns = [];
  let lastSpeaker = "";
  for (const u of utterances) {
    const t = String(u?.text || "").trim();
    if (!t) continue;
    const sp = String(u?.speaker || "").trim() || lastSpeaker;
    if (sp) speakerSet.add(sp);
    if (turns.length === 0 || (sp && sp !== lastSpeaker)) {
      turns.push(t);
      if (sp) lastSpeaker = sp;
    } else {
      turns[turns.length - 1] = `${turns[turns.length - 1]} ${t}`;
    }
  }
  if (speakerSet.size < 2 || turns.length < 2) {
    return { text: gaText, hasMultiSpeaker: false };
  }
  return {
    text: turns.map((line) => `— ${line}`).join("\n"),
    hasMultiSpeaker: true,
  };
}

function trimTailForContext(text, maxChars = MAX_OLDER_CONTEXT_CHARS) {
  const clean = String(text || "").trim().replace(/\s+/g, " ");
  if (clean.length <= maxChars) return clean;
  const sliced = clean.slice(clean.length - maxChars);
  const firstSpace = sliced.indexOf(" ");
  return firstSpace > 0 && firstSpace < 24 ? sliced.slice(firstSpace + 1).trim() : sliced.trim();
}

export function selectTranslationContext(
  recentSpeechCards,
  { curStartUtcMs, curIsAd = false, nowMs = Date.now() } = {}
) {
  if (curIsAd || !Array.isArray(recentSpeechCards) || recentSpeechCards.length === 0) {
    return { priorContext: [], allowPrevStitch: false, stitchTargetStartUtcMs: 0 };
  }
  const prev1 = recentSpeechCards[recentSpeechCards.length - 1];
  if (
    !prev1 ||
    prev1.isAd ||
    !String(prev1.ga || "").trim() ||
    !String(prev1.en || "").trim() ||
    !Number.isFinite(prev1.endUtcMs) ||
    !Number.isFinite(curStartUtcMs)
  ) {
    return { priorContext: [], allowPrevStitch: false, stitchTargetStartUtcMs: 0 };
  }
  const gap1Ms = curStartUtcMs - prev1.endUtcMs;
  if (gap1Ms < -1000 || gap1Ms > TRANSLATION_CONTEXT_MAX_GAP_MS) {
    return { priorContext: [], allowPrevStitch: false, stitchTargetStartUtcMs: 0 };
  }

  const priorContext = [];
  const prev2 = recentSpeechCards.length >= 2 ? recentSpeechCards[recentSpeechCards.length - 2] : null;
  if (
    prev2 &&
    !prev2.isAd &&
    String(prev2.ga || "").trim() &&
    String(prev2.en || "").trim() &&
    Number.isFinite(prev2.endUtcMs) &&
    Number.isFinite(prev1.startUtcMs)
  ) {
    const gap2Ms = prev1.startUtcMs - prev2.endUtcMs;
    if (gap2Ms >= -1000 && gap2Ms <= TRANSLATION_CONTEXT_MAX_GAP_MS) {
      priorContext.push(prev2);
    }
  }
  priorContext.push(prev1);

  const prevAgeMs = nowMs - prev1.endUtcMs;
  const allowPrevStitch =
    !prev1.hasMultiSpeaker &&
    Number.isFinite(prev1.startUtcMs) &&
    prev1.startUtcMs > 0 &&
    prevAgeMs <= PREV_STITCH_MAX_END_AGE_MS;

  return {
    priorContext,
    allowPrevStitch,
    stitchTargetStartUtcMs: allowPrevStitch ? prev1.startUtcMs : 0,
  };
}

export function buildTranslationPrompt({
  gaText,
  utterances = [],
  priorContext = [],
  allowPrevStitch = false,
}) {
  const { text: promptInput, hasMultiSpeaker } = formatUtterancesForTranslation(gaText, utterances);
  const validPrior = Array.isArray(priorContext)
    ? priorContext.filter((c) => c && String(c.ga || "").trim() && String(c.en || "").trim())
    : [];

  if (validPrior.length === 0) {
    const prompt = hasMultiSpeaker
      ? `Translate Irish radio dialogue to natural English. Keep each speaker turn on its own line starting with "— ". Use complete English words only (never end mid-word). Keep normal punctuation for complete sentences; if the final turn clearly ends mid-clause, leave it open without guessing an ending. JSON only: {"en":"string"}\n\n${promptInput}`
      : `Translate Irish radio to natural English. Use complete English words only (never end mid-word). Keep normal punctuation for complete sentences; if the Irish clearly ends mid-clause, leave the English open without guessing an ending. JSON only: {"en":"string"}\n\n${promptInput}`;
    return { prompt, hasMultiSpeaker, allowPrevStitch: false };
  }

  const prev1 = validPrior[validPrior.length - 1];
  const prev2 = validPrior.length >= 2 ? validPrior[validPrior.length - 2] : null;
  const contextLines = ["PREVIOUS CONTEXT (already shown — do NOT repeat in \"en\"):"];
  if (prev2) {
    contextLines.push("[Earlier]");
    contextLines.push(`GA: ${trimTailForContext(prev2.ga)}`);
    contextLines.push(`EN: ${trimTailForContext(prev2.en)}`);
  }
  contextLines.push("[Previous card]");
  contextLines.push(`GA: ${String(prev1.ga).trim()}`);
  contextLines.push(`EN: ${String(prev1.en).trim()}`);

  const useStitch = Boolean(allowPrevStitch);
  const rules = [
    `1. Do NOT repeat content already translated in [Previous card]'s EN.`,
    `2. Keep names, pronouns, tense, and phrasing consistent with previous context.`,
    `3. Use complete English words only (never split an English word across cards or start/end mid-word).`,
    `4. Start "en" lowercase (unless a proper noun or "I") ONLY when [Previous card]'s EN ended mid-sentence without ".", "?", or "!" and CURRENT IRISH continues that clause; if [Previous card]'s EN ended with ".", "?", or "!", capitalize the start of "en" normally.`,
    `5. Keep normal punctuation for complete sentences; if CURRENT IRISH clearly ends mid-clause, leave "en" open without guessing an ending or adding a period.`,
  ];
  if (hasMultiSpeaker) {
    rules.push(`6. Keep each speaker turn in "en" on its own line starting with "— ".`);
  }
  if (useStitch) {
    const ruleNum = rules.length + 1;
    rules.push(
      `${ruleNum}. Set "prevEn" to a revised version of [Previous card]'s EN if CURRENT IRISH completes its interrupted sentence/idiom, fixes its phrasing, or [Previous card]'s EN ends with a stray period before a mid-sentence continuation (keep earlier sentences of [Previous card] intact and avoid repeating content from "en"); otherwise return "prevEn": "".`
    );
  }

  const schemaHint = useStitch
    ? `JSON only: {"en":"string","prevEn":"string"}`
    : `JSON only: {"en":"string"}`;
  const prompt =
    `Translate CURRENT IRISH from live Irish radio to natural English ("en"), continuing seamlessly from [Previous card].\n` +
    `Rules:\n${rules.join("\n")}\n${schemaHint}\n\n` +
    `${contextLines.join("\n")}\n\n` +
    `CURRENT IRISH TO TRANSLATE:\n${promptInput}`;

  return { prompt, hasMultiSpeaker, allowPrevStitch: useStitch };
}

export function validatePrevEnRevision(oldPrevEn, newPrevEn, curEn = "") {
  const oldTrim = String(oldPrevEn || "").trim();
  const cand = String(newPrevEn || "").trim();
  const curTrim = String(curEn || "").trim();
  if (!oldTrim || !cand || cand === oldTrim) return "";

  // Reject truncated fragments that only repeat the edited tail instead of the full card
  if (oldTrim.length >= 25 && cand.length < Math.round(oldTrim.length * 0.4)) {
    return "";
  }
  // Reject runaway revisions that accidentally swallow the current card's translation
  if (cand.length > Math.round(oldTrim.length * 1.65) + 30) {
    return "";
  }
  // Never introduce multi-speaker dash formatting onto a single-speaker card
  if (!/(?:^|\n)—\s/.test(oldTrim) && /(?:^|\n)—\s/.test(cand)) {
    return "";
  }
  if (curTrim.length >= 20) {
    const curHead = curTrim.toLowerCase().replace(/\s+/g, " ").slice(0, 28);
    const candNorm = cand.toLowerCase().replace(/\s+/g, " ");
    const oldNorm = oldTrim.toLowerCase().replace(/\s+/g, " ");
    if (curHead.length >= 20 && candNorm.includes(curHead) && !oldNorm.includes(curHead)) {
      return "";
    }
  }
  return cand;
}

export async function translateIrish(gaText, signal = null, utterances = [], options = {}) {
  const priorContext = Array.isArray(options?.priorContext) ? options.priorContext : [];
  const { prompt, hasMultiSpeaker, allowPrevStitch } = buildTranslationPrompt({
    gaText,
    utterances,
    priorContext,
    allowPrevStitch: Boolean(options?.allowPrevStitch),
  });
  const responseSchema = allowPrevStitch
    ? {
        type: "OBJECT",
        properties: {
          en: { type: "STRING" },
          prevEn: { type: "STRING" },
        },
        required: ["en", "prevEn"],
      }
    : {
        type: "OBJECT",
        properties: { en: { type: "STRING" } },
        required: ["en"],
      };
  const maxOutputTokens = allowPrevStitch
    ? (hasMultiSpeaker ? 360 : 320)
    : (hasMultiSpeaker ? 220 : 180);

  const json = await callGemini({
    contents: [
      {
        parts: [
          {
            text: prompt,
          },
        ],
      },
    ],
    generationConfig: {
      responseMimeType: "application/json",
      responseSchema,
      temperature: 0.1,
      maxOutputTokens,
    },
  }, signal);
  const raw = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
  try {
    const parsed = JSON.parse(raw);
    const en = String(parsed.en || "").trim();
    const prev1En = priorContext.length > 0 ? priorContext[priorContext.length - 1]?.en || "" : "";
    const prevEn = allowPrevStitch ? validatePrevEnRevision(prev1En, parsed.prevEn, en) : "";
    return {
      en,
      prevEn,
      notes: [],
      isAd: detectBroadcastAdFromText(gaText),
      hasMultiSpeaker,
    };
  } catch {
    return { en: "", prevEn: "", notes: [], isAd: detectBroadcastAdFromText(gaText), hasMultiSpeaker };
  }
}

// Conservative zero-token broadcast ad cue matcher.
export function detectBroadcastAdFromText(gaText) {
  const text = String(gaText || "").trim();
  if (!text) return false;
  return (
    /(?:le tacaíocht ó rialtas na héireann|arna mhaoiniú ag|faoi urraíocht|teachtaireacht ón rialtas|tá an fógra seo|fógra seirbhíse poiblí)/i.test(text) ||
    /\b(?:www\.[a-z0-9-]+|[a-z0-9-]+\.(?:ie|gov\.ie))\b/i.test(text)
  );
}

// Zero-dependency AWS Signature Version 4 PUT upload to Cloudflare R2
function hmacSha256(key, data) {
  return crypto.createHmac("sha256", key).update(data, "utf8").digest();
}

function sha256Hex(data) {
  return crypto.createHash("sha256").update(data).digest("hex");
}

// RFC 3986 URI path segment encoding for AWS SigV4 canonical URIs
export function encodeR2UriPath(bucket, key) {
  const encodeSeg = (seg) =>
    encodeURIComponent(seg).replace(/[!'()*]/g, (c) => `%${c.charCodeAt(0).toString(16).toUpperCase()}`);
  const keyParts = String(key || "")
    .replace(/^\/+/, "")
    .split("/")
    .filter(Boolean)
    .map(encodeSeg);
  return `/${encodeSeg(String(bucket || "").trim())}/${keyParts.join("/")}`;
}

let r2ConsecutiveErrors = 0;
let r2BackoffUntilMs = 0;

async function uploadJsonToR2(jsonString) {
  if (!R2_ENABLED) return;
  const nowMs = Date.now();
  if (r2BackoffUntilMs > nowMs) return;
  const host = `${R2_ACCOUNT_ID}.r2.cloudflarestorage.com`;
  const canonicalUri = encodeR2UriPath(R2_BUCKET, R2_OBJECT_KEY);
  const now = new Date();
  const amzDate = now.toISOString().replace(/[:-]|\.\d{3}/g, "");
  const dateStamp = amzDate.slice(0, 8);
  const region = "auto";
  const service = "s3";

  const bodyBuf = Buffer.from(jsonString, "utf8");
  const payloadHash = sha256Hex(bodyBuf);
  const contentType = "application/json; charset=utf-8";
  const cacheControl = "public, max-age=2, stale-while-revalidate=4";

  const canonicalHeaders =
    `cache-control:${cacheControl}\n` +
    `content-type:${contentType}\n` +
    `host:${host}\n` +
    `x-amz-content-sha256:${payloadHash}\n` +
    `x-amz-date:${amzDate}\n`;
  const signedHeaders = "cache-control;content-type;host;x-amz-content-sha256;x-amz-date";

  const canonicalRequest = [
    "PUT",
    canonicalUri,
    "",
    canonicalHeaders,
    signedHeaders,
    payloadHash,
  ].join("\n");

  const credentialScope = `${dateStamp}/${region}/${service}/aws4_request`;
  const stringToSign = [
    "AWS4-HMAC-SHA256",
    amzDate,
    credentialScope,
    sha256Hex(canonicalRequest),
  ].join("\n");

  const kDate = hmacSha256(`AWS4${R2_SECRET_ACCESS_KEY}`, dateStamp);
  const kRegion = hmacSha256(kDate, region);
  const kService = hmacSha256(kRegion, service);
  const kSigning = hmacSha256(kService, "aws4_request");
  const signature = crypto.createHmac("sha256", kSigning).update(stringToSign, "utf8").digest("hex");

  const authorization =
    `AWS4-HMAC-SHA256 Credential=${R2_ACCESS_KEY_ID}/${credentialScope}, ` +
    `SignedHeaders=${signedHeaders}, Signature=${signature}`;

  const res = await fetch(`https://${host}${canonicalUri}`, {
    method: "PUT",
    headers: {
      "Cache-Control": cacheControl,
      "Content-Type": contentType,
      "x-amz-content-sha256": payloadHash,
      "x-amz-date": amzDate,
      Authorization: authorization,
    },
    body: bodyBuf,
    signal: fetchSignal(10000),
  });
  if (!res.ok) {
    const errText = await res.text().catch(() => "");
    throw new Error(`R2 upload HTTP ${res.status}: ${errText.slice(0, 160)}`);
  }
  r2ConsecutiveErrors = 0;
  r2BackoffUntilMs = 0;
}

async function writeFeed(feedObj) {
  const jsonString = JSON.stringify(feedObj);
  await writeFileAtomicAsync(LOCAL_OUT_PATH, jsonString, "utf8");

  if (R2_ENABLED) {
    try {
      await uploadJsonToR2(jsonString);
    } catch (r2Err) {
      if (shutdownController.signal.aborted) return;
      r2ConsecutiveErrors++;
      const backoffMs = Math.min(120000, 3000 * (2 ** Math.min(5, r2ConsecutiveErrors - 1)));
      r2BackoffUntilMs = Date.now() + backoffMs;
      console.warn(
        `R2 upload warning (backing off ${Math.round(backoffMs / 1000)}s; keeping live HLS session): ${r2Err?.message || r2Err}`
      );
    }
  }
}

const PAUSE_KEEP_SESSION_MS = 125000;
const PAUSE_POLL_INTERVAL_MS = 3000;
const MAX_PAUSED_BUFFER_SEGS = 18;
const MAX_LISTENER_BEHIND_MS = 130000;
const LIVE_FRONTIER_CUSHION_MS = 32000;

const PRESENCE_CACHE_ACTIVE_MS = 2000;
const PRESENCE_CACHE_IDLE_MS = 5000;
let cachedPresence = null;
let cachedPresenceAt = 0;
let presenceInFlight = null;

async function fetchListenerPresence({ force = false } = {}) {
  if (!PRESENCE_URL) return { active: true, maxBehindMs: 0 };
  const now = Date.now();
  if (!force && cachedPresence) {
    const ttl = cachedPresence.active ? PRESENCE_CACHE_ACTIVE_MS : PRESENCE_CACHE_IDLE_MS;
    if (now - cachedPresenceAt < ttl) {
      return cachedPresence;
    }
  }
  if (presenceInFlight) {
    return await presenceInFlight;
  }
  presenceInFlight = (async () => {
    try {
      const headers = { "X-Publisher-Build": PUBLISHER_BUILD.id };
      if (APP_SECRET) headers["X-App-Secret"] = APP_SECRET;
      const res = await fetch(PRESENCE_URL, { headers, signal: fetchSignal(4000) });
      if (!res.ok) {
        cachedPresence = { active: false, maxBehindMs: 0 };
        cachedPresenceAt = Date.now();
        return cachedPresence;
      }
      const data = await res.json();
      const active = Number(data.activeListeners ?? data.listeners ?? 0) > 0;
      const rawBehind = data.maxBehindMs;
      const parsedBehind = rawBehind !== undefined && rawBehind !== null ? Number(rawBehind) : NaN;
      const maxBehindMs = Number.isFinite(parsedBehind)
        ? Math.max(0, Math.min(MAX_LISTENER_BEHIND_MS, parsedBehind))
        : PAUSE_KEEP_SESSION_MS;
      cachedPresence = { active, maxBehindMs };
      cachedPresenceAt = Date.now();
      return cachedPresence;
    } catch {
      // Fail closed when presence gating is enabled so ABAIR never runs unattended
      cachedPresence = { active: false, maxBehindMs: 0 };
      cachedPresenceAt = Date.now();
      return cachedPresence;
    }
  })();
  try {
    return await presenceInFlight;
  } finally {
    presenceInFlight = null;
  }
}

export function trimPausedBufferForBehindMs(buffer, maxBehindMs) {
  if (!Array.isArray(buffer) || buffer.length === 0) return 0;
  const latestEndMs = buffer[buffer.length - 1].endUtcMs;
  if (!Number.isFinite(latestEndMs) || latestEndMs <= 0) return 0;
  const clampedBehind = Number.isFinite(maxBehindMs) ? Math.max(0, maxBehindMs) : PAUSE_KEEP_SESSION_MS;
  const keepAfterMs = latestEndMs - (clampedBehind + LIVE_FRONTIER_CUSHION_MS);
  let dropped = 0;
  while (buffer.length > 0 && buffer[0].endUtcMs <= keepAfterMs) {
    buffer.shift();
    dropped++;
  }
  return dropped;
}

function isNoiseText(text) {
  const t = String(text || "").trim();
  if (!t) return true;
  const letters = t.replace(/[^\p{L}]+/gu, "");
  return letters.length <= 3;
}

async function runPublisher() {
  if (!DRY_RUN && (!ABAIR_API_KEY || !GEMINI_API_KEY)) {
    console.error("Missing ABAIR_KEY or GEMINI_API_KEY in .env (or pass --dry-run to test HLS parsing only).");
    process.exit(1);
  }
  if (!DRY_RUN && R2_ENABLED && !RAW_PRESENCE_ENV) {
    console.error(
      "Refusing to start R2 publishing without PRESENCE_URL (prevents accidental 24/7 API spend). " +
      "Set PRESENCE_URL=<your-presence-endpoint> or explicitly PRESENCE_URL=none to run always-on."
    );
    process.exit(1);
  }

  console.log(
    `Clois Feic Gaeilge HLS Publisher starting | Build=${PUBLISHER_BUILD.id} | Source=${RNAG_HLS_URL} | Pair=${HLS_PAIR_SEGMENTS}x10s | Concurrency=${MAX_CONCURRENT_BATCHES} | ` +
    `Audio=raw-AAC | R2=${R2_ENABLED ? `${R2_BUCKET}/${R2_OBJECT_KEY}` : "local-only"} | ` +
    `Presence=${PRESENCE_URL || "disabled (always-on)"} | DryRun=${DRY_RUN} | Yamnet=${YAMNET_MODE} | PauseSlice=${PAUSE_SLICING_ENABLED ? "on" : "off"} | ` +
    `GeminiCap=${GEMINI_DAILY_MAX_CALLS || "off"}req/${GEMINI_DAILY_MAX_TOKENS || "off"}tok`
  );
  if (PRESENCE_URL) {
    console.log("Waiting for an active listener to press Play (0 API tokens while idle)...");
  }

  let childUrl = "";
  let lastProcessedSeq = -1;
  let sessionHasPublished = false;
  let lastPublishedStatusMsg = "";
  let consecutiveErrors = 0;
  let segFetchErrors = 0;
  let abairQuotaExhaustedUntilMs = 0;
  let geminiPausedUntilMs = 0;
  let geminiPauseReason = "";
  let isPaused = false;
  let pausedAtMs = 0;
  let pausedIdleCleared = false;
  let lastPlaylistPollMs = 0;
  let sessionClock = { knownStartBySeq: new Map(), lastSeq: -1, lastEndUtcMs: NaN };
  const adTracker = createTritonAdTracker();
  let nextSegId = 1;
  let nextBatchOrder = 1;
  let sessionEpoch = 1;
  const audioQueue = [];
  const readyChunks = [];
  const pendingPair = [];
  const pauseSlicer = createPauseSegmentSlicer();
  const inFlight = new Map(); // order -> entry (kept in insertion/chronological order)
  const publishedSegments = [];
  let liveSpeechContext = [];
  let lastEntrySettledPromise = Promise.resolve();
  let running = true;

  // Server-side pre-roll ad collector: buffers completed Triton pre-roll ads the publisher already
  // fetches on session start and caches unseen Irish ads via loopback /api/ads/submit (0 phone upload).
  const MAX_COLLECTED_AD_BYTES = 1_300_000;
  let activeAdRun = null;
  let adCacheSubmitInFlight = false;
  const seenAdDigests = new Set();

  const rememberAdDigest = (digest) => {
    seenAdDigests.add(digest);
    while (seenAdDigests.size > 120) {
      const oldest = seenAdDigests.keys().next().value;
      if (oldest === undefined) break;
      seenAdDigests.delete(oldest);
    }
  };

  const buildLocalServerHeaders = (includeInternalAuth = false) => {
    const h = { "Content-Type": "application/json" };
    if (APP_SECRET) h["X-App-Secret"] = APP_SECRET;
    if (includeInternalAuth) {
      if (INTERNAL_PUBLISHER_TOKEN) h["X-Internal-Token"] = INTERNAL_PUBLISHER_TOKEN;
      if (ADMIN_KEY) h["X-Admin-Key"] = ADMIN_KEY;
    }
    return h;
  };

  const flushCollectedPreRollAd = () => {
    const run = activeAdRun;
    activeAdRun = null;
    if (!run || DRY_RUN || !SERVER_AD_CACHE_ENABLED || adCacheSubmitInFlight || !running) return;
    if (abairQuotaExhaustedUntilMs > Date.now() || geminiPausedUntilMs > Date.now()) return;
    if (run.overflowed || run.chunks.length === 0) return;
    if (run.totalDurMs < 4000 || run.totalDurMs > 65000) return;
    // Only cache complete pre-roll ads captured from the beginning so cue timings align from 0ms
    const startedAtBeginning = run.chained || run.firstPrivMs === null || run.firstPrivMs < 2500;
    if (!startedAtBeginning) return;
    if (run.tlenMs > 0 && run.totalDurMs < run.tlenMs - 3500) return;

    const combinedBuf = Buffer.concat(run.chunks, run.totalBytes);
    const digest = crypto
      .createHash("sha256")
      .update(combinedBuf.subarray(0, Math.min(combinedBuf.length, 8192)))
      .digest("hex")
      .slice(0, 16);
    if (seenAdDigests.has(digest)) return;
    rememberAdDigest(digest);

    adCacheSubmitInFlight = true;
    (async () => {
      try {
        const parsedAd = parseAdtsFrames(combinedBuf);
        if (parsedAd.frames.length < 180 || parsedAd.durationMs < 4000 || parsedAd.durationMs > 65000) {
          return;
        }
        const hashIndex = indexAdtsHashes(parsedAd.buf, parsedAd.frames, parsedAd.sampleRate);
        const lookupRes = await fetch(`${LOCAL_SERVER_BASE}/api/ads/lookup`, {
          method: "POST",
          headers: buildLocalServerHeaders(false),
          body: JSON.stringify({ adId: run.adId, tlenMs: run.tlenMs || parsedAd.durationMs }),
          signal: fetchSignal(5000),
        });
        if (lookupRes.ok) {
          const lookupData = await lookupRes.json().catch(() => ({}));
          const candidates = Array.isArray(lookupData?.candidates) ? lookupData.candidates : [];
          const hit = findFingerprintMatchInEntries(candidates, hashIndex, 2);
          if (hit) {
            if (run.adId && !(hit.entry.adIds || []).includes(run.adId)) {
              await fetch(`${LOCAL_SERVER_BASE}/api/ads/lookup`, {
                method: "POST",
                headers: buildLocalServerHeaders(true),
                body: JSON.stringify({
                  adId: run.adId,
                  tlenMs: run.tlenMs || parsedAd.durationMs,
                  hitCacheKey: hit.entry.cacheKey,
                }),
                signal: fetchSignal(5000),
              }).catch(() => {});
            }
            console.log(
              `[AdCache] Server-side pre-roll hit (${run.adId || "anon"}, ${Math.round(parsedAd.durationMs / 1000)}s, 0 tokens)`
            );
            return;
          }
        }

        const subRes = await fetch(`${LOCAL_SERVER_BASE}/api/ads/submit`, {
          method: "POST",
          headers: buildLocalServerHeaders(true),
          body: JSON.stringify({
            adId: run.adId,
            tlenMs: run.tlenMs || parsedAd.durationMs,
            audioBase64: combinedBuf.toString("base64"),
          }),
          signal: fetchSignal(45000),
        });
        if (subRes.ok) {
          const resJson = await subRes.json().catch(() => ({}));
          console.log(
            `[AdCache] Server-side cached pre-roll ad (${run.adId || "anon"}, status=${resJson?.entry?.status || "ok"}, cached=${Boolean(resJson?.cached)})`
          );
        } else {
          const errText = await subRes.text().catch(() => "");
          console.warn(`[AdCache] Server-side ad submit HTTP ${subRes.status}: ${errText.slice(0, 120)}`);
        }
      } catch (err) {
        if (!shutdownController.signal.aborted) {
          console.warn(`[AdCache] Server-side ad cache warning: ${err?.message || err}`);
        }
      } finally {
        adCacheSubmitInFlight = false;
      }
    })();
  };

  const collectPreRollAdSegment = ({ parsed, durSec }) => {
    const key = parsed.cueId || parsed.adId || "default_ad";
    const segDurMs = Math.max(1000, Math.round((durSec || 9.98458) * 1000));
    let chained = false;
    if (activeAdRun && activeAdRun.key !== key) {
      flushCollectedPreRollAd();
      chained = true;
    }
    if (!activeAdRun) {
      activeAdRun = {
        key,
        adId: parsed.adId || parsed.cueId || "",
        tlenMs: parsed.tlenMs || 0,
        firstPrivMs: parsed.privMs,
        chained,
        chunks: [],
        totalBytes: 0,
        totalDurMs: 0,
        overflowed: false,
      };
    }
    if (parsed.tlenMs && !activeAdRun.tlenMs) activeAdRun.tlenMs = parsed.tlenMs;
    if (parsed.adId && !activeAdRun.adId) activeAdRun.adId = parsed.adId;
    if (activeAdRun.totalBytes + parsed.audioBytes.length > MAX_COLLECTED_AD_BYTES) {
      activeAdRun.overflowed = true;
      return;
    }
    activeAdRun.chunks.push(Buffer.from(parsed.audioBytes));
    activeAdRun.totalBytes += parsed.audioBytes.length;
    activeAdRun.totalDurMs += segDurMs;
  };

  const requeueBatch = (batch) => {
    if (!Array.isArray(batch) || batch.length === 0) return;
    if (batch.length === 1 && batch[0]?._preSliced) {
      const chunk = batch[0];
      if (!readyChunks.some((c) => c.startUtcMs === chunk.startUtcMs)) {
        readyChunks.push(chunk);
        readyChunks.sort((a, b) => a.startUtcMs - b.startUtcMs);
        while (readyChunks.length > MAX_PAUSED_BUFFER_SEGS) {
          readyChunks.shift();
        }
      }
      return;
    }
    const seen = new Set(audioQueue.map((s) => s.seq));
    for (const seg of batch) {
      if (!seen.has(seg.seq)) {
        audioQueue.push(seg);
        seen.add(seg.seq);
      }
    }
    audioQueue.sort((a, b) => a.seq - b.seq);
    while (audioQueue.length > MAX_PAUSED_BUFFER_SEGS) {
      audioQueue.shift();
    }
  };

  const resetSessionQueues = () => {
    activeAdRun = null;
    sessionEpoch++;
    inFlight.clear();
    audioQueue.length = 0;
    readyChunks.length = 0;
    pendingPair.length = 0;
    pauseSlicer.reset();
    liveSpeechContext = [];
    lastEntrySettledPromise = Promise.resolve();
  };

  const trimAllBuffersForBehindMs = (maxBehindMs) => {
    const latestEndMs = Math.max(
      audioQueue.length > 0 ? audioQueue[audioQueue.length - 1].endUtcMs : 0,
      readyChunks.length > 0 ? readyChunks[readyChunks.length - 1].endUtcMs : 0,
      pauseSlicer.getCarryoverEndUtcMs()
    );
    if (!Number.isFinite(latestEndMs) || latestEndMs <= 0) return 0;
    const clampedBehind = Number.isFinite(maxBehindMs) ? Math.max(0, maxBehindMs) : PAUSE_KEEP_SESSION_MS;
    const keepAfterMs = latestEndMs - (clampedBehind + LIVE_FRONTIER_CUSHION_MS);
    let dropped = trimPausedBufferForBehindMs(audioQueue, maxBehindMs);
    while (readyChunks.length > 0 && readyChunks[0].endUtcMs <= keepAfterMs) {
      readyChunks.shift();
      dropped++;
    }
    if (pauseSlicer.dropCarryoverIfOlderThan(keepAfterMs)) {
      dropped++;
    }
    return dropped;
  };

  const stop = (sig) => {
    if (!running) return;
    console.log(`Received ${sig}, stopping HLS publisher...`);
    running = false;
    shutdownController.abort();
    setTimeout(() => process.exit(0), 4000).unref();
  };
  process.on("SIGINT", () => stop("SIGINT"));
  process.on("SIGTERM", () => stop("SIGTERM"));

  const publishNow = async (statusMsg, refreshQuota = false) => {
    lastPublishedStatusMsg = statusMsg;
    // Never block subtitle writes waiting on ABAIR /apikey/status; attach cached quota immediately
    // and refresh in the background so speech cards reach clients without extra HTTP latency.
    const abairQuota = cachedAbairQuota;
    if (refreshQuota || !cachedAbairQuota) {
      fetchAbairQuotaSummary(refreshQuota).catch(() => {});
    }
    const payload = {
      version: 1,
      publisherBuild: PUBLISHER_BUILD.id,
      station: "RTÉ Raidió na Gaeltachta",
      streamUrl: RNAG_HLS_URL,
      attribution: "Irish ASR powered by ABAIR (abair.ie, Trinity College Dublin)",
      updatedAtMs: Date.now(),
      chunkDurationSec: Math.round(HLS_PAIR_SEGMENTS * 10),
      statusMsg,
      abairQuota,
      segments: publishedSegments,
    };
    await writeFeed(payload);
  };

  const pollChildPlaylistIntoQueue = async (pausedMode = false) => {
    if (!childUrl) return false;
    lastPlaylistPollMs = Date.now();
    const plRes = await fetch(childUrl, {
      headers: { "User-Agent": "CloisFeicGaeilgePublisher/1.0" },
      signal: fetchSignal(10000),
    });
    if (!plRes.ok) {
      consecutiveErrors++;
      const expired = plRes.status === 403 || plRes.status === 404 || plRes.status === 410;
      if (expired || consecutiveErrors >= 3) {
        console.warn(
          pausedMode
            ? `Paused child playlist HTTP ${plRes.status} — releasing paused buffer.`
            : `Child playlist HTTP ${plRes.status} — refreshing session...`
        );
        childUrl = "";
        resetSessionQueues();
        consecutiveErrors = 0;
      } else if (!pausedMode) {
        console.warn(`Child playlist HTTP ${plRes.status} (retry ${consecutiveErrors}/3 on same session)...`);
      }
      return false;
    }
    consecutiveErrors = 0;

    const { segments } = parseHlsMediaPlaylist(await plRes.text(), childUrl, sessionClock);
    if (segments.length === 0) return false;

    // On first poll of a new session, include the last 2 segments (~20s behind live edge)
    // and process them concurrently so ExoPlayer's ~26s live buffer gets synced subtitles immediately.
    if (lastProcessedSeq === -1) {
      lastProcessedSeq = Math.max(segments[0].seq - 1, segments[segments.length - 1].seq - 2);
    }

    const lastPublishedEndMs =
      publishedSegments.length > 0 ? publishedSegments[publishedSegments.length - 1].endUtcMs : 0;
    const fresh = segments.filter(
      (s) =>
        s.seq > lastProcessedSeq &&
        (pausedMode ||
          s.isAdTitle ||
          sessionHasPublished ||
          lastPublishedEndMs === 0 ||
          s.endUtcMs > lastPublishedEndMs + 2000)
    );
    let queuedAny = false;
    for (const seg of fresh) {
      if (!running) break;
      lastProcessedSeq = seg.seq;

      const segRes = await fetch(seg.url, {
        headers: { "User-Agent": "CloisFeicGaeilgePublisher/1.0" },
        signal: fetchSignal(12000),
      });
      if (!segRes.ok) {
        segFetchErrors++;
        console.warn(`Segment #${seg.seq} HTTP ${segRes.status} (${segFetchErrors}/3)`);
        if (segFetchErrors >= 3) {
          console.warn("3 consecutive segment fetch errors — refreshing RTÉ HLS session...");
          childUrl = "";
          resetSessionQueues();
          segFetchErrors = 0;
          return false;
        }
        continue;
      }
      segFetchErrors = 0;
      const rawBuf = Buffer.from(await segRes.arrayBuffer());
      const parsed = parseHlsAacSegment(rawBuf);

      const isActiveAd = adTracker.isSegmentActiveAd({
        isAdTitle: seg.isAdTitle,
        parsed,
        durSec: seg.durSec,
        isDiscontinuity: seg.isDiscontinuity,
      });
      if (isActiveAd) {
        pendingPair.length = 0;
        if (PAUSE_SLICING_ENABLED) {
          const flushedBeforeAd = pauseSlicer.flushCarryover();
          if (flushedBeforeAd) readyChunks.push(wrapPreSlicedChunk(flushedBeforeAd, 0));
        }
        collectPreRollAdSegment({ parsed, durSec: seg.durSec });
        console.log(
          `Segment #${seg.seq}: Skipping active Triton pre-roll ad ` +
          `(priv=${parsed.privMs ?? "?"}ms, tlen=${parsed.tlenMs ?? "?"}ms, 0 tokens)`
        );
        if (!pausedMode && publishedSegments.length === 0 && lastPublishedStatusMsg !== "Skipping RTÉ pre-roll ad...") {
          await publishNow("Skipping RTÉ pre-roll ad...");
        }
        continue;
      }

      if (activeAdRun) {
        flushCollectedPreRollAd();
      }

      audioQueue.push({
        seq: seg.seq,
        startUtcMs: seg.startUtcMs,
        endUtcMs: seg.endUtcMs,
        isDiscontinuity: Boolean(seg.isDiscontinuity),
        audioBytes: parsed.audioBytes,
      });
      while (audioQueue.length > MAX_PAUSED_BUFFER_SEGS) {
        audioQueue.shift();
      }
      queuedAny = true;
    }
    return queuedAny;
  };

  const wrapPreSlicedChunk = (chunk, preGateMs = 0) => ({
    seq: chunk.seq,
    startUtcMs: chunk.startUtcMs,
    endUtcMs: chunk.endUtcMs,
    audioBytes: chunk.audioBytes,
    _preSliced: true,
    _preGateMs: preGateMs,
    _sliceInfo: chunk.sliceInfo || null,
    _cachedGate: {
      ...(chunk.gate || {}),
      hasSpokenIrish: chunk.kind !== "music",
      category: chunk.kind === "music" ? (chunk.category || chunk.gate?.category || "music") : "spoken_irish",
      yamnet: {
        ...(chunk.gate?.yamnet || {}),
        env: chunk.envB64 || "",
        vocalEnv: chunk.vocalEnv || null,
      },
    },
  });

  const handleGeminiCapPause = async (err) => {
    const isBudget = Boolean(err?.isBudgetCap);
    geminiPausedUntilMs = isBudget ? computeAbairResetUtcMs(null) : Date.now() + 3600000;
    geminiPauseReason = isBudget
      ? "Subtitles paused — daily Gemini budget limit reached (resets Midnight UTC)"
      : "Subtitles paused — Gemini monthly spend cap reached";
    childUrl = "";
    resetSessionQueues();
    console.warn(
      `${geminiPauseReason} — pausing RTÉ/Gemini/ABAIR until ${new Date(geminiPausedUntilMs).toISOString()}`
    );
    await publishNow(geminiPauseReason, false);
  };

  const classifyAndSliceNextRawSegment = async (segItem, epochAtStart) => {
    const tGate = Date.now();
    const segDurSec = Math.max(1, (segItem.endUtcMs - segItem.startUtcMs) / 1000);
    const gateSignal = AbortSignal.timeout(16000);
    let yamnet = segItem._cachedYamnet || null;
    if (!yamnet) {
      yamnet = await runYamnetClassifier(segItem.audioBytes, segDurSec, gateSignal);
      if (yamnet) segItem._cachedYamnet = yamnet;
    }
    if (epochAtStart !== sessionEpoch || !running) return "discard";

    if (!yamnet) {
      const flushed = pauseSlicer.flushCarryover();
      if (flushed) readyChunks.push(wrapPreSlicedChunk(flushed, 0));
      readyChunks.push(segItem);
      return "ok";
    }

    let gate;
    if (yamnet.decision === "speech") {
      gate = {
        hasSpokenIrish: true,
        category: "spoken_irish",
        speechStartSec: yamnet.speechStartSec,
        speechEndSec: yamnet.speechEndSec,
        gateSource: "yamnet",
        yamnetReason: yamnet.reason,
        yamnet,
      };
    } else if (yamnet.decision === "music") {
      gate = {
        hasSpokenIrish: false,
        category: yamnet.category || "music",
        speechStartSec: 0,
        speechEndSec: 0,
        gateSource: "yamnet",
        yamnetReason: yamnet.reason,
        yamnet,
      };
    } else {
      if (PRESENCE_URL && !(await fetchListenerPresence()).active) {
        audioQueue.unshift(segItem);
        if (!isPaused) {
          isPaused = true;
          pausedAtMs = Date.now();
          pausedIdleCleared = false;
          await publishNow("Paused (tap Play to resume subtitles)");
        }
        return "paused";
      }
      const m = yamnet.metrics || {};
      console.log(
        `Segment #${segItem.seq}: YAMNet borderline (${yamnet.reason}, ` +
        `sp=${m.meanSpeech ?? "?"}/${m.maxSpeech ?? "?"} mu=${m.meanMusic ?? "?"} sg=${m.maxSinging ?? "?"}, ` +
        `${yamnet.totalMs}ms, rss=${yamnet.rssMb}MB) -> Gemini gate`
      );
      try {
        const geminiGate = await detectSpokenIrish(segItem.audioBytes, "audio/aac", segDurSec, gateSignal);
        gate = { ...geminiGate, gateSource: "gemini", yamnet };
      } catch (gateErr) {
        if (gateErr?.source === "gemini" && (gateErr?.isSpendCap || gateErr?.isBudgetCap)) {
          await handleGeminiCapPause(gateErr);
          return "cap";
        }
        const flushed = pauseSlicer.flushCarryover();
        if (flushed) readyChunks.push(wrapPreSlicedChunk(flushed, 0));
        console.warn(`Segment #${segItem.seq} skipped after Gemini gate error: ${gateErr?.message || "unknown"}`);
        return "error";
      }
    }

    if (epochAtStart !== sessionEpoch || !running) return "discard";
    const preGateMs = Date.now() - tGate;
    const emitted = gate.hasSpokenIrish
      ? pauseSlicer.pushSpeechSegment({
          seq: segItem.seq,
          startUtcMs: segItem.startUtcMs,
          endUtcMs: segItem.endUtcMs,
          audioBytes: segItem.audioBytes,
          isDiscontinuity: segItem.isDiscontinuity,
          gate,
          envB64: yamnet.env || "",
          vocalEnv: yamnet.vocalEnv || null,
        })
      : pauseSlicer.pushMusicSegment({
          seq: segItem.seq,
          startUtcMs: segItem.startUtcMs,
          endUtcMs: segItem.endUtcMs,
          audioBytes: segItem.audioBytes,
          isDiscontinuity: segItem.isDiscontinuity,
          gate,
          envB64: yamnet.env || "",
          vocalEnv: yamnet.vocalEnv || null,
          category: gate.category,
          isEnglish: gate.category === "spoken_english",
        });

    for (const chunk of emitted) {
      readyChunks.push(wrapPreSlicedChunk(chunk, preGateMs));
    }
    return "ok";
  };

  const BATCH_DEADLINE_MS = 34000;
  const launchBatchWorker = (batch, epochAtStart) => {
    const order = nextBatchOrder++;
    const startUtcMs = batch[0].startUtcMs;
    const endUtcMs = batch[batch.length - 1].endUtcMs;
    const combinedAac = Buffer.concat(batch.map((b) => b.audioBytes));
    const fp = extractAdtsFingerprints(combinedAac);
    const prevSettled = lastEntrySettledPromise;
    let resolveSettled;
    const mySettled = new Promise((resolve) => {
      resolveSettled = resolve;
    });
    lastEntrySettledPromise = mySettled;
    const entry = {
      order,
      epoch: epochAtStart,
      batch,
      startUtcMs,
      endUtcMs,
      fp,
      stitchTargetStartUtcMs: 0,
      sliceInfo: batch[0]?._sliceInfo || null,
      done: false,
      kind: "pending",
    };
    inFlight.set(order, entry);

    (async () => {
      const tStart = Date.now();
      const batchDeadlineSignal = AbortSignal.timeout(BATCH_DEADLINE_MS);
      let gateMs = Number(batch[0]?._preGateMs || 0);
      let abairMs = 0;
      let trMs = 0;
      try {
        if (DRY_RUN) {
          entry.kind = "dry_run";
          return;
        }
        const batchDurSec = Math.max(1, (endUtcMs - startUtcMs) / 1000);
        const tGate = Date.now();
        let gate = batch[0]._cachedGate || null;
        let yamnetShadow = batch[0]._cachedYamnetShadow || null;

        if (!gate) {
          if (YAMNET_MODE === "hybrid") {
            const yamnet = await runYamnetClassifier(combinedAac, batchDurSec, batchDeadlineSignal);
            if (epochAtStart !== sessionEpoch || !running) {
              entry.kind = "discard";
              return;
            }
            if (yamnet && yamnet.decision === "speech") {
              gate = {
                hasSpokenIrish: true,
                category: "spoken_irish",
                speechStartSec: yamnet.speechStartSec,
                speechEndSec: yamnet.speechEndSec,
                gateSource: "yamnet",
                yamnetReason: yamnet.reason,
                yamnet,
              };
            } else if (yamnet && yamnet.decision === "music") {
              gate = {
                hasSpokenIrish: false,
                category: yamnet.category || "music",
                speechStartSec: 0,
                speechEndSec: 0,
                gateSource: "yamnet",
                yamnetReason: yamnet.reason,
                yamnet,
              };
            } else {
              if (yamnet) {
                const m = yamnet.metrics || {};
                console.log(
                  `Segment #${batch[0].seq}: YAMNet borderline (${yamnet.reason}, ` +
                  `sp=${m.meanSpeech ?? "?"}/${m.maxSpeech ?? "?"} mu=${m.meanMusic ?? "?"} sg=${m.maxSinging ?? "?"}, ` +
                  `${yamnet.totalMs}ms, rss=${yamnet.rssMb}MB) -> Gemini gate`
                );
              }
              const geminiGate = await detectSpokenIrish(combinedAac, "audio/aac", batchDurSec, batchDeadlineSignal);
              gate = { ...geminiGate, gateSource: "gemini", yamnet };
            }
          } else {
            const yamnetShadowPromise =
              YAMNET_MODE === "shadow" && !yamnetShadow
                ? runYamnetClassifier(combinedAac, batchDurSec, batchDeadlineSignal)
                : Promise.resolve(yamnetShadow);
            const geminiGate = await detectSpokenIrish(combinedAac, "audio/aac", batchDurSec, batchDeadlineSignal);
            gate = { ...geminiGate, gateSource: "gemini" };
            yamnetShadow = await yamnetShadowPromise;
            if (yamnetShadow) batch[0]._cachedYamnetShadow = yamnetShadow;
          }
          batch[0]._cachedGate = gate;
          gateMs = Date.now() - tGate;
        }
        if (epochAtStart !== sessionEpoch || !running) {
          entry.kind = "discard";
          return;
        }
        if (!gate.hasSpokenIrish) {
          if (YAMNET_MODE === "shadow") {
            recordYamnetShadow({
              seq: batch[0].seq,
              startUtcMs,
              endUtcMs,
              yamnet: yamnetShadow,
              gate,
              gateMs,
            });
          }
          await prevSettled;
          if (epochAtStart === sessionEpoch && running) {
            liveSpeechContext = [];
          }
          entry.kind = "music";
          entry.gate = gate;
          entry.category = gate.category;
          entry.isEnglish = gate.category === "spoken_english";
          entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
          return;
        }
        if (PRESENCE_URL && !(await fetchListenerPresence()).active) {
          await prevSettled;
          entry.kind = "halted";
          entry.haltReason = "Listener left foreground mid-segment — preserving segment in RAM before ABAIR (0 ABAIR tokens).";
          return;
        }
        let gaRaw = batch[0]._cachedGa;
        let utterances = batch[0]._cachedUtterances || [];
        let abairSource = batch[0]._cachedAbairSource || "subtitles";
        if (!gaRaw) {
          const tAbair = Date.now();
          const asrRes = await transcribeWithAbair(
            combinedAac,
            `rnag_hls_${batch[0].seq}.aac`,
            "audio/aac",
            batchDurSec,
            batchDeadlineSignal
          );
          abairMs = Date.now() - tAbair;
          gaRaw = asrRes.text;
          utterances = asrRes.utterances || [];
          abairSource = asrRes.source || "subtitles";
          batch[0]._cachedGa = gaRaw;
          batch[0]._cachedUtterances = utterances;
          batch[0]._cachedAbairSource = abairSource;
        }
        if (epochAtStart !== sessionEpoch || !running) {
          entry.kind = "discard";
          return;
        }
        if (YAMNET_MODE === "shadow") {
          recordYamnetShadow({
            seq: batch[0].seq,
            startUtcMs,
            endUtcMs,
            yamnet: yamnetShadow,
            gate,
            gateMs,
            gaRaw,
          });
        }
        if (isNoiseText(gaRaw)) {
          await prevSettled;
          if (epochAtStart === sessionEpoch && running) {
            liveSpeechContext = [];
          }
          entry.kind = "music";
          entry.gate = gate;
          entry.category = "noise";
          entry.isEnglish = false;
          entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
          return;
        }
        if (PRESENCE_URL && !(await fetchListenerPresence()).active) {
          await prevSettled;
          entry.kind = "halted";
          entry.haltReason = "Listener left foreground after ABAIR — preserving transcript in RAM before Gemini translation (0 extra tokens).";
          return;
        }

        // Wait for the chronologically preceding batch to finish its music/translation step so
        // rolling context and boundary stitching always observe exact contiguous history.
        await prevSettled;
        if (epochAtStart !== sessionEpoch || !running) {
          entry.kind = "discard";
          return;
        }

        const curIsAd = detectBroadcastAdFromText(gaRaw);
        const trCtx = selectTranslationContext(liveSpeechContext, {
          curStartUtcMs: startUtcMs,
          curIsAd,
        });
        let tr = { en: "", prevEn: "", notes: [], isAd: curIsAd, hasMultiSpeaker: false };
        try {
          const tTr = Date.now();
          tr = await translateIrish(gaRaw, batchDeadlineSignal, utterances, {
            priorContext: trCtx.priorContext,
            allowPrevStitch: trCtx.allowPrevStitch,
          });
          trMs = Date.now() - tTr;
        } catch (trErr) {
          if (trErr?.isSpendCap || trErr?.isBudgetCap) {
            throw trErr;
          }
          console.warn(`Segment #${batch[0].seq}: Gemini translation failed (${trErr?.message || trErr}) — publishing Irish transcript without English.`);
        }
        if (epochAtStart !== sessionEpoch || !running) {
          entry.kind = "discard";
          return;
        }

        if (tr.prevEn && trCtx.stitchTargetStartUtcMs > 0) {
          entry.stitchTargetStartUtcMs = trCtx.stitchTargetStartUtcMs;
          if (
            liveSpeechContext.length > 0 &&
            liveSpeechContext[liveSpeechContext.length - 1].startUtcMs === trCtx.stitchTargetStartUtcMs
          ) {
            liveSpeechContext[liveSpeechContext.length - 1] = {
              ...liveSpeechContext[liveSpeechContext.length - 1],
              en: tr.prevEn,
            };
          }
        }
        if (curIsAd || !tr.en) {
          liveSpeechContext = [];
        } else {
          const baseCtx = trCtx.priorContext.length > 0 ? liveSpeechContext : [];
          liveSpeechContext = [
            ...baseCtx,
            {
              startUtcMs,
              endUtcMs,
              ga: gaRaw,
              en: tr.en,
              isAd: false,
              hasMultiSpeaker: Boolean(tr.hasMultiSpeaker),
            },
          ].slice(-2);
        }

        entry.kind = "speech";
        entry.gate = gate;
        entry.gaRaw = gaRaw;
        entry.utterances = utterances;
        entry.abairSource = abairSource;
        entry.tr = tr;
        entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
      } catch (segErr) {
        await prevSettled;
        if (epochAtStart === sessionEpoch && running) {
          liveSpeechContext = [];
        }
        if (segErr?.source === "abair" && (segErr?.isQuotaError || isAbairQuotaOrAuthError(segErr?.httpStatus, segErr?.message))) {
          entry.kind = "quota";
          entry.error = segErr;
        } else if (segErr?.source === "gemini" && (segErr?.isSpendCap || segErr?.isBudgetCap)) {
          entry.kind = "gemini_cap";
          entry.error = segErr;
        } else {
          entry.kind = "error";
          entry.error = segErr;
        }
      } finally {
        entry.done = true;
        resolveSettled();
      }
    })();
  };

  const flushCompletedInOrder = async () => {
    let committedAny = false;
    while (inFlight.size > 0) {
      const firstKey = inFlight.keys().next().value;
      const entry = inFlight.get(firstKey);
      if (!entry || !entry.done) break;
      inFlight.delete(firstKey);

      if (entry.epoch !== sessionEpoch || entry.kind === "discard") continue;

      if (entry.kind === "halted") {
        console.log(entry.haltReason || "Listener left foreground — preserving segment in RAM.");
        requeueBatch(entry.batch);
        if (!isPaused) {
          isPaused = true;
          pausedAtMs = Date.now();
          pausedIdleCleared = false;
          await publishNow("Paused (tap Play to resume subtitles)");
        }
        continue;
      }

      if (entry.kind === "quota") {
        const costMatch = String(entry.error?.message || "").match(/request cost:\s*(\d+)/i);
        const requiredTokens = Math.max(MIN_ABAIR_SEGMENT_TOKENS, costMatch ? Number(costMatch[1]) : 0);
        const refreshed = await fetchAbairQuotaSummary(true);
        const confirmedActive = Boolean(
          refreshed &&
          refreshed.left >= requiredTokens &&
          /^(active|ok)$/i.test(refreshed.status || "active")
        );
        if (confirmedActive) {
          console.warn(
            `Segment #${entry.batch[0].seq}: ABAIR returned ${entry.error?.httpStatus || "error"} ` +
            `(${entry.error?.message || "quota"}) but /apikey/status shows ${refreshed.left} tokens left — skipping segment without locking quota.`
          );
          continue;
        }
        abairQuotaExhaustedUntilMs = computeAbairResetUtcMs(refreshed);
        cachedAbairQuota = {
          tier: refreshed?.tier || "BASIC",
          status: "exhausted",
          spent: refreshed?.spent ?? 100000,
          cap: refreshed?.cap ?? 100000,
          left: refreshed?.left ?? 0,
          leftMinutesEst: 0,
          secondsUntilReset: refreshed?.secondsUntilReset ?? null,
          updatedAtMs: Date.now(),
        };
        cachedAbairQuotaAt = Date.now();
        childUrl = "";
        resetSessionQueues();
        const resetIso = new Date(abairQuotaExhaustedUntilMs).toISOString();
        console.warn(
          `Segment #${entry.batch[0].seq}: ABAIR daily quota exhausted (${cachedAbairQuota.left} tokens left, need >=${requiredTokens}) ` +
          `— halting RTÉ/Gemini/ABAIR requests until ${resetIso} (0 API calls).`
        );
        await publishNow("ABAIR daily token limit reached (resets Midnight UTC)", false);
        continue;
      }

      if (entry.kind === "gemini_cap") {
        await handleGeminiCapPause(entry.error);
        continue;
      }

      if (entry.kind === "error") {
        console.warn(`Segment #${entry.batch[0].seq} skipped after error: ${entry.error?.message || "unknown"}`);
        if (entry.error?.source === "gemini" && entry.error?.isRateLimit && publishedSegments.length === 0) {
          const msg = "Subtitles delayed (Gemini rate limit) — retrying...";
          await publishNow(msg, false);
        }
        continue;
      }

      if (entry.kind === "dry_run") {
        const item = {
          id: nextSegId++,
          seq: entry.batch[0].seq,
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          isMusic: false,
          ga: `[Dry-run HLS segment #${entry.batch[0].seq}]`,
          en: `Verified UTC window ${new Date(entry.startUtcMs).toISOString()} -> ${new Date(entry.endUtcMs).toISOString()}`,
          notes: [],
          fp: entry.fp,
        };
        publishedSegments.push(item);
        while (publishedSegments.length > MAX_RETAINED_SEGMENTS) publishedSegments.shift();
        await publishNow(`Dry-run synced (${publishedSegments.length} segments)`);
        console.log("Published dry-run segment:", item.startUtcMs, "->", item.endUtcMs, `fp=${entry.fp.length}`);
        committedAny = true;
        continue;
      }

      let item;
      const segEnv = entry.gate?.yamnet?.env || undefined;
      if (entry.kind === "music") {
        item = {
          id: nextSegId++,
          seq: entry.batch[0].seq,
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          isMusic: true,
          isAd: false,
          ga: entry.isEnglish ? "(Spoken English — skipped)" : "Ceol",
          en: entry.isEnglish ? "(Spoken English on air)" : "Music",
          notes: [],
          fp: entry.fp,
          ...(segEnv ? { env: segEnv } : {}),
        };
        const prevSeg = publishedSegments[publishedSegments.length - 1];
        if (
          prevSeg &&
          !prevSeg.isMusic &&
          prevSeg.speechStartUtcMs === prevSeg.startUtcMs &&
          prevSeg.speechEndUtcMs === prevSeg.endUtcMs
        ) {
          const trimmed = computeSpeechSpanUtcMs({
            startUtcMs: prevSeg.startUtcMs,
            endUtcMs: prevSeg.endUtcMs,
            gaText: prevSeg.ga,
            nextIsMusic: true,
          });
          if (trimmed.speechEndUtcMs < prevSeg.speechEndUtcMs) {
            const realigned = alignSegmentWords({
              startUtcMs: prevSeg.startUtcMs,
              endUtcMs: prevSeg.endUtcMs,
              speechStartUtcMs: prevSeg.speechStartUtcMs,
              speechEndUtcMs: trimmed.speechEndUtcMs,
              gaText: prevSeg.ga,
              fallbackEnvB64: prevSeg.env || "",
            });
            prevSeg.speechEndUtcMs = realigned.speechEndUtcMs;
            if (realigned.wt.length > 0) prevSeg.wt = realigned.wt;
          }
        }
        if (entry.category !== "noise") {
          if (entry.gate?.gateSource === "yamnet") {
            const y = entry.gate.yamnet || {};
            const m = y.metrics || {};
            console.log(
              `Segment #${entry.batch[0].seq}: YAMNet gate skipped (${entry.gate.yamnetReason || entry.category}, ` +
              `sp=${m.meanSpeech ?? "?"}/${m.maxSpeech ?? "?"} mu=${m.meanMusic ?? "?"} sg=${m.maxSinging ?? "?"}, ` +
              `${y.totalMs ?? "?"}ms, rss=${y.rssMb ?? "?"}MB, 0 Gemini)`
            );
          } else {
            console.log(`Segment #${entry.batch[0].seq}: Gemini gate skipped (${entry.category})`);
          }
        }
      } else if (entry.kind === "speech") {
        const prevIsMusic = Boolean(publishedSegments[publishedSegments.length - 1]?.isMusic);
        const utts = Array.isArray(entry.utterances) ? entry.utterances : [];
        const hasTimedUtts = utts.length > 0;
        const hintStartSec = hasTimedUtts ? utts[0].startSec : entry.gate.speechStartSec;
        const hintEndSec = hasTimedUtts ? utts[utts.length - 1].endSec : entry.gate.speechEndSec;
        const span = computeSpeechSpanUtcMs({
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          speechStartSec: hintStartSec,
          speechEndSec: hintEndSec,
          gaText: entry.gaRaw,
          prevIsMusic,
        });
        const aligned = alignSegmentWords({
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          speechStartUtcMs: span.speechStartUtcMs,
          speechEndUtcMs: span.speechEndUtcMs,
          gaText: entry.gaRaw,
          utterances: hasTimedUtts ? utts : null,
          vocalEnv: entry.gate?.yamnet?.vocalEnv || null,
          fallbackEnvB64: segEnv || "",
        });
        item = {
          id: nextSegId++,
          seq: entry.batch[0].seq,
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          speechStartUtcMs: aligned.speechStartUtcMs,
          speechEndUtcMs: aligned.speechEndUtcMs,
          isMusic: false,
          isAd: Boolean(entry.tr.isAd),
          ga: aligned.ga || entry.gaRaw,
          en: entry.tr.en,
          notes: entry.tr.notes,
          fp: entry.fp,
          ...(aligned.wt.length > 0 ? { wt: aligned.wt } : {}),
          ...(aligned.st.length >= 2 ? { st: aligned.st } : {}),
          ...(segEnv ? { env: segEnv } : {}),
        };
        let didStitchPrev = false;
        if (entry.tr?.prevEn && entry.stitchTargetStartUtcMs > 0) {
          const prevSeg = publishedSegments[publishedSegments.length - 1];
          if (
            prevSeg &&
            !prevSeg.isMusic &&
            !prevSeg.isAd &&
            prevSeg.startUtcMs === entry.stitchTargetStartUtcMs &&
            Date.now() - prevSeg.endUtcMs <= PREV_STITCH_MAX_END_AGE_MS
          ) {
            prevSeg.en = entry.tr.prevEn;
            didStitchPrev = true;
          }
        }
        const segDurLabel = `${((entry.endUtcMs - entry.startUtcMs) / 1000).toFixed(1)}s`;
        const sliceTag = entry.sliceInfo
          ? (entry.sliceInfo.carriedInMs > 0 || entry.sliceInfo.carriedOutMs > 0
              ? ` [cut ${segDurLabel} ${entry.sliceInfo.reason}]`
              : "")
          : "";
        const stitchTag = didStitchPrev ? " [stitch]" : "";
        const spanTag =
          item.speechStartUtcMs > entry.startUtcMs || item.speechEndUtcMs < entry.endUtcMs
            ? ` [speech ${((item.speechStartUtcMs - entry.startUtcMs) / 1000).toFixed(1)}-${((item.speechEndUtcMs - entry.startUtcMs) / 1000).toFixed(1)}s]`
            : "";
        const uttTag = utts.length > 1
          ? (aligned.st.length >= 2 ? ` [${utts.length}u/${aligned.st.length}sp]` : ` [${utts.length}u]`)
          : "";
        const tm = entry.timings;
        const gatePrefix = entry.gate?.gateSource === "yamnet" ? "y" : "g";
        const asrPrefix = entry.abairSource === "batch" ? "ab" : "as";
        const timingTag = tm
          ? ` (${(tm.totalMs / 1000).toFixed(1)}s: ${gatePrefix}${(tm.gateMs / 1000).toFixed(1)} ${asrPrefix}${(tm.abairMs / 1000).toFixed(1)} t${(tm.trMs / 1000).toFixed(1)})`
          : "";
        console.log(`Segment #${entry.batch[0].seq}${item.isAd ? " [AD]" : ""}${sliceTag}${stitchTag}${uttTag}${spanTag}${timingTag}: ${item.ga.slice(0, 72)}`);
      }

      if (item) {
        sessionHasPublished = true;
        committedAny = true;
        publishedSegments.push(item);
        while (publishedSegments.length > MAX_RETAINED_SEGMENTS) publishedSegments.shift();
        // Retain 50ms PCM envelopes only on the newest 30 segments (~5 min) to keep feed JSON compact
        if (publishedSegments.length > 30) {
          for (let k = 0; k < publishedSegments.length - 30; k++) {
            if (publishedSegments[k].env) delete publishedSegments[k].env;
          }
        }
        const statusMsg = isPaused
          ? "Paused (tap Play to resume subtitles)"
          : `Live (${new Date(entry.endUtcMs).toLocaleTimeString("en-IE")})`;
        await publishNow(statusMsg, !item.isMusic);
      }
    }
    return committedAny;
  };

  while (running) {
    const iterStartMs = Date.now();
    let processedAny = false;
    try {
      if (await flushCompletedInOrder()) {
        processedAny = true;
      }

      const presence = await fetchListenerPresence();
      if (!presence.active) {
        if (childUrl && !isPaused) {
          console.log(
            `No active listeners — buffering raw HLS audio in RAM for up to ${Math.round(PAUSE_KEEP_SESSION_MS / 1000)}s (0 API tokens).`
          );
          isPaused = true;
          pausedAtMs = Date.now();
          pausedIdleCleared = false;
          if (pendingPair.length > 0) {
            requeueBatch(pendingPair.splice(0));
          }
          await publishNow("Paused (tap Play to resume subtitles)");
        }
        if (isPaused) {
          const pausedForMs = pausedAtMs > 0 ? Date.now() - pausedAtMs : Infinity;
          if (childUrl && pausedForMs < PAUSE_KEEP_SESSION_MS) {
            if (Date.now() - lastPlaylistPollMs >= PAUSE_POLL_INTERVAL_MS) {
              try {
                await pollChildPlaylistIntoQueue(true);
              } catch (pausePollErr) {
                consecutiveErrors++;
                if (consecutiveErrors >= 3) {
                  console.warn(`Paused poll error (${pausePollErr.message}) — releasing paused buffer.`);
                  childUrl = "";
                  resetSessionQueues();
                  consecutiveErrors = 0;
                }
              }
            }
          } else if (!pausedIdleCleared) {
            console.log(
              `Pause buffer window (${Math.round(PAUSE_KEEP_SESSION_MS / 1000)}s) expired — releasing RTÉ session & RAM buffer (0 network, 0 tokens).`
            );
            childUrl = "";
            resetSessionQueues();
            await closeYamnetIfLoaded();
            pausedIdleCleared = true;
          }
        }
        await sleepAbortable(inFlight.size > 0 ? 350 : 1500);
        continue;
      }

      if (isPaused) {
        const pausedForMs = pausedAtMs > 0 ? Date.now() - pausedAtMs : Infinity;
        isPaused = false;
        pausedIdleCleared = false;
        if (pausedForMs >= PAUSE_KEEP_SESSION_MS || !childUrl) {
          childUrl = "";
          resetSessionQueues();
        } else {
          pausedAtMs = 0;
          await pollChildPlaylistIntoQueue(true).catch(() => {});
          const dropped = trimAllBuffersForBehindMs(presence.maxBehindMs);
          console.log(
            `Resuming existing RTÉ HLS session after ${Math.round(pausedForMs / 1000)}s pause ` +
            `(queued=${audioQueue.length + readyChunks.length}, dropped=${dropped}, behind=${Math.round(presence.maxBehindMs / 1000)}s).`
          );
          await publishNow(`Live (${new Date().toLocaleTimeString("en-IE")})`);
        }
      }

      // Gate BEFORE connecting to RTÉ so an exhausted ABAIR or Gemini budget makes 0 RTÉ/API calls
      if (!DRY_RUN) {
        const nowMs = Date.now();
        if (geminiPausedUntilMs > 0 && nowMs < geminiPausedUntilMs) {
          if (childUrl) {
            childUrl = "";
            resetSessionQueues();
          }
          if (geminiPauseReason && lastPublishedStatusMsg !== geminiPauseReason) {
            await publishNow(geminiPauseReason, false);
          }
          await sleepAbortable(3000);
          continue;
        }
        if (geminiPausedUntilMs > 0 && nowMs >= geminiPausedUntilMs) {
          geminiPausedUntilMs = 0;
          geminiPauseReason = "";
        }
        if (abairQuotaExhaustedUntilMs > 0 && nowMs < abairQuotaExhaustedUntilMs) {
          if (childUrl) {
            childUrl = "";
            resetSessionQueues();
          }
          const exhaustedMsg = "ABAIR daily token limit reached (resets Midnight UTC)";
          if (lastPublishedStatusMsg !== exhaustedMsg) {
            await publishNow(exhaustedMsg, false);
          }
          await sleepAbortable(3000);
          continue;
        }
        if (!cachedAbairQuota || (abairQuotaExhaustedUntilMs > 0 && nowMs >= abairQuotaExhaustedUntilMs)) {
          await fetchAbairQuotaSummary(abairQuotaExhaustedUntilMs > 0 && nowMs >= abairQuotaExhaustedUntilMs);
        }
        if (isAbairQuotaDepleted(cachedAbairQuota)) {
          abairQuotaExhaustedUntilMs = computeAbairResetUtcMs(cachedAbairQuota);
          cachedAbairQuota = {
            ...cachedAbairQuota,
            status: "exhausted",
            leftMinutesEst: 0,
            updatedAtMs: Date.now(),
          };
          cachedAbairQuotaAt = Date.now();
          childUrl = "";
          resetSessionQueues();
          const exhaustedMsg = "ABAIR daily token limit reached (resets Midnight UTC)";
          if (lastPublishedStatusMsg !== exhaustedMsg) {
            console.warn(
              `${exhaustedMsg} (${cachedAbairQuota.left} tokens left; locked until ${new Date(abairQuotaExhaustedUntilMs).toISOString()}, 0 API calls)`
            );
            await publishNow(exhaustedMsg, false);
          }
          await sleepAbortable(3000);
          continue;
        }
        abairQuotaExhaustedUntilMs = 0;
      }

      if (!childUrl) {
        if (pausedAtMs > 0 || publishedSegments.length === 0) {
          publishedSegments.length = 0;
          await publishNow("Connecting to RTÉ Raidió na Gaeltachta...");
        }
        pausedAtMs = 0;
        childUrl = await resolveChildPlaylistUrl(RNAG_HLS_URL);
        lastProcessedSeq = -1;
        sessionHasPublished = false;
        consecutiveErrors = 0;
        segFetchErrors = 0;
        sessionClock = { knownStartBySeq: new Map(), lastSeq: -1, lastEndUtcMs: NaN };
        adTracker.reset();
        resetSessionQueues();
        lastPlaylistPollMs = 0;
        console.log(`Connected to RTÉ HLS child playlist: ${childUrl}`);
        await publishNow("Listening for live Irish...");
      }

      if (lastPlaylistPollMs === 0 || Date.now() - lastPlaylistPollMs >= POLL_INTERVAL_MS) {
        await pollChildPlaylistIntoQueue(false);
        if (!childUrl) {
          await sleepAbortable(2000);
          continue;
        }
      }

      if (audioQueue.length + readyChunks.length > 1) {
        trimAllBuffersForBehindMs(presence.maxBehindMs);
      }

      const hasPendingHalted = Array.from(inFlight.values()).some((e) => e.done && e.kind === "halted");
      while (!hasPendingHalted && inFlight.size < MAX_CONCURRENT_BATCHES && running) {
        if (readyChunks.length > 0) {
          const chunk = readyChunks.shift();
          if (!chunk) break;
          launchBatchWorker([chunk], sessionEpoch);
          processedAny = true;
          continue;
        }
        if (audioQueue.length === 0) break;
        const segItem = audioQueue.shift();
        if (!segItem) break;
        if (PAUSE_SLICING_ENABLED) {
          const sliceOutcome = await classifyAndSliceNextRawSegment(segItem, sessionEpoch);
          if (sliceOutcome === "paused" || sliceOutcome === "cap" || sliceOutcome === "discard") {
            break;
          }
          processedAny = true;
          continue;
        }
        // Guard against pairing non-contiguous segments across gaps/trims when HLS_PAIR_SEGMENTS=2
        if (pendingPair.length > 0 && segItem.seq !== pendingPair[pendingPair.length - 1].seq + 1) {
          const orphanBatch = pendingPair.splice(0);
          launchBatchWorker(orphanBatch, sessionEpoch);
          processedAny = true;
          if (inFlight.size >= MAX_CONCURRENT_BATCHES) {
            audioQueue.unshift(segItem);
            break;
          }
        }
        pendingPair.push(segItem);
        if (pendingPair.length < HLS_PAIR_SEGMENTS) continue;
        const batch = pendingPair.splice(0, HLS_PAIR_SEGMENTS);
        launchBatchWorker(batch, sessionEpoch);
        processedAny = true;
      }

      if (await flushCompletedInOrder()) {
        processedAny = true;
      }
    } catch (err) {
      if (!running || shutdownController.signal.aborted) break;
      consecutiveErrors++;
      if (consecutiveErrors >= 3) {
        console.warn(`Publisher loop warning (${consecutiveErrors}/3, resetting session):`, err.message);
        childUrl = "";
        resetSessionQueues();
        consecutiveErrors = 0;
      } else {
        console.warn(`Publisher loop warning (retry ${consecutiveErrors}/3 on same session):`, err.message);
      }
      await sleepAbortable(2500);
      continue;
    }

    const elapsedMs = Date.now() - iterStartMs;
    const targetTickMs = inFlight.size > 0 || processedAny ? 250 : POLL_INTERVAL_MS;
    const sleepMs = Math.max(100, targetTickMs - elapsedMs);
    await sleepAbortable(sleepMs);
  }
  await closeYamnetIfLoaded();
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  runPublisher().catch((err) => {
    console.error("Fatal publisher error:", err);
    process.exit(1);
  });
}
