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
  --theme-track: rgba(0, 67, 73, 0.045);
  --theme-border: rgba(0, 67, 73, 0.12);
  --theme-border-hover: rgba(0, 67, 73, 0.24);
  --theme-active-bg: #FFFFFF;
  --theme-active-shadow: 0 1px 2px rgba(0, 67, 73, 0.10), 0 0 0 0.5px rgba(0, 67, 73, 0.05);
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
    --theme-track: rgba(255, 255, 255, 0.04);
    --theme-border: rgba(223, 227, 228, 0.12);
    --theme-border-hover: rgba(143, 209, 217, 0.30);
    --theme-active-bg: #262B2C;
    --theme-active-shadow: 0 1px 2px rgba(0, 0, 0, 0.34), inset 0 0.5px 0 rgba(255, 255, 255, 0.08);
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
  --theme-track: rgba(255, 255, 255, 0.04);
  --theme-border: rgba(223, 227, 228, 0.12);
  --theme-border-hover: rgba(143, 209, 217, 0.30);
  --theme-active-bg: #262B2C;
  --theme-active-shadow: 0 1px 2px rgba(0, 0, 0, 0.34), inset 0 0.5px 0 rgba(255, 255, 255, 0.08);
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
  padding: 20px 20px 64px;
}
header.site-header {
  display: flex;
  flex-direction: column;
  gap: 16px;
  padding-bottom: 18px;
  margin-bottom: 26px;
  border-bottom: 1px solid var(--outline);
}
.header-top {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
}
.brand {
  display: inline-flex;
  align-items: center;
  gap: 12px;
  min-width: 0;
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
.theme-control {
  --seg-size: 26px;
  --seg-pad: 2px;
  position: relative;
  display: inline-grid;
  grid-template-columns: repeat(3, var(--seg-size));
  align-items: center;
  padding: var(--seg-pad);
  border-radius: 9999px;
  background: var(--theme-track);
  border: 1px solid var(--theme-border);
  flex: none;
  transition: border-color 180ms ease, background-color 180ms ease;
}
.theme-control:hover {
  border-color: var(--theme-border-hover);
}
.theme-control .theme-thumb {
  position: absolute;
  top: var(--seg-pad);
  left: var(--seg-pad);
  width: var(--seg-size);
  height: var(--seg-size);
  border-radius: 9999px;
  background: var(--theme-active-bg);
  box-shadow: var(--theme-active-shadow);
  transform: translateX(var(--seg-size));
  pointer-events: none;
  transition: transform 200ms cubic-bezier(0.22, 1, 0.36, 1), background-color 180ms ease, box-shadow 180ms ease;
}
.theme-control button {
  position: relative;
  z-index: 1;
  display: grid;
  place-items: center;
  width: var(--seg-size);
  height: var(--seg-size);
  padding: 0;
  margin: 0;
  border: 0;
  border-radius: 9999px;
  background: transparent;
  color: var(--text-muted);
  opacity: 0.54;
  cursor: pointer;
  transition: color 180ms ease, opacity 180ms ease;
}
.theme-control button:hover {
  opacity: 0.92;
}
.theme-control button:focus-visible,
nav.site-nav a:focus-visible {
  outline: 2px solid var(--primary);
  outline-offset: 2px;
}
.theme-control button:focus-visible {
  opacity: 1;
}
.theme-control svg {
  display: block;
  pointer-events: none;
}
:root:not([data-theme]) .theme-control button[data-theme-value="system"],
html[data-theme="light"] .theme-control button[data-theme-value="light"],
html[data-theme="dark"] .theme-control button[data-theme-value="dark"] {
  color: var(--primary);
  opacity: 1;
}
html[data-theme="light"] .theme-control .theme-thumb {
  transform: translateX(0);
}
html[data-theme="dark"] .theme-control .theme-thumb {
  transform: translateX(calc(var(--seg-size) * 2));
}
@media (prefers-color-scheme: dark) {
  :root:not([data-theme="light"]) .emblem-light { display: none; }
  :root:not([data-theme="light"]) .emblem-dark { display: block; }
}
html[data-theme="dark"] .emblem-light { display: none; }
html[data-theme="dark"] .emblem-dark { display: block; }
@media (prefers-reduced-motion: reduce) {
  .theme-control .theme-thumb,
  .theme-control button,
  body { transition: none !important; }
}
h1, h2, h3 {
  font-family: "Newsreader", "Iowan Old Style", "Palatino Linotype", Georgia, serif;
  color: var(--text);
  letter-spacing: -0.015em;
  margin-top: 0;
}
h1 {
  font-size: clamp(24px, 3.6vw, 30px);
  line-height: 1.24;
  font-weight: 600;
  text-wrap: balance;
  margin-bottom: 12px;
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
.card {
  background: var(--surface-card);
  border: 1px solid var(--outline);
  border-radius: 24px;
  padding: 28px;
  box-shadow: var(--shadow);
  margin-bottom: 20px;
}
.lead {
  font-size: 16.5px;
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
  .wrap { padding: 18px 16px 56px; }
  .header-top { gap: 8px; }
  .emblem { width: 38px; height: 38px; border-radius: 10px; }
  .brand { gap: 10px; }
  .brand-title { font-size: clamp(14.5px, 4.1vw, 20px); }
  .brand-sub { font-size: 12.5px; }
  .theme-control { --seg-size: 24px; }
  .theme-control svg { width: 13px; height: 13px; }
  .card { padding: 20px; border-radius: 20px; }
}
`;

const THEME_INIT_SCRIPT =
  '(function(){try{var t=localStorage.getItem("clois_theme");if(t==="light"||t==="dark"){document.documentElement.dataset.theme=t;var c=t==="dark"?"#0F1415":"#F6FAFB";document.querySelectorAll("meta[name=theme-color]").forEach(function(m){m.content=c;});var s=document.querySelector("meta[name=color-scheme]");if(s)s.content=t;}}catch(e){}})();';
const THEME_INIT_CSP_HASH = "'sha256-kOJe0zcbf9xqm2uEXV/aI1Ip9HZL4+B/euZXtqmKLSE='";

const CONTACT_SCRIPT =
  '(function(){var e=[110,97,98,100,126,107,104,100,110,106,108,104,100,97,106,104,77,106,96,108,100,97,35,110,98,96].map(function(n){return String.fromCharCode(n^13)}).join("");document.querySelectorAll("a[data-contact]").forEach(function(a){a.href="mailto:"+e;if(a.dataset.contact==="text"){a.textContent=e;}});var g=document.getElementById("theme-control");if(!g)return;var bs=[].slice.call(g.querySelectorAll("button[data-theme-value]")),r=document.documentElement,mq=window.matchMedia("(prefers-color-scheme: dark)");function mode(){var t=r.dataset.theme;return t==="light"||t==="dark"?t:"system";}function sync(){var m=mode(),d=m==="dark"||(m==="system"&&mq.matches);bs.forEach(function(b){var on=b.dataset.themeValue===m;b.setAttribute("aria-checked",String(on));b.tabIndex=on?0:-1;});var c=d?"#0F1415":"#F6FAFB";document.querySelectorAll("meta[name=theme-color]").forEach(function(el){el.content=c;});var s=document.querySelector("meta[name=color-scheme]");if(s)s.content=d?"dark":"light";}function set(m){if(m==="light"||m==="dark"){r.dataset.theme=m;try{localStorage.setItem("clois_theme",m);}catch(x){}}else{delete r.dataset.theme;try{localStorage.removeItem("clois_theme");}catch(x){}}sync();}sync();bs.forEach(function(b,i){b.addEventListener("click",function(){set(b.dataset.themeValue);});b.addEventListener("keydown",function(ev){var k=ev.key,n=k==="ArrowRight"||k==="ArrowDown"?(i+1)%bs.length:k==="ArrowLeft"||k==="ArrowUp"?(i+bs.length-1)%bs.length:k==="Home"?0:k==="End"?bs.length-1:-1;if(n<0)return;ev.preventDefault();set(bs[n].dataset.themeValue);bs[n].focus();});});if(mq.addEventListener)mq.addEventListener("change",sync);})();';
const CONTACT_SCRIPT_CSP_HASH = "'sha256-T2B3soeFNqHMvSvl1X3Wbhgw5h1r605Ls5YrmtCW7Vw='";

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
  <noscript><style>.theme-control{display:none!important}</style></noscript>
</head>
<body>
  <div class="wrap">
    <header class="site-header">
      <div class="header-top">
        <a class="brand" href="/">
          ${BRAND_EMBLEM_HTML}
          <span>
            <span class="brand-title">Clois Gaeilge, Feic Gaeilge</span>
            <span class="brand-sub">Hear Irish, See Irish</span>
          </span>
        </a>
        <div id="theme-control" class="theme-control" role="radiogroup" aria-label="Theme">
          <span class="theme-thumb" aria-hidden="true"></span>
          <button type="button" role="radio" data-theme-value="light" aria-label="Light theme" aria-checked="false" tabindex="-1" title="Light theme">
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.93 4.93l1.41 1.41M17.66 17.66l1.41 1.41M2 12h2M20 12h2M6.34 17.66l-1.41 1.41M19.07 4.93l-1.41 1.41"/></svg>
          </button>
          <button type="button" role="radio" data-theme-value="system" aria-label="System theme" aria-checked="true" tabindex="0" title="System theme">
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2.5" y="3.5" width="19" height="13" rx="2"/><path d="M8 20.5h8M12 16.5v4"/></svg>
          </button>
          <button type="button" role="radio" data-theme-value="dark" aria-label="Dark theme" aria-checked="false" tabindex="-1" title="Dark theme">
            <svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M21 12.79A9 9 0 1 1 11.21 3a7 7 0 0 0 9.79 9.79z"/></svg>
          </button>
        </div>
      </div>
      <nav class="site-nav" aria-label="Main navigation">
        <a href="/"${activeNav === "home" ? ' aria-current="page"' : ""}>Overview</a>
        <a href="/privacy"${activeNav === "privacy" ? ' aria-current="page"' : ""}>Privacy Policy</a>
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
      <h1>Live Irish &amp; English subtitles for RTÉ Raidió na Gaeltachta</h1>
      <p class="lead">
        An open-source Android app for Irish language learners, pairing 24/7 live radio with synchronised Gaeilge
        and English subtitles, multi-speaker dialogue turns, phrase notes, and an interactive Word Inspector.
      </p>
    </section>

    <section class="grid" aria-label="Key features">
      <div class="feature">
        <h3>Synchronised Live Subtitles</h3>
        <p>Real-time Irish speech recognition and English translations timed closely to the live broadcast, with word-by-word highlighting.</p>
      </div>
      <div class="feature">
        <h3>Active Learning &amp; Landscape Mode</h3>
        <p>Switch English translations between Show, Blur (tap any line to peek), and Hide, or rotate to landscape for side-by-side Irish and English subtitles with a collapsible English panel.</p>
      </div>
      <div class="feature">
        <h3>Interactive Word Inspector</h3>
        <p>Tap any Irish word to see its base form (stripping séimhiú, urú, and prefixes), read its contextual meaning, and open Teanglann.ie or Foclóir.ie.</p>
      </div>
      <div class="feature">
        <h3>Multi-Speaker &amp; Phrase Notes</h3>
        <p>Follow conversations and interviews with speaker turn markers and inline notes explaining common spoken Gaeltacht expressions.</p>
      </div>
      <div class="feature">
        <h3>Live Rewind &amp; Background Audio</h3>
        <p>Scrub back up to two minutes or double-tap a line to replay a tricky sentence, adjust playback speed, and keep listening with lock-screen and Bluetooth controls.</p>
      </div>
      <div class="feature">
        <h3>Bilingual &amp; Privacy-First</h3>
        <p>Use the app in English or Irish (Gaeilge) with light or dark themes. No accounts, no tracking, no third-party ads, and zero microphone access — live audio stays on your device.</p>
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
        <li>English translations, phrase notes, and contextual word meanings are generated using Google Gemini.</li>
      </ul>
    </section>
  `,
});

const PRIVACY_HTML = renderPage({
  title: "Privacy Policy — Clois Gaeilge, Feic Gaeilge",
  description:
    "Privacy Policy for the Clois Gaeilge, Feic Gaeilge Android app and live subtitle service.",
  canonicalPath: "/privacy",
  activeNav: "privacy",
  body: `
    <article class="card">
      <div class="meta-row">
        <span><strong>Effective Date:</strong> December 2026</span>
      </div>
      <p>
        <strong>Clois Gaeilge, Feic Gaeilge</strong> ("the App") is an open-source Irish radio subtitle Android app
        (<a href="https://github.com/pjm4/irish-radio-subtitles" rel="noopener noreferrer">github.com/pjm4/irish-radio-subtitles</a>).
        We do not require user accounts, do not sell personal data, do not display third-party ads, and do not run
        behavioural analytics.
      </p>

      <h2>1. Data Processed by the Android App</h2>
      <ul>
        <li>
          <strong>Live Audio Streaming:</strong> The App streams live radio directly from RTÉ Raidió na Gaeltachta's
          public broadcast stream into temporary memory while you listen. Audio is never saved to device storage, is
          cleared when playback stops, and <strong>never leaves your device</strong>. The App does not request
          microphone access. Your device's IP address is visible to the broadcaster's streaming service to deliver the
          audio.
        </li>
        <li>
          <strong>Subtitle Service Requests:</strong> Over HTTPS to our subtitle service, the App sends only what is
          needed to deliver subtitles:
          <ul>
            <li>
              A <strong>temporary random session ID</strong> created fresh each time you launch the App (never saved or
              linked to your device or identity) so the server knows when someone is actively listening and can sleep
              when idle.
            </li>
            <li>
              Read-only requests for live broadcast subtitles, daily transcription quota status, and cached subtitles
              for repeated public radio ads (matching broadcast ad metadata only; no audio is sent).
            </li>
            <li>
              <strong>Tapped Irish words and their surrounding broadcast sentence</strong> when you use the Word
              Inspector for a contextual explanation.
            </li>
          </ul>
        </li>
        <li>
          <strong>External Dictionary Links:</strong> Tapping <strong>Teanglann</strong>, <strong>Foclóir</strong>, or
          <strong>Grammar</strong> opens the public website
          (<a href="https://www.teanglann.ie" rel="noopener noreferrer">Teanglann.ie</a> or
          <a href="https://www.focloir.ie" rel="noopener noreferrer">Foclóir.ie</a>, operated by Foras na Gaeilge) in
          your device's web browser.
        </li>
        <li>
          <strong>Local Preferences:</strong> Display settings (app language, theme, English subtitle mode, word
          highlighting, waveform animation, and gesture hints) are stored locally on your device. If you have Android's
          standard cloud backup or device-to-device transfer enabled in your system settings, only these display
          preferences are included.
        </li>
      </ul>

      <h2>2. Data Processed by the Backend</h2>
      <ul>
        <li>
          <strong>IP Addresses:</strong> Processed briefly in memory by our subtitle server solely to prevent abuse
          (rate limiting) and manage active listener capacity. IP addresses are not stored in persistent databases.
        </li>
        <li>
          <strong>Third-Party Speech &amp; Translation Services:</strong> Our server fetches public RTÉ broadcast audio
          directly and sends it to <strong>ABAIR (Trinity College Dublin)</strong> for Irish speech recognition, and
          uses <strong>Google Gemini</strong> to detect music breaks, translate broadcast lines, generate phrase notes,
          and answer Word Inspector lookups.
        </li>
        <li>
          <strong>Non-Personal Server Caches:</strong> To keep responses fast and stay within daily API limits, our
          server stores small, non-personal caches of word definitions, repeated public radio ad subtitles, and
          aggregate daily usage counts. None of these contain user IDs, IP addresses, or personal data.
        </li>
      </ul>

      <h2>3. Data Retention &amp; Deletion</h2>
      <ul>
        <li>Temporary session IDs expire automatically from server memory within 10 minutes of disconnecting.</li>
        <li>Server-side caches and aggregate usage counts contain no personal data.</li>
        <li>
          Local app preferences can be cleared at any time in your device's app storage settings, or by uninstalling
          the App.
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
