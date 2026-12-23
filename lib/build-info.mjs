import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

export function formatBuildTimestampUtc(date) {
  const d = date instanceof Date && Number.isFinite(date.getTime()) ? date : new Date();
  const pad = (n) => String(n).padStart(2, "0");
  return (
    `${d.getUTCFullYear()}${pad(d.getUTCMonth() + 1)}${pad(d.getUTCDate())}.` +
    `${pad(d.getUTCHours())}${pad(d.getUTCMinutes())}Z`
  );
}

export function parseBuildTimestamp(raw) {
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

export function readEnvOrFileBuildDate(rootDir, allowFileFallback) {
  const fromEnv = parseBuildTimestamp(process.env.BUILD_TIME);
  if (fromEnv) return fromEnv;
  if (!allowFileFallback) return null;
  try {
    return parseBuildTimestamp(fs.readFileSync(path.join(rootDir, ".build-time"), "utf8"));
  } catch {
    return null;
  }
}

export function computeBuildInfo({
  rootDir,
  filePath,
  dirtyScopePath = "",
  scopeToFileCommit = false,
}) {
  const startedAtMs = Date.now();
  const relPath = path.relative(rootDir, filePath).replace(/\\/g, "/");
  const dirtyTarget = dirtyScopePath || relPath;
  let gitSha = "";
  let commitDate = null;
  let isDirty = false;
  try {
    const logArgs = scopeToFileCommit
      ? ["log", "-1", "--format=%h %ct", "--", relPath]
      : ["log", "-1", "--format=%h %ct"];
    let logOut = execFileSync("git", logArgs, {
      cwd: rootDir,
      encoding: "utf8",
      timeout: 2000,
      stdio: ["ignore", "pipe", "ignore"],
    }).trim();
    if (!logOut && scopeToFileCommit) {
      logOut = execFileSync("git", ["log", "-1", "--format=%h %ct"], {
        cwd: rootDir,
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
    const dirtyOut = execFileSync("git", ["status", "--porcelain", "--", dirtyTarget], {
      cwd: rootDir,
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

  const explicitBuildDate = readEnvOrFileBuildDate(rootDir, !commitDate);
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
