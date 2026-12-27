import assert from "node:assert/strict";
import fs from "node:fs/promises";
import zlib from "node:zlib";
import { fileURLToPath, pathToFileURL } from "node:url";
import { parseSongText, eventsToRows, toPackDocument, contentId } from "../../website/public/workshop-core.js";

const packPath = fileURLToPath(new URL("../output/compatibility.sky-pack.json", import.meta.url));
const document = JSON.parse(await fs.readFile(packPath, "utf8"));
const songs = await parseSongText(JSON.stringify(document));
assert.equal(songs.length, 1);
assert.equal(songs[0].title, "Windows compatibility");
assert.equal(songs[0].id, document.songs[0].id);
assert.deepEqual(eventsToRows(songs[0].events), [[0, 200, 5], [500, 180, 4, 7]]);
assert.deepEqual(toPackDocument(songs).songs[0].events, document.songs[0].events);
console.log("PASS Windows export -> website parser -> pack export, identical content ID and events");

// Cross-module SPZ1 & SPZ1Z wire verification
const spzPath = fileURLToPath(new URL("../output/compatibility.spz.txt", import.meta.url));
const spzLines = (await fs.readFile(spzPath, "utf8")).trim().split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
assert.equal(spzLines.length, 2, "compatibility.spz.txt should contain SPZ1 and SPZ1Z lines");
const [rawCode, zipCode] = spzLines;
assert.ok(rawCode.startsWith("SPZ1:") && !rawCode.startsWith("SPZ1Z:"), "Line 1 must be SPZ1:");
assert.ok(zipCode.startsWith("SPZ1Z:"), "Line 2 must be SPZ1Z:");

function fromBase64Url(s) {
  let b64 = s.replace(/-/g, "+").replace(/_/g, "/");
  while (b64.length % 4) b64 += "=";
  return Buffer.from(b64, "base64");
}

function readVarInt(buf, state) {
  let result = 0;
  let shift = 0;
  while (true) {
    assert.ok(state.offset < buf.length, "Unexpected EOF in VarInt");
    const b = buf[state.offset++];
    result |= (b & 0x7f) << shift;
    if ((b & 0x80) === 0) return result >>> 0;
    shift += 7;
  }
}

function decodeSpzWire(code) {
  const compressed = code.startsWith("SPZ1Z:");
  const payload = fromBase64Url(code.slice(compressed ? 6 : 5));
  const wire = compressed ? zlib.inflateRawSync(payload) : payload;
  const st = { offset: 0 };
  assert.equal(wire[st.offset++], 0x01, "SPZ version byte must be 0x01");
  const titleLen = readVarInt(wire, st);
  const title = wire.subarray(st.offset, st.offset + titleLen).toString("utf8");
  st.offset += titleLen;
  const authorLen = readVarInt(wire, st);
  const author = wire.subarray(st.offset, st.offset + authorLen).toString("utf8");
  st.offset += authorLen;
  const bpm = readVarInt(wire, st);
  const count = readVarInt(wire, st);
  const events = [];
  let startMs = 0;
  for (let i = 0; i < count; i++) {
    startMs += readVarInt(wire, st);
    const durationMs = readVarInt(wire, st);
    const mask = wire[st.offset] | (wire[st.offset + 1] << 8);
    st.offset += 2;
    assert.ok(mask !== 0 && (mask & 0x8000) === 0, "Invalid keyMask");
    const keys = [];
    for (let k = 0; k < 15; k++) if (mask & (1 << k)) keys.push(k);
    events.push({ startMs, durationMs, keys });
  }
  assert.equal(st.offset, wire.length, "No trailing bytes in SPZ1 wire");
  return { title, author, bpm, events };
}

for (const code of [rawCode, zipCode]) {
  const decoded = decodeSpzWire(code);
  assert.equal(decoded.title, "Windows compatibility");
  assert.equal(decoded.bpm, 0);
  assert.deepEqual(eventsToRows(decoded.events), [[0, 200, 5], [500, 180, 4, 7]]);
  const id = await contentId(decoded.events);
  assert.equal(id, document.songs[0].id);
}
console.log("PASS Windows SPZ1 & SPZ1Z wire format verified byte-for-byte in Node");

// Cross-check against website/public/spz-codec.js when present
const webSpzPath = fileURLToPath(new URL("../../website/public/spz-codec.js", import.meta.url));
let hasWebSpz = false;
try {
  await fs.access(webSpzPath);
  hasWebSpz = true;
} catch {
  hasWebSpz = false;
}

if (hasWebSpz) {
  const webSpz = await import(pathToFileURL(webSpzPath).href);
  for (const code of [rawCode, zipCode]) {
    const webDecoded = await webSpz.decodeSpz(code);
    assert.equal(webDecoded.title, "Windows compatibility");
    assert.equal(webDecoded.id, document.songs[0].id);
    assert.deepEqual(eventsToRows(webDecoded.events), [[0, 200, 5], [500, 180, 4, 7]]);
  }
  console.log("PASS Windows SPZ1 & SPZ1Z -> website/public/spz-codec.js decode + contentId parity");

  const webRaw = await webSpz.encodeSpz(
    {
      title: "Windows compatibility",
      author: "未注明",
      bpm: 0,
      events: [
        { startMs: 0, durationMs: 200, keys: [5] },
        { startMs: 500, durationMs: 180, keys: [4, 7] }
      ]
    },
    { compress: false }
  );
  assert.equal(webRaw, rawCode, "Website SPZ1 raw code must match Windows byte-for-byte");
  console.log("PASS website/public/spz-codec.js SPZ1 encode matches Windows byte-for-byte");
}
