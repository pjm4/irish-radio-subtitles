# Security Policy

## Supported Versions

Security fixes are applied to the latest commit on the `main` branch.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities (such as auth bypasses, path traversal, XSS, or secret exposure).

Instead, report vulnerabilities privately via GitHub's **Private Vulnerability Reporting** ("Security" tab > "Report a vulnerability") on this repository, or contact the repository maintainer directly.

Please include:
- A clear description of the vulnerability and impact
- Reproduction steps or a minimal proof-of-concept
- Any relevant configuration flags (e.g., `APP_SECRET`, `ALLOW_PUBLIC_TRANSCRIBE`, `TRUST_PROXY`)

We aim to acknowledge reports within 72 hours and coordinate a fix before public disclosure.

## Deployment Security Guidance

- **Keep API keys backend-only:** `ABAIR_KEY` and `GEMINI_API_KEY` must stay strictly on the server (`.env` or cloud secrets), never in browser code or Android APKs.
- **Set `APP_SECRET` for private/personal deployments:** Without `APP_SECRET`, cost-bearing routes such as live radio transcription (`/api/live/start`, `/api/hls/presence/ping`) and word translation (`/api/translate-word`) are publicly reachable (protected only by per-IP rate limits). Keep `PUBLIC_HLS_FEED="false"` unless you intentionally want `/data/live_hls_subtitles.json` readable without `X-App-Secret`.
- **Reverse proxies:** Set `TRUST_PROXY=true` only when running behind a trusted reverse proxy (e.g., Fly.io or Caddy). Enable `TRUST_CLOUDFLARE=true` only when traffic is strictly routed through Cloudflare so `CF-Connecting-IP` cannot be spoofed directly.
- **Public Android APKs:** Never set `CLOIS_ALLOW_RELEASE_SECRETS=true` when building an APK/AAB for public distribution; any `BuildConfig` string can be extracted from a distributed package.
