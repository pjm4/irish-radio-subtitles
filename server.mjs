import crypto from "node:crypto";
import { execFileSync } from "node:child_process";
import http from "node:http";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { fileURLToPath } from "node:url";
import zlib from "node:zlib";
import {
  createAdSubtitleCache,
  extractAdFingerprints,
  indexAdtsHashes,
  parseAdtsFrames,
  resolveAdCachePath,
  sliceAdtsIntoChunks,
} from "./ad-cache.mjs";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const PUBLIC_DIR = path.join(__dirname, "public");
const DATA_DIR = path.join(PUBLIC_DIR, "data");
const AD_CACHE_PATH = resolveAdCachePath(DATA_DIR);
const adSubtitleCache = createAdSubtitleCache(AD_CACHE_PATH);
const adSubmitInFlight = new Map();
const COMPRESSIBLE_STATIC_EXTS = new Set([".json", ".html", ".css", ".js", ".svg"]);
let liveFeedResponseCache = { key: "", rawBuf: null, gzBuf: null };

function acceptsGzipEncoding(req) {
  const raw = String(req.headers["accept-encoding"] || "");
  if (!/\bgzip\b/i.test(raw)) return false;
  return !/\bgzip\s*;\s*q\s*=\s*0(?:\.0+)?\b/i.test(raw);
}

function ifNoneMatchMatches(headerValue, etag) {
  const raw = String(headerValue || "").trim();
  if (!raw || !etag) return false;
  const target = etag.replace(/^W\//i, "");
  for (const part of raw.split(",")) {
    const token = part.trim();
    if (token === "*" || token.replace(/^W\//i, "") === target) {
      return true;
    }
  }
  return false;
}
const PORT = Number(process.env.PORT || 3456);
const HOST = process.env.HOST || "0.0.0.0";
const ABAIR_API_KEY = (process.env.ABAIR_API_KEY || process.env.ABAIR_KEY || "").trim();
const GEMINI_API_KEY = (process.env.GEMINI_API_KEY || process.env.GEMINI_KEY || "").trim();
const ADMIN_KEY = (process.env.ADMIN_KEY || "").trim();
const APP_SECRET = (process.env.APP_SECRET || "").trim();
const PUBLIC_HLS_FEED = process.env.PUBLIC_HLS_FEED === "true";
const ALLOW_PUBLIC_TRANSCRIBE = process.env.ALLOW_PUBLIC_TRANSCRIBE !== "false";
const TRUST_PROXY = process.env.TRUST_PROXY === "true";
const TRUST_CLOUDFLARE = process.env.TRUST_CLOUDFLARE === "true";
const MAX_LIVE_VIEWERS = Math.max(5, Number(process.env.MAX_LIVE_VIEWERS || 200));
const IS_PROD = process.env.NODE_ENV === "production";

const BLOCKED_PUBLIC_DATA_FILES = new Set([
  "abair_jobs.json",
  "gemini_usage.json",
  "yamnet_shadow.jsonl",
  "ad_subtitles_cache.json",
  "word_translations_cache.json",
]);

function timingSafeStringEqual(supplied, expected) {
  const s = String(supplied || "").trim();
  const e = String(expected || "").trim();
  if (!s || !e) return false;
  const a = Buffer.from(s, "utf8");
  const b = Buffer.from(e, "utf8");
  return a.length === b.length && crypto.timingSafeEqual(a, b);
}

function isAdminRequest(req) {
  return Boolean(ADMIN_KEY && timingSafeStringEqual(req.headers["x-admin-key"], ADMIN_KEY));
}

function isLoopbackRemote(req) {
  const addr = String(req.socket?.remoteAddress || "");
  return addr === "127.0.0.1" || addr === "::1" || addr === "::ffff:127.0.0.1";
}

function isCrossSiteBrowserRequest(req) {
  const secFetchSite = String(req.headers["sec-fetch-site"] || "").trim().toLowerCase();
  if (secFetchSite === "cross-site") return true;
  const origin = String(req.headers.origin || "").trim();
  if (origin && origin !== "null") {
    const host = String(req.headers.host || "").trim().toLowerCase();
    try {
      const originHost = new URL(origin).host.toLowerCase();
      if (host && originHost !== host) return true;
    } catch {
      return true;
    }
  }
  return false;
}

function getBaseSecurityHeaders(extra = {}) {
  const headers = {
    "X-Content-Type-Options": "nosniff",
    "X-Frame-Options": "DENY",
    "Referrer-Policy": "no-referrer",
    ...extra,
  };
  if (IS_PROD && !headers["Strict-Transport-Security"]) {
    headers["Strict-Transport-Security"] = "max-age=31536000; includeSubDomains";
  }
  return headers;
}
const ABAIR_BASE = "https://api.abair.ie/v4";
const RNAG_LIVE_MP3_URL =
  "https://playerservices.streamtheworld.com/api/livestream-redirect/RTE_RAIDIO_NA_GAELTACHTA.mp3";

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

function computeFileBuildInfo(filePath, { scopeToFileCommit = false } = {}) {
  const startedAtMs = Date.now();
  const relPath = path.relative(__dirname, filePath).replace(/\\/g, "/");
  let gitSha = "";
  let commitDate = null;
  let isDirty = false;
  try {
    const logArgs = scopeToFileCommit
      ? ["log", "-1", "--format=%h %ct", "--", relPath]
      : ["log", "-1", "--format=%h %ct"];
    let logOut = execFileSync("git", logArgs, {
      cwd: __dirname,
      encoding: "utf8",
      timeout: 2000,
      stdio: ["ignore", "pipe", "ignore"],
    }).trim();
    if (!logOut && scopeToFileCommit) {
      logOut = execFileSync("git", ["log", "-1", "--format=%h %ct"], {
        cwd: __dirname,
        encoding: "utf8",
        timeout: 2000,
        stdio: ["ignore", "pipe", "ignore"],
      }).trim();
    }
    const [sha, epochSec] = logOut.split(/\s+/);
    if (sha && /^[0-9a-f]{4,16}$/i.test(sha)) gitSha = sha;
    if (epochSec && Number.isFinite(Number(epochSec))) {
      commitDate = new Date(Number(epochSec) * 1000);
    }
    const dirtyOut = execFileSync("git", ["status", "--porcelain", "--", relPath], {
      cwd: __dirname,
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

  const explicitBuildDate = readEnvOrFileBuildDate(__dirname, !commitDate);
  let buildDate = explicitBuildDate || commitDate;
  if (!explicitBuildDate && (isDirty || !buildDate)) {
    try {
      buildDate = fs.statSync(filePath).mtime;
    } catch {
      buildDate = new Date(startedAtMs);
    }
  }
  const timestamp = formatBuildTimestampUtc(buildDate);
  const shaSuffix = gitSha ? `-${gitSha}${isDirty ? "*" : ""}` : "";
  return {
    id: `${timestamp}${shaSuffix}`,
    timestamp,
    gitSha: gitSha ? `${gitSha}${isDirty ? "*" : ""}` : "",
    startedAtMs,
  };
}

// Captured once at process startup so clients always see the exact loaded server version
const SERVER_BUILD = computeFileBuildInfo(__filename);
let webBuildCache = { mtimeMs: -1, id: SERVER_BUILD.id };
function getWebBuildId() {
  const indexPath = path.join(PUBLIC_DIR, "index.html");
  try {
    const mtimeMs = fs.statSync(indexPath).mtimeMs;
    if (mtimeMs === webBuildCache.mtimeMs) return webBuildCache.id;
    const info = computeFileBuildInfo(indexPath, { scopeToFileCommit: true });
    webBuildCache = { mtimeMs, id: info.id };
    return info.id;
  } catch {
    return SERVER_BUILD.id;
  }
}

// Lightweight SSE live-reload for frontend edits in public/ (disabled in NODE_ENV=production)
const liveReloadClients = new Set();
let liveReloadDebounce = null;
if (!IS_PROD) {
  try {
    fs.watch(PUBLIC_DIR, { recursive: false }, (_eventType, fileName) => {
      if (!fileName || !/\.(html|css|js)$/i.test(String(fileName))) return;
      if (liveReloadDebounce) clearTimeout(liveReloadDebounce);
      liveReloadDebounce = setTimeout(() => {
        for (const client of liveReloadClients) {
          try {
            client.write("data: reload\n\n");
          } catch {
            liveReloadClients.delete(client);
          }
        }
      }, 120);
    });
  } catch {}
}

function writeFileAtomic(filePath, data, encoding) {
  const tmpPath = `${filePath}.tmp.${process.pid}.${Date.now()}.${Math.random().toString(36).slice(2, 7)}`;
  try {
    if (encoding) {
      fs.writeFileSync(tmpPath, data, encoding);
    } else {
      fs.writeFileSync(tmpPath, data);
    }
    fs.renameSync(tmpPath, filePath);
  } catch (err) {
    try {
      if (fs.existsSync(tmpPath)) fs.unlinkSync(tmpPath);
    } catch {}
    throw err;
  }
}

// Track Gemini 2.5 Flash token usage across the day (persisted on disk)
const GEMINI_USAGE_FILE = path.join(DATA_DIR, "gemini_usage.json");
function loadGeminiUsage() {
  const today = new Date().toISOString().slice(0, 10);
  try {
    if (fs.existsSync(GEMINI_USAGE_FILE)) {
      const saved = JSON.parse(fs.readFileSync(GEMINI_USAGE_FILE, "utf8"));
      const today = new Date().toISOString().slice(0, 10);
      if (saved.date === today) {
        return {
          activeModel: "gemini-2.5-flash-lite",
          ...saved,
        };
      }
    }
  } catch {}
  return {
    date: today,
    activeModel: "gemini-2.5-flash-lite",
    requestsToday: 0,
    promptTokens: 0,
    outputTokens: 0,
    totalTokens: 0,
    lastCallTokens: 0,
  };
}
const geminiUsage = loadGeminiUsage();
function recordGeminiUsage(usageMeta) {
  const today = new Date().toISOString().slice(0, 10);
  if (geminiUsage.date !== today) {
    geminiUsage.date = today;
    geminiUsage.requestsToday = 0;
    geminiUsage.promptTokens = 0;
    geminiUsage.outputTokens = 0;
    geminiUsage.totalTokens = 0;
  }
  const p = Number(usageMeta?.promptTokenCount || 0);
  const c = Number(usageMeta?.candidatesTokenCount || 0);
  const tot = Number(usageMeta?.totalTokenCount || p + c);
  geminiUsage.requestsToday += 1;
  geminiUsage.promptTokens += p;
  geminiUsage.outputTokens += c;
  geminiUsage.totalTokens += tot;
  geminiUsage.lastCallTokens = tot;
  try {
    writeFileAtomic(GEMINI_USAGE_FILE, JSON.stringify(geminiUsage, null, 2), "utf8");
  } catch {}
}

const DEFAULT_LIVE_CHUNK_SEC = 14;
const LIVE_SCRUB_WINDOW_SEC = 120; // Max scrub-back window behind live playback edge (~2 minutes)
const MAX_LIVE_INFLIGHT_CHUNKS = 6; // Safety ceiling for unready chunks if upstream API stalls
const LIVE_VIEWER_STALE_MS = 30000;
const LIVE_IDLE_GRACE_MS = 15000;

function getLiveFrontierCushionSec(chunkSec = liveDvr.chunkDurationSec) {
  return (Number(chunkSec) || DEFAULT_LIVE_CHUNK_SEC) + 2;
}

function getLiveMaxChunksSafetyCap(chunkSec = liveDvr.chunkDurationSec) {
  const sec = Math.max(8, Number(chunkSec) || DEFAULT_LIVE_CHUNK_SEC);
  return Math.ceil((LIVE_SCRUB_WINDOW_SEC + getLiveFrontierCushionSec(sec)) / sec) + 2 + MAX_LIVE_INFLIGHT_CHUNKS;
}

function pruneLiveDvrWindow() {
  const { bufferedSec } = getLiveReadyProgress();
  const minRetainedSec = Math.max(0, bufferedSec - getLiveFrontierCushionSec() - LIVE_SCRUB_WINDOW_SEC);
  let readyCount = 0;
  for (const c of liveDvr.chunks) {
    if (c.status === "ready") readyCount++;
    else break;
  }
  while (
    readyCount > 2 &&
    liveDvr.chunks.length > 0 &&
    liveDvr.chunks[0].status === "ready" &&
    (Number(liveDvr.chunks[0].end) || 0) <= minRetainedSec
  ) {
    const evicted = liveDvr.chunks.shift();
    readyCount--;
    if (evicted) {
      liveDvr.chunkBuffers.delete(evicted.seq);
    }
  }
  const hardCap = getLiveMaxChunksSafetyCap();
  while (liveDvr.chunks.length > hardCap) {
    const evicted = liveDvr.chunks.shift();
    if (evicted) {
      liveDvr.chunkBuffers.delete(evicted.seq);
    }
  }
}

let liveStartInFlight = null;

// Shared Multi-User Live RnaG DVR Session State (single upstream transcription shared across all listeners)
const liveDvr = {
  active: false,
  asrEngine: "abair", // ABAIR v4 handles Irish ASR; Gemini handles Music Gate & English translation
  geminiModel: "auto-lite",
  abortController: null,
  sessionId: 0,
  startedAt: 0,
  chunkDurationSec: DEFAULT_LIVE_CHUNK_SEC,
  bytesPerSec: 20000, // 160 kbps MP3 = 20,000 bytes/sec
  streamKey: "",
  streamUrl: "",
  streamTitle: "",
  sessionAudioUrl: "",
  timelineCursorSec: 0,
  chunks: [], // { seq, id, start, end, audioUrl, status, ga, en, notes, ... }
  chunkBuffers: new Map(), // seq -> { buffer: Buffer, start, end } (RAM ring buffer, zero disk I/O per listener)
  chunkListeners: new Set(), // Audio stream callbacks notified when a chunk becomes ready or session stops
  sseClients: new Map(), // res -> { cid, keepAlive }
  viewers: new Map(), // clientId -> lastSeenMs
  activeStreamSockets: new Map(), // clientId -> open audio socket count
  activeSseSockets: new Map(), // clientId -> open SSE socket count
  idleStopTimer: null,
  viewerReaperTimer: null,
  segments: [], // Normalized DVR segments compatible with the main player
  localSilenceSkipped: 0,
  lastError: null,
  quotaExhausted: false,
  statusMsg: "Idle",
};

function notifyLiveChunkListeners() {
  for (const fn of liveDvr.chunkListeners) {
    try {
      fn();
    } catch {}
  }
}

function getLiveReadyProgress() {
  let bufferedSec = 0;
  let firstReadySeq = -1;
  let latestReadySeq = -1;
  for (const c of liveDvr.chunks) {
    if (c.status !== "ready") break;
    if (firstReadySeq === -1) firstReadySeq = c.seq;
    latestReadySeq = c.seq;
    bufferedSec = Math.max(bufferedSec, Number(c.end) || 0);
  }
  return {
    bufferedSec: Number(bufferedSec.toFixed(2)),
    firstReadySeq,
    latestReadySeq,
  };
}

function getLiveViewerCount() {
  const unique = new Set();
  const now = Date.now();
  for (const [cid, lastSeen] of liveDvr.viewers) {
    if (now - lastSeen <= LIVE_VIEWER_STALE_MS) {
      unique.add(cid);
    }
  }
  for (const [cid, sockCount] of liveDvr.activeStreamSockets) {
    if (sockCount > 0) unique.add(cid);
  }
  for (const [cid, sseCount] of liveDvr.activeSseSockets) {
    if (sseCount > 0) unique.add(cid);
  }
  return unique.size;
}

function isKnownLiveViewer(clientId) {
  const cid = String(clientId || "").trim();
  if (!cid) return false;
  if ((liveDvr.activeStreamSockets.get(cid) || 0) > 0) return true;
  if ((liveDvr.activeSseSockets.get(cid) || 0) > 0) return true;
  const lastSeen = liveDvr.viewers.get(cid);
  return Boolean(lastSeen && Date.now() - lastSeen <= LIVE_VIEWER_STALE_MS);
}

function buildLiveSnapshot() {
  const prog = getLiveReadyProgress();
  return {
    active: liveDvr.active,
    activeApi: liveDvr.currentActiveApi || "abair",
    asrEngine: liveDvr.asrEngine,
    sessionId: liveDvr.sessionId,
    sessionAudioUrl: liveDvr.sessionAudioUrl,
    chunkDurationSec: liveDvr.chunkDurationSec,
    maxScrubWindowSec: LIVE_SCRUB_WINDOW_SEC,
    localSilenceSkipped: liveDvr.localSilenceSkipped || 0,
    viewerCount: getLiveViewerCount(),
    firstReadySeq: prog.firstReadySeq,
    latestReadySeq: prog.latestReadySeq,
    bufferedSec: prog.bufferedSec,
    statusMsg: liveDvr.statusMsg,
    lastError: liveDvr.lastError,
    quotaExhausted: Boolean(liveDvr.quotaExhausted),
    geminiUsage,
    chunks: liveDvr.chunks,
  };
}

function broadcastLiveSse(eventName, payload) {
  if (liveDvr.sseClients.size === 0) return;
  const frame = `event: ${eventName}\ndata: ${JSON.stringify(payload)}\n\n`;
  for (const [clientRes, meta] of liveDvr.sseClients) {
    if (clientRes.writableEnded || clientRes.destroyed) {
      if (meta?.keepAlive) clearInterval(meta.keepAlive);
      liveDvr.sseClients.delete(clientRes);
      continue;
    }
    try {
      clientRes.write(frame);
    } catch {
      if (meta?.keepAlive) clearInterval(meta.keepAlive);
      liveDvr.sseClients.delete(clientRes);
    }
  }
}

function broadcastLiveStatus() {
  const prog = getLiveReadyProgress();
  broadcastLiveSse("status", {
    active: liveDvr.active,
    activeApi: liveDvr.currentActiveApi || "abair",
    sessionId: liveDvr.sessionId,
    chunkDurationSec: liveDvr.chunkDurationSec,
    maxScrubWindowSec: LIVE_SCRUB_WINDOW_SEC,
    localSilenceSkipped: liveDvr.localSilenceSkipped || 0,
    viewerCount: getLiveViewerCount(),
    firstReadySeq: prog.firstReadySeq,
    latestReadySeq: prog.latestReadySeq,
    bufferedSec: prog.bufferedSec,
    statusMsg: liveDvr.statusMsg,
    lastError: liveDvr.lastError,
    quotaExhausted: Boolean(liveDvr.quotaExhausted),
    geminiUsage,
  });
}

function broadcastLiveChunk(chunkMeta) {
  pruneLiveDvrWindow();
  const prog = getLiveReadyProgress();
  const minRetainedSeq = liveDvr.chunks.length > 0 ? liveDvr.chunks[0].seq : 0;
  broadcastLiveSse("chunk", {
    sessionId: liveDvr.sessionId,
    chunk: chunkMeta,
    minRetainedSeq,
    maxScrubWindowSec: LIVE_SCRUB_WINDOW_SEC,
    activeApi: liveDvr.currentActiveApi || "abair",
    localSilenceSkipped: liveDvr.localSilenceSkipped || 0,
    viewerCount: getLiveViewerCount(),
    firstReadySeq: prog.firstReadySeq,
    latestReadySeq: prog.latestReadySeq,
    bufferedSec: prog.bufferedSec,
    statusMsg: liveDvr.statusMsg,
    geminiUsage,
  });
}

function touchLiveViewer(clientId) {
  const cid = String(clientId || "").trim();
  if (!cid) return;
  liveDvr.viewers.set(cid, Date.now());
  if (liveDvr.idleStopTimer) {
    clearTimeout(liveDvr.idleStopTimer);
    liveDvr.idleStopTimer = null;
  }
}

function scheduleIdleStopIfNoViewers(graceMs = LIVE_IDLE_GRACE_MS) {
  if (!liveDvr.active) return;
  if (getLiveViewerCount() > 0) return;
  if (graceMs <= 0) {
    stopLiveDvr("Stopped (no active listeners)");
    return;
  }
  if (liveDvr.idleStopTimer) return;
  liveDvr.idleStopTimer = setTimeout(() => {
    liveDvr.idleStopTimer = null;
    if (liveDvr.active && getLiveViewerCount() === 0) {
      stopLiveDvr("Stopped (no active listeners)");
    }
  }, graceMs);
}

function removeLiveViewer(clientId, { explicit = false } = {}) {
  const cid = String(clientId || "").trim();
  const prevCount = getLiveViewerCount();
  if (cid) {
    liveDvr.viewers.delete(cid);
    if (explicit) {
      liveDvr.activeStreamSockets.delete(cid);
      liveDvr.activeSseSockets.delete(cid);
    }
  }
  const nextCount = getLiveViewerCount();
  if (liveDvr.active && nextCount > 0 && nextCount !== prevCount) {
    broadcastLiveStatus();
  }
  scheduleIdleStopIfNoViewers(explicit ? 0 : LIVE_IDLE_GRACE_MS);
}

function startLiveViewerReaper() {
  if (liveDvr.viewerReaperTimer) {
    clearInterval(liveDvr.viewerReaperTimer);
  }
  liveDvr.viewerReaperTimer = setInterval(() => {
    if (!liveDvr.active) {
      clearInterval(liveDvr.viewerReaperTimer);
      liveDvr.viewerReaperTimer = null;
      return;
    }
    const prevCount = getLiveViewerCount();
    const now = Date.now();
    for (const [cid, lastSeen] of liveDvr.viewers) {
      const hasSocket =
        (liveDvr.activeStreamSockets.get(cid) || 0) > 0 ||
        (liveDvr.activeSseSockets.get(cid) || 0) > 0;
      if (!hasSocket && now - lastSeen > LIVE_VIEWER_STALE_MS) {
        liveDvr.viewers.delete(cid);
      }
    }
    const nextCount = getLiveViewerCount();
    if (nextCount > 0 && nextCount !== prevCount) {
      broadcastLiveStatus();
    }
    if (nextCount === 0) {
      scheduleIdleStopIfNoViewers(LIVE_IDLE_GRACE_MS);
    }
  }, 10000);
}

function stopLiveDvr(reason = "Stopped") {
  liveDvr.active = false;
  if (liveDvr.idleStopTimer) {
    clearTimeout(liveDvr.idleStopTimer);
    liveDvr.idleStopTimer = null;
  }
  if (liveDvr.viewerReaperTimer) {
    clearInterval(liveDvr.viewerReaperTimer);
    liveDvr.viewerReaperTimer = null;
  }
  if (liveDvr.abortController) {
    try {
      liveDvr.abortController.abort();
    } catch {}
    liveDvr.abortController = null;
  }
  liveDvr.statusMsg = reason;
  broadcastLiveSse("stop", {
    active: false,
    sessionId: liveDvr.sessionId,
    statusMsg: reason,
    lastError: liveDvr.lastError,
    quotaExhausted: Boolean(liveDvr.quotaExhausted),
  });
  liveDvr.viewers.clear();
  liveDvr.activeStreamSockets.clear();
  liveDvr.activeSseSockets.clear();
  liveDvr.chunkBuffers.clear();
  notifyLiveChunkListeners();
}

function isAbairQuotaOrAuthError(status, message = "", data = null) {
  const combined = `${message || ""} ${data?.message || ""} ${data?.error || ""} ${data?.detail || ""}`.toLowerCase();
  if (status === 402 || status === 429) return true;
  if (/(quota|daily.?cap|token.?limit|out of tokens|limit exceeded|cap reached|insufficient|exhausted|rate.?limit)/i.test(combined)) {
    return true;
  }
  if ((status === 401 || status === 403) && /(invalid|unauthorized|forbidden|disabled|suspended|expired|quota|limit|cap)/i.test(combined)) {
    return true;
  }
  return status === 401 || status === 403;
}

async function checkAbairQuotaAvailable(abairKey, minTokensRequired = 512) {
  try {
    const r = await fetch(`${ABAIR_BASE}/apikey/status`, {
      headers: { "abair-api-key": abairKey.trim() },
      signal: AbortSignal.timeout(8000),
    });
    const data = await r.json().catch(() => ({}));
    if (!r.ok) {
      if (isAbairQuotaOrAuthError(r.status, data?.message || data?.error, data)) {
        return {
          ok: false,
          status: r.status,
          error: data?.message || data?.error || `ABAIR API key rejected (HTTP ${r.status})`,
        };
      }
      return { ok: true };
    }
    const spent = Number(data.tokens_spent_today ?? data.tokensSpentToday ?? 0);
    const cap = Number(data.daily_cap ?? data.dailyCap ?? 0);
    const keyStatus = String(data.status || "active").toLowerCase();
    if (keyStatus !== "active" && keyStatus !== "ok") {
      return {
        ok: false,
        status: 403,
        error: `ABAIR API key status is "${data.status}".`,
      };
    }
    if (cap > 0) {
      const remaining = Math.max(0, cap - spent);
      if (remaining < minTokensRequired) {
        return {
          ok: false,
          status: 429,
          error: `ABAIR daily token quota exhausted (${remaining.toLocaleString()} left, need ${minTokensRequired.toLocaleString()}; ${spent.toLocaleString()} / ${cap.toLocaleString()} used). Resets at Midnight UTC.`,
        };
      }
      return { ok: true, remaining };
    }
    return { ok: true, remaining: null };
  } catch {
    // Transient network error checking status — let runtime error handling guard actual ASR calls
    return { ok: true };
  }
}

function isLikelyMusicOrNoiseHallucination(rawText) {
  const t = (rawText || "").trim();
  if (!t) return true;
  if (/^\(?\s*(ceol|ciúnas|music|silence)/i.test(t)) return true;
  // Strip punctuation/symbols and check word/character count
  const lettersOnly = t.replace(/[^\p{L}]+/gu, "");
  if (lettersOnly.length <= 3) return true; // e.g. "a", "an", "ó", "eh" during music
  const words = t
    .split(/\s+/)
    .map((w) => w.replace(/[^\p{L}]+/gu, ""))
    .filter(Boolean);
  if (words.length <= 1 && lettersOnly.length < 6) return true;
  return false;
}

// Align MP3 buffer to nearest MPEG Audio frame sync word (0xFF 0xE0..0xFF)
function alignMp3Frame(buf) {
  for (let i = 0; i < Math.min(buf.length - 2, 2048); i++) {
    if (buf[i] === 0xff && (buf[i + 1] & 0xe0) === 0xe0) {
      return buf.subarray(i);
    }
  }
  return buf;
}

const MP3_MPEG1_BITRATES = [0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 0];
const MP3_MPEG2_BITRATES = [0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160, 0];
const MP3_SAMPLE_RATES = {
  3: [44100, 48000, 32000],
  2: [22050, 24000, 16000],
  0: [11025, 12000, 8000],
};

function readMp3Bits(buf, byteStart, bitOffset, bitLen) {
  let val = 0;
  for (let i = 0; i < bitLen; i++) {
    const absBit = bitOffset + i;
    const byteIdx = byteStart + (absBit >> 3);
    const bitInByte = 7 - (absBit & 7);
    val = (val << 1) | ((buf[byteIdx] >> bitInByte) & 1);
  }
  return val;
}

function parseMp3FrameHeader(buf, offset) {
  if (offset + 4 > buf.length) return null;
  if (buf[offset] !== 0xff || (buf[offset + 1] & 0xe0) !== 0xe0) return null;
  const b1 = buf[offset + 1];
  const b2 = buf[offset + 2];
  const b3 = buf[offset + 3];
  const versionBits = (b1 >> 3) & 0x03;
  const layerBits = (b1 >> 1) & 0x03;
  const protectionBit = b1 & 0x01;
  const brIdx = (b2 >> 4) & 0x0f;
  const srIdx = (b2 >> 2) & 0x03;
  const padding = (b2 >> 1) & 0x01;
  const chMode = (b3 >> 6) & 0x03;
  if (versionBits === 1 || layerBits !== 1 || brIdx === 0 || brIdx === 15 || srIdx === 3) {
    return null;
  }
  const isMpeg1 = versionBits === 3;
  const brKbps = (isMpeg1 ? MP3_MPEG1_BITRATES : MP3_MPEG2_BITRATES)[brIdx];
  const sr = MP3_SAMPLE_RATES[versionBits][srIdx];
  const frameLen = Math.floor(((isMpeg1 ? 144 : 72) * brKbps * 1000) / sr) + padding;
  if (frameLen < 24) return null;
  return { isMpeg1, protectionBit, chMode, frameLen, sr };
}

// Extract one complete MP3 chunk cut strictly on MPEG audio frame boundaries so any subset of chunks
// concatenates gaplessly for late-joining listeners without audio glitches or timestamp drift.
function extractCompleteMp3Slice(pendingBuf, targetBytes, fallbackDurationSec) {
  let firstPos = -1;
  const maxScan = Math.min(pendingBuf.length - 4, 8192);
  for (let i = 0; i <= maxScan; i++) {
    const hdr = parseMp3FrameHeader(pendingBuf, i);
    if (!hdr) continue;
    if (i + hdr.frameLen + 4 <= pendingBuf.length && parseMp3FrameHeader(pendingBuf, i + hdr.frameLen)) {
      firstPos = i;
      break;
    }
  }

  if (firstPos === -1) {
    if (pendingBuf.length >= targetBytes + 8192) {
      return {
        slice: Buffer.from(pendingBuf.subarray(0, targetBytes)),
        rest: pendingBuf.subarray(targetBytes),
        durationSec: fallbackDurationSec,
      };
    }
    return null;
  }

  let pos = firstPos;
  let totalDurSec = 0;
  let frames = 0;
  const targetEnd = firstPos + targetBytes;

  while (pos + 4 <= pendingBuf.length) {
    const hdr = parseMp3FrameHeader(pendingBuf, pos);
    if (!hdr) {
      pos++;
      continue;
    }
    if (pos + hdr.frameLen > pendingBuf.length) {
      // Wait for the rest of this boundary frame before slicing
      return null;
    }
    pos += hdr.frameLen;
    totalDurSec += (hdr.isMpeg1 ? 1152 : 576) / hdr.sr;
    frames++;
    if (pos >= targetEnd) {
      return {
        slice: Buffer.from(pendingBuf.subarray(firstPos, pos)),
        rest: pendingBuf.subarray(pos),
        durationSec: frames > 0 ? Number(totalDurSec.toFixed(3)) : fallbackDurationSec,
      };
    }
  }
  return null;
}

// Zero-dependency local dead-air detector using MPEG Layer III side-info global_gain & part2_3_length.
// Skips silent chunks before calling Gemini Music Gate or ABAIR (0 API tokens).
function detectMp3SilenceLocal(buf) {
  const t0 = Date.now();
  let i = 0;
  if (buf.length >= 10 && buf[0] === 0x49 && buf[1] === 0x44 && buf[2] === 0x33) {
    const tagSize =
      ((buf[6] & 0x7f) << 21) |
      ((buf[7] & 0x7f) << 14) |
      ((buf[8] & 0x7f) << 7) |
      (buf[9] & 0x7f);
    i = Math.min(buf.length, 10 + tagSize);
  }

  const frameGains = [];
  let locked = false;
  while (i + 4 <= buf.length) {
    const hdr = parseMp3FrameHeader(buf, i);
    if (!hdr) {
      locked = false;
      i++;
      continue;
    }
    if (i + hdr.frameLen > buf.length) break;
    if (!locked && i + hdr.frameLen + 4 <= buf.length && !parseMp3FrameHeader(buf, i + hdr.frameLen)) {
      i++;
      continue;
    }
    locked = true;

    const sideStart = i + 4 + (hdr.protectionBit === 0 ? 2 : 0);
    const nCh = hdr.chMode === 3 ? 1 : 2;
    const nGr = hdr.isMpeg1 ? 2 : 1;
    const grBits = hdr.isMpeg1 ? 59 : 63;
    let bitPos = hdr.isMpeg1 ? (nCh === 1 ? 18 : 20) : (nCh === 1 ? 9 : 10);
    const sideBytes = hdr.isMpeg1 ? (nCh === 1 ? 17 : 32) : (nCh === 1 ? 9 : 17);

    if (sideStart + sideBytes <= buf.length) {
      let maxEffGain = 0;
      for (let gr = 0; gr < nGr; gr++) {
        for (let ch = 0; ch < nCh; ch++) {
          const part23 = readMp3Bits(buf, sideStart, bitPos, 12);
          const bigVal = readMp3Bits(buf, sideStart, bitPos + 12, 9);
          const gGain = readMp3Bits(buf, sideStart, bitPos + 21, 8);
          bitPos += grBits;
          const eff = part23 <= 12 && bigVal === 0 ? 0 : gGain;
          if (eff > maxEffGain) maxEffGain = eff;
        }
      }
      frameGains.push(maxEffGain);
    }
    i += hdr.frameLen;
  }

  if (frameGains.length < 10) {
    return { isSilent: false, frames: frameGains.length, p95: 0, activeRatio: 1, elapsedMs: Date.now() - t0 };
  }

  const ACTIVE_GAIN_THRESHOLD = 125;
  const sorted = [...frameGains].sort((a, b) => a - b);
  const p95 = sorted[Math.floor(sorted.length * 0.95)];
  let activeFrames = 0;
  for (let k = 0; k < frameGains.length; k++) {
    if (frameGains[k] >= ACTIVE_GAIN_THRESHOLD) activeFrames++;
  }
  const activeRatio = activeFrames / frameGains.length;
  const isSilent = p95 < ACTIVE_GAIN_THRESHOLD && activeRatio < 0.06;
  return {
    isSilent,
    frames: frameGains.length,
    p95,
    activeRatio: Number(activeRatio.toFixed(3)),
    elapsedMs: Date.now() - t0,
  };
}

async function recognizeLiveChunkWithAbair(audioBuffer, fileName, abairKey, mimeType = "audio/mpeg") {
  const t0 = Date.now();
  for (let attempt = 0; attempt < 2; attempt++) {
    const form = new FormData();
    const blob = new Blob([audioBuffer], { type: mimeType });
    form.append("file", blob, fileName);
    form.append("captpunct", "true");

    const res = await fetch(`${ABAIR_BASE}/recognition/batch`, {
      method: "POST",
      headers: { "abair-api-key": abairKey.trim() },
      body: form,
      signal: AbortSignal.timeout(35000),
    });
    const rawText = await res.text();
    let data = null;
    try {
      data = JSON.parse(rawText);
    } catch {
      // Upstream Cloudflare/proxy returned HTML (e.g., 502/503/520) — retry once briefly
      if (attempt === 0) {
        await new Promise((r) => setTimeout(r, 900));
        continue;
      }
      throw new Error(`ABAIR gateway error (HTTP ${res.status})`);
    }
    if (!res.ok) {
      const errMsg = data?.message || data?.error || `ABAIR batch HTTP ${res.status}`;
      const isFatal = isAbairQuotaOrAuthError(res.status, errMsg, data);
      if (!isFatal && attempt === 0 && res.status >= 500) {
        await new Promise((r) => setTimeout(r, 900));
        continue;
      }
      const err = new Error(errMsg);
      err.httpStatus = res.status;
      err.isQuotaError = isFatal;
      throw err;
    }
    return {
      text: (data.text || "").trim(),
      elapsedMs: Date.now() - t0,
    };
  }
  throw new Error("ABAIR batch recognition failed");
}

let cachedGeminiModel = null;
const rateLimitedModels = new Map(); // modelName -> expiry timestamp
const GEMINI_FALLBACK_MODELS = [
  "gemini-3.1-flash-lite-preview",
  "gemini-3.5-flash-lite",
  "gemini-3.1-flash-lite",
  "gemini-flash-lite-latest",
  "gemini-3-flash-preview",
];
const ALLOWED_GEMINI_MODELS = new Set(["auto-lite", ...GEMINI_FALLBACK_MODELS]);

function sanitizeGeminiModel(requested) {
  const cleaned = String(requested || "auto-lite").trim();
  return ALLOWED_GEMINI_MODELS.has(cleaned) ? cleaned : "auto-lite";
}

async function callGeminiGenerateContent(geminiKey, bodyObj, preferredModel = "auto-lite") {
  const key = geminiKey.trim();
  const safePreferredModel = sanitizeGeminiModel(preferredModel);
  const now = Date.now();

  // Discover available models on this key and prioritize Flash-Lite (highest free RPM/RPD quota)
  if (!cachedGeminiModel) {
    try {
      const mRes = await fetch("https://generativelanguage.googleapis.com/v1beta/models", {
        headers: { "x-goog-api-key": key },
        signal: AbortSignal.timeout(15000),
      });
      if (mRes.ok) {
        const mJson = await mRes.json();
        const avail = (mJson.models || [])
          .filter((m) => (m.supportedGenerationMethods || []).includes("generateContent"))
          .map((m) => m.name.replace(/^models\//, ""));
        const preferred =
          avail.find((n) => /flash-lite/i.test(n) && /3\.1|2\.5/i.test(n)) ||
          avail.find((n) => /flash-lite/i.test(n)) ||
          avail.find((n) => /flash/i.test(n) && !/tts|image/i.test(n)) ||
          avail.find((n) => /gemini/i.test(n));
        if (preferred && /^[a-zA-Z0-9._-]+$/.test(preferred)) {
          cachedGeminiModel = preferred;
          console.log(`Auto-selected highest-quota Gemini model for key: ${cachedGeminiModel}`);
        }
      }
    } catch {}
  }

  let baseOrder = GEMINI_FALLBACK_MODELS;
  if (safePreferredModel && safePreferredModel !== "auto-lite") {
    baseOrder = [safePreferredModel, ...GEMINI_FALLBACK_MODELS.filter((m) => m !== safePreferredModel)];
  } else if (cachedGeminiModel) {
    baseOrder = [cachedGeminiModel, ...GEMINI_FALLBACK_MODELS.filter((m) => m !== cachedGeminiModel)];
  }

  // Filter out models that hit 429 within the last 60 seconds so we immediately rotate to another model's quota bucket!
  const activeCandidates = baseOrder.filter((m) => (rateLimitedModels.get(m) || 0) < now);
  const candidates = activeCandidates.length ? activeCandidates : baseOrder;

  let lastErr = "No Gemini model succeeded";
  for (const modelName of candidates) {
    let res;
    try {
      res = await fetch(
        `https://generativelanguage.googleapis.com/v1beta/models/${encodeURIComponent(modelName)}:generateContent`,
        {
          method: "POST",
          headers: {
            "Content-Type": "application/json",
            "x-goog-api-key": key,
          },
          body: JSON.stringify(bodyObj),
          signal: AbortSignal.timeout(55000),
        }
      );
    } catch (fetchErr) {
      lastErr = `Gemini (${modelName}) timed out or failed: ${fetchErr.message}`;
      console.warn(`${lastErr} — rotating to next Gemini model...`);
      rateLimitedModels.set(modelName, Date.now() + 65000);
      continue;
    }
    if (res.ok) {
      cachedGeminiModel = modelName;
      geminiUsage.activeModel = modelName;
      const json = await res.json();
      recordGeminiUsage(json.usageMetadata);
      return json;
    }
    const errText = await res.text();
    lastErr = `Gemini (${modelName}) HTTP ${res.status}: ${errText.slice(0, 240)}`;
    // If 429 rate-limited, 503 overloaded, or 404 unavailable, mark cooldown and rotate immediately to the next Gemini model!
    if (res.status === 429 || res.status === 503 || /rate limit|quota|RESOURCE_EXHAUSTED|overloaded|unavailable/i.test(errText)) {
      console.warn(`Model ${modelName} hit HTTP ${res.status} — rotating to next Gemini model...`);
      rateLimitedModels.set(modelName, Date.now() + 65000);
      if (cachedGeminiModel === modelName) cachedGeminiModel = null;
      continue;
    }
    if (res.status === 404 || /no longer available|not found|not supported/i.test(errText)) {
      rateLimitedModels.set(modelName, Date.now() + 3600000);
      if (cachedGeminiModel === modelName) cachedGeminiModel = null;
      continue;
    }
    throw new Error(lastErr);
  }
  throw new Error(lastErr);
}

// Parse Gemini JSON safely even if a runaway repetition loop truncated the response
function safeParseGeminiJson(rawText, fallback = {}) {
  try {
    return JSON.parse(rawText);
  } catch {
    const gaMatch = rawText.match(/"ga"\s*:\s*"((?:[^"\\]|\\.)*)/);
    const enMatch = rawText.match(/"en"\s*:\s*"((?:[^"\\]|\\.)*)/);
    const musicMatch = rawText.match(/"isMusicOrNonIrish"\s*:\s*(true|false)/);
    const speechMatch = rawText.match(/"hasSpokenIrish"\s*:\s*(true|false)/);
    const catMatch = rawText.match(/"category"\s*:\s*"([^"]*)/);
    return {
      isMusicOrNonIrish: musicMatch ? musicMatch[1] === "true" : false,
      hasSpokenIrish: speechMatch ? speechMatch[1] === "true" : true,
      category: catMatch ? catMatch[1] : "spoken_irish",
      ga: gaMatch ? gaMatch[1].slice(0, 260) : "",
      en: enMatch ? enMatch[1].slice(0, 260) : "",
      notes: [],
      ...fallback,
    };
  }
}

// Fast, low-token Gemini gatekeeper: detects whether an audio slice has spoken Irish vs music/silence/English
async function detectSpokenIrishWithGemini(mp3Buffer, preferredModel = "auto-lite") {
  if (!GEMINI_API_KEY) {
    throw new Error("Missing GEMINI_API_KEY in server .env");
  }
  const t0 = Date.now();
  try {
    const audioB64 = mp3Buffer.toString("base64");
    const json = await callGeminiGenerateContent(
      GEMINI_API_KEY,
      {
        contents: [
          {
            parts: [
              {
                inlineData: {
                  mimeType: "audio/mp3",
                  data: audioB64,
                },
              },
              {
                text:
                  `Classify this short Irish radio clip.\n` +
                  `Set "hasSpokenIrish": true if a human is SPEAKING Irish (Gaeilge) talk/news/interview/announcement (even with quiet background music or occasional English names).\n` +
                  `Set "hasSpokenIrish": false ONLY if it is singing/song lyrics, instrumental music, a musical jingle without speech, silence, or purely spoken English.\n` +
                  `Return ONLY valid JSON: {"hasSpokenIrish": boolean, "category": "spoken_irish" | "music" | "spoken_english" | "silence"}`,
              },
            ],
          },
        ],
        generationConfig: {
          responseMimeType: "application/json",
          temperature: 0.0,
          maxOutputTokens: 200,
        },
      },
      preferredModel
    );
    const rawText = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
    const parsed = safeParseGeminiJson(rawText, { hasSpokenIrish: true, category: "spoken_irish" });
    return {
      hasSpokenIrish: parsed.hasSpokenIrish !== false,
      category: parsed.category || (parsed.hasSpokenIrish === false ? "music" : "spoken_irish"),
      elapsedMs: Date.now() - t0,
    };
  } catch (e) {
    console.warn("Gemini music gate error (forwarding to ABAIR):", e.message);
    return { hasSpokenIrish: true, category: "gate_fallback", elapsedMs: Date.now() - t0 };
  }
}

async function processLiveChunk(sessionId, seq, rawBuffer, startSec, endSec, queueRef = null) {
  if (!liveDvr.active || liveDvr.sessionId !== sessionId) return;

  const fileName = `rnag_live_${sessionId}_${seq}.mp3`;
  const aligned = alignMp3Frame(rawBuffer);
  let audioReleased = false;
  const appendReadyAudio = () => {
    if (!audioReleased && liveDvr.active && liveDvr.sessionId === sessionId) {
      audioReleased = true;
      liveDvr.chunkBuffers.set(seq, { buffer: aligned, start: startSec, end: endSec });
      notifyLiveChunkListeners();
    }
  };

  const audioUrl = liveDvr.sessionAudioUrl;
  const clockTime = new Date().toLocaleTimeString("en-IE", {
    hour: "2-digit",
    minute: "2-digit",
    second: "2-digit",
  });

  const engineLabel = "ABAIR API";
  const showShort = (liveDvr.streamTitle || "RnaG").slice(0, 32);
  const chunkMeta = {
    seq,
    id: seq + 1,
    start: Number(startSec.toFixed(2)),
    end: Number(endSec.toFixed(2)),
    audioUrl,
    status: "checking",
    section: `🔴 ${showShort} · ${clockTime} · ${engineLabel}`,
    ga: "🎧 Ag éisteacht leis an aer...",
    en: "Listening for spoken Irish...",
    notes: [],
  };
  liveDvr.chunks.push(chunkMeta);

  // Rolling window capped to ~2 min behind the live playback frontier (+ hard safety cap)
  pruneLiveDvrWindow();

  const runApiTask = async () => {
    if (!liveDvr.active || liveDvr.sessionId !== sessionId || liveDvr.quotaExhausted) return;
    liveDvr.statusMsg = `Checking Chunk #${seq + 1} (${Math.round(startSec)}s–${Math.round(endSec)}s)...`;
    broadcastLiveStatus();
    try {
    // Local dead-air / silence pre-check: skips silent chunks with 0 Gemini and 0 ABAIR tokens
    const localSilence = detectMp3SilenceLocal(aligned);
    if (localSilence.isSilent) {
      liveDvr.currentActiveApi = "local";
      liveDvr.localSilenceSkipped = (liveDvr.localSilenceSkipped || 0) + 1;
      chunkMeta.isMusic = true;
      chunkMeta.ga = "🎵 Ceol";
      chunkMeta.en = "Music";
      chunkMeta.notes = [];
      chunkMeta.asrMs = localSilence.elapsedMs;
      chunkMeta.section = `🔴 ${showShort} · ${clockTime} (Local Silence Gate · 0 tok)`;
      chunkMeta.status = "ready";
      liveDvr.statusMsg = `Local silence gate skipped Chunk #${seq + 1} (0 API tokens)`;
      appendReadyAudio();
      broadcastLiveChunk(chunkMeta);
      return;
    }

    // Gate with Gemini first so music/silence/English spends 0 ABAIR tokens!
    liveDvr.currentActiveApi = "gemini";
    liveDvr.statusMsg = `🎵 Checking Chunk #${seq + 1} (${Math.round(startSec)}s–${Math.round(endSec)}s) via Gemini Music Gate...`;
    broadcastLiveStatus();
    const gate = await detectSpokenIrishWithGemini(aligned, liveDvr.geminiModel);
    if (!liveDvr.active || liveDvr.sessionId !== sessionId) return;

    if (!gate.hasSpokenIrish) {
      liveDvr.currentActiveApi = "gemini";
      chunkMeta.isMusic = true;
      chunkMeta.ga =
        gate.category === "spoken_english"
          ? "🗣️ (Spoken English — skipped)"
          : "🎵 Ceol";
      chunkMeta.en =
        gate.category === "spoken_english"
          ? "(Spoken English on air)"
          : "Music";
      chunkMeta.notes = [];
      chunkMeta.asrMs = gate.elapsedMs;
      chunkMeta.section = `🔴 ${showShort} · ${clockTime} (Gemini Gate: ${gate.category})`;
      chunkMeta.status = "ready";
      liveDvr.statusMsg = `🎵 Gemini detected ${gate.category} on Chunk #${seq + 1}`;
      appendReadyAudio();
      broadcastLiveChunk(chunkMeta);
      return;
    }
    liveDvr.currentActiveApi = "abair";
    chunkMeta.status = "transcribing";
    chunkMeta.ga = `🎙️ Ag aithint Gaeilge bheo (${engineLabel})...`;
    chunkMeta.en = "⏳ Transcribing live speech...";
    liveDvr.statusMsg = `🎙️ Spoken Irish detected — transcribing Chunk #${seq + 1} via ABAIR API...`;
    broadcastLiveStatus();

    const asr = await recognizeLiveChunkWithAbair(aligned, fileName, ABAIR_API_KEY);
    if (!liveDvr.active || liveDvr.sessionId !== sessionId) return;

    const isSilence = isLikelyMusicOrNoiseHallucination(asr.text);
    const gaText = isSilence ? "🎵 Ceol" : asr.text;
    let enText = "";
    let notes = [];

    if (!isSilence) {
      const [translated] = await translateSegmentsBatch(
        [{ id: seq + 1, start: startSec, end: endSec, ga: gaText, en: "", notes: [] }]
      );
      enText = translated?.en || "";
      notes = translated?.notes || [];
    } else {
      enText = "Music";
    }

    chunkMeta.isMusic = isSilence;
    chunkMeta.ga = gaText;
    chunkMeta.en = enText;
    chunkMeta.notes = notes;
    chunkMeta.asrMs = asr.elapsedMs;
    chunkMeta.section = `🔴 ${showShort} · ${clockTime} (ABAIR ${(asr.elapsedMs / 1000).toFixed(1)}s)`;
    chunkMeta.status = "ready";
    liveDvr.statusMsg = `Live stream active (ABAIR API) · Chunk #${seq + 1} ready in ${(asr.elapsedMs / 1000).toFixed(1)}s`;
    appendReadyAudio();
    broadcastLiveChunk(chunkMeta);
  } catch (err) {
    const isQuotaStop = Boolean(err?.isQuotaError) || isAbairQuotaOrAuthError(err?.httpStatus, err?.message);
    if (isQuotaStop && liveDvr.asrEngine === "abair") {
      const idx = liveDvr.chunks.indexOf(chunkMeta);
      if (idx !== -1) liveDvr.chunks.splice(idx, 1);
      liveDvr.quotaExhausted = true;
      liveDvr.lastError = err.message;
      invalidateAbairStatusCache();
      stopLiveDvr(`Stopped: ABAIR quota/key limit reached (${err.message})`);
      console.warn(`Live DVR stopped immediately due to ABAIR quota/auth error: ${err.message}`);
      return;
    }
    chunkMeta.isMusic = true;
    chunkMeta.ga = "🎵 Ceol";
    chunkMeta.en = "Music";
    liveDvr.lastError = err.message;
    chunkMeta.status = "ready";
    liveDvr.statusMsg = `ASR warning on chunk #${seq + 1}: ${err.message}`;
    appendReadyAudio();
    broadcastLiveChunk(chunkMeta);
  } finally {
    // Only release audio bytes into the playable HTTP stream once this chunk's transcript/translation/card is ready
    if (!liveDvr.quotaExhausted) {
      appendReadyAudio();
    }
  }
  };

  if (queueRef) {
    queueRef.current = queueRef.current.then(runApiTask);
    await queueRef.current;
  } else {
    await runApiTask();
  }
}

async function startLiveDvrStream({
  asrEngine = "abair",
  geminiModel = "auto-lite",
  chunkDurationSec = DEFAULT_LIVE_CHUNK_SEC,
  streamKey = "live-rnag",
  streamUrl = RNAG_LIVE_MP3_URL,
  streamTitle = "RTÉ Raidió na Gaeltachta Beo",
  initialClientId = "",
}) {
  stopLiveDvr();

  const sessionId = Date.now();
  const abortController = new AbortController();
  liveDvr.active = true;
  liveDvr.asrEngine = asrEngine;
  liveDvr.geminiModel = geminiModel;
  liveDvr.abortController = abortController;
  liveDvr.sessionId = sessionId;
  liveDvr.startedAt = Date.now();
  liveDvr.chunkDurationSec = chunkDurationSec;
  liveDvr.bytesPerSec = 20000;
  liveDvr.streamKey = streamKey;
  liveDvr.streamUrl = streamUrl;
  liveDvr.streamTitle = streamTitle;
  liveDvr.sessionAudioUrl = `/api/live/stream.mp3?sid=${sessionId}`;
  liveDvr.timelineCursorSec = 0;
  liveDvr.chunks = [];
  liveDvr.chunkBuffers = new Map();
  liveDvr.localSilenceSkipped = 0;
  liveDvr.lastError = null;
  liveDvr.quotaExhausted = false;
  liveDvr.statusMsg = `Connecting to ${streamTitle}...`;
  if (initialClientId) {
    touchLiveViewer(initialClientId);
  }
  startLiveViewerReaper();
  broadcastLiveStatus();

  (async () => {
    try {
      const res = await fetch(streamUrl, {
        signal: abortController.signal,
        headers: {
          "User-Agent": "IrishRadioSubtitleDVR/1.0",
          "Icy-MetaData": "0",
        },
      });
      if (!res.ok || !res.body) {
        throw new Error(`Stream returned HTTP ${res.status}`);
      }

      // Live Icecast streams send icy-br (e.g. 160 kbps = 20,000 B/s)
      const icyBr = Number(res.headers.get("icy-br") || 160);
      const bytesPerSec = Math.round((icyBr * 1000) / 8) || 20000;
      liveDvr.bytesPerSec = bytesPerSec;
      const targetChunkBytes = bytesPerSec * chunkDurationSec;

      liveDvr.statusMsg = `Connected to ${streamTitle} (${icyBr} kbps MP3) — streaming live buffer...`;

      let pending = Buffer.alloc(0);
      let seq = 0;
      const connectedAt = Date.now();
      let drainInitialBurst = true;
      const chunkQueue = { current: Promise.resolve() };

      for await (const part of res.body) {
        if (!liveDvr.active || liveDvr.sessionId !== sessionId) break;
        const buf = Buffer.from(part);

        // StreamTheWorld CDNs immediately flush ~11s+ of stale ring-buffer audio during the first ~900ms of TCP connect.
        // Drain until >= 1150ms elapsed so live audio & subtitles start cleanly on what is airing NOW.
        if (drainInitialBurst) {
          if (Date.now() - connectedAt < 1150) {
            continue;
          }
          drainInitialBurst = false;
        }

        pending = Buffer.concat([pending, buf]);

        while (pending.length >= targetChunkBytes) {
          if (!liveDvr.active || liveDvr.sessionId !== sessionId) break;
          const extracted = extractCompleteMp3Slice(pending, targetChunkBytes, chunkDurationSec);
          if (!extracted) break;
          pending = extracted.rest;
          const currentSeq = seq++;
          const startSec = liveDvr.timelineCursorSec;
          const endSec = Number((startSec + extracted.durationSec).toFixed(3));
          liveDvr.timelineCursorSec = endSec;
          processLiveChunk(sessionId, currentSeq, extracted.slice, startSec, endSec, chunkQueue);
        }
      }
      if (liveDvr.active && liveDvr.sessionId === sessionId) {
        stopLiveDvr("Live stream ended");
      }
    } catch (err) {
      if (err.name !== "AbortError") {
        console.error("Live RnaG stream error:", err.message);
        liveDvr.lastError = err.message;
        stopLiveDvr(`Stream disconnected: ${err.message}`);
      }
    }
  })();
}

const MIME_TYPES = {
  ".html": "text/html; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".js": "text/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".svg": "image/svg+xml",
  ".srt": "text/plain; charset=utf-8",
};

const ABAIR_STATUS_CACHE_TTL_MS = 15000;
const ABAIR_STATUS_ERROR_CACHE_TTL_MS = 10000;
let abairStatusCache = { data: null, status: 200, expiresAt: 0 };
let abairStatusInFlight = null;
function invalidateAbairStatusCache() {
  abairStatusCache = { data: null, status: 200, expiresAt: 0 };
}
async function getCachedAbairStatus() {
  const now = Date.now();
  if (abairStatusCache.data && now < abairStatusCache.expiresAt) {
    return { status: abairStatusCache.status, data: abairStatusCache.data };
  }
  if (abairStatusInFlight) {
    return await abairStatusInFlight;
  }
  abairStatusInFlight = (async () => {
    try {
      const r = await fetch(`${ABAIR_BASE}/apikey/status`, {
        headers: { "abair-api-key": ABAIR_API_KEY },
        signal: AbortSignal.timeout(8000),
      });
      const rawText = await r.text();
      let data = null;
      try {
        data = rawText ? JSON.parse(rawText) : null;
      } catch {
        data = null;
      }
      const isObject = Boolean(data && typeof data === "object" && !Array.isArray(data));
      if (r.ok && isObject) {
        abairStatusCache = { data, status: r.status, expiresAt: Date.now() + ABAIR_STATUS_CACHE_TTL_MS };
        return { status: r.status, data };
      }
      if (!r.ok && isObject && r.status < 500) {
        abairStatusCache = { data, status: r.status, expiresAt: Date.now() + ABAIR_STATUS_ERROR_CACHE_TTL_MS };
        return { status: r.status, data };
      }
      const upstreamErr =
        (isObject && (data.message || data.error)) ||
        (r.ok
          ? "ABAIR status returned invalid JSON"
          : `ABAIR status temporarily unavailable (HTTP ${r.status})`);
      const mappedStatus = r.status >= 500 && r.status <= 504 ? r.status : 502;
      const errData = { error: String(upstreamErr), upstreamStatus: r.status };
      console.warn(`ABAIR /apikey/status failed (HTTP ${r.status}): ${errData.error}`);
      abairStatusCache = { data: errData, status: mappedStatus, expiresAt: Date.now() + ABAIR_STATUS_ERROR_CACHE_TTL_MS };
      return { status: mappedStatus, data: errData };
    } catch (err) {
      const msg =
        err?.name === "TimeoutError"
          ? "ABAIR status request timed out"
          : `ABAIR status request failed: ${err?.message || "network error"}`;
      const errData = { error: msg };
      console.warn(`ABAIR /apikey/status error: ${msg}`);
      abairStatusCache = { data: errData, status: 502, expiresAt: Date.now() + ABAIR_STATUS_ERROR_CACHE_TTL_MS };
      return { status: 502, data: errData };
    }
  })();
  try {
    return await abairStatusInFlight;
  } finally {
    abairStatusInFlight = null;
  }
}

// Lightweight zero-dependency per-IP rate limiter for expensive endpoints
const MAX_RATE_LIMIT_BUCKETS = 10000;
const rateLimitBuckets = new Map();
function getClientIp(req) {
  if (TRUST_PROXY) {
    const flyIp = req.headers["fly-client-ip"];
    if (flyIp) return String(flyIp).trim();
    if (TRUST_CLOUDFLARE) {
      const cfIp = req.headers["cf-connecting-ip"];
      if (cfIp) return String(cfIp).trim();
    }
    const xff = req.headers["x-forwarded-for"];
    if (xff) {
      const parts = String(xff)
        .split(",")
        .map((s) => s.trim())
        .filter(Boolean);
      if (parts.length > 0) return parts[parts.length - 1];
    }
  }
  return req.socket?.remoteAddress || "unknown";
}
function checkRateLimit(bucketName, ip, maxRequests, windowMs) {
  const key = `${bucketName}:${ip}`;
  const now = Date.now();
  let entry = rateLimitBuckets.get(key);
  if (!entry || now >= entry.resetAt) {
    entry = { count: 0, resetAt: now + windowMs };
    rateLimitBuckets.delete(key);
    rateLimitBuckets.set(key, entry);
  }
  entry.count += 1;
  if (rateLimitBuckets.size > 5000) {
    for (const [k, v] of rateLimitBuckets) {
      if (now >= v.resetAt) rateLimitBuckets.delete(k);
    }
    while (rateLimitBuckets.size > MAX_RATE_LIMIT_BUCKETS) {
      const oldestKey = rateLimitBuckets.keys().next().value;
      if (oldestKey === undefined) break;
      rateLimitBuckets.delete(oldestKey);
    }
  }
  if (entry.count > maxRequests) {
    return { ok: false, retryAfterSec: Math.max(1, Math.ceil((entry.resetAt - now) / 1000)) };
  }
  return { ok: true };
}

// Track active foreground Android/HLS listeners so the standalone HLS publisher only spends ABAIR/Gemini tokens while visible & playing
const HLS_PRESENCE_TTL_MS = 55000;
const HLS_PRESENCE_SEQ_TTL_MS = 10 * 60 * 1000;
const HLS_PUBLISHER_BUILD_TTL_MS = 60 * 1000;
const HLS_DEFAULT_BEHIND_MS = 125000;
const HLS_MAX_BEHIND_MS = 130000;
const MAX_HLS_PRESENCE_CLIENTS = 2000;
const MAX_HLS_PRESENCE_SEQS = 4000;
const hlsPresenceListeners = new Map(); // clientId -> { lastSeenMs, behindMs }
const hlsPresenceSeq = new Map(); // clientId -> { seq, updatedAt }
const hlsPublisherMeta = { build: "", lastSeenAt: 0 };
function getActivePublisherBuild() {
  if (!hlsPublisherMeta.build) return "";
  if (Date.now() - hlsPublisherMeta.lastSeenAt > HLS_PUBLISHER_BUILD_TTL_MS) return "";
  return hlsPublisherMeta.build;
}
function pruneHlsPresence() {
  const now = Date.now();
  let lastSeenMs = 0;
  let maxBehindMs = 0;
  for (const [cid, entry] of hlsPresenceListeners) {
    const ts = typeof entry === "number" ? entry : entry.lastSeenMs;
    const behindMs = typeof entry === "number" ? HLS_DEFAULT_BEHIND_MS : entry.behindMs;
    if (now - ts > HLS_PRESENCE_TTL_MS) {
      hlsPresenceListeners.delete(cid);
    } else {
      if (ts > lastSeenMs) lastSeenMs = ts;
      if (behindMs > maxBehindMs) maxBehindMs = behindMs;
    }
  }
  for (const [cid, entry] of hlsPresenceSeq) {
    if (now - entry.updatedAt > HLS_PRESENCE_SEQ_TTL_MS && !hlsPresenceListeners.has(cid)) {
      hlsPresenceSeq.delete(cid);
    }
  }
  while (hlsPresenceListeners.size > MAX_HLS_PRESENCE_CLIENTS) {
    const oldestKey = hlsPresenceListeners.keys().next().value;
    if (oldestKey === undefined) break;
    hlsPresenceListeners.delete(oldestKey);
  }
  while (hlsPresenceSeq.size > MAX_HLS_PRESENCE_SEQS) {
    const oldestKey = hlsPresenceSeq.keys().next().value;
    if (oldestKey === undefined) break;
    hlsPresenceSeq.delete(oldestKey);
  }
  return { activeListeners: hlsPresenceListeners.size, lastSeenMs, maxBehindMs };
}

function sendJson(res, status, data, extraHeaders = {}) {
  const body = JSON.stringify(data);
  res.writeHead(
    status,
    getBaseSecurityHeaders({
      "Content-Type": "application/json; charset=utf-8",
      "Content-Length": Buffer.byteLength(body),
      ...extraHeaders,
    })
  );
  res.end(body);
}

function readJsonBody(req, maxBytes = 256 * 1024) {
  return new Promise((resolve, reject) => {
    const chunks = [];
    let totalBytes = 0;
    let rejected = false;
    req.on("data", (c) => {
      if (rejected) return;
      totalBytes += c.length;
      if (totalBytes > maxBytes) {
        rejected = true;
        const err = new Error(`Request payload too large (limit ${Math.round(maxBytes / 1024)} KB)`);
        err.httpStatus = 413;
        reject(err);
        req.resume();
        return;
      }
      chunks.push(c);
    });
    req.on("end", () => {
      if (rejected) return;
      try {
        const raw = Buffer.concat(chunks).toString("utf8");
        resolve(raw ? JSON.parse(raw) : {});
      } catch (e) {
        e.httpStatus = 400;
        reject(e);
      }
    });
    req.on("error", (err) => {
      if (!rejected) reject(err);
    });
  });
}

const IRISH_KEY_PHRASES = [
  { re: /\bmar gheall ar\b/i, tip: "mar gheall ar = because of / about" },
  { re: /\bmar gheall\b/i, tip: "mar gheall = because / about" },
  { re: /\bchomh maith\b/i, tip: "chomh maith = as well / also" },
  { re: /\bos cionn\b/i, tip: "os cionn = over / above / more than" },
  { re: /\bfaoi láthair\b/i, tip: "faoi láthair = at the moment / currently" },
  { re: /\bin aghaidh\b/i, tip: "in aghaidh = against / per" },
  { re: /\bar feadh\b/i, tip: "ar feadh = throughout / for (duration)" },
  { re: /\bi bhfeidhm\b/i, tip: "i bhfeidhm = in effect / in force" },
  { re: /\bar fáil\b/i, tip: "ar fáil = available" },
  { re: /\ble fios\b/i, tip: "le fios = known" },
  { re: /\bi gcónaí\b/i, tip: "i gcónaí = always" },
  { re: /\bgo dtí\b/i, tip: "go dtí = until / up to" },
  { re: /\bgo leor\b/i, tip: "go leor = plenty / many" },
  { re: /\btar éis\b/i, tip: "tar éis = after" },
  { re: /\bde réir\b/i, tip: "de réir = according to" },
  { re: /\bar an aer\b/i, tip: "ar an aer = on air" },
  { re: /\bsa bhaile\b/i, tip: "sa bhaile = at home" },
  { re: /\ble chéile\b/i, tip: "le chéile = together" },
  { re: /\bar fad\b/i, tip: "ar fad = altogether / completely" },
  { re: /\bde bharr\b/i, tip: "de bharr = because of / due to" },
  { re: /\bi gceist\b/i, tip: "i gceist = involved / in question" },
  { re: /\bó shin\b/i, tip: "ó shin = ago / since then" },
  { re: /\bgo mór\b/i, tip: "go mór = greatly / very much" },
  { re: /\bgo maith\b/i, tip: "go maith = well / good" },
  { re: /\bar aghaidh\b/i, tip: "ar aghaidh = ahead / forward" },
  { re: /\bi dtaobh\b/i, tip: "i dtaobh = regarding / about" },
  { re: /\bar nós\b/i, tip: "ar nós = like / such as" },
  { re: /\bgo háirithe\b/i, tip: "go háirithe = especially / in particular" },
  { re: /\bi gcomparáid\b/i, tip: "i gcomparáid = in comparison" },
  { re: /\bar ball\b/i, tip: "ar ball = soon / shortly" },
  { re: /\bi láthair na huaire\b/i, tip: "i láthair na huaire = at the present time" },
];

function filterPhraseNotes(rawNotes) {
  if (!Array.isArray(rawNotes)) return [];
  const cleaned = [];
  for (const item of rawNotes) {
    const s = String(item || "").trim();
    if (!s || /^(Urú|Séimhiú|Saorbhriathar|Coitianta)\b/i.test(s)) continue;
    const eqIdx = s.indexOf("=");
    if (eqIdx === -1) continue;
    const lhs = s.slice(0, eqIdx).trim();
    let rhs = s.slice(eqIdx + 1).trim();
    rhs = rhs.replace(/\s*\([^)]*(?:genitive|lenition|eclipsis|urú|séimhiú)[^)]*\)/gi, "").trim();
    const lhsWords = lhs.split(/\s+/).filter(Boolean).length;
    if (lhsWords < 2 || lhsWords > 6 || !rhs) continue;
    const formatted = `${lhs} = ${rhs}`;
    if (!cleaned.includes(formatted)) cleaned.push(formatted);
    if (cleaned.length >= 2) break;
  }
  return cleaned;
}

function extractIrishNotes(gaText) {
  const notes = [];
  const text = String(gaText || "");
  for (const item of IRISH_KEY_PHRASES) {
    if (item.re.test(text) && !notes.includes(item.tip)) {
      notes.push(item.tip);
      if (notes.length >= 2) break;
    }
  }
  return notes;
}

async function translateWithGemini(segments, geminiKey = GEMINI_API_KEY) {
  if (!geminiKey) {
    throw new Error("Missing GEMINI_API_KEY in server .env");
  }
  const payload = segments.map((s) => ({ id: s.id, ga: s.ga }));
  const json = await callGeminiGenerateContent(geminiKey, {
    contents: [
      {
        parts: [
          {
            text:
              `Translate each Irish radio transcript segment into natural English and provide 0-2 multi-word Irish phrases from the segment.\n` +
              `Format EVERY note strictly as "irish phrase = short English meaning" (e.g. "i bhfeidhm = in effect", "os cionn = over / more than").\n` +
              `NEVER include single words, mutation labels (Urú/Séimhiú), grammar explanations, or full sentences in "notes".\n` +
              `Return ONLY a valid JSON array of objects: [{"id": number, "en": "string", "notes": ["irish phrase = short English meaning"]}].\n\n` +
              JSON.stringify(payload),
          },
        ],
      },
    ],
    generationConfig: { responseMimeType: "application/json" },
  });
  const text = json.candidates?.[0]?.content?.parts?.[0]?.text || "[]";
  return JSON.parse(text);
}

async function translateSegmentsBatch(segments) {
  if (!GEMINI_API_KEY) {
    throw new Error("Missing GEMINI_API_KEY in server .env");
  }
  const translated = await translateWithGemini(segments, GEMINI_API_KEY);
  const byId = new Map(translated.map((t) => [t.id, t]));
  return segments.map((s) => {
    const hit = byId.get(s.id);
    const phraseNotes = filterPhraseNotes(hit?.notes);
    return {
      ...s,
      en: hit?.en || s.en || "",
      notes: phraseNotes.length ? phraseNotes : extractIrishNotes(s.ga),
    };
  });
}

async function detectSpokenIrishAdWithGemini(aacBuffer, durationSec) {
  if (!GEMINI_API_KEY) {
    throw new Error("Missing GEMINI_API_KEY in server .env");
  }
  const durLabel = Number(durationSec || 30).toFixed(1);
  const json = await callGeminiGenerateContent(GEMINI_API_KEY, {
    contents: [
      {
        parts: [
          {
            inlineData: {
              mimeType: "audio/aac",
              data: aacBuffer.toString("base64"),
            },
          },
          {
            text:
              `Classify this ${durLabel}-second Irish radio advertisement.\n` +
              `Set "hasSpokenIrish": true if a human SPEAKS Irish (Gaeilge) in the ad (even with background music or occasional English brand/website names).\n` +
              `Set "hasSpokenIrish": false ONLY if the ENTIRE ad is spoken English, instrumental music/jingle without Irish speech, or silence.\n` +
              `If "hasSpokenIrish" is true, also estimate when the spoken Irish starts and ends within 0.0 to ${durLabel} seconds ("speechStartSec" and "speechEndSec", to 1 decimal place), excluding leading or trailing music-only / silence-only sections.\n` +
              `Return ONLY valid JSON: {"hasSpokenIrish": boolean, "category": "spoken_irish" | "music" | "spoken_english" | "silence", "speechStartSec": number, "speechEndSec": number}`,
          },
        ],
      },
    ],
    generationConfig: {
      responseMimeType: "application/json",
      temperature: 0.0,
      maxOutputTokens: 200,
    },
  });
  const rawText = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
  const parsed = safeParseGeminiJson(rawText, { hasSpokenIrish: false, category: "spoken_english" });
  const sStart = Number(parsed.speechStartSec);
  const sEnd = Number(parsed.speechEndSec);
  return {
    hasSpokenIrish: parsed.hasSpokenIrish === true,
    category: parsed.category || (parsed.hasSpokenIrish ? "spoken_irish" : "spoken_english"),
    speechStartSec: Number.isFinite(sStart) ? sStart : null,
    speechEndSec: Number.isFinite(sEnd) ? sEnd : null,
  };
}

async function transcribeAndCacheAd({ adId = "", tlenMs = 0, rawAudioBuf }) {
  const cleanAdId = String(adId || "").trim().slice(0, 200);
  const parsed = parseAdtsFrames(rawAudioBuf);
  if (parsed.frames.length < 180 || parsed.durationMs < 4000) {
    const err = new Error("Ad audio too short or invalid ADTS AAC stream");
    err.httpStatus = 400;
    throw err;
  }
  if (parsed.durationMs > 65000) {
    const err = new Error("Ad audio exceeds 65s limit");
    err.httpStatus = 400;
    throw err;
  }

  const hashIndex = indexAdtsHashes(parsed.buf, parsed.frames, parsed.sampleRate);
  const existing = adSubtitleCache.matchByAudioHashes(hashIndex, cleanAdId);
  if (existing) {
    return { cached: true, entry: existing };
  }

  const fingerprints = extractAdFingerprints(parsed.buf, parsed.frames, parsed.sampleRate);
  if (fingerprints.length < 2) {
    const err = new Error("Could not extract sufficient ADTS fingerprints from ad audio");
    err.httpStatus = 400;
    throw err;
  }

  const effectiveTlenMs = Number(tlenMs) > 0 ? Math.round(Number(tlenMs)) : parsed.durationMs;
  const gate = await detectSpokenIrishAdWithGemini(parsed.buf, parsed.durationMs / 1000);
  if (!gate.hasSpokenIrish) {
    const entry = adSubtitleCache.upsert({
      adId: cleanAdId,
      tlenMs: effectiveTlenMs,
      durationMs: parsed.durationMs,
      status: "non_irish",
      category: gate.category,
      fingerprints,
      cues: [],
    });
    console.log(
      `Ad cache saved [non_irish:${gate.category}] (${Math.round(parsed.durationMs / 1000)}s, fp=${fingerprints.length}, total=${adSubtitleCache.size()})`
    );
    return { cached: false, entry };
  }

  const requiredTokens = Math.max(700, Math.ceil((parsed.durationMs / 1000) * 65));
  const quotaCheck = await checkAbairQuotaAvailable(ABAIR_API_KEY, requiredTokens);
  if (!quotaCheck.ok) {
    const err = new Error(quotaCheck.error || "ABAIR daily token limit reached");
    err.httpStatus = quotaCheck.status || 429;
    err.quotaExhausted = true;
    throw err;
  }

  const slices = sliceAdtsIntoChunks(parsed.buf, parsed.frames, parsed.sampleRate);
  const rawResults = new Array(slices.length);
  const concurrency = 3;
  let cursor = 0;
  const workers = Array.from({ length: Math.min(concurrency, slices.length) }, async () => {
    while (cursor < slices.length) {
      const idx = cursor++;
      const sl = slices[idx];
      const asr = await recognizeLiveChunkWithAbair(
        sl.audioBytes,
        `rnag_ad_${Date.now()}_${idx}.aac`,
        ABAIR_API_KEY,
        "audio/aac"
      );
      rawResults[idx] = {
        index: idx,
        startMs: sl.startMs,
        endMs: sl.endMs,
        ga: String(asr.text || "").trim(),
      };
    }
  });
  await Promise.all(workers);
  invalidateAbairStatusCache();

  const speechSlices = rawResults.filter(
    (r) => r && r.ga && !isLikelyMusicOrNoiseHallucination(r.ga)
  );
  if (speechSlices.length === 0) {
    const entry = adSubtitleCache.upsert({
      adId: cleanAdId,
      tlenMs: effectiveTlenMs,
      durationMs: parsed.durationMs,
      status: "non_irish",
      category: "music",
      fingerprints,
      cues: [],
    });
    console.log(
      `Ad cache saved [non_irish:empty_asr] (${Math.round(parsed.durationMs / 1000)}s, total=${adSubtitleCache.size()})`
    );
    return { cached: false, entry };
  }

  const toTranslate = speechSlices.map((s, idx) => ({
    id: idx + 1,
    startMs: s.startMs,
    endMs: s.endMs,
    ga: s.ga,
    en: "",
    notes: [],
  }));
  const translated = await translateSegmentsBatch(toTranslate);

  const overallStartMs =
    Number.isFinite(gate.speechStartSec) && gate.speechStartSec >= 0
      ? Math.round(gate.speechStartSec * 1000)
      : 0;
  const overallEndMs =
    Number.isFinite(gate.speechEndSec) && gate.speechEndSec > 0
      ? Math.round(gate.speechEndSec * 1000)
      : parsed.durationMs;

  const cues = translated.map((seg, idx) => {
    let speechStartMs = seg.startMs;
    let speechEndMs = seg.endMs;
    if (idx === 0 && overallStartMs > seg.startMs + 800 && overallStartMs < seg.endMs - 1500) {
      speechStartMs = overallStartMs;
    }
    if (
      idx === translated.length - 1 &&
      overallEndMs < seg.endMs - 800 &&
      overallEndMs > speechStartMs + 1500
    ) {
      speechEndMs = overallEndMs;
    }
    return {
      id: idx + 1,
      startMs: seg.startMs,
      endMs: seg.endMs,
      speechStartMs,
      speechEndMs,
      ga: seg.ga,
      en: seg.en,
      notes: Array.isArray(seg.notes) ? seg.notes : [],
    };
  });

  const entry = adSubtitleCache.upsert({
    adId: cleanAdId,
    tlenMs: effectiveTlenMs,
    durationMs: parsed.durationMs,
    status: "irish",
    category: "spoken_irish",
    fingerprints,
    cues,
  });
  console.log(
    `Ad cache saved [irish] (${Math.round(parsed.durationMs / 1000)}s, ${cues.length} cues, fp=${fingerprints.length}, total=${adSubtitleCache.size()}): ${cues[0]?.ga?.slice(0, 60) || ""}`
  );
  return { cached: false, entry };
}

const MAX_WORD_CACHE_ENTRIES = Math.max(500, Number(process.env.WORD_CACHE_MAX_ENTRIES || 5000));

function resolveWordCachePath(fallbackDataDir) {
  const envPath = (process.env.WORD_CACHE_PATH || "").trim();
  if (envPath) return envPath;
  try {
    if (fs.existsSync("/data") && fs.statSync("/data").isDirectory()) {
      fs.accessSync("/data", fs.constants.W_OK);
      return "/data/word_translations_cache.json";
    }
  } catch {}
  return path.join(fallbackDataDir, "word_translations_cache.json");
}

function createWordTranslationCache(cachePath, maxEntries = MAX_WORD_CACHE_ENTRIES) {
  const map = new Map();
  let dirty = false;
  let flushTimer = null;

  try {
    if (fs.existsSync(cachePath)) {
      const parsed = JSON.parse(fs.readFileSync(cachePath, "utf8"));
      const rawEntries = Array.isArray(parsed?.entries) ? parsed.entries : [];
      for (const pair of rawEntries) {
        if (!Array.isArray(pair) || pair.length !== 2) continue;
        const [k, v] = pair;
        if (typeof k === "string" && k && v && typeof v === "object" && typeof v.meaning === "string" && v.meaning.trim()) {
          map.set(k, {
            word: String(v.word || "").trim(),
            meaning: String(v.meaning || "").trim(),
            lemma: String(v.lemma || "").trim(),
            partOfSpeech: String(v.partOfSpeech || "").trim(),
            note: String(v.note || "").trim(),
          });
        }
      }
      while (map.size > maxEntries) {
        map.delete(map.keys().next().value);
      }
    }
  } catch (err) {
    console.warn(`Word translation cache load warning (${cachePath}):`, err.message);
  }

  const flushNow = () => {
    if (flushTimer) {
      clearTimeout(flushTimer);
      flushTimer = null;
    }
    if (!dirty) return;
    dirty = false;
    try {
      fs.mkdirSync(path.dirname(cachePath), { recursive: true });
      writeFileAtomic(
        cachePath,
        JSON.stringify({ version: 1, updatedAtMs: Date.now(), entries: Array.from(map.entries()) }),
        "utf8"
      );
    } catch (err) {
      console.warn(`Word translation cache save error (${cachePath}):`, err.message);
    }
  };

  const scheduleFlush = () => {
    dirty = true;
    if (flushTimer) return;
    flushTimer = setTimeout(() => {
      flushTimer = null;
      if (dirty) flushNow();
    }, 4000);
    if (flushTimer.unref) flushTimer.unref();
  };

  return {
    cachePath,
    size() {
      return map.size;
    },
    get(key) {
      const hit = map.get(key);
      if (!hit) return undefined;
      map.delete(key);
      map.set(key, hit);
      return hit;
    },
    set(key, value) {
      map.delete(key);
      map.set(key, value);
      while (map.size > maxEntries) {
        map.delete(map.keys().next().value);
      }
      scheduleFlush();
    },
    flush() {
      if (dirty) flushNow();
    },
  };
}

const WORD_CACHE_PATH = resolveWordCachePath(DATA_DIR);
const wordTranslationCache = createWordTranslationCache(WORD_CACHE_PATH);
const wordTranslationInFlight = new Map();

async function translateWordWithGemini({ word, root = "", contextGa = "", contextEn = "" }) {
  if (!GEMINI_API_KEY) {
    throw new Error("Missing GEMINI_API_KEY in server .env");
  }
  const cleanWord = String(word || "").trim();
  const cleanRoot = String(root || "").trim();
  const cleanGa = String(contextGa || "").trim().slice(0, 320);
  const cleanEn = String(contextEn || "").trim().slice(0, 320);
  const normWord =
    cleanWord.toLowerCase().replace(/^[^\p{L}\p{N}]+|[^\p{L}\p{N}]+$/gu, "") || cleanWord.toLowerCase();
  const normGa = cleanGa.toLowerCase().replace(/\s+/g, " ").trim().slice(0, 90);
  const cacheKey = `${normWord}::${normGa}`;
  const cached = wordTranslationCache.get(cacheKey);
  if (cached) return { ...cached, word: cleanWord };

  if (wordTranslationInFlight.has(cacheKey)) {
    const shared = await wordTranslationInFlight.get(cacheKey);
    return { ...shared, word: cleanWord };
  }

  const work = (async () => {
    const prompt =
      `Explain Irish word "${cleanWord}"` +
      (cleanRoot && cleanRoot.toLowerCase() !== cleanWord.toLowerCase() ? ` (root? "${cleanRoot}")` : "") +
      ` in context.\n` +
      (cleanGa ? `GA: "${cleanGa}"\n` : "") +
      (cleanEn ? `EN: "${cleanEn}"\n` : "") +
      `JSON only: {"meaning": "2-7 word contextual English meaning", "lemma": "base Irish headword", "partOfSpeech": "noun|verb|adj|adv|prep|pron|conj|phrase|other", "note": "<=12 word grammar/dialect note or empty string"}`;

    const json = await callGeminiGenerateContent(GEMINI_API_KEY, {
      contents: [{ parts: [{ text: prompt }] }],
      generationConfig: {
        responseMimeType: "application/json",
        temperature: 0.0,
        maxOutputTokens: 200,
      },
    });
    const raw = json.candidates?.[0]?.content?.parts?.[0]?.text || "{}";
    let parsed = {};
    try {
      parsed = JSON.parse(raw);
    } catch {}
    const result = {
      word: cleanWord,
      meaning: String(parsed.meaning || "").trim(),
      lemma: String(parsed.lemma || cleanRoot || cleanWord).trim(),
      partOfSpeech: String(parsed.partOfSpeech || "").trim(),
      note: String(parsed.note || "").trim(),
    };
    if (result.meaning) {
      wordTranslationCache.set(cacheKey, result);
    }
    return result;
  })();

  wordTranslationInFlight.set(cacheKey, work);
  try {
    return await work;
  } finally {
    wordTranslationInFlight.delete(cacheKey);
  }
}

function hasValidAppSecret(req) {
  if (!APP_SECRET) return true;
  return timingSafeStringEqual(req.headers["x-app-secret"], APP_SECRET);
}

const server = http.createServer(async (req, res) => {
  try {
    const parsedUrl = new URL(req.url || "/", `http://localhost:${PORT}`);
    let urlPath;
    try {
      urlPath = decodeURIComponent(parsedUrl.pathname);
    } catch {
      return sendJson(res, 400, { error: "Malformed URL path" });
    }

    if (req.method === "GET" && urlPath === "/healthz") {
      if (APP_SECRET) {
        return sendJson(res, 200, { ok: true });
      }
      return sendJson(res, 200, {
        ok: true,
        uptimeSec: Math.round(process.uptime()),
        liveActive: liveDvr.active,
        liveViewers: getLiveViewerCount(),
        maxLiveViewers: MAX_LIVE_VIEWERS,
        liveBufferedChunks: liveDvr.chunkBuffers.size,
        memoryRssMb: Math.round(process.memoryUsage().rss / (1024 * 1024)),
      });
    }

    const isPublicHlsFeedRequest =
      PUBLIC_HLS_FEED &&
      (req.method === "GET" || req.method === "HEAD") &&
      urlPath === "/data/live_hls_subtitles.json";
    if (APP_SECRET && !isPublicHlsFeedRequest && !hasValidAppSecret(req)) {
      return sendJson(res, 401, { error: "Unauthorized: missing or invalid X-App-Secret" });
    }

    // Block browser cross-site simple-POST CSRF on state-changing API routes when APP_SECRET is not set
    if (!APP_SECRET && req.method !== "GET" && req.method !== "HEAD" && isCrossSiteBrowserRequest(req)) {
      return sendJson(res, 403, { error: "Cross-site requests are not allowed" });
    }

    res.setHeader("X-Server-Build", SERVER_BUILD.id);
    const activePublisherBuild = getActivePublisherBuild();
    if (activePublisherBuild) {
      res.setHeader("X-Publisher-Build", activePublisherBuild);
    }

    if (req.method === "GET" && urlPath === "/api/dev/reload") {
      if (IS_PROD) {
        res.writeHead(204);
        res.end();
        return;
      }
      res.writeHead(200, {
        "Content-Type": "text/event-stream",
        "Cache-Control": "no-cache, no-store, must-revalidate",
        "Connection": "keep-alive",
        "X-Accel-Buffering": "no",
      });
      res.write(": connected\n\n");
      liveReloadClients.add(res);
      const keepAlive = setInterval(() => {
        if (res.writableEnded || res.destroyed) return;
        try { res.write(": ping\n\n"); } catch {}
      }, 25000);
      req.on("close", () => {
        clearInterval(keepAlive);
        liveReloadClients.delete(res);
      });
      return;
    }

    // 0. Server configuration status (booleans only — keys stay on backend)
    if (req.method === "GET" && urlPath === "/api/config") {
      return sendJson(res, 200, {
        hasAbairKey: Boolean(ABAIR_API_KEY),
        hasGeminiKey: Boolean(GEMINI_API_KEY),
        allowPublicTranscribe: ALLOW_PUBLIC_TRANSCRIBE,
        maxLiveViewers: MAX_LIVE_VIEWERS,
        serverBuild: SERVER_BUILD.id,
        serverStartedAtMs: SERVER_BUILD.startedAtMs,
        publisherBuild: activePublisherBuild || null,
        webBuild: getWebBuildId(),
      });
    }

    // 0a-hls. Presence heartbeat endpoints for foreground Android HLS listeners -> gates HLS publisher token usage
    if (req.method === "POST" && (urlPath === "/api/hls/presence/ping" || urlPath === "/api/hls/presence/stop")) {
      const rl = checkRateLimit("hls_presence", getClientIp(req), 60, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      const cid = String(parsedUrl.searchParams.get("cid") || getClientIp(req) || "default")
        .trim()
        .slice(0, 128);
      const isStop = urlPath === "/api/hls/presence/stop" || parsedUrl.searchParams.get("stop") === "1";
      const rawSeq = parsedUrl.searchParams.get("seq");
      const seq = rawSeq !== null && rawSeq.trim() !== "" ? Number(rawSeq) : NaN;
      if (Number.isFinite(seq)) {
        const prev = hlsPresenceSeq.get(cid);
        if (prev && seq < prev.seq) {
          const state = pruneHlsPresence();
          return sendJson(res, 200, { ok: true, stale: true, ...state }, { "Cache-Control": "no-store" });
        }
        hlsPresenceSeq.delete(cid);
        hlsPresenceSeq.set(cid, { seq, updatedAt: Date.now() });
      }
      if (isStop) {
        hlsPresenceListeners.delete(cid);
      } else {
        const rawBehind = parsedUrl.searchParams.get("behindMs");
        const parsedBehind = rawBehind !== null && rawBehind.trim() !== "" ? Number(rawBehind) : NaN;
        const behindMs = Number.isFinite(parsedBehind)
          ? Math.max(0, Math.min(HLS_MAX_BEHIND_MS, Math.round(parsedBehind)))
          : HLS_DEFAULT_BEHIND_MS;
        hlsPresenceListeners.delete(cid);
        hlsPresenceListeners.set(cid, { lastSeenMs: Date.now(), behindMs });
      }
      const state = pruneHlsPresence();
      return sendJson(res, 200, { ok: true, ...state }, { "Cache-Control": "no-store" });
    }

    if (req.method === "GET" && urlPath === "/api/hls/presence/status") {
      if (isLoopbackRemote(req)) {
        const pubBuild = String(req.headers["x-publisher-build"] || "")
          .replace(/[^\x20-\x7e]/g, "")
          .trim()
          .slice(0, 64);
        if (pubBuild) {
          hlsPublisherMeta.build = pubBuild;
          hlsPublisherMeta.lastSeenAt = Date.now();
        }
      }
      const state = pruneHlsPresence();
      return sendJson(res, 200, state, { "Cache-Control": "no-store" });
    }

    // 0a-ads. Centralised pre-roll ad subtitle cache (lookup by adId/tlen + ADTS fingerprints, client-assisted miss upload)
    if (req.method === "POST" && urlPath === "/api/ads/lookup") {
      const rl = checkRateLimit("ad_lookup", getClientIp(req), 60, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      const { adId = "", tlenMs = 0, hitCacheKey = "" } = await readJsonBody(req, 16 * 1024);
      const cleanAdId = String(adId || "").trim().slice(0, 200);
      if (hitCacheKey) {
        adSubtitleCache.recordHit(String(hitCacheKey).slice(0, 256), cleanAdId);
      }
      const candidates = adSubtitleCache.lookupCandidates({
        adId: cleanAdId,
        tlenMs: Number(tlenMs) || 0,
      });
      return sendJson(res, 200, { candidates }, { "Cache-Control": "no-store" });
    }

    if (req.method === "POST" && urlPath === "/api/ads/submit") {
      const rl = checkRateLimit("ad_submit", getClientIp(req), 10, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      const isAdminAuthorized = isAdminRequest(req);
      if (!APP_SECRET && !ALLOW_PUBLIC_TRANSCRIBE && !isAdminAuthorized) {
        return sendJson(res, 403, {
          error: "Ad audio submission is disabled on public read-only servers.",
        });
      }
      const { adId = "", tlenMs = 0, audioBase64 = "" } = await readJsonBody(req, 2 * 1024 * 1024);
      if (!audioBase64 || typeof audioBase64 !== "string") {
        return sendJson(res, 400, { error: "audioBase64 required" });
      }
      if (!GEMINI_API_KEY) {
        return sendJson(res, 500, { error: "Missing GEMINI_API_KEY in server .env." });
      }
      if (!ABAIR_API_KEY) {
        return sendJson(res, 500, { error: "Missing ABAIR_KEY in server .env." });
      }

      const rawAudioBuf = Buffer.from(audioBase64, "base64");
      const cleanAdId = String(adId || "").trim().slice(0, 200);
      const tlenBucket = Math.round((Number(tlenMs) || 0) / 1000);
      const audioHeadHash = crypto
        .createHash("sha256")
        .update(rawAudioBuf.subarray(0, Math.min(rawAudioBuf.length, 8192)))
        .digest("hex")
        .slice(0, 16);
      const lockKey = cleanAdId ? `${cleanAdId}|${tlenBucket}|${audioHeadHash.slice(0, 8)}` : audioHeadHash;

      let work = adSubmitInFlight.get(lockKey);
      if (!work) {
        work = (async () => {
          try {
            return await transcribeAndCacheAd({ adId: cleanAdId, tlenMs: Number(tlenMs) || 0, rawAudioBuf });
          } finally {
            adSubmitInFlight.delete(lockKey);
          }
        })();
        adSubmitInFlight.set(lockKey, work);
      }
      const result = await work;
      return sendJson(res, 200, result, { "Cache-Control": "no-store" });
    }

    // 0b. Shared Multi-User Live RnaG DVR Buffer Endpoints
    if (req.method === "POST" && urlPath === "/api/live/start") {
      const rl = checkRateLimit("live_start", getClientIp(req), 25, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      const {
        clientId = "",
        geminiModel = "auto-lite",
        chunkDurationSec = 0,
      } = await readJsonBody(req);
      const cid =
        String(clientId || "").trim() ||
        `anon_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`;
      if (!isKnownLiveViewer(cid) && getLiveViewerCount() >= MAX_LIVE_VIEWERS) {
        return sendJson(res, 503, {
          error: `Live broadcast is at capacity (${MAX_LIVE_VIEWERS} listeners). Please try again shortly.`,
        });
      }
      const targetStreamKey = "live-rnag";

      // Serialize concurrent start attempts so simultaneous clicks share one upstream session
      if (liveStartInFlight) {
        try {
          await liveStartInFlight;
        } catch {}
      }

      if (liveDvr.active && liveDvr.streamKey === targetStreamKey) {
        const prevCount = getLiveViewerCount();
        touchLiveViewer(cid);
        if (getLiveViewerCount() !== prevCount) {
          broadcastLiveStatus();
        }
        return sendJson(res, 200, {
          active: true,
          joinedExisting: true,
          clientId: cid,
          asrEngine: liveDvr.asrEngine,
          sessionId: liveDvr.sessionId,
          chunkDurationSec: liveDvr.chunkDurationSec,
          maxScrubWindowSec: LIVE_SCRUB_WINDOW_SEC,
          viewerCount: getLiveViewerCount(),
          statusMsg: liveDvr.statusMsg,
        });
      }

      // Always use ABAIR for Irish ASR; Gemini is used only for Music Gate and English translation.
      const asrEngine = "abair";
      const requestedChunkSec = Number(chunkDurationSec);
      const effectiveChunkSec =
        Number.isFinite(requestedChunkSec) && requestedChunkSec >= 8 && requestedChunkSec <= 20
          ? Math.round(requestedChunkSec)
          : DEFAULT_LIVE_CHUNK_SEC;
      if (!GEMINI_API_KEY) {
        return sendJson(res, 500, {
          error: "Missing GEMINI_API_KEY in .env on the server. Add GEMINI_API_KEY and restart the server.",
        });
      }
      if (!ABAIR_API_KEY) {
        return sendJson(res, 500, {
          error: "Missing ABAIR_KEY in .env on the server. Add ABAIR_KEY and restart the server.",
        });
      }

      const safeGeminiModel = sanitizeGeminiModel(geminiModel);
      const isAdminAuthorized = isAdminRequest(req);
      if (liveDvr.active && liveDvr.streamKey !== targetStreamKey) {
        const activeCount = getLiveViewerCount();
        const isOnlySelf = activeCount === 1 && isKnownLiveViewer(cid);
        if (activeCount > 0 && !isOnlySelf && !isAdminAuthorized) {
          return sendJson(res, 409, {
            error: "Another live broadcast is already active for other listeners.",
          });
        }
      }

      let startError = null;
      liveStartInFlight = (async () => {
        const minTokens = Math.max(512, effectiveChunkSec * 64);
        const quotaCheck = await checkAbairQuotaAvailable(ABAIR_API_KEY, minTokens);
        if (!quotaCheck.ok) {
          startError = {
            status: quotaCheck.status || 429,
            body: { error: quotaCheck.error, quotaExhausted: true },
          };
          return;
        }
        await startLiveDvrStream({
          asrEngine,
          geminiModel: safeGeminiModel,
          chunkDurationSec: effectiveChunkSec,
          streamKey: targetStreamKey,
          streamUrl: RNAG_LIVE_MP3_URL,
          streamTitle: "RTÉ Raidió na Gaeltachta Beo",
          initialClientId: cid,
        });
      })();

      try {
        await liveStartInFlight;
      } finally {
        liveStartInFlight = null;
      }

      if (startError) {
        return sendJson(res, startError.status, startError.body);
      }

      return sendJson(res, 200, {
        active: liveDvr.active,
        joinedExisting: false,
        clientId: cid,
        asrEngine: liveDvr.asrEngine,
        sessionId: liveDvr.sessionId,
        chunkDurationSec: liveDvr.chunkDurationSec,
        maxScrubWindowSec: LIVE_SCRUB_WINDOW_SEC,
        viewerCount: getLiveViewerCount(),
        statusMsg: liveDvr.statusMsg,
      });
    }

    if (req.method === "POST" && urlPath === "/api/live/stop") {
      const rl = checkRateLimit("live_stop", getClientIp(req), 30, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      let body = {};
      try {
        body = await readJsonBody(req);
      } catch {}
      const cid = String(parsedUrl.searchParams.get("cid") || body.clientId || "").trim();
      const isUnload = parsedUrl.searchParams.get("unload") === "1" || Boolean(body.unload);
      const isExplicit = !isUnload && body.explicit !== false;
      const forceStop = Boolean(body.force);
      const isAdminAuthorized = isAdminRequest(req);

      if (forceStop) {
        if (isAdminAuthorized || getLiveViewerCount() <= 1) {
          stopLiveDvr("Stopped");
        } else if (cid) {
          removeLiveViewer(cid, { explicit: isExplicit });
        } else {
          return sendJson(res, 403, { error: "Force-stopping a shared live broadcast requires ADMIN_KEY." });
        }
      } else if (cid) {
        removeLiveViewer(cid, { explicit: isExplicit });
      } else if (getLiveViewerCount() <= 1) {
        stopLiveDvr("Stopped");
      }

      return sendJson(res, 200, {
        active: liveDvr.active,
        viewerCount: getLiveViewerCount(),
        statusMsg: liveDvr.statusMsg,
      });
    }

    if (req.method === "GET" && urlPath === "/api/live/events") {
      // Server-Sent Events push stream for live transcript deltas & exact real-time viewer presence
      const cid = String(parsedUrl.searchParams.get("cid") || "").trim();
      const sseAtCapacity = liveDvr.sseClients.size >= MAX_LIVE_VIEWERS;
      if (sseAtCapacity || (cid && !isKnownLiveViewer(cid) && getLiveViewerCount() >= MAX_LIVE_VIEWERS)) {
        return sendJson(res, 503, { error: "Live broadcast at listener capacity" });
      }

      res.writeHead(
        200,
        getBaseSecurityHeaders({
          "Content-Type": "text/event-stream",
          "Cache-Control": "no-cache, no-store, must-revalidate",
          "Connection": "keep-alive",
          "X-Accel-Buffering": "no",
        })
      );

      const prevCount = getLiveViewerCount();
      if (cid && liveDvr.active) {
        touchLiveViewer(cid);
        liveDvr.activeSseSockets.set(cid, (liveDvr.activeSseSockets.get(cid) || 0) + 1);
      }

      const keepAlive = setInterval(() => {
        if (res.writableEnded || res.destroyed) return;
        try {
          if (cid && liveDvr.active) touchLiveViewer(cid);
          res.write(": ping\n\n");
        } catch {}
      }, 20000);

      liveDvr.sseClients.set(res, { cid, keepAlive });

      // Send one initial snapshot immediately
      try {
        res.write(`event: snapshot\ndata: ${JSON.stringify(buildLiveSnapshot())}\n\n`);
      } catch {}

      if (liveDvr.active && getLiveViewerCount() !== prevCount) {
        broadcastLiveStatus();
      }

      const onClose = () => {
        clearInterval(keepAlive);
        liveDvr.sseClients.delete(res);
        if (cid) {
          const before = getLiveViewerCount();
          const prev = liveDvr.activeSseSockets.get(cid) || 0;
          if (prev <= 1) {
            liveDvr.activeSseSockets.delete(cid);
          } else {
            liveDvr.activeSseSockets.set(cid, prev - 1);
          }
          const after = getLiveViewerCount();
          if (liveDvr.active && after > 0 && after !== before) {
            broadcastLiveStatus();
          }
          scheduleIdleStopIfNoViewers(LIVE_IDLE_GRACE_MS);
        }
      };

      req.on("close", onClose);
      res.on("error", onClose);
      return;
    }

    if (req.method === "GET" && urlPath === "/api/live/stream.mp3") {
      // Serve a continuous live HTTP MP3 stream directly from the shared RAM ring buffer (zero disk I/O per listener).
      // Supports ?fromSeq=<N> so late joiners start cleanly at the live edge with zero extra tokens.
      const reqSid = parsedUrl.searchParams.get("sid");
      const cid = String(parsedUrl.searchParams.get("cid") || "").trim();
      if (!liveDvr.active || (reqSid && String(liveDvr.sessionId) !== reqSid)) {
        res.writeHead(404, { "Content-Type": "text/plain" });
        res.end("Live DVR stream not active");
        return;
      }
      if (
        liveDvr.chunkListeners.size >= MAX_LIVE_VIEWERS ||
        (cid && !isKnownLiveViewer(cid) && getLiveViewerCount() >= MAX_LIVE_VIEWERS)
      ) {
        res.writeHead(503, getBaseSecurityHeaders({ "Content-Type": "text/plain" }));
        res.end("Live stream at capacity");
        return;
      }

      const streamSid = liveDvr.sessionId;
      const fromSeqParam = parsedUrl.searchParams.get("fromSeq");
      let nextSeq = Number.isInteger(Number(fromSeqParam)) && fromSeqParam !== null && Number(fromSeqParam) >= 0
        ? Number(fromSeqParam)
        : (liveDvr.chunks.find((c) => c.status === "ready")?.seq ?? 0);

      if (cid) {
        touchLiveViewer(cid);
        liveDvr.activeStreamSockets.set(cid, (liveDvr.activeStreamSockets.get(cid) || 0) + 1);
      }

      res.writeHead(200, {
        "Content-Type": "audio/mpeg",
        "Cache-Control": "no-cache, no-store, must-revalidate",
        "Connection": "keep-alive",
        "X-Accel-Buffering": "no",
      });

      let closed = false;
      let pumping = false;
      let waitingDrain = false;

      const cleanup = () => {
        if (closed) return;
        closed = true;
        liveDvr.chunkListeners.delete(triggerPump);
        if (cid) {
          const prev = liveDvr.activeStreamSockets.get(cid) || 0;
          if (prev <= 1) {
            liveDvr.activeStreamSockets.delete(cid);
          } else {
            liveDvr.activeStreamSockets.set(cid, prev - 1);
          }
          scheduleIdleStopIfNoViewers(LIVE_IDLE_GRACE_MS);
        }
      };

      const pump = () => {
        if (closed || pumping || waitingDrain || res.writableEnded || res.destroyed) return;
        pumping = true;
        try {
          while (!closed && !res.writableEnded && !res.destroyed) {
            if (liveDvr.sessionId !== streamSid) {
              res.end();
              cleanup();
              return;
            }
            // If client fell behind the rolling window, fast-forward to oldest retained chunk
            if (liveDvr.chunks.length > 0 && nextSeq < liveDvr.chunks[0].seq) {
              nextSeq = liveDvr.chunks[0].seq;
            }
            const entry = liveDvr.chunkBuffers.get(nextSeq);
            if (!entry) {
              if (!liveDvr.active) {
                res.end();
                cleanup();
              }
              return;
            }
            nextSeq++;
            if (cid) touchLiveViewer(cid);
            const canContinue = res.write(entry.buffer);
            if (!canContinue) {
              waitingDrain = true;
              res.once("drain", () => {
                waitingDrain = false;
                triggerPump();
              });
              return;
            }
          }
        } catch {
          cleanup();
        } finally {
          pumping = false;
        }
      };

      const triggerPump = () => {
        pump();
      };

      liveDvr.chunkListeners.add(triggerPump);
      req.on("close", cleanup);
      res.on("error", cleanup);
      triggerPump();
      return;
    }

    if (req.method === "GET" && urlPath === "/api/live/poll") {
      const cid = String(parsedUrl.searchParams.get("cid") || "").trim();
      if (liveDvr.active && cid) {
        touchLiveViewer(cid);
      }
      return sendJson(res, 200, buildLiveSnapshot());
    }

    if (req.method === "GET" && urlPath === "/api/gemini/usage") {
      return sendJson(res, 200, geminiUsage);
    }

    // 1. Check ABAIR API v4 Key Status (cached 15s + coalesced so 200 viewers trigger at most 1 upstream call)
    if ((req.method === "GET" || req.method === "POST") && urlPath === "/api/abair/status") {
      if (!ABAIR_API_KEY) {
        return sendJson(res, 500, {
          error: "Missing ABAIR_KEY in .env on the server.",
          serverBuild: SERVER_BUILD.id,
          serverStartedAtMs: SERVER_BUILD.startedAtMs,
          publisherBuild: activePublisherBuild || undefined,
        });
      }
      const { status, data } = await getCachedAbairStatus();
      const payload =
        data && typeof data === "object" && !Array.isArray(data)
          ? {
              ...data,
              serverBuild: SERVER_BUILD.id,
              serverStartedAtMs: SERVER_BUILD.startedAtMs,
              ...(activePublisherBuild ? { publisherBuild: activePublisherBuild } : {}),
            }
          : data;
      return sendJson(res, status, payload);
    }

    // 2. Contextual single-word Irish -> English translation for Word Inspector
    if (req.method === "POST" && urlPath === "/api/translate-word") {
      const rl = checkRateLimit("translate_word", getClientIp(req), 40, 60000);
      if (!rl.ok) {
        return sendJson(
          res,
          429,
          { error: `Too many requests. Try again in ${rl.retryAfterSec}s.` },
          { "Retry-After": String(rl.retryAfterSec) }
        );
      }
      const { word, root = "", contextGa = "", contextEn = "" } = await readJsonBody(req, 32 * 1024);
      if (!word || !String(word).trim()) {
        return sendJson(res, 400, { error: "word required" });
      }
      if (!GEMINI_API_KEY) {
        return sendJson(res, 500, { error: "Missing GEMINI_API_KEY in .env on the server." });
      }
      const result = await translateWordWithGemini({ word, root, contextGa, contextEn });
      return sendJson(res, 200, result, { "Cache-Control": "no-store" });
    }

    // Static file serving
    const relPath = urlPath === "/" ? "/index.html" : urlPath;
    const filePath = path.join(PUBLIC_DIR, path.normalize(relPath));

    const isInsidePublic = filePath === PUBLIC_DIR || filePath.startsWith(PUBLIC_DIR + path.sep);
    const baseName = path.basename(filePath);
    const isBlockedInternalFile =
      (filePath.startsWith(DATA_DIR + path.sep) && BLOCKED_PUBLIC_DATA_FILES.has(baseName)) ||
      /\.tmp\.\d+\./.test(baseName);
    if (
      (req.method === "GET" || req.method === "HEAD") &&
      urlPath === "/data/live_hls_subtitles.json" &&
      !fs.existsSync(filePath)
    ) {
      const starter = {
        version: 1,
        station: "RTÉ Raidió na Gaeltachta",
        streamUrl: "https://www.rte.ie/manifests/rnag.m3u8",
        attribution: "Irish ASR powered by ABAIR (abair.ie, Trinity College Dublin)",
        updatedAtMs: Date.now(),
        chunkDurationSec: 10,
        statusMsg: "Listening for live Irish...",
        serverBuild: SERVER_BUILD.id,
        publisherBuild: getActivePublisherBuild() || undefined,
        segments: [],
      };
      return sendJson(res, 200, starter, {
        "Cache-Control": "public, max-age=1, s-maxage=1, stale-while-revalidate=2",
        "CDN-Cache-Control": "public, max-age=1, stale-while-revalidate=2",
      });
    }
    if (!isInsidePublic || isBlockedInternalFile || !fs.existsSync(filePath) || fs.statSync(filePath).isDirectory()) {
      res.writeHead(404, getBaseSecurityHeaders({ "Content-Type": "text/plain" }));
      res.end("Not found");
      return;
    }

    const stat = fs.statSync(filePath);
    const ext = path.extname(filePath).toLowerCase();
    const contentType = MIME_TYPES[ext] || "application/octet-stream";
    const staticCsp =
      ext === ".html"
        ? "default-src 'self'; script-src 'self' 'unsafe-inline'; style-src 'self' 'unsafe-inline' https://fonts.googleapis.com; font-src 'self' https://fonts.gstatic.com; img-src 'self' data:; media-src 'self' blob:; connect-src 'self'; object-src 'none'; base-uri 'self'; frame-ancestors 'none'"
        : "";

    const isCompressible = COMPRESSIBLE_STATIC_EXTS.has(ext) && stat.size <= 4 * 1024 * 1024;
    const wantsGzip = isCompressible && stat.size >= 512 && acceptsGzipEncoding(req);
    const baseTag = `${stat.size.toString(16)}-${Math.trunc(stat.mtimeMs).toString(16)}`;
    const etag = wantsGzip ? `"${baseTag}-gz"` : `"${baseTag}"`;

    let cacheControl = "";
    let cdnCacheControl = "";
    if (urlPath === "/data/live_hls_subtitles.json") {
      cacheControl = "public, max-age=4, s-maxage=4, stale-while-revalidate=6";
      cdnCacheControl = "public, max-age=4, stale-while-revalidate=6";
    } else if (ext === ".html" || ext === ".css" || ext === ".js") {
      cacheControl = "no-cache, must-revalidate";
    } else if (ext === ".json") {
      cacheControl = "no-cache";
    }

    if (ifNoneMatchMatches(req.headers["if-none-match"], etag)) {
      const notModHeaders = getBaseSecurityHeaders({ ETag: etag });
      if (cacheControl) notModHeaders["Cache-Control"] = cacheControl;
      if (cdnCacheControl) notModHeaders["CDN-Cache-Control"] = cdnCacheControl;
      if (isCompressible) notModHeaders.Vary = "Accept-Encoding";
      res.writeHead(304, notModHeaders);
      res.end();
      return;
    }

    if (isCompressible) {
      let bodyBuf;
      if (urlPath === "/data/live_hls_subtitles.json") {
        const cacheKey = `${stat.size}:${stat.mtimeMs}:${stat.ino || 0}`;
        if (liveFeedResponseCache.key !== cacheKey) {
          const rawBuf = fs.readFileSync(filePath);
          const gzBuf = zlib.gzipSync(rawBuf, { level: 6 });
          liveFeedResponseCache = { key: cacheKey, rawBuf, gzBuf };
        }
        bodyBuf = wantsGzip ? liveFeedResponseCache.gzBuf : liveFeedResponseCache.rawBuf;
      } else {
        const rawBuf = fs.readFileSync(filePath);
        bodyBuf = wantsGzip ? zlib.gzipSync(rawBuf, { level: 6 }) : rawBuf;
      }

      const headers = getBaseSecurityHeaders({
        "Content-Type": contentType,
        "Content-Length": bodyBuf.length,
        ETag: etag,
        Vary: "Accept-Encoding",
        ...(staticCsp ? { "Content-Security-Policy": staticCsp } : {}),
      });
      if (wantsGzip) {
        headers["Content-Encoding"] = "gzip";
      } else {
        headers["Accept-Ranges"] = "bytes";
      }
      if (cacheControl) headers["Cache-Control"] = cacheControl;
      if (cdnCacheControl) headers["CDN-Cache-Control"] = cdnCacheControl;
      res.writeHead(200, headers);
      if (req.method === "HEAD") {
        res.end();
      } else {
        res.end(bodyBuf);
      }
      return;
    }

    const headers = getBaseSecurityHeaders({
      "Content-Length": stat.size,
      "Accept-Ranges": "bytes",
      "Content-Type": contentType,
      ETag: etag,
      ...(staticCsp ? { "Content-Security-Policy": staticCsp } : {}),
    });
    if (cacheControl) headers["Cache-Control"] = cacheControl;
    res.writeHead(200, headers);
    if (req.method === "HEAD") {
      res.end();
    } else {
      fs.createReadStream(filePath).pipe(res);
    }
  } catch (err) {
    const status = err?.httpStatus && err.httpStatus >= 400 && err.httpStatus < 600 ? err.httpStatus : 500;
    if (status >= 500) console.error("Server error:", err);
    if (!res.headersSent) {
      const publicMsg = status >= 500 && IS_PROD ? "Internal server error" : (err.message || "Internal server error");
      sendJson(res, status, { error: publicMsg });
    }
  }
});

function gracefulShutdown(signal) {
  console.log(`Received ${signal} — shutting down gracefully...`);
  adSubtitleCache.flush();
  wordTranslationCache.flush();
  stopLiveDvr("Server shutting down");
  for (const [clientRes, meta] of liveDvr.sseClients) {
    if (meta?.keepAlive) clearInterval(meta.keepAlive);
    try { clientRes.end(); } catch {}
  }
  liveDvr.sseClients.clear();
  for (const client of liveReloadClients) {
    try { client.end(); } catch {}
  }
  liveReloadClients.clear();
  server.close(() => process.exit(0));
  setTimeout(() => process.exit(0), 3000).unref();
}
process.on("SIGINT", () => gracefulShutdown("SIGINT"));
process.on("SIGTERM", () => gracefulShutdown("SIGTERM"));

server.listen(PORT, HOST, () => {
  console.log(`Irish Radio Subtitle DVR running at http://localhost:${PORT} (build ${SERVER_BUILD.id})`);
  console.log(
    `Env keys: ABAIR_KEY=${ABAIR_API_KEY ? "set" : "MISSING"}, GEMINI_API_KEY=${GEMINI_API_KEY ? "set" : "MISSING"} | ` +
    `Mode=${IS_PROD ? "production" : "dev"} | MaxLiveViewers=${MAX_LIVE_VIEWERS} | ` +
    `AdCache=${AD_CACHE_PATH} (${adSubtitleCache.size()} entries) | ` +
    `WordCache=${WORD_CACHE_PATH} (${wordTranslationCache.size()}/${MAX_WORD_CACHE_ENTRIES} entries)`
  );
  if (HOST === "0.0.0.0") {
    for (const addrs of Object.values(os.networkInterfaces())) {
      for (const addr of addrs || []) {
        if (addr.family === "IPv4" && !addr.internal) {
          console.log(`LAN URL: http://${addr.address}:${PORT}`);
        }
      }
    }
  }
});
