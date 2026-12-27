export const LIMITS = Object.freeze({
  maxSongs: 500,
  maxEvents: 30_000,
  maxTimeMs: 7_200_000,
  maxDurationMs: 60_000,
  maxTitleLength: 100,
  maxAuthorLength: 100,
  maxFileBytes: 2_000_000,
});

export const KEY_SOLFEGE = Object.freeze([
  "1", "2", "3", "4", "5",
  "6", "7", "1•", "2•", "3•",
  "4•", "5•", "6•", "7•", "1••",
]);

export const KEY_GRID = Object.freeze([
  "A1", "A2", "A3", "A4", "A5",
  "B1", "B2", "B3", "B4", "B5",
  "C1", "C2", "C3", "C4", "C5",
]);

export const KEY_PC_SKY = Object.freeze([
  "Y", "U", "I", "O", "P",
  "H", "J", "K", "L", ";",
  "N", "M", ",", ".", "/",
]);

export const KEY_PC_QWERT = Object.freeze([
  "Q", "W", "E", "R", "T",
  "A", "S", "D", "F", "G",
  "Z", "X", "C", "V", "B",
]);

export function formatKeyLabel(key, style = "solfege") {
  if (!Number.isInteger(key) || key < 0 || key > 14) return "";
  if (style === "numbers") return String(key + 1);
  if (style === "grid") return KEY_GRID[key];
  if (style === "pc-sky" || style === "pc") return KEY_PC_SKY[key];
  if (style === "pc-qwert") return KEY_PC_QWERT[key];
  return KEY_SOLFEGE[key];
}

const KEY_PATTERN = /^(?:\d)?Key(\d{1,2})$/i;

export async function parseSongText(text, fallbackTitle = "导入曲谱") {
  let value;
  try {
    value = JSON.parse(String(text).replace(/^\uFEFF/, ""));
  } catch {
    throw new Error("JSON 格式无效");
  }
  return parseSongValue(value, fallbackTitle);
}

export async function parseSongValue(value, fallbackTitle = "导入曲谱") {
  const sheets = getSheets(value);
  if (sheets.length < 1 || sheets.length > LIMITS.maxSongs) {
    throw new Error(`文件内曲目数量无效（最多 ${LIMITS.maxSongs} 首）`);
  }
  const songs = [];
  for (let index = 0; index < sheets.length; index += 1) {
    songs.push(await normalizeSheet(sheets[index], fallbackTitle, index));
  }
  return songs;
}

export async function normalizeSheet(sheet, fallbackTitle, index = 0) {
  if (!sheet || typeof sheet !== "object" || Array.isArray(sheet)) {
    throw new Error(`第 ${index + 1} 首不是曲谱对象`);
  }
  if (sheet.isEncrypted === true) throw new Error("加密曲谱暂不支持");
  if (sheet.tracks !== undefined && !Array.isArray(sheet.songNotes)) {
    throw new Error("此文件的 tracks 是加密数据，暂不支持；请从制谱软件导出未加密的 SkyStudio JSON/TXT");
  }

  const title = textField(sheet.title, sheet.name, fallbackTitle).trim();
  const author = textField(sheet.author, sheet.transcribedBy, "未注明").trim();
  if (!title || title.length > LIMITS.maxTitleLength) {
    throw new Error(`第 ${index + 1} 首曲名长度应为 1–${LIMITS.maxTitleLength} 字`);
  }
  if (author.length > LIMITS.maxAuthorLength) throw new Error("制谱者名称过长");

  const events = Array.isArray(sheet.songNotes)
    ? parseNotes(sheet.songNotes, index)
    : parseEvents(sheet.events, index);
  if (!events.length) throw new Error(`${title} 没有有效音符`);

  const sections = normalizeSections(sheet.sections);

  const normalized = {
    id: await contentId(events),
    title,
    author: author || "未注明",
    description: typeof sheet.description === "string" ? sheet.description : "",
    bpm: finiteNumber(sheet.bpm) && Number(sheet.bpm) > 0 ? Number(sheet.bpm) : null,
    difficulty: typeof sheet.difficulty === "string" ? sheet.difficulty : "unknown",
    events,
  };
  if (sections.length) normalized.sections = sections;
  return normalized;
}

function normalizeSections(rawSections) {
  if (!Array.isArray(rawSections)) return [];
  const out = [];
  for (const item of rawSections) {
    if (!item || typeof item !== "object") continue;
    const name = typeof item.name === "string" ? item.name.trim().slice(0, 60) : "";
    const timeMs = Number(item.timeMs);
    if (!name || !Number.isFinite(timeMs) || timeMs < 0 || timeMs > LIMITS.maxTimeMs) continue;
    out.push({ name, timeMs: Math.round(timeMs) });
  }
  out.sort((a, b) => a.timeMs - b.timeMs);
  return out;
}

function getSheets(value) {
  if (Array.isArray(value)) return value;
  if (!value || typeof value !== "object") throw new Error("文件不是曲谱 JSON");

  if (value.format === "skypractice-song") {
    if (!value.song || typeof value.song !== "object") throw new Error("skypractice-song 缺少 song");
    return [value.song];
  }
  if (value.format === "skypractice-pack") {
    if (!Array.isArray(value.songs)) throw new Error("skypractice-pack 缺少 songs");
    return value.songs;
  }
  if (Array.isArray(value.songs)) return value.songs;
  return [value];
}

function parseNotes(notes, songIndex) {
  if (!notes.length || notes.length > LIMITS.maxEvents) {
    throw new Error(`第 ${songIndex + 1} 首音符数量无效（最多 ${LIMITS.maxEvents} 个）`);
  }
  const grouped = new Map();
  notes.forEach((note, index) => {
    if (!note || typeof note !== "object") throw new Error(`第 ${index + 1} 个音符格式错误`);
    const time = validTime(note.time, index);
    const match = KEY_PATTERN.exec(String(note.key ?? "").trim());
    if (!match) throw new Error(`第 ${index + 1} 个音符键位无效`);
    const key = Number(match[1]);
    validKey(key, index);
    if (!grouped.has(time)) grouped.set(time, new Set());
    grouped.get(time).add(key);
  });
  const times = [...grouped.keys()].sort((a, b) => a - b);
  return times.map((time, index) => {
    const next = times[index + 1] ?? time + 300;
    return {
      startMs: time,
      durationMs: clamp(Math.round((next - time) * 0.72), 80, 500),
      keys: [...grouped.get(time)].sort((a, b) => a - b),
    };
  });
}

function parseEvents(raw, songIndex) {
  if (!Array.isArray(raw) || !raw.length || raw.length > LIMITS.maxEvents) {
    throw new Error(`第 ${songIndex + 1} 首音符数量无效（最多 ${LIMITS.maxEvents} 个）`);
  }
  const events = raw.map((row, index) => {
    if (!Array.isArray(row) || row.length < 3) throw new Error(`第 ${index + 1} 个音符格式错误`);
    const startMs = validTime(row[0], index);
    const durationMs = Number(row[1]);
    if (!Number.isInteger(durationMs) || durationMs < 1 || durationMs > LIMITS.maxDurationMs) {
      throw new Error(`第 ${index + 1} 个音符时长无效`);
    }
    const keys = row.slice(2).map((key) => {
      if (!Number.isInteger(key)) throw new Error(`第 ${index + 1} 个音符键位无效`);
      validKey(key, index);
      return key;
    });
    if (!keys.length) throw new Error(`第 ${index + 1} 个音符缺少键位`);
    return { startMs, durationMs, keys: [...new Set(keys)].sort((a, b) => a - b) };
  });
  return normalizeEvents(events);
}

export function normalizeEvents(events) {
  if (!Array.isArray(events) || !events.length) return [];
  const ordered = [...events].sort((a, b) => a.startMs - b.startMs || a.durationMs - b.durationMs);
  const merged = [];
  for (const event of ordered) {
    const previous = merged.at(-1);
    if (previous && previous.startMs === event.startMs) {
      previous.durationMs = Math.max(previous.durationMs, event.durationMs);
      previous.keys = [...new Set([...previous.keys, ...event.keys])].sort((a, b) => a - b);
    } else {
      merged.push({
        startMs: event.startMs,
        durationMs: event.durationMs,
        keys: [...new Set(event.keys)].sort((a, b) => a - b),
      });
    }
  }
  if (merged.length > LIMITS.maxEvents) {
    throw new Error(`音符数量超过上限（最多 ${LIMITS.maxEvents} 个）`);
  }
  const last = merged.at(-1);
  if (last && last.startMs + last.durationMs > LIMITS.maxTimeMs) {
    throw new Error(`曲谱时长超过 ${Math.round(LIMITS.maxTimeMs / 60000)} 分钟`);
  }
  return merged;
}

export async function contentId(events) {
  const canonical = events
    .map((event) => `${event.startMs},${event.durationMs},${[...event.keys].sort((a, b) => a - b).join(",")}`)
    .join(";");
  const bytes = new TextEncoder().encode(canonical);
  let hex;
  if (globalThis.crypto?.subtle) {
    const digest = await globalThis.crypto.subtle.digest("SHA-256", bytes);
    hex = [...new Uint8Array(digest)].map((byte) => byte.toString(16).padStart(2, "0")).join("");
  } else {
    hex = sha256HexFallback(bytes);
  }
  return `import_${hex}`;
}

export function toSongDocument(song) {
  const payload = {
    id: song.id,
    title: song.title,
    author: song.author,
    description: song.description || "",
    source: { type: "user", name: "browser-workshop" },
    license: { type: "unknown", attribution: "" },
    keyCount: 15,
    timing: "milliseconds",
    bpm: song.bpm,
    difficulty: song.difficulty || "unknown",
    events: eventsToRows(song.events),
  };
  if (Array.isArray(song.sections) && song.sections.length) {
    payload.sections = song.sections.map((s) => ({ name: s.name, timeMs: s.timeMs }));
  }
  return {
    format: "skypractice-song",
    version: 1,
    song: payload,
  };
}

export function toPackDocument(songs, name = "SkyPractice 曲谱包") {
  return {
    format: "skypractice-pack",
    version: 1,
    name,
    songs: songs.map((song) => {
      const entry = {
        id: song.id,
        title: song.title,
        author: song.author,
        description: song.description || "",
        source: { type: "user", name: "browser-workshop" },
        license: { type: "unknown", attribution: "" },
        keyCount: 15,
        timing: "milliseconds",
        bpm: song.bpm,
        difficulty: song.difficulty || "unknown",
        events: eventsToRows(song.events),
      };
      if (Array.isArray(song.sections) && song.sections.length) {
        entry.sections = song.sections.map((s) => ({ name: s.name, timeMs: s.timeMs }));
      }
      return entry;
    }),
  };
}

export function eventsToRows(events) {
  return events.map((event) => [event.startMs, event.durationMs, ...event.keys]);
}

export function gradeDifficulty(events) {
  if (!Array.isArray(events) || !events.length) {
    return {
      stars: 1,
      noteCount: 0,
      eventCount: 0,
      maxChord: 0,
      nps: 0,
      peakNps: 0,
      chordRatio: 0,
      label: "入门萌新",
    };
  }
  const sorted = [...events].sort((a, b) => a.startMs - b.startMs);
  const eventCount = sorted.length;
  let noteCount = 0;
  let maxChord = 0;
  let chordEvents = 0;
  let minStart = sorted[0].startMs;
  let maxEnd = 0;
  for (const ev of sorted) {
    const count = ev.keys.length;
    noteCount += count;
    if (count > maxChord) maxChord = count;
    if (count > 1) chordEvents += 1;
    if (ev.startMs + ev.durationMs > maxEnd) maxEnd = ev.startMs + ev.durationMs;
  }
  const spanSec = Math.max((maxEnd - minStart) / 1000, 1);
  const nps = Number((noteCount / spanSec).toFixed(2));
  const chordRatio = Number((chordEvents / eventCount).toFixed(2));

  // Sliding 2-second peak NPS window
  let peakNotesIn2s = 0;
  let windowNotes = 0;
  let left = 0;
  for (let right = 0; right < sorted.length; right += 1) {
    windowNotes += sorted[right].keys.length;
    while (sorted[right].startMs - sorted[left].startMs > 2000) {
      windowNotes -= sorted[left].keys.length;
      left += 1;
    }
    if (windowNotes > peakNotesIn2s) peakNotesIn2s = windowNotes;
  }
  const peakNps = Number((peakNotesIn2s / 2).toFixed(2));

  let stars = 1;
  if (maxChord >= 2 || peakNps >= 2.2 || nps >= 1.8) stars += 1;
  if (maxChord >= 3 || peakNps >= 3.8 || chordRatio >= 0.25) stars += 1;
  if (maxChord >= 4 || peakNps >= 5.5 || (chordRatio >= 0.45 && peakNps >= 3.5)) stars += 1;
  if (peakNps >= 7.5 || (maxChord >= 5 && peakNps >= 5.0)) stars += 1;
  stars = clamp(stars, 1, 5);

  const labels = ["入门萌新", "轻松弹奏", "进阶演奏", "高手挑战", "大师殿堂"];
  return {
    stars,
    noteCount,
    eventCount,
    maxChord,
    nps,
    peakNps,
    chordRatio,
    label: labels[stars - 1],
  };
}

export function simplifyEvents(events, mode = "full") {
  if (!Array.isArray(events) || !events.length) return [];
  const normalized = normalizeEvents(events);
  if (mode === "full") {
    return normalized.map((ev) => ({
      startMs: ev.startMs,
      durationMs: ev.durationMs,
      keys: [...ev.keys],
    }));
  }
  if (mode === "two-hand" || mode === "twoHand") {
    return normalizeEvents(
      normalized.map((ev) => {
        const keys = ev.keys.length <= 2
          ? [...ev.keys]
          : [ev.keys[0], ev.keys[ev.keys.length - 1]];
        return { startMs: ev.startMs, durationMs: ev.durationMs, keys };
      }),
    );
  }
  if (mode === "melody") {
    const out = [];
    for (const ev of normalized) {
      const topKey = ev.keys[ev.keys.length - 1];
      const prev = out.at(-1);
      if (prev && ev.startMs - prev.startMs < 80) {
        if (topKey > prev.keys[0]) prev.keys = [topKey];
        const endMs = Math.max(prev.startMs + prev.durationMs, ev.startMs + ev.durationMs);
        prev.durationMs = clamp(endMs - prev.startMs, 1, LIMITS.maxDurationMs);
      } else {
        out.push({
          startMs: ev.startMs,
          durationMs: ev.durationMs,
          keys: [topKey],
        });
      }
    }
    return normalizeEvents(out);
  }
  throw new Error(`未知简化模式：${mode}`);
}

export function trimLeadingSilence(events) {
  if (!Array.isArray(events) || !events.length) return [];
  const normalized = normalizeEvents(events);
  const offset = normalized[0].startMs;
  if (offset <= 0) {
    return normalized.map((ev) => ({
      startMs: ev.startMs,
      durationMs: ev.durationMs,
      keys: [...ev.keys],
    }));
  }
  return normalizeEvents(
    normalized.map((ev) => ({
      startMs: Math.max(0, ev.startMs - offset),
      durationMs: ev.durationMs,
      keys: [...ev.keys],
    })),
  );
}

export function transposeEvents(events, keySteps = 0) {
  if (!Array.isArray(events) || !events.length) return [];
  const steps = Math.trunc(Number(keySteps) || 0);
  return normalizeEvents(
    events.map((ev) => ({
      startMs: ev.startMs,
      durationMs: ev.durationMs,
      keys: ev.keys.map((key) => {
        let next = key + steps;
        while (next > 14) next -= 7;
        while (next < 0) next += 7;
        return clamp(next, 0, 14);
      }),
    })),
  );
}

export function arpeggiateChords(events, stepMs = 40) {
  if (!Array.isArray(events) || !events.length) return [];
  const normalized = normalizeEvents(events);
  const step = clamp(Math.round(Number(stepMs) || 40), 10, 250);
  const out = [];
  for (const ev of normalized) {
    if (ev.keys.length <= 1) {
      out.push({ startMs: ev.startMs, durationMs: ev.durationMs, keys: [...ev.keys] });
      continue;
    }
    for (let i = 0; i < ev.keys.length; i += 1) {
      const startMs = Math.min(LIMITS.maxTimeMs - 1, ev.startMs + i * step);
      const maxDur = Math.max(1, LIMITS.maxTimeMs - startMs);
      const durationMs = clamp(ev.durationMs, 1, Math.min(LIMITS.maxDurationMs, maxDur));
      out.push({ startMs, durationMs, keys: [ev.keys[i]] });
      if (out.length >= LIMITS.maxEvents) break;
    }
    if (out.length >= LIMITS.maxEvents) break;
  }
  return normalizeEvents(out);
}

export function quantizeEvents(events, bpm = 96, gridDiv = 4, strength = 1.0) {
  if (!Array.isArray(events) || !events.length) return [];
  const safeBpm = clamp(Number(bpm) || 96, 20, 300);
  const safeDiv = clamp(Math.round(Number(gridDiv) || 4), 1, 16);
  const safeStrength = clamp(Number.isFinite(Number(strength)) ? Number(strength) : 1.0, 0, 1);
  const gridMs = 60_000 / safeBpm / safeDiv;
  return normalizeEvents(
    events.map((ev) => {
      const snapped = Math.round(ev.startMs / gridMs) * gridMs;
      const startMs = clamp(
        Math.round(ev.startMs + (snapped - ev.startMs) * safeStrength),
        0,
        LIMITS.maxTimeMs - 1,
      );
      const maxDur = Math.max(1, LIMITS.maxTimeMs - startMs);
      const durationMs = clamp(ev.durationMs, 1, Math.min(LIMITS.maxDurationMs, maxDur));
      return { startMs, durationMs, keys: [...ev.keys] };
    }),
  );
}

export function scaleTempo(events, factor = 1) {
  if (!Array.isArray(events) || !events.length) return [];
  const rate = Number(factor);
  if (!Number.isFinite(rate) || rate <= 0) {
    throw new Error("变速倍率必须为正数");
  }
  return normalizeEvents(
    events.map((ev) => {
      const startMs = Math.max(0, Math.round(ev.startMs / rate));
      const durationMs = clamp(Math.round(ev.durationMs / rate), 1, LIMITS.maxDurationMs);
      return { startMs, durationMs, keys: [...ev.keys] };
    }),
  );
}

function validTime(value, index) {
  if (!Number.isInteger(value) || value < 0 || value > LIMITS.maxTimeMs) {
    throw new Error(`第 ${index + 1} 个音符时间超出范围`);
  }
  return value;
}

function validKey(key, index) {
  if (!Number.isInteger(key) || key < 0 || key > 14) {
    throw new Error(`第 ${index + 1} 个音符超出 15 键范围`);
  }
}

function textField(...values) {
  return values.find((value) => typeof value === "string" && value.trim()) || "";
}

function finiteNumber(value) {
  return typeof value === "number" && Number.isFinite(value);
}

function clamp(value, minimum, maximum) {
  return Math.max(minimum, Math.min(maximum, value));
}

// Pure-JS SHA-256 fallback for non-secure HTTP contexts where crypto.subtle is unavailable
const SHA256_K = new Uint32Array([
  0x428a2f98, 0x71374491, 0xb5c0fbcf, 0xe9b5dba5, 0x3956c25b, 0x59f111f1, 0x923f82a4, 0xab1c5ed5,
  0xd807aa98, 0x12835b01, 0x243185be, 0x550c7dc3, 0x72be5d74, 0x80deb1fe, 0x9bdc06a7, 0xc19bf174,
  0xe49b69c1, 0xefbe4786, 0x0fc19dc6, 0x240ca1cc, 0x2de92c6f, 0x4a7484aa, 0x5cb0a9dc, 0x76f988da,
  0x983e5152, 0xa831c66d, 0xb00327c8, 0xbf597fc7, 0xc6e00bf3, 0xd5a79147, 0x06ca6351, 0x14292967,
  0x27b70a85, 0x2e1b2138, 0x4d2c6dfc, 0x53380d13, 0x650a7354, 0x766a0abb, 0x81c2c92e, 0x92722c85,
  0xa2bfe8a1, 0xa81a664b, 0xc24b8b70, 0xc76c51a3, 0xd192e819, 0xd6990624, 0xf40e3585, 0x106aa070,
  0x19a4c116, 0x1e376c08, 0x2748774c, 0x34b0bcb5, 0x391c0cb3, 0x4ed8aa4a, 0x5b9cca4f, 0x682e6ff3,
  0x748f82ee, 0x78a5636f, 0x84c87814, 0x8cc70208, 0x90befffa, 0xa4506ceb, 0xbef9a3f7, 0xc67178f2,
]);

function sha256HexFallback(bytes) {
  const len = bytes.length;
  const bitLen = len * 8;
  const paddedLen = Math.ceil((len + 9) / 64) * 64;
  const buf = new Uint8Array(paddedLen);
  buf.set(bytes);
  buf[len] = 0x80;
  const view = new DataView(buf.buffer);
  view.setUint32(paddedLen - 8, Math.floor(bitLen / 0x100000000), false);
  view.setUint32(paddedLen - 4, bitLen >>> 0, false);

  let h0 = 0x6a09e667; let h1 = 0xbb67ae85; let h2 = 0x3c6ef372; let h3 = 0xa54ff53a;
  let h4 = 0x510e527f; let h5 = 0x9b05688c; let h6 = 0x1f83d9ab; let h7 = 0x5be0cd19;
  const w = new Uint32Array(64);

  for (let offset = 0; offset < paddedLen; offset += 64) {
    for (let i = 0; i < 16; i += 1) w[i] = view.getUint32(offset + i * 4, false);
    for (let i = 16; i < 64; i += 1) {
      const s0 = ((w[i - 15] >>> 7) | (w[i - 15] << 25)) ^ ((w[i - 15] >>> 18) | (w[i - 15] << 14)) ^ (w[i - 15] >>> 3);
      const s1 = ((w[i - 2] >>> 17) | (w[i - 2] << 15)) ^ ((w[i - 2] >>> 19) | (w[i - 2] << 13)) ^ (w[i - 2] >>> 10);
      w[i] = (w[i - 16] + s0 + w[i - 7] + s1) >>> 0;
    }
    let a = h0; let b = h1; let c = h2; let d = h3;
    let e = h4; let f = h5; let g = h6; let h = h7;
    for (let i = 0; i < 64; i += 1) {
      const S1 = ((e >>> 6) | (e << 26)) ^ ((e >>> 11) | (e << 21)) ^ ((e >>> 25) | (e << 7));
      const ch = (e & f) ^ (~e & g);
      const t1 = (h + S1 + ch + SHA256_K[i] + w[i]) >>> 0;
      const S0 = ((a >>> 2) | (a << 30)) ^ ((a >>> 13) | (a << 19)) ^ ((a >>> 22) | (a << 10));
      const maj = (a & b) ^ (a & c) ^ (b & c);
      const t2 = (S0 + maj) >>> 0;
      h = g; g = f; f = e; e = (d + t1) >>> 0;
      d = c; c = b; b = a; a = (t1 + t2) >>> 0;
    }
    h0 = (h0 + a) >>> 0; h1 = (h1 + b) >>> 0; h2 = (h2 + c) >>> 0; h3 = (h3 + d) >>> 0;
    h4 = (h4 + e) >>> 0; h5 = (h5 + f) >>> 0; h6 = (h6 + g) >>> 0; h7 = (h7 + h) >>> 0;
  }
  return [h0, h1, h2, h3, h4, h5, h6, h7]
    .map((n) => n.toString(16).padStart(8, "0"))
    .join("");
}
