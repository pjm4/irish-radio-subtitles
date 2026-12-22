import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ROOT_DIR = path.resolve(__dirname, "..");

function formatBuildTimestampUtc(date) {
  const d = date instanceof Date && Number.isFinite(date.getTime()) ? date : new Date();
  const pad = (n) => String(n).padStart(2, "0");
  return (
    `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}${pad(d.getUTCDate())}.` +
    `${pad(d.getUTCHours())}${pad(d.getUTCMinutes())}Z`
  );
}

function parseBuildTimestamp(raw) {
  const value = String(raw || "").trim();
  if (!value) return null;
  if (/^\d{10,13}$/.test(value)) {
    const ms = value.length <= 10 ? Number(value) * 1000 : Number(value);
    const d = new Date(ms);
    return Number.isFinite(d.getTime()) ? d : null;
  }
  const compact = value.match(/^(\d{4})(\d{2})(\d{2})\.(\d{2})(\d{2})Z$/i);
  if (compact) {
    const [, y, mo, da, h, mi] = compact;
    const d = new Date(Date.UTC(Number(y), Number(mo) - 1, Number(da), Number(h), Number(mi)));
    return Number.isFinite(d.getTime()) ? d : null;
  }
  const d = new Date(value);
  return Number.isFinite(d.getTime()) ? d : null;
}

function readEnvOrFileBuildDate(rootDir, allowFileFallback) {
  const fromEnv = parseBuildTimestamp(process.env.BUILD_TIME);
  if (fromEnv) return fromEnv;
  if (!allowFileFallback) return null;
  try {
    return parseBuildTimestamp(fs.readFileSync(path.join(rootDir, ".build-time"), "utf8"));
  } catch {
    return null;
  }
}

function computePublisherBuildInfo() {
  const startedAtMs = Date.now();
  let gitSha = "";
  let commitDate = null;
  let isDirty = false;
  try {
    const logOut = execFileSync("git", ["log", "-1", "--format=%h %ct"], {
      cwd: ROOT_DIR,
      encoding: "utf8",
      timeout: 2000,
      stdio: ["ignore", "pipe", "ignore"],
    }).trim();
    const [sha, epochSec] = logOut.split(/\s+/);
    if (sha && /^[0-9a-f]{4,16}$/i.test(sha)) gitSha = sha;
    if (epochSec && Number.isFinite(Number(epochSec))) {
      commitDate = new Date(Number(epochSec) * 1000);
    }
    const dirtyOut = execFileSync("git", ["status", "--porcelain", "--", "publisher"], {
      cwd: ROOT_DIR,
      encoding: "utf8",
      timeout: 2000,
      stdio: ["ignore", "pipe", "ignore"],
    }).trim();
    isDirty = dirtyOut.length > 0;
  } catch {}

  if (!gitSha) {
    const envSha = (process.env.BUILD_SHA || "").trim();
    if (/^[0-9a-f]{4,16}$/i.test(envSha)) gitSha = envSha;
  }

  const explicitBuildDate = readEnvOrFileBuildDate(ROOT_DIR, !commitDate);
  let buildDate = explicitBuildDate || commitDate;
  if (!explicitBuildDate && (isDirty || !buildDate)) {
    try {
      buildDate = fs.statSync(__filename).mtime;
    } catch {
      buildDate = new Date(startedAtMs);
    }
  }
  const timestamp = formatBuildTimestampUtc(buildDate);
  const shaSuffix = gitSha ? `-${gitSha}${isDirty ? "*" : ""}` : "";
  return {
    id: `${timestamp}${shaSuffix}`,
    startedAtMs,
  };
}

const PUBLISHER_BUILD = computePublisherBuildInfo();

const RNAG_HLS_URL =
  process.env.RNAG_HLS_URL || "https://www.rte.ie/manifests/rnag.m3u8";
const ABAIR_API_KEY = (process.env.ABAIR_API_KEY || process.env.ABAIR_KEY || "").trim();
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || process.env.GEMINI_KEY || "").trim();
const APP_SECRET = (process.env.APP_SECRET || "").trim();
const ABAIR_BASE = "https://api.abair.ie/v4";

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
const MIN_ABAIR_SEGMENT_TOKENS = Math.max(700, HLS_PAIR_SEGMENTS * 700);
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
const YAMNET_SHADOW_LOG_PATH =
  process.env.YAMNET_SHADOW_LOG_PATH ||
  path.join(ROOT_DIR, "public", "data", "yamnet_shadow.jsonl");

let yamnetModulePromise = null;
let yamnetDisabledReason = "";

async function runYamnetClassifier(aacBuf, durationSec) {
  if (YAMNET_MODE === "off" || yamnetDisabledReason) return null;
  try {
    if (!yamnetModulePromise) {
      yamnetModulePromise = import("./yamnet/yamnet-gate.mjs");
    }
    const mod = await yamnetModulePromise;
    return await mod.classifyAacWithYamnet(aacBuf, durationSec);
  } catch (err) {
    yamnetDisabledReason = err?.message || String(err);
    console.warn(`[YAMNet ${YAMNET_MODE}] Disabled after error (falling back to Gemini): ${yamnetDisabledReason}`);
    return null;
  }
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

const GEMINI_FALLBACK_MODELS = [
  "gemini-3.1-flash-lite-preview",
  "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite",
  "gemini-flash-lite-latest",
  "gemini-3-flash-preview",
];
const rateLimitedModels = new Map();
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
      signal: AbortSignal.timeout(6000),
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
      leftMinutesEst: Math.floor(left / (64 * 60)),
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

// Parse ID3v2 header + frames (PRIV pts, TXXX cue_type/ad_id/cue_id/ad_vast, TLEN, TIT2, TENC)
// and strip leading ID3v2 bytes so downstream ASR gets clean ADTS AAC audio.
export function parseHlsAacSegment(buf) {
  let id3End = 0;
  let isAd = false;
  let privMs = null;
  let cueId = "";
  let adId = "";
  let tlenMs = null;
  let sawBroadcastEncoder = false;

  if (buf.length >= 10 && buf[0] === 0x49 && buf[1] === 0x44 && buf[2] === 0x33) {
    const version = buf[3];
    const tagSize =
      ((buf[6] & 0x7f) << 21) |
      ((buf[7] & 0x7f) << 14) |
      ((buf[8] & 0x7f) << 7) |
      (buf[9] & 0x7f);
    id3End = Math.min(buf.length, 10 + tagSize);

    let pos = 10;
    while (pos + 10 <= id3End) {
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
      const dataEnd = dataStart + frameSize;
      if (frameSize <= 0 || dataEnd > id3End) break;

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
      } else if (frameId === "TENC") {
        sawBroadcastEncoder = true;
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

    if (!isAd && id3End > 10) {
      const id3Text = buf.subarray(0, id3End).toString("latin1");
      if (
        id3Text.includes("ad_vast") ||
        /cue_type[^\x20-\x7e]*ad\b/i.test(id3Text) ||
        /advertisement/i.test(id3Text)
      ) {
        isAd = true;
      }
    }
  }

  return {
    isAd,
    privMs,
    cueId,
    adId,
    tlenMs,
    sawBroadcastEncoder,
    id3Bytes: id3End,
    audioBytes: buf.subarray(id3End),
  };
}

// Tracks Triton Digital pre-roll ads per HLS session using cue_id/ad_id + TLEN + PRIV PTS.
// Triton leaves #EXTINF:...,Advertisement and ID3 ad_vast/cue_type=ad frozen on live broadcast
// segments indefinitely after a pre-roll ad finishes, so ads must expire once TLEN elapses.
export function createTritonAdTracker() {
  let activeAdKey = "";
  let activeAdEndPtsMs = null;
  let activeAdSegmentsSeen = 0;
  let activeAdMaxSegments = 4;
  let hasSeenAnySegment = false;
  const expiredAdKeys = new Set();

  return {
    reset() {
      activeAdKey = "";
      activeAdEndPtsMs = null;
      activeAdSegmentsSeen = 0;
      activeAdMaxSegments = 4;
      hasSeenAnySegment = false;
      expiredAdKeys.clear();
    },
    isSegmentActiveAd({ isAdTitle, parsed, durSec = 9.98458 }) {
      const isFirst = !hasSeenAnySegment;
      hasSeenAnySegment = true;
      const hasAdTag = Boolean(isAdTitle || parsed.isAd);
      if (!hasAdTag) {
        if (activeAdKey) {
          expiredAdKeys.add(activeAdKey);
          activeAdKey = "";
          activeAdEndPtsMs = null;
        }
        return false;
      }

      const adKey = parsed.cueId || parsed.adId || "default_ad";
      if (expiredAdKeys.has(adKey)) {
        return false;
      }

      const durationMs = Math.max(10000, Math.min(60000, parsed.tlenMs || 35000));
      const ptsMs = parsed.privMs;
      const segDurMs = Math.max(1000, Math.round((durSec || 9.98458) * 1000));

      if (adKey !== activeAdKey) {
        if (activeAdKey) expiredAdKeys.add(activeAdKey);
        activeAdKey = adKey;
        activeAdSegmentsSeen = 1;
        activeAdMaxSegments = Math.max(1, Math.round(durationMs / segDurMs));
        if (ptsMs !== null && Number.isFinite(ptsMs)) {
          // On the first segment observed in a session (e.g. seg #2 at priv=9984ms), Triton's
          // pre-roll ad started at priv=0ms, so subtract the already-elapsed portion.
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
        expiredAdKeys.add(adKey);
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
    headers: { "User-Agent": "CloisGaeilgePublisher/1.0" },
    signal: AbortSignal.timeout(10000),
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

async function waitGeminiSpacing() {
  const now = Date.now();
  const target = Math.max(now, nextGeminiStartMs);
  nextGeminiStartMs = target + 350;
  const waitMs = target - now;
  if (waitMs > 0) {
    await new Promise((r) => setTimeout(r, waitMs));
  }
}

async function callGemini(bodyObj) {
  await waitGeminiSpacing();
  const now = Date.now();
  const active = GEMINI_FALLBACK_MODELS.filter((m) => (rateLimitedModels.get(m) || 0) < now);
  const candidates = active.length ? active : GEMINI_FALLBACK_MODELS;
  let firstErr = "";
  let lastErr = "No Gemini model succeeded";
  let lastStatus = 0;

  for (const model of candidates) {
    try {
      const reqBody = bodyObj?.generationConfig && !bodyObj.generationConfig.thinkingConfig
        ? {
            ...bodyObj,
            generationConfig: {
              ...bodyObj.generationConfig,
              ...(/^gemini-3/i.test(model)
                ? { thinkingConfig: { thinkingLevel: "minimal" } }
                : /^gemini-2\.5-/i.test(model)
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
          signal: AbortSignal.timeout(15000),
        }
      );
      if (res.ok) return await res.json();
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
          const capErr = new Error(lastErr);
          capErr.source = "gemini";
          capErr.httpStatus = res.status;
          capErr.isRateLimit = true;
          capErr.isSpendCap = true;
          throw capErr;
        }
        rateLimitedModels.set(model, Date.now() + 15000);
        continue;
      }
      const fatal = new Error(lastErr);
      fatal.source = "gemini";
      fatal.httpStatus = res.status;
      throw fatal;
    } catch (err) {
      if (err?.isSpendCap || (err?.source === "gemini" && err?.httpStatus && err.httpStatus !== 429 && err.httpStatus !== 503)) {
        throw err;
      }
      lastErr = err?.message || String(err);
      if (!firstErr) firstErr = lastErr;
      rateLimitedModels.set(model, Date.now() + 10000);
    }
  }
  const combinedMsg = firstErr && firstErr !== lastErr ? `${firstErr} | last: ${lastErr}` : lastErr;
  const err = new Error(combinedMsg);
  err.source = "gemini";
  err.httpStatus = lastStatus;
  err.isRateLimit = lastStatus === 429 || lastStatus === 503 || /429|rate.?limit|spend.?cap/i.test(combinedMsg);
  throw err;
}

export async function detectSpokenIrish(audioBuf, mimeType, durationSec = 10) {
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
  });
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

async function transcribeWithAbair(audioBuf, fileName, mimeType) {
  for (let attempt = 0; attempt < 2; attempt++) {
    try {
      const form = new FormData();
      form.append("file", new Blob([audioBuf], { type: mimeType }), fileName);
      form.append("captpunct", "true");
      const res = await fetch(`${ABAIR_BASE}/recognition/batch`, {
        method: "POST",
        headers: { "abair-api-key": ABAIR_API_KEY },
        body: form,
        signal: AbortSignal.timeout(18000),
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
      return String(data.text || "").trim();
    } catch (err) {
      if (err && !err.source) err.source = "abair";
      if (attempt === 0 && !err?.isQuotaError && (!err?.httpStatus || err.httpStatus >= 500)) {
        await new Promise((r) => setTimeout(r, 600));
        continue;
      }
      throw err;
    }
  }
  return "";
}

export async function translateIrish(gaText) {
  const json = await callGemini({
    contents: [
      {
        parts: [
          {
            text:
              `Translate Irish radio to natural English. JSON only: {"en":"string"}\n\n` +
              gaText,
          },
        ],
      },
    ],
    generationConfig: {
      responseMimeType: "application/json",
      responseSchema: {
        type: "OBJECT",
        properties: { en: { type: "STRING" } },
        required: ["en"],
      },
      temperature: 0.1,
      maxOutputTokens: 180,
    },
  });
  const raw = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
  try {
    const parsed = JSON.parse(raw);
    return {
      en: String(parsed.en || "").trim(),
      notes: [],
      isAd: detectBroadcastAdFromText(gaText),
    };
  } catch {
    return { en: "", notes: [], isAd: detectBroadcastAdFromText(gaText) };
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

async function uploadJsonToR2(jsonString) {
  if (!R2_ENABLED) return;
  const host = `${R2_ACCOUNT_ID}.r2.cloudflarestorage.com`;
  const canonicalUri = `/${R2_BUCKET}/${R2_OBJECT_KEY}`;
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
    signal: AbortSignal.timeout(10000),
  });
  if (!res.ok) {
    const errText = await res.text().catch(() => "");
    throw new Error(`R2 upload HTTP ${res.status}: ${errText.slice(0, 160)}`);
  }
}

async function writeFeed(feedObj) {
  const jsonString = JSON.stringify(feedObj, null, 2);
  fs.mkdirSync(path.dirname(LOCAL_OUT_PATH), { recursive: true });
  const tmp = `${LOCAL_OUT_PATH}.tmp.${process.pid}`;
  await fs.promises.writeFile(tmp, jsonString, "utf8");
  await fs.promises.rename(tmp, LOCAL_OUT_PATH);

  if (R2_ENABLED) {
    await uploadJsonToR2(jsonString);
  }
}

const PAUSE_KEEP_SESSION_MS = 125000;
const PAUSE_POLL_INTERVAL_MS = 3000;
const MAX_PAUSED_BUFFER_SEGS = 18;
const MAX_LISTENER_BEHIND_MS = 130000;
const LIVE_FRONTIER_CUSHION_MS = 32000;

async function fetchListenerPresence() {
  if (!PRESENCE_URL) return { active: true, maxBehindMs: 0 };
  try {
    const headers = { "X-Publisher-Build": PUBLISHER_BUILD.id };
    if (APP_SECRET) headers["X-App-Secret"] = APP_SECRET;
    const res = await fetch(PRESENCE_URL, { headers, signal: AbortSignal.timeout(4000) });
    if (!res.ok) return { active: false, maxBehindMs: 0 };
    const data = await res.json();
    const active = Number(data.activeListeners ?? data.listeners ?? 0) > 0;
    const rawBehind = data.maxBehindMs;
    const parsedBehind = rawBehind !== undefined && rawBehind !== null ? Number(rawBehind) : NaN;
    const maxBehindMs = Number.isFinite(parsedBehind)
      ? Math.max(0, Math.min(MAX_LISTENER_BEHIND_MS, parsedBehind))
      : PAUSE_KEEP_SESSION_MS;
    return { active, maxBehindMs };
  } catch {
    // Fail closed when presence gating is enabled so ABAIR never runs unattended
    return { active: false, maxBehindMs: 0 };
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

  console.log(
    `Clois Gaeilge HLS Publisher starting | Build=${PUBLISHER_BUILD.id} | Source=${RNAG_HLS_URL} | Pair=${HLS_PAIR_SEGMENTS}x10s | Concurrency=${MAX_CONCURRENT_BATCHES} | ` +
    `Audio=raw-AAC | R2=${R2_ENABLED ? `${R2_BUCKET}/${R2_OBJECT_KEY}` : "local-only"} | ` +
    `Presence=${PRESENCE_URL || "disabled (always-on)"} | DryRun=${DRY_RUN} | Yamnet=${YAMNET_MODE}`
  );
  if (PRESENCE_URL) {
    console.log("Waiting for an active listener to press Play (0 API tokens while idle)...");
  }

  let childUrl = "";
  let lastProcessedSeq = -1;
  let sessionHasPublished = false;
  let lastPublishedStatusMsg = "";
  let consecutiveErrors = 0;
  let abairQuotaExhaustedUntilMs = 0;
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
  const pendingPair = [];
  const inFlight = new Map(); // order -> entry (kept in insertion/chronological order)
  const publishedSegments = [];
  let running = true;

  const requeueBatch = (batch) => {
    if (!Array.isArray(batch) || batch.length === 0) return;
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
    sessionEpoch++;
    inFlight.clear();
    audioQueue.length = 0;
    pendingPair.length = 0;
  };

  const stop = (sig) => {
    console.log(`Received ${sig}, stopping HLS publisher...`);
    running = false;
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
      headers: { "User-Agent": "CloisGaeilgePublisher/1.0" },
      signal: AbortSignal.timeout(10000),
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
        headers: { "User-Agent": "CloisGaeilgePublisher/1.0" },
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
        pendingPair.length = 0;
        console.log(
          `Segment #${seg.seq}: Skipping active Triton pre-roll ad ` +
          `(priv=${parsed.privMs ?? "?"}ms, tlen=${parsed.tlenMs ?? "?"}ms, 0 tokens)`
        );
        if (!pausedMode && publishedSegments.length === 0 && lastPublishedStatusMsg !== "Skipping RTÉ pre-roll ad...") {
          await publishNow("Skipping RTÉ pre-roll ad...");
        }
        continue;
      }

      audioQueue.push({
        seq: seg.seq,
        startUtcMs: seg.startUtcMs,
        endUtcMs: seg.endUtcMs,
        audioBytes: parsed.audioBytes,
      });
      while (audioQueue.length > MAX_PAUSED_BUFFER_SEGS) {
        audioQueue.shift();
      }
      queuedAny = true;
    }
    return queuedAny;
  };

  const launchBatchWorker = (batch, epochAtStart) => {
    const order = nextBatchOrder++;
    const startUtcMs = batch[0].startUtcMs;
    const endUtcMs = batch[batch.length - 1].endUtcMs;
    const combinedAac = Buffer.concat(batch.map((b) => b.audioBytes));
    const fp = extractAdtsFingerprints(combinedAac);
    const entry = {
      order,
      epoch: epochAtStart,
      batch,
      startUtcMs,
      endUtcMs,
      fp,
      done: false,
      kind: "pending",
    };
    inFlight.set(order, entry);

    (async () => {
      const tStart = Date.now();
      let gateMs = 0;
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
            const yamnet = await runYamnetClassifier(combinedAac, batchDurSec);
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
              if (GEMINI_API_KEY) {
                const geminiGate = await detectSpokenIrish(combinedAac, "audio/aac", batchDurSec);
                gate = { ...geminiGate, gateSource: "gemini", yamnet };
              } else {
                gate = {
                  hasSpokenIrish: true,
                  category: "spoken_irish",
                  speechStartSec: yamnet?.speechStartSec ?? null,
                  speechEndSec: yamnet?.speechEndSec ?? null,
                  gateSource: "yamnet",
                  yamnetReason: yamnet?.reason || "borderline_no_gemini",
                  yamnet,
                };
              }
            }
          } else {
            const yamnetShadowPromise =
              YAMNET_MODE === "shadow" && !yamnetShadow
                ? runYamnetClassifier(combinedAac, batchDurSec)
                : Promise.resolve(yamnetShadow);
            const geminiGate = await detectSpokenIrish(combinedAac, "audio/aac", batchDurSec);
            gate = { ...geminiGate, gateSource: "gemini" };
            yamnetShadow = await yamnetShadowPromise;
            if (yamnetShadow) batch[0]._cachedYamnetShadow = yamnetShadow;
          }
          batch[0]._cachedGate = gate;
        }
        gateMs = Date.now() - tGate;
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
          entry.kind = "music";
          entry.gate = gate;
          entry.category = gate.category;
          entry.isEnglish = gate.category === "spoken_english";
          entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
          return;
        }
        if (PRESENCE_URL && !(await fetchListenerPresence()).active) {
          entry.kind = "halted";
          entry.haltReason = "Listener left foreground mid-segment — preserving segment in RAM before ABAIR (0 ABAIR tokens).";
          return;
        }
        let gaRaw = batch[0]._cachedGa;
        if (!gaRaw) {
          const tAbair = Date.now();
          gaRaw = await transcribeWithAbair(combinedAac, `rnag_hls_${batch[0].seq}.aac`, "audio/aac");
          abairMs = Date.now() - tAbair;
          batch[0]._cachedGa = gaRaw;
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
          entry.kind = "music";
          entry.gate = gate;
          entry.category = "noise";
          entry.isEnglish = false;
          entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
          return;
        }
        let tr = { en: "", notes: [], isAd: false };
        if (PRESENCE_URL && !(await fetchListenerPresence()).active) {
          entry.kind = "halted";
          entry.haltReason = "Listener left foreground after ABAIR — preserving transcript in RAM before Gemini translation (0 extra tokens).";
          return;
        }
        try {
          const tTr = Date.now();
          tr = await translateIrish(gaRaw);
          trMs = Date.now() - tTr;
        } catch (trErr) {
          console.warn(`Segment #${batch[0].seq}: Gemini translation failed (${trErr?.message || trErr}) — publishing Irish transcript without English.`);
        }
        if (epochAtStart !== sessionEpoch || !running) {
          entry.kind = "discard";
          return;
        }
        entry.kind = "speech";
        entry.gate = gate;
        entry.gaRaw = gaRaw;
        entry.tr = tr;
        entry.timings = { totalMs: Date.now() - tStart, gateMs, abairMs, trMs };
      } catch (segErr) {
        if (segErr?.source === "abair" && (segErr?.isQuotaError || isAbairQuotaOrAuthError(segErr?.httpStatus, segErr?.message))) {
          entry.kind = "quota";
          entry.error = segErr;
        } else {
          entry.kind = "error";
          entry.error = segErr;
        }
      } finally {
        entry.done = true;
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

      if (entry.kind === "error") {
        console.warn(`Segment #${entry.batch[0].seq} skipped after error: ${entry.error?.message || "unknown"}`);
        if (entry.error?.source === "gemini" && entry.error?.isRateLimit && publishedSegments.length === 0) {
          const msg = entry.error?.isSpendCap
            ? "Subtitles paused — Gemini monthly spend cap reached"
            : "Subtitles delayed (Gemini rate limit) — retrying...";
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
          prevSeg.speechEndUtcMs = trimmed.speechEndUtcMs;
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
        const span = computeSpeechSpanUtcMs({
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          speechStartSec: entry.gate.speechStartSec,
          speechEndSec: entry.gate.speechEndSec,
          gaText: entry.gaRaw,
          prevIsMusic,
        });
        item = {
          id: nextSegId++,
          seq: entry.batch[0].seq,
          startUtcMs: entry.startUtcMs,
          endUtcMs: entry.endUtcMs,
          speechStartUtcMs: span.speechStartUtcMs,
          speechEndUtcMs: span.speechEndUtcMs,
          isMusic: false,
          isAd: Boolean(entry.tr.isAd),
          ga: entry.gaRaw,
          en: entry.tr.en,
          notes: entry.tr.notes,
          fp: entry.fp,
          ...(segEnv ? { env: segEnv } : {}),
        };
        const spanTag =
          item.speechStartUtcMs > entry.startUtcMs || item.speechEndUtcMs < entry.endUtcMs
            ? ` [speech ${((item.speechStartUtcMs - entry.startUtcMs) / 1000).toFixed(1)}-${((item.speechEndUtcMs - entry.startUtcMs) / 1000).toFixed(1)}s]`
            : "";
        const tm = entry.timings;
        const gatePrefix = entry.gate?.gateSource === "yamnet" ? "y" : "g";
        const timingTag = tm
          ? ` (${(tm.totalMs / 1000).toFixed(1)}s: ${gatePrefix}${(tm.gateMs / 1000).toFixed(1)} a${(tm.abairMs / 1000).toFixed(1)} t${(tm.trMs / 1000).toFixed(1)})`
          : "";
        console.log(`Segment #${entry.batch[0].seq}${item.isAd ? " [AD]" : ""}${spanTag}${timingTag}: ${item.ga.slice(0, 72)}`);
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
            pausedIdleCleared = true;
          }
        }
        await new Promise((r) => setTimeout(r, inFlight.size > 0 ? 350 : 1500));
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
          const dropped = trimPausedBufferForBehindMs(audioQueue, presence.maxBehindMs);
          console.log(
            `Resuming existing RTÉ HLS session after ${Math.round(pausedForMs / 1000)}s pause ` +
            `(queued=${audioQueue.length}, dropped=${dropped}, behind=${Math.round(presence.maxBehindMs / 1000)}s).`
          );
          await publishNow(`Live (${new Date().toLocaleTimeString("en-IE")})`);
        }
      }

      // Gate BEFORE connecting to RTÉ so an exhausted ABAIR daily quota makes 0 RTÉ, 0 Gemini, and 0 ABAIR calls until Midnight UTC
      if (!DRY_RUN) {
        const nowMs = Date.now();
        if (abairQuotaExhaustedUntilMs > 0 && nowMs < abairQuotaExhaustedUntilMs) {
          if (childUrl) {
            childUrl = "";
            resetSessionQueues();
          }
          const exhaustedMsg = "ABAIR daily token limit reached (resets Midnight UTC)";
          if (lastPublishedStatusMsg !== exhaustedMsg) {
            await publishNow(exhaustedMsg, false);
          }
          await new Promise((r) => setTimeout(r, 3000));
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
          await new Promise((r) => setTimeout(r, 3000));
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
          await new Promise((r) => setTimeout(r, 2000));
          continue;
        }
      }

      if (audioQueue.length > 1) {
        trimPausedBufferForBehindMs(audioQueue, presence.maxBehindMs);
      }

      const hasPendingHalted = Array.from(inFlight.values()).some((e) => e.done && e.kind === "halted");
      while (!hasPendingHalted && audioQueue.length > 0 && inFlight.size < MAX_CONCURRENT_BATCHES && running) {
        const segItem = audioQueue.shift();
        if (!segItem) break;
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
      consecutiveErrors++;
      if (consecutiveErrors >= 3) {
        console.warn(`Publisher loop warning (${consecutiveErrors}/3, resetting session):`, err.message);
        childUrl = "";
        resetSessionQueues();
        consecutiveErrors = 0;
      } else {
        console.warn(`Publisher loop warning (retry ${consecutiveErrors}/3 on same session):`, err.message);
      }
      await new Promise((r) => setTimeout(r, 2500));
      continue;
    }

    const elapsedMs = Date.now() - iterStartMs;
    const targetTickMs = inFlight.size > 0 || processedAny ? 250 : POLL_INTERVAL_MS;
    const sleepMs = Math.max(100, targetTickMs - elapsedMs);
    await new Promise((r) => setTimeout(r, sleepMs));
  }
}

const isMain = process.argv[1] && path.resolve(process.argv[1]) === fileURLToPath(import.meta.url);
if (isMain) {
  runPublisher().catch((err) => {
    console.error("Fatal publisher error:", err);
    process.exit(1);
  });
}
