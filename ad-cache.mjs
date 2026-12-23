import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { writeFileAtomicSync as writeFileAtomic } from "./lib/atomic-fs.mjs";

const ADTS_SAMPLE_RATES = [
  96000, 88200, 64000, 48000, 44100, 32000, 24000, 22050, 16000, 12000, 11025, 8000, 7350,
];
const ALLOWED_BROADCAST_ADTS_RATES = new Set([32000, 44100, 48000]);
const FNV64_OFFSET = 0xcbf29ce484222325n;
const FNV64_PRIME = 0x100000001b3n;
const FNV64_MASK = 0xffffffffffffffffn;
const SLICE_TARGET_SEC = 10;
const MIN_TRAILING_SLICE_SEC = 3;
const MAX_AD_CACHE_ENTRIES = 80;
const MAX_LOOKUP_CANDIDATES = 20;
const MAX_AD_ID_ALIASES = 12;
const CONSENSUS_TOLERANCE_MS = 80;

function framesForSeconds(sec, sampleRate) {
  const sr = ALLOWED_BROADCAST_ADTS_RATES.has(sampleRate) ? sampleRate : 44100;
  return Math.max(1, Math.round((sec * sr) / 1024));
}

export function stripLeadingId3(buf) {
  if (!Buffer.isBuffer(buf) || buf.length < 10) return buf;
  let offset = 0;
  while (
    offset + 10 <= buf.length &&
    buf[offset] === 0x49 &&
    buf[offset + 1] === 0x44 &&
    buf[offset + 2] === 0x33
  ) {
    const tagSize =
      ((buf[offset + 6] & 0x7f) << 21) |
      ((buf[offset + 7] & 0x7f) << 14) |
      ((buf[offset + 8] & 0x7f) << 7) |
      (buf[offset + 9] & 0x7f);
    const next = offset + 10 + tagSize;
    if (next <= offset || next > buf.length) break;
    offset = next;
  }
  return offset > 0 ? buf.subarray(offset) : buf;
}

export function parseAdtsFrames(rawBuf) {
  const buf = stripLeadingId3(rawBuf);
  const frames = [];
  let pos = 0;
  let lockedSampleRate = 0;

  while (pos + 7 <= buf.length) {
    // Skip any embedded ID3v2 tags between concatenated HLS segments
    if (
      pos + 10 <= buf.length &&
      buf[pos] === 0x49 &&
      buf[pos + 1] === 0x44 &&
      buf[pos + 2] === 0x33
    ) {
      const tagSize =
        ((buf[pos + 6] & 0x7f) << 21) |
        ((buf[pos + 7] & 0x7f) << 14) |
        ((buf[pos + 8] & 0x7f) << 7) |
        (buf[pos + 9] & 0x7f);
      const next = pos + 10 + tagSize;
      if (next > pos && next <= buf.length) {
        pos = next;
        continue;
      }
    }

    // Require 12-bit ADTS syncword (0xFFF) AND layer bits === 00 (rejects MP3 0xFF 0xFB)
    if (buf[pos] === 0xff && (buf[pos + 1] & 0xf6) === 0xf0) {
      const protectionAbsent = buf[pos + 1] & 0x01;
      const headerLen = protectionAbsent ? 7 : 9;
      const srIdx = (buf[pos + 2] >> 2) & 0x0f;
      const sr = ADTS_SAMPLE_RATES[srIdx];
      const frameLen =
        ((buf[pos + 3] & 0x03) << 11) |
        (buf[pos + 4] << 3) |
        ((buf[pos + 5] >> 5) & 0x07);
      if (
        !sr ||
        !ALLOWED_BROADCAST_ADTS_RATES.has(sr) ||
        frameLen <= headerLen ||
        pos + frameLen > buf.length
      ) {
        pos++;
        continue;
      }
      if (lockedSampleRate === 0) {
        lockedSampleRate = sr;
      } else if (sr !== lockedSampleRate) {
        pos++;
        continue;
      }
      frames.push({
        frameStart: pos,
        payloadStart: pos + headerLen,
        payloadEnd: pos + frameLen,
      });
      pos += frameLen;
    } else {
      pos++;
    }
  }

  const sampleRate = lockedSampleRate || 44100;
  const durationMs = frames.length > 0 ? Math.round((frames.length * 1024 * 1000) / sampleRate) : 0;
  return { buf, frames, sampleRate, durationMs };
}

function hashAdtsWindow64(buf, frames, startIdx) {
  let h = FNV64_OFFSET;
  for (let k = 0; k < 4; k++) {
    const f = frames[startIdx + k];
    const len = f.payloadEnd - f.payloadStart;
    h = ((h ^ BigInt(len & 0xff)) * FNV64_PRIME) & FNV64_MASK;
    h = ((h ^ BigInt((len >> 8) & 0xff)) * FNV64_PRIME) & FNV64_MASK;
    for (let p = f.payloadStart; p < f.payloadEnd; p++) {
      h = ((h ^ BigInt(buf[p])) * FNV64_PRIME) & FNV64_MASK;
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

function isDistinctWindow(buf, frames, idx) {
  if (idx < 0 || idx + 4 > frames.length) return false;
  for (let k = 0; k < 4; k++) {
    const f = frames[idx + k];
    if (f.payloadEnd - f.payloadStart < 32) return false;
  }
  return !payloadsEqual(buf, frames[idx], frames[idx + 1]);
}

// Extract up to 4 compact 4-frame ADTS fingerprints per ~10s window so any single buffered
// segment (even starting mid-ad) matches with multi-hit consensus and locks sync to +/-23ms.
export function extractAdFingerprints(buf, frames, sampleRate = 44100) {
  if (frames.length < 4) return [];
  const chosen = [];
  const used = new Set();
  const targets = [0.15, 0.38, 0.62, 0.85];

  const framesPerSlice = framesForSeconds(SLICE_TARGET_SEC, sampleRate);
  for (let winStart = 0; winStart < frames.length; winStart += framesPerSlice) {
    const winEnd = Math.min(frames.length, winStart + framesPerSlice);
    const winLen = winEnd - winStart;
    if (winLen < 4) break;
    const maxLocalStart = winLen - 4;

    for (const frac of targets) {
      const center = winStart + Math.max(0, Math.min(maxLocalStart, Math.round(maxLocalStart * frac)));
      let picked = -1;
      for (let d = 0; d <= 24; d++) {
        const c1 = center + d;
        if (c1 <= winEnd - 4 && !used.has(c1) && isDistinctWindow(buf, frames, c1)) {
          picked = c1;
          break;
        }
        const c2 = center - d;
        if (d > 0 && c2 >= winStart && !used.has(c2) && isDistinctWindow(buf, frames, c2)) {
          picked = c2;
          break;
        }
      }
      if (picked >= 0) {
        used.add(picked);
        const offsetMs = Math.round((picked * 1024 * 1000) / sampleRate);
        chosen.push([offsetMs, hashAdtsWindow64(buf, frames, picked)]);
      }
    }
  }
  return chosen;
}

export function indexAdtsHashes(buf, frames, sampleRate = 44100) {
  const map = new Map();
  for (let i = 0; i + 4 <= frames.length; i++) {
    if (!isDistinctWindow(buf, frames, i)) continue;
    const hex = hashAdtsWindow64(buf, frames, i);
    if (!map.has(hex)) {
      map.set(hex, Math.round((i * 1024 * 1000) / sampleRate));
    }
  }
  return map;
}

export function sliceAdtsIntoChunks(buf, frames, sampleRate = 44100) {
  if (frames.length === 0) return [];
  const framesPerSlice = framesForSeconds(SLICE_TARGET_SEC, sampleRate);
  const minTrailingFrames = framesForSeconds(MIN_TRAILING_SLICE_SEC, sampleRate);
  const ranges = [];
  let start = 0;
  while (start < frames.length) {
    let end = Math.min(frames.length, start + framesPerSlice);
    const remaining = frames.length - end;
    if (remaining > 0 && remaining < minTrailingFrames) {
      end = frames.length;
    }
    ranges.push([start, end]);
    start = end;
  }

  return ranges.map(([fStart, fEnd], idx) => {
    const startMs = Math.round((fStart * 1024 * 1000) / sampleRate);
    const endMs = Math.round((fEnd * 1024 * 1000) / sampleRate);
    const parts = [];
    for (let i = fStart; i < fEnd; i++) {
      parts.push(buf.subarray(frames[i].frameStart, frames[i].payloadEnd));
    }
    return {
      index: idx,
      startMs,
      endMs,
      audioBytes: Buffer.concat(parts),
    };
  });
}

function findConsensusDelta(deltas) {
  if (!deltas.length) return null;
  let bestMedian = deltas[0];
  let bestCount = 0;
  for (const anchor of deltas) {
    const cluster = deltas.filter((d) => Math.abs(d - anchor) <= CONSENSUS_TOLERANCE_MS);
    if (cluster.length > bestCount) {
      cluster.sort((a, b) => a - b);
      bestCount = cluster.length;
      bestMedian = cluster[Math.floor(cluster.length / 2)];
    }
  }
  return { deltaMs: bestMedian, hits: bestCount };
}

export function findFingerprintMatchInEntries(entries, hashIndex, minHits = 2) {
  if (!Array.isArray(entries) || !entries.length || !hashIndex || hashIndex.size === 0) {
    return null;
  }
  let best = null;
  for (const entry of entries) {
    const fps = Array.isArray(entry?.fingerprints) ? entry.fingerprints : [];
    if (!fps.length) continue;
    const deltas = [];
    for (const pair of fps) {
      if (!Array.isArray(pair) || pair.length < 2) continue;
      const cachedOffMs = Number(pair[0]);
      const hashHex = String(pair[1] || "");
      const localOffMs = hashIndex.get(hashHex);
      if (localOffMs !== undefined && Number.isFinite(cachedOffMs)) {
        deltas.push(localOffMs - cachedOffMs);
      }
    }
    if (deltas.length < minHits) continue;
    const consensus = findConsensusDelta(deltas);
    if (consensus && consensus.hits >= minHits) {
      if (!best || consensus.hits > best.hits) {
        best = { entry, hits: consensus.hits, deltaMs: consensus.deltaMs };
      }
    }
  }
  return best;
}

export function resolveAdCachePath(fallbackDataDir) {
  const envPath = (process.env.AD_CACHE_PATH || "").trim();
  if (envPath) return envPath;
  try {
    if (fs.existsSync("/data") && fs.statSync("/data").isDirectory()) {
      fs.accessSync("/data", fs.constants.W_OK);
      return "/data/ad_subtitles_cache.json";
    }
  } catch {}
  return path.join(fallbackDataDir, "ad_subtitles_cache.json");
}

export function createAdSubtitleCache(cachePath) {
  let entries = [];
  let dirty = false;
  let flushTimer = null;

  const loadFromDisk = () => {
    try {
      if (fs.existsSync(cachePath)) {
        const parsed = JSON.parse(fs.readFileSync(cachePath, "utf8"));
        if (Array.isArray(parsed?.entries)) {
          entries = parsed.entries.filter(
            (e) => e && typeof e === "object" && typeof e.cacheKey === "string" && Array.isArray(e.fingerprints)
          );
        }
      }
    } catch (err) {
      console.warn(`Ad subtitle cache load warning (${cachePath}):`, err.message);
      entries = [];
    }
  };

  const flushNow = () => {
    if (flushTimer) {
      clearTimeout(flushTimer);
      flushTimer = null;
    }
    try {
      writeFileAtomic(
        cachePath,
        JSON.stringify({ version: 1, updatedAtMs: Date.now(), entries }, null, 2)
      );
      dirty = false;
    } catch (err) {
      dirty = true;
      console.warn(`Ad subtitle cache save error (${cachePath}):`, err.message);
    }
  };

  const scheduleFlush = () => {
    dirty = true;
    if (flushTimer) return;
    flushTimer = setTimeout(() => {
      flushTimer = null;
      if (dirty) flushNow();
    }, 3000);
    if (flushTimer.unref) flushTimer.unref();
  };

  loadFromDisk();

  const matchesAdId = (entry, adId) => {
    if (!adId) return false;
    if (entry.adId === adId) return true;
    return Array.isArray(entry.adIds) && entry.adIds.includes(adId);
  };

  return {
    cachePath,
    size() {
      return entries.length;
    },
    getAllEntries() {
      return entries;
    },
    lookupCandidates({ adId = "", tlenMs = 0 } = {}) {
      const cleanAdId = String(adId || "").trim();
      const targetTlen = Number(tlenMs) || 0;
      const exact = [];
      const sameAdId = [];
      const others = [];

      for (const e of entries) {
        if (cleanAdId && matchesAdId(e, cleanAdId)) {
          if (targetTlen > 0 && Math.abs((Number(e.tlenMs) || 0) - targetTlen) <= 3500) {
            exact.push(e);
          } else {
            sameAdId.push(e);
          }
        } else {
          others.push(e);
        }
      }

      const sortRecent = (arr) =>
        arr.sort((a, b) => (Number(b.lastHitAtMs) || 0) - (Number(a.lastHitAtMs) || 0));
      sortRecent(exact);
      sortRecent(sameAdId);
      sortRecent(others);

      // Always return exact (adId, tlen) matches first, then same-adId variants, plus recent
      // entries so re-campaigned identical audio resolves on a single lookup, capped at MAX_LOOKUP_CANDIDATES.
      const combined = [...exact, ...sameAdId].slice(0, MAX_LOOKUP_CANDIDATES);
      const maxFallback = combined.length > 0 ? 6 : 16;
      let addedFallback = 0;
      for (const o of others) {
        if (addedFallback >= maxFallback || combined.length >= MAX_LOOKUP_CANDIDATES) break;
        combined.push(o);
        addedFallback++;
      }
      return combined;
    },
    matchByAudioHashes(hashIndex, aliasAdId = "") {
      const hit = findFingerprintMatchInEntries(entries, hashIndex, 2);
      if (!hit) return null;
      const now = Date.now();
      hit.entry.lastHitAtMs = now;
      hit.entry.hitCount = (Number(hit.entry.hitCount) || 0) + 1;
      const cleanAlias = String(aliasAdId || "").trim().slice(0, 200);
      if (cleanAlias && !matchesAdId(hit.entry, cleanAlias)) {
        if (!Array.isArray(hit.entry.adIds)) {
          hit.entry.adIds = hit.entry.adId ? [hit.entry.adId] : [];
        }
        hit.entry.adIds.push(cleanAlias);
        if (hit.entry.adIds.length > MAX_AD_ID_ALIASES) {
          hit.entry.adIds = hit.entry.adIds.slice(-MAX_AD_ID_ALIASES);
        }
      }
      scheduleFlush();
      return hit.entry;
    },
    recordHit(cacheKey, aliasAdId = "") {
      const target = entries.find((e) => e.cacheKey === cacheKey);
      if (!target) return false;
      target.lastHitAtMs = Date.now();
      target.hitCount = (Number(target.hitCount) || 0) + 1;
      const cleanAlias = String(aliasAdId || "").trim().slice(0, 200);
      if (cleanAlias && !matchesAdId(target, cleanAlias)) {
        if (!Array.isArray(target.adIds)) {
          target.adIds = target.adId ? [target.adId] : [];
        }
        target.adIds.push(cleanAlias);
        if (target.adIds.length > MAX_AD_ID_ALIASES) {
          target.adIds = target.adIds.slice(-MAX_AD_ID_ALIASES);
        }
      }
      scheduleFlush();
      return true;
    },
    upsert(rawEntry) {
      const now = Date.now();
      const fpDigest = crypto
        .createHash("sha256")
        .update(JSON.stringify(rawEntry.fingerprints || []))
        .digest("hex")
        .slice(0, 10);
      const cleanAdId = String(rawEntry.adId || "").trim().slice(0, 200);
      const tlenMs = Math.round(Number(rawEntry.tlenMs) || Number(rawEntry.durationMs) || 0);
      const cacheKey = rawEntry.cacheKey || `${cleanAdId || "fp"}|${tlenMs}|${fpDigest}`;
      const existingIdx = entries.findIndex((e) => e.cacheKey === cacheKey);
      const entry = {
        cacheKey,
        adId: cleanAdId,
        adIds: cleanAdId ? [cleanAdId] : [],
        tlenMs,
        durationMs: Math.round(Number(rawEntry.durationMs) || tlenMs),
        status: rawEntry.status === "irish" ? "irish" : "non_irish",
        category: String(rawEntry.category || (rawEntry.status === "irish" ? "spoken_irish" : "non_irish")),
        createdAtMs: existingIdx >= 0 ? entries[existingIdx].createdAtMs : now,
        lastHitAtMs: now,
        hitCount: existingIdx >= 0 ? (Number(entries[existingIdx].hitCount) || 0) + 1 : 1,
        fingerprints: Array.isArray(rawEntry.fingerprints) ? rawEntry.fingerprints : [],
        cues: Array.isArray(rawEntry.cues) ? rawEntry.cues : [],
      };
      if (existingIdx >= 0) {
        const prevIds = Array.isArray(entries[existingIdx].adIds) ? entries[existingIdx].adIds : [];
        entry.adIds = Array.from(new Set([...prevIds, ...entry.adIds])).slice(-MAX_AD_ID_ALIASES);
        entries[existingIdx] = entry;
      } else {
        entries.push(entry);
      }
      if (entries.length > MAX_AD_CACHE_ENTRIES) {
        entries.sort((a, b) => (Number(b.lastHitAtMs) || 0) - (Number(a.lastHitAtMs) || 0));
        entries = entries.slice(0, MAX_AD_CACHE_ENTRIES);
      }
      flushNow();
      return entry;
    },
    flush() {
      if (dirty) flushNow();
    },
  };
}
