function storageGet(key) {
  try { return localStorage.getItem(key); } catch { return null; }
}
function storageSet(key, val) {
  try { localStorage.setItem(key, val); } catch {}
}
function storageRemove(key) {
  try { localStorage.removeItem(key); } catch {}
}

let segments = [];
let currentIdx = -1;
let loopCurrent = false;
let autoScroll = storageGet('irish_dvr_autoscroll') !== 'false';
const scrolledMusicSections = new Set();
let lastRenderedListMeta = null;

// Live RnaG DVR Mode state (shared multi-user session)
const DEFAULT_LIVE_CHUNK_SEC = 14;
const DEFAULT_LIVE_SCRUB_WINDOW_SEC = 120;
const liveClientId =
  typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function'
    ? crypto.randomUUID()
    : `c_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 10)}`;
function getConfiguredLiveChunkSec() {
  const saved = Number(storageGet('irish_dvr_live_chunk_sec'));
  if (Number.isFinite(saved) && saved >= 8 && saved <= 20) return Math.round(saved);
  return DEFAULT_LIVE_CHUNK_SEC;
}
let isLiveMode = false;
let livePollTimer = null;
let liveEventSource = null;
let liveBufferResumeTimer = null;
let liveBackgroundGraceTimer = null;
let pendingCanPlayHandler = null;
let liveStopBeaconSent = false;
let devReloadSource = null;
const BACKGROUND_SUBTITLE_GRACE_MS = 30000;
let liveSessionId = 0;
let liveJoinedExisting = false;
let liveStreamFromSeq = -1;
let liveStreamBaseSec = 0;
let liveViewerCount = 0;
let liveAutoAdvance = true;
let waitingForLiveTranslation = false;
let liveHasStartedOnce = false;
let liveBufferHoldUntil = 0;
let liveChunkDurationSec = getConfiguredLiveChunkSec();
let liveScrubWindowSec = DEFAULT_LIVE_SCRUB_WINDOW_SEC;
let liveInitialBufferSec = liveChunkDurationSec + 2;
let liveHighWaterSec = 0;

function buildLiveStreamUrl(sessionId, fromSeq) {
  return `/api/live/stream.mp3?sid=${encodeURIComponent(sessionId)}&fromSeq=${encodeURIComponent(fromSeq)}&cid=${encodeURIComponent(liveClientId)}`;
}

function getPlaybackSessionSec() {
  const rel = Number.isFinite(audio.currentTime) ? audio.currentTime : 0;
  return isLiveMode ? liveStreamBaseSec + rel : rel;
}

function safePlayAudio() {
  const p = audio.play();
  if (p && typeof p.catch === 'function') {
    p.catch((err) => {
      if (err && err.name === 'AbortError') return;
      if (typeof setPresetProgress === 'function') {
        setPresetProgress('❌ Audio autoplay blocked — tap Play to start listening', 100);
      }
      if (typeof syncPlayPauseButtonUi === 'function') syncPlayPauseButtonUi();
      if (typeof syncTvPlayPauseBtn === 'function') syncTvPlayPauseBtn();
    });
  }
}

function resumeLivePlayback() {
  if (!audio.src) return;
  waitingForLiveTranslation = false;
  if (isLiveMode && liveHasStartedOnce) {
    const readyEnd = getContiguousReadyEndSec();
    const minSec = getFirstReadyStartSec();
    const windowStart = getLiveWindowStartSec(readyEnd);
    const curSessionSec = getPlaybackSessionSec();
    if (readyEnd > 0.1 && curSessionSec < Math.max(minSec, windowStart) - 0.5) {
      const safeMax = Math.max(windowStart, getMaxSafeLiveSeekSec(readyEnd));
      userSeekedBackInLive = false;
      seekToSessionTime(safeMax, null, true);
      syncActiveLiveCardToPlayback();
      syncTimelineUi();
      return;
    }
  }
  safePlayAudio();
}

function seekToSessionTime(targetSessionSec, targetSeg = null, autoPlay = false) {
  if (!isLiveMode) {
    audio.currentTime = Math.max(0, targetSessionSec);
    if (autoPlay) safePlayAudio();
    return;
  }
  const readyEnd = getContiguousReadyEndSec();
  const minAllowed = getFirstReadyStartSec();
  const maxAllowed = Math.max(minAllowed, readyEnd - 0.25);
  const clampedTarget = Math.max(minAllowed, Math.min(maxAllowed, targetSessionSec));

  const seg =
    (targetSeg && targetSeg.status === 'ready' && (Number(targetSeg.end) || 0) > minAllowed ? targetSeg : null) ||
    segments.find((s) => s.status === 'ready' && clampedTarget >= s.start && clampedTarget < s.end) ||
    segments.find((s) => s.status === 'ready');

  const bufferedRelEnd =
    audio.buffered && audio.buffered.length > 0
      ? audio.buffered.end(audio.buffered.length - 1)
      : 0;
  const targetRel = Math.max(0, clampedTarget - liveStreamBaseSec);
  const beyondBrowserBuffer = bufferedRelEnd > 0 && targetRel > bufferedRelEnd + 2.0;

  if (!audio.src || clampedTarget < liveStreamBaseSec - 0.05 || beyondBrowserBuffer) {
    if (!seg || !liveSessionId) return;
    if (pendingCanPlayHandler) {
      audio.removeEventListener('canplay', pendingCanPlayHandler);
      pendingCanPlayHandler = null;
    }
    liveStreamFromSeq = Number(seg.seq) || 0;
    liveStreamBaseSec = Number(seg.start) || 0;
    liveHighWaterSec = Math.max(liveHighWaterSec, liveStreamBaseSec);
    const offsetInStream = Math.max(0, clampedTarget - liveStreamBaseSec);
    audio.src = buildLiveStreamUrl(liveSessionId, liveStreamFromSeq);
    if (offsetInStream > 0.25) {
      pendingCanPlayHandler = () => {
        pendingCanPlayHandler = null;
        try { audio.currentTime = offsetInStream; } catch {}
        if (autoPlay) safePlayAudio();
      };
      audio.addEventListener('canplay', pendingCanPlayHandler, { once: true });
    } else if (autoPlay) {
      safePlayAudio();
    }
    return;
  }

  audio.currentTime = targetRel;
  if (autoPlay) safePlayAudio();
}

const audio = document.getElementById('audioPlayer');
const stageSection = document.getElementById('stageSection');
const stageTime = document.getElementById('stageTime');
const stageGa = document.getElementById('stageGa');
const stageEn = document.getElementById('stageEn');
const stageNotes = document.getElementById('stageNotes');
const transcriptList = document.getElementById('transcriptList');
const asrEngineSelect = document.getElementById('asrEngineSelect');
const liveChunkSecSelect = document.getElementById('liveChunkSecSelect');
const geminiEnvStatus = document.getElementById('geminiEnvStatus');
let serverConfig = {
  loaded: false,
  hasAbairKey: false,
  hasGeminiKey: false,
  enableLiveDvr: true,
  devReload: false,
  serverBuild: '',
  publisherBuild: '',
  webBuild: '',
  loadedWebBuild: '',
};

if (liveChunkSecSelect) {
  liveChunkSecSelect.value = String(liveChunkDurationSec);
  liveChunkSecSelect.addEventListener('change', () => {
    const nextSec = Number(liveChunkSecSelect.value);
    if (Number.isFinite(nextSec) && nextSec >= 8 && nextSec <= 20) {
      storageSet('irish_dvr_live_chunk_sec', String(Math.round(nextSec)));
      if (!isLiveMode) {
        liveChunkDurationSec = Math.round(nextSec);
        liveInitialBufferSec = liveChunkDurationSec + 2;
      }
      if (typeof syncBroadcastSelectionUi === 'function') syncBroadcastSelectionUi();
    }
  });
}

// Remove any legacy browser-stored API keys now that keys live strictly on the server (.env)
storageRemove('irish_dvr_api_key');
storageRemove('irish_dvr_gemini_key');
// Always use ABAIR API for accurate Irish Speech-to-Text; Gemini API handles Music Gate & English translation
asrEngineSelect.value = 'abair';

const settingsModal = document.getElementById('settingsModal');
const dvrControlsBar = document.getElementById('dvrControlsBar');
const stageWrapper = document.getElementById('stageWrapper');

const ICONS = {
  play: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><polygon points="6 4 20 12 6 20 6 4"/></svg>',
  pause: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><rect x="6" y="4" width="4" height="16" rx="1"/><rect x="14" y="4" width="4" height="16" rx="1"/></svg>',
  stop: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><rect x="5" y="5" width="14" height="14" rx="2"/></svg>',
  mic: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" x2="12" y1="19" y2="22"/></svg>',
  spark: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3l1.9 5.1L19 10l-5.1 1.9L12 17l-1.9-5.1L5 10l5.1-1.9L12 3z"/></svg>',
  tv: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2" y="5" width="20" height="13" rx="2"/><line x1="8" y1="21" x2="16" y2="21"/><line x1="12" y1="18" x2="12" y2="21"/></svg>',
  close: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><line x1="18" y1="6" x2="6" y2="18"/><line x1="6" y1="6" x2="18" y2="18"/></svg>',
  cached: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M22 11.08V12a10 10 0 1 1-5.93-9.14"/><polyline points="22 4 12 14.01 9 11.01"/></svg>',
  cloud: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M4 14.899A7 7 0 1 1 15.71 8h1.79a4.5 4.5 0 0 1 2.5 8.242"/><path d="M12 12v9"/><path d="m8 17 4 4 4-4"/></svg>',
  note: '<svg class="ui-icon-sm" width="12" height="12" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M15 14c.2-1 .7-1.7 1.5-2.5 1-.9 1.5-2.2 1.5-3.5A6 6 0 0 0 6 8c0 1 .2 2.2 1.5 3.5.7.7 1.3 1.5 1.5 2.5"/><path d="M9 18h6"/><path d="M10 22h4"/></svg>',
  alert: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="10"/><line x1="12" x2="12" y1="8" y2="12"/><line x1="12" x2="12.01" y1="16" y2="16"/></svg>',
  music: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/></svg>',
  wait: '<svg class="ui-icon ui-icon-sm ui-spin" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="8" cy="8" r="5.2" stroke-opacity="0.3"/><path d="M8 2.8a5.2 5.2 0 0 1 5.2 5.2"/></svg>',
  sun: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><circle cx="12" cy="12" r="4"/><path d="M12 2v2"/><path d="M12 20v2"/><path d="m4.93 4.93 1.41 1.41"/><path d="m17.66 17.66 1.41 1.41"/><path d="M2 12h2"/><path d="M20 12h2"/><path d="m6.34 17.66-1.41 1.41"/><path d="m19.07 4.93-1.41 1.41"/></svg>',
  moon: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><path d="M12 3a6 6 0 0 0 9 9 9 9 0 1 1-9-9Z"/></svg>',
  system: '<svg class="ui-icon ui-icon-sm" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><rect x="2" y="3" width="20" height="14" rx="2"/><line x1="8" y1="21" x2="16" y2="21"/><line x1="12" y1="17" x2="12" y2="21"/></svg>'
};

let slidersReady = false;
const btnThemeToggle = document.getElementById('btnThemeToggle');
const systemThemeMedia = window.matchMedia ? window.matchMedia('(prefers-color-scheme: dark)') : null;
const THEME_CYCLE = ['system', 'light', 'dark'];
let currentThemePreference = 'system';

function resolveEffectiveTheme(pref) {
  if (pref === 'light' || pref === 'dark') return pref;
  return systemThemeMedia && !systemThemeMedia.matches ? 'light' : 'dark';
}

function applyTheme(pref) {
  const normalized = THEME_CYCLE.includes(pref) ? pref : 'system';
  currentThemePreference = normalized;
  const effective = resolveEffectiveTheme(normalized);
  const isLight = effective === 'light';
  document.documentElement.dataset.theme = effective;
  document.documentElement.dataset.themePreference = normalized;
  document.documentElement.classList.toggle('dark', !isLight);
  storageSet('irish_dvr_theme', normalized);
  if (btnThemeToggle) {
    const osLabel = isLight ? 'Light' : 'Dark';
    if (normalized === 'system') {
      btnThemeToggle.innerHTML = ICONS.system;
      btnThemeToggle.title = `Theme: System (${osLabel}) — Click for Light`;
      btnThemeToggle.setAttribute('aria-label', `Theme: System (${osLabel}). Click to switch to Light`);
    } else if (normalized === 'light') {
      btnThemeToggle.innerHTML = ICONS.sun;
      btnThemeToggle.title = 'Theme: Light — Click for Dark';
      btnThemeToggle.setAttribute('aria-label', 'Theme: Light. Click to switch to Dark');
    } else {
      btnThemeToggle.innerHTML = ICONS.moon;
      btnThemeToggle.title = 'Theme: Dark — Click for System';
      btnThemeToggle.setAttribute('aria-label', 'Theme: Dark. Click to switch to System');
    }
  }
  if (slidersReady) {
    updateSeekTrackFill();
    updateVolTrackFill();
  }
}

applyTheme(storageGet('irish_dvr_theme') || 'system');
if (btnThemeToggle) {
  btnThemeToggle.addEventListener('click', () => {
    const nextIdx = (THEME_CYCLE.indexOf(currentThemePreference) + 1) % THEME_CYCLE.length;
    applyTheme(THEME_CYCLE[nextIdx]);
  });
}
if (systemThemeMedia) {
  const onSystemThemeChange = () => {
    if (currentThemePreference === 'system') {
      applyTheme('system');
    }
  };
  if (typeof systemThemeMedia.addEventListener === 'function') {
    systemThemeMedia.addEventListener('change', onSystemThemeChange);
  } else if (typeof systemThemeMedia.addListener === 'function') {
    systemThemeMedia.addListener(onSystemThemeChange);
  }
}

function revealDvrControls() {
  document.body.classList.add('controls-active');
  if (stageWrapper) stageWrapper.classList.add('visible');
  if (dvrControlsBar) dvrControlsBar.classList.add('visible');
  const tvBtn = document.getElementById('btnTvStrip');
  if (tvBtn) tvBtn.style.display = 'inline-flex';
  if (typeof syncOrientationTvStrip === 'function') {
    syncOrientationTvStrip();
  }
}

function hideDvrControls() {
  document.body.classList.remove('controls-active');
  if (document.body.classList.contains('tv-strip-mode') && typeof exitTvStripMode === 'function') {
    exitTvStripMode({ manual: false });
  }
  if (stageWrapper) stageWrapper.classList.remove('visible');
  if (dvrControlsBar) dvrControlsBar.classList.remove('visible');
  const tvBtn = document.getElementById('btnTvStrip');
  if (tvBtn) tvBtn.style.display = 'none';
}

function syncEngineBadge(activeApi = 'abair') {
  asrEngineSelect.value = 'abair';
}

let settingsModalOpener = null;
function openSettingsModal() {
  settingsModalOpener = document.activeElement;
  settingsModal.classList.add('open');
  document.getElementById('btnCloseSettings')?.focus();
  if (typeof loadServerConfig === 'function') loadServerConfig(true);
  if (typeof refreshTokenUsage === 'function') refreshTokenUsage(false);
  fetch('/api/gemini/usage')
    .then((r) => (r.ok ? r.json() : null))
    .then((g) => { if (g) updateGeminiUsageUi(g); })
    .catch(() => {});
}
function closeSettingsModal() {
  settingsModal.classList.remove('open');
  if (settingsModalOpener && typeof settingsModalOpener.focus === 'function') {
    settingsModalOpener.focus();
  }
  settingsModalOpener = null;
}
document.getElementById('btnOpenSettings')?.addEventListener('click', openSettingsModal);
document.getElementById('btnCloseSettings').addEventListener('click', closeSettingsModal);
settingsModal.addEventListener('click', (e) => {
  if (e.target === settingsModal) closeSettingsModal();
});

function fmtTime(sec) {
  if (!isFinite(sec) || sec < 0) return '00:00';
  const m = Math.floor(sec / 60);
  const s = Math.floor(sec % 60);
  return `${String(m).padStart(2, '0')}:${String(s).padStart(2, '0')}`;
}

function cleanWord(raw) {
  return raw.replace(/^[^\p{L}\p{N}']+|[.,!?;:"()[\]«»]+$/gu, '');
}

function detectIrishRoot(word) {
  // Detect common initial mutations (Urú, Séimhiú, t-/n-/h- prefixes) to suggest dictionary root
  if (/^[tn]-[a-záéíóúAEIOUÁÉÍÓÚ]/i.test(word)) {
    return { root: word.slice(2), note: `Prefix "${word.slice(0, 2)}" removed → root "${word.slice(2)}"` };
  }
  if (/^d'[a-záéíóúf]/i.test(word)) {
    return { root: word.slice(2), note: `Past/conditional "d'" removed → "${word.slice(2)}"` };
  }
  const uruMap = [
    [/^mb/i, 'b'], [/^gc/i, 'c'], [/^nd/i, 'd'], [/^bhf/i, 'f'],
    [/^ng/i, 'g'], [/^bp/i, 'p'], [/^dt/i, 't']
  ];
  for (const [re, repl] of uruMap) {
    if (re.test(word) && word.length > 3) {
      const rest = word.replace(re, '');
      const isCap = rest[0] && rest[0] === rest[0].toUpperCase() && rest[0] !== rest[0].toLowerCase();
      const root = (isCap ? repl.toUpperCase() : repl) + rest;
      return { root, note: `Urú (eclipsis) → root "${root}"` };
    }
  }
  if (/^[bcdfgmpst]h[a-záéíóúlnr]/i.test(word) && !/^(bhí|chun|chomh|thart|sin|seo|sibh|siad)$/i.test(word)) {
    const root = word[0] + word.slice(2);
    return { root, note: `Séimhiú (lenition) → root "${root}"` };
  }
  return null;
}

function inspectWord(word, seg) {
  const cleaned = cleanWord(word);
  if (!cleaned) return;
  const inspectorCard = document.getElementById('wordInspectorCard');
  if (inspectorCard) inspectorCard.style.display = 'block';
  const mut = detectIrishRoot(cleaned);
  const lookupTarget = mut ? mut.root : cleaned;
  document.getElementById('dictWord').textContent = mut ? `${cleaned} → ${mut.root}` : cleaned;
  const hintEl = document.getElementById('dictMutationHint');
  if (mut) {
    hintEl.style.display = 'block';
    hintEl.textContent = mut.note;
  } else {
    hintEl.style.display = 'none';
  }
  document.getElementById('dictContext').textContent = `From: "${seg.ga}"`;
  const links = document.getElementById('dictLinks');
  links.style.display = 'flex';
  document.getElementById('linkTeanglann').href = `https://www.teanglann.ie/en/fgb/${encodeURIComponent(lookupTarget)}`;
  document.getElementById('linkGrammar').href = `https://www.teanglann.ie/en/gram/${encodeURIComponent(lookupTarget)}`;
  document.getElementById('linkFocloir').href = `https://www.focloir.ie/en/dictionary/ei/${encodeURIComponent(lookupTarget)}`;
  if (inspectorCard && window.innerWidth <= 1024) {
    inspectorCard.scrollIntoView({ behavior: 'smooth', block: 'nearest' });
  }
}
document.getElementById('btnCloseInspector').addEventListener('click', () => {
  document.getElementById('wordInspectorCard').style.display = 'none';
});

function estimateTokenSpokenWeight(token) {
  const raw = String(token || '').trim();
  if (!raw) return { speak: 0, pause: 0 };
  let pause = 0;
  if (/[.?!]["'»)]*$/.test(raw)) pause = 4.5;
  else if (/[,;:—–]["'»)]*$/.test(raw)) pause = 2.2;

  const core = raw.replace(/^[^\p{L}\p{N}€$£%]+|[^\p{L}\p{N}€$£%]+$/gu, '');
  if (!core) return { speak: 1, pause };

  let speak = core.length;
  if (/\d/.test(core)) {
    const digits = (core.match(/\d/g) || []).length;
    const hasUnit = /[€$£%]/.test(core);
    speak = Math.max(core.length, Math.min(28, digits * 3.8 + (hasUnit ? 5 : 0)));
  } else if (/^[A-ZÁÉÍÓÚ]{2,6}$/.test(core)) {
    speak = core.length * 2.2;
  } else {
    speak = Math.max(1.8, core.length);
  }
  return { speak, pause };
}

function computeWordTimings(seg) {
  const tokens = (seg.ga || '').trim().split(/\s+/).filter(Boolean);
  const weights = tokens.map((t, i) => {
    const w = estimateTokenSpokenWeight(t);
    return { token: t, speak: w.speak, pause: i < tokens.length - 1 ? w.pause : 0 };
  });
  const totalWeight = weights.reduce((sum, w) => sum + w.speak + w.pause, 0) || 1;
  const baseStart = seg.start || 0;
  const dur = Math.max(0.2, (seg.end || 0) - (seg.start || 0));
  let cursor = 0;
  return weights.map((w) => {
    const wStart = baseStart + (cursor / totalWeight) * dur;
    const wEnd = baseStart + ((cursor + w.speak) / totalWeight) * dur;
    cursor += w.speak + w.pause;
    return { token: w.token, start: wStart, end: wEnd };
  });
}

function playSegmentAtOffset(idx, targetTime = null) {
  const seg = segments[idx];
  if (!seg) return;
  const destTime = targetTime !== null ? Math.max(seg.start, targetTime) : seg.start;
  const dur = getEffectiveDuration();
  if (isLiveMode) {
    const safeMax = getMaxSafeLiveSeekSec(dur);
    userSeekedBackInLive = destTime < safeMax - 1.5;
  }
  setActiveIndex(idx, true);
  seekToSessionTime(destTime, seg, true);
}

let lastActiveWordEl = null;
let currentSourceState = {
  mode: 'live',
  modeLabel: '🔴 LIVE STREAM',
  asrModel: 'ABAIR v4',
  translationModel: 'Gemini API'
};

function escapeHtml(value) {
  return String(value ?? '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');
}

function setSegHeaderContent(headerEl, leftText, rightText) {
  headerEl.textContent = '';
  const leftSpan = document.createElement('span');
  leftSpan.textContent = leftText;
  const rightSpan = document.createElement('span');
  rightSpan.textContent = rightText;
  headerEl.appendChild(leftSpan);
  headerEl.appendChild(rightSpan);
}

function updateProvenanceUi() {
  const asrModel = currentSourceState.asrModel || 'ABAIR v4';
  liveBadge.textContent = `🔴 LIVE STREAMING (${asrModel.toUpperCase()})`;
  liveBadge.style.background = 'rgba(239, 68, 68, 0.2)';
  liveBadge.style.color = '#fca5a5';
  liveBadge.style.borderColor = '#ef4444';
}

function renderStageSegment(seg) {
  if (!seg) return;
  if (!isLiveMode || liveHasStartedOnce) {
    revealDvrControls();
  }
  updateProvenanceUi();
  lastActiveWordEl = null;
  const stageScroll = document.querySelector('.stage-text-scroll');
  if (stageScroll) stageScroll.scrollTop = 0;
  const cleanSection = '';
  stageSection.textContent = `Line #${seg.id} · ${fmtTime(seg.start)} – ${fmtTime(seg.end)}`;
  stageGa.style.color = '';
  stageGa.innerHTML = '';
  const isLong = (seg.ga || '').length > 165;
  stageGa.classList.toggle('long-text', isLong);
  stageEn.classList.toggle('long-text', isLong);

  // Do not split or highlight words when music/silence or an in-flight checking/transcribing chunk is showing
  if (isMusicSegment(seg) || seg.status === 'transcribing' || seg.status === 'checking') {
    const span = document.createElement('span');
    span.style.cssText = 'color:var(--text-secondary);display:inline-flex;align-items:center;gap:0.38em;';
    const prevReady = [...segments].reverse().find(s => s.status === 'ready');
    const keepMusicText = seg.status === 'checking' && prevReady && isMusicSegment(prevReady);
    const rawGa = keepMusicText
      ? (prevReady.ga || 'Ceol')
      : (seg.ga || 'Ceol');
    const cleanGa = String(rawGa).replace(/^(?:🎵|🎧|🎙️|🗣️|⏳)\s*/gu, '').trim();
    const stageIcon = (keepMusicText || isMusicSegment(seg))
      ? '<svg width="0.82em" height="0.82em" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;opacity:0.85;position:relative;top:0.12em" aria-hidden="true"><path d="M9 18V5l12-2v13"/><circle cx="6" cy="18" r="3"/><circle cx="18" cy="16" r="3"/></svg>'
      : '<svg width="0.82em" height="0.82em" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" style="flex-shrink:0;opacity:0.85;position:relative;top:0.1em" aria-hidden="true"><path d="M12 2a3 3 0 0 0-3 3v7a3 3 0 0 0 6 0V5a3 3 0 0 0-3-3Z"/><path d="M19 10v2a7 7 0 0 1-14 0v-2"/><line x1="12" x2="12" y1="19" y2="22"/></svg>';
    span.innerHTML = stageIcon;
    span.appendChild(document.createTextNode(cleanGa));
    stageGa.appendChild(span);
    const rawEn = keepMusicText
      ? (prevReady.en || 'Music')
      : (seg.en || 'Listening to live stream...');
    stageEn.textContent = String(rawEn).replace(/^(?:⏳|🎵|🎧|🎙️)\s*/gu, '').trim();
    stageNotes.innerHTML = '';
    return;
  }
    const wordTimings = computeWordTimings(seg);
    wordTimings.forEach((wt, i) => {
      if (i > 0) stageGa.appendChild(document.createTextNode(' '));
      const span = document.createElement('span');
      span.className = 'word';
      span.setAttribute('role', 'button');
      span.setAttribute('tabindex', '0');
      span.textContent = wt.token;
      span.dataset.start = wt.start.toFixed(2);
      span.dataset.end = wt.end.toFixed(2);
      const activateStageWord = (e) => {
        if (window.getSelection && !window.getSelection().isCollapsed) return;
        e.preventDefault();
        e.stopPropagation();
        inspectWord(wt.token, seg);
        waitingForLiveTranslation = false;
        seekToSessionTime(Math.max(seg.start, wt.start - 0.15), seg, true);
      };
      span.addEventListener('click', activateStageWord);
      span.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' || e.key === ' ') activateStageWord(e);
      });
      stageGa.appendChild(span);
    });

  stageEn.textContent = seg.en || 'Translating into English...';
  stageNotes.innerHTML = '';
}

function isMusicSegment(seg) {
  if (!seg) return false;
  if (seg.isMusic) return true;
  const t = (seg.ga || '').trim();
  if (/^(?:🎵\s*)?\(?(?:Ceol(?:\s*\/\s*(?:Ciúnas ar an aer|Music))?)\)?$/i.test(t)) return true;
  const lettersOnly = t.replace(/[^\p{L}]+/gu, '');
  if (seg.status === 'ready' && lettersOnly.length <= 3) return true;
  return false;
}

function getMusicSectionKey(idx) {
  const seg = segments[idx];
  if (!seg || !isMusicSegment(seg)) return null;
  let startIdx = idx;
  while (startIdx > 0) {
    const prev = segments[startIdx - 1];
    if (isLiveMode && (prev.status === 'transcribing' || prev.status === 'checking')) {
      startIdx--;
      continue;
    }
    if (!isMusicSegment(prev)) break;
    startIdx--;
  }
  const firstSeg = segments[startIdx];
  return firstSeg ? `music:${firstSeg.id ?? firstSeg.start}` : null;
}

const LEGACY_PHRASE_MAP = {
  'mar gheall': 'mar gheall = because / about',
  'chomh maith': 'chomh maith = as well / also',
  'os cionn': 'os cionn = over / more than',
  'faoi láthair': 'faoi láthair = at the moment',
  'in aghaidh': 'in aghaidh = against / per',
  'ar feadh': 'ar feadh = throughout / for',
  'i bhfeidhm': 'i bhfeidhm = in effect / in force',
  'ar fáil': 'ar fáil = available',
  'le fios': 'le fios = known'
};

function filterPhraseNotes(rawNotes) {
  if (!Array.isArray(rawNotes)) return [];
  const out = [];
  for (const raw of rawNotes) {
    const s = String(raw || '').trim();
    if (!s || /^(Urú|Séimhiú|Saorbhriathar)\b/i.test(s)) continue;
    const coitMatch = s.match(/^Coitianta\s*\(Key phrase\):\s*(.+)$/i);
    if (coitMatch) {
      for (const part of coitMatch[1].split(',')) {
        const mapped = LEGACY_PHRASE_MAP[part.trim().toLowerCase()];
        if (mapped && !out.includes(mapped)) out.push(mapped);
      }
      continue;
    }
    const eqIdx = s.indexOf('=');
    if (eqIdx === -1) continue;
    const lhs = s.slice(0, eqIdx).trim();
    let rhs = s.slice(eqIdx + 1).trim();
    rhs = rhs.replace(/\s*\([^)]*(?:genitive|lenition|eclipsis|urú|séimhiú)[^)]*\)/gi, '').trim();
    const words = lhs.split(/\s+/).filter(Boolean).length;
    if (words < 2 || words > 6 || !rhs) continue;
    const formatted = `${lhs} = ${rhs}`;
    if (!out.includes(formatted)) out.push(formatted);
  }
  return out.slice(0, 3);
}

function renderTranscriptList() {
  const panel = document.getElementById('transcriptPanel');
  const savedScrollTop = panel ? panel.scrollTop : 0;

  // Fast path in live mode: if only the trailing music section extended, update it in-place
  // so previous cards and the user's scroll position / selection remain untouched.
  if (isLiveMode && lastRenderedListMeta && lastRenderedListMeta.lastMusicStartIdx >= 0) {
    let firstReadyId = '';
    for (const s of segments) {
      if (s.status === 'ready') {
        firstReadyId = String(s.id ?? s.start);
        break;
      }
    }
    const mStart = lastRenderedListMeta.lastMusicStartIdx;
    const firstSeg = segments[mStart];
    const lastCard = transcriptList.lastElementChild;
    if (
      firstReadyId === lastRenderedListMeta.firstReadyId &&
      firstSeg &&
      firstSeg.status === 'ready' &&
      isMusicSegment(firstSeg) &&
      String(firstSeg.id ?? firstSeg.start) === lastRenderedListMeta.lastMusicFirstId &&
      lastCard &&
      lastCard.classList.contains('is-music') &&
      lastCard.id === `seg-${mStart}`
    ) {
      let allTrailingReadyMusic = true;
      let sawPending = false;
      let newEndIdx = mStart;
      for (let j = mStart + 1; j < segments.length; j++) {
        const s = segments[j];
        if (s.status === 'transcribing' || s.status === 'checking') {
          sawPending = true;
          continue;
        }
        if (!sawPending && s.status === 'ready' && isMusicSegment(s)) {
          newEndIdx = j;
        } else {
          allTrailingReadyMusic = false;
          break;
        }
      }
      if (allTrailingReadyMusic && newEndIdx >= lastRenderedListMeta.lastMusicEndIdx) {
        const lastSeg = segments[newEndIdx];
        lastCard.dataset.endIdx = String(newEndIdx);
        const rangeLabel = mStart === newEndIdx ? `#${firstSeg.id}` : `#${firstSeg.id}–#${lastSeg.id}`;
        const headerEl = lastCard.querySelector('.seg-header');
        if (headerEl) {
          setSegHeaderContent(headerEl, rangeLabel, `${fmtTime(firstSeg.start)} → ${fmtTime(lastSeg.end)}`);
        }
        lastCard.classList.toggle('active', currentIdx >= mStart && currentIdx <= newEndIdx);
        lastRenderedListMeta.lastMusicEndIdx = newEndIdx;
        return;
      }
    }
  }

  // Diff existing transcript cards in-place by stable cardKey so untouched DOM nodes,
  // focus, text selection, and scroll position survive live polling updates cleanly.
  const existingCardsByKey = new Map();
  for (const child of Array.from(transcriptList.children)) {
    const key = child.dataset?.cardKey;
    if (key) existingCardsByKey.set(key, child);
  }

  if (scrolledMusicSections.size > 0) {
    const activeMusicKeys = new Set();
    for (let i = 0; i < segments.length; i++) {
      const k = getMusicSectionKey(i);
      if (k) activeMusicKeys.add(k);
    }
    for (const k of scrolledMusicSections) {
      if (!activeMusicKeys.has(k)) scrolledMusicSections.delete(k);
    }
  }

  const nextNodes = [];
  let renderedCount = 0;
  let firstReadyId = '';
  let lastMusicStartIdx = -1;
  let lastMusicFirstId = '';
  let lastMusicEndIdx = -1;

  for (let idx = 0; idx < segments.length; idx++) {
    const seg = segments[idx];
    // Skip in-flight checking/transcribing placeholders
    if (isLiveMode && (seg.status === 'transcribing' || seg.status === 'checking')) {
      continue;
    }
    if (isLiveMode && seg.status === 'ready' && !firstReadyId) {
      firstReadyId = String(seg.id ?? seg.start);
    }

    // Collapse contiguous ready music/pause chunks into ONE card per music piece
    if (isLiveMode && isMusicSegment(seg)) {
      const startIdx = idx;
      let endIdx = idx;
      while (
        endIdx + 1 < segments.length &&
        segments[endIdx + 1].status === 'ready' &&
        isMusicSegment(segments[endIdx + 1])
      ) {
        endIdx++;
      }
      idx = endIdx;
      const firstSeg = segments[startIdx];
      const lastSeg = segments[endIdx];
      const isActiveGroup = currentIdx >= startIdx && currentIdx <= endIdx;
      const isEnglish = /Spoken English/i.test(firstSeg.ga || '');
      const cardKey = `music:${firstSeg.id ?? firstSeg.start}`;
      const rangeLabel = startIdx === endIdx ? `#${firstSeg.id}` : `#${firstSeg.id}–#${lastSeg.id}`;
      const timeLabel = `${fmtTime(firstSeg.start)} → ${fmtTime(lastSeg.end)}`;
      const cardSig = `${rangeLabel}|${timeLabel}|${isEnglish ? 1 : 0}`;
      renderedCount++;
      lastMusicStartIdx = startIdx;
      lastMusicFirstId = String(firstSeg.id ?? firstSeg.start);
      lastMusicEndIdx = endIdx;

      let card = existingCardsByKey.get(cardKey);
      if (card && card.classList.contains('is-music') && card.dataset.isEnglish === (isEnglish ? '1' : '0')) {
        card.id = `seg-${startIdx}`;
        card.dataset.startIdx = String(startIdx);
        card.dataset.endIdx = String(endIdx);
        card.classList.toggle('active', isActiveGroup);
        if (card.dataset.cardSig !== cardSig) {
          const headerEl = card.querySelector('.seg-header');
          if (headerEl) setSegHeaderContent(headerEl, rangeLabel, timeLabel);
          card.dataset.cardSig = cardSig;
        }
        nextNodes.push(card);
        continue;
      }

      card = document.createElement('div');
      card.className = 'seg-card is-music' + (isActiveGroup ? ' active' : '');
      card.setAttribute('role', 'button');
      card.setAttribute('tabindex', '0');
      card.id = `seg-${startIdx}`;
      card.dataset.cardKey = cardKey;
      card.dataset.cardSig = cardSig;
      card.dataset.isEnglish = isEnglish ? '1' : '0';
      card.dataset.startIdx = String(startIdx);
      card.dataset.endIdx = String(endIdx);

      const header = document.createElement('div');
      header.className = 'seg-header';
      setSegHeaderContent(header, rangeLabel, timeLabel);

      const gaDiv = document.createElement('div');
      gaDiv.className = 'seg-ga';
      gaDiv.innerHTML = ICONS.music;
      gaDiv.appendChild(document.createTextNode(isEnglish ? '(Spoken English — skipped)' : 'Ceol / Music'));

      card.appendChild(header);
      card.appendChild(gaDiv);
      if (isEnglish) {
        const enDiv = document.createElement('div');
        enDiv.className = 'seg-en';
        enDiv.textContent = '(Spoken English on air)';
        card.appendChild(enDiv);
      }

      card.title = 'Click to play/pause · Double-click to restart music section';
      card.addEventListener('click', (e) => {
        if (window.getSelection && !window.getSelection().isCollapsed) return;
        e.preventDefault();
        const curStartIdx = Number(card.dataset.startIdx);
        const curEndIdx = Number(card.dataset.endIdx);
        const curFirstSeg = segments[curStartIdx];
        const curLastSeg = segments[curEndIdx];
        if (!curFirstSeg || !curLastSeg) return;
        const activeSeg = segments[currentIdx];
        const curSessionSec = getPlaybackSessionSec();
        if (currentIdx >= curStartIdx && currentIdx <= curEndIdx && activeSeg && Boolean(audio.src)) {
          if (!audio.paused) {
            waitingForLiveTranslation = false;
            liveAutoAdvance = false;
            audio.pause();
          } else if (curSessionSec >= curFirstSeg.start && curSessionSec < curLastSeg.end) {
            resumeLivePlayback();
          } else {
            waitingForLiveTranslation = false;
            playSegmentAtOffset(curStartIdx, curFirstSeg.start + 0.05);
          }
        } else {
          waitingForLiveTranslation = false;
          playSegmentAtOffset(curStartIdx, curFirstSeg.start + 0.05);
        }
      });
      card.addEventListener('dblclick', (e) => {
        e.preventDefault();
        window.getSelection?.()?.removeAllRanges();
        const curStartIdx = Number(card.dataset.startIdx);
        const curFirstSeg = segments[curStartIdx];
        if (!curFirstSeg) return;
        waitingForLiveTranslation = false;
        playSegmentAtOffset(curStartIdx, curFirstSeg.start + 0.05);
      });
      card.addEventListener('keydown', (e) => {
        if (e.target !== card) return;
        if (e.key === 'Enter' || e.key === ' ') {
          e.preventDefault();
          card.click();
        }
      });
      nextNodes.push(card);
      continue;
    }

    lastMusicStartIdx = -1;
    renderedCount++;

    const phraseNotes = filterPhraseNotes(seg.notes);
    const cardKey = `speech:${seg.id ?? seg.start}`;
    const cardSig = `${seg.start}|${seg.end}|${seg.ga || ''}|${seg.en || ''}|${phraseNotes.join('\u0001')}`;
    let card = existingCardsByKey.get(cardKey);
    if (card && !card.classList.contains('is-music') && card.dataset.cardSig === cardSig) {
      card.id = `seg-${idx}`;
      card.dataset.segIdx = String(idx);
      card.classList.toggle('active', idx === currentIdx);
      nextNodes.push(card);
      continue;
    }

    card = document.createElement('div');
    card.className = 'seg-card' + (idx === currentIdx ? ' active' : '');
    card.setAttribute('role', 'button');
    card.setAttribute('tabindex', '0');
    card.id = `seg-${idx}`;
    card.dataset.cardKey = cardKey;
    card.dataset.cardSig = cardSig;
    card.dataset.segIdx = String(idx);

    const header = document.createElement('div');
    header.className = 'seg-header';
    setSegHeaderContent(header, `#${seg.id}`, `${fmtTime(seg.start)} → ${fmtTime(seg.end)}`);

    const gaDiv = document.createElement('div');
    gaDiv.className = 'seg-ga';
    const wordTimings = computeWordTimings(seg);
    wordTimings.forEach((wt, wIdx) => {
      if (wIdx > 0) gaDiv.appendChild(document.createTextNode(' '));
      const span = document.createElement('span');
      span.className = 'word';
      span.setAttribute('role', 'button');
      span.setAttribute('tabindex', '0');
      span.textContent = wt.token;
      span.dataset.start = wt.start.toFixed(2);
      span.dataset.end = wt.end.toFixed(2);
      span.title = `Play from "${cleanWord(wt.token)}" (${fmtTime(wt.start)})`;
      const activateCardWord = (e) => {
        if (window.getSelection && !window.getSelection().isCollapsed) return;
        e.preventDefault();
        e.stopPropagation();
        const curIdx = Number(card.dataset.segIdx);
        const curSeg = segments[curIdx] || seg;
        inspectWord(wt.token, curSeg);
        waitingForLiveTranslation = false;
        playSegmentAtOffset(curIdx, wt.start - 0.15);
      };
      span.addEventListener('click', activateCardWord);
      span.addEventListener('keydown', (e) => {
        if (e.key === 'Enter' || e.key === ' ') activateCardWord(e);
      });
      gaDiv.appendChild(span);
    });

    const enDiv = document.createElement('div');
    enDiv.className = 'seg-en';
    enDiv.textContent = seg.en || 'Translating...';

    card.appendChild(header);
    card.appendChild(gaDiv);
    card.appendChild(enDiv);

    if (phraseNotes.length > 0) {
      const notesDiv = document.createElement('div');
      notesDiv.className = 'seg-notes';
      phraseNotes.forEach((note) => {
        const pill = document.createElement('span');
        pill.className = 'note-pill';
        pill.innerHTML = ICONS.note;
        pill.appendChild(document.createTextNode(note));
        notesDiv.appendChild(pill);
      });
      card.appendChild(notesDiv);
    }

    card.title = 'Click to play/pause · Double-click to restart section';
    card.addEventListener('click', (e) => {
      if (window.getSelection && !window.getSelection().isCollapsed) return;
      e.preventDefault();
      const curIdx = Number(card.dataset.segIdx);
      const curSeg = segments[curIdx];
      if (!curSeg) return;
      const curSessionSec = getPlaybackSessionSec();
      if (curIdx === currentIdx && Boolean(audio.src)) {
        if (!audio.paused) {
          waitingForLiveTranslation = false;
          liveAutoAdvance = false;
          audio.pause();
        } else if (curSessionSec >= curSeg.start && curSessionSec < curSeg.end) {
          resumeLivePlayback();
        } else {
          waitingForLiveTranslation = false;
          playSegmentAtOffset(curIdx, curSeg.start + 0.05);
        }
      } else {
        waitingForLiveTranslation = false;
        playSegmentAtOffset(curIdx, curSeg.start + 0.05);
      }
    });
    card.addEventListener('dblclick', (e) => {
      e.preventDefault();
      window.getSelection?.()?.removeAllRanges();
      const curIdx = Number(card.dataset.segIdx);
      const curSeg = segments[curIdx];
      if (!curSeg) return;
      waitingForLiveTranslation = false;
      playSegmentAtOffset(curIdx, curSeg.start + 0.05);
    });
    card.addEventListener('keydown', (e) => {
      if (e.target !== card) return;
      if (e.key === 'Enter' || e.key === ' ') {
        e.preventDefault();
        card.click();
      }
    });
    nextNodes.push(card);
  }

  if (isLiveMode && renderedCount === 0) {
    const statusNotice = document.createElement('div');
    statusNotice.style.cssText = 'padding:18px 20px;border:1px dashed var(--border-strong);border-radius:10px;color:var(--text-secondary);font-size:0.86rem;text-align:center;display:flex;align-items:center;justify-content:center;gap:8px;';
    statusNotice.innerHTML = segments.some(isMusicSegment)
      ? `${ICONS.music}<span>Ceol ar an aer — Music is currently playing on RnaG. Spoken Irish subtitle cards will appear automatically when speech begins.</span>`
      : `${ICONS.mic}<span>Streaming live audio — subtitles will appear automatically whenever spoken Irish is heard.</span>`;
    nextNodes.push(statusNotice);
  } else if (!isLiveMode && renderedCount === 0) {
    const statusNotice = document.createElement('div');
    statusNotice.style.cssText = 'padding:22px 20px;border:1px dashed var(--border-strong);border-radius:10px;color:var(--text-secondary);font-size:0.86rem;text-align:center;';
    statusNotice.textContent = 'No live transcript segments yet. Click Play to start listening.';
    nextNodes.push(statusNotice);
  }

  const nextSet = new Set(nextNodes);
  for (const existing of Array.from(transcriptList.children)) {
    if (!nextSet.has(existing)) {
      transcriptList.removeChild(existing);
    }
  }
  for (let i = 0; i < nextNodes.length; i++) {
    const node = nextNodes[i];
    if (transcriptList.children[i] !== node) {
      transcriptList.insertBefore(node, transcriptList.children[i] || null);
    }
  }

  lastRenderedListMeta = isLiveMode && renderedCount > 0
    ? { firstReadyId, lastMusicStartIdx, lastMusicFirstId, lastMusicEndIdx }
    : null;

  if (panel && savedScrollTop > 0) {
    const prevBehavior = panel.style.scrollBehavior;
    panel.style.scrollBehavior = 'auto';
    panel.scrollTop = savedScrollTop;
    panel.style.scrollBehavior = prevBehavior;
  }
}

function findCardForIndex(idx) {
  return (
    document.getElementById(`seg-${idx}`) ||
    Array.from(document.querySelectorAll('#transcriptList .seg-card[data-end-idx]')).find((el) => {
      const s = Number(el.dataset.startIdx);
      const e = Number(el.dataset.endIdx);
      return idx >= s && idx <= e;
    }) ||
    null
  );
}

function setActiveIndex(idx, scroll = true) {
  if (idx === currentIdx) return;
  const prevEl = findCardForIndex(currentIdx);
  const nextEl = findCardForIndex(idx);
  if (prevEl && prevEl !== nextEl) {
    prevEl.classList.remove('active');
    prevEl.querySelectorAll('span.word.current-word').forEach(w => w.classList.remove('current-word'));
  }
  currentIdx = idx;

  if (segments[currentIdx]) {
    renderStageSegment(segments[currentIdx]);
  }

  if (nextEl) {
    nextEl.classList.add('active');
    const musicKey = getMusicSectionKey(idx);
    const alreadyScrolledMusic = musicKey ? scrolledMusicSections.has(musicKey) : false;
    if (scroll && autoScroll && nextEl !== prevEl && !alreadyScrolledMusic) {
      if (musicKey) scrolledMusicSections.add(musicKey);
      requestAnimationFrame(() => {
        const panel = document.getElementById('transcriptPanel');
        const panelScrollable = panel && panel.scrollHeight > panel.clientHeight + 2 && getComputedStyle(panel).overflowY !== 'visible';
        if (panelScrollable) {
          const panelRect = panel.getBoundingClientRect();
          const cardRect = nextEl.getBoundingClientRect();
          const centerOffset = Math.max(24, Math.round((panel.clientHeight - cardRect.height) / 2));
          const targetTop = panel.scrollTop + (cardRect.top - panelRect.top) - centerOffset;
          panel.scrollTo({
            top: Math.max(0, targetTop),
            behavior: 'smooth'
          });
        } else {
          const stickyBarH = stageWrapper && stageWrapper.classList.contains('visible')
            ? stageWrapper.getBoundingClientRect().height
            : 0;
          const availH = Math.max(120, window.innerHeight - stickyBarH);
          const cardRect = nextEl.getBoundingClientRect();
          const centerOffset = Math.max(12, Math.round((availH - cardRect.height) / 2));
          const targetTop = window.scrollY + cardRect.top - stickyBarH - centerOffset;
          window.scrollTo({
            top: Math.max(0, targetTop),
            behavior: 'smooth'
          });
        }
      });
    } else if (musicKey && nextEl === prevEl) {
      scrolledMusicSections.add(musicKey);
    }
  }
}

const btnPlayPause = document.getElementById('btnPlayPause');
const playerTime = document.getElementById('playerTime');
const seekSlider = document.getElementById('seekSlider');
const btnMute = document.getElementById('btnMute');
const volSlider = document.getElementById('volSlider');
let isSeeking = false;

let liveServerBufferedSec = 0;
let userSeekedBackInLive = false;

function getContiguousReadyEndSec() {
  if (!Array.isArray(segments) || segments.length === 0) return 0;
  let readyEnd = 0;
  for (const seg of segments) {
    if (seg.status !== 'ready') break;
    readyEnd = Math.max(readyEnd, Number(seg.end) || 0);
  }
  return readyEnd;
}

function getFirstReadyStartSec() {
  if (!Array.isArray(segments) || segments.length === 0) return liveStreamBaseSec;
  const first = segments.find((s) => s.status === 'ready');
  return first ? (Number(first.start) || 0) : liveStreamBaseSec;
}

function getLiveFrontierCushionSec() {
  return Math.max(liveInitialBufferSec, (liveChunkDurationSec || DEFAULT_LIVE_CHUNK_SEC) + 2);
}

function getMaxSafeLiveSeekSec(readyEnd = getContiguousReadyEndSec()) {
  const cushion = getLiveFrontierCushionSec();
  const base = isLiveMode ? Math.min(liveStreamBaseSec, getFirstReadyStartSec()) : 0;
  const playableSpan = Math.max(0, readyEnd - base);
  if (playableSpan <= 0.1) return base;
  const cushionedMax = readyEnd - cushion;
  if (cushionedMax >= base + 5) return cushionedMax;
  return Math.max(base, Math.min(Math.max(base, readyEnd - 2.0), Math.max(liveHighWaterSec, base + 5.0)));
}

function getLiveEdgeSec(readyEnd = getEffectiveDuration()) {
  if (!isLiveMode) return readyEnd;
  if (readyEnd <= 0.1) return 0;
  const safeMax = getMaxSafeLiveSeekSec(readyEnd);
  const observed = Math.max(liveHighWaterSec, getPlaybackSessionSec());
  return Math.max(safeMax, Math.min(readyEnd, observed));
}

function getLiveWindowStartSec(readyEnd = getEffectiveDuration()) {
  if (!isLiveMode) return 0;
  const firstReadyStart = getFirstReadyStartSec();
  const liveEdge = getLiveEdgeSec(readyEnd);
  const rollingFloor = Math.max(0, liveEdge - liveScrubWindowSec);
  return Math.max(firstReadyStart, rollingFloor);
}

function getEffectiveDuration() {
  if (isLiveMode) {
    const readyEnd = getContiguousReadyEndSec();
    return Math.max(0, Math.min(readyEnd, liveServerBufferedSec > 0 ? liveServerBufferedSec : readyEnd));
  }
  if (isFinite(audio.duration) && audio.duration > 0) return audio.duration;
  const seekableEnd = audio.seekable && audio.seekable.length > 0 ? audio.seekable.end(audio.seekable.length - 1) : 0;
  const bufferedEnd = audio.buffered && audio.buffered.length > 0 ? audio.buffered.end(audio.buffered.length - 1) : 0;
  return Math.max(
    0,
    isFinite(seekableEnd) ? seekableEnd : 0,
    isFinite(bufferedEnd) ? bufferedEnd : 0,
    audio.currentTime || 0
  );
}

function getThemeCssVar(name, fallback) {
  const val = getComputedStyle(document.body).getPropertyValue(name).trim();
  return val || fallback;
}

function updateSeekTrackFill() {
  const max = parseFloat(seekSlider.max) || 0;
  const val = parseFloat(seekSlider.value) || 0;
  const pct = max > 0 ? Math.max(0, Math.min(100, (val / max) * 100)) : 0;
  const isRed = seekSlider.classList.contains('is-live-edge') || seekSlider.classList.contains('is-live-mode');
  const fillColor = isRed ? getThemeCssVar('--live', '#e5484d') : getThemeCssVar('--accent', '#aecfaf');
  const trackBg = getThemeCssVar('--track-bg', '#2f342f');
  seekSlider.style.background = `linear-gradient(to right, ${fillColor} ${pct}%, ${trackBg} ${pct}%)`;
}

function syncTimelineUi() {
  const sessionT = getPlaybackSessionSec();
  const dur = getEffectiveDuration();
  const windowStart = isLiveMode ? getLiveWindowStartSec(dur) : 0;
  const windowEnd = isLiveMode ? getLiveEdgeSec(dur) : dur;
  const relDur = Math.max(0, windowEnd - windowStart);
  const relT = Math.max(0, Math.min(relDur, sessionT - windowStart));
  const hasAudio = Boolean(audio.src) && relDur > 0.1;
  const isAtLiveEdge = isLiveMode && hasAudio && !audio.paused && !userSeekedBackInLive && (dur - sessionT <= getLiveFrontierCushionSec() + 8);
  seekSlider.disabled = !hasAudio;
  seekSlider.classList.toggle('is-live-mode', isLiveMode);
  seekSlider.classList.toggle('is-live-edge', isAtLiveEdge);
  if (!isSeeking) {
    seekSlider.max = hasAudio ? relDur : 0;
    seekSlider.value = hasAudio ? (isAtLiveEdge ? relDur : Math.min(relT, relDur)) : 0;
    updateSeekTrackFill();
    const displayT = isAtLiveEdge ? relDur : relT;
    const timeStr = `${fmtTime(displayT)} / ${fmtTime(relDur)}`;
    stageTime.textContent = timeStr;
    playerTime.textContent = timeStr;
  }
}

function isLiveBuffering() {
  if (!isLiveMode) return false;
  return Boolean(
    !audio.src ||
    waitingForLiveTranslation ||
    (audio.paused && liveAutoAdvance) ||
    (!audio.paused && audio.readyState < 3)
  );
}

function syncPlayPauseButtonUi() {
  btnPlayBroadcast.classList.remove('live-btn', 'is-live');
  btnPlayBroadcast.classList.add('primary');
  const stopBtn = document.getElementById('btnStopStream');
  if (stopBtn) {
    stopBtn.style.display = isLiveMode ? 'inline-flex' : 'none';
  }
  const stopBarBtn = document.getElementById('btnStopStreamBar');
  if (stopBarBtn) {
    stopBarBtn.style.display = isLiveMode ? 'inline-flex' : 'none';
  }
  if (isLiveBuffering()) {
    btnPlayBroadcast.classList.add('is-buffering');
    btnPlayBroadcast.disabled = true;
    btnPlayBroadcast.innerHTML = `${ICONS.wait}<span>Buffering</span>`;
  } else if (!audio.paused) {
    btnPlayBroadcast.classList.remove('is-buffering');
    btnPlayBroadcast.disabled = false;
    btnPlayBroadcast.innerHTML = `${ICONS.pause}<span>Pause</span>`;
  } else {
    btnPlayBroadcast.classList.remove('is-buffering');
    btnPlayBroadcast.disabled = false;
    btnPlayBroadcast.innerHTML = `${ICONS.play}<span>Play</span>`;
  }
}

const SVG_PLAY_ICON = '<svg width="13" height="13" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true"><path d="M4 3.2v9.6c0 .6.65.98 1.17.68l8.1-4.8a.8.8 0 0 0 0-1.36l-8.1-4.8C4.65 2.22 4 2.6 4 3.2z"/></svg>';
const SVG_PAUSE_ICON = '<svg width="13" height="13" viewBox="0 0 16 16" fill="currentColor" aria-hidden="true"><rect x="3.5" y="2.8" width="3" height="10.4" rx="0.8"/><rect x="9.5" y="2.8" width="3" height="10.4" rx="0.8"/></svg>';
const SVG_WAIT_ICON = '<svg class="ui-spin" width="13" height="13" viewBox="0 0 16 16" fill="none" stroke="currentColor" stroke-width="2" aria-hidden="true"><circle cx="8" cy="8" r="5.2" stroke-opacity="0.3"/><path d="M8 2.8a5.2 5.2 0 0 1 5.2 5.2"/></svg>';

function syncTvPlayPauseBtn() {
  if (isLiveBuffering()) {
    btnPlayPause.disabled = true;
    btnPlayPause.innerHTML = SVG_WAIT_ICON;
    btnPlayPause.title = waitingForLiveTranslation ? 'Waiting for next translated subtitle...' : 'Buffering live audio...';
    return;
  }
  if (!audio.src) {
    btnPlayPause.disabled = true;
    btnPlayPause.innerHTML = SVG_PLAY_ICON;
    btnPlayPause.title = 'Play (Space)';
    btnPlayPause.setAttribute('aria-label', 'Play');
    return;
  }
  btnPlayPause.disabled = false;
  btnPlayPause.innerHTML = audio.paused ? SVG_PLAY_ICON : SVG_PAUSE_ICON;
  btnPlayPause.title = audio.paused ? 'Play (Space)' : 'Pause (Space)';
  btnPlayPause.setAttribute('aria-label', audio.paused ? 'Play' : 'Pause');
}
syncTvPlayPauseBtn();

btnPlayPause.addEventListener('click', () => {
  if (!audio.src || btnPlayPause.disabled) return;
  if (audio.paused) {
    resumeLivePlayback();
  } else {
    waitingForLiveTranslation = false;
    liveAutoAdvance = false;
    audio.pause();
  }
  if (document.body.classList.contains('tv-strip-mode')) {
    btnPlayPause.blur();
    revealTvStripControls(3000);
  }
});
function getNavigableSections() {
  const sections = [];
  const readyEnd = isLiveMode ? getContiguousReadyEndSec() : Infinity;
  for (let idx = 0; idx < segments.length; idx++) {
    const seg = segments[idx];
    if (!seg) continue;
    if (isLiveMode) {
      if (seg.status !== 'ready') break;
      if ((Number(seg.start) || 0) >= readyEnd - 0.15) break;
    }
    if (isLiveMode && isMusicSegment(seg)) {
      const startIdx = idx;
      let endIdx = idx;
      while (
        endIdx + 1 < segments.length &&
        segments[endIdx + 1].status === 'ready' &&
        isMusicSegment(segments[endIdx + 1])
      ) {
        endIdx++;
      }
      idx = endIdx;
      sections.push({
        startIdx,
        endIdx,
        start: Number(segments[startIdx].start) || 0,
        end: Number(segments[endIdx].end) || 0
      });
      continue;
    }
    sections.push({
      startIdx: idx,
      endIdx: idx,
      start: Number(seg.start) || 0,
      end: Number(seg.end) || 0
    });
  }
  return sections;
}

function seekBySection(direction) {
  if (!audio.src) return;
  const dur = getEffectiveDuration();
  if (dur <= 0.1) return;
  const sections = getNavigableSections();
  if (sections.length === 0) return;

  const current = getPlaybackSessionSec();
  const inSecIdx = sections.findIndex(sec => current >= sec.start && current < sec.end);
  let targetSec = null;

  if (direction < 0) {
    if (inSecIdx !== -1) {
      const cur = sections[inSecIdx];
      const restartThreshold = Math.min(1.5, Math.max(0.5, (cur.end - cur.start) * 0.35));
      if (current - cur.start > restartThreshold) {
        targetSec = cur;
      } else {
        targetSec = sections[Math.max(0, inSecIdx - 1)];
      }
    } else {
      for (let i = sections.length - 1; i >= 0; i--) {
        if (sections[i].start < current - 0.1) {
          targetSec = sections[i];
          break;
        }
      }
      if (!targetSec) targetSec = sections[0];
    }
  } else {
    if (inSecIdx !== -1) {
      if (inSecIdx + 1 < sections.length) {
        targetSec = sections[inSecIdx + 1];
      }
    } else {
      targetSec = sections.find(sec => sec.start > current + 0.1) || null;
    }
  }

  if (!targetSec) return;

  let target = targetSec.start > 0
    ? Math.min(targetSec.start + 0.05, Math.max(targetSec.start, targetSec.end - 0.05))
    : 0;
  target = Math.max(0, Math.min(dur, target));

  if (isLiveMode) {
    const readyEnd = getContiguousReadyEndSec();
    const minAllowed = getFirstReadyStartSec();
    const safeMax = getMaxSafeLiveSeekSec(readyEnd);
    target = Math.max(minAllowed, Math.min(target, Math.max(minAllowed, readyEnd - 0.25)));
    userSeekedBackInLive = target < safeMax - 1.5;
    waitingForLiveTranslation = false;
  }

  seekToSessionTime(target, segments[targetSec.startIdx], !audio.paused);
  if (targetSec.startIdx !== currentIdx) {
    setActiveIndex(targetSec.startIdx, true);
  }
  syncTimelineUi();
  if (document.body.classList.contains('tv-strip-mode')) {
    revealTvStripControls(3000);
  }
}

document.addEventListener('keydown', (e) => {
  if (!audio.src || settingsModal.classList.contains('open')) return;
  const activeEl = document.activeElement;
  const activeTag = activeEl?.tagName;
  if (e.code === 'Space' && !['INPUT', 'SELECT', 'TEXTAREA', 'BUTTON'].includes(activeTag) && !activeEl?.isContentEditable) {
    e.preventDefault();
    if (audio.paused) {
      resumeLivePlayback();
    } else {
      waitingForLiveTranslation = false;
      liveAutoAdvance = false;
      audio.pause();
    }
    if (document.body.classList.contains('tv-strip-mode')) {
      revealTvStripControls(3000);
    }
    return;
  }
  if ((e.key === 'ArrowLeft' || e.key === 'ArrowRight') && !e.altKey && !e.ctrlKey && !e.metaKey) {
    const isEditable =
      activeEl?.isContentEditable ||
      activeTag === 'SELECT' ||
      activeTag === 'TEXTAREA' ||
      (activeTag === 'INPUT' && activeEl !== seekSlider && activeEl !== volSlider);
    if (isEditable) return;
    e.preventDefault();
    seekBySection(e.key === 'ArrowLeft' ? -1 : 1);
  }
});

// Touch swipe (matches ← / → section navigation) & native long-press text selection on mobile
let touchSwipeStart = null;
let longPressTimer = null;
let longPressOrigin = null;
let touchCancelCleanupTimer = null;
let suppressClickUntil = 0;

function hasActiveTextSelection() {
  const sel = window.getSelection?.();
  return Boolean(sel && !sel.isCollapsed);
}

function clearMobileSelectableMode() {
  document.querySelectorAll('.text-selectable').forEach(el => el.classList.remove('text-selectable'));
}

function cancelLongPressTimer() {
  if (longPressTimer) {
    clearTimeout(longPressTimer);
    longPressTimer = null;
  }
  longPressOrigin = null;
}

document.addEventListener('click', (e) => {
  if (Date.now() < suppressClickUntil) {
    e.preventDefault();
    e.stopPropagation();
  }
}, true);

document.addEventListener('selectionchange', () => {
  if (!hasActiveTextSelection()) {
    clearMobileSelectableMode();
  }
});

document.addEventListener('touchstart', (e) => {
  cancelLongPressTimer();
  if (touchCancelCleanupTimer) {
    clearTimeout(touchCancelCleanupTimer);
    touchCancelCleanupTimer = null;
  }
  const hasSel = hasActiveTextSelection();
  if (e.touches.length !== 1 || settingsModal.classList.contains('open') || hasSel) {
    touchSwipeStart = null;
    return;
  }
  clearMobileSelectableMode();
  const targetEl = e.target;
  const touch = e.touches[0];

  // Unlock native user-select after 180ms stationary hold — after quick taps (<150ms)
  // but before OS native long-press (~400-500ms) so native selection handles appear first try.
  const selectableContainer = targetEl?.closest?.('.seg-card, .stage-text-scroll');
  if (selectableContainer && !targetEl?.closest?.('input, select, textarea, button, a')) {
    longPressOrigin = { x: touch.clientX, y: touch.clientY };
    longPressTimer = setTimeout(() => {
      longPressTimer = null;
      selectableContainer.classList.add('text-selectable');
      void selectableContainer.offsetWidth;
    }, 180);
  }

  if (!audio.src) {
    touchSwipeStart = null;
    return;
  }
  if (targetEl?.closest?.('input, select, textarea, button, a, .modal-card')) {
    touchSwipeStart = null;
    return;
  }
  if (touch.clientX < 24 || touch.clientX > window.innerWidth - 24) {
    touchSwipeStart = null;
    return;
  }
  touchSwipeStart = {
    x: touch.clientX,
    y: touch.clientY,
    time: Date.now()
  };
}, { passive: true });

document.addEventListener('touchmove', (e) => {
  if (e.touches.length !== 1) {
    cancelLongPressTimer();
    if (!hasActiveTextSelection()) clearMobileSelectableMode();
    touchSwipeStart = null;
    return;
  }
  if (longPressOrigin) {
    const touch = e.touches[0];
    if (Math.hypot(touch.clientX - longPressOrigin.x, touch.clientY - longPressOrigin.y) > 10) {
      cancelLongPressTimer();
      if (!hasActiveTextSelection()) clearMobileSelectableMode();
    }
  }
}, { passive: true });

document.addEventListener('touchcancel', () => {
  cancelLongPressTimer();
  touchSwipeStart = null;
  // Chrome fires touchcancel right as native long-press selection takes over;
  // only re-lock if no selection actually started.
  touchCancelCleanupTimer = setTimeout(() => {
    touchCancelCleanupTimer = null;
    if (!hasActiveTextSelection()) clearMobileSelectableMode();
  }, 200);
}, { passive: true });

document.addEventListener('touchend', (e) => {
  cancelLongPressTimer();
  if (hasActiveTextSelection()) {
    suppressClickUntil = Date.now() + 400;
    touchSwipeStart = null;
    return;
  }
  clearMobileSelectableMode();
  if (!touchSwipeStart || !e.changedTouches.length) {
    touchSwipeStart = null;
    return;
  }
  const start = touchSwipeStart;
  touchSwipeStart = null;
  const touch = e.changedTouches[0];
  const dx = touch.clientX - start.x;
  const dy = touch.clientY - start.y;
  const dt = Date.now() - start.time;
  if (dt <= 700 && Math.abs(dx) >= 56 && Math.abs(dx) > Math.abs(dy) * 1.6) {
    suppressClickUntil = Date.now() + 350;
    seekBySection(dx < 0 ? 1 : -1);
  }
}, { passive: true });

audio.addEventListener('waiting', () => {
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
});
audio.addEventListener('canplay', () => {
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
});
audio.addEventListener('playing', () => {
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
});
audio.addEventListener('play', () => {
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
  syncTimelineUi();
});
audio.addEventListener('pause', () => {
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
  syncTimelineUi();
});
audio.addEventListener('ended', () => {
  if (!isLiveMode) {
    syncTvPlayPauseBtn();
    syncPlayPauseButtonUi();
  }
});
audio.addEventListener('loadedmetadata', () => {
  syncTvPlayPauseBtn();
  syncTimelineUi();
});
audio.addEventListener('progress', syncTimelineUi);

seekSlider.addEventListener('input', () => {
  const dur = getEffectiveDuration();
  const windowStart = isLiveMode ? getLiveWindowStartSec(dur) : 0;
  const windowEnd = isLiveMode ? getLiveEdgeSec(dur) : dur;
  const relDur = Math.max(0, windowEnd - windowStart);
  if (relDur <= 0.1) return;
  isSeeking = true;
  seekSlider.max = relDur;
  const val = Math.min(relDur, Math.max(0, parseFloat(seekSlider.value) || 0));
  seekSlider.value = val;
  const safeRelMax = Math.max(0, Math.min(relDur, getMaxSafeLiveSeekSec(dur) - windowStart));
  seekSlider.classList.toggle('is-live-edge', isLiveMode && !audio.paused && val >= safeRelMax - 1.5);
  updateSeekTrackFill();
  playerTime.textContent = `${fmtTime(val)} / ${fmtTime(relDur)}`;
});
seekSlider.addEventListener('change', () => {
  const dur = getEffectiveDuration();
  const windowStart = isLiveMode ? getLiveWindowStartSec(dur) : 0;
  const windowEnd = isLiveMode ? getLiveEdgeSec(dur) : dur;
  const relDur = Math.max(0, windowEnd - windowStart);
  if (relDur > 0.1) {
    const rawVal = Math.min(relDur, Math.max(0, parseFloat(seekSlider.value) || 0));
    if (isLiveMode) {
      const readyEnd = getContiguousReadyEndSec();
      const safeMaxSession = getMaxSafeLiveSeekSec(readyEnd);
      const rawTargetSession = windowStart + rawVal;
      let targetSession;
      if (rawVal >= relDur - 1.5) {
        targetSession = Math.max(
          windowStart,
          Math.min(readyEnd - 0.25, Math.max(safeMaxSession, getPlaybackSessionSec()))
        );
        userSeekedBackInLive = false;
      } else {
        const maxSeek = Math.max(safeMaxSession, Math.min(readyEnd - 0.25, getPlaybackSessionSec()));
        targetSession = Math.max(windowStart, Math.min(rawTargetSession, maxSeek));
        userSeekedBackInLive = targetSession < safeMaxSession - 1.5;
      }
      waitingForLiveTranslation = false;
      seekToSessionTime(targetSession, null, !audio.paused);
      syncActiveLiveCardToPlayback();
    } else {
      audio.currentTime = rawVal;
    }
  }
  isSeeking = false;
  syncTimelineUi();
  if (document.body.classList.contains('tv-strip-mode')) {
    revealTvStripControls(3000);
  }
});

const SVG_VOL_ON = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" fill="currentColor"/><path d="M15.5 8.5a5 5 0 0 1 0 7"/><path d="M19 5a10 10 0 0 1 0 14"/></svg>';
const SVG_VOL_MUTED = '<svg width="15" height="15" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2.1" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true"><polygon points="11 5 6 9 2 9 2 15 6 15 11 19 11 5" fill="currentColor"/><line x1="23" y1="9" x2="17" y2="15"/><line x1="17" y1="9" x2="23" y2="15"/></svg>';

function syncMuteIcon() {
  btnMute.innerHTML = audio.muted ? SVG_VOL_MUTED : SVG_VOL_ON;
}

function updateVolTrackFill() {
  const val = audio.muted ? 0 : (parseFloat(volSlider.value) || 0);
  const pct = Math.max(0, Math.min(100, val * 100));
  const fillInk = getThemeCssVar('--control-ink', '#ffffff');
  const trackBg = getThemeCssVar('--track-bg', '#1e293b');
  volSlider.style.background = `linear-gradient(to right, ${fillInk} ${pct}%, ${trackBg} ${pct}%)`;
}

// Restore volume & mute state from localStorage
const savedVol = storageGet('irish_dvr_volume');
const savedMuted = storageGet('irish_dvr_muted') === 'true';
if (savedVol !== null && isFinite(parseFloat(savedVol))) {
  const v = Math.max(0, Math.min(1, parseFloat(savedVol)));
  audio.volume = v;
  volSlider.value = String(v);
}
audio.muted = savedMuted || audio.volume === 0;
syncMuteIcon();
slidersReady = true;
updateSeekTrackFill();
updateVolTrackFill();

btnMute.addEventListener('click', () => {
  audio.muted = !audio.muted;
  storageSet('irish_dvr_muted', String(audio.muted));
  syncMuteIcon();
  updateVolTrackFill();
  if (document.body.classList.contains('tv-strip-mode')) {
    btnMute.blur();
    revealTvStripControls(3000);
  }
});
volSlider.addEventListener('input', () => {
  const v = parseFloat(volSlider.value);
  audio.volume = v;
  audio.muted = v === 0;
  storageSet('irish_dvr_volume', String(v));
  storageSet('irish_dvr_muted', String(audio.muted));
  syncMuteIcon();
  updateVolTrackFill();
  if (document.body.classList.contains('tv-strip-mode')) {
    revealTvStripControls(3000);
  }
});

audio.addEventListener('timeupdate', () => {
  const t = getPlaybackSessionSec();
  if (isLiveMode) {
    if (t > liveHighWaterSec) liveHighWaterSec = t;
    const readyEnd = getContiguousReadyEndSec();
    const firstReadyStart = getFirstReadyStartSec();
    if (liveHasStartedOnce && !audio.paused && firstReadyStart > 0 && t < firstReadyStart - 0.5) {
      seekToSessionTime(firstReadyStart + 0.1, null, true);
      syncActiveLiveCardToPlayback();
      syncTimelineUi();
      return;
    }
    if (readyEnd <= liveStreamBaseSec + 0.1 || t >= readyEnd - 0.12) {
      if (readyEnd > liveStreamBaseSec + 0.1 && t > readyEnd - 0.08) {
        audio.currentTime = Math.max(0, readyEnd - liveStreamBaseSec - 0.08);
      }
      if (!audio.paused) {
        waitingForLiveTranslation = true;
        liveAutoAdvance = true;
        audio.pause();
        syncTvPlayPauseBtn();
        syncPlayPauseButtonUi();
        syncTimelineUi();
      }
      return;
    }
  }
  syncTimelineUi();

  if (loopCurrent && currentIdx >= 0 && segments[currentIdx]) {
    if (t >= segments[currentIdx].end) {
      seekToSessionTime(segments[currentIdx].start, segments[currentIdx], false);
      return;
    }
  }

  const foundIdx = segments.findIndex(s => t >= s.start && t < s.end);
  if (foundIdx !== -1 && foundIdx !== currentIdx) {
    setActiveIndex(foundIdx, true);
  }

  // Highlight the currently spoken word in the active transcript card (and in TV Strip stage if open)
  const isTvStrip = document.body.classList.contains('tv-strip-mode');
  const activeCard = findCardForIndex(currentIdx);
  const wordContainer = isTvStrip ? stageGa : (activeCard ? activeCard.querySelector('.seg-ga') : null);
  if (wordContainer) {
    const words = wordContainer.querySelectorAll('span.word');
    let activeWordEl = null;
    words.forEach(w => {
      const ws = parseFloat(w.dataset.start);
      const we = parseFloat(w.dataset.end);
      const isCurrent = t >= ws && t <= we;
      w.classList.toggle('current-word', isCurrent);
      if (isCurrent) activeWordEl = w;
    });

    if (activeWordEl && activeWordEl !== lastActiveWordEl) {
      lastActiveWordEl = activeWordEl;
      if (isTvStrip) {
        const stageScroll = document.querySelector('.stage-text-scroll');
        if (stageScroll && stageScroll.scrollHeight > stageScroll.clientHeight) {
          const boxRect = stageScroll.getBoundingClientRect();
          const wordRect = activeWordEl.getBoundingClientRect();
          const relTop = wordRect.top - boxRect.top;
          const relBottom = wordRect.bottom - boxRect.top;
          if (relBottom > stageScroll.clientHeight * 0.6 || relTop < 8) {
            const targetScroll = stageScroll.scrollTop + relTop - stageScroll.clientHeight * 0.35;
            stageScroll.scrollTo({
              top: Math.max(0, targetScroll),
              behavior: 'smooth'
            });
          }
        }
      }
    }
  }
});

// Controls
document.getElementById('speedSelect').addEventListener('change', (e) => {
  audio.playbackRate = parseFloat(e.target.value);
  if (document.body.classList.contains('tv-strip-mode')) {
    e.target.blur();
    revealTvStripControls(3000);
  }
});

// TV Strip Mode toggle (keeps same button in the exact top-right header location)
const btnTvStrip = document.getElementById('btnTvStrip');
let tvControlsHideTimer = null;

function hideTvStripControls() {
  if (tvControlsHideTimer) {
    clearTimeout(tvControlsHideTimer);
    tvControlsHideTimer = null;
  }
  document.body.classList.remove('tv-controls-visible');
}

function revealTvStripControls(delayMs = 4500) {
  if (!document.body.classList.contains('tv-strip-mode')) return;
  document.body.classList.add('tv-controls-visible');
  if (tvControlsHideTimer) clearTimeout(tvControlsHideTimer);
  tvControlsHideTimer = setTimeout(() => {
    if (isSeeking) {
      revealTvStripControls(2000);
      return;
    }
    const active = document.activeElement;
    if (active && (active === btnTvStrip || dvrControlsBar.contains(active))) {
      active.blur();
    }
    document.body.classList.remove('tv-controls-visible');
  }, delayMs);
}

document.addEventListener('mousemove', () => revealTvStripControls(4500), { passive: true });
document.addEventListener('touchstart', () => revealTvStripControls(4500), { passive: true });
document.addEventListener('mouseleave', () => revealTvStripControls(1500));

stageWrapper.addEventListener('click', (e) => {
  if (!document.body.classList.contains('tv-strip-mode')) return;
  if (!audio.src || hasActiveTextSelection()) return;
  if (e.target.closest('.dvr-controls, #btnTvStrip, span.word')) return;
  e.preventDefault();
  if (audio.paused) {
    resumeLivePlayback();
  } else {
    waitingForLiveTranslation = false;
    liveAutoAdvance = false;
    audio.pause();
  }
  revealTvStripControls(3000);
});

stageWrapper.addEventListener('dblclick', (e) => {
  if (!document.body.classList.contains('tv-strip-mode')) return;
  if (!audio.src) return;
  if (e.target.closest('.dvr-controls, #btnTvStrip')) return;
  e.preventDefault();
  window.getSelection?.()?.removeAllRanges();
  const sections = getNavigableSections();
  const current = getPlaybackSessionSec();
  const sec = sections.find(s => current >= s.start && current < s.end) || sections[currentIdx] || sections[0];
  if (sec) {
    waitingForLiveTranslation = false;
    playSegmentAtOffset(sec.startIdx, sec.start > 0 ? sec.start + 0.05 : 0);
    revealTvStripControls(3000);
  }
});

let enteredFullscreenForTvStrip = false;
let autoEnteredTvStripByRotate = false;
let dismissedAutoTvStripInLandscape = false;
let pendingRotateNativeFullscreen = false;
const mobileLandscapeMedia = window.matchMedia
  ? window.matchMedia('(pointer: coarse) and (orientation: landscape) and (max-height: 540px)')
  : null;

function isMobileLandscape() {
  if (mobileLandscapeMedia) return mobileLandscapeMedia.matches;
  return window.innerWidth > window.innerHeight && window.innerHeight <= 540;
}

function setPendingRotateFullscreen(pending) {
  pendingRotateNativeFullscreen = Boolean(pending);
  document.body.classList.toggle('tv-fs-pending', pendingRotateNativeFullscreen && !document.fullscreenElement);
}

function requestNativeFullscreenQuiet({ allowPendingHint = false } = {}) {
  const rootEl = document.documentElement;
  const reqFs = rootEl.requestFullscreen || rootEl.webkitRequestFullscreen;
  if (!reqFs || document.fullscreenElement) {
    setPendingRotateFullscreen(false);
    return;
  }
  const markPending = () => {
    if (allowPendingHint && autoEnteredTvStripByRotate && document.body.classList.contains('tv-strip-mode')) {
      setPendingRotateFullscreen(true);
    }
  };
  try {
    let p;
    try {
      p = reqFs.call(rootEl, { navigationUI: 'hide' });
    } catch {
      p = reqFs.call(rootEl);
    }
    if (p && typeof p.then === 'function') {
      p.then(() => {
        setPendingRotateFullscreen(false);
      }).catch(markPending);
    } else {
      setTimeout(() => {
        if (!document.fullscreenElement) markPending();
      }, 120);
    }
  } catch {
    markPending();
  }
}

function enterTvStripMode({ fromAutoRotate = false } = {}) {
  enteredFullscreenForTvStrip = false;
  autoEnteredTvStripByRotate = Boolean(fromAutoRotate);
  setPendingRotateFullscreen(false);
  document.body.classList.add('tv-strip-mode');
  btnTvStrip.innerHTML = `${ICONS.close}<span>Exit TV Strip</span>`;
  btnTvStrip.title = 'Exit TV Strip mode (or press Esc)';
  btnTvStrip.blur();
  syncTvPlayPauseBtn();
  updateSeekTrackFill();
  updateVolTrackFill();
  revealTvStripControls(fromAutoRotate ? 2500 : 4500);
  requestNativeFullscreenQuiet({ allowPendingHint: fromAutoRotate });
}

function exitTvStripMode({ manual = false } = {}) {
  hideTvStripControls();
  enteredFullscreenForTvStrip = false;
  autoEnteredTvStripByRotate = false;
  setPendingRotateFullscreen(false);
  if (manual && isMobileLandscape()) {
    dismissedAutoTvStripInLandscape = true;
  }
  document.body.classList.remove('tv-strip-mode');
  btnTvStrip.innerHTML = `${ICONS.tv}<span>TV Strip</span>`;
  btnTvStrip.title = 'Open dedicated under-TV / companion subtitle view';
  if (document.fullscreenElement && document.exitFullscreen) {
    document.exitFullscreen().catch(() => {});
  }
  updateSeekTrackFill();
  updateVolTrackFill();
}

function syncOrientationTvStrip() {
  const landscape = isMobileLandscape();
  if (!landscape) {
    dismissedAutoTvStripInLandscape = false;
    setPendingRotateFullscreen(false);
    if (autoEnteredTvStripByRotate && document.body.classList.contains('tv-strip-mode')) {
      exitTvStripMode({ manual: false });
    }
    return;
  }
  const hasActiveBroadcast = isLiveMode ? liveHasStartedOnce : (Boolean(audio.src) || segments.length > 0);
  if (
    hasActiveBroadcast &&
    !dismissedAutoTvStripInLandscape &&
    !settingsModal.classList.contains('open') &&
    !document.body.classList.contains('tv-strip-mode')
  ) {
    enterTvStripMode({ fromAutoRotate: true });
  }
}

if (mobileLandscapeMedia) {
  if (typeof mobileLandscapeMedia.addEventListener === 'function') {
    mobileLandscapeMedia.addEventListener('change', syncOrientationTvStrip);
  } else if (typeof mobileLandscapeMedia.addListener === 'function') {
    mobileLandscapeMedia.addListener(syncOrientationTvStrip);
  }
}
window.addEventListener('orientationchange', () => {
  setTimeout(syncOrientationTvStrip, 120);
});
window.addEventListener('resize', syncOrientationTvStrip);

// First tap after rotating to landscape enters native fullscreen cleanly without pausing playback
document.addEventListener('click', (e) => {
  if (
    !pendingRotateNativeFullscreen ||
    !document.body.classList.contains('tv-strip-mode') ||
    e.target.closest('#btnTvStrip')
  ) {
    return;
  }
  setPendingRotateFullscreen(false);
  requestNativeFullscreenQuiet({ allowPendingHint: false });
  if (!e.target.closest('.dvr-controls, span.word')) {
    e.preventDefault();
    e.stopPropagation();
    revealTvStripControls(2500);
  }
}, true);

btnTvStrip.addEventListener('click', () => {
  if (document.body.classList.contains('tv-strip-mode')) {
    exitTvStripMode({ manual: true });
  } else {
    dismissedAutoTvStripInLandscape = false;
    enterTvStripMode({ fromAutoRotate: false });
  }
});
document.addEventListener('fullscreenchange', () => {
  if (document.fullscreenElement) {
    setPendingRotateFullscreen(false);
    if (document.body.classList.contains('tv-strip-mode')) {
      enteredFullscreenForTvStrip = true;
    }
  } else if (enteredFullscreenForTvStrip) {
    enteredFullscreenForTvStrip = false;
    if (document.body.classList.contains('tv-strip-mode')) {
      exitTvStripMode({ manual: true });
    }
  }
});
document.addEventListener('keydown', (e) => {
  if (e.key === 'Escape') {
    if (settingsModal.classList.contains('open')) {
      closeSettingsModal();
      return;
    }
    if (document.body.classList.contains('tv-strip-mode')) {
      exitTvStripMode({ manual: true });
    }
  }
});

// Verify API Key & Update Token Usage + Remaining Quota
const keyStatusBox = document.getElementById('keyStatusBox');
const headerTokenPill = document.getElementById('headerTokenPill');
const hdrTokensUsed = document.getElementById('hdrTokensUsed');
const hdrTokensLeft = document.getElementById('hdrTokensLeft');
const hdrGeminiTokens = document.getElementById('hdrGeminiTokens');
const hdrGeminiReqs = document.getElementById('hdrGeminiReqs');

function updateGeminiUsageUi(gUsage) {
  if (!gUsage) return;
  hdrGeminiTokens.textContent = Number(gUsage.totalTokens || 0).toLocaleString();
  const modelShort = (gUsage.activeModel || 'flash-lite').replace(/^gemini-|-preview.*$/g, '');
  hdrGeminiReqs.textContent = `${Number(gUsage.requestsToday || 0).toLocaleString()} calls today · Last: ${modelShort}`;
}

fetch('/api/gemini/usage')
  .then((r) => (r.ok ? r.json() : null))
  .then((g) => { if (g) updateGeminiUsageUi(g); })
  .catch(() => {});

function renderServerConfigStatus() {
  if (!serverConfig.hasAbairKey && keyStatusBox) {
    keyStatusBox.classList.add('visible');
    keyStatusBox.innerHTML = `<div style="display:flex;align-items:center;gap:6px"><span class="status-inline-icon is-err" style="margin-top:0">${ICONS.alert}</span><span>ABAIR API not configured on server.</span></div>`;
  }
  if (geminiEnvStatus) {
    geminiEnvStatus.innerHTML = serverConfig.hasGeminiKey
      ? `Local silence filter skips dead air (0 tokens); Gemini Flash-Lite skips music and translates Irish into natural English.`
      : `<span style="display:inline-flex;align-items:center;gap:5px;color:#fca5a5"><span class="status-inline-icon is-err" style="margin-top:0">${ICONS.alert}</span><span>Gemini API not configured on server — required for Music Gate &amp; translation.</span></span>`;
  }
  const buildInfoWeb = document.getElementById('buildInfoWeb');
  const buildInfoServer = document.getElementById('buildInfoServer');
  const buildInfoPublisherRow = document.getElementById('buildInfoPublisherRow');
  const buildInfoPublisher = document.getElementById('buildInfoPublisher');
  if (buildInfoWeb) {
    const loaded = serverConfig.loadedWebBuild || serverConfig.webBuild || '—';
    const hasNewerWeb =
      serverConfig.loadedWebBuild &&
      serverConfig.webBuild &&
      serverConfig.webBuild !== serverConfig.loadedWebBuild;
    buildInfoWeb.textContent = hasNewerWeb ? `${loaded} (refresh for newer)` : loaded;
  }
  if (buildInfoServer) {
    buildInfoServer.textContent = serverConfig.serverBuild || '—';
  }
  if (buildInfoPublisherRow && buildInfoPublisher) {
    if (serverConfig.publisherBuild) {
      buildInfoPublisher.textContent = serverConfig.publisherBuild;
      buildInfoPublisherRow.style.display = 'flex';
    } else {
      buildInfoPublisherRow.style.display = 'none';
    }
  }
}

async function loadServerConfig(fromModal = false) {
  try {
    const res = await fetch('/api/config', { cache: 'no-store' });
    const data = await res.json();
    if (res.ok) {
      const webBuild = String(data.webBuild || '').trim();
      const loadedWebBuild = serverConfig.loadedWebBuild || webBuild;
      serverConfig = {
        loaded: true,
        hasAbairKey: Boolean(data.hasAbairKey),
        hasGeminiKey: Boolean(data.hasGeminiKey),
        allowPublicTranscribe: data.allowPublicTranscribe === true,
        enableLiveDvr: data.enableLiveDvr !== false,
        devReload: data.devReload === true,
        serverBuild: String(data.serverBuild || '').trim(),
        publisherBuild: String(data.publisherBuild || '').trim(),
        webBuild,
        loadedWebBuild,
      };
      renderServerConfigStatus();
      if (typeof syncBroadcastSelectionUi === 'function') syncBroadcastSelectionUi();
      if (!serverConfig.enableLiveDvr && typeof btnPlayBroadcast !== 'undefined' && btnPlayBroadcast) {
        btnPlayBroadcast.disabled = true;
        btnPlayBroadcast.title = 'Web Live DVR is disabled on this server (Android HLS mode)';
        setPresetProgress('❌ Web Live DVR is disabled on this server. Use the Clois Gaeilge Android app for live listening.', 0);
      }
      if (serverConfig.devReload && !devReloadSource && typeof EventSource !== 'undefined') {
        devReloadSource = new EventSource('/api/dev/reload');
        devReloadSource.onmessage = (e) => {
          if (e.data === 'reload') location.reload();
        };
        devReloadSource.onerror = () => {
          if (devReloadSource && devReloadSource.readyState === EventSource.CLOSED) {
            devReloadSource.close();
            devReloadSource = null;
          }
        };
      }
      if (!fromModal && serverConfig.hasAbairKey) {
        refreshTokenUsage(true);
      }
    }
  } catch {}
}

async function refreshTokenUsage(silent = false) {
  if (!silent) {
    keyStatusBox.classList.add('visible');
    keyStatusBox.textContent = 'Checking server ABAIR API v4 quota...';
  }
  try {
    const res = await fetch('/api/abair/status', { method: 'GET' });
    const data = await res.json();
    if (res.ok && (data.status || data.daily_cap !== undefined || data.tokens_spent_today !== undefined)) {
      const tier = (data.type || data.tier || 'Basic').toString().toUpperCase();
      const st = data.status || 'active';
      const rawSpent = Number(data.tokens_spent_today ?? data.tokensSpentToday ?? 0);
      const rawCap = Number(data.daily_cap ?? data.dailyCap ?? 100000);
      const rawLeft = Math.max(0, rawCap - rawSpent);
      const usedPct = rawCap > 0 ? Math.min(100, Math.round((rawSpent / rawCap) * 100)) : 0;
      const leftPct = Math.max(0, 100 - usedPct);
      const isLowQuota = rawLeft <= 0 || rawLeft < rawCap * 0.15 || (st && !/^(active|ok)$/i.test(st));
      const leftMinutesEst = Math.floor(rawLeft / (64 * 60));

      const spentStr = escapeHtml(rawSpent.toLocaleString());
      const capStr = escapeHtml(rawCap.toLocaleString());
      const leftStr = escapeHtml(rawLeft.toLocaleString());
      const safeTier = escapeHtml(tier);
      const safeSt = escapeHtml(st);
      const desc = data.description ? ` · <i>${escapeHtml(data.description)}</i>` : '';

      keyStatusBox.classList.add('visible');
      keyStatusBox.innerHTML =
        `<div style="display:flex;align-items:center;gap:6px"><span class="status-inline-icon is-ok" style="margin-top:0">${ICONS.cached}</span><span><b>ABAIR API v4 (${safeTier})</b> · Status: <b>${safeSt}</b>${desc}</span></div>` +
        `<div style="margin-top:6px;display:flex;justify-content:space-between;gap:8px">` +
          `<span>Used today: <b>${spentStr}</b></span>` +
          `<span style="color:${isLowQuota ? '#f87171' : 'var(--accent)'}">Left today: <b>${leftStr}</b> (${leftPct}% · ~${leftMinutesEst}m)</span>` +
        `</div>` +
        `<div style="font-size:0.73rem;color:var(--text-muted);margin-top:2px">Daily cap: ${capStr} tokens (resets at Midnight UTC)</div>` +
        `<div class="quota-bar-wrap"><div class="quota-bar-fill" style="width:${leftPct}%;background:${isLowQuota ? '#ef4444' : 'var(--accent)'}"></div></div>`;

      headerTokenPill.classList.add('visible');
      headerTokenPill.classList.toggle('low-quota', isLowQuota);
      document.getElementById('btnOpenSettings')?.classList.toggle('low-quota', isLowQuota);
      hdrTokensUsed.textContent = `${rawSpent.toLocaleString()} (${usedPct}%)`;
      hdrTokensLeft.textContent = `${rawLeft.toLocaleString()} (~${leftMinutesEst}m)`;
    } else {
      const errMsg = data?.message || data?.error || 'Quota check failed';
      if (res.status === 429 || res.status === 402 || /quota|daily.?cap|token.?limit|exhausted|limit/i.test(errMsg)) {
        headerTokenPill.classList.add('low-quota');
        document.getElementById('btnOpenSettings')?.classList.add('low-quota');
      }
      if (!silent) {
        keyStatusBox.classList.add('visible');
        keyStatusBox.innerHTML = `<div style="display:flex;align-items:center;gap:6px"><span class="status-inline-icon is-err" style="margin-top:0">${ICONS.alert}</span><span>${escapeHtml(errMsg)}</span></div>`;
      }
    }
  } catch (e) {
    if (!silent) {
      keyStatusBox.classList.add('visible');
      keyStatusBox.innerHTML = `<div style="display:flex;align-items:center;gap:6px"><span class="status-inline-icon is-err" style="margin-top:0">${ICONS.alert}</span><span>Error checking quota: ${escapeHtml(e?.message || 'Unknown error')}</span></div>`;
    }
  }
}

loadServerConfig();

// Preset status box right inside the top card
const presetStatusBox = document.getElementById('presetStatusBox');
const presetStatusText = document.getElementById('presetStatusText');
const presetProgressFill = document.getElementById('presetProgressFill');
const btnPlayBroadcast = document.getElementById('btnPlayBroadcast');
syncPlayPauseButtonUi();

function setPresetProgress(msg, pct) {
  const clamped = Math.max(0, Math.min(100, pct));
  const working = clamped > 0 && clamped < 100;
  presetStatusBox.classList.add('visible');
  presetStatusBox.classList.toggle('is-loading', working);
  presetStatusBox.classList.toggle('is-live', isLiveMode);
  const raw = String(msg || '');
  const cleanMsg = raw
    .replace(/^🔴\s*/u, '')
    .replace(/^(?:✅|❌|⏳|🎵|🎙️|⚠️)\s*/gu, '')
    .replace(/(?:🎵|🎙️)\s*/gu, '')
    .trim();

  presetStatusText.innerHTML = '';
  if (raw.startsWith('🔴 ')) {
    const dot = document.createElement('span');
    dot.className = 'live-dot';
    presetStatusText.appendChild(dot);
  } else if (raw.startsWith('✅ ')) {
    const ic = document.createElement('span');
    ic.className = 'status-inline-icon is-ok';
    ic.innerHTML = ICONS.cached;
    presetStatusText.appendChild(ic);
  } else if (raw.startsWith('❌ ')) {
    const ic = document.createElement('span');
    ic.className = 'status-inline-icon is-err';
    ic.innerHTML = ICONS.alert;
    presetStatusText.appendChild(ic);
    presetStatusBox.closest('details.broadcast-details')?.setAttribute('open', '');
  }
  const txt = document.createElement('span');
  txt.textContent = cleanMsg;
  presetStatusText.appendChild(txt);

  presetProgressFill.classList.toggle('is-loading', !isLiveMode && working);
  presetProgressFill.style.width = `${clamped}%`;
  if (presetProgressFill.parentElement) {
    presetProgressFill.parentElement.style.display = (!isLiveMode && working) ? 'block' : 'none';
  }
}

function syncBroadcastSelectionUi() {
  const infoBox = document.getElementById('channelInfoBox');
  if (!infoBox) return;

  const safeTrLabel = escapeHtml('Gemini API');
  const configuredSec = escapeHtml(isLiveMode ? liveChunkDurationSec : getConfiguredLiveChunkSec());
  const listenersRow = isLiveMode && liveViewerCount > 0
    ? `<div class="info-kv-row"><span class="info-kv-label">Listeners</span><span class="info-kv-val is-accent">${escapeHtml(liveViewerCount)} connected (1x shared)</span></div>`
    : '';
  infoBox.innerHTML =
    `<div class="live-mode-row"><span class="info-kv-label">Mode</span><span class="live-mode-tag"><span class="live-dot"></span>24/7 Live Radio Stream</span></div>` +
    listenersRow +
    `<div class="info-kv-row"><span class="info-kv-label">Chunk Size</span><span class="info-kv-val">${configuredSec}s slices</span></div>` +
    `<div class="info-kv-row"><span class="info-kv-label">Gates</span><span class="info-kv-val is-accent">Local silence + Gemini music</span></div>` +
    `<div class="info-kv-row"><span class="info-kv-label">ASR Model</span><span class="info-kv-val">ABAIR API (Speech only)</span></div>` +
    `<div class="info-kv-row"><span class="info-kv-label">Translator</span><span class="info-kv-val">${safeTrLabel}</span></div>` +
    `<div class="info-kv-row"><span class="info-kv-label">Token Cost</span><span class="info-kv-val is-muted">64 ABAIR tok/s on speech</span></div>`;
}
syncBroadcastSelectionUi();

// Unified ▶ Play button for 24/7 Live RTÉ Raidió na Gaeltachta DVR stream
const liveBadge = document.getElementById('liveBadge');

// If the browser reaches the end of the growing DVR file before the next 6s append lands, resume smoothly on the next poll
audio.addEventListener('ended', () => {
  if (!isLiveMode) return;
  if (loopCurrent && currentIdx >= 0 && segments[currentIdx]) {
    seekToSessionTime(segments[currentIdx].start, segments[currentIdx], true);
    return;
  }
  waitingForLiveTranslation = true;
  liveAutoAdvance = true;
  syncTvPlayPauseBtn();
  syncPlayPauseButtonUi();
});

async function stopLiveModeClient(notifyServer = true) {
  isLiveMode = false;
  liveSessionId = 0;
  liveJoinedExisting = false;
  liveStreamFromSeq = -1;
  liveStreamBaseSec = 0;
  liveViewerCount = 0;
  liveAutoAdvance = false;
  waitingForLiveTranslation = false;
  liveHasStartedOnce = false;
  liveBufferHoldUntil = 0;
  liveChunkDurationSec = getConfiguredLiveChunkSec();
  liveScrubWindowSec = DEFAULT_LIVE_SCRUB_WINDOW_SEC;
  liveInitialBufferSec = liveChunkDurationSec + 2;
  liveHighWaterSec = 0;
  scrolledMusicSections.clear();
  lastRenderedListMeta = null;
  if (liveEventSource) {
    try { liveEventSource.close(); } catch {}
    liveEventSource = null;
  }
  if (liveBufferResumeTimer) {
    clearTimeout(liveBufferResumeTimer);
    liveBufferResumeTimer = null;
  }
  if (liveBackgroundGraceTimer) {
    clearTimeout(liveBackgroundGraceTimer);
    liveBackgroundGraceTimer = null;
  }
  if (livePollTimer) {
    clearInterval(livePollTimer);
    livePollTimer = null;
  }
  audio.removeAttribute('src');
  audio.load();
  hideDvrControls();
  syncPlayPauseButtonUi();
  syncTvPlayPauseBtn();
  syncTimelineUi();
  syncEngineBadge('abair');
  syncBroadcastSelectionUi();
  liveBadge.textContent = 'RnaG DVR Prototype';
  liveBadge.style.background = '';
  liveBadge.style.color = '';
  liveBadge.style.borderColor = '';
  if (notifyServer) {
    try {
      await fetch(`/api/live/stop?cid=${encodeURIComponent(liveClientId)}`, {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ clientId: liveClientId, explicit: true })
      });
    } catch {}
  }
}

function sendLiveStopBeacon(unload = false) {
  if (liveStopBeaconSent) return;
  liveStopBeaconSent = true;
  const url = `/api/live/stop?cid=${encodeURIComponent(liveClientId)}${unload ? '&unload=1' : ''}`;
  if (navigator.sendBeacon && navigator.sendBeacon(url)) {
    return;
  }
  try {
    fetch(url, {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ clientId: liveClientId, explicit: !unload, unload }),
      keepalive: true
    }).catch(() => {});
  } catch {}
}

// Pause live subtitle generation after a 30s background grace period (allows quick notification/tab checks)
document.addEventListener('visibilitychange', () => {
  if (document.hidden && isLiveMode) {
    if (!liveBackgroundGraceTimer) {
      liveBackgroundGraceTimer = setTimeout(() => {
        liveBackgroundGraceTimer = null;
        if (document.hidden && isLiveMode) {
          sendLiveStopBeacon(false);
          audio.pause();
          stopLiveModeClient(false);
          liveBadge.textContent = 'Paused (Background)';
          presetStatusBox.closest('details.broadcast-details')?.setAttribute('open', '');
          setPresetProgress('Live subtitles paused after 30s in background (0 tokens) — click Play to resume', 0);
        }
      }, BACKGROUND_SUBTITLE_GRACE_MS);
    }
  } else if (!document.hidden && liveBackgroundGraceTimer) {
    clearTimeout(liveBackgroundGraceTimer);
    liveBackgroundGraceTimer = null;
  }
});

window.addEventListener('pagehide', () => {
  if (isLiveMode) {
    sendLiveStopBeacon(true);
  }
});

window.addEventListener('beforeunload', () => {
  if (isLiveMode) {
    sendLiveStopBeacon(true);
  }
});

function syncActiveLiveCardToPlayback() {
  const t = getPlaybackSessionSec();
  const hitIdx = segments.findIndex(s => t >= s.start && t < s.end);
  if (hitIdx !== -1) {
    const prevActiveCard = findCardForIndex(currentIdx);
    currentIdx = hitIdx;
    const cardEl = findCardForIndex(currentIdx);
    if (prevActiveCard && prevActiveCard !== cardEl) {
      prevActiveCard.classList.remove('active');
    }
    if (cardEl) cardEl.classList.add('active');
    renderStageSegment(segments[currentIdx]);
  }
}

function maybeStartOrResumeLivePlayback(sessionId) {
  if (!isLiveMode || !sessionId) return;
  const nextReadyCount = segments.filter(s => s.status === 'ready').length;
  if (!(liveAutoAdvance || waitingForLiveTranslation) || !audio.paused || nextReadyCount === 0) return;

  const readyEnd = getContiguousReadyEndSec();
  const currentSessionSec = getPlaybackSessionSec();

  if (!liveHasStartedOnce) {
    // Late joiners attach cleanly to the latest ready chunk for instant live-edge playback
    const readyList = segments.filter(s => s.status === 'ready');
    const startSeg = liveJoinedExisting && readyList.length > 0
      ? readyList[readyList.length - 1]
      : readyList[0];
    if (!startSeg) return;
    const startBase = Number(startSeg.start) || 0;
    if (readyEnd < startBase + 2.0) return;

    if (liveStreamFromSeq === -1 || !audio.src) {
      liveSessionId = sessionId;
      liveStreamFromSeq = Number(startSeg.seq) || 0;
      liveStreamBaseSec = startBase;
      liveHighWaterSec = startBase;
      audio.src = buildLiveStreamUrl(liveSessionId, liveStreamFromSeq);
    }

    const needsHold = !liveJoinedExisting || (readyEnd - liveStreamBaseSec < 6);
    if (needsHold) {
      if (liveBufferHoldUntil === 0) {
        liveBufferHoldUntil = Date.now() + 2000;
        syncPlayPauseButtonUi();
        syncTvPlayPauseBtn();
        setPresetProgress('🔴 Buffering 2s live audio cushion...', 100);
        if (liveBufferResumeTimer) clearTimeout(liveBufferResumeTimer);
        liveBufferResumeTimer = setTimeout(() => {
          liveBufferResumeTimer = null;
          if (isLiveMode) maybeStartOrResumeLivePlayback(liveSessionId);
        }, 2050);
        return;
      }
      if (Date.now() < liveBufferHoldUntil) {
        return;
      }
    }

    liveInitialBufferSec = (liveChunkDurationSec || DEFAULT_LIVE_CHUNK_SEC) + 2;
    liveHasStartedOnce = true;
    revealDvrControls();
    const startIdx = segments.indexOf(startSeg);
    if (startIdx !== -1) {
      currentIdx = -1;
      setActiveIndex(startIdx, true);
    }
  } else if (readyEnd < currentSessionSec + 2.0) {
    return;
  }

  liveAutoAdvance = false;
  waitingForLiveTranslation = false;
  setActiveIndex(Math.max(0, currentIdx), true);
  syncPlayPauseButtonUi();
  syncTvPlayPauseBtn();
  safePlayAudio();
}

function applyLiveMetaUpdate(data) {
  if (typeof data.sessionId === 'number' && data.sessionId > 0) {
    liveSessionId = data.sessionId;
  }
  if (typeof data.chunkDurationSec === 'number' && data.chunkDurationSec > 0) {
    liveChunkDurationSec = data.chunkDurationSec;
  }
  if (typeof data.maxScrubWindowSec === 'number' && data.maxScrubWindowSec > 0) {
    liveScrubWindowSec = data.maxScrubWindowSec;
  }
  if (typeof data.viewerCount === 'number' && data.viewerCount !== liveViewerCount) {
    liveViewerCount = data.viewerCount;
    syncBroadcastSelectionUi();
  }
  if (typeof data.bufferedSec === 'number') {
    liveServerBufferedSec = data.bufferedSec;
    syncTimelineUi();
  }
  if (data.activeApi) {
    syncEngineBadge(data.activeApi);
  }
  if (data.geminiUsage) {
    updateGeminiUsageUi(data.geminiUsage);
  }
  if (data.statusMsg) {
    const listenerSuffix = liveViewerCount > 1 ? ` · ${liveViewerCount} listeners` : '';
    setPresetProgress(`🔴 ${data.statusMsg}${listenerSuffix}`, segments.length ? 100 : 45);
  }
}

async function handleLiveSessionEnded(data) {
  const stopReason = data?.statusMsg || data?.lastError || 'Live stream stopped';
  audio.pause();
  await stopLiveModeClient(false);
  setPresetProgress(`❌ ${stopReason}`, 0);
  if (data?.quotaExhausted) {
    headerTokenPill.classList.add('low-quota');
    document.getElementById('btnOpenSettings')?.classList.add('low-quota');
    refreshTokenUsage(true);
  }
}

async function applyLiveSnapshot(data) {
  if (!isLiveMode || !data) return;
  applyLiveMetaUpdate(data);
  if (data.quotaExhausted || data.active === false) {
    await handleLiveSessionEnded(data);
    return;
  }

  if (Array.isArray(data.chunks) && data.chunks.length > 0) {
    const getReadySig = (arr) => {
      let count = 0;
      let firstId = '';
      let lastId = '';
      for (const s of arr) {
        if (s.status === 'ready') {
          if (count === 0) firstId = String(s.id ?? s.start);
          lastId = String(s.id ?? s.start);
          count++;
        }
      }
      return `${count}:${firstId}:${lastId}`;
    };
    const prevCount = segments.length;
    const prevReadyCount = segments.filter(s => s.status === 'ready').length;
    const nextReadyCount = data.chunks.filter(s => s.status === 'ready').length;
    const prevReadySig = getReadySig(segments);
    const nextReadySig = getReadySig(data.chunks);

    if (data.chunks.length !== prevCount || nextReadyCount !== prevReadyCount || prevReadySig !== nextReadySig) {
      if (nextReadyCount > prevReadyCount && data.activeApi === 'abair') {
        refreshTokenUsage(true);
      }
      const prevActiveSeq = currentIdx >= 0 && segments[currentIdx] ? segments[currentIdx].seq : null;
      segments = data.chunks;
      if (prevActiveSeq !== null && prevActiveSeq !== undefined) {
        currentIdx = segments.findIndex(s => s.seq === prevActiveSeq);
      } else {
        currentIdx = -1;
      }
      if (prevReadySig !== nextReadySig || transcriptList.children.length === 0) {
        renderTranscriptList();
      }
      syncTimelineUi();
      syncActiveLiveCardToPlayback();
    }
    maybeStartOrResumeLivePlayback(data.sessionId || liveSessionId);
  }
}

function applyLiveChunkDelta(data) {
  if (!isLiveMode || !data || !data.chunk) return;
  let shifted = 0;
  if (typeof data.minRetainedSeq === 'number') {
    while (segments.length > 0 && (Number(segments[0].seq) || 0) < data.minRetainedSeq) {
      segments.shift();
      shifted++;
    }
    if (shifted > 0) {
      currentIdx = currentIdx >= shifted ? currentIdx - shifted : -1;
    }
  }
  const incoming = data.chunk;
  const existingIdx = segments.findIndex(s => s.seq === incoming.seq);
  const wasReady = existingIdx !== -1 && segments[existingIdx].status === 'ready';
  if (existingIdx !== -1) {
    segments[existingIdx] = incoming;
  } else {
    segments.push(incoming);
    segments.sort((a, b) => (a.seq ?? 0) - (b.seq ?? 0));
  }

  applyLiveMetaUpdate(data);
  if (!wasReady && incoming.status === 'ready' && data.activeApi === 'abair') {
    refreshTokenUsage(true);
  }
  if (shifted > 0 || incoming.status === 'ready' || transcriptList.children.length === 0) {
    renderTranscriptList();
  }
  syncTimelineUi();
  syncActiveLiveCardToPlayback();
  maybeStartOrResumeLivePlayback(data.sessionId || liveSessionId);
}

async function pollLiveDvr() {
  if (!isLiveMode) return;
  try {
    const res = await fetch(`/api/live/poll?cid=${encodeURIComponent(liveClientId)}`);
    const data = await res.json();
    if (!isLiveMode || !res.ok) return;
    await applyLiveSnapshot(data);
  } catch (e) {
    console.warn('Live poll error:', e);
  }
}

function startLiveFallbackPolling() {
  if (!isLiveMode || livePollTimer) return;
  livePollTimer = setInterval(pollLiveDvr, 2000);
  pollLiveDvr();
}

function connectLiveEvents() {
  if (liveEventSource) {
    try { liveEventSource.close(); } catch {}
    liveEventSource = null;
  }
  if (livePollTimer) {
    clearInterval(livePollTimer);
    livePollTimer = null;
  }
  if (typeof EventSource === 'undefined') {
    startLiveFallbackPolling();
    return;
  }

  const es = new EventSource(`/api/live/events?cid=${encodeURIComponent(liveClientId)}`);
  liveEventSource = es;

  es.addEventListener('snapshot', (e) => {
    if (!isLiveMode || liveEventSource !== es) return;
    try {
      applyLiveSnapshot(JSON.parse(e.data));
    } catch {}
  });
  es.addEventListener('chunk', (e) => {
    if (!isLiveMode || liveEventSource !== es) return;
    try {
      applyLiveChunkDelta(JSON.parse(e.data));
    } catch {}
  });
  es.addEventListener('status', (e) => {
    if (!isLiveMode || liveEventSource !== es) return;
    try {
      applyLiveMetaUpdate(JSON.parse(e.data));
    } catch {}
  });
  es.addEventListener('stop', (e) => {
    if (!isLiveMode || liveEventSource !== es) return;
    try {
      handleLiveSessionEnded(JSON.parse(e.data));
    } catch {
      handleLiveSessionEnded({ statusMsg: 'Live stream stopped' });
    }
  });
  es.onerror = () => {
    if (!isLiveMode || liveEventSource !== es) return;
    if (es.readyState === EventSource.CLOSED) {
      liveEventSource = null;
      startLiveFallbackPolling();
    }
  };
}

async function handleStopLiveStream() {
  if (!isLiveMode) return;
  audio.pause();
  await stopLiveModeClient(true);
  hideDvrControls();
  syncPlayPauseButtonUi();
  setPresetProgress('Stopped live stream', 0);
}

const btnStopStream = document.getElementById('btnStopStream');
if (btnStopStream) {
  btnStopStream.addEventListener('click', handleStopLiveStream);
}
const btnStopStreamBar = document.getElementById('btnStopStreamBar');
if (btnStopStreamBar) {
  btnStopStreamBar.addEventListener('click', handleStopLiveStream);
}

btnPlayBroadcast.addEventListener('click', async () => {
  if (isLiveMode) {
    if (!audio.src) return;
    if (!audio.paused || liveAutoAdvance || waitingForLiveTranslation) {
      waitingForLiveTranslation = false;
      liveAutoAdvance = false;
      audio.pause();
    } else {
      resumeLivePlayback();
    }
    syncPlayPauseButtonUi();
    syncTvPlayPauseBtn();
    return;
  }

  if (!audio.paused) {
    audio.pause();
    syncPlayPauseButtonUi();
    return;
  }

  const title = 'RTÉ Raidió na Gaeltachta Beo';
  const asrEngine = asrEngineSelect.value;

  if (serverConfig.loaded && (!serverConfig.hasGeminiKey || (asrEngine === 'abair' && !serverConfig.hasAbairKey))) {
    const missing = [];
    if (asrEngine === 'abair' && !serverConfig.hasAbairKey) missing.push('ABAIR_KEY');
    if (!serverConfig.hasGeminiKey) missing.push('GEMINI_API_KEY');
    setPresetProgress(`❌ Missing ${missing.join(' & ')} in server .env`, 0);
    openSettingsModal();
    return;
  }

  const engineLabel = asrEngine === 'gemini' ? 'Gemini API' : 'ABAIR API';
  audio.pause();
  audio.removeAttribute('src');
  audio.load();
  isLiveMode = true;
  liveStopBeaconSent = false;
  liveSessionId = 0;
  liveJoinedExisting = false;
  liveStreamFromSeq = -1;
  liveStreamBaseSec = 0;
  liveViewerCount = 0;
  liveServerBufferedSec = 0;
  userSeekedBackInLive = false;
  liveAutoAdvance = true;
  waitingForLiveTranslation = false;
  liveHasStartedOnce = false;
  liveBufferHoldUntil = 0;
  liveChunkDurationSec = getConfiguredLiveChunkSec();
  liveScrubWindowSec = DEFAULT_LIVE_SCRUB_WINDOW_SEC;
  liveInitialBufferSec = liveChunkDurationSec + 2;
  liveHighWaterSec = 0;
  segments = [];
  scrolledMusicSections.clear();
  lastRenderedListMeta = null;
  syncTimelineUi();
  syncTvPlayPauseBtn();
  currentIdx = -1;
  renderTranscriptList();

  const activeM = asrEngine === 'gemini' ? 'gemini-3.1-flash-lite' : 'ABAIR API';
  currentSourceState = {
    mode: 'live',
    modeLabel: '🔴 LIVE STREAM',
    asrModel: activeM,
    translationModel: 'Gemini API'
  };
  updateProvenanceUi();

  syncPlayPauseButtonUi();
  liveBadge.textContent = `🔴 LIVE: ${title.slice(0, 24).toUpperCase()}`;
  liveBadge.style.background = 'rgba(239, 68, 68, 0.2)';
  liveBadge.style.color = '#fca5a5';
  liveBadge.style.borderColor = '#ef4444';
  document.getElementById('appTitle').textContent = `Clois Gaeilge, Feic Gaeilge — ${title}`;

  stageSection.textContent = `🔴 LIVE STREAM · ${title.toUpperCase()} (${engineLabel.toUpperCase()})`;
  stageGa.textContent = `Ag sruthú "${title}" beo...`;
  stageEn.textContent = `Streaming "${title}" live with subtitles...`;
  stageNotes.innerHTML = '';
  hideDvrControls();
  setPresetProgress(`🔴 Starting live stream for "${title}"`, 25);

  try {
    const res = await fetch('/api/live/start', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({
        clientId: liveClientId,
        asrEngine,
        geminiModel: 'auto-lite',
        chunkDurationSec: liveChunkDurationSec
      })
    });
    const data = await res.json();
    if (!res.ok) {
      if (data?.quotaExhausted) {
        headerTokenPill.classList.add('low-quota');
        document.getElementById('btnOpenSettings')?.classList.add('low-quota');
        refreshTokenUsage(true);
      }
      throw new Error(data.error || 'Failed to start live stream');
    }
    liveSessionId = data.sessionId || 0;
    liveJoinedExisting = Boolean(data.joinedExisting);
    if (typeof data.chunkDurationSec === 'number' && data.chunkDurationSec > 0) {
      liveChunkDurationSec = data.chunkDurationSec;
      liveInitialBufferSec = liveChunkDurationSec + 2;
    }
    if (typeof data.maxScrubWindowSec === 'number' && data.maxScrubWindowSec > 0) {
      liveScrubWindowSec = data.maxScrubWindowSec;
    }
    if (typeof data.viewerCount === 'number') {
      liveViewerCount = data.viewerCount;
      syncBroadcastSelectionUi();
    }
    if (liveJoinedExisting) {
      setPresetProgress(`🔴 Joined active live stream (${liveViewerCount} listeners)`, 75);
    }
    connectLiveEvents();
  } catch (e) {
    await stopLiveModeClient(false);
    setPresetProgress(`❌ Live stream error: ${e.message}`, 0);
  }
});

// Start with a completely blank output area until the user starts a broadcast
transcriptList.innerHTML = '';
