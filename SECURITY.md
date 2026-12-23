# Security Policy

## Supported Versions

Security fixes are applied to the latest commit on the `main` branch.

## Reporting a Vulnerability

Please **do not** open a public GitHub issue for security vulnerabilities (such as auth bypasses, path traversal, prompt injection, XSS, or secret exposure).

Instead, report vulnerabilities privately via GitHub's **Private Vulnerability Reporting** ([Report a vulnerability](https://github.com/pjm4/irish-radio-subtitles/security/advisories/new) under the repository's **Security** tab).

Please include:
- A clear description of the vulnerability and impact
- Reproduction steps or a minimal proof-of-concept
- Any relevant configuration flags (e.g., `APP_SECRET`, `ENABLE_LIVE_DVR`, `ALLOW_PUBLIC_TRANSCRIBE`, `TRUST_PROXY`, `TRUST_FLY_PROXY`, `TRUST_CLOUDFLARE`)

We aim to acknowledge reports within 72 hours and coordinate a fix before public disclosure.

## Deployment Security Guidance

- **Keep API keys backend-only:** `ABAIR_KEY`, `GEMINI_API_KEY`, and `ADMIN_KEY` must stay strictly on the server (`.env` or cloud secrets), never in browser code or Android APKs.
- **Keep production fail-closed:** In production (`NODE_ENV=production`), keep `ENABLE_LIVE_DVR=false` and `ALLOW_PUBLIC_TRANSCRIBE=false`. `/api/ads/submit` is restricted to `ADMIN_KEY` or the container's loopback `INTERNAL_PUBLISHER_TOKEN` (never open to public clients even when `APP_SECRET` is set).
- **Enforce hard daily Gemini ceilings:** Configure `GEMINI_DAILY_MAX_CALLS`, `GEMINI_DAILY_MAX_TOKENS`, `WORD_TRANSLATE_DAILY_MAX_CALLS`, and `AD_SUBMIT_DAILY_MAX_CALLS` backed by a persistent `/data` volume so public deployments fail closed before exceeding budget.
- **Set `APP_SECRET` for private/personal deployments:** When `APP_SECRET` is configured, all routes except `/healthz` require `X-App-Secret` (and direct browser access to the web UI is intentionally blocked). Keep `PUBLIC_HLS_FEED="false"` unless you explicitly want `/data/live_hls_subtitles.json` readable without `X-App-Secret`.
- **Reverse proxies:** Set `TRUST_PROXY=true` only behind a trusted reverse proxy. `Fly-Client-IP` is only trusted when `TRUST_FLY_PROXY=true` or `FLY_APP_NAME` is set. Enable `TRUST_CLOUDFLARE=true` only when traffic is strictly routed through Cloudflare so `CF-Connecting-IP` cannot be spoofed directly.
- **Public Android APKs:** Never set `CLOIS_ALLOW_RELEASE_SECRETS=true` when building an APK/AAB for public distribution; any `BuildConfig` string can be extracted from a distributed package.
