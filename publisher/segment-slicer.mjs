// Pause-aware ADTS audio segment slicer for live HLS speech streams.
// Slices raw ADTS AAC frames at natural breath/silence valleys detected from the 25ms vocal-band
// energy envelope (zero re-encoding, zero extra ABAIR tokens, zero wait for the next segment) while
// preserving bit-exact UTC timestamps, ADTS fingerprints, and 50ms log-RMS calibration envelopes.

import { parseAdtsFrames } from "../ad-cache.mjs";

export const SLICER_DEFAULTS = Object.freeze({
  MIN_EMIT_MS: 6000,
  MAX_EMIT_MS: 13800,
  TARGET_EMIT_MS: 10000,
  MAX_CARRYOVER_MS: 4000,
  MIN_CARRYOVER_MS: 600,
  // Strictly > 1500ms Android RadioViewModel.mergeSegments sameStart deduplication window
  MIN_SAFE_FLUSH_MS: 2200,
  CONTIGUOUS_GAP_TOLERANCE_MS: 600,
  MIN_DYNAMIC_RANGE_DB: 6.0,
  MIN_SPEECH_PEAK_DB: -46,
  STRONG_VALLEY_MIN_MS: 150,
  FALLBACK_VALLEY_MIN_MS: 100,
  TRAILING_PAUSE_MIN_MS: 150,
  TAIL_ACTIVE_MIN_MS: 150,
});

function quantile(values, q) {
  if (!values || values.length === 0) return -60;
  const sorted = Array.from(values).sort((a, b) => a - b);
  const idx = Math.max(0, Math.min(sorted.length - 1, Math.floor((sorted.length - 1) * q)));
  return sorted[idx];
}

function smoothEnvelopeDb(db, hopMs = 25) {
  const n = db.length;
  const out = new Float32Array(n);
  if (n <= 2) {
    out.set(db);
    return out;
  }
  const sideW = hopMs <= 30 ? 0.25 : 0.2;
  const centerW = 1 - 2 * sideW;
  for (let i = 0; i < n; i++) {
    const prev = i > 0 ? db[i - 1] : db[i];
    const next = i + 1 < n ? db[i + 1] : db[i];
    out[i] = prev * sideW + db[i] * centerW + next * sideW;
  }
  return out;
}

function concatFrameBytes(buf, frames, startIdx, endIdx) {
  if (startIdx >= endIdx) return Buffer.alloc(0);
  let contiguous = true;
  for (let i = startIdx + 1; i < endIdx; i++) {
    if (frames[i].frameStart !== frames[i - 1].payloadEnd) {
      contiguous = false;
      break;
    }
  }
  if (contiguous) {
    return Buffer.from(buf.subarray(frames[startIdx].frameStart, frames[endIdx - 1].payloadEnd));
  }
  const parts = [];
  for (let i = startIdx; i < endIdx; i++) {
    parts.push(buf.subarray(frames[i].frameStart, frames[i].payloadEnd));
  }
  return Buffer.concat(parts);
}

/**
 * Splits raw ADTS AAC bytes at the nearest exact ADTS frame boundary (~23.2ms @ 44.1 kHz) to cutMs.
 * Returns null if the buffer does not contain enough valid ADTS frames to split safely.
 */
export function sliceAdtsBufferAtMs(audioBytes, cutMs) {
  if (!Buffer.isBuffer(audioBytes) || audioBytes.length < 16) return null;
  const parsed = parseAdtsFrames(audioBytes);
  const { buf, frames, sampleRate, durationMs } = parsed;
  if (frames.length < 4 || !sampleRate) return null;

  const targetFrame = Math.round((Math.max(0, cutMs) * sampleRate) / (1024 * 1000));
  const cutFrameIdx = Math.max(1, Math.min(frames.length - 1, targetFrame));
  const actualCutMs = Math.round((cutFrameIdx * 1024 * 1000) / sampleRate);

  return {
    headBytes: concatFrameBytes(buf, frames, 0, cutFrameIdx),
    tailBytes: concatFrameBytes(buf, frames, cutFrameIdx, frames.length),
    actualCutMs,
    totalDurMs: durationMs,
    sampleRate,
    cutFrameIdx,
    totalFrames: frames.length,
  };
}

export function decodeEnvBuf(envB64) {
  if (!envB64 || typeof envB64 !== "string") return Buffer.alloc(0);
  try {
    return Buffer.from(envB64, "base64");
  } catch {
    return Buffer.alloc(0);
  }
}

export function encodeEnvBuf(buf) {
  if (!buf || buf.length === 0) return "";
  return Buffer.from(buf.buffer, buf.byteOffset, buf.byteLength).toString("base64");
}

export function sliceEnvBuf(envBuf, cutMs, hopMs = 50) {
  if (!envBuf || envBuf.length === 0) {
    return { headBuf: Buffer.alloc(0), tailBuf: Buffer.alloc(0) };
  }
  const cutIdx = Math.max(0, Math.min(envBuf.length, Math.round(cutMs / hopMs)));
  return {
    headBuf: Buffer.from(envBuf.subarray(0, cutIdx)),
    tailBuf: Buffer.from(envBuf.subarray(cutIdx)),
  };
}

export function concatEnvBufs(a, b) {
  if (!a || a.length === 0) return b ? Buffer.from(b) : Buffer.alloc(0);
  if (!b || b.length === 0) return Buffer.from(a);
  return Buffer.concat([a, b]);
}

export function sliceVocalEnv(vocalEnv, cutMs) {
  if (!vocalEnv || !vocalEnv.db || vocalEnv.db.length === 0) {
    return { head: null, tail: null };
  }
  const hopMs = vocalEnv.hopMs || 25;
  const cutIdx = Math.max(0, Math.min(vocalEnv.db.length, Math.round(cutMs / hopMs)));
  const headDb = cutIdx > 0 ? new Float32Array(vocalEnv.db.subarray(0, cutIdx)) : null;
  const tailDb = cutIdx < vocalEnv.db.length ? new Float32Array(vocalEnv.db.subarray(cutIdx)) : null;
  return {
    head: headDb ? { hopMs, db: headDb } : null,
    tail: tailDb ? { hopMs, db: tailDb } : null,
  };
}

export function concatVocalEnvs(a, b) {
  if (!a || !a.db || a.db.length === 0) {
    return b && b.db && b.db.length > 0 ? { hopMs: b.hopMs || 25, db: new Float32Array(b.db) } : null;
  }
  if (!b || !b.db || b.db.length === 0) {
    return { hopMs: a.hopMs || 25, db: new Float32Array(a.db) };
  }
  const hopMs = a.hopMs || b.hopMs || 25;
  const merged = new Float32Array(a.db.length + b.db.length);
  merged.set(a.db, 0);
  merged.set(b.db, a.db.length);
  return { hopMs, db: merged };
}

/**
 * Selects an optimal acoustic pause cut offset (in ms from the start of the current segment)
 * using its 25ms vocal-band dBFS envelope. Returns cutMs === segDurMs when the segment already
 * ends in silence, ends speech early before music, or has no clean pause inside the search window.
 */
export function findOptimalPauseCut({
  vocalEnv,
  segDurMs,
  carryoverMs = 0,
  speechStartSec = null,
  speechEndSec = null,
}) {
  const durMs = Math.max(1000, Math.round(segDurMs || 10000));
  if (!vocalEnv || !vocalEnv.db || vocalEnv.db.length < 16) {
    return { cutMs: durMs, reason: "no_vocal_env", valleyDurMs: 0 };
  }
  if (Number.isFinite(speechEndSec) && speechEndSec > 0 && speechEndSec < durMs / 1000 - 1.0) {
    return { cutMs: durMs, reason: "speech_ended_early", valleyDurMs: 0 };
  }

  const hopMs = vocalEnv.hopMs || 25;
  const smooth = smoothEnvelopeDb(vocalEnv.db, hopMs);
  const n = smooth.length;
  const noiseFloor = quantile(smooth, 0.02);
  const speechPeak = quantile(smooth, 0.85);
  const dynRange = speechPeak - noiseFloor;

  const minFromCarryLimit = durMs - SLICER_DEFAULTS.MAX_CARRYOVER_MS;
  const minFromMinEmit = SLICER_DEFAULTS.MIN_EMIT_MS - carryoverMs;
  const minFromSpeechOnset =
    Number.isFinite(speechStartSec) && speechStartSec > 0
      ? Math.round(speechStartSec * 1000) + 2500
      : 0;
  const searchStartMs = Math.max(
    SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS,
    minFromCarryLimit,
    minFromMinEmit,
    minFromSpeechOnset
  );
  const searchEndMs = Math.min(durMs, SLICER_DEFAULTS.MAX_EMIT_MS - carryoverMs);

  const pickLowestEnergyBinMs = (fromMs, toMs) => {
    const startBin = Math.max(0, Math.min(n - 1, Math.floor(fromMs / hopMs)));
    const endBin = Math.max(startBin, Math.min(n - 1, Math.floor(toMs / hopMs)));
    let bestBin = endBin;
    let bestDb = Infinity;
    for (let b = startBin; b <= endBin; b++) {
      if (smooth[b] < bestDb) {
        bestDb = smooth[b];
        bestBin = b;
      }
    }
    return Math.round((bestBin + 0.5) * hopMs);
  };

  if (searchStartMs >= searchEndMs) {
    return { cutMs: durMs, reason: "window_empty", valleyDurMs: 0 };
  }

  if (dynRange < SLICER_DEFAULTS.MIN_DYNAMIC_RANGE_DB || speechPeak < SLICER_DEFAULTS.MIN_SPEECH_PEAK_DB) {
    if (carryoverMs + durMs <= SLICER_DEFAULTS.MAX_EMIT_MS) {
      return { cutMs: durMs, reason: "low_dynamic_range", valleyDurMs: 0 };
    }
    const maxCut = Math.min(searchEndMs, durMs - SLICER_DEFAULTS.MIN_CARRYOVER_MS);
    if (maxCut > searchStartMs) {
      return {
        cutMs: pickLowestEnergyBinMs(Math.max(searchStartMs, maxCut - 1500), maxCut),
        reason: "max_len_energy_dip",
        valleyDurMs: 0,
      };
    }
    return { cutMs: durMs, reason: "low_dynamic_range", valleyDurMs: 0 };
  }

  const pauseThresh = Math.min(speechPeak - 6.0, Math.max(noiseFloor + 3.5, speechPeak - 15.0));
  const activeThresh = Math.max(pauseThresh + 3.0, speechPeak - 8.5);

  // If the segment already ends in a natural silence/breath pause and fits within MAX_EMIT_MS,
  // keep the entire segment intact rather than creating an unnecessary carryover.
  if (carryoverMs + durMs <= SLICER_DEFAULTS.MAX_EMIT_MS) {
    let trailingQuietBins = 0;
    for (let b = n - 1; b >= 0; b--) {
      if (smooth[b] < pauseThresh) trailingQuietBins++;
      else break;
    }
    if (trailingQuietBins * hopMs >= SLICER_DEFAULTS.TRAILING_PAUSE_MIN_MS) {
      return {
        cutMs: durMs,
        reason: "trailing_pause",
        valleyDurMs: trailingQuietBins * hopMs,
      };
    }
  }

  const hasActiveTailSpeech = (cutMs) => {
    const startBin = Math.max(0, Math.ceil(cutMs / hopMs));
    let activeBins = 0;
    for (let b = startBin; b < n; b++) {
      if (smooth[b] >= activeThresh) activeBins++;
    }
    return activeBins * hopMs >= SLICER_DEFAULTS.TAIL_ACTIVE_MIN_MS;
  };

  const scanValleys = (threshDb, minDurMs, isFallback) => {
    const minBins = Math.max(2, Math.ceil(minDurMs / hopMs));
    let best = null;
    let runStart = -1;
    let runMinDb = 0;

    for (let i = 0; i <= n; i++) {
      const isLow = i < n && smooth[i] < threshDb;
      if (isLow) {
        if (runStart === -1) {
          runStart = i;
          runMinDb = smooth[i];
        } else if (smooth[i] < runMinDb) {
          runMinDb = smooth[i];
        }
      } else if (runStart !== -1) {
        const runLen = i - runStart;
        if (runLen >= minBins) {
          const vStartMs = runStart * hopMs;
          const vEndMs = Math.min(durMs, i * hopMs);
          const vDurMs = vEndMs - vStartMs;
          // Place cut ~60% through the silence while preserving >=50ms cushion on both sides
          const offsetInValley =
            vDurMs >= 120
              ? Math.min(vDurMs - 50, Math.max(50, Math.round(vDurMs * 0.6)))
              : Math.round(vDurMs * 0.5);
          const candCutMs = vStartMs + offsetInValley;
          const tailDurMs = durMs - candCutMs;
          if (
            candCutMs >= searchStartMs &&
            candCutMs <= searchEndMs &&
            tailDurMs >= SLICER_DEFAULTS.MIN_CARRYOVER_MS &&
            hasActiveTailSpeech(candCutMs)
          ) {
            const depthDb = Math.max(0, speechPeak - runMinDb);
            const durScore = Math.min(2.2, vDurMs / 220);
            const depthScore = Math.min(1.4, Math.max(0.5, depthDb / 12));
            const emitDurMs = carryoverMs + candCutMs;
            const lenPenalty = Math.abs(emitDurMs - SLICER_DEFAULTS.TARGET_EMIT_MS) / SLICER_DEFAULTS.TARGET_EMIT_MS;
            const score = durScore * depthScore * (1 - 0.35 * Math.min(1, lenPenalty));
            if (!best || score > best.score) {
              best = {
                cutMs: candCutMs,
                reason: isFallback ? "micro_pause" : "pause_valley",
                valleyDurMs: vDurMs,
                score,
              };
            }
          }
        }
        runStart = -1;
      }
    }
    return best;
  };

  const strong = scanValleys(pauseThresh, SLICER_DEFAULTS.STRONG_VALLEY_MIN_MS, false);
  if (strong) {
    return { cutMs: strong.cutMs, reason: strong.reason, valleyDurMs: strong.valleyDurMs };
  }

  const relaxedThresh = Math.min(speechPeak - 4.0, pauseThresh + 2.5);
  const micro = scanValleys(relaxedThresh, SLICER_DEFAULTS.FALLBACK_VALLEY_MIN_MS, true);
  if (micro) {
    return { cutMs: micro.cutMs, reason: micro.reason, valleyDurMs: micro.valleyDurMs };
  }

  if (carryoverMs + durMs <= SLICER_DEFAULTS.MAX_EMIT_MS) {
    return { cutMs: durMs, reason: "no_pause_keep_full", valleyDurMs: 0 };
  }

  const maxCut = Math.min(searchEndMs, durMs - SLICER_DEFAULTS.MIN_CARRYOVER_MS);
  if (maxCut > searchStartMs) {
    return {
      cutMs: pickLowestEnergyBinMs(Math.max(searchStartMs, maxCut - 1500), maxCut),
      reason: "max_len_energy_dip",
      valleyDurMs: 0,
    };
  }
  return { cutMs: durMs, reason: "no_pause_keep_full", valleyDurMs: 0 };
}

function buildGateForCombinedSpeech({ carryover, curGate, carryoverMs, headDurMs }) {
  const baseGate = curGate || carryover?.gate || {
    hasSpokenIrish: true,
    category: "spoken_irish",
    speechStartSec: null,
    speechEndSec: null,
    gateSource: "yamnet",
  };
  const totalSec = (carryoverMs + headDurMs) / 1000;
  let speechStartSec = baseGate.speechStartSec;
  let speechEndSec = baseGate.speechEndSec;
  if (carryoverMs > 0) {
    // Carryover always starts right after a pause and contains active speech
    speechStartSec = 0;
    if (Number.isFinite(baseGate.speechEndSec)) {
      speechEndSec = Math.min(totalSec, Number((carryoverMs / 1000 + baseGate.speechEndSec).toFixed(2)));
    } else {
      speechEndSec = Number(totalSec.toFixed(2));
    }
  } else {
    if (Number.isFinite(speechStartSec)) {
      speechStartSec = Math.min(totalSec, speechStartSec);
    }
    if (Number.isFinite(speechEndSec)) {
      speechEndSec = Math.min(totalSec, speechEndSec);
    }
  }
  return {
    ...baseGate,
    hasSpokenIrish: true,
    category: "spoken_irish",
    speechStartSec,
    speechEndSec,
  };
}

/**
 * Stateful pause-aware segment slicer. Maintains at most one short speech carryover tail
 * (0.6s-4.0s) across contiguous broadcast segments and guarantees every emitted chunk is safe
 * against Android's 1.5s timestamp deduplication window.
 */
export function createPauseSegmentSlicer() {
  let carryover = null;

  const isContiguousWithCarryover = (seg) => {
    if (!carryover || !seg || seg.isDiscontinuity) return false;
    if (seg.seq !== carryover.lastSeq + 1) return false;
    return Math.abs(seg.startUtcMs - carryover.endUtcMs) <= SLICER_DEFAULTS.CONTIGUOUS_GAP_TOLERANCE_MS;
  };

  const makeChunkFromCarryover = (c, padSlice = null) => {
    if (!c) return null;
    if (padSlice) {
      const audioBytes = Buffer.concat([c.audioBytes, padSlice.audioBytes]);
      const envBuf = concatEnvBufs(c.envBuf, padSlice.envBuf);
      const vocalEnv = concatVocalEnvs(c.vocalEnv, padSlice.vocalEnv);
      const endUtcMs = padSlice.endUtcMs;
      const speechEndSec = Number((c.durMs / 1000).toFixed(2));
      return {
        kind: "speech",
        seq: c.seq,
        startUtcMs: c.startUtcMs,
        endUtcMs,
        audioBytes,
        envB64: encodeEnvBuf(envBuf),
        vocalEnv,
        gate: {
          ...(c.gate || {}),
          hasSpokenIrish: true,
          category: "spoken_irish",
          speechStartSec: 0,
          speechEndSec,
        },
        sliceInfo: { reason: "carryover_padded_flush", carriedInMs: c.durMs, carriedOutMs: 0, valleyDurMs: 0 },
      };
    }
    return {
      kind: "speech",
      seq: c.seq,
      startUtcMs: c.startUtcMs,
      endUtcMs: c.endUtcMs,
      audioBytes: c.audioBytes,
      envB64: encodeEnvBuf(c.envBuf),
      vocalEnv: c.vocalEnv,
      gate: {
        ...(c.gate || {}),
        hasSpokenIrish: true,
        category: "spoken_irish",
        speechStartSec: 0,
        speechEndSec: Number((c.durMs / 1000).toFixed(2)),
      },
      sliceInfo: { reason: "carryover_flush", carriedInMs: c.durMs, carriedOutMs: 0, valleyDurMs: 0 },
    };
  };

  return {
    reset() {
      carryover = null;
    },
    hasCarryover() {
      return Boolean(carryover);
    },
    getCarryoverEndUtcMs() {
      return carryover ? carryover.endUtcMs : 0;
    },
    dropCarryoverIfOlderThan(keepAfterMs) {
      if (carryover && carryover.endUtcMs <= keepAfterMs) {
        carryover = null;
        return true;
      }
      return false;
    },
    flushCarryover() {
      const c = carryover;
      carryover = null;
      if (!c || c.durMs < 500) return null;
      return makeChunkFromCarryover(c, null);
    },
    pushMusicSegment(seg) {
      const out = [];
      const curEnvBuf = decodeEnvBuf(seg.envB64);
      let musicStartUtcMs = seg.startUtcMs;
      let musicAudioBytes = seg.audioBytes;
      let musicEnvBuf = curEnvBuf;
      let musicVocalEnv = seg.vocalEnv || null;

      if (carryover) {
        const contiguous = isContiguousWithCarryover(seg);
        const c = carryover;
        carryover = null;
        const segDurMs = Math.max(1000, seg.endUtcMs - seg.startUtcMs);

        if (contiguous && c.durMs < SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS) {
          const neededPadMs = SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS - c.durMs + 30;
          const sliced = sliceAdtsBufferAtMs(seg.audioBytes, neededPadMs);
          if (
            sliced &&
            c.durMs + sliced.actualCutMs >= SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS &&
            segDurMs - sliced.actualCutMs >= SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS
          ) {
            const envParts = sliceEnvBuf(curEnvBuf, sliced.actualCutMs, 50);
            const vocalParts = sliceVocalEnv(seg.vocalEnv, sliced.actualCutMs);
            const splitUtcMs = seg.startUtcMs + sliced.actualCutMs;
            out.push(
              makeChunkFromCarryover(c, {
                audioBytes: sliced.headBytes,
                envBuf: envParts.headBuf,
                vocalEnv: vocalParts.head,
                endUtcMs: splitUtcMs,
              })
            );
            musicStartUtcMs = splitUtcMs;
            musicAudioBytes = sliced.tailBytes;
            musicEnvBuf = envParts.tailBuf;
            musicVocalEnv = vocalParts.tail;
          } else if (c.durMs >= 500) {
            out.push(makeChunkFromCarryover(c, null));
          }
        } else if (c.durMs >= 500) {
          out.push(makeChunkFromCarryover(c, null));
        }
      }

      out.push({
        kind: "music",
        seq: seg.seq,
        startUtcMs: musicStartUtcMs,
        endUtcMs: seg.endUtcMs,
        audioBytes: musicAudioBytes,
        envB64: encodeEnvBuf(musicEnvBuf),
        vocalEnv: musicVocalEnv,
        gate: seg.gate,
        category: seg.category || seg.gate?.category || "music",
        isEnglish: Boolean(seg.isEnglish || seg.gate?.category === "spoken_english"),
      });
      return out;
    },
    pushSpeechSegment(seg) {
      const out = [];
      let curStartUtcMs = seg.startUtcMs;
      let curEndUtcMs = seg.endUtcMs;
      let curAudioBytes = seg.audioBytes;
      let curEnvBuf = decodeEnvBuf(seg.envB64);
      let curVocalEnv = seg.vocalEnv || null;
      let curGate = seg.gate || null;

      let activeCarryover = null;
      if (carryover) {
        const contiguous = isContiguousWithCarryover(seg);
        const curStartsWithLeadBreak =
          Number.isFinite(curGate?.speechStartSec) && curGate.speechStartSec >= 1.5;

        if (!contiguous) {
          const flushed = makeChunkFromCarryover(carryover, null);
          if (flushed && carryover.durMs >= 500) out.push(flushed);
          carryover = null;
        } else if (curStartsWithLeadBreak) {
          const c = carryover;
          carryover = null;
          const curDurMs = Math.max(1000, curEndUtcMs - curStartUtcMs);
          if (c.durMs < SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS) {
            const neededPadMs = SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS - c.durMs + 30;
            const maxBorrowMs = Math.min(Math.round(curGate.speechStartSec * 1000) - 200, curDurMs - SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS);
            const sliced = maxBorrowMs >= neededPadMs ? sliceAdtsBufferAtMs(curAudioBytes, neededPadMs) : null;
            if (sliced && c.durMs + sliced.actualCutMs >= SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS) {
              const envParts = sliceEnvBuf(curEnvBuf, sliced.actualCutMs, 50);
              const vocalParts = sliceVocalEnv(curVocalEnv, sliced.actualCutMs);
              const splitUtcMs = curStartUtcMs + sliced.actualCutMs;
              out.push(
                makeChunkFromCarryover(c, {
                  audioBytes: sliced.headBytes,
                  envBuf: envParts.headBuf,
                  vocalEnv: vocalParts.head,
                  endUtcMs: splitUtcMs,
                })
              );
              const shiftSec = sliced.actualCutMs / 1000;
              curStartUtcMs = splitUtcMs;
              curAudioBytes = sliced.tailBytes;
              curEnvBuf = envParts.tailBuf;
              curVocalEnv = vocalParts.tail;
              curGate = {
                ...curGate,
                speechStartSec: Math.max(0, Number((curGate.speechStartSec - shiftSec).toFixed(2))),
                speechEndSec: Number.isFinite(curGate.speechEndSec)
                  ? Math.max(0, Number((curGate.speechEndSec - shiftSec).toFixed(2)))
                  : curGate.speechEndSec,
              };
            } else {
              // Not enough leading non-speech to pad separately; merge cleanly instead of risking <1.5s orphan
              activeCarryover = c;
            }
          } else {
            out.push(makeChunkFromCarryover(c, null));
          }
        } else {
          activeCarryover = carryover;
          carryover = null;
        }
      }

      const curDurMs = Math.max(1000, curEndUtcMs - curStartUtcMs);
      const carryoverMs = activeCarryover ? activeCarryover.durMs : 0;
      const cut = findOptimalPauseCut({
        vocalEnv: curVocalEnv,
        segDurMs: curDurMs,
        carryoverMs,
        speechStartSec: curGate?.speechStartSec,
        speechEndSec: curGate?.speechEndSec,
      });

      if (cut.cutMs < curDurMs) {
        const sliced = sliceAdtsBufferAtMs(curAudioBytes, cut.cutMs);
        if (
          sliced &&
          carryoverMs + sliced.actualCutMs >= SLICER_DEFAULTS.MIN_SAFE_FLUSH_MS &&
          curDurMs - sliced.actualCutMs >= SLICER_DEFAULTS.MIN_CARRYOVER_MS
        ) {
          const envParts = sliceEnvBuf(curEnvBuf, sliced.actualCutMs, 50);
          const vocalParts = sliceVocalEnv(curVocalEnv, sliced.actualCutMs);
          const cutUtcMs = curStartUtcMs + sliced.actualCutMs;
          const combinedAudio = activeCarryover
            ? Buffer.concat([activeCarryover.audioBytes, sliced.headBytes])
            : sliced.headBytes;
          const combinedEnvBuf = activeCarryover
            ? concatEnvBufs(activeCarryover.envBuf, envParts.headBuf)
            : envParts.headBuf;
          const combinedVocalEnv = activeCarryover
            ? concatVocalEnvs(activeCarryover.vocalEnv, vocalParts.head)
            : vocalParts.head;
          const combinedGate = buildGateForCombinedSpeech({
            carryover: activeCarryover,
            curGate,
            carryoverMs,
            headDurMs: sliced.actualCutMs,
          });
          const tailDurMs = Math.max(0, curEndUtcMs - cutUtcMs);

          carryover = {
            seq: seg.seq,
            lastSeq: seg.seq,
            startUtcMs: cutUtcMs,
            endUtcMs: curEndUtcMs,
            durMs: tailDurMs,
            audioBytes: sliced.tailBytes,
            envBuf: envParts.tailBuf,
            vocalEnv: vocalParts.tail,
            gate: curGate,
          };

          out.push({
            kind: "speech",
            seq: activeCarryover ? activeCarryover.seq : seg.seq,
            startUtcMs: activeCarryover ? activeCarryover.startUtcMs : curStartUtcMs,
            endUtcMs: cutUtcMs,
            audioBytes: combinedAudio,
            envB64: encodeEnvBuf(combinedEnvBuf),
            vocalEnv: combinedVocalEnv,
            gate: combinedGate,
            sliceInfo: {
              reason: cut.reason,
              valleyDurMs: cut.valleyDurMs,
              carriedInMs: carryoverMs,
              carriedOutMs: tailDurMs,
            },
          });
          return out;
        }
      }

      // Emit full combined segment with no carryover
      const combinedAudio = activeCarryover
        ? Buffer.concat([activeCarryover.audioBytes, curAudioBytes])
        : curAudioBytes;
      const combinedEnvBuf = activeCarryover ? concatEnvBufs(activeCarryover.envBuf, curEnvBuf) : curEnvBuf;
      const combinedVocalEnv = activeCarryover ? concatVocalEnvs(activeCarryover.vocalEnv, curVocalEnv) : curVocalEnv;
      const combinedGate = buildGateForCombinedSpeech({
        carryover: activeCarryover,
        curGate,
        carryoverMs,
        headDurMs: curDurMs,
      });
      out.push({
        kind: "speech",
        seq: activeCarryover ? activeCarryover.seq : seg.seq,
        startUtcMs: activeCarryover ? activeCarryover.startUtcMs : curStartUtcMs,
        endUtcMs: curEndUtcMs,
        audioBytes: combinedAudio,
        envB64: encodeEnvBuf(combinedEnvBuf),
        vocalEnv: combinedVocalEnv,
        gate: combinedGate,
        sliceInfo: {
          reason: cut.reason,
          valleyDurMs: cut.valleyDurMs,
          carriedInMs: carryoverMs,
          carriedOutMs: 0,
        },
      });
      return out;
    },
  };
}
