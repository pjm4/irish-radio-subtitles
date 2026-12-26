/**
 * Cloudflare Worker serving the static landing page (/) and Privacy Policy (/privacy)
 * on https://cloisfeicgaeilge.eu without waking the scale-to-zero Fly.io backend.
 *
 * Attached only to specific public web routes on cloisfeicgaeilge.eu:
 *   - cloisfeicgaeilge.eu/
 *   - cloisfeicgaeilge.eu/privacy*
 *   - cloisfeicgaeilge.eu/favicon*
 *   - cloisfeicgaeilge.eu/apple-touch-icon*
 *   - cloisfeicgaeilge.eu/robots.txt
 *
 * Any unmatched path or non-GET/HEAD method passes straight through via fetch(request).
 */

// 180x180 app icons derived from android/app/src/main/res/drawable-nodpi/art_emblem_{light,dark}
const ICON_LIGHT_URL = "https://raw.githubusercontent.com/pjm4/irish-radio-subtitles/main/cloudflare-worker/icon-light.png";
const ICON_DARK_URL = "https://raw.githubusercontent.com/pjm4/irish-radio-subtitles/main/cloudflare-worker/icon-dark.jpg";

const BRAND_EMBLEM_HTML = `<img class="emblem emblem-light" src="/favicon.png" alt="" width="44" height="44" decoding="async"><img class="emblem emblem-dark" src="/favicon-dark.jpg" alt="" width="44" height="44" decoding="async">`;

const SHARED_CSS = `
:root,
html[data-theme="light"] {
  --bg: #F6FAFB;
  --surface-low: #F0F4F5;
  --surface-card: #FFFFFF;
  --surface-chip: #EAEFF0;
  --primary: #004349;
  --primary-container: #0D5C63;
  --on-primary: #FFFFFF;
  --secondary: #9A442D;
  --accent: #E07A5F;
  --text: #181C1D;
  --text-muted: #3F484A;
  --outline: #BFC8C9;
  --shadow: 0 2px 12px rgba(0, 67, 73, 0.05);
}
@media (prefers-color-scheme: dark) {
  :root:not([data-theme="light"]) {
    --bg: #0F1415;
    --surface-low: #181C1D;
    --surface-card: #1C2021;
    --surface-chip: #262B2C;
    --primary: #8FD1D9;
    --primary-container: #0D5C63;
    --on-primary: #00363B;
    --secondary: #FFB4A1;
    --accent: #FFB4A1;
    --text: #DFE3E4;
    --text-muted: #BFC8C9;
    --outline: #3F484A;
    --shadow: 0 2px 16px rgba(0, 0, 0, 0.32);
  }
}
html[data-theme="dark"] {
  color-scheme: dark;
  --bg: #0F1415;
  --surface-low: #181C1D;
  --surface-card: #1C2021;
  --surface-chip: #262B2C;
  --primary: #8FD1D9;
  --primary-container: #0D5C63;
  --on-primary: #00363B;
  --secondary: #FFB4A1;
  --accent: #FFB4A1;
  --text: #DFE3E4;
  --text-muted: #BFC8C9;
  --outline: #3F484A;
  --shadow: 0 2px 16px rgba(0, 0, 0, 0.32);
}
html[data-theme="light"] { color-scheme: light; }
* { box-sizing: border-box; }
html { color-scheme: light dark; }
body {
  margin: 0;
  background: var(--bg);
  color: var(--text);
  font-family: "Red Hat Display", system-ui, -apple-system, "Segoe UI", Roboto, sans-serif;
  font-size: 16px;
  line-height: 1.6;
  -webkit-font-smoothing: antialiased;
  transition: background-color 180ms ease, color 180ms ease;
}
.wrap {
  max-width: 780px;
  margin: 0 auto;
  padding: 24px 20px 64px;
}
header.site-header {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 16px;
  flex-wrap: wrap;
  padding-bottom: 20px;
  margin-bottom: 28px;
  border-bottom: 1px solid var(--outline);
}
.brand {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  text-decoration: none;
  color: inherit;
}
.emblem {
  flex: none;
  width: 44px;
  height: 44px;
  border-radius: 12px;
  border: 1px solid var(--outline);
  object-fit: cover;
  display: block;
}
.emblem-dark { display: none; }
.brand-title {
  display: block;
  font-family: "Newsreader", "Iowan Old Style", "Palatino Linotype", Georgia, serif;
  font-size: 21px;
  font-weight: 600;
  line-height: 1.2;
  letter-spacing: -0.015em;
  color: var(--text);
}
.brand-sub {
  display: block;
  font-size: 13px;
  font-weight: 500;
  color: var(--secondary);
}
nav.site-nav {
  display: flex;
  align-items: center;
  gap: 8px;
  flex-wrap: wrap;
}
nav.site-nav a {
  display: inline-flex;
  align-items: center;
  padding: 7px 14px;
  border-radius: 9999px;
  font-family: inherit;
  font-size: 14px;
  font-weight: 600;
  line-height: 1.4;
  text-decoration: none;
  color: var(--text-muted);
  background: var(--surface-low);
  border: 1px solid transparent;
  transition: border-color 150ms ease, color 150ms ease, background-color 150ms ease;
}
nav.site-nav a:hover,
nav.site-nav a[aria-current="page"] {
  color: var(--primary);
  border-color: var(--outline);
  background: var(--surface-card);
}
.theme-switch {
  position: relative;
  display: inline-grid;
  grid-template-columns: 1fr 1fr;
  align-items: center;
  justify-items: center;
  width: 64px;
  height: 36px;
  padding: 3px;
  margin-left: 4px;
  border-radius: 9999px;
  background: var(--surface-low);
  border: 1px solid var(--outline);
  cursor: pointer;
  flex: none;
  transition: border-color 150ms ease, background-color 180ms ease;
}
.theme-switch:hover {
  border-color: var(--primary);
}
.theme-switch:focus-visible,
nav.site-nav a:focus-visible {
  outline: 2px solid var(--primary);
  outline-offset: 2px;
}
.theme-switch .theme-thumb {
  position: absolute;
  top: 3px;
  left: 3px;
  width: 28px;
  height: 28px;
  border-radius: 9999px;
  background: var(--primary);
  box-shadow: 0 1px 3px rgba(0, 0, 0, 0.18);
  transform: translateX(0);
  transition: transform 200ms cubic-bezier(0.22, 1, 0.36, 1), background-color 180ms ease;
}
.theme-switch svg {
  position: relative;
  z-index: 1;
  display: block;
  pointer-events: none;
  transition: color 180ms ease;
}
.theme-switch .icon-sun { color: var(--on-primary); }
.theme-switch .icon-moon { color: var(--text-muted); }
@media (prefers-color-scheme: dark) {
  :root:not([data-theme="light"]) .emblem-light { display: none; }
  :root:not([data-theme="light"]) .emblem-dark { display: block; }
  :root:not([data-theme="light"]) .theme-switch .theme-thumb { transform: translateX(28px); }
  :root:not([data-theme="light"]) .theme-switch .icon-sun { color: var(--text-muted); }
  :root:not([data-theme="light"]) .theme-switch .icon-moon { color: var(--on-primary); }
}
html[data-theme="dark"] .emblem-light { display: none; }
html[data-theme="dark"] .emblem-dark { display: block; }
html[data-theme="dark"] .theme-switch .theme-thumb { transform: translateX(28px); }
html[data-theme="dark"] .theme-switch .icon-sun { color: var(--text-muted); }
html[data-theme="dark"] .theme-switch .icon-moon { color: var(--on-primary); }
@media (prefers-reduced-motion: reduce) {
  .theme-switch .theme-thumb,
  .theme-switch svg,
  body { transition: none !important; }
}
h1, h2, h3 {
  font-family: "Newsreader", "Iowan Old Style", "Palatino Linotype", Georgia, serif;
  color: var(--text);
  letter-spacing: -0.015em;
  margin-top: 0;
}
h1 {
  font-size: clamp(28px, 4.5vw, 38px);
  line-height: 1.18;
  font-weight: 600;
  margin-bottom: 10px;
}
h2 {
  font-size: 22px;
  line-height: 1.3;
  font-weight: 600;
  margin: 28px 0 10px;
}
p { margin: 0 0 14px; color: var(--text-muted); }
strong { color: var(--text); font-weight: 600; }
a { color: var(--primary); text-underline-offset: 3px; }
a:hover { color: var(--secondary); }
code {
  font-family: ui-monospace, SFMono-Regular, Menlo, Consolas, monospace;
  font-size: 0.88em;
  background: var(--surface-chip);
  color: var(--text);
  padding: 2px 6px;
  border-radius: 6px;
}
.card {
  background: var(--surface-card);
  border: 1px solid var(--outline);
  border-radius: 24px;
  padding: 28px;
  box-shadow: var(--shadow);
  margin-bottom: 20px;
}
.eyebrow {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--secondary);
  background: var(--surface-low);
  border: 1px solid var(--outline);
  border-radius: 9999px;
  padding: 4px 12px;
  margin-bottom: 14px;
}
.lead {
  font-size: 17px;
  line-height: 1.65;
  color: var(--text-muted);
  margin-bottom: 0;
}
.grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(220px, 1fr));
  gap: 14px;
  margin-bottom: 20px;
}
.feature {
  background: var(--surface-card);
  border: 1px solid var(--outline);
  border-radius: 20px;
  padding: 20px;
}
.feature h3 {
  font-family: "Red Hat Display", system-ui, sans-serif;
  font-size: 16px;
  font-weight: 700;
  margin: 0 0 6px;
}
.feature p {
  font-size: 14.5px;
  margin: 0;
}
ul {
  margin: 0 0 14px;
  padding-left: 20px;
  color: var(--text-muted);
}
li { margin-bottom: 8px; }
li:last-child { margin-bottom: 0; }
.meta-row {
  display: flex;
  flex-wrap: wrap;
  gap: 8px 16px;
  font-size: 14px;
  color: var(--text-muted);
  margin-bottom: 18px;
}
.notice {
  background: var(--surface-low);
  border: 1px solid var(--outline);
  border-radius: 16px;
  padding: 18px 20px;
  font-size: 14.5px;
}
.notice h2 {
  font-size: 17px;
  margin: 0 0 8px;
}
footer.site-footer {
  margin-top: 32px;
  padding-top: 18px;
  border-top: 1px solid var(--outline);
  display: flex;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 10px;
  font-size: 13.5px;
  color: var(--text-muted);
}
@media (max-width: 560px) {
  .card { padding: 20px; border-radius: 20px; }
}
`;

const THEME_INIT_SCRIPT =
  '(function(){try{var t=localStorage.getItem("clois_theme");if(t==="light"||t==="dark"){document.documentElement.dataset.theme=t;var c=t==="dark"?"#0F1415":"#F6FAFB";document.querySelectorAll("meta[name=theme-color]").forEach(function(m){m.content=c;});var s=document.querySelector("meta[name=color-scheme]");if(s)s.content=t;}}catch(e){}})();';
const THEME_INIT_CSP_HASH = "'sha256-kOJe0zcbf9xqm2uEXV/aI1Ip9HZL4+B/euZXtqmKLSE='";

const CONTACT_SCRIPT =
  '(function(){var e=[110,97,98,100,126,107,104,100,110,106,108,104,100,97,106,104,77,106,96,108,100,97,35,110,98,96].map(function(n){return String.fromCharCode(n^13)}).join("");document.querySelectorAll("a[data-contact]").forEach(function(a){a.href="mailto:"+e;if(a.dataset.contact==="text"){a.textContent=e;}});var b=document.getElementById("theme-toggle");if(!b)return;var r=document.documentElement,mq=window.matchMedia("(prefers-color-scheme: dark)");function dark(){return r.dataset.theme?r.dataset.theme==="dark":mq.matches;}function sync(){var d=dark();b.setAttribute("aria-checked",String(d));b.title=d?"Switch to light theme":"Switch to dark theme";var c=d?"#0F1415":"#F6FAFB";document.querySelectorAll("meta[name=theme-color]").forEach(function(m){m.content=c;});var s=document.querySelector("meta[name=color-scheme]");if(s)s.content=d?"dark":"light";}sync();b.addEventListener("click",function(){var n=dark()?"light":"dark";if((n==="dark")===mq.matches){delete r.dataset.theme;try{localStorage.removeItem("clois_theme");}catch(x){}}else{r.dataset.theme=n;try{localStorage.setItem("clois_theme",n);}catch(x){}}sync();});if(mq.addEventListener)mq.addEventListener("change",sync);})();';
const CONTACT_SCRIPT_CSP_HASH = "'sha256-6IE/MCd7hGzglGTdQpZkku90xj9s7dwPr7idfqmiXRo='";

function renderPage({ title, description, canonicalPath, activeNav, body }) {
  return `<!DOCTYPE html>
<html lang="en">
<head>
  <meta charset="utf-8">
  <meta name="viewport" content="width=device-width, initial-scale=1">
  <meta name="color-scheme" content="light dark">
  <meta name="theme-color" content="#F6FAFB" media="(prefers-color-scheme: light)">
  <meta name="theme-color" content="#0F1415" media="(prefers-color-scheme: dark)">
  <title>${title}</title>
  <meta name="description" content="${description}">
  <link rel="canonical" href="https://cloisfeicgaeilge.eu${canonicalPath}">
  <link rel="icon" type="image/png" sizes="180x180" href="/favicon.png">
  <link rel="apple-touch-icon" sizes="180x180" href="/apple-touch-icon.png">
  <script>${THEME_INIT_SCRIPT}</script>
  <style>${SHARED_CSS}</style>
  <noscript><style>.theme-switch{display:none!important}</style></noscript>
</head>
<body>
  <div class="wrap">
    <header class="site-header">
      <a class="brand" href="/">
        ${BRAND_EMBLEM_HTML}
        <span>
          <span class="brand-title">Clois Gaeilge, Feic Gaeilge</span>
          <span class="brand-sub">Hear Irish, See Irish</span>
        </span>
      </a>
      <nav class="site-nav" aria-label="Main navigation">
        <a href="/"${activeNav === "home" ? ' aria-current="page"' : ""}>Overview</a>
        <a href="/privacy"${activeNav === "privacy" ? ' aria-current="page"' : ""}>Privacy Policy</a>
        <button id="theme-toggle" class="theme-switch" type="button" role="switch" aria-label="Dark mode" aria-checked="false" title="Toggle theme">
          <span class="theme-thumb" aria-hidden="true"></span>
          <svg class="icon-sun" viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/></svg>
          <svg class="icon-moon" viewBox="0 0 24 24" width="15" height="15" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79z"/></svg>
        </button>
      </nav>
    </header>
    <main>${body}</main>
    <footer class="site-footer">
      <span>Clois Gaeilge, Feic Gaeilge &middot; Apache License 2.0</span>${activeNav === "home" ? `
      <span>
        <a href="https://github.com/pjm4/irish-radio-subtitles" rel="noopener noreferrer">Source Code</a> &middot;
        <a data-contact="text" href="https://github.com/pjm4/irish-radio-subtitles/issues" rel="noopener noreferrer">Contact</a>
      </span>` : ""}
    </footer>
  </div>
  <script>${CONTACT_SCRIPT}</script>
</body>
</html>`;
}

const HOME_HTML = renderPage({
  title: "Clois Gaeilge, Feic Gaeilge — Live Irish Radio Subtitles",
  description:
    "Live Irish (Gaeilge) and English subtitles, phrase notes, and an interactive Word Inspector for RTÉ Raidió na Gaeltachta.",
  canonicalPath: "/",
  activeNav: "home",
  body: `
    <section class="card">
      <span class="eyebrow">Android App &middot; Open Source (Apache 2.0)</span>
      <p class="lead">
        <strong>Clois Gaeilge, Feic Gaeilge</strong> helps Irish language learners follow live 24/7 radio from
        <strong>RTÉ Raidió na Gaeltachta</strong> with synchronised real-time Irish (Gaeilge) and English subtitles,
        multi-speaker dialogue turns, phrase notes, and an interactive Word Inspector.
      </p>
    </section>

    <section class="grid" aria-label="Key features">
      <div class="feature">
        <h3>Synchronised Live Subtitles</h3>
        <p>Real-time Irish speech recognition and English translations timed closely to the live broadcast, with word-by-word highlighting.</p>
      </div>
      <div class="feature">
        <h3>Active Learning Controls</h3>
        <p>Switch English translations between Show, Blur (tap any line to peek), and Hide to build listening comprehension at your own pace.</p>
      </div>
      <div class="feature">
        <h3>Interactive Word Inspector</h3>
        <p>Tap any Irish word to strip initial mutations (séimhiú, urú, t-, n-, d'), view its contextual meaning, and open Teanglann.ie or Foclóir.ie.</p>
      </div>
      <div class="feature">
        <h3>Multi-Speaker &amp; Phrase Notes</h3>
        <p>Follow conversations and interviews with speaker turn markers and inline notes explaining common spoken Gaeltacht expressions.</p>
      </div>
      <div class="feature">
        <h3>Live Rewind &amp; Background Audio</h3>
        <p>Scrub back up to two minutes to replay a tricky sentence, or keep listening with lock-screen and Bluetooth playback controls.</p>
      </div>
      <div class="feature">
        <h3>Privacy-First</h3>
        <p>No accounts, no tracking, no third-party ads, and zero microphone access. Live audio streams directly into volatile RAM and is never uploaded.</p>
      </div>
    </section>

    <section class="notice" aria-label="Non-affiliation and attribution">
      <h2>Non-Affiliation &amp; Attribution</h2>
      <p>
        Clois Gaeilge, Feic Gaeilge is an independent, open-source project and is <strong>not</strong> affiliated with,
        endorsed by, or sponsored by Raidió Teilifís Éireann (RTÉ) / RTÉ Raidió na Gaeltachta (RnaG), ABAIR / Trinity
        College Dublin (TCD), Foras na Gaeilge (Teanglann.ie / Foclóir.ie), or Google.
      </p>
      <ul>
        <li>Live radio audio belongs to RTÉ Raidió na Gaeltachta and streams directly from RTÉ to your device.</li>
        <li>Live Irish automatic speech recognition is powered by <a href="https://abair.ie" rel="noopener noreferrer">ABAIR</a>, Phonetics and Speech Laboratory, Trinity College Dublin.</li>
        <li>Dictionary links open <a href="https://www.teanglann.ie" rel="noopener noreferrer">Teanglann.ie</a> and <a href="https://www.focloir.ie" rel="noopener noreferrer">Foclóir.ie</a> (Foras na Gaeilge).</li>
        <li>English translations, phrase notes, and contextual word meanings are generated using the Google Gemini API.</li>
      </ul>
    </section>
  `,
});

const PRIVACY_HTML = renderPage({
  title: "Privacy Policy — Clois Gaeilge, Feic Gaeilge",
  description:
    "Privacy Policy for the Clois Gaeilge, Feic Gaeilge Android app (eu.cloisfeicgaeilge) and live subtitle service.",
  canonicalPath: "/privacy",
  activeNav: "privacy",
  body: `
    <article class="card">
      <h1>Clois Gaeilge, Feic Gaeilge</h1>
      <div class="meta-row">
        <span><strong>Effective Date:</strong> December 2026</span>
        <span><strong>Android Package:</strong> <code>eu.cloisfeicgaeilge</code></span>
      </div>
      <p>
        Clois Gaeilge, Feic Gaeilge ("the App") is an open-source Irish radio subtitle Android app
        (<a href="https://github.com/pjm4/irish-radio-subtitles" rel="noopener noreferrer">github.com/pjm4/irish-radio-subtitles</a>).
        We do not require user accounts, do not sell personal data, do not display third-party ads, and do not run
        behavioural analytics.
      </p>

      <h2>1. Data Processed by the Android App</h2>
      <ul>
        <li>
          <strong>Live Audio Streaming (Volatile RAM Only):</strong> The App streams live radio directly from RTÉ Raidió
          na Gaeltachta (<code>rte.ie</code> / Triton Digital CDN) into volatile device RAM (~3 MB rolling buffer). Audio
          is never written to device storage, is cleared when playback stops, and <strong>zero audio is ever uploaded
          from your device</strong>. No microphone permission is requested (<code>RECORD_AUDIO</code> is never declared).
          Your device IP address is visible to the broadcaster's CDN to deliver the audio stream.
        </li>
        <li>
          <strong>Subtitle Service Requests:</strong> Over HTTPS to our subtitle service
          (<code>api.cloisfeicgaeilge.eu</code>), the App sends:
          <ul>
            <li>
              An <strong>ephemeral random UUID (<code>clientId</code>)</strong> generated fresh on each app launch (never
              persisted or linked to your device ID or account) for listener presence heartbeats
              (<code>POST /api/hls/presence/ping</code>), so the server sleeps when no one is listening.
            </li>
            <li>
              Read-only requests for the text-only live subtitle feed (<code>GET /data/live_hls_subtitles.json</code>)
              and daily speech-recognition quota telemetry (<code>GET /api/abair/status</code>).
            </li>
            <li>
              Read-only broadcast ad metadata (<code>POST /api/ads/lookup</code>, containing only Triton ad ID/duration
              hints) to match server-cached subtitles for repeated Irish pre-roll radio ads. No audio leaves the device.
            </li>
            <li>
              <strong>Tapped Irish words and their surrounding broadcast sentence</strong>
              (<code>POST /api/translate-word</code>) when you use the Word Inspector.
            </li>
          </ul>
        </li>
        <li>
          <strong>External Dictionary Links:</strong> Tapping <strong>Teanglann</strong>, <strong>Foclóir</strong>, or
          <strong>Grammar</strong> opens the public website (<code>teanglann.ie</code> or <code>focloir.ie</code>,
          operated by Foras na Gaeilge) in your device's web browser.
        </li>
        <li>
          <strong>Local Preferences:</strong> Display settings (theme, English display mode, word highlighting, waveform
          animation) are stored locally in Android <code>SharedPreferences</code>. Cloud backup and Android
          device-to-device data extraction are explicitly disabled (<code>allowBackup="false"</code>).
        </li>
      </ul>

      <h2>2. Data Processed by the Backend</h2>
      <ul>
        <li>
          <strong>IP Addresses:</strong> Processed transiently in memory by our server (hosted on Fly.io behind
          Cloudflare HTTPS) for per-IP rate limiting and active viewer capacity counting. IP addresses are not written
          to persistent databases.
        </li>
        <li>
          <strong>Third-Party APIs:</strong> The backend sends public broadcast radio audio segments fetched directly
          from RTÉ to <strong>ABAIR (Trinity College Dublin)</strong> for Irish automatic speech recognition, and sends
          broadcast text, borderline audio segments, and tapped Word Inspector lookups to the
          <strong>Google Gemini API</strong> for music detection, English translation, phrase notes, and word
          definitions.
        </li>
        <li>
          <strong>Non-Personal Server Caches:</strong> To minimise API usage and enforce daily safety ceilings, the
          backend stores three bounded, non-personal JSON files on disk:
          <ul>
            <li><code>word_translations_cache.json</code> &mdash; cached Irish word definitions keyed by normalised word and broadcast sentence hash (no user IDs or IP addresses).</li>
            <li><code>ad_subtitles_cache.json</code> &mdash; cached subtitles for repeated public RTÉ pre-roll ads transcribed server-side by the publisher (no user data).</li>
            <li><code>gemini_usage.json</code> &mdash; aggregate daily call and token counters used to enforce hard daily budget caps (no per-user tracking).</li>
          </ul>
        </li>
      </ul>

      <h2>3. Data Retention &amp; Deletion</h2>
      <ul>
        <li>Ephemeral presence IDs expire automatically from server memory within 10 minutes of disconnect.</li>
        <li>Server-side broadcast and word caches contain no personal data and are bounded in size.</li>
        <li>
          Local Android app preferences can be cleared at any time via
          <strong>Android Settings &gt; Apps &gt; Clois Feic Gaeilge &gt; Storage &gt; Clear Data</strong>, or by
          uninstalling the App.
        </li>
      </ul>

      <h2>4. Children's Privacy</h2>
      <p>The App does not knowingly collect personal information from children or any other users.</p>

      <h2>5. Contact</h2>
      <p>
        For privacy questions regarding the App, email
        <a data-contact="text" href="https://github.com/pjm4/irish-radio-subtitles/issues" rel="noopener noreferrer">the project maintainer (enable JavaScript to view email)</a>
        or open an issue on the project repository at
        <a href="https://github.com/pjm4/irish-radio-subtitles/issues" rel="noopener noreferrer">github.com/pjm4/irish-radio-subtitles/issues</a>.
      </p>
    </article>
  `,
});

const ROBOTS_TXT = `User-agent: *
Allow: /
Allow: /privacy
Disallow: /api/
Disallow: /data/
`;

const HTML_HEADERS = {
  "Content-Type": "text/html; charset=utf-8",
  "Cache-Control": "public, max-age=300, s-maxage=3600",
  "X-Content-Type-Options": "nosniff",
  "X-Frame-Options": "DENY",
  "Referrer-Policy": "no-referrer",
  "Strict-Transport-Security": "max-age=31536000; includeSubDomains",
  "Content-Security-Policy":
    `default-src 'none'; script-src ${THEME_INIT_CSP_HASH} ${CONTACT_SCRIPT_CSP_HASH}; style-src 'unsafe-inline'; img-src 'self' data:; base-uri 'none'; form-action 'none'; frame-ancestors 'none'`,
};

function respond(request, body, status, headers) {
  return new Response(request.method === "HEAD" ? null : body, { status, headers });
}

async function serveIcon(request, upstreamUrl, contentType) {
  const upstream = await fetch(upstreamUrl, {
    cf: { cacheEverything: true, cacheTtl: 604800 },
  });
  if (!upstream.ok) {
    return new Response(null, {
      status: 502,
      headers: { "Cache-Control": "no-store" },
    });
  }
  return respond(request, upstream.body, 200, {
    "Content-Type": contentType,
    "Cache-Control": "public, max-age=86400, s-maxage=604800, stale-while-revalidate=86400",
    "X-Content-Type-Options": "nosniff",
  });
}

export default {
  async fetch(request) {
    if (request.method !== "GET" && request.method !== "HEAD") {
      return fetch(request);
    }

    const url = new URL(request.url);
    const pathname = url.pathname;

    if (pathname === "/") {
      return respond(request, HOME_HTML, 200, HTML_HEADERS);
    }

    if (pathname === "/privacy") {
      return respond(request, PRIVACY_HTML, 200, HTML_HEADERS);
    }

    if (pathname === "/privacy/" || pathname === "/privacy.html") {
      return Response.redirect(`${url.origin}/privacy`, 301);
    }

    if (pathname === "/favicon.png" || pathname === "/favicon.ico" || pathname.startsWith("/apple-touch-icon")) {
      return serveIcon(request, ICON_LIGHT_URL, "image/png");
    }

    if (pathname === "/favicon-dark.jpg") {
      return serveIcon(request, ICON_DARK_URL, "image/jpeg");
    }

    if (pathname === "/favicon.svg") {
      return Response.redirect(`${url.origin}/favicon.png`, 301);
    }

    if (pathname === "/robots.txt") {
      return respond(request, ROBOTS_TXT, 200, {
        "Content-Type": "text/plain; charset=utf-8",
        "Cache-Control": "public, max-age=3600, s-maxage=86400",
        "X-Content-Type-Options": "nosniff",
      });
    }

    return fetch(request);
  },
};
