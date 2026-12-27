import { KEY_SOLFEGE, formatKeyLabel, gradeDifficulty } from "./workshop-core.js";
import { generateQrMatrix } from "./qr-lite.js";

const ROW_COLORS = [
  "#7de2f4", // Row 0 (Keys 0..4): Sky Cyan
  "#f6d874", // Row 1 (Keys 5..9): Starlight Gold
  "#f5a998", // Row 2 (Keys 10..14): Sunset Coral
];

function safeFilename(title, suffix) {
  return `${String(title || "skypractice-song").replace(/[\\/:*?"<>|]/g, "_").trim() || "skypractice-song"}${suffix}`;
}

function roundRectPath(ctx, x, y, w, h, r) {
  const rad = Math.min(r, w / 2, h / 2);
  ctx.beginPath();
  ctx.moveTo(x + rad, y);
  ctx.arcTo(x + w, y, x + w, y + h, rad);
  ctx.arcTo(x + w, y + h, x, y + h, rad);
  ctx.arcTo(x, y + h, x, y, rad);
  ctx.arcTo(x, y, x + w, y, rad);
  ctx.closePath();
}

function drawStarsBackground(ctx, width, height, theme = "starlight") {
  const grad = ctx.createLinearGradient(0, 0, width * 0.35, height);
  if (theme === "sunset") {
    grad.addColorStop(0, "#1c1f40");
    grad.addColorStop(0.42, "#4a3b69");
    grad.addColorStop(0.78, "#9c606e");
    grad.addColorStop(1, "#d99873");
  } else {
    grad.addColorStop(0, "#0b1e30");
    grad.addColorStop(0.45, "#153d59");
    grad.addColorStop(0.82, "#245d7b");
    grad.addColorStop(1, "#377b96");
  }
  ctx.fillStyle = grad;
  ctx.fillRect(0, 0, width, height);

  // Soft aurora glows
  const glow1 = ctx.createRadialGradient(width * 0.82, height * 0.14, 10, width * 0.82, height * 0.14, width * 0.55);
  glow1.addColorStop(0, theme === "sunset" ? "rgba(255, 206, 146, 0.28)" : "rgba(142, 219, 234, 0.22)");
  glow1.addColorStop(1, "rgba(0,0,0,0)");
  ctx.fillStyle = glow1;
  ctx.fillRect(0, 0, width, height);

  const glow2 = ctx.createRadialGradient(width * 0.15, height * 0.78, 10, width * 0.15, height * 0.78, width * 0.52);
  glow2.addColorStop(0, "rgba(241, 210, 111, 0.18)");
  glow2.addColorStop(1, "rgba(0,0,0,0)");
  ctx.fillStyle = glow2;
  ctx.fillRect(0, 0, width, height);

  // Deterministic subtle starlight sparkles
  let seed = 4219;
  const rand = () => {
    seed = (seed * 16807) % 2147483647;
    return (seed - 1) / 2147483646;
  };
  const starCount = Math.min(120, Math.floor((width * height) / 14000));
  for (let i = 0; i < starCount; i += 1) {
    const sx = rand() * width;
    const sy = rand() * height;
    const sr = 0.8 + rand() * 2.1;
    ctx.fillStyle = `rgba(255, 250, 230, ${(0.18 + rand() * 0.55).toFixed(2)})`;
    ctx.beginPath();
    ctx.arc(sx, sy, sr, 0, Math.PI * 2);
    ctx.fill();
  }
}

function drawMiniKeyGrid(ctx, x, y, keys, cellW = 7, gap = 2.5) {
  const keySet = new Set(keys);
  for (let row = 0; row < 3; row += 1) {
    for (let col = 0; col < 5; col += 1) {
      const k = row * 5 + col;
      const cx = x + col * (cellW + gap);
      const cy = y + row * (cellW + gap);
      const active = keySet.has(k);
      ctx.fillStyle = active ? ROW_COLORS[row] : "rgba(255, 255, 255, 0.16)";
      ctx.beginPath();
      ctx.arc(cx + cellW / 2, cy + cellW / 2, active ? cellW * 0.5 : cellW * 0.34, 0, Math.PI * 2);
      ctx.fill();
    }
  }
}

function formatDurationText(events) {
  if (!events.length) return "0:00";
  const maxEnd = Math.max(...events.map((e) => e.startMs + e.durationMs));
  const sec = Math.max(1, Math.round(maxEnd / 1000));
  return `${Math.floor(sec / 60)}:${String(sec % 60).padStart(2, "0")}`;
}

function canvasToBlob(canvas, type = "image/png") {
  return new Promise((resolve, reject) => {
    canvas.toBlob((blob) => {
      if (blob) resolve(blob);
      else reject(new Error("Canvas 导出图片失败"));
    }, type);
  });
}

export function triggerDownload(blob, filename) {
  const url = URL.createObjectURL(blob);
  const link = document.createElement("a");
  link.href = url;
  link.download = filename;
  link.style.display = "none";
  document.body.append(link);
  link.click();
  window.setTimeout(() => {
    link.remove();
    URL.revokeObjectURL(url);
  }, 1500);
}

// 1. Xiaohongshu Cozy Sheet Card PNG Exporter (1080px crisp long card!)
export async function exportSheetCardPng(song, options = {}) {
  const theme = options.theme === "sunset" ? "sunset" : "starlight";
  const labelStyle = options.labelStyle || "solfege";
  const maxEvents = Math.min(song.events.length, options.maxEvents || 240);
  const events = song.events.slice(0, maxEvents);
  const truncated = song.events.length > maxEvents;
  const diff = gradeDifficulty(song.events);
  const starsText = "★".repeat(diff.stars) + "☆".repeat(5 - diff.stars);

  const width = 1080;
  const padX = 56;
  const cols = 8;
  const cellW = Math.floor((width - padX * 2 - 48) / cols);
  const cellH = 88;
  const rowsCount = Math.max(1, Math.ceil(events.length / cols));

  // Build section lookup by event index
  const sectionByEvent = new Map();
  if (Array.isArray(song.sections)) {
    for (const sec of song.sections) {
      const idx = events.findIndex((e) => e.startMs >= sec.timeMs);
      if (idx >= 0 && !sectionByEvent.has(idx)) sectionByEvent.set(idx, sec.name);
    }
  }

  // Group events into visual rows, inserting section header rows
  const visualRows = [];
  let rowBuf = [];
  for (let i = 0; i < events.length; i += 1) {
    if (sectionByEvent.has(i)) {
      if (rowBuf.length) {
        visualRows.push({ type: "notes", items: rowBuf });
        rowBuf = [];
      }
      visualRows.push({ type: "section", name: sectionByEvent.get(i) });
    }
    rowBuf.push(events[i]);
    if (rowBuf.length === cols) {
      visualRows.push({ type: "notes", items: rowBuf });
      rowBuf = [];
    }
  }
  if (rowBuf.length) visualRows.push({ type: "notes", items: rowBuf });

  const headerH = 268;
  const bodyH = visualRows.reduce((h, r) => h + (r.type === "section" ? 48 : cellH + 10), 44) + (truncated ? 44 : 0);
  const footerH = 196;
  const height = Math.max(1350, headerH + bodyH + footerH + 64);

  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");

  drawStarsBackground(ctx, width, height, theme);

  // Outer frosted glass card
  roundRectPath(ctx, 32, 32, width - 64, height - 64, 28);
  ctx.fillStyle = "rgba(10, 26, 40, 0.56)";
  ctx.fill();
  ctx.strokeStyle = "rgba(220, 240, 250, 0.28)";
  ctx.lineWidth = 2;
  ctx.stroke();

  // Header badge
  ctx.fillStyle = "rgba(241, 210, 111, 0.16)";
  roundRectPath(ctx, padX + 12, 68, 224, 38, 19);
  ctx.fill();
  ctx.strokeStyle = "rgba(241, 210, 111, 0.5)";
  ctx.lineWidth = 1.5;
  ctx.stroke();
  ctx.fillStyle = "#f6dc84";
  ctx.font = "600 18px 'Microsoft YaHei', 'Segoe UI', sans-serif";
  ctx.fillText("✦ 云间练琴 · 15键简谱卡", padX + 26, 94);

  // Song title
  ctx.fillStyle = "#ffffff";
  ctx.font = "700 44px 'Microsoft YaHei', 'Segoe UI', sans-serif";
  const displayTitle = song.title.length > 18 ? `${song.title.slice(0, 18)}…` : song.title;
  ctx.fillText(displayTitle, padX + 12, 162);

  // Author & stars row
  ctx.fillStyle = "#d9ecf5";
  ctx.font = "400 22px 'Microsoft YaHei', 'Segoe UI', sans-serif";
  ctx.fillText(`制谱：${song.author || "未注明"}`, padX + 12, 204);

  ctx.fillStyle = "#f6d874";
  ctx.font = "600 22px 'Microsoft YaHei', 'Segoe UI', sans-serif";
  ctx.fillText(`${starsText}  ${diff.label}`, padX + 340, 204);

  // Stats pills
  const pills = [
    `${song.events.length} 音符`,
    `时长 ${formatDurationText(song.events)}`,
    song.bpm ? `${song.bpm} BPM` : "自由速度",
    `最大 ${diff.maxChord} 音和弦`,
  ];
  let px = padX + 12;
  ctx.font = "500 18px 'Microsoft YaHei', 'Segoe UI', sans-serif";
  for (const pill of pills) {
    const tw = ctx.measureText(pill).width + 28;
    roundRectPath(ctx, px, 224, tw, 34, 17);
    ctx.fillStyle = "rgba(255, 255, 255, 0.11)";
    ctx.fill();
    ctx.fillStyle = "#e6f4fa";
    ctx.fillText(pill, px + 14, 247);
    px += tw + 12;
  }

  // Divider
  ctx.strokeStyle = "rgba(220, 240, 250, 0.22)";
  ctx.lineWidth = 1.5;
  ctx.beginPath();
  ctx.moveTo(padX + 12, headerH + 8);
  ctx.lineTo(width - padX - 12, headerH + 8);
  ctx.stroke();

  // Render notes & mini 3x5 key grids
  let curY = headerH + 34;
  for (const row of visualRows) {
    if (row.type === "section") {
      ctx.fillStyle = "#f6d874";
      ctx.font = "700 22px 'Microsoft YaHei', 'Segoe UI', sans-serif";
      ctx.fillText(`♪ ${row.name}`, padX + 14, curY + 28);
      curY += 48;
      continue;
    }

    for (let col = 0; col < row.items.length; col += 1) {
      const ev = row.items[col];
      const cx = padX + 12 + col * cellW;
      const isChord = ev.keys.length > 1;
      const topRow = Math.floor(ev.keys[ev.keys.length - 1] / 5);

      roundRectPath(ctx, cx + 4, curY, cellW - 8, cellH, 12);
      ctx.fillStyle = isChord ? "rgba(241, 210, 111, 0.14)" : "rgba(255, 255, 255, 0.07)";
      ctx.fill();
      ctx.strokeStyle = isChord ? "rgba(241, 210, 111, 0.42)" : "rgba(220, 240, 250, 0.16)";
      ctx.lineWidth = 1;
      ctx.stroke();

      // Notation text
      const labels = ev.keys.map((k) => formatKeyLabel(k, labelStyle));
      const text = isChord ? labels.slice(0, 3).join(" ") + (labels.length > 3 ? "…" : "") : labels[0];
      ctx.fillStyle = ROW_COLORS[topRow] || "#ffffff";
      ctx.font = isChord ? "700 20px 'Segoe UI', 'Microsoft YaHei', sans-serif" : "700 26px 'Segoe UI', 'Microsoft YaHei', sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(text, cx + cellW / 2, curY + 34);
      ctx.textAlign = "left";

      // Mini 3x5 key dot grid centered at bottom of cell
      const gridW = 5 * 7 + 4 * 2.5;
      drawMiniKeyGrid(ctx, cx + (cellW - gridW) / 2, curY + 46, ev.keys, 6.8, 2.5);
    }
    curY += cellH + 10;
  }

  if (truncated) {
    ctx.fillStyle = "rgba(224, 237, 244, 0.72)";
    ctx.font = "400 18px 'Microsoft YaHei', sans-serif";
    ctx.fillText(`… 完整曲谱共 ${song.events.length} 个音符，扫码或在「云间练琴」打开完整练习`, padX + 16, curY + 26);
  }

  // Footer with optional offline QR code
  const footY = height - footerH - 36;
  ctx.strokeStyle = "rgba(220, 240, 250, 0.22)";
  ctx.beginPath();
  ctx.moveTo(padX + 12, footY);
  ctx.lineTo(width - padX - 12, footY);
  ctx.stroke();

  ctx.fillStyle = "#ffffff";
  ctx.font = "700 26px 'Microsoft YaHei', sans-serif";
  ctx.fillText("云间练琴 · SkyPractice", padX + 14, footY + 58);
  ctx.fillStyle = "#c8e3f0";
  ctx.font = "400 20px 'Microsoft YaHei', sans-serif";
  ctx.fillText("零外挂 · 纯手打 · 15键治愈系练琴工坊", padX + 14, footY + 96);
  ctx.fillStyle = "rgba(224, 237, 244, 0.7)";
  ctx.font = "400 17px 'Microsoft YaHei', sans-serif";
  ctx.fillText("低音 1~7 (青)  ·  中音 1•~7• (金)  ·  高音 1•• (珊瑚)", padX + 14, footY + 134);

  if (options.qrPayload) {
    try {
      const qr = generateQrMatrix(options.qrPayload, { ecc: "L" });
      const qrBox = 148;
      const qrX = width - padX - qrBox - 14;
      const qrY = footY + 24;
      roundRectPath(ctx, qrX - 8, qrY - 8, qrBox + 16, qrBox + 16, 12);
      ctx.fillStyle = "#ffffff";
      ctx.fill();
      const mod = qrBox / qr.size;
      ctx.fillStyle = "#0e2638";
      for (let y = 0; y < qr.size; y += 1) {
        for (let x = 0; x < qr.size; x += 1) {
          if (qr.matrix[y][x]) {
            ctx.fillRect(qrX + x * mod, qrY + y * mod, Math.ceil(mod), Math.ceil(mod));
          }
        }
      }
    } catch {
      // Skip QR if payload too large for QR
    }
  }

  const blob = await canvasToBlob(canvas, "image/png");
  return {
    blob,
    dataUrl: canvas.toDataURL("image/png"),
    filename: safeFilename(song.title, "-简谱卡.png"),
    width,
    height,
  };
}

// 2. Polaroid Achievement Card PNG Exporter (1080 x 1350)
export async function exportAchievementCardPng(song, stats = {}) {
  const width = 1080;
  const height = 1350;
  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");

  drawStarsBackground(ctx, width, height, stats.theme || "starlight");

  // Polaroid white card frame
  const cardX = 86;
  const cardY = 84;
  const cardW = width - 172;
  const cardH = height - 168;
  ctx.save();
  ctx.shadowColor = "rgba(4, 14, 24, 0.52)";
  ctx.shadowBlur = 42;
  ctx.shadowOffsetY = 18;
  roundRectPath(ctx, cardX, cardY, cardW, cardH, 24);
  ctx.fillStyle = "#faf7f0";
  ctx.fill();
  ctx.restore();

  // Inner photo window (cozy starlight constellation)
  const photoX = cardX + 44;
  const photoY = cardY + 44;
  const photoW = cardW - 88;
  const photoH = 740;
  ctx.save();
  roundRectPath(ctx, photoX, photoY, photoW, photoH, 16);
  ctx.clip();
  drawStarsBackground(ctx, width, height, "sunset");

  // Constellation note map of the song
  const duration = Math.max(1, ...song.events.map((e) => e.startMs + e.durationMs));
  ctx.strokeStyle = "rgba(246, 216, 116, 0.35)";
  ctx.lineWidth = 2;
  ctx.beginPath();
  song.events.slice(0, 180).forEach((ev, idx) => {
    const nx = photoX + 46 + (ev.startMs / duration) * (photoW - 92);
    const avgK = ev.keys.reduce((s, k) => s + k, 0) / ev.keys.length;
    const ny = photoY + 560 - (avgK / 14) * 320;
    if (idx === 0) ctx.moveTo(nx, ny);
    else ctx.lineTo(nx, ny);
  });
  ctx.stroke();

  song.events.slice(0, 180).forEach((ev) => {
    const nx = photoX + 46 + (ev.startMs / duration) * (photoW - 92);
    ev.keys.forEach((k) => {
      const ny = photoY + 560 - (k / 14) * 320;
      const row = Math.floor(k / 5);
      ctx.fillStyle = ROW_COLORS[row];
      ctx.beginPath();
      ctx.arc(nx, ny, 5.5, 0, Math.PI * 2);
      ctx.fill();
    });
  });

  // Top achievement badge
  roundRectPath(ctx, photoX + 36, photoY + 34, 246, 48, 24);
  ctx.fillStyle = "rgba(241, 210, 111, 0.22)";
  ctx.fill();
  ctx.strokeStyle = "rgba(241, 210, 111, 0.72)";
  ctx.lineWidth = 2;
  ctx.stroke();
  ctx.fillStyle = "#fff4cc";
  ctx.font = "700 22px 'Microsoft YaHei', sans-serif";
  ctx.fillText("✦ 纯手打弹奏成就", photoX + 58, photoY + 66);

  // Big stats overlay at bottom of photo
  const accuracy = stats.accuracy != null ? `${Math.round(stats.accuracy)}%` : "100%";
  const maxCombo = stats.maxCombo != null ? String(stats.maxCombo) : String(song.events.length);
  const speed = stats.speed ? `${stats.speed}x` : "1x";
  const hits = stats.hits != null ? String(stats.hits) : String(song.events.length);

  roundRectPath(ctx, photoX + 28, photoY + photoH - 134, photoW - 56, 106, 14);
  ctx.fillStyle = "rgba(8, 20, 34, 0.68)";
  ctx.fill();

  const metrics = [
    ["弹奏准确", accuracy],
    ["最高连击", maxCombo],
    ["完成音符", hits],
    ["练习速度", speed],
  ];
  const mW = (photoW - 56) / 4;
  metrics.forEach(([label, val], idx) => {
    const mx = photoX + 28 + idx * mW + mW / 2;
    ctx.textAlign = "center";
    ctx.fillStyle = "#f6d874";
    ctx.font = "700 32px 'Segoe UI', 'Microsoft YaHei', sans-serif";
    ctx.fillText(val, mx, photoY + photoH - 80);
    ctx.fillStyle = "#d2e8f2";
    ctx.font = "400 17px 'Microsoft YaHei', sans-serif";
    ctx.fillText(label, mx, photoY + photoH - 48);
  });
  ctx.textAlign = "left";
  ctx.restore();

  // Polaroid caption area
  const diff = gradeDifficulty(song.events);
  const starsText = "★".repeat(diff.stars) + "☆".repeat(5 - diff.stars);
  ctx.fillStyle = "#162d3d";
  ctx.font = "700 44px 'Microsoft YaHei', sans-serif";
  const titleText = song.title.length > 16 ? `${song.title.slice(0, 16)}…` : song.title;
  ctx.fillText(titleText, photoX + 8, photoY + photoH + 92);

  ctx.fillStyle = "#d49a28";
  ctx.font = "700 24px 'Microsoft YaHei', sans-serif";
  ctx.fillText(`${starsText}  ${diff.label}`, photoX + 8, photoY + photoH + 140);

  ctx.fillStyle = "#526978";
  ctx.font = "400 22px 'Microsoft YaHei', sans-serif";
  ctx.fillText("“在云端用双手弹响的旋律 · 零外挂纯手打”", photoX + 8, photoY + photoH + 196);

  const dateStr = new Date().toLocaleDateString("zh-CN", { year: "numeric", month: "2-digit", day: "2-digit" });
  ctx.fillStyle = "#7a8f9c";
  ctx.font = "500 20px 'Segoe UI', 'Microsoft YaHei', sans-serif";
  ctx.fillText(`云间练琴 SkyPractice  ·  ${dateStr}`, photoX + 8, photoY + photoH + 264);

  const blob = await canvasToBlob(canvas, "image/png");
  return {
    blob,
    dataUrl: canvas.toDataURL("image/png"),
    filename: safeFilename(song.title, "-纯手打成就卡.png"),
    width,
    height,
  };
}

// 3. Desktop 9:16 Waterfall Teaching Video Exporter (gracefully signals unsupported on mobile/WebView)
export function canExportWaterfallVideo() {
  if (typeof window === "undefined" || typeof document === "undefined") return false;
  if (typeof MediaRecorder === "undefined") return false;
  const proto = globalThis.HTMLCanvasElement?.prototype;
  if (!proto || typeof proto.captureStream !== "function") return false;
  const candidates = [
    "video/webm;codecs=vp9,opus",
    "video/webm;codecs=vp8,opus",
    "video/webm",
    "video/mp4",
  ];
  return candidates.some((m) => MediaRecorder.isTypeSupported(m));
}

export async function exportWaterfallVideo(song, synth, options = {}) {
  if (!canExportWaterfallVideo()) {
    return {
      supported: false,
      reason: "当前浏览器不支持直接合成视频，请使用「纯净演播模式」直接全屏录屏",
    };
  }

  const width = 720;
  const height = 1280;
  const fps = 30;
  const lookaheadMs = 2200;
  const leadInMs = 1000;
  const tailMs = 1400;
  const speed = Math.max(0.5, Math.min(1.5, Number(options.speed) || 1));
  const labelStyle = options.labelStyle || "solfege";
  const theme = options.theme === "sunset" ? "sunset" : "starlight";

  const canvas = document.createElement("canvas");
  canvas.width = width;
  canvas.height = height;
  const ctx = canvas.getContext("2d");

  const stream = canvas.captureStream(fps);
  let audioDest = null;
  if (synth && synth.instrument !== "mute" && synth.isAvailable()) {
    try {
      await synth.unlockAudio();
      const audioCtx = synth.getAudioContext();
      if (audioCtx && typeof audioCtx.createMediaStreamDestination === "function") {
        audioDest = audioCtx.createMediaStreamDestination();
        synth.attachRecordingDestination(audioDest);
        for (const track of audioDest.stream.getAudioTracks()) {
          stream.addTrack(track);
        }
      }
    } catch {
      audioDest = null;
    }
  }

  const mimeCandidates = [
    "video/webm;codecs=vp9,opus",
    "video/webm;codecs=vp8,opus",
    "video/webm",
    "video/mp4",
  ];
  const mimeType = mimeCandidates.find((m) => MediaRecorder.isTypeSupported(m)) || "video/webm";
  const recorder = new MediaRecorder(stream, {
    mimeType,
    videoBitsPerSecond: 3_600_000,
  });

  const chunks = [];
  recorder.ondataavailable = (ev) => {
    if (ev.data && ev.data.size > 0) chunks.push(ev.data);
  };

  const songDur = Math.max(1000, ...song.events.map((e) => e.startMs + e.durationMs));
  const totalSongEnd = songDur + tailMs;
  const diff = gradeDifficulty(song.events);
  const starsText = "★".repeat(diff.stars) + "☆".repeat(5 - diff.stars);

  const hitY = 820;
  const waterfallTop = 188;
  const laneAreaLeft = 40;
  const laneAreaWidth = width - 80;
  const laneW = laneAreaWidth / 15;

  return new Promise((resolve, reject) => {
    let rafId = 0;
    let nextTriggerIdx = 0;
    const hitRipples = [];
    let cancelled = false;

    const cleanup = () => {
      cancelAnimationFrame(rafId);
      if (synth && audioDest) synth.attachRecordingDestination(null);
      stream.getTracks().forEach((t) => t.stop());
    };

    if (options.signal) {
      options.signal.addEventListener("abort", () => {
        cancelled = true;
        if (recorder.state !== "inactive") recorder.stop();
      }, { once: true });
    }

    recorder.onerror = (err) => {
      cleanup();
      reject(err.error || new Error("视频录制失败"));
    };

    recorder.onstop = () => {
      cleanup();
      if (cancelled) {
        resolve({ supported: true, cancelled: true });
        return;
      }
      const ext = mimeType.includes("mp4") ? ".mp4" : ".webm";
      const blob = new Blob(chunks, { type: mimeType });
      resolve({
        supported: true,
        cancelled: false,
        blob,
        mimeType,
        filename: safeFilename(song.title, `-教学瀑布流${ext}`),
      });
    };

    recorder.start(250);
    const startWall = performance.now();

    const drawFrame = (nowWall) => {
      if (cancelled) return;
      const posMs = (nowWall - startWall) * speed - leadInMs;

      // Trigger audio & ripples
      while (nextTriggerIdx < song.events.length && song.events[nextTriggerIdx].startMs <= posMs) {
        const ev = song.events[nextTriggerIdx];
        if (synth) synth.playKeys(ev.keys, ev.durationMs / speed);
        for (const k of ev.keys) hitRipples.push({ key: k, bornAt: nowWall });
        nextTriggerIdx += 1;
      }

      drawStarsBackground(ctx, width, height, theme);

      // Header
      ctx.fillStyle = "#ffffff";
      ctx.font = "700 36px 'Microsoft YaHei', sans-serif";
      ctx.textAlign = "center";
      ctx.fillText(song.title.slice(0, 16), width / 2, 74);
      ctx.fillStyle = "#f6d874";
      ctx.font = "600 20px 'Microsoft YaHei', sans-serif";
      ctx.fillText(`${starsText} · ${diff.label} · ${speed}x`, width / 2, 112);

      // Progress bar
      const pct = Math.max(0, Math.min(1, posMs / songDur));
      roundRectPath(ctx, 72, 138, width - 144, 8, 4);
      ctx.fillStyle = "rgba(255,255,255,0.16)";
      ctx.fill();
      roundRectPath(ctx, 72, 138, (width - 144) * pct, 8, 4);
      ctx.fillStyle = "#f6d874";
      ctx.fill();

      // 15 Waterfall Lanes
      for (let k = 0; k < 15; k += 1) {
        const lx = laneAreaLeft + k * laneW;
        ctx.fillStyle = k % 2 === 0 ? "rgba(255,255,255,0.035)" : "rgba(255,255,255,0.015)";
        ctx.fillRect(lx, waterfallTop, laneW - 1, hitY - waterfallTop);
      }

      // Falling notes
      const activeKeySet = new Set();
      for (const ev of song.events) {
        const dt = ev.startMs - posMs;
        if (dt > lookaheadMs) break;
        if (ev.startMs + ev.durationMs < posMs - 100) continue;
        const isActive = posMs >= ev.startMs && posMs <= ev.startMs + Math.max(180, ev.durationMs);
        const yBottom = hitY - (dt / lookaheadMs) * (hitY - waterfallTop);
        const noteH = Math.max(18, (ev.durationMs / lookaheadMs) * (hitY - waterfallTop));
        const yTop = Math.max(waterfallTop, yBottom - noteH);
        const drawH = Math.max(8, Math.min(hitY, yBottom) - yTop);

        for (const k of ev.keys) {
          if (isActive) activeKeySet.add(k);
          const row = Math.floor(k / 5);
          const lx = laneAreaLeft + k * laneW + 3;
          roundRectPath(ctx, lx, yTop, laneW - 7, drawH, 7);
          ctx.fillStyle = ROW_COLORS[row];
          ctx.globalAlpha = isActive ? 1 : 0.88;
          ctx.fill();
          ctx.globalAlpha = 1;
        }
      }

      // Golden Hit Line
      ctx.strokeStyle = "rgba(255, 245, 195, 0.85)";
      ctx.lineWidth = 3;
      ctx.beginPath();
      ctx.moveTo(laneAreaLeft, hitY);
      ctx.lineTo(laneAreaLeft + laneAreaWidth, hitY);
      ctx.stroke();

      // 3x5 Sky Pad at bottom
      const padLeft = 56;
      const padTop = 860;
      const padGap = 14;
      const keyW = (width - padLeft * 2 - padGap * 4) / 5;
      const keyH = 92;

      for (let k = 0; k < 15; k += 1) {
        const row = Math.floor(k / 5);
        const col = k % 5;
        const kx = padLeft + col * (keyW + padGap);
        const ky = padTop + row * (keyH + padGap);
        const active = activeKeySet.has(k);

        roundRectPath(ctx, kx, ky, keyW, keyH, 16);
        ctx.fillStyle = active ? ROW_COLORS[row] : "rgba(18, 44, 62, 0.72)";
        ctx.fill();
        ctx.strokeStyle = active ? "#ffffff" : "rgba(210, 236, 248, 0.35)";
        ctx.lineWidth = active ? 3 : 1.5;
        ctx.stroke();

        ctx.fillStyle = active ? "#0e2230" : "#eef7fb";
        ctx.font = "700 28px 'Segoe UI', 'Microsoft YaHei', sans-serif";
        ctx.textAlign = "center";
        ctx.fillText(formatKeyLabel(k, labelStyle) || KEY_SOLFEGE[k], kx + keyW / 2, ky + keyH / 2 + 10);
      }

      // Hit ripples
      for (let i = hitRipples.length - 1; i >= 0; i -= 1) {
        const age = (nowWall - hitRipples[i].bornAt) / 420;
        if (age >= 1) {
          hitRipples.splice(i, 1);
          continue;
        }
        const k = hitRipples[i].key;
        const row = Math.floor(k / 5);
        const col = k % 5;
        const cx = padLeft + col * (keyW + padGap) + keyW / 2;
        const cy = padTop + row * (keyH + padGap) + keyH / 2;
        ctx.strokeStyle = ROW_COLORS[row];
        ctx.globalAlpha = 1 - age;
        ctx.lineWidth = 3;
        ctx.beginPath();
        ctx.arc(cx, cy, 28 + age * 42, 0, Math.PI * 2);
        ctx.stroke();
        ctx.globalAlpha = 1;
      }

      // Bottom subtle watermark
      ctx.fillStyle = "rgba(235, 246, 252, 0.72)";
      ctx.font = "500 20px 'Microsoft YaHei', sans-serif";
      ctx.textAlign = "center";
      ctx.fillText("云间练琴 · SkyPractice 纯手打教学", width / 2, height - 42);
      ctx.textAlign = "left";

      if (options.onProgress) {
        options.onProgress(Math.max(0, Math.min(100, Math.round(((posMs + leadInMs) / (totalSongEnd + leadInMs)) * 100))));
      }

      if (posMs >= totalSongEnd) {
        recorder.stop();
        return;
      }
      rafId = requestAnimationFrame(drawFrame);
    };

    rafId = requestAnimationFrame(drawFrame);
  });
}
