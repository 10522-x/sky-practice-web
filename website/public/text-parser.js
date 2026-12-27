import { KEY_GRID, LIMITS, contentId, normalizeEvents } from "./workshop-core.js";

const CIRCLED_MAP = new Map([
  ["①", 1], ["②", 2], ["③", 3], ["④", 4], ["⑤", 5], ["⑥", 6], ["⑦", 7],
]);

const SOLFEGE_LATIN = new Map([
  ["do", 1], ["re", 2], ["mi", 3], ["fa", 4], ["sol", 5], ["so", 5], ["la", 6], ["si", 7], ["ti", 7],
]);

const SOLFEGE_ZH = new Map([
  ["哆", 1], ["多", 1], ["唻", 2], ["来", 2], ["莱", 2],
  ["咪", 3], ["米", 3], ["发", 4], ["法", 4],
  ["梭", 5], ["索", 5], ["拉", 6], ["西", 7], ["希", 7],
]);

const GRID_MAP = new Map();
KEY_GRID.forEach((code, index) => GRID_MAP.set(code, index));

const PC_SKY_MAP = new Map([
  ["Y", 0], ["U", 1], ["I", 2], ["O", 3], ["P", 4],
  ["H", 5], ["J", 6], ["K", 7], ["L", 8], [";", 9],
  ["N", 10], ["M", 11], [",", 12], [".", 13], ["/", 14],
]);

const PC_QWERT_MAP = new Map([
  ["Q", 0], ["W", 1], ["E", 2], ["R", 3], ["T", 4],
  ["A", 5], ["S", 6], ["D", 7], ["F", 8], ["G", 9],
  ["Z", 10], ["X", 11], ["C", 12], ["V", 13], ["B", 14],
]);

const SECTION_RE = /^(?:[\[【])?(前奏|主歌\s*[123ABab]?|副歌\s*[123ABab]?|间奏|桥段|尾奏|高潮|过渡|结尾|A段|B段|C段|Intro|Verse\s*\d?|Chorus\s*\d?|Bridge|Outro)(?:[\]】])?\s*(?:[:：\-]\s*|\s+|$)(.*)$/i;
const META_TITLE_RE = /^(?:曲名|歌名|标题|title)\s*[:：]\s*(.+)$/i;
const META_AUTHOR_RE = /^(?:作者|制谱|扒谱|编谱|author|by)\s*[:：]\s*(.+)$/i;
const META_BPM_RE = /^(?:bpm|速度|节拍)\s*[:：]\s*(\d{2,3})/i;
const COMMENT_LINE_RE = /^(?:\/\/|#|注\s*[:：]|说明\s*[:：]|调式\s*[:：]|乐器\s*[:：]|原曲\s*[:：]|出处\s*[:：]|教程\s*[:：])/;

export const PITCH_MODES = Object.freeze(["sky-low", "standard-mid", "index-15"]);

export const PITCH_MODE_LABELS = Object.freeze({
  "sky-low": "低音起始（1=低音 · +1=中音 · ++1=高音）",
  "standard-mid": "中音起始（-1=低音 · 1=中音 · +1=高音）",
  "index-15": "1~15 直接键号（1=左上 · 15=右下）",
});

export const DIALECT_LABELS = Object.freeze({
  numbered: "数字简谱（1~7）",
  grid: "光遇网格谱（A1~C5）",
  "index-15": "1~15 键位谱",
  "pc-sky": "PC 键位谱（YUIOP）",
  "pc-qwert": "PC 键位谱（QWERT）",
  solfege: "唱名谱（do re mi / 哆来咪）",
});

function normalizeRawText(input) {
  let text = String(input ?? "").replace(/^\uFEFF/, "").replace(/\r\n?/g, "\n");
  // Normalize fullwidth ASCII chars (FF01..FF5E) -> ASCII (21..7E) and fullwidth space
  text = text.replace(/\u3000/g, " ").replace(/[\uFF01-\uFF5E]/g, (ch) =>
    String.fromCharCode(ch.charCodeAt(0) - 0xfee0),
  );
  // Normalize smart quotes, brackets, dots, dashes
  text = text
    .replace(/[【〔]/g, "[")
    .replace(/[】〕]/g, "]")
    .replace(/[‘’′`]/g, "'")
    .replace(/[·•˙°]/g, "•")
    .replace(/[—–－]/g, "-")
    .replace(/[｜]/g, "|")
    .replace(/[，、]/g, ",")
    .replace(/[。]/g, ".")
    // Remove variation selectors, ZWJ, and emoji pictographs (preserves ①..⑦ and ↑↓)
    .replace(/[\uFE0E\uFE0F\u200D]/g, "")
    .replace(/[\u2669-\u266F]/g, " ")
    .replace(/\p{Extended_Pictographic}/gu, " ");
  return text;
}

function preprocessLines(rawText, fallbackTitle, fallbackBpm) {
  const normalized = normalizeRawText(rawText);
  const rawLines = normalized.split("\n");
  let title = fallbackTitle || "文字曲谱";
  let author = "未注明";
  let bpm = Number.isFinite(Number(fallbackBpm)) && Number(fallbackBpm) > 0 ? Number(fallbackBpm) : 96;
  const contentLines = [];
  const ignoredTokens = [];

  for (let i = 0; i < rawLines.length; i += 1) {
    const line = rawLines[i].trim();
    if (!line) continue;

    const tMatch = META_TITLE_RE.exec(line);
    if (tMatch) {
      title = tMatch[1].trim().slice(0, LIMITS.maxTitleLength) || title;
      continue;
    }
    const aMatch = META_AUTHOR_RE.exec(line);
    if (aMatch) {
      author = aMatch[1].trim().slice(0, LIMITS.maxAuthorLength) || author;
      continue;
    }
    const bMatch = META_BPM_RE.exec(line);
    if (bMatch) {
      const parsedBpm = Number(bMatch[1]);
      if (parsedBpm >= 20 && parsedBpm <= 300) bpm = parsedBpm;
      continue;
    }
    if (COMMENT_LINE_RE.test(line)) {
      ignoredTokens.push(line.slice(0, 32));
      continue;
    }

    let sectionName = null;
    let body = line;
    const secMatch = SECTION_RE.exec(line);
    if (secMatch) {
      sectionName = secMatch[1].trim();
      body = (secMatch[2] || "").trim();
    }
    contentLines.push({ raw: line, body, sectionName });
  }

  return { title, author, bpm, contentLines, ignoredTokens };
}

function detectDialectAndMode(contentLines, requestedMode) {
  const joined = contentLines.map((l) => l.body).join("\n");

  const gridMatches = joined.match(/(?<![A-Za-z0-9])[ABC][1-5](?![A-Za-z0-9])/gi) || [];
  const latinSolfMatches = joined.match(/(?<![A-Za-z])(?:do|re|mi|fa|sol|so|la|si|ti)(?![A-Za-z])/gi) || [];
  const zhSolfMatches = joined.match(/[哆多唻来莱咪米发法梭索拉西希]/g) || [];
  const num15Matches = joined.match(/(?<![+\-.\d])(?:1[0-5]|[89])(?![\d])/g) || [];
  const digit17Matches = joined.match(/[1-7①②③④⑤⑥⑦]/g) || [];

  // Score PC keyboard layouts only when tokens look like keyboard sheets (not normal prose)
  const wordTokens = joined.split(/[\s|()[\]{}]+/).filter(Boolean);
  let skyKeyChars = 0;
  let qwertKeyChars = 0;
  let totalAlphaChars = 0;
  for (const tok of wordTokens) {
    if (/^[A-Za-z;,./]+$/.test(tok)) {
      const upper = tok.toUpperCase();
      // Reject long common English words (> 6 letters) unless repeated short key clusters
      if (/^[A-Z]{5,}$/.test(upper) && !/^[YUIOPHJKLNM]+$/.test(upper) && !/^[QWERTASDFGZXCVB]+$/.test(upper)) {
        totalAlphaChars += upper.length;
        continue;
      }
      for (const ch of upper) {
        if (/[A-Z]/.test(ch)) totalAlphaChars += 1;
        if (PC_SKY_MAP.has(ch)) skyKeyChars += 1;
        if (PC_QWERT_MAP.has(ch)) qwertKeyChars += 1;
      }
    }
  }

  let detectedDialect = "numbered";
  if (gridMatches.length >= 3 && gridMatches.length * 2 >= digit17Matches.length) {
    detectedDialect = "grid";
  } else if (latinSolfMatches.length + zhSolfMatches.length >= 3) {
    detectedDialect = "solfege";
  } else if (
    requestedMode === "index-15"
    || (requestedMode === "auto" && num15Matches.length >= 2 && !/[+•'①②③④⑤⑥⑦]/.test(joined))
  ) {
    detectedDialect = "index-15";
  } else if (
    digit17Matches.length < 3
    && (skyKeyChars >= 3 || qwertKeyChars >= 3)
  ) {
    const skyRatio = totalAlphaChars ? skyKeyChars / Math.max(totalAlphaChars, 1) : 0;
    const qwertRatio = totalAlphaChars ? qwertKeyChars / Math.max(totalAlphaChars, 1) : 0;
    if (skyKeyChars >= qwertKeyChars && skyRatio >= 0.6) detectedDialect = "pc-sky";
    else if (qwertRatio >= 0.6) detectedDialect = "pc-qwert";
  }

  let activeMode = requestedMode;
  if (activeMode === "auto") {
    if (detectedDialect === "index-15") {
      activeMode = "index-15";
    } else if (detectedDialect === "grid" || detectedDialect === "pc-sky" || detectedDialect === "pc-qwert") {
      activeMode = "sky-low";
    } else {
      // Heuristic between sky-low and standard-mid
      const hasDoubleHigh = /\+\+[1-7]|[1-7]\+\+|[1-7]''|[1-7]••/.test(joined);
      const hasHighNonDo = /\+[2-7]|[2-7][+•']|[②③④⑤⑥⑦]|↑[2-7]|[2-7]↑/.test(joined);
      const hasLowMark = /(?:^|[\s|([,])[-.↓][1-7]|\([1-7]\)|低[哆多唻来咪发梭索拉西]/.test(joined);
      if (hasDoubleHigh) {
        activeMode = "sky-low";
      } else if (hasLowMark && !hasHighNonDo) {
        activeMode = "standard-mid";
      } else {
        activeMode = "sky-low";
      }
    }
  } else if (activeMode === "index-15" && (detectedDialect === "numbered" || detectedDialect === "index-15")) {
    detectedDialect = "index-15";
  }

  return { detectedDialect, activeMode };
}

function mapDegreeToKey(degree, octaveDelta, activeMode, stats) {
  const d = degree - 1; // 0..6
  let raw;
  if (activeMode === "standard-mid") {
    raw = 7 + d + octaveDelta * 7;
  } else {
    raw = d + octaveDelta * 7;
  }
  if (raw < 0) {
    stats.outOfRangeCount += 1;
    while (raw < 0) raw += 7;
  } else if (raw > 14) {
    stats.outOfRangeCount += 1;
    while (raw > 14) raw -= 7;
  }
  return Math.max(0, Math.min(14, raw));
}

function parseNumberedUnitStream(str, activeMode, stats, ignored, insideGroup = false) {
  const results = [];
  let i = 0;
  const len = str.length;

  while (i < len) {
    const ch = str[i];
    if (/\s|,|\|/.test(ch)) {
      i += 1;
      continue;
    }
    // Rest 0
    if (ch === "0") {
      results.push({ type: "rest", beats: 1 });
      i += 1;
      continue;
    }
    // Half-beat connector `_`
    if (ch === "_") {
      results.push({ type: "half" });
      i += 1;
      continue;
    }
    // Hyphen handling:
    // - Multiple dashes `--` -> sustain
    // - Standalone `-` surrounded by whitespace/boundaries -> sustain
    // - Hyphen directly between two digits (e.g. `1-1-5-5`) -> separator
    // - Prefix `-` directly before a digit (`-5`) after boundary/space -> low octave!
    if (ch === "-") {
      if (str[i + 1] === "-") {
        let count = 0;
        while (i < len && str[i] === "-") { count += 1; i += 1; }
        results.push({ type: "sustain", beats: count });
        continue;
      }
      const prevChar = i > 0 ? str[i - 1] : "";
      const nextChar = i + 1 < len ? str[i + 1] : "";
      const prevIsBoundary = i === 0 || /[\s|,([{\/]/.test(prevChar);
      const nextIsDigit = /[1-7]/.test(nextChar);
      if (prevIsBoundary && nextIsDigit) {
        // Prefix low-octave `-5`
        let oct = -1;
        i += 1;
        while (i < len && str[i] === "-") { oct -= 1; i += 1; }
        const deg = Number(str[i]);
        i += 1;
        results.push({ type: "key", key: mapDegreeToKey(deg, oct, activeMode, stats) });
        continue;
      }
      if (!prevIsBoundary && nextIsDigit) {
        // Separator in `1-5-6`
        i += 1;
        continue;
      }
      // Standalone sustain dash `5 -`
      results.push({ type: "sustain", beats: 1 });
      i += 1;
      continue;
    }

    // Prefix octave markers: `+`, `++`, `.`, `•`, `↑`, `↓`, `'`
    let prefixOct = 0;
    const prefixStart = i;
    while (i < len && /[+•'↑↓.]/.test(str[i])) {
      const m = str[i];
      if (m === "+" || m === "•" || m === "'" || m === "↑") prefixOct += 1;
      else if (m === "." || m === "↓") prefixOct -= 1;
      i += 1;
    }

    if (i < len && (/[1-7]/.test(str[i]) || CIRCLED_MAP.has(str[i]))) {
      const rawCh = str[i];
      const deg = CIRCLED_MAP.has(rawCh) ? CIRCLED_MAP.get(rawCh) : Number(rawCh);
      let oct = prefixOct + (CIRCLED_MAP.has(rawCh) ? 1 : 0);
      i += 1;

      // Postfix octave markers (`+`, `++`, `'`, `''`, `•`, `••`, `↑`, `↓`, `.`)
      while (i < len && /[+•'↑↓.]/.test(str[i])) {
        const m = str[i];
        // Don't consume a prefix `.` or `+` that clearly belongs to the NEXT digit if we already have one?
        // Wait: in `1+ 2+` or `1'2'`, postfix belongs to current digit; in `1+2` without space, `+` before `2` could be either `1+` or `+2`!
        // Smart lookahead: if `m` is `+` and next char is `[1-7]` and we are NOT at end and previous had no postfix, wait:
        // In Xiaohongshu: `1+2+3+` means `1+`, `2+`, `3+`, whereas `+1+2+3` has leading `+` on the first note (`prefixOct !== 0`).
        // If `prefixOct > 0` and `m === '+'` and next char is `[1-7]`, it's a prefix for the next digit (`+1+2`)!
        if (prefixOct !== 0 && (m === "+" || m === "." || m === "↑" || m === "↓") && i + 1 < len && /[1-7]/.test(str[i + 1])) {
          break;
        }
        if (m === "+" || m === "•" || m === "'" || m === "↑") oct += 1;
        else if (m === "." || m === "↓") oct -= 1;
        i += 1;
      }

      results.push({ type: "key", key: mapDegreeToKey(deg, oct, activeMode, stats), hasOctMod: oct !== 0 });
      continue;
    }

    // Stray prefix symbols with no following digit
    if (i > prefixStart) {
      continue;
    }

    // Unknown token (skip cleanly, track non-punctuation words)
    if (!insideGroup && /[A-Za-z\u4E00-\u9FFF]/.test(ch)) {
      let word = "";
      while (i < len && /[A-Za-z\u4E00-\u9FFF]/.test(str[i])) {
        word += str[i];
        i += 1;
      }
      if (ignored.length < 30) ignored.push(word);
      continue;
    }
    i += 1;
  }
  return results;
}

function parseNumberedLine(lineBody, activeMode, stats, ignored) {
  const tokens = [];
  let i = 0;
  const len = lineBody.length;
  let pendingHalf = false;

  while (i < len) {
    const ch = lineBody[i];
    if (ch === "(" || ch === "[" || ch === "{") {
      const closeChar = ch === "(" ? ")" : ch === "[" ? "]" : "}";
      const end = lineBody.indexOf(closeChar, i + 1);
      if (end > i + 1) {
        const inner = lineBody.slice(i + 1, end).trim();
        const innerUnits = parseNumberedUnitStream(inner, activeMode, stats, ignored, true);
        const keyUnits = innerUnits.filter((u) => u.type === "key");
        // Special rule: single round-paren `(5)` without octave modifier = low octave 5!
        if (ch === "(" && keyUnits.length === 1 && !keyUnits[0].hasOctMod && /^[1-7]$/.test(inner)) {
          const deg = Number(inner);
          const lowKey = mapDegreeToKey(deg, -1, activeMode, stats);
          tokens.push({ type: "note", keys: [lowKey], halfStep: pendingHalf });
          pendingHalf = false;
        } else if (keyUnits.length > 0) {
          const keys = [...new Set(keyUnits.map((u) => u.key))].sort((a, b) => a - b);
          tokens.push({ type: "note", keys, halfStep: pendingHalf });
          pendingHalf = false;
        }
        i = end + 1;
        continue;
      }
    }

    // Consume chunk up to next group opener
    let nextGroup = len;
    for (const opener of ["(", "[", "{"]) {
      const idx = lineBody.indexOf(opener, i + (ch === opener ? 1 : 0));
      if (idx !== -1 && idx < nextGroup) nextGroup = idx;
    }
    const slice = lineBody.slice(i, nextGroup);
    const units = parseNumberedUnitStream(slice, activeMode, stats, ignored, false);
    for (const u of units) {
      if (u.type === "half") {
        pendingHalf = true;
      } else if (u.type === "key") {
        tokens.push({ type: "note", keys: [u.key], halfStep: pendingHalf });
        pendingHalf = false;
      } else if (u.type === "rest") {
        tokens.push({ type: "rest", beats: pendingHalf ? 0.5 : u.beats });
        pendingHalf = false;
      } else if (u.type === "sustain") {
        tokens.push({ type: "sustain", beats: u.beats });
        pendingHalf = false;
      }
    }
    i = nextGroup;
  }
  return tokens;
}

function parseIndex15Line(lineBody, ignored) {
  const tokens = [];
  const groupRe = /(\([^)]+\)|\[[^\]]+\]|\{[^}]+\})|(\d{1,2})|(_)|(-+)|([A-Za-z\u4E00-\u9FFF]+)/g;
  let pendingHalf = false;
  let match;
  while ((match = groupRe.exec(lineBody)) !== null) {
    if (match[1]) {
      const inner = match[1].slice(1, -1);
      const nums = [...inner.matchAll(/\d{1,2}/g)].map((m) => Number(m[0])).filter((n) => n >= 1 && n <= 15);
      if (nums.length) {
        tokens.push({
          type: "note",
          keys: [...new Set(nums.map((n) => n - 1))].sort((a, b) => a - b),
          halfStep: pendingHalf,
        });
        pendingHalf = false;
      }
    } else if (match[2]) {
      const n = Number(match[2]);
      if (n === 0) {
        tokens.push({ type: "rest", beats: pendingHalf ? 0.5 : 1 });
        pendingHalf = false;
      } else if (n >= 1 && n <= 15) {
        tokens.push({ type: "note", keys: [n - 1], halfStep: pendingHalf });
        pendingHalf = false;
      } else if (ignored.length < 30) {
        ignored.push(match[2]);
      }
    } else if (match[3]) {
      pendingHalf = true;
    } else if (match[4]) {
      if (match[4].length >= 2) {
        tokens.push({ type: "sustain", beats: match[4].length });
      }
    } else if (match[5] && ignored.length < 30) {
      ignored.push(match[5]);
    }
  }
  return tokens;
}

function parseGridLine(lineBody, ignored) {
  const tokens = [];
  const re = /(\([^)]+\)|\[[^\]]+\]|\{[^}]+\})|([ABC][1-5])|(0)|(_)|(-+)|([A-Za-z\u4E00-\u9FFF]+)/gi;
  let pendingHalf = false;
  let match;
  while ((match = re.exec(lineBody)) !== null) {
    if (match[1]) {
      const inner = match[1].slice(1, -1);
      const keys = [...inner.matchAll(/[ABC][1-5]/gi)]
        .map((m) => GRID_MAP.get(m[0].toUpperCase()))
        .filter((k) => k !== undefined);
      if (keys.length) {
        tokens.push({ type: "note", keys: [...new Set(keys)].sort((a, b) => a - b), halfStep: pendingHalf });
        pendingHalf = false;
      }
    } else if (match[2]) {
      const key = GRID_MAP.get(match[2].toUpperCase());
      if (key !== undefined) {
        tokens.push({ type: "note", keys: [key], halfStep: pendingHalf });
        pendingHalf = false;
      }
    } else if (match[3]) {
      tokens.push({ type: "rest", beats: pendingHalf ? 0.5 : 1 });
      pendingHalf = false;
    } else if (match[4]) {
      pendingHalf = true;
    } else if (match[5]) {
      tokens.push({ type: "sustain", beats: match[5].length });
    } else if (match[6] && ignored.length < 30) {
      ignored.push(match[6]);
    }
  }
  return tokens;
}

function parsePcKeyboardLine(lineBody, layout, ignored) {
  const keyMap = layout === "pc-qwert" ? PC_QWERT_MAP : PC_SKY_MAP;
  const tokens = [];
  let i = 0;
  const len = lineBody.length;
  let pendingHalf = false;

  while (i < len) {
    const ch = lineBody[i];
    if (/\s|\|/.test(ch)) { i += 1; continue; }
    if (ch === "(" || ch === "[" || ch === "{") {
      const closeChar = ch === "(" ? ")" : ch === "[" ? "]" : "}";
      const end = lineBody.indexOf(closeChar, i + 1);
      if (end > i + 1) {
        const inner = lineBody.slice(i + 1, end);
        const keys = [];
        for (const c of inner) {
          const k = keyMap.get(c.toUpperCase());
          if (k !== undefined) keys.push(k);
        }
        if (keys.length) {
          tokens.push({ type: "note", keys: [...new Set(keys)].sort((a, b) => a - b), halfStep: pendingHalf });
          pendingHalf = false;
        }
        i = end + 1;
        continue;
      }
    }
    if (ch === "0") {
      tokens.push({ type: "rest", beats: pendingHalf ? 0.5 : 1 });
      pendingHalf = false;
      i += 1;
      continue;
    }
    if (ch === "_") {
      pendingHalf = true;
      i += 1;
      continue;
    }
    if (ch === "-") {
      let count = 0;
      while (i < len && lineBody[i] === "-") { count += 1; i += 1; }
      tokens.push({ type: "sustain", beats: count });
      continue;
    }
    const mapped = keyMap.get(ch.toUpperCase());
    if (mapped !== undefined) {
      tokens.push({ type: "note", keys: [mapped], halfStep: pendingHalf });
      pendingHalf = false;
      i += 1;
      continue;
    }
    if (ignored.length < 30 && /[A-Za-z\u4E00-\u9FFF]/.test(ch)) ignored.push(ch);
    i += 1;
  }
  return tokens;
}

function parseSolfegeUnitStream(str, activeMode, stats, ignored) {
  const re = /([+•'↑↓.\-高]*)(do|re|mi|fa|sol|so|la|si|ti|[哆多唻来莱咪米发法梭索拉西希])([+•'↑↓.]*)|(0)|(_)|(-+)|([A-Za-z\u4E00-\u9FFF]+)/gi;
  const out = [];
  let match;
  while ((match = re.exec(str)) !== null) {
    if (match[2]) {
      const prefix = match[1] || "";
      const word = match[2].toLowerCase();
      const postfix = match[3] || "";
      const deg = SOLFEGE_LATIN.get(word) ?? SOLFEGE_ZH.get(match[2]);
      if (!deg) continue;
      let oct = 0;
      for (const c of prefix + postfix) {
        if (c === "+" || c === "•" || c === "'" || c === "↑" || c === "高") oct += 1;
        else if (c === "-" || c === "." || c === "↓" || c === "低") oct -= 1;
      }
      out.push({ type: "key", key: mapDegreeToKey(deg, oct, activeMode, stats) });
    } else if (match[4]) {
      out.push({ type: "rest", beats: 1 });
    } else if (match[5]) {
      out.push({ type: "half" });
    } else if (match[6]) {
      out.push({ type: "sustain", beats: match[6].length });
    } else if (match[7] && ignored.length < 30) {
      ignored.push(match[7]);
    }
  }
  return out;
}

function parseSolfegeLine(lineBody, activeMode, stats, ignored) {
  const tokens = [];
  const groupRe = /(\([^)]+\)|\[[^\]]+\]|\{[^}]+\})|([^()[\]{}]+)/g;
  let pendingHalf = false;
  let match;
  while ((match = groupRe.exec(lineBody)) !== null) {
    if (match[1]) {
      const inner = match[1].slice(1, -1);
      const units = parseSolfegeUnitStream(inner, activeMode, stats, ignored);
      const keys = [...new Set(units.filter((u) => u.type === "key").map((u) => u.key))].sort((a, b) => a - b);
      if (keys.length) {
        tokens.push({ type: "note", keys, halfStep: pendingHalf });
        pendingHalf = false;
      }
    } else if (match[2]) {
      const units = parseSolfegeUnitStream(match[2], activeMode, stats, ignored);
      for (const u of units) {
        if (u.type === "half") pendingHalf = true;
        else if (u.type === "key") {
          tokens.push({ type: "note", keys: [u.key], halfStep: pendingHalf });
          pendingHalf = false;
        } else if (u.type === "rest") {
          tokens.push({ type: "rest", beats: pendingHalf ? 0.5 : u.beats });
          pendingHalf = false;
        } else if (u.type === "sustain") {
          tokens.push({ type: "sustain", beats: u.beats });
          pendingHalf = false;
        }
      }
    }
  }
  return tokens;
}

export async function parseWildText(text, { mode = "auto", bpm = 96, fallbackTitle = "文字曲谱" } = {}) {
  const {
    title,
    author,
    bpm: detectedBpm,
    contentLines,
    ignoredTokens,
  } = preprocessLines(text, fallbackTitle, bpm);

  const safeBpm = Math.max(20, Math.min(300, Math.round(detectedBpm || 96)));
  const { detectedDialect, activeMode } = detectDialectAndMode(contentLines, mode);

  const stepMs = Math.max(120, Math.round((60_000 / safeBpm) * 0.75));
  const baseDurMs = Math.max(80, Math.round(stepMs * 0.85));
  const stats = { outOfRangeCount: 0 };
  const warnings = [];
  const sections = [];
  const rawEvents = [];
  const lines = [];

  let cursorMs = 0;

  for (let lineIdx = 0; lineIdx < contentLines.length; lineIdx += 1) {
    const entry = contentLines[lineIdx];
    if (entry.sectionName) {
      sections.push({ name: entry.sectionName, timeMs: cursorMs });
    }
    if (!entry.body) continue;

    let lineTokens;
    if (detectedDialect === "grid") {
      lineTokens = parseGridLine(entry.body, ignoredTokens);
    } else if (detectedDialect === "index-15") {
      lineTokens = parseIndex15Line(entry.body, ignoredTokens);
    } else if (detectedDialect === "pc-sky" || detectedDialect === "pc-qwert") {
      lineTokens = parsePcKeyboardLine(entry.body, detectedDialect, ignoredTokens);
    } else if (detectedDialect === "solfege") {
      lineTokens = parseSolfegeLine(entry.body, activeMode, stats, ignoredTokens);
    } else {
      lineTokens = parseNumberedLine(entry.body, activeMode, stats, ignoredTokens);
    }

    const lineStartIdx = rawEvents.length;
    const lineStartMs = cursorMs;

    for (const tok of lineTokens) {
      if (tok.type === "note") {
        const advance = tok.halfStep ? Math.max(80, Math.round(stepMs * 0.5)) : stepMs;
        if (rawEvents.length > 0 && tok.halfStep) {
          // Pull half-step slightly closer to previous note
          const prev = rawEvents[rawEvents.length - 1];
          cursorMs = Math.max(prev.startMs + advance, cursorMs - Math.round(stepMs * 0.5));
        }
        rawEvents.push({
          startMs: cursorMs,
          durationMs: tok.halfStep ? Math.max(80, Math.round(advance * 0.85)) : baseDurMs,
          keys: tok.keys,
        });
        cursorMs += advance;
      } else if (tok.type === "rest") {
        cursorMs += Math.round(stepMs * (tok.beats || 1));
      } else if (tok.type === "sustain") {
        const extra = Math.round(stepMs * (tok.beats || 1));
        if (rawEvents.length > 0) {
          const prev = rawEvents[rawEvents.length - 1];
          prev.durationMs = Math.min(LIMITS.maxDurationMs, prev.durationMs + extra);
        }
        cursorMs += extra;
      }
      if (rawEvents.length >= LIMITS.maxEvents) break;
    }

    if (rawEvents.length > lineStartIdx) {
      lines.push({
        text: entry.raw,
        sectionName: entry.sectionName,
        startMs: lineStartMs,
        startEventIndex: lineStartIdx,
        endEventIndex: rawEvents.length - 1,
      });
      // Gentle phrase breath between lines
      cursorMs += Math.round(stepMs * 0.55);
    }
    if (rawEvents.length >= LIMITS.maxEvents) break;
  }

  if (!rawEvents.length) {
    throw new Error("未在文本中识别到有效音符，请检查是否包含 1~7 / A1~C5 / 1~15 / 唱名 / 键位谱");
  }

  const events = normalizeEvents(rawEvents);
  if (stats.outOfRangeCount > 0) {
    warnings.push(`有 ${stats.outOfRangeCount} 个超音域音符已自动移至光遇 15 键可弹音域`);
  }
  if (ignoredTokens.length > 0) {
    warnings.push(`已自动过滤 ${ignoredTokens.length} 处歌词/说明文字`);
  }

  const song = {
    id: await contentId(events),
    title: title.slice(0, LIMITS.maxTitleLength),
    author: author.slice(0, LIMITS.maxAuthorLength),
    description: `由文字谱识别（${DIALECT_LABELS[detectedDialect] || detectedDialect}）`,
    bpm: safeBpm,
    difficulty: "unknown",
    events,
    ...(sections.length ? { sections } : {}),
  };

  return {
    song,
    detectedDialect,
    activeMode,
    sections,
    warnings,
    parsedCount: events.length,
    ignoredTokens,
    lines,
  };
}

export function eventsToTextNotation(events, mode = "sky-low") {
  if (!Array.isArray(events) || !events.length) return "";
  const sorted = normalizeEvents(events);

  const fmtKey = (k) => {
    if (mode === "index-15") return String(k + 1);
    if (mode === "grid") return KEY_GRID[k] || "A1";
    if (mode === "standard-mid") {
      if (k < 7) return `-${k + 1}`;
      if (k < 14) return String(k - 6);
      return "+1";
    }
    // sky-low default
    if (k < 7) return String(k + 1);
    if (k < 14) return `+${k - 6}`;
    return "++1";
  };

  // Estimate median step for inserting rests / line breaks
  const deltas = [];
  for (let i = 1; i < sorted.length; i += 1) {
    const d = sorted[i].startMs - sorted[i - 1].startMs;
    if (d > 0) deltas.push(d);
  }
  deltas.sort((a, b) => a - b);
  const medianDelta = deltas.length ? deltas[Math.floor(deltas.length / 2)] : 400;

  const lines = [];
  let current = [];

  for (let i = 0; i < sorted.length; i += 1) {
    const ev = sorted[i];
    if (i > 0) {
      const gap = ev.startMs - sorted[i - 1].startMs;
      if (gap >= medianDelta * 2.8 && current.length >= 2) {
        lines.push(current.join(" "));
        current = [];
      } else if (gap >= medianDelta * 1.9) {
        const restCount = Math.min(3, Math.max(1, Math.round(gap / medianDelta) - 1));
        for (let r = 0; r < restCount; r += 1) current.push("0");
      }
    }

    const tok = ev.keys.length === 1
      ? fmtKey(ev.keys[0])
      : `(${ev.keys.map(fmtKey).join(" ")})`;
    current.push(tok);

    if (current.length >= 8) {
      lines.push(current.join(" "));
      current = [];
    }
  }
  if (current.length) lines.push(current.join(" "));
  return lines.join("\n");
}
