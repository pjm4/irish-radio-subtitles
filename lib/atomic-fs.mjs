import fs from "node:fs";
import path from "node:path";

function makeTempPath(filePath) {
  return `${filePath}.tmp.${process.pid}.${Date.now()}.${Math.random().toString(36).slice(2, 7)}`;
}

function cleanupTempFile(tmpPath) {
  try {
    if (fs.existsSync(tmpPath)) fs.unlinkSync(tmpPath);
  } catch {}
}

export function writeFileAtomicSync(filePath, data, encoding = undefined) {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  const tmpPath = makeTempPath(filePath);
  try {
    if (encoding) {
      fs.writeFileSync(tmpPath, data, encoding);
    } else {
      fs.writeFileSync(tmpPath, data);
    }
    fs.renameSync(tmpPath, filePath);
  } catch (err) {
    cleanupTempFile(tmpPath);
    throw err;
  }
}

export async function renameWithRetry(src, dst, maxAttempts = 5) {
  for (let attempt = 1; attempt <= maxAttempts; attempt++) {
    try {
      await fs.promises.rename(src, dst);
      return;
    } catch (err) {
      const retryable = err?.code === "EPERM" || err?.code === "EBUSY" || err?.code === "EACCES";
      if (!retryable || attempt === maxAttempts) throw err;
      await new Promise((r) => setTimeout(r, 40 * attempt));
    }
  }
}

export async function writeFileAtomicAsync(filePath, data, encoding = "utf8") {
  fs.mkdirSync(path.dirname(filePath), { recursive: true });
  const tmpPath = makeTempPath(filePath);
  try {
    await fs.promises.writeFile(tmpPath, data, encoding);
    await renameWithRetry(tmpPath, filePath);
  } catch (err) {
    cleanupTempFile(tmpPath);
    throw err;
  }
}
