// Specy-inspired 5x3 Native Approaching Circle Stage for Sky 15-key layout
// Pure Canvas 2D + ResizeObserver DPR-cached + Dark/Light matte theme + direct hit-testing

import { formatKeyLabel } from "../workshop-core.js";

const ROW_THEMES = {
  dark: ["#3ee5d0", "#f6cd6d", "#f29e8e"],
  light: ["#0d9488", "#c27803", "#d15b47"],
};

const PALETTES = {
  dark: {
    bg: "#0b1018",
    padBg: "#121a26",
    padBorder: "rgba(255, 255, 255, 0.10)",
    text: "#eef4f9",
    subText: "rgba(180, 198, 214, 0.55)",
    activeText: "#071a22",
    guideLine: "rgba(246, 205, 109, 0.24)",
    geoStroke: "rgba(255, 255, 255, 0.14)",
    waitFill: "rgba(246, 205, 109, 0.20)",
  },
  light: {
    bg: "#f6f8fb",
    padBg: "#ffffff",
    padBorder: "rgba(15, 23, 42, 0.11)",
    text: "#0f172a",
    subText: "rgba(71, 85, 105, 0.65)",
    activeText: "#ffffff",
    guideLine: "rgba(194, 120, 3, 0.25)",
    geoStroke: "rgba(15, 23, 42, 0.12)",
    waitFill: "rgba(194, 120, 3, 0.14)",
  },
};

export function computeApproachLayout(width, height) {
  const padX = Math.max(18, width * 0.06);
  const padY = Math.max(18, height * 0.08);
  const availW = Math.max(220, width - padX * 2);
  const availH = Math.max(150, height - padY * 2);

  const gap = Math.max(10, Math.min(20, Math.min(availW, availH) * 0.036));
  const cellSize = Math.min((availW - gap * 4) / 5, (availH - gap * 2) / 3, 124);
  const gridW = cellSize * 5 + gap * 4;
  const gridH = cellSize * 3 + gap * 2;
  const originX = (width - gridW) / 2;
  const originY = (height - gridH) / 2;

  const cells = [];
  for (let k = 0; k < 15; k += 1) {
    const row = Math.floor(k / 5);
    const col = k % 5;
    const x = originX + col * (cellSize + gap);
    const y = originY + row * (cellSize + gap);
    cells.push({
      key: k,
      row,
      col,
      x,
      y,
      size: cellSize,
      cx: x + cellSize / 2,
      cy: y + cellSize / 2,
    });
  }
  return { cells, cellSize, gap, originX, originY, gridW, gridH };
}

export function hitTestApproachKey(canvas, clientX, clientY) {
  if (!canvas) return -1;
  const rect = canvas.getBoundingClientRect();
  const x = clientX - rect.left;
  const y = clientY - rect.top;
  const { cells } = computeApproachLayout(rect.width, rect.height);
  for (const c of cells) {
    if (x >= c.x && x <= c.x + c.size && y >= c.y && y <= c.y + c.size) {
      return c.key;
    }
  }
  return -1;
}

function drawSkyRowGeometry(ctx, row, cx, cy, radius, strokeColor) {
  ctx.save();
  ctx.strokeStyle = strokeColor;
  ctx.lineWidth = 1.4;
  ctx.beginPath();
  if (row === 0) {
    // Diamond
    ctx.moveTo(cx, cy - radius);
    ctx.lineTo(cx + radius, cy);
    ctx.lineTo(cx, cy + radius);
    ctx.lineTo(cx - radius, cy);
    ctx.closePath();
  } else if (row === 1) {
    // Circle
    ctx.arc(cx, cy, radius * 0.92, 0, Math.PI * 2);
  } else {
    // Rounded Square
    const r = radius * 0.85;
    if (ctx.roundRect) ctx.roundRect(cx - r, cy - r, r * 2, r * 2, 4);
    else ctx.rect(cx - r, cy - r, r * 2, r * 2);
  }
  ctx.stroke();
  ctx.restore();
}

function drawRoundedRect(ctx, x, y, w, h, r) {
  ctx.beginPath();
  if (ctx.roundRect) ctx.roundRect(x, y, w, h, r);
  else ctx.rect(x, y, w, h);
}

export function drawApproachStage(canvas, events, posMs, opts = {}) {
  if (!canvas) return;
  const rect = canvas.getBoundingClientRect();
  const width = Math.max(280, Math.round(rect.width || canvas.clientWidth || 680));
  const height = Math.max(240, Math.round(rect.height || canvas.clientHeight || 420));
  const dpr = Math.min(window.devicePixelRatio || 1, 2);
  const pxW = Math.round(width * dpr);
  const pxH = Math.round(height * dpr);
  if (canvas.width !== pxW || canvas.height !== pxH) {
    canvas.width = pxW;
    canvas.height = pxH;
  }

  const ctx = canvas.getContext("2d");
  ctx.setTransform(dpr, 0, 0, dpr, 0, 0);

  const theme = opts.theme === "light" ? "light" : "dark";
  const pal = PALETTES[theme];
  const rowColors = ROW_THEMES[theme];
  const lookaheadMs = opts.lookaheadMs || 1100;
  const labelStyle = opts.labelStyle || "solfege";
  const pressedKeys = opts.pressedKeys || new Set();
  const waitTargetKeys = opts.waitTargetKeys || null;

  ctx.fillStyle = pal.bg;
  ctx.fillRect(0, 0, width, height);

  const { cells, cellSize } = computeApproachLayout(width, height);

  // Collect active & upcoming notes within lookahead window
  const activeSet = new Set();
  const rings = []; // { key, progress: 0 (far) -> 1 (hit), isChord }
  const nextCenters = [];

  for (let i = 0; i < events.length; i += 1) {
    const ev = events[i];
    const dt = ev.startMs - posMs;
    if (dt > lookaheadMs) break;
    if (posMs >= ev.startMs - 25 && posMs <= ev.startMs + Math.max(150, ev.durationMs)) {
      for (const k of ev.keys) activeSet.add(k);
    }
    if (dt >= -90 && dt <= lookaheadMs) {
      const progress = Math.max(0, Math.min(1, 1 - dt / lookaheadMs));
      for (const k of ev.keys) {
        rings.push({ key: k, progress, isChord: ev.keys.length > 1 });
      }
      if (dt > 0 && nextCenters.length < 3) {
        // Average center for subtle guide line
        let sx = 0;
        let sy = 0;
        for (const k of ev.keys) {
          sx += cells[k].cx;
          sy += cells[k].cy;
        }
        nextCenters.push({ x: sx / ev.keys.length, y: sy / ev.keys.length });
      }
    }
  }

  // Subtle starlight guide line linking next consecutive targets
  if (nextCenters.length >= 2) {
    ctx.save();
    ctx.strokeStyle = pal.guideLine;
    ctx.lineWidth = 2;
    ctx.setLineDash([5, 6]);
    ctx.beginPath();
    ctx.moveTo(nextCenters[0].x, nextCenters[0].y);
    for (let i = 1; i < nextCenters.length; i += 1) {
      ctx.lineTo(nextCenters[i].x, nextCenters[i].y);
    }
    ctx.stroke();
    ctx.restore();
  }

  // Draw 5x3 Sky tactile cells
  const radius = Math.max(12, cellSize * 0.18);
  for (const c of cells) {
    const rowColor = rowColors[c.row];
    const isActive = activeSet.has(c.key) || pressedKeys.has(c.key);
    const isWait = Boolean(waitTargetKeys && waitTargetKeys.has(c.key));

    drawRoundedRect(ctx, c.x, c.y, c.size, c.size, radius);
    if (isActive) {
      ctx.fillStyle = rowColor;
    } else if (isWait) {
      ctx.fillStyle = pal.waitFill;
    } else {
      ctx.fillStyle = pal.padBg;
    }
    ctx.fill();

    ctx.lineWidth = isActive || isWait ? 2.2 : 1.2;
    ctx.strokeStyle = isActive ? rowColor : isWait ? rowColors[1] : pal.padBorder;
    ctx.stroke();

    // Subtle bottom octave accent strip
    if (!isActive) {
      ctx.save();
      ctx.fillStyle = rowColor;
      ctx.globalAlpha = theme === "light" ? 0.55 : 0.48;
      drawRoundedRect(ctx, c.x + c.size * 0.24, c.y + c.size - 5, c.size * 0.52, 3, 2);
      ctx.fill();
      ctx.restore();
    }

    // Authentic Sky row geometric watermark (Diamond / Circle / Square)
    drawSkyRowGeometry(
      ctx,
      c.row,
      c.cx,
      c.cy,
      c.size * 0.30,
      isActive ? "rgba(255,255,255,0.34)" : pal.geoStroke,
    );

    // Key notation label
    ctx.textAlign = "center";
    ctx.textBaseline = "middle";
    ctx.fillStyle = isActive ? pal.activeText : pal.text;
    ctx.font = `700 ${Math.round(Math.max(15, cellSize * 0.25))}px -apple-system, 'Segoe UI', 'Microsoft YaHei', sans-serif`;
    ctx.fillText(formatKeyLabel(c.key, labelStyle), c.cx, c.cy);
  }
  ctx.textBaseline = "alphabetic";
  ctx.textAlign = "left";

  // Draw shrinking Approaching Circles on top of cells
  for (const r of rings) {
    const c = cells[r.key];
    if (!c) continue;
    const rowColor = rowColors[c.row];
    const startRad = c.size * 0.86;
    const endRad = c.size * 0.42;
    const curRad = startRad - (startRad - endRad) * r.progress;
    const alpha = Math.min(1, 0.22 + r.progress * 0.78);

    ctx.save();
    ctx.strokeStyle = rowColor;
    ctx.globalAlpha = alpha;
    ctx.lineWidth = r.progress > 0.86 ? 3.5 : 2.4;
    ctx.beginPath();
    ctx.arc(c.cx, c.cy, curRad, 0, Math.PI * 2);
    ctx.stroke();

    // Expanding subtle ripple on impact
    if (r.progress > 0.94) {
      const ripple = (r.progress - 0.94) / 0.06;
      ctx.globalAlpha = (1 - ripple) * 0.55;
      ctx.lineWidth = 2;
      ctx.beginPath();
      ctx.arc(c.cx, c.cy, endRad + ripple * c.size * 0.28, 0, Math.PI * 2);
      ctx.stroke();
    }
    ctx.restore();
  }
}
