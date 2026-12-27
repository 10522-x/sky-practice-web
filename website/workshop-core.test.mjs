import test from "node:test";
import assert from "node:assert/strict";
import zlib from "node:zlib";
import {
  arpeggiateChords,
  contentId,
  eventsToRows,
  formatKeyLabel,
  gradeDifficulty,
  parseSongText,
  quantizeEvents,
  scaleTempo,
  simplifyEvents,
  toPackDocument,
  toSongDocument,
  transposeEvents,
  trimLeadingSilence,
} from "./public/workshop-core.js";
import {
  base64UrlDecode,
  buildDeepLink,
  buildPostcardUrl,
  decodeSpz,
  decodeSpzWire,
  encodeSpz,
  encodeSpzWire,
  extractSpzCode,
  parsePostcardHash,
} from "./public/spz-codec.js";
import {
  eventsToTextNotation,
  parseWildText,
} from "./public/text-parser.js";
import {
  arrangeMidiTo15Keys,
  createDemoMidiBuffer,
  parseMidiBuffer,
} from "./public/midi-arranger.js";
import {
  generateQrMatrix,
  renderQrSvg,
} from "./public/qr-lite.js";
import {
  SKY_INSTRUMENT_ICONS,
  renderSkyIcon,
} from "./public/ui/sky-icons.js";
import {
  SkyAudioSynth,
  keyToFrequency,
  resolveInstrumentFrequency,
} from "./public/audio-synth.js";
import {
  INSTRUMENTS,
  INSTRUMENT_CATEGORIES,
  SKY_MAP_PITCH_PRESETS,
  getInstrument,
  getKeyDisplayFor8Key,
  getMelodicInstruments,
  isValidInstrumentId,
} from "./public/instruments.js";

// ==================== Original 7 Compatibility Tests ====================

test("parses SkyStudio notes and groups chords", async () => {
  const songs = await parseSongText(JSON.stringify({
    name: "测试曲",
    transcribedBy: "制谱者",
    songNotes: [
      { time: 500, key: "1Key7" },
      { time: 0, key: "Key5" },
      { time: 500, key: "Key6" },
    ],
  }));
  assert.equal(songs.length, 1);
  assert.deepEqual(songs[0].events[1].keys, [6, 7]);
});

test("accepts SkyPractice song and pack documents", async () => {
  const single = await parseSongText(JSON.stringify({
    format: "skypractice-song",
    version: 1,
    song: { title: "单曲", author: "甲", events: [[0, 200, 4]] },
  }));
  const pack = await parseSongText(JSON.stringify({
    format: "skypractice-pack",
    version: 1,
    songs: [{ title: "包内曲", events: [[0, 200, 7]] }],
  }));
  assert.equal(single[0].title, "单曲");
  assert.equal(pack[0].events[0].keys[0], 7);
});

test("renaming does not change the content id", async () => {
  const first = await parseSongText('{"title":"原名","events":[[500,150,4,7],[0,200,5]]}');
  const second = await parseSongText('{"title":"新名","events":[[0,200,5],[500,150,7,4]]}');
  assert.equal(first[0].id, second[0].id);
});

test("rejects a key outside the 15-key layout", async () => {
  await assert.rejects(
    parseSongText('{"title":"越界","events":[[0,200,15]]}'),
    /15 键/,
  );
});

test("rejects encrypted tracks with export guidance", async () => {
  await assert.rejects(
    parseSongText('{"title":"加密曲谱","tracks":"eyJpdiI6Ii4uLiJ9"}'),
    /tracks 是加密数据.*SkyStudio JSON\/TXT/,
  );
});

test("rejects a note whose end exceeds the maximum duration", async () => {
  await assert.rejects(
    parseSongText('{"title":"过长","events":[[7200000,1,5]]}'),
    /曲谱时长超过/,
  );
});

test("exports the shared documents", async () => {
  const [song] = await parseSongText('{"title":"导出","author":"甲","events":[[0,200,1]]}');
  assert.deepEqual(toSongDocument(song).song.events, [[0, 200, 1]]);
  assert.deepEqual(toPackDocument([song]).songs[0].events, eventsToRows(song.events));
  assert.match(await contentId(song.events), /^import_[a-f0-9]{64}$/);
});

// ==================== workshop-core Upgrade Tests ====================

test("supports case-insensitive Key and optional sections", async () => {
  const [song] = await parseSongText(JSON.stringify({
    name: "大小写测试",
    sections: [{ name: "副歌", timeMs: 500 }, { name: "前奏", timeMs: 0 }],
    songNotes: [
      { time: 0, key: "key0" },
      { time: 500, key: "2KEY14" },
    ],
  }));
  assert.deepEqual(song.events.map((e) => e.keys), [[0], [14]]);
  assert.deepEqual(song.sections, [{ name: "前奏", timeMs: 0 }, { name: "副歌", timeMs: 500 }]);
  assert.deepEqual(toSongDocument(song).song.sections, song.sections);
  assert.equal(formatKeyLabel(0, "solfege"), "1");
  assert.equal(formatKeyLabel(14, "solfege"), "1••");
  assert.equal(formatKeyLabel(14, "numbers"), "15");
});

test("grades difficulty and performs all workshop transforms", () => {
  const easy = [
    { startMs: 1200, durationMs: 400, keys: [0] },
    { startMs: 2200, durationMs: 400, keys: [2] },
    { startMs: 3200, durationMs: 400, keys: [4] },
  ];
  const easyGrade = gradeDifficulty(easy);
  assert.equal(easyGrade.stars, 1);
  assert.equal(easyGrade.noteCount, 3);
  assert.equal(easyGrade.maxChord, 1);

  const hard = [];
  for (let i = 0; i < 24; i += 1) {
    hard.push({ startMs: i * 160, durationMs: 140, keys: [0, 4, 7, 11, 14] });
  }
  const hardGrade = gradeDifficulty(hard);
  assert.equal(hardGrade.stars, 5);
  assert.equal(hardGrade.maxChord, 5);

  // trimLeadingSilence
  const trimmed = trimLeadingSilence(easy);
  assert.equal(trimmed[0].startMs, 0);
  assert.equal(trimmed[2].startMs, 2000);

  // simplifyEvents
  const complex = [
    { startMs: 0, durationMs: 200, keys: [0, 4, 7, 11] },
    { startMs: 50, durationMs: 200, keys: [9] }, // <80ms -> merged in melody mode!
    { startMs: 400, durationMs: 200, keys: [2, 6, 9] },
  ];
  assert.deepEqual(simplifyEvents(complex, "two-hand")[0].keys, [0, 11]);
  const mel = simplifyEvents(complex, "melody");
  assert.equal(mel.length, 2);
  assert.deepEqual(mel[0].keys, [11]);
  assert.deepEqual(mel[1].keys, [9]);

  // transposeEvents (+7 / -7 / octave fold)
  assert.deepEqual(transposeEvents([{ startMs: 0, durationMs: 200, keys: [0, 2, 4] }], 7)[0].keys, [7, 9, 11]);
  assert.deepEqual(transposeEvents([{ startMs: 0, durationMs: 200, keys: [7, 9, 11] }], -7)[0].keys, [0, 2, 4]);
  assert.deepEqual(transposeEvents([{ startMs: 0, durationMs: 200, keys: [13, 14] }], 7)[0].keys, [13, 14]);

  // arpeggiateChords
  const arp = arpeggiateChords([{ startMs: 100, durationMs: 300, keys: [0, 4, 7] }], 40);
  assert.deepEqual(arp.map((e) => [e.startMs, e.keys]), [[100, [0]], [140, [4]], [180, [7]]]);

  // quantizeEvents (BPM 120, div 4 => 125ms grid)
  const q = quantizeEvents([{ startMs: 118, durationMs: 200, keys: [0] }, { startMs: 262, durationMs: 200, keys: [2] }], 120, 4, 1.0);
  assert.deepEqual(q.map((e) => e.startMs), [125, 250]);

  // scaleTempo (2x faster halves timestamps)
  const fast = scaleTempo([{ startMs: 0, durationMs: 400, keys: [0] }, { startMs: 1000, durationMs: 400, keys: [4] }], 2);
  assert.deepEqual(fast.map((e) => [e.startMs, e.durationMs]), [[0, 200], [500, 200]]);
});

// ==================== SPZ1 / SPZ1Z Frozen Spec Tests ====================

test("SPZ1 wire format matches frozen byte-for-byte specification", async () => {
  const song = {
    title: "A",
    author: "B",
    bpm: 120,
    events: [
      { startMs: 0, durationMs: 200, keys: [0, 14] },
      { startMs: 500, durationMs: 180, keys: [7] },
    ],
  };
  const wire = encodeSpzWire(song);
  // 0x01, len(1) 'A'(0x41), len(1) 'B'(0x42), bpm(120=0x78), count(2=0x02),
  // ev0: delta=0 (0x00), dur=200 (0xc8, 0x01), mask=0x4001 LE (0x01, 0x40)
  // ev1: delta=500 (0xf4, 0x03), dur=180 (0xb4, 0x01), mask=0x0080 LE (0x80, 0x00)
  const expected = new Uint8Array([
    0x01,
    0x01, 0x41,
    0x01, 0x42,
    0x78,
    0x02,
    0x00, 0xc8, 0x01, 0x01, 0x40,
    0xf4, 0x03, 0xb4, 0x01, 0x80, 0x00,
  ]);
  assert.deepEqual(wire, expected);

  const decoded = await decodeSpzWire(wire);
  assert.equal(decoded.title, "A");
  assert.equal(decoded.author, "B");
  assert.equal(decoded.bpm, 120);
  assert.deepEqual(decoded.events, song.events);
  assert.equal(decoded.id, await contentId(song.events));
});

test("SPZ1 and SPZ1Z (RFC 1951 raw-deflate) roundtrip and URL/chat extraction", async () => {
  const events = [];
  for (let i = 0; i < 40; i += 1) {
    events.push({ startMs: i * 320, durationMs: 260, keys: [i % 15, (i + 4) % 15].filter((v, idx, arr) => arr.indexOf(v) === idx).sort((a, b) => a - b) });
  }
  const song = {
    id: await contentId(events),
    title: "遇境星光夜曲",
    author: "光崽制谱师",
    bpm: 96,
    events,
  };

  const rawCode = await encodeSpz(song, { compress: false });
  const zipCode = await encodeSpz(song, { compress: true });
  assert.ok(rawCode.startsWith("SPZ1:"));
  assert.ok(zipCode.startsWith("SPZ1Z:"));
  assert.ok(zipCode.length < rawCode.length, "SPZ1Z should compress 40 events smaller than raw SPZ1");

  // Verify raw RFC 1951 deflate compatibility with Node zlib.inflateRawSync
  const inflatedByZlib = zlib.inflateRawSync(base64UrlDecode(zipCode.slice(6)));
  assert.deepEqual(new Uint8Array(inflatedByZlib), encodeSpzWire(song));

  const decRaw = await decodeSpz(rawCode);
  const decZip = await decodeSpz(zipCode);
  assert.equal(decRaw.id, song.id);
  assert.equal(decZip.id, song.id);
  assert.equal(decZip.title, song.title);
  assert.equal(decZip.author, song.author);
  assert.equal(decZip.bpm, 96);
  assert.deepEqual(decZip.events, song.events);

  // Extract from chat message, postcard URL, and deep link
  const chatText = `送你一首光遇曲谱 ✨ ${zipCode} 打开云间练琴就能弹！`;
  assert.equal(extractSpzCode(chatText), zipCode);
  assert.equal((await decodeSpz(chatText)).id, song.id);

  const postcardUrl = buildPostcardUrl(zipCode, { note: "遇境听海", by: "小光", baseUrl: "https://example.com/" });
  const hash = postcardUrl.slice(postcardUrl.indexOf("#"));
  const parsedHash = parsePostcardHash(hash);
  assert.equal(parsedHash.spzCode, zipCode);
  assert.equal(parsedHash.note, "遇境听海");
  assert.equal(parsedHash.by, "小光");

  const deepLink = buildDeepLink(rawCode);
  assert.equal(deepLink, `skypractice://import?d=${rawCode}`);
  assert.equal(extractSpzCode(deepLink), rawCode);
});

test("SPZ1 rejects corrupted version and illegal keyMask", async () => {
  await assert.rejects(decodeSpzWire(new Uint8Array([0x02, 0, 0, 0, 1, 0, 100, 1, 0])), /版本/);
  // keyMask with bit 15 set (0x8000)
  await assert.rejects(decodeSpzWire(new Uint8Array([0x01, 0, 0, 0, 1, 0, 100, 0x00, 0x80])), /掩码/);
  await assert.rejects(decodeSpz("没有分享码的普通文字"), /未找到有效/);
});

// ==================== 6-Dialect Wild Text Parser Tests ====================

test("parses Xiaohongshu numbered dialect with modifiers, chords, sections & emojis", async () => {
  const wild = `
曲名：测试星海
作者：旅人
BPM：100
✨ 超简单单手谱 🎹
前奏：
1 2 3 5 | (15) [357] 0 +1
副歌：
1' 2· ↑3 ① ++1 1_2 -
`;
  const res = await parseWildText(wild, { mode: "auto" });
  assert.equal(res.detectedDialect, "numbered");
  assert.equal(res.activeMode, "sky-low");
  assert.equal(res.song.title, "测试星海");
  assert.equal(res.song.author, "旅人");
  assert.equal(res.song.bpm, 100);
  assert.equal(res.sections.length, 2);
  assert.equal(res.sections[0].name, "前奏");
  assert.equal(res.sections[1].name, "副歌");
  // Check exact mapped keys:
  // 1=0, 2=1, 3=2, 5=4, (15)=[0,4], [357]=[2,4,6], +1=7,
  // 1'=7, 2·=8, ↑3=9, ①=7, ++1=14, 1=0, 2=1
  assert.deepEqual(res.song.events.map((e) => e.keys), [
    [0], [1], [2], [4], [0, 4], [2, 4, 6], [7],
    [7], [8], [9], [7], [14], [0], [1],
  ]);
});

test("supports all 3 pitch modes cleanly on numbered input", async () => {
  const sample = "1 2 3 (5) -1 +1";
  const low = await parseWildText(sample, { mode: "sky-low" });
  const mid = await parseWildText(sample, { mode: "standard-mid" });
  assert.deepEqual(low.song.events.map((e) => e.keys), [[0], [1], [2], [4], [0], [7]]);
  assert.deepEqual(mid.song.events.map((e) => e.keys), [[7], [8], [9], [4], [0], [14]]);

  const idx15 = await parseWildText("1 8 10 15 (1 8 15)", { mode: "auto" });
  assert.equal(idx15.detectedDialect, "index-15");
  assert.equal(idx15.activeMode, "index-15");
  assert.deepEqual(idx15.song.events.map((e) => e.keys), [[0], [7], [9], [14], [0, 7, 14]]);
});

test("parses Sky Grid, PC Keyboard (YUIOP & QWERT), and Solfege (Latin & Chinese)", async () => {
  const grid = await parseWildText("a1 A5 b1 B5 (c1 C5)", { mode: "auto" });
  assert.equal(grid.detectedDialect, "grid");
  assert.deepEqual(grid.song.events.map((e) => e.keys), [[0], [4], [5], [9], [10, 14]]);

  const pcSky = await parseWildText("Y U I O P H J (K /)", { mode: "auto" });
  assert.equal(pcSky.detectedDialect, "pc-sky");
  assert.deepEqual(pcSky.song.events.map((e) => e.keys), [[0], [1], [2], [3], [4], [5], [6], [7, 14]]);

  const pcQwert = await parseWildText("Q W E R T A S (D B)", { mode: "auto" });
  assert.equal(pcQwert.detectedDialect, "pc-qwert");
  assert.deepEqual(pcQwert.song.events.map((e) => e.keys), [[0], [1], [2], [3], [4], [5], [6], [7, 14]]);

  const latin = await parseWildText("do re mi fa sol la si +do", { mode: "auto" });
  assert.equal(latin.detectedDialect, "solfege");
  assert.deepEqual(latin.song.events.map((e) => e.keys), [[0], [1], [2], [3], [4], [5], [6], [7]]);

  const zh = await parseWildText("哆 来 咪 发 梭 拉 西 高哆", { mode: "auto" });
  assert.equal(zh.detectedDialect, "solfege");
  assert.deepEqual(zh.song.events.map((e) => e.keys), [[0], [1], [2], [3], [4], [5], [6], [7]]);
});

test("bidirectional eventsToTextNotation -> parseWildText roundtrips across all 3 modes", async () => {
  const original = [
    { startMs: 0, durationMs: 300, keys: [0] },
    { startMs: 400, durationMs: 300, keys: [4, 7] },
    { startMs: 800, durationMs: 300, keys: [11] },
    { startMs: 1200, durationMs: 300, keys: [0, 7, 14] },
  ];
  for (const mode of ["sky-low", "standard-mid", "index-15"]) {
    const text = eventsToTextNotation(original, mode);
    const reparsed = await parseWildText(text, { mode });
    assert.deepEqual(
      reparsed.song.events.map((e) => e.keys),
      original.map((e) => e.keys),
      `Roundtrip failed for mode=${mode}, text=${text}`,
    );
  }
});

// ==================== MIDI Parser & 12-Key Arranger Tests ====================

test("parses synthetic binary SMF MIDI and recommends +5 semitone shift from G Major to C Major", async () => {
  const midiBytes = createDemoMidiBuffer();
  const parsed = parseMidiBuffer(midiBytes);
  assert.equal(parsed.format, 1);
  assert.equal(parsed.tracks.length, 2);
  assert.equal(parsed.bpm, 108);
  assert.equal(parsed.tracks[0].isDrum, false);
  assert.ok(parsed.tracks[0].noteCount >= 20);

  const arranged = await arrangeMidiTo15Keys(parsed, { mode: "two-hand", title: "测试 MIDI" });
  assert.equal(arranged.bestTranspose, 5, "G major demo MIDI should recommend +5 semitones into C major");
  assert.equal(arranged.coveragePct, 100);
  assert.equal(arranged.health, "green");
  assert.equal(arranged.outOfScaleCount, 0);
  assert.equal(arranged.recommendations.length, 3);

  // Verify 3 difficulty variants
  assert.ok(arranged.simplifiedVariants.melody.every((e) => e.keys.length === 1));
  assert.ok(arranged.simplifiedVariants.twoHand.every((e) => e.keys.length <= 2));
  assert.ok(arranged.simplifiedVariants.full.some((e) => e.keys.length >= 3));
  assert.match(arranged.song.id, /^import_[a-f0-9]{64}$/);
});

// ==================== Pure-JS ISO 18004 QR Code Tests ====================

test("generates ISO/IEC 18004 compliant QR matrices across V1, V7+, and V20+ (~1100B)", () => {
  const cases = [
    { text: "SPZ1:test1234", ecc: "L", minVer: 1 },
    { text: "https://skypractice.app/#s=SPZ1Z:" + "A".repeat(160), ecc: "M", minVer: 7 },
    { text: "https://skypractice.app/#s=SPZ1Z:" + "B".repeat(1050), ecc: "L", minVer: 20 },
  ];

  for (const c of cases) {
    const qr = generateQrMatrix(c.text, { ecc: c.ecc });
    assert.ok(qr.version >= c.minVer, `Expected version >= ${c.minVer}, got ${qr.version}`);
    assert.equal(qr.size, qr.version * 4 + 17);

    // Check top-left, top-right, bottom-left 7x7 finder corners & dark module
    const m = qr.matrix;
    const s = qr.size;
    assert.equal(m[0][0], 1);
    assert.equal(m[3][3], 1);
    assert.equal(m[1][1], 0);
    assert.equal(m[0][s - 1], 1);
    assert.equal(m[s - 1][0], 1);
    assert.equal(m[s - 8][8], 1, "Always-dark module (8, size-8) must be 1");

    // Check timing pattern alternation
    for (let i = 8; i < s - 8; i += 1) {
      assert.equal(m[6][i], i % 2 === 0 ? 1 : 0);
      assert.equal(m[i][6], i % 2 === 0 ? 1 : 0);
    }

    // Verify BCH(15,5) format bits match both redundant locations
    const eclBits = c.ecc === "M" ? 0 : 1;
    const fmtData = (eclBits << 3) | qr.mask;
    let rem = fmtData;
    for (let i = 0; i < 10; i += 1) rem = (rem << 1) ^ ((rem >>> 9) * 0x537);
    const expectedFmt = ((fmtData << 10) | rem) ^ 0x5412;
    assert.equal(m[0][8], expectedFmt & 1);
    assert.equal(m[8][s - 1], expectedFmt & 1);

    const svg = renderQrSvg(c.text, { ecc: c.ecc });
    assert.ok(svg.startsWith("<svg") && svg.includes("</svg>"));
  }
});

// ==================== Audio Synth Pitch & Headless Safety Tests ====================

test("audio synth computes accurate C4..C6 frequencies and runs safely headless", () => {
  assert.ok(Math.abs(keyToFrequency(0, 0) - 261.6256) < 0.05); // C4
  assert.ok(Math.abs(keyToFrequency(5, 0) - 440.0) < 0.05);    // A4
  assert.ok(Math.abs(keyToFrequency(14, 0) - 1046.502) < 0.1); // C6
  assert.ok(Math.abs(keyToFrequency(0, 12) - 523.251) < 0.1);  // C5 (+12 semitones)

  const headlessSynth = new SkyAudioSynth();
  headlessSynth.setInstrument("harp");
  headlessSynth.setTranspose(5);
  headlessSynth.playKeys([0, 4, 7], 300);
  headlessSynth.playMetronome(true);
});

// ==================== 23-Instrument Sky Catalog & Synthesis Tests ====================

test("Sky instrument catalog integrity (23 unique instruments, 15/8-key layouts, 12 map presets)", () => {
  assert.equal(INSTRUMENTS.length, 23);
  const ids = new Set(INSTRUMENTS.map((i) => i.id));
  assert.equal(ids.size, 23, "All instrument IDs must be unique");

  const melodic15 = getMelodicInstruments();
  const special8 = INSTRUMENTS.filter((i) => i.keyCount === 8);
  assert.equal(melodic15.length, 19);
  assert.equal(special8.length, 4);
  assert.equal(SKY_MAP_PITCH_PRESETS.length, 12);
  assert.equal(INSTRUMENT_CATEGORIES.length, 5);
  assert.equal(isValidInstrumentId("mute"), true);
  assert.equal(isValidInstrumentId("aurora"), true);
  assert.equal(isValidInstrumentId("handpan"), true);
  assert.equal(isValidInstrumentId("non-existent-inst"), false);

  for (const inst of special8) {
    assert.equal(inst.keyLabels.length, 8);
    assert.equal(inst.keySubLabels.length, 8);
    if (inst.behavior !== "percussion-unpitched") {
      assert.equal(inst.keyMidi.length, 8);
    }
    const disp = getKeyDisplayFor8Key(inst, 0, "pc-sky");
    assert.ok(disp.primary.length > 0 && disp.pc === "Y");
  }

  // Octave shift & 8-key pitch resolution checks
  assert.ok(Math.abs(resolveInstrumentFrequency("winter-piano", 0, 0) - 523.251) < 0.2); // C5 (+12)
  assert.ok(Math.abs(resolveInstrumentFrequency("guitar", 0, 0) - 130.813) < 0.1);       // C3 (-12)
  assert.ok(Math.abs(resolveInstrumentFrequency("handpan", 0, 0) - 146.832) < 0.1);      // D3 (MIDI 50)
  assert.equal(resolveInstrumentFrequency("drum", 0, 0), null);                          // Unpitched
});

test("audio synth handles all 23 instruments, noteOn/noteOff, layering & audition safely headless", () => {
  const s = new SkyAudioSynth();
  s.setLayerInstrument("aurora");
  assert.equal(s.layerInstrument, "aurora");

  for (const inst of INSTRUMENTS) {
    s.setInstrument(inst.id);
    assert.equal(s.instrument, inst.id);
    s.noteOn(0);
    s.noteOff(0);
    s.playKeys([0, 2, 4], 240);
    s.playAuditionChord(inst.id);
  }
  s.stopAllNotes();
  s.setLayerInstrument(null);
  assert.equal(s.layerInstrument, null);
  assert.equal(getInstrument("aurora").sustained, true);
});

test("Sky bespoke SVG icon catalog covers all 23 instruments with valid SVG markup", () => {
  for (const inst of INSTRUMENTS) {
    assert.ok(SKY_INSTRUMENT_ICONS[inst.id], `Missing bespoke Sky SVG icon for ${inst.id}`);
    const svg = renderSkyIcon(inst.id, 18);
    assert.ok(svg.startsWith("<svg ") && svg.endsWith("</svg>"), `Invalid SVG wrapper for ${inst.id}`);
    assert.ok(svg.includes('viewBox="0 0 24 24"') && svg.includes('stroke="currentColor"'), `Invalid SVG attrs for ${inst.id}`);
  }
  assert.ok(renderSkyIcon("mute", 16).includes("</svg>"));
});
