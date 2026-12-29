#!/usr/bin/env node
/**
 * Zero-dependency Google Play Android Developer API v3 release CLI.
 *
 * Uses Node.js built-in crypto (RS256 service-account JWT) and fetch.
 * Keep the Google Cloud service-account JSON key outside the repository
 * and point to it via --key, CLOIS_PLAY_SERVICE_ACCOUNT_KEY,
 * GOOGLE_APPLICATION_CREDENTIALS, or android/local.properties.
 */

import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __filename = fileURLToPath(import.meta.url);
const __dirname = path.dirname(__filename);
const ANDROID_DIR = path.resolve(__dirname, "..");

const DEFAULT_PACKAGE_NAME = "eu.cloisfeicgaeilge";
const DEFAULT_TOKEN_URI = "https://oauth2.googleapis.com/token";
const ANDROID_PUBLISHER_SCOPE = "https://www.googleapis.com/auth/androidpublisher";
const API_ORIGIN = "https://androidpublisher.googleapis.com";
const DEFAULT_AAB_PATH = path.join(ANDROID_DIR, "app", "build", "outputs", "bundle", "release", "app-release.aab");
const LOCAL_PROPERTIES_PATH = path.join(ANDROID_DIR, "local.properties");

const VALID_RELEASE_STATUSES = new Set(["completed", "draft", "inProgress", "halted"]);
const MAX_RELEASE_NOTE_CHARS = 500;
const MAX_LISTING_TITLE_CHARS = 30;
const MAX_LISTING_SHORT_DESC_CHARS = 80;
const MAX_LISTING_FULL_DESC_CHARS = 4000;
const API_TIMEOUT_MS = 30_000;
const UPLOAD_TIMEOUT_MS = 300_000;

/**
 * Parses a Java .properties file (such as android/local.properties), handling
 * standard backslash escapes (e.g., `C\:\\keys\\play.json`).
 */
export function parsePropertiesFile(text) {
  const result = {};
  if (typeof text !== "string" || text.length === 0) return result;
  const lines = text.split(/\r?\n/);
  for (const rawLine of lines) {
    const trimmed = rawLine.trim();
    if (!trimmed || trimmed.startsWith("#") || trimmed.startsWith("!")) continue;
    let sepIdx = -1;
    for (let i = 0; i < trimmed.length; i++) {
      const ch = trimmed[i];
      if (ch === "\\") {
        i++;
        continue;
      }
      if (ch === "=" || ch === ":") {
        sepIdx = i;
        break;
      }
    }
    if (sepIdx <= 0) continue;
    const key = unescapePropertyText(trimmed.slice(0, sepIdx).trim());
    const value = unescapePropertyText(trimmed.slice(sepIdx + 1).trim());
    if (key) result[key] = value;
  }
  return result;
}

function unescapePropertyText(str) {
  let out = "";
  for (let i = 0; i < str.length; i++) {
    if (str[i] === "\\" && i + 1 < str.length) {
      const next = str[++i];
      if (next === "n") out += "\n";
      else if (next === "r") out += "\r";
      else if (next === "t") out += "\t";
      else if (next === "u" && i + 4 < str.length) {
        const hex = str.slice(i + 1, i + 5);
        if (/^[0-9a-fA-F]{4}$/.test(hex)) {
          out += String.fromCharCode(parseInt(hex, 16));
          i += 4;
        } else {
          out += next;
        }
      } else {
        out += next;
      }
    } else {
      out += str[i];
    }
  }
  return out;
}

function readLocalProperties(filePath = LOCAL_PROPERTIES_PATH) {
  try {
    if (!fs.existsSync(filePath)) return {};
    return parsePropertiesFile(fs.readFileSync(filePath, "utf8"));
  } catch {
    return {};
  }
}

export function resolveConfig(cliOpts = {}, env = process.env, localProps = null) {
  const props = localProps ?? readLocalProperties();
  const keyPath = (
    cliOpts.key ||
    env.CLOIS_PLAY_SERVICE_ACCOUNT_KEY ||
    env.GOOGLE_APPLICATION_CREDENTIALS ||
    props.CLOIS_PLAY_SERVICE_ACCOUNT_KEY ||
    ""
  ).trim();
  const packageName = (
    cliOpts.package ||
    env.CLOIS_PLAY_PACKAGE ||
    props.CLOIS_PLAY_PACKAGE ||
    DEFAULT_PACKAGE_NAME
  ).trim();
  const aabPath = (cliOpts.aab || DEFAULT_AAB_PATH).trim();
  return { keyPath, packageName, aabPath };
}

export function loadServiceAccountKey(keyPath) {
  if (!keyPath) {
    throw new Error(
      "Missing Play service account JSON key path. Pass --key <path>, set CLOIS_PLAY_SERVICE_ACCOUNT_KEY (or GOOGLE_APPLICATION_CREDENTIALS), or add CLOIS_PLAY_SERVICE_ACCOUNT_KEY to android/local.properties."
    );
  }
  const resolved = path.resolve(keyPath);
  if (!fs.existsSync(resolved)) {
    throw new Error(`Service account JSON key not found: ${resolved}`);
  }
  let parsed;
  try {
    parsed = JSON.parse(fs.readFileSync(resolved, "utf8"));
  } catch (err) {
    throw new Error(`Failed to parse service account JSON key (${resolved}): ${err.message}`);
  }
  if (typeof parsed.client_email !== "string" || !parsed.client_email.includes("@")) {
    throw new Error(`Invalid service account key (${resolved}): missing client_email`);
  }
  if (typeof parsed.private_key !== "string" || !parsed.private_key.includes("PRIVATE KEY")) {
    throw new Error(`Invalid service account key (${resolved}): missing private_key`);
  }
  const tokenUri = typeof parsed.token_uri === "string" && parsed.token_uri.trim()
    ? parsed.token_uri.trim()
    : DEFAULT_TOKEN_URI;
  if (!tokenUri.startsWith("https://")) {
    throw new Error(`Invalid service account token_uri: must use https://`);
  }
  return {
    clientEmail: parsed.client_email.trim(),
    privateKey: parsed.private_key,
    tokenUri,
    projectId: typeof parsed.project_id === "string" ? parsed.project_id.trim() : "",
  };
}

export function createServiceAccountJwt(serviceAccount, nowSec = Math.floor(Date.now() / 1000)) {
  const header = Buffer.from(JSON.stringify({ alg: "RS256", typ: "JWT" })).toString("base64url");
  const payload = Buffer.from(
    JSON.stringify({
      iss: serviceAccount.clientEmail,
      scope: ANDROID_PUBLISHER_SCOPE,
      aud: serviceAccount.tokenUri,
      iat: nowSec,
      exp: nowSec + 3600,
    })
  ).toString("base64url");
  const signingInput = `${header}.${payload}`;
  const signer = crypto.createSign("RSA-SHA256");
  signer.update(signingInput);
  signer.end();
  const signature = signer.sign(serviceAccount.privateKey, "base64url");
  return `${signingInput}.${signature}`;
}

export async function fetchAccessToken(serviceAccount, fetchImpl = fetch) {
  const assertion = createServiceAccountJwt(serviceAccount);
  const body = new URLSearchParams({
    grant_type: "urn:ietf:params:oauth:grant-type:jwt-bearer",
    assertion,
  });
  const res = await fetchImpl(serviceAccount.tokenUri, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: body.toString(),
    signal: AbortSignal.timeout(API_TIMEOUT_MS),
  });
  const text = await res.text();
  let json = null;
  try {
    json = text ? JSON.parse(text) : null;
  } catch {
    json = null;
  }
  if (!res.ok || !json?.access_token) {
    const detail = json?.error_description || json?.error || text.slice(0, 300) || `HTTP ${res.status}`;
    throw new Error(`Google OAuth token exchange failed (${res.status}): ${detail}`);
  }
  return json.access_token;
}

export function parseReleaseNoteEntries(noteSpecs = [], noteFileSpecs = [], fallbackNotes = "", fallbackLocale = "en-GB") {
  const byLocale = new Map();
  const addEntry = (rawLocale, rawText) => {
    const language = String(rawLocale || "").trim();
    const text = String(rawText || "").replace(/\r\n/g, "\n").trim();
    if (!language) {
      throw new Error("Release note locale cannot be empty (expected format: <locale>=<text>, e.g. en-GB=...).");
    }
    if (!text) return;
    if (text.length > MAX_RELEASE_NOTE_CHARS) {
      throw new Error(
        `Release notes for ${language} exceed Google Play's ${MAX_RELEASE_NOTE_CHARS}-character limit (${text.length} chars).`
      );
    }
    byLocale.set(language, text);
  };

  if (fallbackNotes) {
    addEntry(fallbackLocale || "en-GB", fallbackNotes);
  }
  for (const spec of noteSpecs) {
    const eqIdx = spec.indexOf("=");
    if (eqIdx <= 0) {
      throw new Error(`Invalid --note value "${spec}". Expected <locale>=<text> (e.g. en-GB=Bug fixes).`);
    }
    addEntry(spec.slice(0, eqIdx), spec.slice(eqIdx + 1));
  }
  for (const spec of noteFileSpecs) {
    const eqIdx = spec.indexOf("=");
    if (eqIdx <= 0) {
      throw new Error(`Invalid --notes-file value "${spec}". Expected <locale>=<path>.`);
    }
    const locale = spec.slice(0, eqIdx).trim();
    const filePath = path.resolve(spec.slice(eqIdx + 1).trim());
    if (!fs.existsSync(filePath)) {
      throw new Error(`Release notes file not found for ${locale}: ${filePath}`);
    }
    addEntry(locale, fs.readFileSync(filePath, "utf8"));
  }

  return Array.from(byLocale.entries()).map(([language, text]) => ({ language, text }));
}

export function buildTrackReleasePayload({
  versionCodes,
  status,
  rollout,
  releaseName,
  releaseNotes,
}) {
  if (!Array.isArray(versionCodes) || versionCodes.length === 0) {
    throw new Error("At least one versionCode is required for a track release.");
  }
  const normalizedVersionCodes = versionCodes.map((vc) => {
    const num = Number(vc);
    if (!Number.isInteger(num) || num <= 0) {
      throw new Error(`Invalid versionCode: ${vc}`);
    }
    return String(num);
  });

  let effectiveStatus = status;
  let userFraction;
  if (rollout !== undefined && rollout !== null && rollout !== "") {
    const fraction = Number(rollout);
    if (!Number.isFinite(fraction) || fraction <= 0 || fraction >= 1) {
      throw new Error(`Invalid --rollout "${rollout}". Must be strictly between 0 and 1 (e.g. 0.1 or 0.5).`);
    }
    userFraction = fraction;
    if (!effectiveStatus) effectiveStatus = "inProgress";
  }
  if (!effectiveStatus) effectiveStatus = "completed";
  if (!VALID_RELEASE_STATUSES.has(effectiveStatus)) {
    throw new Error(
      `Invalid --status "${effectiveStatus}". Expected one of: ${Array.from(VALID_RELEASE_STATUSES).join(", ")}.`
    );
  }
  if (effectiveStatus === "inProgress" && userFraction === undefined) {
    throw new Error(`Status "inProgress" requires --rollout <fraction> (e.g. --rollout 0.1).`);
  }
  if (effectiveStatus !== "inProgress" && userFraction !== undefined) {
    throw new Error(`--rollout can only be used with status "inProgress" (got "${effectiveStatus}").`);
  }

  const release = {
    versionCodes: normalizedVersionCodes,
    status: effectiveStatus,
  };
  if (userFraction !== undefined) release.userFraction = userFraction;
  if (releaseName && String(releaseName).trim()) release.name = String(releaseName).trim();
  if (Array.isArray(releaseNotes) && releaseNotes.length > 0) release.releaseNotes = releaseNotes;
  return release;
}

export function validateListingFields({ title, shortDescription, fullDescription }) {
  if (title !== undefined && title.length > MAX_LISTING_TITLE_CHARS) {
    throw new Error(`Listing title exceeds ${MAX_LISTING_TITLE_CHARS} chars (${title.length}).`);
  }
  if (shortDescription !== undefined && shortDescription.length > MAX_LISTING_SHORT_DESC_CHARS) {
    throw new Error(`Listing shortDescription exceeds ${MAX_LISTING_SHORT_DESC_CHARS} chars (${shortDescription.length}).`);
  }
  if (fullDescription !== undefined && fullDescription.length > MAX_LISTING_FULL_DESC_CHARS) {
    throw new Error(`Listing fullDescription exceeds ${MAX_LISTING_FULL_DESC_CHARS} chars (${fullDescription.length}).`);
  }
}

function assertZipFile(filePath, label) {
  const resolved = path.resolve(filePath);
  if (!fs.existsSync(resolved)) {
    throw new Error(`${label} not found: ${resolved}`);
  }
  const stat = fs.statSync(resolved);
  if (!stat.isFile() || stat.size < 4) {
    throw new Error(`${label} is empty or not a regular file: ${resolved}`);
  }
  const fd = fs.openSync(resolved, "r");
  try {
    const magic = Buffer.alloc(4);
    fs.readSync(fd, magic, 0, 4, 0);
    if (magic[0] !== 0x50 || magic[1] !== 0x4b || magic[2] !== 0x03 || magic[3] !== 0x04) {
      throw new Error(`${label} does not look like a valid ZIP/AAB archive: ${resolved}`);
    }
  } finally {
    fs.closeSync(fd);
  }
  return { resolved, sizeBytes: stat.size };
}

export function createPlayApiClient({ packageName, accessToken, fetchImpl = fetch }) {
  const encodedPkg = encodeURIComponent(packageName);
  const apiBase = `${API_ORIGIN}/androidpublisher/v3/applications/${encodedPkg}`;
  const uploadBase = `${API_ORIGIN}/upload/androidpublisher/v3/applications/${encodedPkg}`;

  async function request(url, { method = "GET", headers = {}, body, timeoutMs = API_TIMEOUT_MS } = {}) {
    const res = await fetchImpl(url, {
      method,
      headers: {
        Authorization: `Bearer ${accessToken}`,
        ...headers,
      },
      body,
      signal: AbortSignal.timeout(timeoutMs),
    });
    const text = await res.text();
    let json = null;
    try {
      json = text ? JSON.parse(text) : null;
    } catch {
      json = null;
    }
    if (!res.ok) {
      const apiMsg = json?.error?.message || text.slice(0, 500) || `HTTP ${res.status}`;
      const apiStatus = json?.error?.status ? ` [${json.error.status}]` : "";
      const err = new Error(`Google Play API ${method} failed (${res.status}${apiStatus}): ${apiMsg}`);
      err.statusCode = res.status;
      err.apiError = json?.error || null;
      throw err;
    }
    return json;
  }

  return {
    insertEdit() {
      return request(`${apiBase}/edits`, {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: "{}",
      });
    },
    deleteEdit(editId) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}`, { method: "DELETE" });
    },
    validateEdit(editId) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}:validate`, { method: "POST" });
    },
    commitEdit(editId, { changesNotSentForReview = false } = {}) {
      const query = changesNotSentForReview ? "?changesNotSentForReview=true" : "";
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}:commit${query}`, { method: "POST" });
    },
    listTracks(editId) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/tracks`);
    },
    getTrack(editId, track) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/tracks/${encodeURIComponent(track)}`);
    },
    updateTrack(editId, track, releases) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/tracks/${encodeURIComponent(track)}`, {
        method: "PUT",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({ track, releases }),
      });
    },
    listBundles(editId) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/bundles`);
    },
    uploadBundle(editId, bundleBuffer) {
      return request(`${uploadBase}/edits/${encodeURIComponent(editId)}/bundles?uploadType=media`, {
        method: "POST",
        headers: { "Content-Type": "application/octet-stream" },
        body: bundleBuffer,
        timeoutMs: UPLOAD_TIMEOUT_MS,
      });
    },
    uploadDeobfuscationFile(editId, versionCode, fileType, fileBuffer) {
      const url =
        `${uploadBase}/edits/${encodeURIComponent(editId)}/apks/${encodeURIComponent(String(versionCode))}` +
        `/deobfuscationFiles/${encodeURIComponent(fileType)}?uploadType=media`;
      return request(url, {
        method: "POST",
        headers: { "Content-Type": "application/octet-stream" },
        body: fileBuffer,
        timeoutMs: UPLOAD_TIMEOUT_MS,
      });
    },
    listListings(editId) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/listings`);
    },
    getListing(editId, language) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/listings/${encodeURIComponent(language)}`);
    },
    patchListing(editId, language, payload) {
      return request(`${apiBase}/edits/${encodeURIComponent(editId)}/listings/${encodeURIComponent(language)}`, {
        method: "PATCH",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify(payload),
      });
    },
  };
}

export function parseCliArgs(argv) {
  const positional = [];
  const opts = {
    note: [],
    notesFile: [],
  };
  const valueFlags = new Set([
    "key",
    "package",
    "aab",
    "track",
    "from",
    "to",
    "status",
    "rollout",
    "release-name",
    "notes",
    "locale",
    "note",
    "notes-file",
    "version-code",
    "mapping",
    "symbols",
    "title",
    "short-description",
    "full-description",
    "full-description-file",
  ]);
  const boolFlags = new Set([
    "help",
    "json",
    "no-review",
    "validate-only",
    "draft",
    "confirm-production",
    "no-copy-notes",
  ]);

  for (let i = 0; i < argv.length; i++) {
    const arg = argv[i];
    if (arg === "-h") {
      opts.help = true;
      continue;
    }
    if (!arg.startsWith("--")) {
      positional.push(arg);
      continue;
    }
    const stripped = arg.slice(2);
    const eqIdx = stripped.indexOf("=");
    const flagName = eqIdx >= 0 ? stripped.slice(0, eqIdx) : stripped;
    const inlineVal = eqIdx >= 0 ? stripped.slice(eqIdx + 1) : undefined;

    if (boolFlags.has(flagName)) {
      if (inlineVal !== undefined) {
        opts[toCamel(flagName)] = inlineVal !== "false" && inlineVal !== "0";
      } else {
        opts[toCamel(flagName)] = true;
      }
      continue;
    }
    if (valueFlags.has(flagName)) {
      let val = inlineVal;
      if (val === undefined) {
        if (i + 1 >= argv.length) {
          throw new Error(`Flag --${flagName} requires a value.`);
        }
        val = argv[++i];
      }
      if (flagName === "note") opts.note.push(val);
      else if (flagName === "notes-file") opts.notesFile.push(val);
      else opts[toCamel(flagName)] = val;
      continue;
    }
    throw new Error(`Unknown flag: --${flagName}`);
  }

  return { command: positional[0] || "help", positional: positional.slice(1), opts };
}

function toCamel(kebab) {
  return kebab.replace(/-([a-z])/g, (_, ch) => ch.toUpperCase());
}

function printHelp() {
  console.log(`Google Play Android Developer API v3 CLI (zero-dependency)

Usage:
  node android/scripts/play-release.mjs <command> [options]

Commands:
  status      Inspect active tracks, releases, and uploaded bundles (read-only)
  upload      Upload signed .aab bundle and assign it to a track
  promote     Promote an existing release from one track to another
  listings    Inspect or update Play Store listing text per locale

Common options:
  --key <path>               Path to GCP service account JSON key
                             (or env CLOIS_PLAY_SERVICE_ACCOUNT_KEY /
                             GOOGLE_APPLICATION_CREDENTIALS / android/local.properties)
  --package <id>             Android package name (default: ${DEFAULT_PACKAGE_NAME})
  --json                     Print machine-readable JSON output

Upload options:
  --track <name>             Target track: internal | alpha | beta | production | <custom>
  --aab <path>               Path to signed .aab (default: app/build/outputs/bundle/release/app-release.aab)
  --status <state>           completed (default) | draft | inProgress | halted
  --draft                    Shorthand for --status draft
  --rollout <fraction>       Staged rollout fraction in (0, 1), sets --status inProgress
  --release-name <label>     Play Console release name (e.g. "7 (0.1.6)")
  --notes <text>             Release notes text for --locale (default en-GB)
  --locale <bcp47>           Locale for --notes or listings (default: en-GB)
  --note <locale>=<text>     Repeatable localized release notes (max 500 chars each)
  --notes-file <loc>=<path>  Repeatable localized release notes from UTF-8 text file
  --mapping <path>           Optional ProGuard/R8 mapping.txt upload (normally embedded in AAB)
  --symbols <path>           Optional native debug symbols .zip upload (normally embedded in AAB)
  --no-review                Commit with changesNotSentForReview=true (stage without auto-review)
  --validate-only            Upload/stage and run Play edits:validate, then discard edit
  --confirm-production       Required safety flag for non-validated production releases

Promote options:
  --from <track>             Source track (e.g. internal or alpha)
  --to <track>               Destination track (e.g. alpha, beta, or production)
  --version-code <int>       Specific versionCode (defaults to latest release on --from)
  --no-copy-notes            Do not copy release notes from source track when none specified
  (also accepts --status, --draft, --rollout, --release-name, --notes, --note, --notes-file,
   --no-review, --validate-only, --confirm-production)

Listings options:
  --locale <bcp47>           Locale to inspect or update (omit to list all locales)
  --title <text>             Update app title (max 30 chars)
  --short-description <text> Update short description (max 80 chars)
  --full-description <text>  Update full description (max 4000 chars)
  --full-description-file <p>Read full description from UTF-8 file
  --no-review / --validate-only`);
}

function assertProductionConfirmed(track, opts) {
  if (track === "production" && !opts.validateOnly && !opts.confirmProduction) {
    throw new Error(
      `Refusing to commit directly to the "production" track without --confirm-production (or use --validate-only to dry-run).`
    );
  }
}

async function withEdit(client, { commit = false, validateOnly = false, changesNotSentForReview = false }, fn) {
  const edit = await client.insertEdit();
  const editId = edit?.id;
  if (!editId) {
    throw new Error("Google Play API edits.insert returned no edit ID.");
  }
  let committed = false;
  try {
    const result = await fn(editId);
    if (validateOnly) {
      await client.validateEdit(editId);
      return { editId, validated: true, committed: false, result };
    }
    if (commit) {
      const committedEdit = await client.commitEdit(editId, { changesNotSentForReview });
      committed = true;
      return { editId, validated: true, committed: true, committedEdit, result };
    }
    return { editId, validated: false, committed: false, result };
  } finally {
    if (!committed) {
      try {
        await client.deleteEdit(editId);
      } catch {
        // Best-effort cleanup of uncommitted edit session.
      }
    }
  }
}

async function runStatus(client, packageName, opts) {
  const { result } = await withEdit(client, { commit: false }, async (editId) => {
    const [tracksResp, bundlesResp] = await Promise.all([
      client.listTracks(editId),
      client.listBundles(editId),
    ]);
    return {
      tracks: tracksResp?.tracks || [],
      bundles: bundlesResp?.bundles || [],
    };
  });

  const versionCodes = result.bundles
    .map((b) => Number(b.versionCode))
    .filter((n) => Number.isInteger(n) && n > 0)
    .sort((a, b) => a - b);
  const highestVersionCode = versionCodes.length > 0 ? versionCodes[versionCodes.length - 1] : 0;

  if (opts.json) {
    console.log(
      JSON.stringify(
        {
          packageName,
          highestVersionCode,
          nextVersionCode: highestVersionCode + 1,
          tracks: result.tracks,
          bundles: result.bundles,
        },
        null,
        2
      )
    );
    return;
  }

  console.log(`Package: ${packageName}`);
  console.log(
    `Uploaded bundles: ${versionCodes.length > 0 ? versionCodes.join(", ") : "(none)"}` +
      (highestVersionCode > 0 ? `  |  Highest: ${highestVersionCode}  |  Next: ${highestVersionCode + 1}` : "")
  );
  console.log("");
  console.log("Tracks:");
  if (result.tracks.length === 0) {
    console.log("  (no tracks returned)");
    return;
  }
  for (const t of result.tracks) {
    const releases = t.releases || [];
    if (releases.length === 0) {
      console.log(`  - ${t.track}: (no releases)`);
      continue;
    }
    console.log(`  - ${t.track}:`);
    for (const r of releases) {
      const vcs = (r.versionCodes || []).join(", ") || "none";
      const fraction = r.userFraction !== undefined ? ` (${Math.round(r.userFraction * 100)}%)` : "";
      const name = r.name ? ` "${r.name}"` : "";
      const locales = (r.releaseNotes || []).map((n) => n.language).join(", ");
      const notesTag = locales ? ` [notes: ${locales}]` : "";
      console.log(`      ${r.status}${fraction}${name} — versionCodes: [${vcs}]${notesTag}`);
    }
  }
}

async function runUpload(client, packageName, config, opts) {
  const track = (opts.track || "").trim();
  if (!track) {
    throw new Error("upload requires --track <internal|alpha|beta|production|...>.");
  }
  assertProductionConfirmed(track, opts);

  const { resolved: aabResolved, sizeBytes } = assertZipFile(config.aabPath, "AAB bundle");
  const releaseNotes = parseReleaseNoteEntries(opts.note, opts.notesFile, opts.notes, opts.locale);
  const effectiveStatus = opts.draft ? "draft" : opts.status;

  if (opts.mapping) {
    const mappingPath = path.resolve(opts.mapping);
    if (!fs.existsSync(mappingPath)) throw new Error(`Mapping file not found: ${mappingPath}`);
  }
  if (opts.symbols) {
    assertZipFile(opts.symbols, "Native debug symbols archive");
  }

  const bundleBuffer = fs.readFileSync(aabResolved);
  const mappingBuffer = opts.mapping ? fs.readFileSync(path.resolve(opts.mapping)) : null;
  const symbolsBuffer = opts.symbols ? fs.readFileSync(path.resolve(opts.symbols)) : null;

  const outcome = await withEdit(
    client,
    {
      commit: !opts.validateOnly,
      validateOnly: Boolean(opts.validateOnly),
      changesNotSentForReview: Boolean(opts.noReview),
    },
    async (editId) => {
      const uploaded = await client.uploadBundle(editId, bundleBuffer);
      const versionCode = uploaded?.versionCode;
      if (!versionCode) {
        throw new Error("Google Play API bundles.upload returned no versionCode.");
      }
      if (mappingBuffer) {
        await client.uploadDeobfuscationFile(editId, versionCode, "proguard", mappingBuffer);
      }
      if (symbolsBuffer) {
        await client.uploadDeobfuscationFile(editId, versionCode, "nativeCode", symbolsBuffer);
      }
      const releasePayload = buildTrackReleasePayload({
        versionCodes: [versionCode],
        status: effectiveStatus,
        rollout: opts.rollout,
        releaseName: opts.releaseName,
        releaseNotes,
      });
      const updatedTrack = await client.updateTrack(editId, track, [releasePayload]);
      return {
        aabPath: aabResolved,
        sizeBytes,
        versionCode,
        sha256: uploaded.sha256 || "",
        track: updatedTrack,
      };
    }
  );

  if (opts.json) {
    console.log(JSON.stringify({ packageName, ...outcome }, null, 2));
    return;
  }

  const mode = outcome.committed
    ? opts.noReview
      ? "COMMITTED (changesNotSentForReview=true)"
      : "COMMITTED"
    : "VALIDATED (dry-run; edit discarded)";
  console.log(`${mode}: ${packageName}`);
  console.log(`  Bundle: ${outcome.result.aabPath} (${(sizeBytes / (1024 * 1024)).toFixed(2)} MB)`);
  console.log(`  Version code: ${outcome.result.versionCode}`);
  console.log(`  Track: ${track} (${effectiveStatus || (opts.rollout ? "inProgress" : "completed")})`);
  if (releaseNotes.length > 0) {
    console.log(`  Release notes: ${releaseNotes.map((n) => n.language).join(", ")}`);
  }
}

async function runPromote(client, packageName, opts) {
  const fromTrack = (opts.from || "").trim();
  const toTrack = (opts.to || "").trim();
  if (!fromTrack || !toTrack) {
    throw new Error("promote requires both --from <track> and --to <track>.");
  }
  if (fromTrack === toTrack) {
    throw new Error(`--from and --to tracks must differ (both "${fromTrack}").`);
  }
  assertProductionConfirmed(toTrack, opts);

  const explicitNotes = parseReleaseNoteEntries(opts.note, opts.notesFile, opts.notes, opts.locale);
  const effectiveStatus = opts.draft ? "draft" : opts.status;

  const outcome = await withEdit(
    client,
    {
      commit: !opts.validateOnly,
      validateOnly: Boolean(opts.validateOnly),
      changesNotSentForReview: Boolean(opts.noReview),
    },
    async (editId) => {
      const source = await client.getTrack(editId, fromTrack);
      const sourceReleases = source?.releases || [];
      if (sourceReleases.length === 0) {
        throw new Error(`No releases found on source track "${fromTrack}".`);
      }

      let chosenRelease = null;
      if (opts.versionCode) {
        const targetVc = String(opts.versionCode);
        chosenRelease = sourceReleases.find((r) => (r.versionCodes || []).map(String).includes(targetVc)) || null;
        if (!chosenRelease) {
          throw new Error(`versionCode ${targetVc} not found on source track "${fromTrack}".`);
        }
      } else {
        chosenRelease =
          sourceReleases.find((r) => r.status === "completed") ||
          sourceReleases.find((r) => r.status === "inProgress") ||
          sourceReleases[0];
      }

      const versionCodes = opts.versionCode ? [opts.versionCode] : chosenRelease.versionCodes || [];
      const releaseNotes =
        explicitNotes.length > 0
          ? explicitNotes
          : opts.noCopyNotes
            ? []
            : chosenRelease.releaseNotes || [];
      const releaseName = opts.releaseName || chosenRelease.name || "";

      const releasePayload = buildTrackReleasePayload({
        versionCodes,
        status: effectiveStatus,
        rollout: opts.rollout,
        releaseName,
        releaseNotes,
      });
      const updatedTrack = await client.updateTrack(editId, toTrack, [releasePayload]);
      return {
        fromTrack,
        toTrack,
        versionCodes: releasePayload.versionCodes,
        status: releasePayload.status,
        releaseNotesCount: releaseNotes.length,
        track: updatedTrack,
      };
    }
  );

  if (opts.json) {
    console.log(JSON.stringify({ packageName, ...outcome }, null, 2));
    return;
  }

  const mode = outcome.committed
    ? opts.noReview
      ? "COMMITTED (changesNotSentForReview=true)"
      : "COMMITTED"
    : "VALIDATED (dry-run; edit discarded)";
  console.log(`${mode}: promoted ${packageName} from ${fromTrack} -> ${toTrack}`);
  console.log(`  Version codes: ${outcome.result.versionCodes.join(", ")}`);
  console.log(`  Status: ${outcome.result.status}`);
}

async function runListings(client, packageName, opts) {
  const fullDescFromFile = opts.fullDescriptionFile
    ? fs.readFileSync(path.resolve(opts.fullDescriptionFile), "utf8").replace(/\r\n/g, "\n").trim()
    : undefined;
  const patchPayload = {};
  if (opts.title !== undefined) patchPayload.title = opts.title;
  if (opts.shortDescription !== undefined) patchPayload.shortDescription = opts.shortDescription;
  if (fullDescFromFile !== undefined) patchPayload.fullDescription = fullDescFromFile;
  else if (opts.fullDescription !== undefined) patchPayload.fullDescription = opts.fullDescription;

  const isWrite = Object.keys(patchPayload).length > 0;
  if (!isWrite) {
    const { result } = await withEdit(client, { commit: false }, async (editId) => {
      if (opts.locale) {
        const single = await client.getListing(editId, opts.locale);
        return [single];
      }
      const all = await client.listListings(editId);
      return all?.listings || [];
    });
    if (opts.json) {
      console.log(JSON.stringify({ packageName, listings: result }, null, 2));
      return;
    }
    console.log(`Store listings for ${packageName}:`);
    for (const item of result) {
      console.log(`  [${item.language}] ${item.title || ""}`);
      if (item.shortDescription) console.log(`    Short: ${item.shortDescription}`);
      if (item.fullDescription) console.log(`    Full:  ${item.fullDescription.length} chars`);
    }
    return;
  }

  const locale = (opts.locale || "").trim();
  if (!locale) {
    throw new Error("Updating a store listing requires --locale <bcp47> (e.g. --locale en-GB).");
  }
  validateListingFields(patchPayload);

  const outcome = await withEdit(
    client,
    {
      commit: !opts.validateOnly,
      validateOnly: Boolean(opts.validateOnly),
      changesNotSentForReview: Boolean(opts.noReview),
    },
    async (editId) => {
      const updated = await client.patchListing(editId, locale, { language: locale, ...patchPayload });
      return updated;
    }
  );

  if (opts.json) {
    console.log(JSON.stringify({ packageName, ...outcome }, null, 2));
    return;
  }
  const mode = outcome.committed
    ? opts.noReview
      ? "COMMITTED (changesNotSentForReview=true)"
      : "COMMITTED"
    : "VALIDATED (dry-run; edit discarded)";
  console.log(`${mode}: updated ${locale} listing for ${packageName}`);
}

async function main() {
  const { command, opts } = parseCliArgs(process.argv.slice(2));
  if (opts.help || command === "help") {
    printHelp();
    return;
  }
  if (!["status", "upload", "promote", "listings"].includes(command)) {
    throw new Error(`Unknown command "${command}". Run with --help to see available commands.`);
  }

  const config = resolveConfig(opts);
  const serviceAccount = loadServiceAccountKey(config.keyPath);
  const accessToken = await fetchAccessToken(serviceAccount);
  const client = createPlayApiClient({ packageName: config.packageName, accessToken });

  if (command === "status") await runStatus(client, config.packageName, opts);
  else if (command === "upload") await runUpload(client, config.packageName, config, opts);
  else if (command === "promote") await runPromote(client, config.packageName, opts);
  else if (command === "listings") await runListings(client, config.packageName, opts);
}

const isDirectRun =
  process.argv[1] && path.resolve(process.argv[1]) === path.resolve(__filename);

if (isDirectRun) {
  main().catch((err) => {
    console.error(`Error: ${err.message}`);
    process.exit(1);
  });
}
