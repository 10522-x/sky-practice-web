import {
  KEY_PC_QWERT,
  KEY_PC_SKY,
  LIMITS,
  arpeggiateChords,
  contentId,
  formatKeyLabel,
  gradeDifficulty,
  normalizeEvents,
  parseSongText,
  quantizeEvents,
  simplifyEvents,
  toPackDocument,
  toSongDocument,
  transposeEvents,
  trimLeadingSilence,
} from "./workshop-core.js";
import {
  buildDeepLink,
  buildPostcardUrl,
  decodeSpz,
  encodeSpz,
  extractSpzCode,
  parsePostcardHash,
} from "./spz-codec.js";
import { renderQrSvg } from "./qr-lite.js";
import {
  DIALECT_LABELS,
  PITCH_MODES,
  PITCH_MODE_LABELS,
  eventsToTextNotation,
  parseWildText,
} from "./text-parser.js";
import {
  arrangeMidiTo15Keys,
  createDemoMidiBuffer,
  parseMidiBuffer,
} from "./midi-arranger.js";
import {
  KEY_SIGNATURE_NAMES,
  SkyAudioSynth,
} from "./audio-synth.js";
import {
  INSTRUMENT_CATEGORIES,
  LAYER_PARTNER_IDS,
  PC_KEY_8_QWERT,
  PC_KEY_8_SKY,
  getInstrument,
  getInstrumentsByCategory,
  getKeyDisplayFor8Key,
  getMelodicInstruments,
  isValidInstrumentId,
} from "./instruments.js";
import {
  canExportWaterfallVideo,
  exportAchievementCardPng,
  exportSheetCardPng,
  exportWaterfallVideo,
  triggerDownload,
} from "./export-studio.js";
import {
  highlightSheetBeat,
  renderSheetSvg,
} from "./ui/sheet-svg.js";
import { renderSkyIcon } from "./ui/sky-icons.js";

const $ = (selector) => document.querySelector(selector);
const synth = new SkyAudioSynth();

const ROW_COLORS = ["#33f6e8", "#f4c75c", "#f29e8e"];

const DEMO_XHS_TEXT = `曲名：星海遇境小夜曲
作者：云间小光崽
BPM：96
前奏：
1 3 5 +1 | 5 3 1 0
2 4 6 +2 | 6 4 2 0
主歌：
(15) 3 5 +1 | (26) 4 6 +2
(37) 5 7 +3 | (+1 5) +2 +3 +1
副歌：
① +3 +5 ++1 | +5 +3 +1 5
(15) 3 5 +1 | (1 5 +1) - -`;

const DEMO_CHORD_SONG = {
  title: "云端晨光（治愈和弦）",
  author: "云间示例谱",
  bpm: 92,
  sections: [
    { name: "前奏", timeMs: 0 },
    { name: "主旋律", timeMs: 5200 },
    { name: "尾声", timeMs: 11200 },
  ],
  events: [
    [0, 520, 0, 4, 7], [650, 420, 9], [1300, 420, 11], [1950, 520, 4, 14],
    [2600, 520, 2, 6, 9], [3250, 420, 11], [3900, 420, 9], [4550, 520, 7],
    [5200, 540, 0, 7, 9], [5850, 420, 11], [6500, 420, 12], [7150, 560, 4, 11, 14],
    [7800, 520, 3, 7, 10], [8450, 420, 9], [9100, 420, 7], [9750, 560, 2, 6, 9],
    [10400, 620, 4, 7, 11],
    [11200, 540, 0, 4, 7], [11850, 420, 9], [12500, 420, 11], [13150, 520, 12],
    [13800, 900, 0, 4, 7, 14],
  ],
};

// ==================== Core Studio State ====================

const app = {
  centerMode: "keys", // keys | waterfall | sheet
  sheetStyle: "grid", // grid | jianpu
  dockQrMode: "spz", // spz | postcard
  theme: "dark",
  showPrelight: false, // default OFF: pure "哪里亮了点哪里"
  showScoreStrip: true,
  leftDockOpen: true,
  rightDockOpen: true,
  instCategory: "all",
  lastMelodicInstrument: "piano",
  libraryQuery: "",
  songs: [],
  selectedId: null,
  currentSpzCode: "",
  positionMs: 0,
  playing: false,
  rafId: 0,
  lastFrameAt: 0,
  nextTriggerIdx: 0,
  playbackRate: 1,
  labelStyle: "solfege",
  pcLayout: "pc-sky",
  simplifyPreview: "full",
  useCountdown: false,
  countdownVal: 0,
  countdownTimer: 0,
  loopA: null,
  loopB: null,
  waitMode: false,
  waitIdx: 0,
  waitHitKeys: new Set(),
  waitStats: { hits: 0, mistakes: 0, combo: 0, maxCombo: 0 },
  recording: false,
  recordStartWall: 0,
  recordedNotes: [],
  auditionTimers: [],
  auditionSongId: null,
  sheetSyncTimer: 0,
  cardTheme: "starlight",
  videoAbort: null,
  videoExporting: false,
  wfObserver: null,
  lastGridSignature: "",
  lastWfPadSignature: "",
  lastScoreRenderKey: "",
};

const tapState = { open: false, lineIdx: 0, cursor: 0, stamps: [], startWall: 0 };

const postcardState = {
  song: null,
  spzCode: "",
  note: "",
  by: "",
  playing: false,
  positionMs: 0,
  lastFrameAt: 0,
  nextTriggerIdx: 0,
  rafId: 0,
  waitMode: false,
  waitIdx: 0,
  waitHitKeys: new Set(),
  waitStats: { hits: 0, mistakes: 0, combo: 0, maxCombo: 0 },
  observer: null,
};

const stageState = {
  open: false,
  playing: false,
  positionMs: -900,
  lastFrameAt: 0,
  nextTriggerIdx: 0,
  rafId: 0,
  observer: null,
};

const pressedPadKeys = new Set();

// ==================== Helpers ====================

const formatSize = (bytes) => {
  if (!bytes) return "--";
  if (bytes < 1024 * 1024) return `${Math.round(bytes / 1024)} KB`;
  return `${(bytes / 1024 / 1024).toFixed(1)} MB`;
};
const compactSha = (value) => (value ? `${value.slice(0, 8)}…${value.slice(-6)}` : "--");

const formatUpdatedAt = (value) => {
  if (!value) return "--";
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) return value;
  return new Intl.DateTimeFormat("zh-CN", {
    timeZone: "Asia/Shanghai",
    year: "numeric",
    month: "2-digit",
    day: "2-digit",
    hour: "2-digit",
    minute: "2-digit",
    hour12: false,
  }).format(date).replaceAll("/", "-");
};

const formatClock = (ms) => {
  const sec = Math.max(0, Math.round(ms / 1000));
  return `${String(Math.floor(sec / 60)).padStart(2, "0")}:${String(sec % 60).padStart(2, "0")}`;
};

const escapeHtml = (value) =>
  String(value ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;");

const safeFilename = (title, suffix) =>
  `${String(title || "skypractice-song").replace(/[\\/:*?"<>|]/g, "_").trim() || "skypractice-song"}${suffix}`;

let toastTimer = 0;
function showToast(message) {
  const el = $("#toast");
  if (!el) return;
  el.textContent = message;
  el.classList.add("show");
  window.clearTimeout(toastTimer);
  toastTimer = window.setTimeout(() => el.classList.remove("show"), 2200);
}

function selectedSong() {
  return app.songs.find((s) => s.id === app.selectedId) || null;
}

function activeEventsOf(song) {
  if (!song) return [];
  if (app.simplifyPreview === "full") return song.events;
  return simplifyEvents(song.events, app.simplifyPreview);
}

function songDuration(eventsOrSong) {
  const events = Array.isArray(eventsOrSong) ? eventsOrSong : eventsOrSong?.events;
  if (!events || !events.length) return 1000;
  let maxEnd = 1000;
  for (const ev of events) {
    const end = ev.startMs + ev.durationMs;
    if (end > maxEnd) maxEnd = end;
  }
  return maxEnd;
}

function findEventIndexAt(events, posMs) {
  let lo = 0;
  let hi = events.length;
  while (lo < hi) {
    const mid = (lo + hi) >>> 1;
    if (events[mid].startMs < posMs) lo = mid + 1;
    else hi = mid;
  }
  return lo;
}

function findCurrentBeatIndex(events, posMs) {
  if (!events.length) return -1;
  let idx = findEventIndexAt(events, posMs + 15) - 1;
  if (idx < 0) idx = 0;
  if (idx >= events.length) idx = events.length - 1;
  return idx;
}

function currentActiveInstrument() {
  return synth.instrument === "mute" ? getInstrument(app.lastMelodicInstrument) : getInstrument(synth.instrument);
}

function keyDisplayText(k, style) {
  if (style === "minimal") return "";
  return formatKeyLabel(k, style);
}

function refreshIcons() {
  window.lucide?.createIcons({ attrs: { "stroke-width": 1.75 } });
}

function paintSeekbar(inputEl, value, max) {
  if (!inputEl) return;
  const pct = max > 0 ? Math.max(0, Math.min(100, (value / max) * 100)) : 0;
  const track = app.theme === "light" ? "rgba(15, 23, 42, 0.14)" : "rgba(255, 255, 255, 0.16)";
  inputEl.style.background = `linear-gradient(to right, #2dc2b5 0%, #2dc2b5 ${pct}%, ${track} ${pct}%, ${track} 100%)`;
}

// ==================== Theme & Prelight Settings ====================

function applyTheme(nextTheme) {
  app.theme = nextTheme === "light" ? "light" : "dark";
  document.documentElement.dataset.theme = app.theme;
  const metaTheme = document.querySelector('meta[name="theme-color"]');
  if (metaTheme) metaTheme.setAttribute("content", app.theme === "light" ? "#f6f8fb" : "#0d1117");
  const iconHost = $("#theme-toggle-icon");
  if (iconHost) iconHost.innerHTML = `<i data-lucide="${app.theme === "light" ? "moon" : "sun"}"></i>`;
  refreshIcons();
  try { window.localStorage.setItem("skypractice-theme", app.theme); } catch { /* ignore */ }
  const sc = $("#scrubber");
  if (sc) paintSeekbar(sc, Number(sc.value), Number(sc.max) || 1000);
  renderCenterStage();
  if (app.centerMode === "sheet") renderCenterSheet();
  if (!$("#sheet-edit-modal").hidden) renderSheetEditModalSvg();
}

function initTheme() {
  let saved = "dark";
  try {
    const v = window.localStorage.getItem("skypractice-theme");
    if (v === "light" || v === "dark") saved = v;
  } catch { /* ignore */ }
  applyTheme(saved);
}

function applyPrelight(enabled, opts = {}) {
  app.showPrelight = Boolean(enabled);
  const checkbox = $("#opt-show-prelight");
  if (checkbox) checkbox.checked = app.showPrelight;
  const stateEl = $("#opt-prelight-state");
  if (stateEl) {
    stateEl.textContent = app.showPrelight ? "开" : "关";
    stateEl.classList.toggle("on", app.showPrelight);
  }
  if (opts.persist !== false) {
    try { window.localStorage.setItem("skypractice-show-prelight", String(app.showPrelight)); } catch { /* ignore */ }
  }
  renderCenterStage();
  if (postcardState.song && !$("#postcard-modal").hidden) {
    updateTileHighlights($("#postcard-pad"), postcardState.song.events, postcardState.positionMs, null, true);
  }
  if (stageState.open) {
    const s = selectedSong();
    if (s) updateTileHighlights($("#stage-pad"), activeEventsOf(s), stageState.positionMs, null, true);
  }
}

function initPrelightSetting() {
  let saved = false;
  try {
    saved = window.localStorage.getItem("skypractice-show-prelight") === "true";
  } catch { /* ignore */ }
  applyPrelight(saved, { persist: false });
}

// ==================== Release Portal & Stats ====================

async function loadRelease() {
  let response = null;
  let fromStatic = false;
  try {
    const apiRes = await fetch("/api/release");
    const ct = (apiRes.headers.get("content-type") || "").toLowerCase();
    if (apiRes.ok && ct.includes("json")) response = apiRes;
  } catch {}
  if (!response) {
    response = await fetch("./release.json");
    fromStatic = true;
  }
  if (!response.ok) throw new Error("release unavailable");
  const data = await response.json();
  $("#release-version").textContent = `v${data.version}`;
  $("#release-updated-at").textContent = formatUpdatedAt(data.updatedAt);
  $("#release-system").textContent = data.minAndroid;
  $("#release-size").textContent = formatSize(data.size);
  $("#release-status").textContent = data.status;
  $("#release-sha").textContent = compactSha(data.sha256);
  $("#release-sha").dataset.full = data.sha256;
  if (data.downloadPath) {
    $("#download-button").href = data.downloadPath;
  } else if (fromStatic) {
    $("#download-button").href = `./downloads/${data.fileName}`;
  } else {
    $("#download-button").href = "/api/download/android";
  }

  if (data.windows) {
    const w = data.windows;
    $("#windows-version").textContent = `v${w.version}`;
    $("#windows-updated-at").textContent = formatUpdatedAt(w.updatedAt);
    $("#windows-system").textContent = w.minSystem || "Windows 10/11";
    $("#windows-size").textContent = formatSize(w.size);
    $("#windows-status").textContent = w.status || "预览版";
    $("#windows-sha").textContent = compactSha(w.sha256);
    $("#windows-sha").dataset.full = w.sha256;
    if (w.downloadPath) {
      $("#download-windows-button").href = w.downloadPath;
    } else if (fromStatic) {
      $("#download-windows-button").href = `./downloads/${w.fileName}`;
    } else {
      $("#download-windows-button").href = "/api/download/windows";
    }
  }
}

async function loadStats() {
  try {
    const response = await fetch("/api/stats");
    const ct = (response.headers.get("content-type") || "").toLowerCase();
    if (!response.ok || !ct.includes("json")) {
      $("#download-count").textContent = "未连接";
      $("#today-count").textContent = "静态托管";
      return;
    }
    const data = await response.json();
    $("#download-count").textContent = data.downloads.toLocaleString("zh-CN");
    $("#today-count").textContent = data.today.toLocaleString("zh-CN");
  } catch {
    $("#download-count").textContent = "未连接";
    $("#today-count").textContent = "静态托管";
  }
}

// ==================== IndexedDB Auto-Save & Undo ====================

const IDB_NAME = "skypractice-workshop-v2";
const IDB_STORE = "drafts";

function openDraftDb() {
  return new Promise((resolve, reject) => {
    if (!window.indexedDB) { reject(new Error("no idb")); return; }
    const req = window.indexedDB.open(IDB_NAME, 1);
    req.onupgradeneeded = () => {
      if (!req.result.objectStoreNames.contains(IDB_STORE)) req.result.createObjectStore(IDB_STORE);
    };
    req.onsuccess = () => resolve(req.result);
    req.onerror = () => reject(req.error);
  });
}

function serializeSong(song) {
  return {
    id: song.id,
    title: song.title,
    author: song.author,
    description: song.description || "",
    bpm: song.bpm ?? null,
    difficulty: song.difficulty || "unknown",
    events: song.events,
    sections: song.sections || [],
    _textMeta: song._textMeta || null,
  };
}

let saveDraftTimer = 0;
function scheduleSaveDrafts() {
  window.clearTimeout(saveDraftTimer);
  saveDraftTimer = window.setTimeout(persistDraftsNow, 450);
}

async function persistDraftsNow() {
  const payload = {
    selectedId: app.selectedId,
    songs: app.songs.map(serializeSong),
    savedAt: Date.now(),
  };
  try {
    const db = await openDraftDb();
    await new Promise((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, "readwrite");
      tx.objectStore(IDB_STORE).put(payload, "workspace");
      tx.oncomplete = resolve;
      tx.onerror = () => reject(tx.error);
    });
    db.close();
  } catch {
    try { window.localStorage.setItem(IDB_NAME, JSON.stringify(payload)); } catch { /* ignore */ }
  }
}

async function restoreDrafts() {
  let payload = null;
  try {
    const db = await openDraftDb();
    payload = await new Promise((resolve, reject) => {
      const tx = db.transaction(IDB_STORE, "readonly");
      const req = tx.objectStore(IDB_STORE).get("workspace");
      req.onsuccess = () => resolve(req.result);
      req.onerror = () => reject(req.error);
    });
    db.close();
  } catch {
    try {
      const raw = window.localStorage.getItem(IDB_NAME);
      if (raw) payload = JSON.parse(raw);
    } catch { payload = null; }
  }
  if (!payload || !Array.isArray(payload.songs) || !payload.songs.length) return;
  for (const s of payload.songs) {
    if (!s || !Array.isArray(s.events) || !s.events.length) continue;
    attachUndo(s);
    app.songs.push(s);
  }
  app.selectedId = app.songs.some((s) => s.id === payload.selectedId)
    ? payload.selectedId
    : app.songs[0]?.id || null;
}

function attachUndo(song) {
  if (!song._undo) song._undo = [];
  return song;
}

async function mutateSongEvents(song, newEvents, toastMsg, opts = {}) {
  if (!song || !Array.isArray(newEvents) || !newEvents.length) {
    showToast("曲谱不能为空");
    return false;
  }
  attachUndo(song);
  if (!opts.skipHistory) {
    song._undo.push({
      events: song.events.map((e) => ({ startMs: e.startMs, durationMs: e.durationMs, keys: [...e.keys] })),
      bpm: song.bpm,
      sections: song.sections ? song.sections.map((s) => ({ ...s })) : undefined,
    });
    if (song._undo.length > 30) song._undo.shift();
  }

  const oldId = song.id;
  song.events = normalizeEvents(newEvents);
  song.id = await contentId(song.events);
  if (app.selectedId === oldId) app.selectedId = song.id;

  app.positionMs = Math.min(app.positionMs, songDuration(song));
  app.nextTriggerIdx = findEventIndexAt(activeEventsOf(song), app.positionMs);
  resetWaitProgress();
  scheduleSaveDrafts();
  await renderStudio();
  if (toastMsg) showToast(toastMsg);
  return true;
}

async function undoSong(song) {
  if (!song) return;
  attachUndo(song);
  if (!song._undo.length) return;
  const prev = song._undo.pop();
  const oldId = song.id;
  song.events = prev.events;
  song.bpm = prev.bpm;
  song.sections = prev.sections;
  song.id = await contentId(song.events);
  if (app.selectedId === oldId) app.selectedId = song.id;
  scheduleSaveDrafts();
  await renderStudio();
  showToast("已撤销");
}

// ==================== Native HTML Key Tiles (Android KeyGuideView.kt exact cues) ====================

function buildTile15Html(prefix, labelStyle, pcLayout) {
  const pcKeys = pcLayout === "pc-qwert" ? KEY_PC_QWERT : KEY_PC_SKY;
  let html = "";
  for (let k = 0; k < 15; k += 1) {
    const main = keyDisplayText(k, labelStyle);
    const sub = labelStyle === "minimal" || labelStyle === "pc-sky" || labelStyle === "pc-qwert" ? "" : pcKeys[k];
    const aria = `第 ${k + 1} 键 ${formatKeyLabel(k, "solfege")}`;
    html += `<button type="button" class="sky-tile" data-pad="${prefix}" data-key="${k}" aria-label="${escapeHtml(aria)}">` +
      `<span class="sky-tile-main">${escapeHtml(main)}</span>` +
      (sub ? `<span class="sky-tile-sub">${escapeHtml(sub)}</span>` : "") +
      `</button>`;
  }
  return html;
}

function buildTile8Html(prefix, instId, pcLayout) {
  const pcKeys = pcLayout === "pc-qwert" ? PC_KEY_8_QWERT : PC_KEY_8_SKY;
  let html = "";
  for (let k = 0; k < 8; k += 1) {
    const disp = getKeyDisplayFor8Key(instId, k);
    const aria = `第 ${k + 1} 键 ${disp.label}`;
    html += `<button type="button" class="sky-tile" data-pad="${prefix}" data-key="${k}" aria-label="${escapeHtml(aria)}">` +
      `<span class="sky-tile-main">${escapeHtml(disp.label)}</span>` +
      `<span class="sky-tile-sub">${escapeHtml(pcKeys[k])}</span>` +
      `</button>`;
  }
  return html;
}

function ensureHeroKeyGrid() {
  const inst = currentActiveInstrument();
  const is8 = inst.keyCount === 8;
  const sig = `${is8 ? `8:${inst.id}` : "15"}|${app.labelStyle}|${app.pcLayout}`;
  if (app.lastGridSignature !== sig) {
    app.lastGridSignature = sig;
    const grid = $("#key-grid");
    grid.classList.toggle("grid-8", is8);
    grid.setAttribute("aria-label", is8 ? `${inst.name} 4×2 琴键` : "光遇 3×5 琴键");
    grid.innerHTML = is8
      ? buildTile8Html("studio", inst.id, app.pcLayout)
      : buildTile15Html("studio", app.labelStyle, app.pcLayout);
  }

  const wfSig = `15|${app.labelStyle}|${app.pcLayout}`;
  if (app.lastWfPadSignature !== wfSig) {
    app.lastWfPadSignature = wfSig;
    $("#waterfall-pad").innerHTML = buildTile15Html("waterfall", app.labelStyle, app.pcLayout);
  }
}

function updateTileHighlights(container, events, posMs, waitTargetKeys = null, forceCues = false) {
  if (!container) return;
  const active = new Set();
  const upcoming = new Set();

  if (events && events.length) {
    const shouldShowSongCues = forceCues || app.playing || app.waitMode || posMs > 0;
    if (shouldShowSongCues) {
      for (let i = 0; i < events.length; i += 1) {
        const ev = events[i];
        const dt = ev.startMs - posMs;
        if (dt > 440) break;
        if (posMs >= ev.startMs - 20 && posMs <= ev.startMs + Math.max(150, ev.durationMs)) {
          for (const k of ev.keys) active.add(k);
        } else if (app.showPrelight && dt > 0 && dt <= 420) {
          for (const k of ev.keys) upcoming.add(k);
        }
      }
    }
  }

  for (const btn of container.querySelectorAll(".sky-tile")) {
    const k = Number(btn.dataset.key);
    const isPressed = pressedPadKeys.has(k);
    const isWait = Boolean(waitTargetKeys && waitTargetKeys.has(k));
    const isActive = active.has(k);
    const isUpcoming = app.showPrelight && !isActive && !isWait && upcoming.has(k);
    btn.classList.toggle("pressed", isPressed);
    btn.classList.toggle("wait-target", isWait);
    btn.classList.toggle("active", isActive);
    btn.classList.toggle("upcoming", isUpcoming);
  }
}

// ==================== Floating Score Strip (Auto-Hidden When Empty) ====================

function visibleScoreColumnCount() {
  const centerW = $("#studio-center")?.clientWidth || window.innerWidth;
  if (centerW <= 440) return 7;
  if (centerW <= 620) return 9;
  return 12;
}

function renderScoreStrip(force = false) {
  const song = selectedSong();
  const strip = $("#score-strip");
  const scoreCheck = $("#opt-show-score");
  if (scoreCheck) scoreCheck.checked = app.showScoreStrip;

  // Hide completely when empty or toggled off — zero empty-state text over the sky!
  const visible = Boolean(song) && app.showScoreStrip;
  strip.hidden = !visible;
  if (!visible) {
    app.lastScoreRenderKey = "";
    return;
  }

  const events = activeEventsOf(song);
  const curIdx = app.waitMode
    ? Math.min(events.length - 1, app.waitIdx)
    : findCurrentBeatIndex(events, app.positionMs);
  const visCount = visibleScoreColumnCount();
  const labelStyle = app.labelStyle === "minimal" ? "solfege" : app.labelStyle;
  const key = `${song.id}|${app.simplifyPreview}|${labelStyle}|${curIdx}|${visCount}`;
  if (!force && app.lastScoreRenderKey === key) return;
  app.lastScoreRenderKey = key;

  const start = Math.max(0, curIdx - 2);
  const end = Math.min(events.length, start + visCount);
  let html = "";
  for (let i = start; i < end; i += 1) {
    const ev = events[i];
    const cls = [
      "score-col",
      i === curIdx ? "current" : i < curIdx ? "past" : "",
      ev.keys.length > 2 ? "stacked" : "",
      (i + 1) % 4 === 0 && i + 1 < end ? "bar-after" : "",
    ].filter(Boolean).join(" ");
    const notesHtml = ev.keys.slice(0, 4)
      .map((k) => `<span class="score-note">${escapeHtml(formatKeyLabel(k, labelStyle))}</span>`)
      .join("");
    html += `<button type="button" class="${cls}" data-score-idx="${i}" data-start-ms="${ev.startMs}" role="listitem">${notesHtml}</button>`;
  }
  $("#score-columns").innerHTML = html;
}

// ==================== Canvas DPR & Waterfall Renderer ====================

function syncCanvasSize(canvas, fixedHeight = null) {
  if (!canvas) return { width: 640, height: 220, dpr: 1 };
  const rect = canvas.getBoundingClientRect();
  const cssW = Math.max(260, Math.round(rect.width || canvas.clientWidth || 640));
  const cssH = Math.max(140, Math.round(fixedHeight || rect.height || canvas.clientHeight || 220));
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  const pxW = Math.round(cssW * dpr);
  const pxH = Math.round(cssH * dpr);
  if (canvas.width !== pxW || canvas.height !== pxH) {
    canvas.width = pxW;
    canvas.height = pxH;
  }
  return { width: cssW, height: cssH, dpr };
}

function observeCanvas(canvas, onResize, prev) {
  if (prev) prev.disconnect();
  if (!canvas || typeof ResizeObserver === "undefined") return null;
  const ro = new ResizeObserver(() => onResize());
  ro.observe(canvas);
  return ro;
}

function drawWaterfall(canvas, events, posMs, opts = {}) {
  if (!canvas) return;
  const { width, height, dpr } = syncCanvasSize(canvas, opts.fixedHeight || null);
  const ctx = canvas.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

  const lookaheadMs = opts.lookaheadMs || 2400;
  const hitY = height - 24;
  const laneW = width / 15;
  const labelStyle = opts.labelStyle || app.labelStyle;

  ctx.fillStyle = "#0b1118";
  ctx.fillRect(0, 0, width, height);

  for (let k = 0; k < 15; k += 1) {
    const x = k * laneW;
    ctx.fillStyle = k % 2 === 0 ? "rgba(255,255,255,0.024)" : "rgba(255,255,255,0.007)";
    ctx.fillRect(x, 0, laneW, hitY);
    if (k === 5 || k === 10) {
      ctx.strokeStyle = "rgba(255,255,255,0.12)";
      ctx.beginPath();
      ctx.moveTo(x + 0.5, 0);
      ctx.lineTo(x + 0.5, hitY);
      ctx.stroke();
    }
  }

  const firstSec = Math.ceil(Math.max(0, posMs) / 1000);
  for (let s = firstSec; s * 1000 <= posMs + lookaheadMs; s += 1) {
    const dt = s * 1000 - posMs;
    const y = hitY - (dt / lookaheadMs) * (hitY - 12);
    ctx.strokeStyle = "rgba(255,255,255,0.055)";
    ctx.beginPath();
    ctx.moveTo(0, y);
    ctx.lineTo(width, y);
    ctx.stroke();
  }

  const waitTargetKeys = opts.waitTargetKeys || null;
  for (let i = 0; i < events.length; i += 1) {
    const ev = events[i];
    const dt = ev.startMs - posMs;
    if (dt > lookaheadMs) break;
    if (ev.startMs + ev.durationMs < posMs - 180) continue;

    const yBottom = hitY - (dt / lookaheadMs) * (hitY - 12);
    const noteH = Math.max(12, (ev.durationMs / lookaheadMs) * (hitY - 12));
    const yTop = Math.max(4, yBottom - noteH);
    const clampedBottom = Math.min(hitY + 3, yBottom);
    const drawH = Math.max(8, clampedBottom - yTop);
    const isNow = posMs >= ev.startMs - 30 && posMs <= ev.startMs + Math.max(140, ev.durationMs);

    for (const k of ev.keys) {
      const row = Math.floor(k / 5);
      const x = k * laneW + 2.5;
      const w = Math.max(6, laneW - 5);
      ctx.fillStyle = ROW_COLORS[row];
      ctx.globalAlpha = isNow ? 1 : 0.86;
      ctx.beginPath();
      if (ctx.roundRect) ctx.roundRect(x, yTop, w, drawH, 5);
      else ctx.rect(x, yTop, w, drawH);
      ctx.fill();
      if (isNow || (waitTargetKeys && waitTargetKeys.has(k) && Math.abs(dt) < 60)) {
        ctx.strokeStyle = "#ffffff";
        ctx.lineWidth = 1.6;
        ctx.stroke();
      }
      ctx.globalAlpha = 1;
    }
  }

  ctx.strokeStyle = "rgba(244, 199, 92, 0.80)";
  ctx.lineWidth = 2;
  ctx.beginPath();
  ctx.moveTo(0, hitY);
  ctx.lineTo(width, hitY);
  ctx.stroke();

  if (labelStyle !== "minimal") {
    ctx.font = "600 10px -apple-system, 'Microsoft YaHei', sans-serif";
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillStyle = "rgba(244, 247, 246, 0.62)";
    for (let k = 0; k < 15; k += 1) {
      ctx.fillText(keyDisplayText(k, labelStyle), (k + 0.5) * laneW, height - 11);
    }
  }
}

// ==================== Center Stage Modes & Studio Render ====================

function setCenterMode(mode) {
  app.centerMode = mode;
  document.querySelectorAll("[data-center-mode]").forEach((btn) => {
    const active = btn.dataset.centerMode === mode;
    btn.classList.toggle("active", active);
    btn.setAttribute("aria-selected", String(active));
  });
  $("#pane-keys").hidden = mode !== "keys";
  $("#pane-waterfall").hidden = mode !== "waterfall";
  $("#pane-sheet").hidden = mode !== "sheet";
  $("#center-sheet-style-btn").hidden = mode !== "sheet";

  if (mode === "sheet") renderCenterSheet();
  renderCenterStage();
}

function renderCenterSheet() {
  const song = selectedSong();
  const host = $("#center-sheet-host");
  renderSheetSvg(host, song ? { ...song, events: activeEventsOf(song) } : null, {
    sheetStyle: app.sheetStyle,
    theme: app.theme,
    labelStyle: app.labelStyle === "minimal" ? "solfege" : app.labelStyle,
  });
  $("#center-sheet-style-label").textContent = app.sheetStyle === "grid" ? "简谱" : "格谱";
  if (song) {
    highlightSheetBeat(host, findCurrentBeatIndex(activeEventsOf(song), app.positionMs));
  }
}

function renderCenterStage(waitTargetKeys = null) {
  const song = selectedSong();
  const events = song ? activeEventsOf(song) : [];
  const is8 = currentActiveInstrument().keyCount === 8;

  ensureHeroKeyGrid();

  if (app.centerMode === "keys") {
    updateTileHighlights($("#key-grid"), is8 ? [] : events, app.positionMs, is8 ? null : waitTargetKeys);
    renderScoreStrip();
  } else if (app.centerMode === "waterfall") {
    drawWaterfall($("#waterfall-canvas"), events, app.positionMs, {
      labelStyle: app.labelStyle,
      waitTargetKeys,
    });
    updateTileHighlights($("#waterfall-pad"), events, app.positionMs, waitTargetKeys);
  } else if (app.centerMode === "sheet" && song) {
    highlightSheetBeat($("#center-sheet-host"), findCurrentBeatIndex(events, app.positionMs));
  }
}

function updateLoopStatusUi() {
  const el = $("#loop-status-text");
  if (app.loopA !== null && app.loopB !== null) {
    el.textContent = `${formatClock(app.loopA)}–${formatClock(app.loopB)}`;
  } else if (app.loopA !== null) {
    el.textContent = `A ${formatClock(app.loopA)}`;
  } else {
    el.textContent = "关";
  }
}

function updateStatusPill() {
  const pill = $("#stage-status-pill");
  if (app.recording) {
    pill.hidden = false;
    pill.className = "status-tag rec";
    pill.textContent = `录 ${app.recordedNotes.length}`;
  } else if (app.waitMode) {
    const total = app.waitStats.hits + app.waitStats.mistakes;
    const acc = total ? Math.round((app.waitStats.hits / total) * 100) : 100;
    pill.hidden = false;
    pill.className = "status-tag";
    pill.textContent = `连击 ${app.waitStats.combo} · ${acc}%`;
  } else {
    pill.hidden = true;
  }
  $("#wait-toggle-btn").classList.toggle("active", app.waitMode);
  $("#wait-toggle-btn").setAttribute("aria-pressed", String(app.waitMode));
}

function updatePlayButtonUi() {
  $("#play-btn").innerHTML = `<i data-lucide="${app.playing ? "pause" : "play"}"></i>`;
  refreshIcons();
}

function renderSongList() {
  $("#song-count-badge").textContent = String(app.songs.length);
  $("#export-pack-btn").disabled = app.songs.length === 0;
  $("#clear-library-btn").disabled = app.songs.length === 0;

  const list = $("#song-list");
  if (!app.songs.length) {
    list.innerHTML = "";
    return;
  }
  const q = app.libraryQuery.trim().toLowerCase();
  const filtered = q
    ? app.songs.filter((s) => s.title.toLowerCase().includes(q) || (s.author || "").toLowerCase().includes(q))
    : app.songs;

  if (!filtered.length) {
    list.innerHTML = "";
    return;
  }

  list.innerHTML = filtered.map((song) => {
    const active = song.id === app.selectedId ? " active" : "";
    const diff = gradeDifficulty(song.events);
    const stars = "★".repeat(diff.stars);
    const isAuditioning = app.auditionSongId === song.id;
    return `
      <div class="song-item${active}" data-song-id="${escapeHtml(song.id)}" title="${escapeHtml(song.title)}">
        <span class="song-item-title">${escapeHtml(song.title)}</span>
        <span class="song-item-stars">${stars}</span>
        <span class="song-item-actions">
          <button class="ghost-icon sm" type="button" data-audition-song-id="${escapeHtml(song.id)}" title="试听" aria-label="试听">
            <i data-lucide="${isAuditioning ? "square" : "play"}"></i>
          </button>
          <button class="ghost-icon sm" type="button" data-remove-song-id="${escapeHtml(song.id)}" title="删除" aria-label="删除">
            <i data-lucide="x"></i>
          </button>
        </span>
      </div>`;
  }).join("");
  refreshIcons();
}

async function renderRightDockQr() {
  const song = selectedSong();
  const empty = $("#dock-qr-empty");
  const live = $("#dock-qr-live");

  if (!song || !app.currentSpzCode) {
    empty.hidden = false;
    live.hidden = true;
    return;
  }
  empty.hidden = true;
  live.hidden = false;
  $("#dock-deeplink").href = buildDeepLink(app.currentSpzCode);
  $("#dock-note-box").hidden = app.dockQrMode !== "postcard";

  const note = $("#share-note").value.trim();
  const by = $("#share-by").value.trim();
  const payload = app.dockQrMode === "spz"
    ? app.currentSpzCode
    : buildPostcardUrl(app.currentSpzCode, { note, by });

  const frame = $("#dock-qr-frame");
  try {
    const qr = renderQrSvg(payload, { ecc: "L", quietZone: 3, darkColor: "#0c1420", lightColor: "#ffffff", sizePx: 204 });
    frame.innerHTML = typeof qr === "string" ? qr : (qr?.svg || "");
  } catch {
    frame.innerHTML = '<div class="qr-fallback">曲谱较长，请点「复制码」</div>';
  }
}

async function renderStudio() {
  const song = selectedSong();
  const events = song ? activeEventsOf(song) : [];
  const dur = songDuration(events);
  const scrubber = $("#scrubber");

  const titleBtn = $("#top-song-meta-btn");
  titleBtn.classList.toggle("empty", !song);
  $("#top-song-title").textContent = song ? song.title : "未选曲";

  scrubber.max = String(Math.round(dur));
  scrubber.value = String(Math.min(Math.round(dur), Math.round(app.positionMs)));
  scrubber.disabled = !song;
  paintSeekbar(scrubber, Number(scrubber.value), dur);
  $("#time-readout").textContent = song ? `${formatClock(app.positionMs)} / ${formatClock(dur)}` : "00:00 / 00:00";

  $("#dock-pitch-btn").hidden = !song?._textMeta;
  $("#dock-midi-btn").hidden = !song?._midiMeta;
  const noSong = !song;
  [
    "#dock-tap-btn", "#dock-text-edit-btn", "#dock-trim-btn", "#dock-melody-btn",
    "#dock-oct-down-btn", "#dock-oct-up-btn", "#dock-arp-btn",
    "#dock-sheet-png", "#dock-video-btn",
    "#opt-quantize-btn", "#opt-reset-btn",
  ].forEach((sel) => {
    const el = $(sel);
    if (el) el.disabled = noSong;
  });
  $("#dock-undo-btn").disabled = !song?._undo?.length;

  if (song) {
    try {
      const encoded = await encodeSpz(song, { compress: true });
      app.currentSpzCode = typeof encoded === "string" ? encoded : (encoded?.code || "");
    } catch {
      app.currentSpzCode = "";
    }
  } else {
    app.currentSpzCode = "";
  }

  updatePlayButtonUi();
  updateLoopStatusUi();
  updateStatusPill();
  renderSongList();
  await renderRightDockQr();
  if (app.centerMode === "sheet") renderCenterSheet();
  renderCenterStage();
}

// ==================== Flat Dense 23-Instrument Picker ====================

function selectInstrument(id, opts = {}) {
  const inst = getInstrument(id);
  synth.setInstrument(inst.id);
  if (inst.id !== "mute") {
    if (inst.keyCount === 15) app.lastMelodicInstrument = inst.id;
    try { window.localStorage.setItem("skypractice-instrument", inst.id); } catch { /* ignore */ }
  }
  const isMuted = inst.id === "mute";
  $("#top-inst-name").textContent = isMuted ? "已静音" : inst.name;
  const topIcon = $("#top-inst-icon");
  if (topIcon) {
    topIcon.style.color = isMuted ? "#5e6c7c" : inst.accent;
    topIcon.innerHTML = renderSkyIcon(inst.id, 16);
  }
  $("#inst-mute-btn").innerHTML = `<i data-lucide="${isMuted ? "volume-2" : "volume-x"}"></i><span>${isMuted ? "取消静音" : "静音"}</span>`;

  const postSel = $("#postcard-inst-select");
  if (postSel && [...postSel.options].some((o) => o.value === inst.id)) postSel.value = inst.id;

  if (!$("#instrument-modal").hidden) renderInstrumentGallery();
  refreshIcons();
  if (!opts.silent && !isMuted) synth.playAuditionChord(inst.id);
  renderCenterStage();
}

function openInstrumentModal() {
  renderInstrumentGallery();
  $("#instrument-modal").hidden = false;
  refreshIcons();
}

function renderInstrumentGallery() {
  $("#inst-category-tabs").innerHTML = INSTRUMENT_CATEGORIES.map((cat) => {
    const active = app.instCategory === cat.id ? " active" : "";
    return `<button type="button" class="inst-tab${active}" data-inst-cat="${cat.id}" role="tab">${escapeHtml(cat.label)}</button>`;
  }).join("");

  const list = getInstrumentsByCategory(app.instCategory);
  $("#inst-grid").innerHTML = list.map((inst) => {
    const active = synth.instrument === inst.id ? " active" : "";
    const tag = inst.keyCount === 8 ? '<span class="inst-row-tag">8键</span>' : "";
    return `
      <div class="inst-row${active}" data-pick-inst="${inst.id}" role="button" tabindex="0">
        <span class="inst-row-icon" style="color:${inst.accent};">${renderSkyIcon(inst.id, 18)}</span>
        <span class="inst-row-name">${escapeHtml(inst.name)}</span>
        ${tag}
        <button type="button" class="inst-audition-btn" data-audition-inst="${inst.id}" title="试听" aria-label="试听">
          <i data-lucide="play"></i>
        </button>
      </div>`;
  }).join("");
  refreshIcons();
}

function initSelectors() {
  $("#top-transpose").innerHTML = KEY_SIGNATURE_NAMES.map((name, idx) => `<option value="${idx}">${name}</option>`).join("");
  $("#postcard-inst-select").innerHTML = getMelodicInstruments()
    .map((inst) => `<option value="${inst.id}">${escapeHtml(inst.name)}</option>`)
    .join("");
  const partners = LAYER_PARTNER_IDS
    .map((id) => getInstrument(id))
    .map((inst) => `<option value="${inst.id}">${escapeHtml(inst.name)}</option>`)
    .join("");
  $("#opt-layer-select").innerHTML = `<option value="none">关</option>${partners}`;

  let saved = "piano";
  try {
    const stored = window.localStorage.getItem("skypractice-instrument");
    if (stored && isValidInstrumentId(stored) && stored !== "mute") saved = stored;
  } catch { /* ignore */ }
  selectInstrument(saved, { silent: true });
}

// ==================== Omni-Drop Import & Samples ====================

function showImportStatus(type, text) {
  const el = $("#left-import-status");
  if (!el) return;
  if (!text) { el.hidden = true; return; }
  el.hidden = false;
  el.className = `inline-notice ${type}`;
  el.textContent = text;
}

function addOrSelectSong(song) {
  attachUndo(song);
  const existing = app.songs.find((s) => s.id === song.id);
  if (existing) {
    if (song._textMeta) existing._textMeta = song._textMeta;
    if (song._midiMeta) existing._midiMeta = song._midiMeta;
    app.selectedId = existing.id;
    return existing;
  }
  if (app.songs.length >= LIMITS.maxSongs) {
    throw new Error(`最多保存 ${LIMITS.maxSongs} 首`);
  }
  app.songs.unshift(song);
  app.selectedId = song.id;
  return song;
}

async function importMidiData(buffer, title) {
  const parsed = parseMidiBuffer(buffer);
  const defaultTracks = parsed.tracks.filter((t) => !t.isDrum).map((t) => t.index);
  const selectedTrackIndices = defaultTracks.length ? defaultTracks : parsed.tracks.map((t) => t.index);
  const arranged = await arrangeMidiTo15Keys(parsed, {
    selectedTrackIndices,
    mode: "two-hand",
    title,
  });
  arranged.song._midiMeta = {
    parsed,
    selectedTrackIndices,
    mode: "two-hand",
    transposeOverride: arranged.bestTranspose,
    arrangement: arranged,
  };
  return arranged;
}

async function parseOmniText(rawText, fallbackTitle = "粘贴曲谱") {
  const trimmed = String(rawText || "").trim();
  if (!trimmed) throw new Error("请先粘贴简谱、SPZ1 或 JSON");

  const spz = extractSpzCode(trimmed);
  if (spz) {
    const song = await decodeSpz(spz);
    return { songs: [song], summary: `已导入「${song.title}」` };
  }

  if (trimmed.startsWith("{") || trimmed.startsWith("[")) {
    try {
      const songs = await parseSongText(trimmed, fallbackTitle);
      return { songs, summary: `已导入 ${songs.length} 首` };
    } catch (err) {
      if (/加密|tracks|15 键|时长超过/.test(err.message)) throw err;
    }
  }

  const parsed = await parseWildText(trimmed, { mode: "auto", bpm: 96, fallbackTitle });
  parsed.song._textMeta = {
    rawText: trimmed,
    detectedDialect: parsed.detectedDialect,
    activeMode: parsed.activeMode,
    lines: parsed.lines,
    warnings: parsed.warnings,
  };
  const dName = DIALECT_LABELS[parsed.detectedDialect] || parsed.detectedDialect;
  return { songs: [parsed.song], summary: `${dName} · ${parsed.parsedCount} 音符` };
}

async function finishImport(summary, opts = {}) {
  stopSongAudition();
  if (currentActiveInstrument().keyCount === 8) {
    selectInstrument(app.lastMelodicInstrument || "piano", { silent: true });
  }
  app.positionMs = 0;
  app.loopA = null;
  app.loopB = null;
  resetWaitProgress();
  scheduleSaveDrafts();
  showImportStatus("", "");
  if (window.innerWidth <= 960) {
    $("#studio-body").dataset.mobileTab = "center";
    document.querySelectorAll("[data-mobile-tab]").forEach((b) => b.classList.toggle("active", b.dataset.mobileTab === "center"));
  }
  await renderStudio();
  if (summary) showToast(summary);
  if (opts.autoPlay) await togglePlayback();
}

async function handleDropFiles(files) {
  const incoming = [...files];
  if (!incoming.length) return;
  stopPlayback();
  let added = 0;
  let lastSummary = "";
  const errors = [];

  for (const file of incoming) {
    if (file.size > LIMITS.maxFileBytes) {
      errors.push(`${file.name} 超过 2 MB`);
      continue;
    }
    const baseTitle = file.name.replace(/\.(sky\.json|sky-pack\.json|json|txt|midi|mid)$/i, "") || "导入曲谱";
    try {
      if (/\.(mid|midi)$/i.test(file.name)) {
        const arranged = await importMidiData(await file.arrayBuffer(), baseTitle);
        addOrSelectSong(arranged.song);
        added += 1;
        lastSummary = `MIDI 移调 +${arranged.bestTranspose} · ${arranged.coveragePct}%`;
      } else {
        const res = await parseOmniText(await file.text(), baseTitle);
        res.songs.forEach((s) => addOrSelectSong(s));
        added += res.songs.length;
        lastSummary = res.summary;
      }
    } catch (err) {
      errors.push(`${file.name}：${err.message || "解析失败"}`);
    }
  }

  if (added === 0 && errors.length) {
    showImportStatus("error", errors[0]);
    return;
  }
  await finishImport(lastSummary || `已导入 ${added} 首`);
}

async function handlePasteImport() {
  const raw = $("#left-import-input").value.trim();
  if (!raw) {
    showImportStatus("error", "请先粘贴内容");
    return;
  }
  stopPlayback();
  try {
    const res = await parseOmniText(raw, "导入曲谱");
    res.songs.forEach((s) => addOrSelectSong(s));
    $("#left-import-input").value = "";
    await finishImport(res.summary);
  } catch (err) {
    showImportStatus("error", err.message || "无法解析");
  }
}

async function loadSampleXhs() {
  stopPlayback();
  const res = await parseOmniText(DEMO_XHS_TEXT, "星海遇境小夜曲");
  res.songs.forEach((s) => addOrSelectSong(s));
  await finishImport("已载入「星海遇境小夜曲」");
}

async function loadSampleChord() {
  stopPlayback();
  const events = normalizeEvents(
    DEMO_CHORD_SONG.events.map(([startMs, durationMs, ...keys]) => ({ startMs, durationMs, keys })),
  );
  const song = {
    id: await contentId(events),
    title: DEMO_CHORD_SONG.title,
    author: DEMO_CHORD_SONG.author,
    description: "",
    bpm: DEMO_CHORD_SONG.bpm,
    difficulty: "normal",
    sections: DEMO_CHORD_SONG.sections,
    events,
  };
  addOrSelectSong(song);
  await finishImport("已载入「云端晨光」");
}

async function loadSampleMidi() {
  stopPlayback();
  const buf = createDemoMidiBuffer();
  const arranged = await importMidiData(buf, "云海漫步（MIDI）");
  addOrSelectSong(arranged.song);
  await finishImport(`MIDI 移调 +${arranged.bestTranspose} · ${arranged.coveragePct}%`);
  openMidiModal();
}

// ==================== Playback, Wait-Mode, Countdown & Recording ====================

function stopSongAudition() {
  app.auditionTimers.forEach((id) => window.clearTimeout(id));
  app.auditionTimers = [];
  if (app.auditionSongId) {
    app.auditionSongId = null;
    renderSongList();
  }
}

function auditionSongPreview(song, limitMs = 4200) {
  stopSongAudition();
  if (!song || !song.events.length) return;
  synth.unlockAudio();
  app.auditionSongId = song.id;
  renderSongList();
  const base = song.events[0].startMs;
  let lastDelay = 0;
  for (const ev of song.events) {
    const delay = ev.startMs - base;
    if (delay > limitMs) break;
    lastDelay = delay;
    app.auditionTimers.push(window.setTimeout(() => {
      synth.playKeys(ev.keys, Math.min(600, ev.durationMs));
    }, delay));
  }
  app.auditionTimers.push(window.setTimeout(() => {
    app.auditionSongId = null;
    renderSongList();
  }, lastDelay + 600));
}

function stopPlayback() {
  app.playing = false;
  cancelAnimationFrame(app.rafId);
  window.clearInterval(app.countdownTimer);
  app.countdownVal = 0;
  $("#countdown-overlay").hidden = true;
  updatePlayButtonUi();
}

function resetWaitProgress() {
  const song = selectedSong();
  const events = song ? activeEventsOf(song) : [];
  app.waitIdx = findEventIndexAt(events, app.positionMs);
  app.waitHitKeys.clear();
  app.waitStats = { hits: 0, mistakes: 0, combo: 0, maxCombo: 0 };
  updateStatusPill();
  renderCenterStage();
}

function startPlaybackNow() {
  const song = selectedSong();
  if (!song) return;
  const events = activeEventsOf(song);
  const dur = songDuration(events);
  if (app.positionMs >= dur - 20) app.positionMs = app.loopA ?? 0;
  app.playing = true;
  app.lastFrameAt = performance.now();
  app.nextTriggerIdx = findEventIndexAt(events, app.positionMs);
  if (app.waitMode) {
    app.waitIdx = app.nextTriggerIdx;
    app.waitHitKeys.clear();
  }
  updatePlayButtonUi();
  app.rafId = requestAnimationFrame(playbackFrame);
}

async function togglePlayback() {
  const song = selectedSong();
  if (!song) {
    showToast("请先导入曲谱");
    return;
  }
  stopSongAudition();
  await synth.unlockAudio();
  if (app.playing || app.countdownVal > 0) {
    stopPlayback();
    renderCenterStage();
    return;
  }
  if (app.useCountdown) {
    app.countdownVal = 3;
    const ov = $("#countdown-overlay");
    ov.hidden = false;
    ov.textContent = "3";
    synth.playMetronome(true);
    const beatMs = Math.round(60000 / Math.max(40, song.bpm || 96));
    app.countdownTimer = window.setInterval(() => {
      app.countdownVal -= 1;
      if (app.countdownVal > 0) {
        ov.textContent = String(app.countdownVal);
        synth.playMetronome(false);
      } else {
        window.clearInterval(app.countdownTimer);
        ov.hidden = true;
        startPlaybackNow();
      }
    }, beatMs);
    return;
  }
  startPlaybackNow();
}

function seekByDelta(deltaMs) {
  const song = selectedSong();
  if (!song) return;
  const events = activeEventsOf(song);
  const dur = songDuration(events);
  app.positionMs = Math.max(0, Math.min(dur, app.positionMs + deltaMs));
  app.nextTriggerIdx = findEventIndexAt(events, app.positionMs);
  if (app.waitMode) {
    app.waitIdx = app.nextTriggerIdx;
    app.waitHitKeys.clear();
  }
  const scrubber = $("#scrubber");
  scrubber.value = String(Math.round(app.positionMs));
  paintSeekbar(scrubber, app.positionMs, dur);
  $("#time-readout").textContent = `${formatClock(app.positionMs)} / ${formatClock(dur)}`;
  renderCenterStage();
}

function playbackFrame(ts) {
  if (!app.playing) return;
  const song = selectedSong();
  if (!song) { stopPlayback(); return; }
  const events = activeEventsOf(song);
  const dur = songDuration(events);

  const dt = Math.min(80, Math.max(0, ts - app.lastFrameAt));
  app.lastFrameAt = ts;
  let nextPos = app.positionMs + dt * app.playbackRate;

  let waitSet = null;
  if (app.waitMode && app.waitIdx < events.length) {
    const target = events[app.waitIdx];
    if (nextPos >= target.startMs) {
      nextPos = target.startMs;
      waitSet = new Set(target.keys.filter((k) => !app.waitHitKeys.has(k)));
    }
  } else {
    while (app.nextTriggerIdx < events.length && events[app.nextTriggerIdx].startMs <= nextPos) {
      const ev = events[app.nextTriggerIdx];
      synth.playKeys(ev.keys, ev.durationMs / app.playbackRate);
      app.nextTriggerIdx += 1;
    }
  }

  if (app.loopA !== null && app.loopB !== null && app.loopB > app.loopA + 100 && nextPos >= app.loopB) {
    nextPos = app.loopA;
    app.nextTriggerIdx = findEventIndexAt(events, nextPos);
    if (app.waitMode) { app.waitIdx = app.nextTriggerIdx; app.waitHitKeys.clear(); }
  }

  app.positionMs = Math.min(dur, nextPos);
  const scrubber = $("#scrubber");
  scrubber.value = String(Math.round(app.positionMs));
  paintSeekbar(scrubber, app.positionMs, dur);
  $("#time-readout").textContent = `${formatClock(app.positionMs)} / ${formatClock(dur)}`;

  renderCenterStage(waitSet);

  if (!app.waitMode && app.positionMs >= dur) {
    stopPlayback();
    return;
  }
  app.rafId = requestAnimationFrame(playbackFrame);
}

function toggleLiveRecord() {
  if (!app.recording) {
    stopPlayback();
    app.recording = true;
    app.recordStartWall = 0;
    app.recordedNotes = [];
    $("#opt-record-btn").innerHTML = '<i data-lucide="square"></i><span>停录</span>';
    updateStatusPill();
    refreshIcons();
    showToast("开始弹录");
    return;
  }

  app.recording = false;
  $("#opt-record-btn").innerHTML = '<i data-lucide="circle"></i><span>弹录</span>';
  updateStatusPill();
  refreshIcons();

  if (!app.recordedNotes.length) { showToast("未录到音符"); return; }
  const merged = normalizeEvents(app.recordedNotes);
  contentId(merged).then(async (id) => {
    const title = `弹录 ${new Date().toTimeString().slice(0, 5)}`;
    const song = { id, title, author: "弹录", description: "", bpm: 96, difficulty: "unknown", events: merged };
    addOrSelectSong(song);
    app.positionMs = 0;
    scheduleSaveDrafts();
    await renderStudio();
    showToast(`已保存「${title}」`);
  });
}

function handleUserKeyHit(key, source = "studio") {
  const inst = currentActiveInstrument();
  if (key < 0 || key >= inst.keyCount) return;

  synth.unlockAudio();
  synth.noteOn(key);
  pressedPadKeys.add(key);

  if (source === "postcard") {
    handlePostcardWaitKey(key);
    if (postcardState.song) updateTileHighlights($("#postcard-pad"), postcardState.song.events, postcardState.positionMs, null, true);
    return;
  }

  if (app.recording && inst.keyCount === 15) {
    const now = performance.now();
    if (!app.recordStartWall) app.recordStartWall = now;
    app.recordedNotes.push({ startMs: Math.round(now - app.recordStartWall), durationMs: 360, keys: [key] });
    updateStatusPill();
  }

  const song = selectedSong();
  if (app.waitMode && song && inst.keyCount === 15) {
    const events = activeEventsOf(song);
    if (app.waitIdx < events.length) {
      const target = events[app.waitIdx];
      if (target.keys.includes(key)) {
        app.waitHitKeys.add(key);
        if (target.keys.every((k) => app.waitHitKeys.has(k))) {
          app.waitStats.hits += 1;
          app.waitStats.combo += 1;
          app.waitStats.maxCombo = Math.max(app.waitStats.maxCombo, app.waitStats.combo);
          app.waitIdx += 1;
          app.waitHitKeys.clear();
          app.positionMs = target.startMs + 25;
          app.nextTriggerIdx = app.waitIdx;
          if (app.waitIdx >= events.length) {
            stopPlayback();
            showToast(`通关 · 连击 ${app.waitStats.maxCombo}`);
          } else if (!app.playing) {
            startPlaybackNow();
          }
        }
      } else {
        app.waitStats.mistakes += 1;
        app.waitStats.combo = 0;
      }
      updateStatusPill();
    }
  }

  renderCenterStage();
}

function handleUserKeyRelease(key) {
  synth.noteOff(key);
  pressedPadKeys.delete(key);
  renderCenterStage();
  if (postcardState.song && !$("#postcard-modal").hidden) {
    updateTileHighlights($("#postcard-pad"), postcardState.song.events, postcardState.positionMs, null, true);
  }
}

// ==================== Polish Actions & Modals ====================

async function cycleTextPitchMode() {
  const song = selectedSong();
  if (!song) return;
  stopPlayback();
  await synth.unlockAudio();

  const currentMode = song._textMeta?.activeMode || "sky-low";
  const nextMode = PITCH_MODES[(PITCH_MODES.indexOf(currentMode) + 1) % PITCH_MODES.length];

  if (song._textMeta?.rawText) {
    try {
      const parsed = await parseWildText(song._textMeta.rawText, {
        mode: nextMode,
        bpm: song.bpm || 96,
        fallbackTitle: song.title,
      });
      song._textMeta.activeMode = parsed.activeMode;
      song._textMeta.detectedDialect = parsed.detectedDialect;
      song._textMeta.lines = parsed.lines;
      song._textMeta.warnings = parsed.warnings;
      await mutateSongEvents(song, parsed.song.events, PITCH_MODE_LABELS[nextMode]);
      auditionSongPreview(song, 4000);
    } catch (err) {
      showToast(err.message || "切换失败");
    }
  } else {
    song._textMeta = { rawText: eventsToTextNotation(song.events, nextMode), activeMode: nextMode, lines: [], warnings: [] };
    showToast(PITCH_MODE_LABELS[nextMode]);
    if (!$("#sheet-edit-modal").hidden) openSheetEditModal();
  }
}

function openSheetEditModal() {
  const song = selectedSong();
  if (!song) return;
  const mode = song._textMeta?.activeMode || "sky-low";
  $("#sheet-modal-editor").value = eventsToTextNotation(song.events, mode);
  $("#sheet-edit-badge").textContent = PITCH_MODE_LABELS[mode];
  renderSheetEditModalSvg();
  $("#sheet-edit-modal").hidden = false;
  refreshIcons();
}

function renderSheetEditModalSvg() {
  const song = selectedSong();
  renderSheetSvg($("#sheet-modal-svg"), song ? { ...song, events: activeEventsOf(song) } : null, {
    sheetStyle: app.sheetStyle,
    theme: app.theme,
    labelStyle: app.labelStyle === "minimal" ? "solfege" : app.labelStyle,
  });
  $("#sheet-modal-style-label").textContent = app.sheetStyle === "grid" ? "简谱" : "格谱";
}

function scheduleModalSheetSync() {
  window.clearTimeout(app.sheetSyncTimer);
  app.sheetSyncTimer = window.setTimeout(async () => {
    const song = selectedSong();
    const raw = $("#sheet-modal-editor").value.trim();
    if (!song || !raw) return;
    try {
      const parsed = await parseWildText(raw, {
        mode: song._textMeta?.activeMode || "auto",
        bpm: song.bpm || 96,
        fallbackTitle: song.title,
      });
      if (!song._textMeta) song._textMeta = {};
      song._textMeta.rawText = raw;
      song._textMeta.activeMode = parsed.activeMode;
      song._textMeta.lines = parsed.lines;
      if (parsed.sections?.length) song.sections = parsed.sections;
      await mutateSongEvents(song, parsed.song.events, null, { skipHistory: true });
      renderSheetEditModalSvg();
      $("#sheet-edit-badge").textContent = `${parsed.parsedCount} 音符`;
    } catch {
      $("#sheet-edit-badge").textContent = "等待有效音符";
    }
  }, 180);
}

function openMetaModal() {
  const song = selectedSong();
  if (!song) return;
  $("#meta-edit-title").value = song.title;
  $("#meta-edit-author").value = song.author || "";
  $("#meta-edit-bpm").value = song.bpm ?? "";
  $("#meta-modal").hidden = false;
  refreshIcons();
}

function openMidiModal() {
  const song = selectedSong();
  if (!song?._midiMeta) return;
  renderMidiModal();
  $("#midi-modal").hidden = false;
  refreshIcons();
}

function renderMidiModal() {
  const song = selectedSong();
  if (!song?._midiMeta) return;
  const m = song._midiMeta;
  const arr = m.arrangement;

  const badge = $("#midi-health-badge");
  badge.className = `health-pill ${arr.health}`;
  badge.textContent = `${arr.coveragePct}%`;

  $("#midi-track-list").innerHTML = m.parsed.tracks.map((tr) => {
    const checked = m.selectedTrackIndices.includes(tr.index) ? "checked" : "";
    return `<label class="midi-track-item"><input type="checkbox" data-midi-track="${tr.index}" ${checked} /><span>${escapeHtml(tr.name)} (${tr.noteCount})</span></label>`;
  }).join("");

  $("#midi-rec-list").innerHTML = arr.recommendations.map((rec) => {
    const active = rec.transpose === arr.bestTranspose ? " active" : "";
    return `<button type="button" class="chip${active}" data-midi-transpose="${rec.transpose}">${escapeHtml(rec.label)}</button>`;
  }).join("");

  $("#midi-tier-melody-cnt").textContent = `${arr.simplifiedVariants.melody.length}`;
  $("#midi-tier-twohand-cnt").textContent = `${arr.simplifiedVariants.twoHand.length}`;
  $("#midi-tier-full-cnt").textContent = `${arr.simplifiedVariants.full.length}`;

  $("#midi-tier-melody").classList.toggle("active", m.mode === "melody");
  $("#midi-tier-twohand").classList.toggle("active", m.mode === "two-hand");
  $("#midi-tier-full").classList.toggle("active", m.mode === "full");
}

async function rearrangeCurrentMidi(patch = {}) {
  const song = selectedSong();
  if (!song?._midiMeta) return;
  stopPlayback();
  const m = song._midiMeta;
  if (patch.selectedTrackIndices) m.selectedTrackIndices = patch.selectedTrackIndices;
  if (patch.mode) m.mode = patch.mode;
  if (patch.transposeOverride !== undefined) m.transposeOverride = patch.transposeOverride;
  if (!m.selectedTrackIndices.length) { showToast("至少保留一个音轨"); return; }

  const arranged = await arrangeMidiTo15Keys(m.parsed, {
    selectedTrackIndices: m.selectedTrackIndices,
    mode: m.mode,
    transposeOverride: m.transposeOverride,
    title: song.title,
    author: song.author,
  });
  m.arrangement = arranged;
  await mutateSongEvents(song, arranged.song.events, `移调 +${arranged.bestTranspose} · ${arranged.coveragePct}%`);
  renderMidiModal();
}

function getTapLines(song) {
  if (!song) return [];
  if (song._textMeta?.lines?.length) {
    const valid = song._textMeta.lines.filter(
      (l) => l.startEventIndex < song.events.length && l.endEventIndex < song.events.length,
    );
    if (valid.length) return valid;
  }
  const chunks = [];
  for (let i = 0; i < song.events.length; i += 8) {
    chunks.push({ startEventIndex: i, endEventIndex: Math.min(song.events.length - 1, i + 7) });
  }
  return chunks;
}

function openTapModal() {
  const song = selectedSong();
  if (!song) return;
  stopPlayback();
  tapState.open = true;
  tapState.lineIdx = 0;
  tapState.cursor = 0;
  tapState.stamps = [];
  tapState.startWall = 0;
  renderTapModal();
  $("#tap-modal").hidden = false;
  refreshIcons();
}

function closeTapModal() {
  tapState.open = false;
  $("#tap-modal").hidden = true;
}

function renderTapModal() {
  const song = selectedSong();
  if (!song) return;
  const lines = getTapLines(song);
  const line = lines[tapState.lineIdx];
  if (!line) return;
  const slice = song.events.slice(line.startEventIndex, line.endEventIndex + 1);
  $("#tap-progress").textContent = `${tapState.lineIdx + 1}/${lines.length} · ${tapState.cursor}/${slice.length}`;
  $("#tap-apply-btn").textContent = tapState.lineIdx + 1 < lines.length ? "下一句" : "完成";
  $("#tap-tokens").innerHTML = slice.map((ev, idx) => {
    const cls = idx < tapState.cursor ? "done" : idx === tapState.cursor ? "current" : "";
    const txt = ev.keys.map((k) => formatKeyLabel(k, app.labelStyle === "minimal" ? "solfege" : app.labelStyle)).join("+");
    return `<span class="tap-tok ${cls}">${escapeHtml(txt)}</span>`;
  }).join("");
}

function triggerTapBeat() {
  const song = selectedSong();
  if (!song || !tapState.open) return;
  const lines = getTapLines(song);
  const line = lines[tapState.lineIdx];
  if (!line) return;
  const count = line.endEventIndex - line.startEventIndex + 1;
  if (tapState.cursor >= count) return;
  const now = performance.now();
  if (tapState.cursor === 0) { tapState.startWall = now; tapState.stamps = [0]; }
  else { tapState.stamps.push(Math.max(40, Math.round(now - tapState.startWall))); }
  const ev = song.events[line.startEventIndex + tapState.cursor];
  synth.unlockAudio();
  synth.playKeys(ev.keys, 400);
  tapState.cursor += 1;
  renderTapModal();
}

async function applyTapLine() {
  const song = selectedSong();
  if (!song) return;
  const lines = getTapLines(song);
  const line = lines[tapState.lineIdx];
  if (!line || !tapState.stamps.length) return;

  const cloned = song.events.map((e) => ({ startMs: e.startMs, durationMs: e.durationMs, keys: [...e.keys] }));
  const baseStartMs = line.startEventIndex > 0
    ? cloned[line.startEventIndex - 1].startMs + Math.max(360, cloned[line.startEventIndex - 1].durationMs + 140)
    : 0;
  const oldEndMs = cloned[line.endEventIndex].startMs;
  for (let i = 0; i < tapState.stamps.length; i += 1) {
    const idx = line.startEventIndex + i;
    cloned[idx].startMs = baseStartMs + tapState.stamps[i];
    if (i > 0) {
      const gap = cloned[idx].startMs - cloned[idx - 1].startMs;
      cloned[idx - 1].durationMs = Math.max(80, Math.min(2000, Math.round(gap * 0.85)));
    }
  }
  const newLast = cloned[line.startEventIndex + tapState.stamps.length - 1].startMs;
  const shift = newLast - oldEndMs;
  for (let j = line.endEventIndex + 1; j < cloned.length; j += 1) {
    cloned[j].startMs = Math.max(newLast + 280, cloned[j].startMs + shift);
  }

  if (tapState.lineIdx + 1 < lines.length) {
    tapState.lineIdx += 1;
    tapState.cursor = 0;
    tapState.stamps = [];
    await mutateSongEvents(song, cloned, null);
    renderTapModal();
  } else {
    closeTapModal();
    await mutateSongEvents(song, cloned, "节奏已更新");
  }
}

// ==================== Exports (JSON / PNG / Video / Clean Stage) ====================

function downloadJson(filename, value) {
  const blob = new Blob([JSON.stringify(value, null, 2)], { type: "application/json;charset=utf-8" });
  triggerDownload(blob, filename);
  showToast(`已导出 ${filename}`);
}

async function handleExportSheetPng(songOverride = null) {
  const song = songOverride || selectedSong();
  if (!song) return;
  let qrPayload = null;
  if (app.currentSpzCode) {
    const url = buildPostcardUrl(app.currentSpzCode, { by: song.author !== "未注明" ? song.author : "" });
    if (url.length <= 1200) qrPayload = url;
  }
  const res = await exportSheetCardPng(song, {
    theme: app.cardTheme,
    labelStyle: app.labelStyle === "numbers" ? "numbers" : "solfege",
    qrPayload,
  });
  app.cardTheme = app.cardTheme === "starlight" ? "sunset" : "starlight";
  triggerDownload(res.blob, res.filename);
  showToast(`已导出 ${res.filename}`);
}

async function handleExportAchievePng(songOverride = null, statsOverride = null) {
  const song = songOverride || selectedSong();
  if (!song) return;
  const s = statsOverride || app.waitStats;
  const total = s.hits + s.mistakes;
  const accuracy = total > 0 ? Math.round((s.hits / total) * 100) : 100;
  const res = await exportAchievementCardPng(song, {
    accuracy,
    maxCombo: s.maxCombo || song.events.length,
    hits: s.hits || song.events.length,
    speed: app.playbackRate,
    theme: app.cardTheme,
  });
  triggerDownload(res.blob, res.filename);
  showToast(`已导出 ${res.filename}`);
}

async function handleExportVideo() {
  const song = selectedSong();
  if (!song) return;
  if (app.videoExporting && app.videoAbort) {
    app.videoAbort.abort();
    app.videoExporting = false;
    app.videoAbort = null;
    $("#dock-video-btn").innerHTML = '<i data-lucide="video"></i><span>教学视频</span>';
    refreshIcons();
    showToast("已取消");
    return;
  }
  if (!canExportWaterfallVideo()) {
    openCleanStage();
    return;
  }
  stopPlayback();
  const controller = new AbortController();
  app.videoAbort = controller;
  app.videoExporting = true;
  $("#dock-video-btn").textContent = "0% 取消";
  try {
    const res = await exportWaterfallVideo(
      { ...song, events: activeEventsOf(song) },
      synth,
      {
        speed: app.playbackRate,
        labelStyle: app.labelStyle === "minimal" ? "solfege" : app.labelStyle,
        signal: controller.signal,
        onProgress: (pct) => {
          if (app.videoExporting) $("#dock-video-btn").textContent = `${pct}% 取消`;
        },
      },
    );
    if (!res.supported) {
      openCleanStage();
    } else if (!res.cancelled && res.blob) {
      triggerDownload(res.blob, res.filename);
      showToast(`已导出 ${res.filename}`);
    }
  } catch (err) {
    showToast(err.message || "导出失败");
  } finally {
    app.videoExporting = false;
    app.videoAbort = null;
    $("#dock-video-btn").innerHTML = '<i data-lucide="video"></i><span>教学视频</span>';
    refreshIcons();
  }
}

// ==================== Playable Postcard Modal (#s=SPZ1...) ====================

async function checkPostcardHash() {
  const parsed = parsePostcardHash(window.location.hash);
  if (!parsed) return;
  try {
    const song = await decodeSpz(parsed.spzCode);
    openPostcardModal(song, parsed.spzCode, parsed.note, parsed.by);
  } catch (err) {
    showToast(`解析失败：${err.message}`);
  }
}

function openPostcardModal(song, spzCode, note, by) {
  stopPlayback();
  stopPostcardPlayback();
  postcardState.song = song;
  postcardState.spzCode = spzCode;
  postcardState.note = note;
  postcardState.by = by;
  postcardState.positionMs = 0;
  postcardState.waitMode = false;
  postcardState.waitIdx = 0;
  postcardState.waitHitKeys.clear();
  postcardState.waitStats = { hits: 0, mistakes: 0, combo: 0, maxCombo: 0 };

  const diff = gradeDifficulty(song.events);
  $("#postcard-title").textContent = song.title;
  $("#postcard-meta").textContent = `${"★".repeat(diff.stars)} · ${formatClock(songDuration(song))}`;
  const whisper = $("#postcard-whisper");
  if (note || by) {
    whisper.hidden = false;
    whisper.textContent = note ? `“${note}”${by ? ` — ${by}` : ""}` : by;
  } else {
    whisper.hidden = true;
  }
  $("#postcard-wait-btn").classList.remove("active");
  $("#postcard-wait-btn").setAttribute("aria-pressed", "false");
  $("#postcard-wait-hud").hidden = true;
  $("#postcard-pad").innerHTML = buildTile15Html("postcard", "solfege", app.pcLayout);
  $("#postcard-play-btn").innerHTML = '<i data-lucide="play"></i><span>播放</span>';
  $("#postcard-modal").hidden = false;
  refreshIcons();

  const canvas = $("#postcard-canvas");
  drawWaterfall(canvas, song.events, 0, { fixedHeight: 170, labelStyle: "solfege" });
  postcardState.observer = observeCanvas(canvas, () => {
    if (postcardState.song) {
      drawWaterfall(canvas, postcardState.song.events, postcardState.positionMs, { fixedHeight: 170, labelStyle: "solfege" });
    }
  }, postcardState.observer);
}

function stopPostcardPlayback() {
  postcardState.playing = false;
  cancelAnimationFrame(postcardState.rafId);
}

async function togglePostcardPlayback() {
  if (!postcardState.song) return;
  await synth.unlockAudio();
  if (postcardState.playing) {
    stopPostcardPlayback();
    $("#postcard-play-btn").innerHTML = '<i data-lucide="play"></i><span>播放</span>';
    refreshIcons();
    return;
  }
  const dur = songDuration(postcardState.song);
  if (postcardState.positionMs >= dur - 20) {
    postcardState.positionMs = 0;
    postcardState.waitIdx = 0;
    postcardState.waitHitKeys.clear();
  }
  postcardState.playing = true;
  postcardState.lastFrameAt = performance.now();
  postcardState.nextTriggerIdx = findEventIndexAt(postcardState.song.events, postcardState.positionMs);
  $("#postcard-play-btn").innerHTML = '<i data-lucide="pause"></i><span>暂停</span>';
  refreshIcons();
  postcardState.rafId = requestAnimationFrame(postcardFrame);
}

function postcardFrame(ts) {
  if (!postcardState.playing || !postcardState.song) return;
  const events = postcardState.song.events;
  const dur = songDuration(events);
  const dt = Math.min(80, Math.max(0, ts - postcardState.lastFrameAt));
  postcardState.lastFrameAt = ts;
  let nextPos = postcardState.positionMs + dt;

  let waitSet = null;
  if (postcardState.waitMode && postcardState.waitIdx < events.length) {
    const target = events[postcardState.waitIdx];
    if (nextPos >= target.startMs) {
      nextPos = target.startMs;
      waitSet = new Set(target.keys.filter((k) => !postcardState.waitHitKeys.has(k)));
    }
  } else {
    while (postcardState.nextTriggerIdx < events.length && events[postcardState.nextTriggerIdx].startMs <= nextPos) {
      const ev = events[postcardState.nextTriggerIdx];
      synth.playKeys(ev.keys, ev.durationMs);
      postcardState.nextTriggerIdx += 1;
    }
  }

  postcardState.positionMs = nextPos;
  if (!postcardState.waitMode && postcardState.positionMs >= dur) {
    postcardState.playing = false;
    $("#postcard-play-btn").innerHTML = '<i data-lucide="rotate-ccw"></i><span>重播</span>';
    refreshIcons();
  }
  drawWaterfall($("#postcard-canvas"), events, postcardState.positionMs, {
    fixedHeight: 170,
    labelStyle: "solfege",
    waitTargetKeys: waitSet,
  });
  updateTileHighlights($("#postcard-pad"), events, postcardState.positionMs, waitSet, true);
  if (postcardState.playing) postcardState.rafId = requestAnimationFrame(postcardFrame);
}

function handlePostcardWaitKey(key) {
  if (!postcardState.song || !postcardState.waitMode) return;
  const events = postcardState.song.events;
  if (postcardState.waitIdx >= events.length) return;
  const target = events[postcardState.waitIdx];
  if (target.keys.includes(key)) {
    postcardState.waitHitKeys.add(key);
    if (target.keys.every((k) => postcardState.waitHitKeys.has(k))) {
      postcardState.waitStats.hits += 1;
      postcardState.waitStats.combo += 1;
      postcardState.waitStats.maxCombo = Math.max(postcardState.waitStats.maxCombo, postcardState.waitStats.combo);
      postcardState.waitIdx += 1;
      postcardState.waitHitKeys.clear();
      postcardState.positionMs = target.startMs + 25;
      postcardState.nextTriggerIdx = postcardState.waitIdx;
      if (postcardState.waitIdx >= events.length) {
        stopPostcardPlayback();
        showToast("通关");
      } else if (!postcardState.playing) {
        togglePostcardPlayback();
      }
    }
  } else {
    postcardState.waitStats.mistakes += 1;
    postcardState.waitStats.combo = 0;
  }
  const hud = $("#postcard-wait-hud");
  const total = postcardState.waitStats.hits + postcardState.waitStats.mistakes;
  const acc = total ? Math.round((postcardState.waitStats.hits / total) * 100) : 100;
  hud.hidden = false;
  hud.textContent = `连击 ${postcardState.waitStats.combo} · ${acc}%`;
}

// ==================== Clean 9:16 Recording Stage ====================

function openCleanStage() {
  const song = selectedSong();
  if (!song) return;
  stopPlayback();
  stageState.open = true;
  stageState.playing = false;
  stageState.positionMs = -900;
  stageState.nextTriggerIdx = 0;
  $("#stage-song-title").textContent = song.title;
  $("#stage-pad").innerHTML = buildTile15Html("stage", app.labelStyle, app.pcLayout);
  $("#stage-play-btn").textContent = "开始";
  $("#stage-topbar").classList.remove("dimmed");
  $("#stage-modal").hidden = false;

  const canvas = $("#stage-canvas");
  drawWaterfall(canvas, activeEventsOf(song), stageState.positionMs, { labelStyle: app.labelStyle });
  stageState.observer = observeCanvas(canvas, () => {
    if (stageState.open) {
      drawWaterfall(canvas, activeEventsOf(selectedSong()), stageState.positionMs, { labelStyle: app.labelStyle });
    }
  }, stageState.observer);
}

function closeCleanStage() {
  stageState.open = false;
  stageState.playing = false;
  cancelAnimationFrame(stageState.rafId);
  if (stageState.observer) stageState.observer.disconnect();
  $("#stage-modal").hidden = true;
}

async function toggleStagePlay() {
  const song = selectedSong();
  if (!song) return;
  await synth.unlockAudio();
  if (stageState.playing) {
    stageState.playing = false;
    cancelAnimationFrame(stageState.rafId);
    $("#stage-play-btn").textContent = "继续";
    $("#stage-topbar").classList.remove("dimmed");
    return;
  }
  const events = activeEventsOf(song);
  if (stageState.positionMs >= songDuration(events)) {
    stageState.positionMs = -900;
    stageState.nextTriggerIdx = 0;
  }
  stageState.playing = true;
  stageState.lastFrameAt = performance.now();
  $("#stage-play-btn").textContent = "暂停";
  $("#stage-topbar").classList.add("dimmed");
  stageState.rafId = requestAnimationFrame(stageFrame);
}

function stageFrame(ts) {
  if (!stageState.playing || !stageState.open) return;
  const song = selectedSong();
  if (!song) return;
  const events = activeEventsOf(song);
  const dt = Math.min(80, Math.max(0, ts - stageState.lastFrameAt));
  stageState.lastFrameAt = ts;
  stageState.positionMs += dt * app.playbackRate;
  while (stageState.nextTriggerIdx < events.length && events[stageState.nextTriggerIdx].startMs <= stageState.positionMs) {
    const ev = events[stageState.nextTriggerIdx];
    synth.playKeys(ev.keys, ev.durationMs / app.playbackRate);
    stageState.nextTriggerIdx += 1;
  }
  drawWaterfall($("#stage-canvas"), events, stageState.positionMs, { labelStyle: app.labelStyle });
  updateTileHighlights($("#stage-pad"), events, stageState.positionMs, null, true);
  if (stageState.positionMs >= songDuration(events) + 900) {
    stageState.playing = false;
    $("#stage-play-btn").textContent = "重播";
    $("#stage-topbar").classList.remove("dimmed");
    return;
  }
  stageState.rafId = requestAnimationFrame(stageFrame);
}

// ==================== Pointer, Keyboard & Studio Bindings ====================

function bindTilePointers(container, source) {
  const activePointers = new Map();
  container.addEventListener("pointerdown", (e) => {
    const btn = e.target.closest(".sky-tile");
    if (!btn) return;
    e.preventDefault();
    const key = Number(btn.dataset.key);
    activePointers.set(e.pointerId, key);
    try { btn.setPointerCapture(e.pointerId); } catch { /* ignore */ }
    handleUserKeyHit(key, source);
  });
  const rel = (e) => {
    const key = activePointers.get(e.pointerId);
    if (key === undefined) return;
    activePointers.delete(e.pointerId);
    handleUserKeyRelease(key);
  };
  container.addEventListener("pointerup", rel);
  container.addEventListener("pointercancel", rel);
  container.addEventListener("lostpointercapture", rel);
}

function bindKeyboard() {
  const sky15Map = new Map(KEY_PC_SKY.map((ch, idx) => [ch, idx]));
  const qwert15Map = new Map(KEY_PC_QWERT.map((ch, idx) => [ch, idx]));
  const sky8Map = new Map(PC_KEY_8_SKY.map((ch, idx) => [ch, idx]));
  const qwert8Map = new Map(PC_KEY_8_QWERT.map((ch, idx) => [ch, idx]));

  const resolveKeyMap = () => {
    const is8 = currentActiveInstrument().keyCount === 8 && $("#postcard-modal").hidden;
    if (is8) return app.pcLayout === "pc-qwert" ? qwert8Map : sky8Map;
    return app.pcLayout === "pc-qwert" ? qwert15Map : sky15Map;
  };

  window.addEventListener("blur", () => {
    pressedPadKeys.clear();
    synth.stopAllNotes();
    renderCenterStage();
  });

  window.addEventListener("keydown", (event) => {
    if (event.key === "Escape") {
      $("#more-popover").hidden = true;
      $("#more-popover-btn").setAttribute("aria-expanded", "false");
      if (!$("#stage-modal").hidden) { closeCleanStage(); return; }
      if (!$("#instrument-modal").hidden) { synth.stopAllNotes(); $("#instrument-modal").hidden = true; return; }
      if (!$("#download-modal").hidden) { $("#download-modal").hidden = true; return; }
      if (!$("#sheet-edit-modal").hidden) { $("#sheet-edit-modal").hidden = true; return; }
      if (!$("#meta-modal").hidden) { $("#meta-modal").hidden = true; return; }
      if (!$("#tap-modal").hidden) { closeTapModal(); return; }
      if (!$("#midi-modal").hidden) { $("#midi-modal").hidden = true; return; }
      if (!$("#postcard-modal").hidden) { stopPostcardPlayback(); $("#postcard-modal").hidden = true; return; }
      return;
    }

    const tag = event.target?.tagName;
    if (tag === "INPUT" || tag === "TEXTAREA" || tag === "SELECT" || event.target?.isContentEditable) return;
    if (event.metaKey || event.ctrlKey || event.altKey) return;

    if (event.code === "Space") {
      if (tapState.open && !event.repeat) { event.preventDefault(); triggerTapBeat(); return; }
      if (!$("#postcard-modal").hidden) { event.preventDefault(); togglePostcardPlayback(); return; }
      if (selectedSong()) { event.preventDefault(); togglePlayback(); }
      return;
    }

    if (event.repeat) return;
    const ch = event.key.toUpperCase();
    const keyIdx = resolveKeyMap().get(ch);
    if (keyIdx !== undefined) {
      event.preventDefault();
      handleUserKeyHit(keyIdx, !$("#postcard-modal").hidden ? "postcard" : "studio");
    }
  });

  window.addEventListener("keyup", (event) => {
    const ch = event.key.toUpperCase();
    const keyIdx = resolveKeyMap().get(ch);
    if (keyIdx !== undefined) handleUserKeyRelease(keyIdx);
  });
}

function bindEvents() {
  // Topbar
  $("#toggle-left-dock").addEventListener("click", () => {
    app.leftDockOpen = !app.leftDockOpen;
    $("#dock-left").classList.toggle("collapsed", !app.leftDockOpen);
    $("#toggle-left-dock").setAttribute("aria-pressed", String(app.leftDockOpen));
    renderScoreStrip(true);
    renderCenterStage();
  });
  $("#toggle-right-dock").addEventListener("click", () => {
    app.rightDockOpen = !app.rightDockOpen;
    $("#dock-right").classList.toggle("collapsed", !app.rightDockOpen);
    $("#toggle-right-dock").setAttribute("aria-pressed", String(app.rightDockOpen));
    renderScoreStrip(true);
    renderCenterStage();
  });
  $("#inst-gallery-btn").addEventListener("click", openInstrumentModal);
  $("#top-transpose").addEventListener("change", (e) => synth.setTranspose(Number(e.target.value)));
  $("#top-song-meta-btn").addEventListener("click", openMetaModal);
  $("#open-download-btn").addEventListener("click", () => {
    $("#download-modal").hidden = false;
    refreshIcons();
  });
  $("#theme-toggle-btn").addEventListener("click", () => applyTheme(app.theme === "dark" ? "light" : "dark"));

  // Mobile 3-Tab Switcher
  document.querySelectorAll("[data-mobile-tab]").forEach((btn) => {
    btn.addEventListener("click", () => {
      const tab = btn.dataset.mobileTab;
      $("#studio-body").dataset.mobileTab = tab;
      document.querySelectorAll("[data-mobile-tab]").forEach((b) => b.classList.toggle("active", b === btn));
      if (tab === "center") { renderScoreStrip(true); renderCenterStage(); }
    });
  });

  // Left Dock: Bare Import & Library
  const dropzone = $("#left-dropzone");
  const fileInput = $("#left-file-input");
  fileInput.addEventListener("change", () => {
    handleDropFiles(fileInput.files);
    fileInput.value = "";
  });
  ["dragenter", "dragover"].forEach((ev) => {
    dropzone.addEventListener(ev, (e) => { e.preventDefault(); dropzone.classList.add("dragover"); });
  });
  ["dragleave", "drop"].forEach((ev) => {
    dropzone.addEventListener(ev, (e) => { e.preventDefault(); dropzone.classList.remove("dragover"); });
  });
  dropzone.addEventListener("drop", (e) => handleDropFiles(e.dataTransfer.files));

  $("#left-parse-btn").addEventListener("click", handlePasteImport);
  $("#sample-xhs-btn").addEventListener("click", loadSampleXhs);
  $("#sample-chord-btn").addEventListener("click", loadSampleChord);
  $("#sample-midi-btn").addEventListener("click", loadSampleMidi);

  $("#toggle-search-btn").addEventListener("click", () => {
    const inp = $("#library-search-input");
    inp.hidden = !inp.hidden;
    if (!inp.hidden) { inp.focus(); }
    else if (app.libraryQuery) { app.libraryQuery = ""; inp.value = ""; renderSongList(); }
  });
  $("#library-search-input").addEventListener("input", (e) => {
    app.libraryQuery = e.target.value;
    renderSongList();
  });

  $("#song-list").addEventListener("click", async (e) => {
    const aud = e.target.closest("[data-audition-song-id]");
    if (aud) {
      e.stopPropagation();
      const id = aud.dataset.auditionSongId;
      if (app.auditionSongId === id) { stopSongAudition(); return; }
      const target = app.songs.find((s) => s.id === id);
      if (target) auditionSongPreview(target);
      return;
    }
    const rm = e.target.closest("[data-remove-song-id]");
    if (rm) {
      e.stopPropagation();
      const id = rm.dataset.removeSongId;
      const target = app.songs.find((s) => s.id === id);
      if (!target || !window.confirm(`删除“${target.title}”？`)) return;
      stopPlayback();
      stopSongAudition();
      app.songs = app.songs.filter((s) => s.id !== id);
      if (app.selectedId === id) app.selectedId = app.songs[0]?.id || null;
      app.positionMs = 0;
      scheduleSaveDrafts();
      await renderStudio();
      return;
    }
    const row = e.target.closest("[data-song-id]");
    if (!row) return;
    stopPlayback();
    stopSongAudition();
    app.selectedId = row.dataset.songId;
    app.positionMs = 0;
    app.loopA = null;
    app.loopB = null;
    resetWaitProgress();
    scheduleSaveDrafts();
    await renderStudio();
    if (window.innerWidth <= 960) {
      $("#studio-body").dataset.mobileTab = "center";
      document.querySelectorAll("[data-mobile-tab]").forEach((b) => b.classList.toggle("active", b.dataset.mobileTab === "center"));
    }
  });
  $("#export-pack-btn").addEventListener("click", () => {
    if (app.songs.length) downloadJson("skypractice-pack.sky-pack.json", toPackDocument(app.songs));
  });
  $("#clear-library-btn").addEventListener("click", async () => {
    if (!app.songs.length || !window.confirm("清空所有曲目？")) return;
    stopPlayback();
    stopSongAudition();
    app.songs = [];
    app.selectedId = null;
    app.positionMs = 0;
    scheduleSaveDrafts();
    await renderStudio();
  });

  // Center Mode Switcher & Stage
  document.querySelectorAll("[data-center-mode]").forEach((btn) => {
    btn.addEventListener("click", () => setCenterMode(btn.dataset.centerMode));
  });
  $("#center-sheet-style-btn").addEventListener("click", () => {
    app.sheetStyle = app.sheetStyle === "grid" ? "jianpu" : "grid";
    renderCenterSheet();
  });

  bindTilePointers($("#key-grid"), "studio");
  bindTilePointers($("#waterfall-pad"), "studio");

  $("#score-strip-close").addEventListener("click", () => {
    app.showScoreStrip = false;
    renderScoreStrip(true);
  });
  $("#score-columns").addEventListener("click", (e) => {
    const col = e.target.closest("[data-score-idx]");
    const song = selectedSong();
    if (!col || !song) return;
    const events = activeEventsOf(song);
    const idx = Number(col.dataset.scoreIdx);
    const startMs = Number(col.dataset.startMs) || 0;
    const dur = songDuration(events);
    app.positionMs = startMs;
    app.nextTriggerIdx = idx;
    if (app.waitMode) { app.waitIdx = idx; app.waitHitKeys.clear(); }
    const scrubber = $("#scrubber");
    scrubber.value = String(Math.round(startMs));
    paintSeekbar(scrubber, startMs, dur);
    $("#time-readout").textContent = `${formatClock(startMs)} / ${formatClock(dur)}`;
    if (events[idx]) {
      synth.unlockAudio();
      synth.playKeys(events[idx].keys, Math.min(480, events[idx].durationMs));
    }
    renderCenterStage();
  });

  $("#center-sheet-host").addEventListener("click", (e) => {
    const beat = e.target.closest(".sheet-beat");
    const song = selectedSong();
    if (!beat || !song) return;
    const startMs = Number(beat.dataset.startMs) || 0;
    const idx = Number(beat.dataset.eventIndex) || 0;
    const events = activeEventsOf(song);
    const dur = songDuration(events);
    app.positionMs = startMs;
    app.nextTriggerIdx = findEventIndexAt(events, startMs);
    highlightSheetBeat($("#center-sheet-host"), idx);
    if (events[idx]) {
      synth.unlockAudio();
      synth.playKeys(events[idx].keys, Math.min(500, events[idx].durationMs));
    }
    const scrubber = $("#scrubber");
    scrubber.value = String(Math.round(startMs));
    paintSeekbar(scrubber, startMs, dur);
    $("#time-readout").textContent = `${formatClock(startMs)} / ${formatClock(dur)}`;
  });

  // Bottom 52px Transport & Settings Popover
  $("#seek-back-btn").addEventListener("click", () => seekByDelta(-1000));
  $("#seek-fwd-btn").addEventListener("click", () => seekByDelta(1000));
  $("#play-btn").addEventListener("click", togglePlayback);
  $("#scrubber").addEventListener("input", (e) => {
    const song = selectedSong();
    if (!song) return;
    const events = activeEventsOf(song);
    const dur = songDuration(events);
    app.positionMs = Number(e.target.value);
    app.nextTriggerIdx = findEventIndexAt(events, app.positionMs);
    if (app.waitMode) { app.waitIdx = app.nextTriggerIdx; app.waitHitKeys.clear(); }
    paintSeekbar(e.target, app.positionMs, dur);
    $("#time-readout").textContent = `${formatClock(app.positionMs)} / ${formatClock(dur)}`;
    renderCenterStage();
  });
  $("#speed-select").addEventListener("change", (e) => { app.playbackRate = Number(e.target.value) || 1; });
  $("#wait-toggle-btn").addEventListener("click", () => {
    app.waitMode = !app.waitMode;
    resetWaitProgress();
  });
  $("#simplify-select").addEventListener("change", (e) => {
    app.simplifyPreview = e.target.value;
    resetWaitProgress();
    renderStudio();
  });

  $("#more-popover-btn").addEventListener("click", (e) => {
    e.stopPropagation();
    const pop = $("#more-popover");
    const willOpen = pop.hidden;
    pop.hidden = !willOpen;
    $("#more-popover-btn").setAttribute("aria-expanded", String(willOpen));
  });
  document.addEventListener("click", (e) => {
    const pop = $("#more-popover");
    if (!pop.hidden && !pop.contains(e.target) && !e.target.closest("#more-popover-btn")) {
      pop.hidden = true;
      $("#more-popover-btn").setAttribute("aria-expanded", "false");
    }
  });

  $("#opt-show-prelight").addEventListener("change", (e) => {
    applyPrelight(e.target.checked);
  });
  $("#opt-show-score").addEventListener("change", (e) => {
    app.showScoreStrip = e.target.checked;
    renderScoreStrip(true);
  });
  $("#loop-a-btn").addEventListener("click", () => {
    app.loopA = Math.round(app.positionMs);
    if (app.loopB !== null && app.loopB <= app.loopA) app.loopB = null;
    updateLoopStatusUi();
  });
  $("#loop-b-btn").addEventListener("click", () => {
    const pos = Math.round(app.positionMs);
    if (app.loopA === null) app.loopA = 0;
    if (pos <= app.loopA + 150) { showToast("B 需晚于 A"); return; }
    app.loopB = pos;
    updateLoopStatusUi();
  });
  $("#loop-clear-btn").addEventListener("click", () => { app.loopA = null; app.loopB = null; updateLoopStatusUi(); });
  $("#opt-countdown").addEventListener("change", (e) => { app.useCountdown = e.target.checked; });
  $("#opt-reverb").addEventListener("change", (e) => { synth.setReverb(e.target.checked); });
  $("#opt-layer-select").addEventListener("change", (e) => {
    const v = e.target.value;
    synth.setLayerInstrument(v === "none" ? null : v);
  });
  $("#opt-label-style").addEventListener("change", (e) => {
    app.labelStyle = e.target.value;
    if (app.labelStyle === "pc-sky" || app.labelStyle === "pc-qwert") {
      app.pcLayout = app.labelStyle;
      $("#opt-pc-layout").value = app.pcLayout;
    }
    renderScoreStrip(true);
    renderStudio();
  });
  $("#opt-pc-layout").addEventListener("change", (e) => {
    app.pcLayout = e.target.value;
    renderStudio();
  });
  $("#opt-record-btn").addEventListener("click", () => { $("#more-popover").hidden = true; toggleLiveRecord(); });
  $("#opt-quantize-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, quantizeEvents(s.events, s.bpm || 96, 4, 1.0), "已量化");
  });
  $("#opt-reset-btn").addEventListener("click", () => {
    stopPlayback();
    app.positionMs = app.loopA ?? 0;
    resetWaitProgress();
    renderStudio();
  });

  // Right Dock: Transfer + Polish + Export
  $("#dock-qr-spz-tab").addEventListener("click", () => {
    app.dockQrMode = "spz";
    $("#dock-qr-spz-tab").classList.add("active");
    $("#dock-qr-card-tab").classList.remove("active");
    renderRightDockQr();
  });
  $("#dock-qr-card-tab").addEventListener("click", () => {
    app.dockQrMode = "postcard";
    $("#dock-qr-card-tab").classList.add("active");
    $("#dock-qr-spz-tab").classList.remove("active");
    renderRightDockQr();
  });
  $("#share-note").addEventListener("input", renderRightDockQr);
  $("#share-by").addEventListener("input", renderRightDockQr);
  $("#dock-copy-spz").addEventListener("click", async () => {
    if (!app.currentSpzCode) return;
    try { await navigator.clipboard.writeText(app.currentSpzCode); showToast("已复制 SPZ1"); }
    catch { showToast("复制失败"); }
  });
  $("#dock-export-json").addEventListener("click", () => {
    const s = selectedSong();
    if (s) downloadJson(safeFilename(s.title, ".sky.json"), toSongDocument(s));
  });
  $("#dock-copy-postcard").addEventListener("click", async () => {
    if (!app.currentSpzCode) return;
    if (app.dockQrMode !== "postcard") {
      app.dockQrMode = "postcard";
      $("#dock-qr-card-tab").classList.add("active");
      $("#dock-qr-spz-tab").classList.remove("active");
      renderRightDockQr();
    }
    const url = buildPostcardUrl(app.currentSpzCode, {
      note: $("#share-note").value.trim(),
      by: $("#share-by").value.trim(),
    });
    try { await navigator.clipboard.writeText(url); showToast("已复制明信片链接"); }
    catch { showToast("复制失败"); }
  });

  $("#dock-pitch-btn").addEventListener("click", cycleTextPitchMode);
  $("#dock-midi-btn").addEventListener("click", openMidiModal);
  $("#dock-tap-btn").addEventListener("click", openTapModal);
  $("#dock-text-edit-btn").addEventListener("click", openSheetEditModal);
  $("#dock-trim-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, trimLeadingSilence(s.events), "已去空白");
  });
  $("#dock-melody-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, simplifyEvents(s.events, "melody"), "已单键化");
  });
  $("#dock-oct-down-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, transposeEvents(s.events, -7), "已降八度");
  });
  $("#dock-oct-up-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, transposeEvents(s.events, 7), "已升八度");
  });
  $("#dock-arp-btn").addEventListener("click", () => {
    const s = selectedSong();
    if (s) mutateSongEvents(s, arpeggiateChords(s.events, 40), "已柔琶音");
  });
  $("#dock-undo-btn").addEventListener("click", () => undoSong(selectedSong()));

  $("#dock-sheet-png").addEventListener("click", () => handleExportSheetPng());
  $("#dock-video-btn").addEventListener("click", handleExportVideo);

  // Instrument Modal
  $("#inst-close-btn").addEventListener("click", () => { synth.stopAllNotes(); $("#instrument-modal").hidden = true; });
  $("#instrument-modal").addEventListener("click", (e) => {
    if (e.target === $("#instrument-modal")) { synth.stopAllNotes(); $("#instrument-modal").hidden = true; }
  });
  $("#inst-mute-btn").addEventListener("click", () => selectInstrument(synth.instrument === "mute" ? app.lastMelodicInstrument : "mute"));
  $("#inst-category-tabs").addEventListener("click", (e) => {
    const tab = e.target.closest("[data-inst-cat]");
    if (!tab) return;
    app.instCategory = tab.dataset.instCat;
    renderInstrumentGallery();
  });
  $("#inst-grid").addEventListener("click", (e) => {
    const aud = e.target.closest("[data-audition-inst]");
    if (aud) { e.stopPropagation(); synth.playAuditionChord(aud.dataset.auditionInst); return; }
    const card = e.target.closest("[data-pick-inst]");
    if (!card) return;
    selectInstrument(card.dataset.pickInst);
    $("#instrument-modal").hidden = true;
  });

  // Download Modal
  $("#download-close-btn").addEventListener("click", () => { $("#download-modal").hidden = true; });
  $("#download-modal").addEventListener("click", (e) => { if (e.target === $("#download-modal")) $("#download-modal").hidden = true; });
  $("#download-button").addEventListener("click", () => window.setTimeout(loadStats, 600));
  $("#download-windows-button").addEventListener("click", () => window.setTimeout(loadStats, 600));
  $("#copy-sha").addEventListener("click", async () => {
    const val = $("#release-sha").dataset.full;
    if (!val) return;
    try { await navigator.clipboard.writeText(val); showToast("已复制 Android SHA-256"); }
    catch { showToast("复制失败"); }
  });
  $("#copy-windows-sha").addEventListener("click", async () => {
    const val = $("#windows-sha").dataset.full;
    if (!val) return;
    try { await navigator.clipboard.writeText(val); showToast("已复制 Windows SHA-256"); }
    catch { showToast("复制失败"); }
  });

  // Sheet Edit Modal
  $("#sheet-edit-close").addEventListener("click", () => { $("#sheet-edit-modal").hidden = true; });
  $("#sheet-edit-modal").addEventListener("click", (e) => { if (e.target === $("#sheet-edit-modal")) $("#sheet-edit-modal").hidden = true; });
  $("#sheet-modal-editor").addEventListener("input", scheduleModalSheetSync);
  $("#sheet-modal-pitch-btn").addEventListener("click", cycleTextPitchMode);
  $("#sheet-modal-style-btn").addEventListener("click", () => {
    app.sheetStyle = app.sheetStyle === "grid" ? "jianpu" : "grid";
    renderSheetEditModalSvg();
    if (app.centerMode === "sheet") renderCenterSheet();
  });

  // Meta Edit Modal
  $("#meta-close-btn").addEventListener("click", () => { $("#meta-modal").hidden = true; });
  $("#meta-done-btn").addEventListener("click", () => { $("#meta-modal").hidden = true; renderStudio(); });
  $("#meta-modal").addEventListener("click", (e) => { if (e.target === $("#meta-modal")) { $("#meta-modal").hidden = true; renderStudio(); } });
  $("#meta-edit-title").addEventListener("input", (e) => {
    const s = selectedSong();
    const v = e.target.value.trim();
    if (s && v) { s.title = v.slice(0, LIMITS.maxTitleLength); scheduleSaveDrafts(); }
  });
  $("#meta-edit-author").addEventListener("input", (e) => {
    const s = selectedSong();
    if (s) { s.author = e.target.value.slice(0, LIMITS.maxAuthorLength); scheduleSaveDrafts(); }
  });
  $("#meta-edit-bpm").addEventListener("input", (e) => {
    const s = selectedSong();
    const n = Number(e.target.value);
    if (s) { s.bpm = Number.isFinite(n) && n >= 20 && n <= 300 ? Math.round(n) : null; scheduleSaveDrafts(); }
  });

  // MIDI Modal
  $("#midi-close-btn").addEventListener("click", () => { $("#midi-modal").hidden = true; });
  $("#midi-modal").addEventListener("click", (e) => { if (e.target === $("#midi-modal")) $("#midi-modal").hidden = true; });
  $("#midi-preview-btn").addEventListener("click", async () => { await synth.unlockAudio(); auditionSongPreview(selectedSong(), 5000); });
  $("#midi-track-list").addEventListener("change", () => {
    const checked = [...$("#midi-track-list").querySelectorAll("[data-midi-track]:checked")].map((el) => Number(el.dataset.midiTrack));
    rearrangeCurrentMidi({ selectedTrackIndices: checked });
  });
  $("#midi-rec-list").addEventListener("click", (e) => {
    const btn = e.target.closest("[data-midi-transpose]");
    if (btn) rearrangeCurrentMidi({ transposeOverride: Number(btn.dataset.midiTranspose) });
  });
  ["#midi-tier-melody", "#midi-tier-twohand", "#midi-tier-full"].forEach((sel) => {
    $(sel).addEventListener("click", (e) => rearrangeCurrentMidi({ mode: e.currentTarget.dataset.midiTier }));
  });

  // Tap-to-Sync Modal
  $("#tap-close-btn").addEventListener("click", closeTapModal);
  $("#tap-cancel-btn").addEventListener("click", closeTapModal);
  $("#tap-modal").addEventListener("click", (e) => { if (e.target === $("#tap-modal")) closeTapModal(); });
  $("#tap-hit-btn").addEventListener("click", triggerTapBeat);
  $("#tap-undo-btn").addEventListener("click", () => {
    if (tapState.cursor <= 0) return;
    tapState.cursor -= 1;
    tapState.stamps.pop();
    renderTapModal();
  });
  $("#tap-restart-btn").addEventListener("click", () => { tapState.cursor = 0; tapState.stamps = []; tapState.startWall = 0; renderTapModal(); });
  $("#tap-apply-btn").addEventListener("click", applyTapLine);

  // Postcard Modal
  bindTilePointers($("#postcard-pad"), "postcard");
  $("#postcard-close-btn").addEventListener("click", () => { stopPostcardPlayback(); $("#postcard-modal").hidden = true; });
  $("#postcard-close-secondary").addEventListener("click", () => { stopPostcardPlayback(); $("#postcard-modal").hidden = true; });
  $("#postcard-play-btn").addEventListener("click", togglePostcardPlayback);
  $("#postcard-wait-btn").addEventListener("click", () => {
    postcardState.waitMode = !postcardState.waitMode;
    postcardState.waitIdx = findEventIndexAt(postcardState.song?.events || [], postcardState.positionMs);
    postcardState.waitHitKeys.clear();
    $("#postcard-wait-btn").classList.toggle("active", postcardState.waitMode);
    $("#postcard-wait-btn").setAttribute("aria-pressed", String(postcardState.waitMode));
    $("#postcard-wait-hud").hidden = !postcardState.waitMode;
    $("#postcard-wait-hud").textContent = "连击 0 · 100%";
  });
  $("#postcard-inst-select").addEventListener("change", (e) => selectInstrument(e.target.value, { silent: true }));
  $("#postcard-import-btn").addEventListener("click", async () => {
    if (!postcardState.song) return;
    stopPostcardPlayback();
    addOrSelectSong(postcardState.song);
    $("#postcard-modal").hidden = true;
    await finishImport(`已导入「${postcardState.song.title}」`);
  });
  $("#postcard-achieve-btn").addEventListener("click", () => {
    if (postcardState.song) handleExportAchievePng(postcardState.song, postcardState.waitStats);
  });

  // Clean 9:16 Stage
  $("#stage-play-btn").addEventListener("click", toggleStagePlay);
  $("#stage-restart-btn").addEventListener("click", () => {
    stageState.positionMs = -900;
    stageState.nextTriggerIdx = 0;
    if (!stageState.playing) toggleStagePlay();
  });
  $("#stage-close-btn").addEventListener("click", closeCleanStage);

  app.wfObserver = observeCanvas($("#waterfall-canvas"), () => {
    if (app.centerMode === "waterfall") renderCenterStage();
  }, app.wfObserver);
  window.addEventListener("resize", () => renderScoreStrip(true));
}

// ==================== Bootstrap ====================

initTheme();
initPrelightSetting();
initSelectors();
bindKeyboard();
bindEvents();
window.addEventListener("hashchange", checkPostcardHash);
refreshIcons();

restoreDrafts().then(async () => {
  await renderStudio();
  checkPostcardHash();
});

Promise.all([loadRelease(), loadStats()]).catch(() => showToast("版本信息加载失败"));
