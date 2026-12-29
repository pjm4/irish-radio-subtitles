# HLS-to-R2 Subtitle Publisher (Raspberry Pi / Linux / Windows)

Reads RTÉ Raidió na Gaeltachta's official HLS stream (`https://www.rte.ie/manifests/rnag.m3u8`), skips active pre-roll ads (`cue_type=ad`, optionally caching complete unseen Irish ads server-side via loopback `/api/ads/submit`) and music/silence, transcribes spoken Irish via ABAIR v4, translates via Gemini, and publishes **text-only** UTC-stamped `subtitles.json` to Cloudflare R2 (and locally for LAN testing).

Zero npm dependencies by default (`YAMNET_MODE=off`). Optional local YAMNet ONNX audio gating (`publisher/yamnet/`, `YAMNET_MODE=hybrid`) decodes ADTS segments via pure-Rust Symphonia (`clois-aac-dec`) and classifies music/silence locally to cut Gemini gate calls by ~90–95% while emitting 50 ms PCM envelopes (`env`) for cross-encoder Android sync fallback. Never stores or redistributes audio.

## Quick Start (Local LAN Testing — No R2 Required)

```bash
# Dry run (verifies HLS manifest parsing & UTC timestamps, spends 0 API tokens)
node publisher/hls-publisher.mjs --dry-run

# Live run (writes public/data/live_hls_subtitles.json, served by server.mjs on LAN)
node --env-file=.env publisher/hls-publisher.mjs
```

In `android/local.properties` (debug builds), set:
`CLOIS_SUBTITLES_URL=http://<your-pc-lan-ip>:3456/data/live_hls_subtitles.json`

## Production on Raspberry Pi -> Cloudflare R2

1. Add Cloudflare R2 credentials to `.env`:
   ```env
   ABAIR_KEY=...
   GEMINI_API_KEY=...
   R2_ACCOUNT_ID=...
   R2_ACCESS_KEY_ID=...
   R2_SECRET_ACCESS_KEY=...
   R2_BUCKET=clois-feic-gaeilge
   R2_OBJECT_KEY=live/subtitles.json
   HLS_PAIR_SEGMENTS=1
   # REQUIRED when R2 is enabled: point to your Cloudflare Worker presence status URL
   # (see cloudflare-worker/wrangler.toml.example), OR set PRESENCE_URL=none to explicitly
   # opt in to 24/7 always-on publishing (publisher refuses to start otherwise).
   PRESENCE_URL=https://presence.yourdomain.com/status
   ```
2. Run:
   ```bash
   node --env-file=.env publisher/hls-publisher.mjs
   ```
3. Expose the R2 bucket on a custom domain (e.g. `https://subs.yourdomain.com/live/subtitles.json`) with Cloudflare CDN caching enabled.

## Server-Side Pre-Roll Ad Caching

The publisher submits complete unseen Irish pre-roll ads to `/api/ads/submit` only when it can authenticate: the Docker/Fly.io entrypoint generates a per-boot loopback `INTERNAL_PUBLISHER_TOKEN`, and local runs can set `ADMIN_KEY` in `.env` (sent as `X-Admin-Key`). Set `PUBLISHER_AD_CACHE=false` to disable submissions.

## Raspberry Pi Pre-Roll Ad Seeder (Optional)

`pi-ad-seeder.py` is a standalone, zero-dependency Python 3.9+ script for a Raspberry Pi on an Irish IP. It captures complete RTÉ pre-roll ads from segment `#0`, deduplicates them against `/api/ads/lookup` using the same 64-bit FNV-1a ADTS fingerprints as `ad-cache.mjs`, refreshes cached entries every 24 hours, and submits unseen ads to `/api/ads/submit` with `X-Admin-Key`.

```bash
# Verify lookup + admin submit auth against your backend
python3 publisher/pi-ad-seeder.py --env-file=.env --check-auth

# Probe without submitting (no ADMIN_KEY required)
python3 publisher/pi-ad-seeder.py --env-file=.env --dry-run

# Seed (1–5 parallel Triton sessions)
python3 publisher/pi-ad-seeder.py --env-file=.env --sessions=2
```

Settings (read from the environment, `--env-file=...`, or `publisher/.env`): `ADMIN_KEY` (required unless `--dry-run`), `API_BASE_URL` (default `https://api.cloisfeicgaeilge.eu`), optional `APP_SECRET`, `RNAG_HLS_URL`, `AD_PROBE_SESSIONS`, and `AD_PROBE_USER_AGENT`. Run `--self-test` to check the fingerprint implementation offline.
