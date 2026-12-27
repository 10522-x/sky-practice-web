import { LIMITS, contentId, normalizeEvents } from "./workshop-core.js";

const SPZ_VERSION = 0x01;
const MAX_TEXT_BYTES = 300;
const MAX_DECOMPRESSED_BYTES = 4_000_000;
const SPZ_EXTRACT_RE = /SPZ1Z?:[A-Za-z0-9_-]{8,}/;

const encoder = new TextEncoder();
const decoder = new TextDecoder("utf-8", { fatal: false });

const B64_ALPHABET = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
const B64_LOOKUP = new Int16Array(128).fill(-1);
for (let i = 0; i < B64_ALPHABET.length; i += 1) {
  B64_LOOKUP[B64_ALPHABET.charCodeAt(i)] = i;
}

export function base64UrlEncode(bytes) {
  let out = "";
  const len = bytes.length;
  let i = 0;
  for (; i + 2 < len; i += 3) {
    const n = (bytes[i] << 16) | (bytes[i + 1] << 8) | bytes[i + 2];
    out += B64_ALPHABET[(n >>> 18) & 63]
      + B64_ALPHABET[(n >>> 12) & 63]
      + B64_ALPHABET[(n >>> 6) & 63]
      + B64_ALPHABET[n & 63];
  }
  if (i < len) {
    const rem = len - i;
    const b0 = bytes[i];
    const b1 = rem === 2 ? bytes[i + 1] : 0;
    const n = (b0 << 16) | (b1 << 8);
    out += B64_ALPHABET[(n >>> 18) & 63] + B64_ALPHABET[(n >>> 12) & 63];
    if (rem === 2) out += B64_ALPHABET[(n >>> 6) & 63];
  }
  return out;
}

export function base64UrlDecode(str) {
  const clean = String(str).trim().replace(/\+/g, "-").replace(/\//g, "_").replace(/=+$/, "");
  if (clean.length % 4 === 1) throw new Error("Base64URL 长度无效");
  const outLen = Math.floor((clean.length * 3) / 4);
  const out = new Uint8Array(outLen);
  let outPos = 0;
  for (let i = 0; i < clean.length; i += 4) {
    const c0 = decodeB64Char(clean.charCodeAt(i));
    const c1 = decodeB64Char(clean.charCodeAt(i + 1));
    const hasC2 = i + 2 < clean.length;
    const hasC3 = i + 3 < clean.length;
    const c2 = hasC2 ? decodeB64Char(clean.charCodeAt(i + 2)) : 0;
    const c3 = hasC3 ? decodeB64Char(clean.charCodeAt(i + 3)) : 0;
    const n = (c0 << 18) | (c1 << 12) | (c2 << 6) | c3;
    out[outPos++] = (n >>> 16) & 0xff;
    if (hasC2) out[outPos++] = (n >>> 8) & 0xff;
    if (hasC3) out[outPos++] = n & 0xff;
  }
  return out;
}

function decodeB64Char(code) {
  if (code >= 128 || B64_LOOKUP[code] < 0) throw new Error("Base64URL 包含非法字符");
  return B64_LOOKUP[code];
}

function writeVarInt(out, value) {
  if (!Number.isInteger(value) || value < 0) {
    throw new Error(`VarInt 值非法：${value}`);
  }
  let n = value;
  do {
    let byte = n & 0x7f;
    n = Math.floor(n / 128);
    if (n > 0) byte |= 0x80;
    out.push(byte);
  } while (n > 0);
}

function readVarInt(bytes, cursor) {
  let result = 0;
  let shift = 0;
  while (true) {
    if (cursor.offset >= bytes.length) throw new Error("SPZ1 二进制数据不完整");
    const byte = bytes[cursor.offset++];
    if (shift > 35) throw new Error("SPZ1 VarInt 溢出");
    result += (byte & 0x7f) * (2 ** shift);
    if ((byte & 0x80) === 0) return result;
    shift += 7;
  }
}

function truncateUtf8(str, maxBytes) {
  const clean = String(str ?? "").trim();
  const full = encoder.encode(clean);
  if (full.length <= maxBytes) return full;
  let end = maxBytes;
  while (end > 0 && (full[end] & 0xc0) === 0x80) end -= 1;
  return full.slice(0, end);
}

export function encodeSpzWire(song) {
  if (!song || !Array.isArray(song.events) || !song.events.length) {
    throw new Error("曲谱没有有效音符，无法生成分享码");
  }
  const events = normalizeEvents(song.events);
  if (events.length < 1 || events.length > LIMITS.maxEvents) {
    throw new Error(`音符数量超出范围（1–${LIMITS.maxEvents}）`);
  }
  const titleBytes = truncateUtf8((song.title || "未命名曲谱").slice(0, LIMITS.maxTitleLength), MAX_TEXT_BYTES);
  const authorBytes = truncateUtf8((song.author || "未注明").slice(0, LIMITS.maxAuthorLength), MAX_TEXT_BYTES);
  const bpmNum = Number(song.bpm);
  const bpm = Number.isFinite(bpmNum) && bpmNum >= 1 && bpmNum <= 999 ? Math.round(bpmNum) : 0;

  const out = [SPZ_VERSION];
  writeVarInt(out, titleBytes.length);
  for (let i = 0; i < titleBytes.length; i += 1) out.push(titleBytes[i]);
  writeVarInt(out, authorBytes.length);
  for (let i = 0; i < authorBytes.length; i += 1) out.push(authorBytes[i]);
  writeVarInt(out, bpm);
  writeVarInt(out, events.length);

  let prevStartMs = 0;
  for (let i = 0; i < events.length; i += 1) {
    const ev = events[i];
    const startMs = Math.round(ev.startMs);
    const deltaStartMs = i === 0 ? startMs : startMs - prevStartMs;
    if (deltaStartMs < 0) throw new Error("音符时间顺序无效");
    prevStartMs = startMs;

    const durationMs = Math.round(ev.durationMs);
    if (durationMs < 1 || durationMs > LIMITS.maxDurationMs) {
      throw new Error(`第 ${i + 1} 个音符时长超出范围（1–${LIMITS.maxDurationMs}ms）`);
    }

    let keyMask = 0;
    for (const k of ev.keys) {
      if (!Number.isInteger(k) || k < 0 || k > 14) {
        throw new Error(`第 ${i + 1} 个音符键位超出 0–14`);
      }
      keyMask |= (1 << k);
    }
    if (keyMask === 0 || (keyMask & 0x8000) !== 0) {
      throw new Error(`第 ${i + 1} 个音符键位掩码无效`);
    }

    writeVarInt(out, deltaStartMs);
    writeVarInt(out, durationMs);
    out.push(keyMask & 0xff, (keyMask >>> 8) & 0xff);
  }
  return new Uint8Array(out);
}

export async function decodeSpzWire(bytes) {
  if (!(bytes instanceof Uint8Array) || bytes.length < 6) {
    throw new Error("SPZ1 数据过短");
  }
  const cursor = { offset: 0 };
  const version = bytes[cursor.offset++];
  if (version !== SPZ_VERSION) {
    throw new Error(`不支持的 SPZ 版本：0x${version.toString(16)}`);
  }

  const titleLen = readVarInt(bytes, cursor);
  if (titleLen > MAX_TEXT_BYTES || cursor.offset + titleLen > bytes.length) {
    throw new Error("SPZ1 曲名长度无效");
  }
  const rawTitle = decoder.decode(bytes.subarray(cursor.offset, cursor.offset + titleLen)).trim();
  cursor.offset += titleLen;

  const authorLen = readVarInt(bytes, cursor);
  if (authorLen > MAX_TEXT_BYTES || cursor.offset + authorLen > bytes.length) {
    throw new Error("SPZ1 作者长度无效");
  }
  const rawAuthor = decoder.decode(bytes.subarray(cursor.offset, cursor.offset + authorLen)).trim();
  cursor.offset += authorLen;

  const bpmRaw = readVarInt(bytes, cursor);
  if (bpmRaw > 999) throw new Error("SPZ1 BPM 超出范围");

  const eventCount = readVarInt(bytes, cursor);
  if (eventCount < 1 || eventCount > LIMITS.maxEvents) {
    throw new Error(`SPZ1 音符数量无效（${eventCount}）`);
  }

  const rawEvents = new Array(eventCount);
  let prevStartMs = 0;
  for (let i = 0; i < eventCount; i += 1) {
    const deltaStartMs = readVarInt(bytes, cursor);
    const startMs = i === 0 ? deltaStartMs : prevStartMs + deltaStartMs;
    if (startMs > LIMITS.maxTimeMs) throw new Error("SPZ1 音符时间超出上限");
    prevStartMs = startMs;

    const durationMs = readVarInt(bytes, cursor);
    if (durationMs < 1 || durationMs > LIMITS.maxDurationMs) {
      throw new Error("SPZ1 音符时长无效");
    }
    if (cursor.offset + 2 > bytes.length) {
      throw new Error("SPZ1 键位掩码不完整");
    }
    const keyMask = bytes[cursor.offset] | (bytes[cursor.offset + 1] << 8);
    cursor.offset += 2;
    if (keyMask === 0 || (keyMask & 0x8000) !== 0) {
      throw new Error("SPZ1 键位掩码无效");
    }
    const keys = [];
    for (let k = 0; k < 15; k += 1) {
      if ((keyMask & (1 << k)) !== 0) keys.push(k);
    }
    rawEvents[i] = { startMs, durationMs, keys };
  }

  if (cursor.offset !== bytes.length) {
    throw new Error("SPZ1 数据尾部包含多余字节");
  }

  const events = normalizeEvents(rawEvents);
  const title = (rawTitle || "分享曲谱").slice(0, LIMITS.maxTitleLength);
  const author = (rawAuthor || "未注明").slice(0, LIMITS.maxAuthorLength);

  return {
    id: await contentId(events),
    title,
    author,
    description: "",
    bpm: bpmRaw > 0 ? bpmRaw : null,
    difficulty: "unknown",
    events,
  };
}

async function deflateRaw(bytes) {
  if (typeof CompressionStream === "function") {
    try {
      const cs = new CompressionStream("deflate-raw");
      const writer = cs.writable.getWriter();
      const writePromise = writer.write(bytes).then(() => writer.close());
      const out = await readStreamBytes(cs.readable, MAX_DECOMPRESSED_BYTES);
      await writePromise;
      return out;
    } catch {
      // Fall through to Node zlib fallback if deflate-raw is unsupported
    }
  }
  if (typeof process !== "undefined" && process.versions?.node) {
    const zlib = await import("node:" + "zlib");
    return new Uint8Array(zlib.deflateRawSync(bytes));
  }
  return null;
}

async function inflateRaw(bytes) {
  if (typeof DecompressionStream === "function") {
    try {
      const ds = new DecompressionStream("deflate-raw");
      const writer = ds.writable.getWriter();
      const writePromise = writer.write(bytes).then(() => writer.close());
      const out = await readStreamBytes(ds.readable, MAX_DECOMPRESSED_BYTES);
      await writePromise;
      return out;
    } catch (error) {
      if (typeof process === "undefined" || !process.versions?.node) {
        throw new Error(`SPZ1Z 解压失败：${error.message || "数据损坏"}`);
      }
    }
  }
  if (typeof process !== "undefined" && process.versions?.node) {
    const zlib = await import("node:" + "zlib");
    return new Uint8Array(zlib.inflateRawSync(bytes, { maxOutputLength: MAX_DECOMPRESSED_BYTES }));
  }
  throw new Error("当前运行环境不支持 deflate-raw 解压");
}

async function readStreamBytes(readable, maxBytes) {
  const reader = readable.getReader();
  const chunks = [];
  let total = 0;
  try {
    while (true) {
      const { value, done } = await reader.read();
      if (done) break;
      if (value) {
        total += value.byteLength;
        if (total > maxBytes) throw new Error("SPZ1Z 解压体积超过安全上限");
        chunks.push(value);
      }
    }
  } finally {
    reader.releaseLock();
  }
  const merged = new Uint8Array(total);
  let offset = 0;
  for (const chunk of chunks) {
    merged.set(chunk, offset);
    offset += chunk.byteLength;
  }
  return merged;
}

export function extractSpzCode(input) {
  if (typeof input !== "string") return null;
  const trimmed = input.trim();
  if (!trimmed) return null;

  const direct = SPZ_EXTRACT_RE.exec(trimmed);
  if (direct) return direct[0];

  // Try URL-decoded form (e.g., #s=SPZ1Z%3A... or skypractice://import?d=SPZ1%3A...)
  try {
    const decoded = decodeURIComponent(trimmed);
    const matched = SPZ_EXTRACT_RE.exec(decoded);
    if (matched) return matched[0];
  } catch {
    // Malformed percent encoding; ignore
  }
  return null;
}

export async function encodeSpz(song, { compress = true } = {}) {
  const rawBytes = encodeSpzWire(song);
  if (!compress) {
    return `SPZ1:${base64UrlEncode(rawBytes)}`;
  }
  const compressed = await deflateRaw(rawBytes);
  if (!compressed) {
    return `SPZ1:${base64UrlEncode(rawBytes)}`;
  }
  if (compress === "auto" && compressed.length >= rawBytes.length) {
    return `SPZ1:${base64UrlEncode(rawBytes)}`;
  }
  return `SPZ1Z:${base64UrlEncode(compressed)}`;
}

export async function decodeSpz(input) {
  const code = extractSpzCode(input);
  if (!code) throw new Error("未找到有效的 SPZ1 / SPZ1Z 曲谱分享码");
  const isCompressed = code.startsWith("SPZ1Z:");
  const payload = isCompressed ? code.slice(6) : code.slice(5);
  const decodedBytes = base64UrlDecode(payload);
  const wireBytes = isCompressed ? await inflateRaw(decodedBytes) : decodedBytes;
  return decodeSpzWire(wireBytes);
}

export function buildPostcardUrl(spzCode, { note = "", by = "", baseUrl } = {}) {
  const code = extractSpzCode(spzCode) || String(spzCode || "").trim();
  const base = baseUrl || (typeof window !== "undefined" && window.location
    ? `${window.location.origin}${window.location.pathname}`
    : "https://skypractice.app/");
  const cleanBase = base.split("#")[0];
  const parts = [`s=${code}`];
  const cleanNote = String(note || "").trim().slice(0, 140);
  const cleanBy = String(by || "").trim().slice(0, 40);
  if (cleanNote) parts.push(`n=${encodeURIComponent(cleanNote)}`);
  if (cleanBy) parts.push(`by=${encodeURIComponent(cleanBy)}`);
  return `${cleanBase}#${parts.join("&")}`;
}

export function buildDeepLink(spzCode) {
  const code = extractSpzCode(spzCode) || String(spzCode || "").trim();
  return `skypractice://import?d=${code}`;
}

export function parsePostcardHash(hash) {
  if (typeof hash !== "string") return null;
  const raw = hash.replace(/^#/, "").trim();
  if (!raw) return null;
  // Support bare `#s=SPZ1...` or `#SPZ1...`
  if (raw.startsWith("SPZ1:") || raw.startsWith("SPZ1Z:")) {
    const spzCode = extractSpzCode(raw);
    return spzCode ? { spzCode, note: "", by: "" } : null;
  }
  const params = new URLSearchParams(raw);
  const rawS = params.get("s") || params.get("d");
  const spzCode = extractSpzCode(rawS || raw);
  if (!spzCode) return null;
  return {
    spzCode,
    note: (params.get("n") || "").trim().slice(0, 140),
    by: (params.get("by") || "").trim().slice(0, 40),
  };
}
