// Intra-card word timing aligner combining ABAIR /v4/subtitles utterance boundaries,
// Irish syllable-aware duration weighting, vocal-band (300-3400 Hz) pause-to-punctuation
// dynamic programming, and active-speech time warping.

const UNSTRESSED_IRISH_WORDS = new Set([
  "a", "an", "na", "i", "in", "ar", "le", "ag", "go", "do", "de", "ó", "is", "ba",
  "sa", "san", "sna", "ní", "nach", "gur", "nár", "bhí", "tá", "sé", "sí", "siad",
  "mé", "tú", "é", "í", "iad", "mo", "do", "ár", "bhur", "faoi", "trí", "thar",
  "chun", "gan", "mar", "ach", "agus", "nó", "má", "dá", "nuair", "sin", "seo",
]);

/**
 * Estimates relative spoken duration weight for an Irish token using spoken syllable nuclei
 * rather than raw character count (avoiding distortion from silent fh, lenition h, eclipsis,
 * and multi-vowel glide digraphs like "chomh", "beidh", "faoi", "taoiseach").
 */
export function estimateIrishWordWeight(token) {
  const raw = String(token || "").trim();
  const core = raw.replace(/^[^\p{L}\p{N}€$£%]+|[^\p{L}\p{N}€$£%]+$/gu, "");
  if (!core) return 1.0;

  // Numeric / currency tokens (e.g. "€8,000", "2026", "50%", "14") take multiple spoken syllables
  if (/\d/.test(core)) {
    const digitsOnly = core.replace(/[^\d]/g, "");
    const hasCurrency = /[€$£%]/.test(core);
    const hasThousands = /,\d{3}\b/.test(core) || digitsOnly.length >= 4;
    let syl = 1.4;
    if (digitsOnly.length >= 4) syl = hasThousands ? 4.2 : 3.8;
    else if (digitsOnly.length === 3) syl = 3.2;
    else if (digitsOnly.length === 2) syl = 2.2;
    else if (digitsOnly.length === 1) syl = 1.4;
    if (hasCurrency) syl += 1.0;
    return Math.min(7.0, syl);
  }

  let w = core.toLowerCase();
  // Strip common Irish clitic prefixes (d', m', b', t-, n-, h-)
  w = w.replace(/^(?:[dmb]'|[tnh]-)/u, "");
  // Initial "fh" is silent in Irish (e.g. "fhéin", "fhaigh", "fhios")
  w = w.replace(/^fh/u, "");
  // Collapse initial eclipsis pairs so they don't inflate consonant weight
  w = w.replace(/^(?:bhf|mb|gc|nd|ng|bp|dt)/u, "c");
  // Collapse lenited digraphs (bh, mh, dh, gh, ch, ph, sh, th) to a single soft consonant
  w = w.replace(/[bmdgcpst]h/gu, "c");

  // Count vowel clusters as core syllable nuclei
  const vowelGroups = w.match(/[aáeéiíoóuú]+/gu) || [];
  let syllables = vowelGroups.length;
  if (syllables === 0) {
    // Acronyms like "RTÉ", "GAA", "SCI" are spelled out letter-by-letter
    const letters = core.replace(/[^\p{L}]/gu, "").length;
    return Math.max(1.2, Math.min(6.0, letters * 1.15));
  }

  // Uppercase initialisms (e.g. "RTÉ", "HSE", "SCI", "TG4") are pronounced letter-by-letter
  const alphaOnly = core.replace(/[^\p{L}]/gu, "");
  if (alphaOnly.length >= 2 && alphaOnly.length <= 5 && alphaOnly === alphaOnly.toUpperCase()) {
    return Math.max(2.0, alphaOnly.length * 1.15);
  }

  // Slight bonus for fada (long vowel) or hiatus pairs like "ió"/"ia"/"ua"
  let longBonus = 0;
  for (const vg of vowelGroups) {
    if (/[áéíóú]/u.test(vg)) longBonus += 0.16;
    if (/^(?:i[áóú]|u[áé]|[áéíóú][aeo])$/u.test(vg)) longBonus += 0.25;
  }

  // Remaining simplified consonants contribute modest articulation duration
  const consonants = w.replace(/[aáeéiíoóuú'\-]+/gu, "").length;
  let weight = syllables * 1.0 + longBonus + consonants * 0.16;

  if (UNSTRESSED_IRISH_WORDS.has(core.toLowerCase())) {
    weight *= 0.72;
  }

  return Math.max(0.85, Math.min(9.0, weight));
}

function classifyPunctuationBreak(token, isLastInUtterance) {
  if (isLastInUtterance) return "none";
  if (/[.?!]["'»)]*$/.test(token)) return "strong";
  if (/[,;:—–]["'»)]*$/.test(token)) return "medium";
  return "none";
}

function decodeBroadbandEnvB64ToDb(envB64) {
  if (!envB64 || typeof envB64 !== "string") return null;
  try {
    const raw = Buffer.from(envB64, "base64");
    if (raw.length < 10) return null;
    const db = new Float32Array(raw.length);
    for (let i = 0; i < raw.length; i++) {
      db[i] = (raw[i] / 255) * 60 - 60;
    }
    return { hopMs: 50, db };
  } catch {
    return null;
  }
}

function quantile(values, q) {
  if (!values || values.length === 0) return -60;
  const sorted = Array.from(values).sort((a, b) => a - b);
  const idx = Math.max(0, Math.min(sorted.length - 1, Math.floor((sorted.length - 1) * q)));
  return sorted[idx];
}

function smoothEnvelopeDb(slice, hopMs) {
  const n = slice.length;
  const out = new Float32Array(n);
  if (n <= 2) {
    out.set(slice);
    return out;
  }
  const sideW = hopMs <= 30 ? 0.25 : 0.2;
  const centerW = 1 - 2 * sideW;
  for (let i = 0; i < n; i++) {
    const prev = i > 0 ? slice[i - 1] : slice[i];
    const next = i + 1 < n ? slice[i + 1] : slice[i];
    out[i] = prev * sideW + slice[i] * centerW + next * sideW;
  }
  return out;
}

/**
 * Extracts a vocal-activity profile, trimmed speech onset/offset, and interior pause valleys
 * over [uStartMs, uEndMs] from a vocal-band (or fallback broadband) dBFS energy envelope.
 */
function analyzeUtteranceWaveform(envObj, uStartMs, uEndMs, minPlausibleDurMs) {
  if (!envObj || !envObj.db || envObj.db.length < 8 || !envObj.hopMs) return null;
  const hopMs = envObj.hopMs;
  const totalBins = envObj.db.length;
  const startBin = Math.max(0, Math.min(totalBins - 1, Math.floor(uStartMs / hopMs)));
  const endBin = Math.max(startBin + 1, Math.min(totalBins, Math.ceil(uEndMs / hopMs)));
  const count = endBin - startBin;
  if (count < 8) return null;

  const rawSlice = new Float32Array(count);
  for (let i = 0; i < count; i++) rawSlice[i] = envObj.db[startBin + i];
  const smooth = smoothEnvelopeDb(rawSlice, hopMs);

  // Use 2nd percentile as noise floor so even a single 200-500ms breath pause inside a 10s
  // continuous monologue (2-5% of bins) is captured instead of masked by active speech.
  const noiseFloor = quantile(smooth, 0.02);
  const speechPeak = quantile(smooth, 0.85);
  const dynRange = speechPeak - noiseFloor;
  // Require meaningful dynamic range so loud music beds or steady noise never create false pauses
  if (dynRange < 6.0 || speechPeak < -46) return null;

  const pauseThresh = Math.min(speechPeak - 6.0, Math.max(noiseFloor + 3.5, speechPeak - 15.0));
  const activeThresh = Math.max(pauseThresh + 4.0, speechPeak - 7.5);
  const rampSpan = Math.max(1.0, activeThresh - pauseThresh);

  // Per-bin speech activity in [0.05, 1.0]
  const activity = new Float32Array(count);
  for (let i = 0; i < count; i++) {
    const d = smooth[i];
    if (d <= pauseThresh) {
      activity[i] = 0.05;
    } else if (d >= activeThresh) {
      activity[i] = 1.0;
    } else {
      const t = (d - pauseThresh) / rampSpan;
      activity[i] = 0.05 + 0.95 * t;
    }
  }

  // Edge refinement: trim leading/trailing silence > 100ms while preserving plausible speaking rate
  let firstActive = 0;
  while (firstActive < count && smooth[firstActive] < pauseThresh) firstActive++;
  let lastActive = count - 1;
  while (lastActive > firstActive && smooth[lastActive] < pauseThresh) lastActive--;

  let trimmedStartMs = uStartMs;
  let trimmedEndMs = uEndMs;
  if (firstActive < lastActive) {
    const candStart = Math.max(uStartMs, (startBin + Math.max(0, firstActive - 1)) * hopMs);
    const candEnd = Math.min(uEndMs, (startBin + Math.min(count, lastActive + 2)) * hopMs);
    if (candStart - uStartMs > 100 && candEnd - candStart >= minPlausibleDurMs) {
      trimmedStartMs = candStart;
    }
    if (uEndMs - candEnd > 100 && candEnd - trimmedStartMs >= minPlausibleDurMs) {
      trimmedEndMs = candEnd;
    }
  }

  // Build cumulative active-speech time integral over [startBin * hopMs, endBin * hopMs]
  const originMs = startBin * hopMs;
  const cumAct = new Float64Array(count + 1);
  for (let i = 0; i < count; i++) {
    cumAct[i + 1] = cumAct[i] + activity[i] * hopMs;
  }

  const queryCumAct = (ms) => {
    const clamped = Math.max(originMs, Math.min(originMs + count * hopMs, ms));
    const pos = (clamped - originMs) / hopMs;
    const idx = Math.min(count - 1, Math.max(0, Math.floor(pos)));
    const frac = pos - idx;
    return cumAct[idx] + frac * (cumAct[idx + 1] - cumAct[idx]);
  };

  // Detect interior pause valleys (>= 180ms below pauseThresh, away from utterance edges)
  const minValleyBins = Math.max(3, Math.ceil(180 / hopMs));
  const valleys = [];
  let runStart = -1;
  let runMinDb = 0;
  for (let i = 0; i <= count; i++) {
    const isLow = i < count && smooth[i] < pauseThresh;
    if (isLow) {
      if (runStart === -1) {
        runStart = i;
        runMinDb = smooth[i];
      } else if (smooth[i] < runMinDb) {
        runMinDb = smooth[i];
      }
    } else if (runStart !== -1) {
      const runLen = i - runStart;
      if (runLen >= minValleyBins) {
        const vStartMs = Math.max(trimmedStartMs, originMs + runStart * hopMs);
        const vEndMs = Math.min(trimmedEndMs, originMs + i * hopMs);
        const vDurMs = vEndMs - vStartMs;
        if (
          vDurMs >= 180 &&
          vStartMs >= trimmedStartMs + 160 &&
          vEndMs <= trimmedEndMs - 160
        ) {
          valleys.push({
            startMs: vStartMs,
            endMs: vEndMs,
            durationMs: vDurMs,
            depthDb: Math.max(0, speechPeak - runMinDb),
          });
        }
      }
      runStart = -1;
    }
  }

  return {
    hopMs,
    originMs,
    count,
    cumAct,
    trimmedStartMs,
    trimmedEndMs,
    queryCumAct,
    valleys,
  };
}

function mapActiveFractionToMs(wf, subStartMs, subEndMs, frac) {
  const f = Math.max(0, Math.min(1, frac));
  if (!wf || subEndMs <= subStartMs + 1) {
    return subStartMs + (subEndMs - subStartMs) * f;
  }
  const actStart = wf.queryCumAct(subStartMs);
  const actEnd = wf.queryCumAct(subEndMs);
  const actSpan = actEnd - actStart;
  if (actSpan <= 1e-3) {
    return subStartMs + (subEndMs - subStartMs) * f;
  }
  const target = actStart + actSpan * f;

  // Binary search cumAct for target
  let lo = 0;
  let hi = wf.count;
  while (lo + 1 < hi) {
    const mid = (lo + hi) >> 1;
    if (wf.cumAct[mid] <= target) lo = mid;
    else hi = mid;
  }
  const binStartAct = wf.cumAct[lo];
  const binDelta = wf.cumAct[lo + 1] - binStartAct;
  const within = binDelta > 1e-6 ? Math.max(0, Math.min(1, (target - binStartAct) / binDelta)) : 0;
  const ms = wf.originMs + (lo + within) * wf.hopMs;
  return Math.max(subStartMs, Math.min(subEndMs, ms));
}

/**
 * Monotonically matches punctuation boundaries in an utterance to detected acoustic pause
 * valleys using small dynamic programming, then filters out any anchor that would create an
 * implausible speaking rate on either side.
 */
function matchBreaksToValleys(wordInfos, wf) {
  if (!wf || wf.valleys.length === 0 || wordInfos.length < 3) return [];

  const totalSpeakWeight = wordInfos.reduce((acc, w) => acc + w.speak, 0) || 1;
  const breaks = [];
  let cumSpeak = 0;
  for (let i = 0; i < wordInfos.length - 1; i++) {
    cumSpeak += wordInfos[i].speak;
    const kind = wordInfos[i].breakKind;
    if (kind === "strong" || kind === "medium") {
      breaks.push({
        afterWordIdx: i,
        kind,
        expectedFrac: cumSpeak / totalSpeakWeight,
        bonus: kind === "strong" ? 2.0 : 1.15,
      });
    }
  }
  if (breaks.length === 0) return [];

  const totalActStart = wf.queryCumAct(wf.trimmedStartMs);
  const totalActSpan = Math.max(1e-3, wf.queryCumAct(wf.trimmedEndMs) - totalActStart);
  const valleys = wf.valleys.map((v) => ({
    ...v,
    activeFrac: (wf.queryCumAct(v.startMs) - totalActStart) / totalActSpan,
  }));

  const B = breaks.length;
  const V = valleys.length;
  const dp = Array.from({ length: B + 1 }, () => new Float64Array(V + 1));
  const choice = Array.from({ length: B + 1 }, () => new Int8Array(V + 1)); // 0=skipB, 1=skipV, 2=match

  const MAX_FRAC_ERR = 0.22;
  for (let i = 1; i <= B; i++) {
    const br = breaks[i - 1];
    for (let j = 1; j <= V; j++) {
      const vl = valleys[j - 1];
      let best = dp[i - 1][j];
      let act = 0;
      if (dp[i][j - 1] > best) {
        best = dp[i][j - 1];
        act = 1;
      }
      const err = Math.abs(br.expectedFrac - vl.activeFrac);
      if (err <= MAX_FRAC_ERR) {
        const proximity = 1 - err / (MAX_FRAC_ERR + 0.04);
        const durBoost = Math.min(1.6, vl.durationMs / 250);
        const depthBoost = Math.min(1.3, Math.max(0.6, vl.depthDb / 10));
        const matchScore = dp[i - 1][j - 1] + br.bonus * proximity * durBoost * depthBoost;
        if (matchScore > best) {
          best = matchScore;
          act = 2;
        }
      }
      dp[i][j] = best;
      choice[i][j] = act;
    }
  }

  const rawMatches = [];
  let bi = B;
  let vj = V;
  while (bi > 0 && vj > 0) {
    const c = choice[bi][vj];
    if (c === 2) {
      rawMatches.push({
        afterWordIdx: breaks[bi - 1].afterWordIdx,
        valley: valleys[vj - 1],
      });
      bi--;
      vj--;
    } else if (c === 0) {
      bi--;
    } else {
      vj--;
    }
  }
  rawMatches.reverse();
  if (rawMatches.length === 0) return [];

  // Rate guardrail: keep only anchors that keep every sub-span within [0.38x, 2.3x] of mean active rate
  const meanActPerWeight = totalActSpan / totalSpeakWeight;
  const accepted = [];
  let prevWord = 0;
  let prevTimeMs = wf.trimmedStartMs;

  const weightRange = (fromIdx, toIdx) => {
    let s = 0;
    for (let k = fromIdx; k <= toIdx; k++) s += wordInfos[k].speak;
    return Math.max(0.5, s);
  };

  for (let m = 0; m < rawMatches.length; m++) {
    const cand = rawMatches[m];
    const leftWeight = weightRange(prevWord, cand.afterWordIdx);
    const leftAct = Math.max(0, wf.queryCumAct(cand.valley.startMs) - wf.queryCumAct(prevTimeMs));
    const leftRate = leftAct / leftWeight;

    const rightWeight = weightRange(cand.afterWordIdx + 1, wordInfos.length - 1);
    const rightAct = Math.max(0, wf.queryCumAct(wf.trimmedEndMs) - wf.queryCumAct(cand.valley.endMs));
    const rightRate = rightAct / rightWeight;

    const minRate = meanActPerWeight * 0.38;
    const maxRate = meanActPerWeight * 2.35;
    if (
      cand.valley.startMs > prevTimeMs + 100 &&
      cand.valley.endMs < wf.trimmedEndMs - 100 &&
      leftRate >= minRate &&
      leftRate <= maxRate &&
      rightRate >= minRate &&
      rightRate <= maxRate
    ) {
      accepted.push(cand);
      prevWord = cand.afterWordIdx + 1;
      prevTimeMs = cand.valley.endMs;
    }
  }

  return accepted;
}

function alignSingleUtterance(tokens, uStartMs, uEndMs, envObj) {
  const count = tokens.length;
  if (count === 0) return [];

  const wordInfos = tokens.map((tok, idx) => {
    const breakKind = classifyPunctuationBreak(tok, idx === count - 1);
    return {
      token: tok,
      speak: estimateIrishWordWeight(tok),
      breakKind,
    };
  });

  const totalSpeak = wordInfos.reduce((acc, w) => acc + w.speak, 0);
  const minPlausibleDurMs = Math.min(
    Math.max(250, uEndMs - uStartMs),
    Math.max(300, Math.round(totalSpeak * 110))
  );
  const wf = analyzeUtteranceWaveform(envObj, uStartMs, uEndMs, minPlausibleDurMs);
  const spanStartMs = wf ? wf.trimmedStartMs : uStartMs;
  const spanEndMs = wf ? wf.trimmedEndMs : uEndMs;

  const anchors = wf ? matchBreaksToValleys(wordInfos, wf) : [];

  // Build sub-spans split at accepted acoustic pause anchors
  const subSpans = [];
  let wCursor = 0;
  let tCursor = spanStartMs;
  for (const a of anchors) {
    subSpans.push({
      fromWord: wCursor,
      toWord: a.afterWordIdx,
      startMs: tCursor,
      endMs: a.valley.startMs,
    });
    wCursor = a.afterWordIdx + 1;
    tCursor = a.valley.endMs;
  }
  subSpans.push({
    fromWord: wCursor,
    toWord: count - 1,
    startMs: tCursor,
    endMs: spanEndMs,
  });

  const results = new Array(count);
  // Lighter synthetic punctuation pause when waveform activity warping is already handling real pauses
  const strongPauseW = wf ? 1.8 : 3.6;
  const mediumPauseW = wf ? 0.9 : 1.8;

  for (const sp of subSpans) {
    let subTotal = 0;
    const pauses = [];
    for (let i = sp.fromWord; i <= sp.toWord; i++) {
      const isLastInSub = i === sp.toWord;
      const p = isLastInSub
        ? 0
        : wordInfos[i].breakKind === "strong"
          ? strongPauseW
          : wordInfos[i].breakKind === "medium"
            ? mediumPauseW
            : 0;
      pauses.push(p);
      subTotal += wordInfos[i].speak + p;
    }
    const denom = Math.max(0.5, subTotal);
    let cursor = 0;
    for (let i = sp.fromWord; i <= sp.toWord; i++) {
      const speak = wordInfos[i].speak;
      const p = pauses[i - sp.fromWord];
      const f0 = cursor / denom;
      const f1 = (cursor + speak) / denom;
      const wStart = mapActiveFractionToMs(wf, sp.startMs, sp.endMs, f0);
      const wEnd = mapActiveFractionToMs(wf, sp.startMs, sp.endMs, f1);
      results[i] = [wStart, wEnd];
      cursor += speak + p;
    }
  }

  return results;
}

/**
 * Computes compact, strictly monotonic word timings relative to startUtcMs ([s0, e0, s1, e1, ...])
 * for a broadcast subtitle segment by combining timed utterances from ABAIR /v4/subtitles with
 * vocal-band waveform pause alignment and Irish syllable weighting.
 */
export function alignSegmentWords({
  startUtcMs,
  endUtcMs,
  speechStartUtcMs = startUtcMs,
  speechEndUtcMs = endUtcMs,
  gaText = "",
  utterances = null,
  vocalEnv = null,
  fallbackEnvB64 = "",
}) {
  const segDurMs = Math.max(250, Math.round(endUtcMs - startUtcMs));
  const envObj =
    vocalEnv && vocalEnv.db && vocalEnv.db.length >= 8
      ? vocalEnv
      : decodeBroadbandEnvB64ToDb(fallbackEnvB64);

  // Normalize utterances from ABAIR /subtitles or synthesize one utterance from gaText
  let normUtts = [];
  if (Array.isArray(utterances) && utterances.length > 0) {
    const cleaned = utterances
      .map((u, idx) => {
        const text = String(u?.text || "").trim();
        const sSec = Number(u?.startTimeSeconds ?? u?.startSec);
        const eSec = Number(u?.endTimeSeconds ?? u?.endSec);
        if (!text) return null;
        const startMs = Number.isFinite(sSec) ? Math.max(0, Math.min(segDurMs, Math.round(sSec * 1000))) : 0;
        const endMs = Number.isFinite(eSec)
          ? Math.max(startMs + 60, Math.min(segDurMs, Math.round(eSec * 1000)))
          : segDurMs;
        const speaker = String(u?.speaker || "").trim();
        return { idx, text, startMs, endMs, speaker };
      })
      .filter(Boolean);

    cleaned.sort((a, b) => (a.startMs - b.startMs) || (a.idx - b.idx));
    for (let i = 0; i < cleaned.length; i++) {
      const cur = cleaned[i];
      if (i > 0) {
        const prev = cleaned[i - 1];
        if (cur.startMs < prev.endMs) {
          const mid = Math.round((prev.endMs + cur.startMs) / 2);
          prev.endMs = Math.max(prev.startMs + 60, mid);
          cur.startMs = prev.endMs;
        }
      }
      cur.startMs = Math.max(0, Math.min(segDurMs - 40, cur.startMs));
      cur.endMs = Math.max(cur.startMs + 40, Math.min(segDurMs, cur.endMs));
    }
    normUtts = cleaned;
    // If ABAIR /subtitles returned a single utterance whose span is implausibly short for its words,
    // honor the guarded outer speech span from computeSpeechSpanUtcMs.
    if (normUtts.length === 1) {
      const only = normUtts[0];
      const tokens = only.text.split(/\s+/).filter(Boolean);
      const totalSpeak = tokens.reduce((acc, tok) => acc + estimateIrishWordWeight(tok), 0);
      const minPlausible = Math.min(segDurMs, Math.round(totalSpeak * 85));
      const guardedStart = Math.max(0, Math.min(segDurMs - 40, Math.round(speechStartUtcMs - startUtcMs)));
      const guardedEnd = Math.max(guardedStart + 40, Math.min(segDurMs, Math.round(speechEndUtcMs - startUtcMs)));
      if (only.endMs - only.startMs < minPlausible && guardedEnd - guardedStart > only.endMs - only.startMs) {
        only.startMs = guardedStart;
        only.endMs = guardedEnd;
      }
    }
  }

  if (normUtts.length === 0) {
    const cleanText = String(gaText || "").trim();
    if (!cleanText) {
      return {
        ga: "",
        speechStartUtcMs,
        speechEndUtcMs,
        wt: [],
        st: [],
      };
    }
    const sRel = Math.max(0, Math.min(segDurMs - 40, Math.round(speechStartUtcMs - startUtcMs)));
    const eRel = Math.max(sRel + 40, Math.min(segDurMs, Math.round(speechEndUtcMs - startUtcMs)));
    normUtts = [{ text: cleanText, startMs: sRel, endMs: eRel, speaker: "" }];
  }

  const joinedGa = normUtts.map((u) => u.text).join(" ");
  const allPairs = [];
  const rawTurns = [];
  const speakerSlotMap = new Map();
  let lastSpeakerSlot = -1;
  let wordOffset = 0;

  for (const u of normUtts) {
    const tokens = u.text.split(/\s+/).filter(Boolean);
    if (tokens.length === 0) continue;
    let slot = lastSpeakerSlot;
    if (u.speaker) {
      if (!speakerSlotMap.has(u.speaker)) {
        speakerSlotMap.set(u.speaker, speakerSlotMap.size);
      }
      slot = speakerSlotMap.get(u.speaker);
    } else if (slot < 0) {
      slot = 0;
    }
    if (rawTurns.length === 0 || slot !== lastSpeakerSlot) {
      rawTurns.push([wordOffset, slot]);
      lastSpeakerSlot = slot;
    }
    const pairs = alignSingleUtterance(tokens, u.startMs, u.endMs, envObj);
    for (const pair of pairs) allPairs.push(pair);
    wordOffset += tokens.length;
  }

  // Emit visual speaker turns only when >= 2 distinct speakers alternate inside the segment
  const st = speakerSlotMap.size >= 2 && rawTurns.length >= 2 ? rawTurns : [];

  if (allPairs.length === 0) {
    return {
      ga: joinedGa,
      speechStartUtcMs,
      speechEndUtcMs,
      wt: [],
      st: [],
    };
  }

  // Strictly monotonic integer ms clamping within [0, segDurMs]
  const wt = new Array(allPairs.length * 2);
  let prevEnd = 0;
  for (let i = 0; i < allPairs.length; i++) {
    let s = Math.round(allPairs[i][0]);
    let e = Math.round(allPairs[i][1]);
    s = Math.max(prevEnd, Math.min(segDurMs, s));
    e = Math.max(s + 30, Math.min(segDurMs, e));
    if (e > segDurMs) e = segDurMs;
    if (s > e) s = e;
    wt[i * 2] = s;
    wt[i * 2 + 1] = e;
    prevEnd = e;
  }

  const refinedStartUtcMs = Math.max(startUtcMs, Math.min(endUtcMs, startUtcMs + wt[0]));
  const refinedEndUtcMs = Math.max(refinedStartUtcMs, Math.min(endUtcMs, startUtcMs + wt[wt.length - 1]));

  return {
    ga: joinedGa,
    speechStartUtcMs: refinedStartUtcMs,
    speechEndUtcMs: refinedEndUtcMs,
    wt,
    st,
  };
}
