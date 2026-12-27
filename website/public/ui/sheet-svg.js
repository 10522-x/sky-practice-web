// Interactive Live SVG Sheet Visualizer (inspired by abcjs, hh-jianpu, and sky-python-music-sheet-maker)
// Supports 2 modes:
//   1. "grid"   - Authentic Sky 5x3 dot-matrix beat blocks
//   2. "jianpu" - Clean numbered notation with proper above/below octave dots & barlines
// Clicking any beat block jumps playback; active beat highlights smoothly during playback.

import { formatKeyLabel } from "../workshop-core.js";

const ROW_COLORS = {
  dark: ["#3ee5d0", "#f6cd6d", "#f29e8e"],
  light: ["#0d9488", "#c27803", "#d15b47"],
};

const PALETTES = {
  dark: {
    cardBg: "#121a26",
    cardBorder: "rgba(255, 255, 255, 0.09)",
    dotOff: "rgba(255, 255, 255, 0.13)",
    text: "#eef4f9",
    muted: "#7c94a8",
    section: "#f6cd6d",
    barline: "rgba(255, 255, 255, 0.18)",
    chordBg: "rgba(246, 205, 109, 0.08)",
  },
  light: {
    cardBg: "#ffffff",
    cardBorder: "rgba(15, 23, 42, 0.10)",
    dotOff: "rgba(15, 23, 42, 0.12)",
    text: "#0f172a",
    muted: "#64748b",
    section: "#b45309",
    barline: "rgba(15, 23, 42, 0.18)",
    chordBg: "rgba(180, 83, 9, 0.06)",
  },
};

function escapeXml(str) {
  return String(str ?? "")
    .replaceAll("&", "&amp;")
    .replaceAll("<", "&lt;")
    .replaceAll(">", "&gt;")
    .replaceAll('"', "&quot;");
}

function mapSectionsToEvents(events, sections) {
  const map = new Map();
  if (!Array.isArray(sections) || !sections.length) return map;
  for (const sec of sections) {
    const idx = events.findIndex((e) => e.startMs >= sec.timeMs);
    if (idx >= 0 && !map.has(idx)) map.set(idx, sec.name);
  }
  return map;
}

// Render 5x3 Sky Visual Sheet Grid SVG (sky-python-music-sheet-maker style)
function buildGridSheetSvg(events, sections, opts) {
  const theme = opts.theme === "light" ? "light" : "dark";
  const pal = PALETTES[theme];
  const colors = ROW_COLORS[theme];
  const labelStyle = opts.labelStyle || "solfege";
  const cols = opts.cols || 6;
  const maxEvents = Math.min(events.length, opts.maxEvents || 480);

  const cellW = 86;
  const cellH = 74;
  const gapX = 10;
  const gapY = 12;
  const padX = 16;
  const padY = 16;
  const width = padX * 2 + cols * cellW + (cols - 1) * gapX;

  const sectionMap = mapSectionsToEvents(events, sections);
  const rows = [];
  let current = [];

  for (let i = 0; i < maxEvents; i += 1) {
    if (sectionMap.has(i)) {
      if (current.length) {
        rows.push({ type: "notes", items: current });
        current = [];
      }
      rows.push({ type: "section", name: sectionMap.get(i) });
    }
    current.push({ index: i, event: events[i] });
    if (current.length === cols) {
      rows.push({ type: "notes", items: current });
      current = [];
    }
  }
  if (current.length) rows.push({ type: "notes", items: current });

  let y = padY;
  const body = [];

  for (const r of rows) {
    if (r.type === "section") {
      body.push(
        `<text x="${padX}" y="${y + 18}" fill="${pal.section}" font-size="13" font-weight="700" font-family="system-ui, Microsoft YaHei, sans-serif">${escapeXml(r.name)}</text>`,
      );
      y += 28;
      continue;
    }

    for (let c = 0; c < r.items.length; c += 1) {
      const { index, event } = r.items[c];
      const x = padX + c * (cellW + gapX);
      const keySet = new Set(event.keys);
      const isChord = event.keys.length > 1;
      const topRow = Math.floor(event.keys[event.keys.length - 1] / 5);

      const dotR = 4.2;
      const dotStepX = 13.5;
      const dotStepY = 11.5;
      const gridStartX = x + (cellW - dotStepX * 4) / 2;
      const gridStartY = y + 16;

      const dots = [];
      for (let row = 0; row < 3; row += 1) {
        for (let col = 0; col < 5; col += 1) {
          const k = row * 5 + col;
          const cx = gridStartX + col * dotStepX;
          const cy = gridStartY + row * dotStepY;
          const on = keySet.has(k);
          dots.push(
            `<circle cx="${cx.toFixed(1)}" cy="${cy.toFixed(1)}" r="${on ? dotR : 2.7}" fill="${on ? colors[row] : pal.dotOff}"/>`,
          );
        }
      }

      const labels = event.keys.map((k) => formatKeyLabel(k, labelStyle));
      const labelText = labels.length > 3 ? `${labels.slice(0, 3).join(" ")}…` : labels.join(" ");

      body.push(
        `<g class="sheet-beat" data-event-index="${index}" data-start-ms="${event.startMs}" role="button" tabindex="0" aria-label="第 ${index + 1} 拍 ${escapeXml(labelText)}">
          <rect class="sheet-beat-box" x="${x}" y="${y}" width="${cellW}" height="${cellH}" rx="10" fill="${isChord ? pal.chordBg : pal.cardBg}" stroke="${pal.cardBorder}" stroke-width="1"/>
          ${dots.join("")}
          <text x="${x + cellW / 2}" y="${y + cellH - 11}" text-anchor="middle" fill="${colors[topRow]}" font-size="11.5" font-weight="700" font-family="system-ui, Microsoft YaHei, sans-serif">${escapeXml(labelText)}</text>
        </g>`,
      );
    }
    y += cellH + gapY;
  }

  if (events.length > maxEvents) {
    body.push(
      `<text x="${padX}" y="${y + 14}" fill="${pal.muted}" font-size="12" font-family="system-ui, Microsoft YaHei, sans-serif">已展示前 ${maxEvents} 拍（共 ${events.length} 拍）</text>`,
    );
    y += 28;
  }

  const height = Math.max(180, y + padY);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${width} ${height}" class="sheet-svg-doc" width="100%" height="${height}">${body.join("")}</svg>`;
}

// Render Clean Numbered Notation (Jianpu) SVG with true octave dots & measure barlines
function buildJianpuSheetSvg(events, sections, opts) {
  const theme = opts.theme === "light" ? "light" : "dark";
  const pal = PALETTES[theme];
  const colors = ROW_COLORS[theme];
  const maxEvents = Math.min(events.length, opts.maxEvents || 480);
  const perRow = 8; // 2 bars of 4 beats per row

  const slotW = 62;
  const barGap = 18;
  const padX = 20;
  const padY = 18;
  const rowH = 74;
  const width = padX * 2 + perRow * slotW + barGap * 2;

  const sectionMap = mapSectionsToEvents(events, sections);
  const rows = [];
  let current = [];

  for (let i = 0; i < maxEvents; i += 1) {
    if (sectionMap.has(i)) {
      if (current.length) {
        rows.push({ type: "notes", items: current });
        current = [];
      }
      rows.push({ type: "section", name: sectionMap.get(i) });
    }
    current.push({ index: i, event: events[i] });
    if (current.length === perRow) {
      rows.push({ type: "notes", items: current });
      current = [];
    }
  }
  if (current.length) rows.push({ type: "notes", items: current });

  let y = padY;
  const body = [];

  for (const r of rows) {
    if (r.type === "section") {
      body.push(
        `<text x="${padX}" y="${y + 18}" fill="${pal.section}" font-size="13" font-weight="700" font-family="system-ui, Microsoft YaHei, sans-serif">${escapeXml(r.name)}</text>`,
      );
      y += 28;
      continue;
    }

    for (let c = 0; c < r.items.length; c += 1) {
      const { index, event } = r.items[c];
      const barOffset = c >= 4 ? barGap : 0;
      const x = padX + c * slotW + barOffset;

      if (c === 4) {
        const bx = x - barGap / 2;
        body.push(`<line x1="${bx}" y1="${y + 10}" x2="${bx}" y2="${y + rowH - 12}" stroke="${pal.barline}" stroke-width="1.5"/>`);
      }

      // Show up to 3 stacked chord notes cleanly (highest at top!)
      const sortedDesc = [...event.keys].sort((a, b) => b - a).slice(0, 3);
      const noteGlyphs = sortedDesc.map((k, stackIdx) => {
        const row = Math.floor(k / 5);
        const degree = (k % 7) + 1; // 0..6 -> 1..7, 7..13 -> 1..7 (+1 oct), 14 -> 1 (+2 oct)
        const octDots = k < 7 ? 0 : k < 14 ? 1 : 2;
        const baseY = sortedDesc.length === 1
          ? y + 43
          : sortedDesc.length === 2
            ? y + 29 + stackIdx * 24
            : y + 23 + stackIdx * 19;
        const fontSize = sortedDesc.length === 1 ? 20 : sortedDesc.length === 2 ? 16 : 14;
        const cx = x + slotW / 2;
        const dots = [];
        for (let d = 0; d < octDots; d += 1) {
          dots.push(`<circle cx="${cx}" cy="${baseY - fontSize - 2 - d * 4.5}" r="1.9" fill="${colors[row]}"/>`);
        }
        return `${dots.join("")}<text x="${cx}" y="${baseY}" text-anchor="middle" fill="${colors[row]}" font-size="${fontSize}" font-weight="700" font-family="Segoe UI, system-ui, sans-serif">${degree}</text>`;
      });

      body.push(
        `<g class="sheet-beat" data-event-index="${index}" data-start-ms="${event.startMs}" role="button" tabindex="0">
          <rect class="sheet-beat-box" x="${x + 3}" y="${y + 4}" width="${slotW - 6}" height="${rowH - 8}" rx="8" fill="${event.keys.length > 1 ? pal.chordBg : "transparent"}" stroke="${pal.cardBorder}" stroke-width="1"/>
          ${noteGlyphs.join("")}
        </g>`,
      );
    }

    // End-of-line barline
    const endX = padX + perRow * slotW + barGap + 6;
    body.push(`<line x1="${endX}" y1="${y + 10}" x2="${endX}" y2="${y + rowH - 12}" stroke="${pal.barline}" stroke-width="1.5"/>`);
    y += rowH + 6;
  }

  const height = Math.max(180, y + padY);
  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${width} ${height}" class="sheet-svg-doc" width="100%" height="${height}">${body.join("")}</svg>`;
}

export function renderSheetSvg(container, song, opts = {}) {
  if (!container) return;
  if (!song || !Array.isArray(song.events) || !song.events.length) {
    container.innerHTML = '<div class="sheet-empty">暂无可预览的音符，请在左侧输入简谱或导入曲谱</div>';
    return;
  }
  const style = opts.sheetStyle === "jianpu" ? "jianpu" : "grid";
  container.innerHTML = style === "jianpu"
    ? buildJianpuSheetSvg(song.events, song.sections, opts)
    : buildGridSheetSvg(song.events, song.sections, opts);
}

export function highlightSheetBeat(container, activeEventIndex) {
  if (!container) return;
  const prev = container.querySelector(".sheet-beat.active");
  if (prev) {
    if (Number(prev.dataset.eventIndex) === activeEventIndex) return;
    prev.classList.remove("active");
  }
  if (activeEventIndex < 0) return;
  const next = container.querySelector(`.sheet-beat[data-event-index="${activeEventIndex}"]`);
  if (next) {
    next.classList.add("active");
    // Gently keep active beat inside scroll viewport without jitter
    const cRect = container.getBoundingClientRect();
    const bRect = next.getBoundingClientRect();
    if (bRect.top < cRect.top + 16 || bRect.bottom > cRect.bottom - 16) {
      next.scrollIntoView({ block: "nearest", behavior: "smooth" });
    }
  }
}
