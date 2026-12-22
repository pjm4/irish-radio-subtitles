import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const MODELS_DIR = path.join(__dirname, "models");
const MODEL_PATH = path.join(MODELS_DIR, "yamnet.onnx");
const CLASS_MAP_PATH = path.join(MODELS_DIR, "yamnet_class_map.csv");

// Expected SHA-256 digests verified before writing or loading into native ONNX Runtime
const EXPECTED_MODEL_SHA256 = "1510041dce24a2e9e84ec546807ac408ae496da6d1ed41bc3ccba649623f8e19";
const EXPECTED_CLASS_MAP_SHA256 = "cdf24d193e196d9e95912a2667051ae203e92a2ba09449218ccb40ef787c6df2";

const MODEL_URLS = [
  "https://huggingface.co/andrelgomes/yamnet-onnx/resolve/main/yamnet.onnx",
  "https://huggingface.co/audiomagic/yamnet-onnx/resolve/main/yamnet.onnx",
];

const CLASS_MAP_URLS = [
  "https://raw.githubusercontent.com/tensorflow/models/master/research/audioset/yamnet/yamnet_class_map.csv",
  "https://huggingface.co/andrelgomes/yamnet-onnx/resolve/main/yamnet_class_map.csv",
  "https://huggingface.co/audiomagic/yamnet-onnx/resolve/main/yamnet_class_map.csv",
];

function sha256Hex(buf) {
  return crypto.createHash("sha256").update(buf).digest("hex").toLowerCase();
}

function fileMatchesSha256(filePath, expectedHash) {
  if (!fs.existsSync(filePath)) return false;
  try {
    return sha256Hex(fs.readFileSync(filePath)) === expectedHash;
  } catch {
    return false;
  }
}

async function downloadFirst(urls, outPath, minBytes, expectedSha256) {
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  let lastErr = null;
  for (const url of urls) {
    try {
      console.log(`Downloading ${url}...`);
      const res = await fetch(url, {
        redirect: "follow",
        headers: { "User-Agent": "CloisGaeilgeYamnetSetup/1.0" },
        signal: AbortSignal.timeout(60000),
      });
      if (!res.ok) {
        lastErr = new Error(`HTTP ${res.status} from ${url}`);
        continue;
      }
      const buf = Buffer.from(await res.arrayBuffer());
      if (buf.length < minBytes) {
        lastErr = new Error(`Too small (${buf.length} bytes) from ${url}`);
        continue;
      }
      const actualHash = sha256Hex(buf);
      if (expectedSha256 && actualHash !== expectedSha256) {
        lastErr = new Error(
          `SHA-256 mismatch from ${url} (expected ${expectedSha256}, got ${actualHash})`
        );
        console.warn(lastErr.message);
        continue;
      }
      const tmp = `${outPath}.tmp.${process.pid}`;
      fs.writeFileSync(tmp, buf);
      fs.renameSync(tmp, outPath);
      console.log(
        `Saved ${path.basename(outPath)} (${(buf.length / (1024 * 1024)).toFixed(2)} MB, sha256=${actualHash.slice(0, 12)}...)`
      );
      return;
    } catch (err) {
      lastErr = err;
    }
  }
  throw lastErr || new Error(`Failed to download verified ${path.basename(outPath)}`);
}

async function main() {
  if (!fileMatchesSha256(MODEL_PATH, EXPECTED_MODEL_SHA256)) {
    await downloadFirst(MODEL_URLS, MODEL_PATH, 1_000_000, EXPECTED_MODEL_SHA256);
  } else {
    console.log(`Model verified OK: ${MODEL_PATH}`);
  }
  if (!fileMatchesSha256(CLASS_MAP_PATH, EXPECTED_CLASS_MAP_SHA256)) {
    await downloadFirst(CLASS_MAP_URLS, CLASS_MAP_PATH, 5_000, EXPECTED_CLASS_MAP_SHA256);
  } else {
    console.log(`Class map verified OK: ${CLASS_MAP_PATH}`);
  }

  const ort = await import("onnxruntime-node");
  const session = await ort.InferenceSession.create(MODEL_PATH, {
    executionProviders: ["cpu"],
    intraOpNumThreads: 1,
    interOpNumThreads: 1,
  });
  console.log("Inputs:", session.inputNames, session.inputMetadata);
  console.log("Outputs:", session.outputNames, session.outputMetadata);
  const mem = process.memoryUsage();
  console.log(
    `Loaded YAMNet OK | RSS=${(mem.rss / 1048576).toFixed(1)} MB | HeapUsed=${(mem.heapUsed / 1048576).toFixed(1)} MB`
  );
  await session.release();
}

main().catch((err) => {
  console.error(err?.message || err);
  process.exit(1);
});
