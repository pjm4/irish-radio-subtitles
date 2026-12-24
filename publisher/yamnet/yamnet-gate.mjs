import { spawn, spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);

const DEFAULT_MODEL_PATH = path.join(__dirname, "models", "yamnet.onnx");
const DEFAULT_CLASS_MAP_PATH = path.join(__dirname, "models", "yamnet_class_map.csv");

const YAMNET_SAMPLE_RATE = 16000;
const YAMNET_HOP_SEC = 0.48;
const YAMNET_WINDOW_SEC = 0.96;
const MAX_DECODER_STDOUT_BYTES = 4 * 1024 * 1024; // ~60s of 16 kHz mono f32
const MAX_DECODER_STDERR_BYTES = 32 * 1024;

// Google AudioSet / YAMNet 521-class indices
const SPEECH_INDICES = [0, 1, 2, 3, 5]; // Speech, Child speech, Conversation, Narration, Speech synthesizer
const SINGING_INDICES = [24, 25, 26, 27, 28, 29, 30, 31, 32, 249, 250, 261]; // Singing, Choir, Chant, Vocal music, A capella, Song, etc.
const MUSIC_RANGE_START = 132; // Music, Musical instrument, genres, folk/trad, background music, jingles
const MUSIC_RANGE_END = 276;
const SILENCE_INDEX = 494;

let statePromise = null;
let inferChain = Promise.resolve();

function loadClassNames(csvPath) {
  const names = new Array(521).fill("");
  try {
    const raw = fs.readFileSync(csvPath, "utf8");
    const lines = raw.split(/\r?\n/);
    for (let i = 1; i < lines.length; i++) {
      const line = lines[i].trim();
      if (!line) continue;
      const firstComma = line.indexOf(",");
      const secondComma = line.indexOf(",", firstComma + 1);
      if (firstComma < 0 || secondComma < 0) continue;
      const idx = Number(line.slice(0, firstComma));
      let label = line.slice(secondComma + 1).trim();
      if (label.startsWith('"') && label.endsWith('"')) {
        label = label.slice(1, -1);
      }
      if (Number.isInteger(idx) && idx >= 0 && idx < names.length) {
        names[idx] = label;
      }
    }
  } catch {}
  return names;
}

function computeRmsDb(pcm) {
  if (!pcm || pcm.length === 0) return -100;
  let sumSq = 0;
  for (let i = 0; i < pcm.length; i++) {
    const s = pcm[i];
    sumSq += s * s;
  }
  const rms = Math.sqrt(sumSq / pcm.length);
  if (rms <= 1e-7) return -100;
  return 20 * Math.log10(rms);
}

// Compute compact 50ms (20 Hz) quantized log-RMS energy envelope (uint8: 0=-60dBFS, 255=0dBFS)
// encoded as base64 (~268 chars per 10s segment) for encoder-independent audio sync calibration.
export function computeLogRmsEnvelope(pcm, sampleRate = YAMNET_SAMPLE_RATE, hopMs = 50) {
  if (!pcm || pcm.length === 0 || !sampleRate) return "";
  const hopSamples = Math.max(1, Math.round((sampleRate * hopMs) / 1000));
  const numBins = Math.floor(pcm.length / hopSamples);
  if (numBins <= 0) return "";
  const out = new Uint8Array(numBins);
  for (let b = 0; b < numBins; b++) {
    const start = b * hopSamples;
    const end = start + hopSamples;
    let sumSq = 0;
    for (let s = start; s < end; s++) {
      const v = pcm[s];
      sumSq += v * v;
    }
    const rms = Math.sqrt(sumSq / hopSamples);
    const db = rms > 1e-6 ? 20 * Math.log10(rms) : -60;
    const norm = Math.max(0, Math.min(1, (db + 60) / 60));
    out[b] = Math.round(norm * 255);
  }
  return Buffer.from(out.buffer, out.byteOffset, out.byteLength).toString("base64");
}

// Compute high-resolution 25ms (40 Hz) vocal-band (300-3400 Hz) log-RMS envelope in dBFS
// for intra-card pause detection and active-speech word alignment (internal RAM only).
export function computeVocalBandEnvelope(pcm, sampleRate = YAMNET_SAMPLE_RATE, hopMs = 25) {
  if (!pcm || pcm.length === 0 || !sampleRate) return null;
  const hopSamples = Math.max(1, Math.round((sampleRate * hopMs) / 1000));
  const numBins = Math.floor(pcm.length / hopSamples);
  if (numBins < 4) return null;

  // Cascaded 2-stage 1st-order high-pass (300 Hz) + 1st-order low-pass (3400 Hz):
  // attenuates bass/rumble (~-24 dB @ 80 Hz) and cymbal hiss while passing vocal formants cleanly.
  const dt = 1 / sampleRate;
  const rcHp = 1 / (2 * Math.PI * 300);
  const aHp = rcHp / (rcHp + dt);
  const rcLp = 1 / (2 * Math.PI * 3400);
  const aLp = dt / (rcLp + dt);

  let hp1PrevX = 0;
  let hp1PrevY = 0;
  let hp2PrevX = 0;
  let hp2PrevY = 0;
  let lpPrevY = 0;

  const db = new Float32Array(numBins);
  for (let b = 0; b < numBins; b++) {
    const start = b * hopSamples;
    const end = start + hopSamples;
    let sumSq = 0;
    for (let s = start; s < end; s++) {
      const x = pcm[s];
      const hp1 = aHp * (hp1PrevY + x - hp1PrevX);
      hp1PrevX = x;
      hp1PrevY = hp1;
      const hp2 = aHp * (hp2PrevY + hp1 - hp2PrevX);
      hp2PrevX = hp1;
      hp2PrevY = hp2;
      const bp = lpPrevY + aLp * (hp2 - lpPrevY);
      lpPrevY = bp;
      sumSq += bp * bp;
    }
    const rms = Math.sqrt(sumSq / hopSamples);
    const valDb = rms > 1e-6 ? 20 * Math.log10(rms) : -60;
    db[b] = Math.max(-60, Math.min(0, valDb));
  }
  return { hopMs, db };
}

function maxAtIndices(scores, offset, indices) {
  let m = 0;
  for (let i = 0; i < indices.length; i++) {
    const v = scores[offset + indices[i]];
    if (v > m) m = v;
  }
  return m;
}

function maxInRange(scores, offset, startIdx, endIdx) {
  let m = 0;
  for (let idx = startIdx; idx <= endIdx; idx++) {
    const v = scores[offset + idx];
    if (v > m) m = v;
  }
  return m;
}

function round3(n) {
  return Math.round(n * 1000) / 1000;
}

function round1(n) {
  return Math.round(n * 10) / 10;
}

const DEFAULT_SYMPHONIA_BINS = [
  process.env.YAMNET_AAC_DEC_BIN || "",
  "/usr/local/bin/clois-aac-dec",
  path.join(__dirname, "aac-dec", "target", "release", process.platform === "win32" ? "clois-aac-dec.exe" : "clois-aac-dec"),
  "clois-aac-dec",
].filter(Boolean);

function findSymphoniaBinary() {
  for (const bin of DEFAULT_SYMPHONIA_BINS) {
    const res = spawnSync(bin, ["--version"], { stdio: "ignore", timeout: 3000 });
    if (!res.error && res.status === 0) {
      return bin;
    }
  }
  return "";
}

function decodeAacWithSymphonia(binPath, aacBuf, signal = null) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new Error("clois-aac-dec aborted"));
      return;
    }
    const proc = spawn(binPath, [], { stdio: ["pipe", "pipe", "pipe"] });
    const outChunks = [];
    const errChunks = [];
    let outBytes = 0;
    let errBytes = 0;
    let settled = false;
    const cleanup = () => {
      clearTimeout(timer);
      if (signal) signal.removeEventListener("abort", onAbort);
    };
    const fail = (err, kill = false) => {
      if (settled) return;
      settled = true;
      cleanup();
      if (kill) {
        try { proc.kill("SIGKILL"); } catch {}
      }
      reject(err);
    };
    const onAbort = () => fail(new Error("clois-aac-dec aborted"), true);
    if (signal) signal.addEventListener("abort", onAbort, { once: true });
    const timer = setTimeout(() => fail(new Error("clois-aac-dec timed out"), true), 10000);

    proc.stdout.on("data", (chunk) => {
      if (settled) return;
      outBytes += chunk.length;
      if (outBytes > MAX_DECODER_STDOUT_BYTES) {
        fail(new Error(`clois-aac-dec output exceeded ${MAX_DECODER_STDOUT_BYTES} bytes`), true);
        return;
      }
      outChunks.push(chunk);
    });
    proc.stderr.on("data", (chunk) => {
      if (settled || errBytes >= MAX_DECODER_STDERR_BYTES) return;
      const keep = Math.min(chunk.length, MAX_DECODER_STDERR_BYTES - errBytes);
      errChunks.push(keep === chunk.length ? chunk : chunk.subarray(0, keep));
      errBytes += keep;
    });
    proc.on("error", (err) => fail(err));
    proc.on("close", (code) => {
      if (settled) return;
      settled = true;
      cleanup();
      const raw = Buffer.concat(outChunks, outBytes);
      if (code !== 0 || raw.length < 8) {
        const stderr = Buffer.concat(errChunks, errBytes).toString("utf8").trim().slice(0, 200);
        reject(new Error(`clois-aac-dec exited with code ${code}: ${stderr}`));
        return;
      }
      const sampleRate = raw.readUInt32LE(0);
      const channels = raw.readUInt32LE(4);
      const sampleBytes = raw.length - 8;
      const sampleCount = Math.floor(sampleBytes / 4);
      const aligned = raw.subarray(8, 8 + sampleCount * 4);
      const copy = new Uint8Array(sampleCount * 4);
      copy.set(aligned);
      const pcm16k = new Float32Array(copy.buffer);
      resolve({ pcm16k, sampleRate, channels });
    });

    proc.stdin.on("error", () => {});
    proc.stdin.end(aacBuf);
  });
}

function hasFfmpegBinary() {
  const res = spawnSync("ffmpeg", ["-version"], { stdio: "ignore", timeout: 3000 });
  return !res.error && res.status === 0;
}

function decodeAacWithFfmpeg(aacBuf, signal = null) {
  return new Promise((resolve, reject) => {
    if (signal?.aborted) {
      reject(new Error("ffmpeg decode aborted"));
      return;
    }
    const proc = spawn(
      "ffmpeg",
      ["-hide_banner", "-loglevel", "error", "-f", "aac", "-i", "pipe:0", "-f", "f32le", "-ar", String(YAMNET_SAMPLE_RATE), "-ac", "1", "pipe:1"],
      { stdio: ["pipe", "pipe", "pipe"] }
    );
    const outChunks = [];
    const errChunks = [];
    let outBytes = 0;
    let errBytes = 0;
    let settled = false;
    const cleanup = () => {
      clearTimeout(timer);
      if (signal) signal.removeEventListener("abort", onAbort);
    };
    const fail = (err, kill = false) => {
      if (settled) return;
      settled = true;
      cleanup();
      if (kill) {
        try { proc.kill("SIGKILL"); } catch {}
      }
      reject(err);
    };
    const onAbort = () => fail(new Error("ffmpeg decode aborted"), true);
    if (signal) signal.addEventListener("abort", onAbort, { once: true });
    const timer = setTimeout(() => fail(new Error("ffmpeg decode timed out"), true), 10000);

    proc.stdout.on("data", (chunk) => {
      if (settled) return;
      outBytes += chunk.length;
      if (outBytes > MAX_DECODER_STDOUT_BYTES) {
        fail(new Error(`ffmpeg output exceeded ${MAX_DECODER_STDOUT_BYTES} bytes`), true);
        return;
      }
      outChunks.push(chunk);
    });
    proc.stderr.on("data", (chunk) => {
      if (settled || errBytes >= MAX_DECODER_STDERR_BYTES) return;
      const keep = Math.min(chunk.length, MAX_DECODER_STDERR_BYTES - errBytes);
      errChunks.push(keep === chunk.length ? chunk : chunk.subarray(0, keep));
      errBytes += keep;
    });
    proc.on("error", (err) => fail(err));
    proc.on("close", (code) => {
      if (settled) return;
      settled = true;
      cleanup();
      const raw = Buffer.concat(outChunks, outBytes);
      if (code !== 0 || raw.length < 4) {
        const stderr = Buffer.concat(errChunks, errBytes).toString("utf8").trim().slice(0, 200);
        reject(new Error(`ffmpeg exited with code ${code}: ${stderr}`));
        return;
      }
      const sampleCount = Math.floor(raw.length / 4);
      const copy = new Uint8Array(sampleCount * 4);
      copy.set(raw.subarray(0, sampleCount * 4));
      resolve({ pcm16k: new Float32Array(copy.buffer), sampleRate: YAMNET_SAMPLE_RATE, channels: 1 });
    });

    proc.stdin.on("error", () => {});
    proc.stdin.end(aacBuf);
  });
}

export async function initYamnet({
  modelPath = process.env.YAMNET_MODEL_PATH || DEFAULT_MODEL_PATH,
  classMapPath = DEFAULT_CLASS_MAP_PATH,
} = {}) {
  if (statePromise) return statePromise;
  statePromise = (async () => {
    if (!fs.existsSync(modelPath)) {
      throw new Error(`YAMNet model missing at ${modelPath} (run: node publisher/yamnet/download-model.mjs)`);
    }
    const pref = String(process.env.YAMNET_AAC_DECODER || "auto").toLowerCase();
    let decoderKind = "";
    let decodeToMono16k = null;
    const symphoniaBin = pref === "symphonia" || pref === "auto" ? findSymphoniaBinary() : "";

    if (symphoniaBin) {
      decoderKind = "symphonia";
      decodeToMono16k = (aacBuf, signal = null) => decodeAacWithSymphonia(symphoniaBin, aacBuf, signal);
    } else if (pref === "ffmpeg" || (pref === "auto" && hasFfmpegBinary())) {
      decoderKind = "ffmpeg";
      decodeToMono16k = (aacBuf, signal = null) => decodeAacWithFfmpeg(aacBuf, signal);
    } else {
      throw new Error(
        "No AAC decoder found. Build clois-aac-dec (cargo build --release --manifest-path publisher/yamnet/aac-dec/Cargo.toml) or install ffmpeg."
      );
    }

    const ort = await import("onnxruntime-node");
    const session = await ort.InferenceSession.create(modelPath, {
      executionProviders: ["cpu"],
      executionMode: "sequential",
      graphOptimizationLevel: "all",
      intraOpNumThreads: 1,
      interOpNumThreads: 1,
      enableCpuMemArena: false,
      enableMemPattern: false,
    });
    const inputName = session.inputNames[0] || "waveform";
    const outputName = session.outputNames[0] || "output_0";
    const classNames = loadClassNames(classMapPath);
    return { decoderKind, decodeToMono16k, ort, session, inputName, outputName, classNames };
  })();
  try {
    return await statePromise;
  } catch (err) {
    statePromise = null;
    throw err;
  }
}

export async function closeYamnet() {
  if (!statePromise) return;
  const p = statePromise;
  statePromise = null;
  try {
    const st = await p;
    await st.session.release();
  } catch {}
}

export function scoreYamnetFrames(
  scoresData,
  numFrames,
  classNames,
  rmsDb,
  durationSec,
  { includeTopClasses = true } = {}
) {
  const numClasses = 521;
  const meanByClass = includeTopClasses ? new Float64Array(numClasses) : null;

  let sumSpeech = 0;
  let maxSpeech = 0;
  let sumMusic = 0;
  let maxMusic = 0;
  let sumSinging = 0;
  let maxSinging = 0;
  let sumSilence = 0;

  let cleanSpeechFrames = 0;
  let firstSpeechFrame = -1;
  let lastSpeechFrame = -1;

  for (let f = 0; f < numFrames; f++) {
    const off = f * numClasses;
    const speech = maxAtIndices(scoresData, off, SPEECH_INDICES);
    const singing = maxAtIndices(scoresData, off, SINGING_INDICES);
    const music = maxInRange(scoresData, off, MUSIC_RANGE_START, MUSIC_RANGE_END);
    const silence = scoresData[off + SILENCE_INDEX] || 0;

    sumSpeech += speech;
    if (speech > maxSpeech) maxSpeech = speech;
    sumMusic += music;
    if (music > maxMusic) maxMusic = music;
    sumSinging += singing;
    if (singing > maxSinging) maxSinging = singing;
    sumSilence += silence;

    if (speech >= 0.45 && singing < 0.25 && speech > music) {
      cleanSpeechFrames++;
    }
    if (speech >= 0.30 && singing < 0.30) {
      if (firstSpeechFrame === -1) firstSpeechFrame = f;
      lastSpeechFrame = f;
    }

    if (meanByClass) {
      for (let c = 0; c < numClasses; c++) {
        meanByClass[c] += scoresData[off + c];
      }
    }
  }

  const denom = Math.max(1, numFrames);
  const meanSpeech = sumSpeech / denom;
  const meanMusic = sumMusic / denom;
  const meanSinging = sumSinging / denom;
  const meanSilence = sumSilence / denom;

  // Top 3 classes across clip for shadow-mode debugging
  const top = [];
  if (meanByClass) {
    for (let c = 0; c < numClasses; c++) {
      const avg = meanByClass[c] / denom;
      if (top.length < 3 || avg > top[top.length - 1].score) {
        top.push({ index: c, name: classNames[c] || `#${c}`, score: round3(avg) });
        top.sort((a, b) => b.score - a.score);
        if (top.length > 3) top.pop();
      }
    }
  }

  const dur = Math.max(1, Number(durationSec) || numFrames * YAMNET_HOP_SEC);
  let speechStartSec = 0;
  let speechEndSec = dur;
  if (firstSpeechFrame >= 0 && lastSpeechFrame >= firstSpeechFrame) {
    speechStartSec = Math.max(0, firstSpeechFrame * YAMNET_HOP_SEC);
    speechEndSec = Math.min(dur, lastSpeechFrame * YAMNET_HOP_SEC + YAMNET_WINDOW_SEC);
    if (speechStartSec < 0.8) speechStartSec = 0;
    if (speechEndSec > dur - 0.8) speechEndSec = dur;
    speechStartSec = round1(speechStartSec);
    speechEndSec = round1(speechEndSec);
  }

  let decision = "borderline";
  let reason = "mid_speech_score";
  let hasSpokenIrish = null;
  let category = null;

  if (rmsDb < -48 || (maxSpeech < 0.12 && meanSilence >= 0.6)) {
    decision = "music";
    reason = "clear_silence";
    hasSpokenIrish = false;
    category = "silence";
  } else if (
    maxSpeech < 0.18 ||
    (maxSpeech < 0.30 && cleanSpeechFrames === 0 && (meanMusic >= 0.50 || meanSinging >= 0.35)) ||
    (meanSinging >= 0.18 && maxSinging >= 0.75 && meanSpeech < 0.60)
  ) {
    decision = "music";
    reason = meanSinging >= 0.18 ? "clear_singing" : "clear_music";
    hasSpokenIrish = false;
    category = "music";
  } else if (
    cleanSpeechFrames >= 2 &&
    meanSpeech >= 0.55 &&
    maxSinging < 0.25 &&
    meanMusic < 0.20
  ) {
    decision = "speech";
    reason = "clear_speech";
    hasSpokenIrish = true;
    category = "spoken_irish";
  } else {
    decision = "borderline";
    if (maxSinging >= 0.25 && maxSpeech >= 0.20) {
      reason = "singing_ambiguity";
    } else if (meanMusic >= 0.20 && maxSpeech >= 0.25) {
      reason = "mixed_speech_music";
    } else if (cleanSpeechFrames > 0 && meanSpeech < 0.55) {
      reason = "partial_or_fade_speech";
    } else {
      reason = "mid_speech_score";
    }
  }

  return {
    decision,
    reason,
    hasSpokenIrish,
    category,
    speechStartSec: decision === "speech" ? speechStartSec : null,
    speechEndSec: decision === "speech" ? speechEndSec : null,
    metrics: {
      frames: numFrames,
      rmsDb: round1(rmsDb),
      meanSpeech: round3(meanSpeech),
      maxSpeech: round3(maxSpeech),
      meanMusic: round3(meanMusic),
      maxMusic: round3(maxMusic),
      meanSinging: round3(meanSinging),
      maxSinging: round3(maxSinging),
      cleanSpeechFrames,
    },
    topClasses: top,
  };
}

export async function classifyAacWithYamnet(
  aacBuf,
  durationSec = 10,
  { includeTopClasses = true, signal = null } = {}
) {
  const st = await initYamnet();
  const t0 = performance.now();
  const { pcm16k, sampleRate, channels } = await st.decodeToMono16k(aacBuf, signal);
  const decodeMs = Math.round(performance.now() - t0);

  if (pcm16k.length < YAMNET_SAMPLE_RATE * 0.5) {
    return {
      decision: "borderline",
      reason: "decode_too_short",
      hasSpokenIrish: null,
      category: null,
      speechStartSec: null,
      speechEndSec: null,
      decoder: st.decoderKind,
      decodeMs,
      inferMs: 0,
      totalMs: decodeMs,
      metrics: { frames: 0, rmsDb: -100 },
      topClasses: [],
      rssMb: round1(process.memoryUsage().rss / 1048576),
    };
  }

  const rmsDb = computeRmsDb(pcm16k);
  const env = computeLogRmsEnvelope(pcm16k, YAMNET_SAMPLE_RATE, 50);
  const vocalEnv = computeVocalBandEnvelope(pcm16k, YAMNET_SAMPLE_RATE, 25);
  const actualDurSec = Number(durationSec) || pcm16k.length / YAMNET_SAMPLE_RATE;

  // Serialize ONNX inference so concurrent publisher batches never multiply native RAM arenas
  const inferPromise = inferChain.then(async () => {
    if (signal?.aborted) {
      throw new Error("YAMNet inference aborted");
    }
    const tInfer = performance.now();
    let inputTensor = null;
    let scoresTensor = null;
    try {
      inputTensor = new st.ort.Tensor("float32", pcm16k, [pcm16k.length]);
      const outputs = await st.session.run({ [st.inputName]: inputTensor }, [st.outputName]);
      scoresTensor = outputs[st.outputName];
      const numFrames = scoresTensor.dims[0] || 0;
      const scoresData = scoresTensor.data;
      const result = scoreYamnetFrames(scoresData, numFrames, st.classNames, rmsDb, actualDurSec, {
        includeTopClasses,
      });
      const inferMs = Math.round(performance.now() - tInfer);
      return {
        ...result,
        env,
        vocalEnv,
        decoder: st.decoderKind,
        decodeMs,
        inferMs,
        totalMs: decodeMs + inferMs,
        sampleRate,
        channels,
        rssMb: round1(process.memoryUsage().rss / 1048576),
      };
    } finally {
      if (scoresTensor && typeof scoresTensor.dispose === "function") scoresTensor.dispose();
      if (inputTensor && typeof inputTensor.dispose === "function") inputTensor.dispose();
    }
  });
  inferChain = inferPromise.catch(() => {});
  return inferPromise;
}
