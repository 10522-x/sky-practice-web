import { LIMITS, contentId, normalizeEvents, simplifyEvents } from "./workshop-core.js";

const SKY_OFFSETS = Object.freeze([0, 2, 4, 5, 7, 9, 11, 12, 14, 16, 17, 19, 21, 23, 24]);
const MAJOR_PCS = new Set([0, 2, 4, 5, 7, 9, 11]);
const KEY_NAMES = ["C", "Db", "D", "Eb", "E", "F", "Gb", "G", "Ab", "A", "Bb", "B"];
const UTF8_DECODER = new TextDecoder("utf-8", { fatal: false });

function readUint16BE(u8, offset) {
  return (u8[offset] << 8) | u8[offset + 1];
}

function readUint32BE(u8, offset) {
  return ((u8[offset] << 24) >>> 0) + (u8[offset + 1] << 16) + (u8[offset + 2] << 8) + u8[offset + 3];
}

function readAscii(u8, offset, length) {
  let out = "";
  for (let i = 0; i < length; i += 1) out += String.fromCharCode(u8[offset + i]);
  return out;
}

function readVlq(u8, cursor, end) {
  let value = 0;
  for (let count = 0; count < 4; count += 1) {
    if (cursor.offset >= end) throw new Error("MIDI 变长数值截断");
    const byte = u8[cursor.offset++];
    value = (value << 7) | (byte & 0x7f);
    if ((byte & 0x80) === 0) return value;
  }
  throw new Error("MIDI 变长数值溢出");
}

function buildTickToMsConverter(tempoMap, ticksPerBeat) {
  const sorted = [...tempoMap].sort((a, b) => a.tick - b.tick);
  // Deduplicate same-tick tempo changes (keep latest)
  const clean = [];
  for (const entry of sorted) {
    if (clean.length && clean[clean.length - 1].tick === entry.tick) {
      clean[clean.length - 1].usPerBeat = entry.usPerBeat;
    } else {
      clean.push({ tick: entry.tick, usPerBeat: entry.usPerBeat });
    }
  }
  if (!clean.length || clean[0].tick > 0) {
    clean.unshift({ tick: 0, usPerBeat: 500_000 });
  }
  // Precompute cumulative ms at each tempo segment start
  const segments = [];
  let accMs = 0;
  for (let i = 0; i < clean.length; i += 1) {
    if (i > 0) {
      const dt = clean[i].tick - clean[i - 1].tick;
      accMs += (dt * clean[i - 1].usPerBeat) / (ticksPerBeat * 1000);
    }
    segments.push({ tick: clean[i].tick, usPerBeat: clean[i].usPerBeat, startMs: accMs });
  }

  return (tick) => {
    let lo = 0;
    let hi = segments.length - 1;
    while (lo < hi) {
      const mid = (lo + hi + 1) >>> 1;
      if (segments[mid].tick <= tick) lo = mid;
      else hi = mid - 1;
    }
    const seg = segments[lo];
    return seg.startMs + ((tick - seg.tick) * seg.usPerBeat) / (ticksPerBeat * 1000);
  };
}

export function parseMidiBuffer(buffer) {
  const u8 = buffer instanceof Uint8Array
    ? buffer
    : buffer instanceof ArrayBuffer
      ? new Uint8Array(buffer)
      : ArrayBuffer.isView(buffer)
        ? new Uint8Array(buffer.buffer, buffer.byteOffset, buffer.byteLength)
        : null;

  if (!u8 || u8.length < 14) throw new Error("MIDI 文件过小或为空");
  if (readAscii(u8, 0, 4) !== "MThd") throw new Error("不是有效的标准 MIDI 文件（缺少 MThd 头）");

  const headerLen = readUint32BE(u8, 4);
  if (headerLen < 6 || 8 + headerLen > u8.length) throw new Error("MIDI 文件头损坏");

  const format = readUint16BE(u8, 8);
  const trackCount = readUint16BE(u8, 10);
  const divisionRaw = readUint16BE(u8, 12);

  let ticksPerBeat;
  if ((divisionRaw & 0x8000) === 0) {
    ticksPerBeat = divisionRaw || 480;
  } else {
    // SMPTE fallback: approximate ticks per beat at 120 BPM
    const fps = 256 - ((divisionRaw >> 8) & 0xff);
    const sub = divisionRaw & 0xff;
    ticksPerBeat = Math.max(24, Math.round((fps * sub) / 2));
  }

  let offset = 8 + headerLen;
  const tempoMap = [];
  const rawTracks = [];

  for (let t = 0; t < trackCount && offset + 8 <= u8.length; t += 1) {
    const chunkId = readAscii(u8, offset, 4);
    const chunkLen = readUint32BE(u8, offset + 4);
    offset += 8;
    const chunkEnd = Math.min(u8.length, offset + chunkLen);

    if (chunkId !== "MTrk") {
      offset = chunkEnd;
      continue;
    }

    const cursor = { offset };
    let tick = 0;
    let runningStatus = 0;
    let trackName = "";
    const channelCounts = new Int32Array(16);
    const activeNotes = new Map(); // key = (ch << 7) | pitch -> queue of { startTick, velocity }
    const notes = [];

    while (cursor.offset < chunkEnd) {
      let delta;
      try {
        delta = readVlq(u8, cursor, chunkEnd);
      } catch {
        break;
      }
      tick += delta;
      if (cursor.offset >= chunkEnd) break;

      let status = u8[cursor.offset];
      if ((status & 0x80) !== 0) {
        cursor.offset += 1;
        if (status < 0xf0) runningStatus = status;
      } else {
        if (!runningStatus) break;
        status = runningStatus;
      }

      if (status === 0xff) {
        if (cursor.offset >= chunkEnd) break;
        const metaType = u8[cursor.offset++];
        const metaLen = readVlq(u8, cursor, chunkEnd);
        const dataEnd = Math.min(chunkEnd, cursor.offset + metaLen);
        if (metaType === 0x51 && metaLen >= 3 && cursor.offset + 3 <= chunkEnd) {
          const usPerBeat = (u8[cursor.offset] << 16) | (u8[cursor.offset + 1] << 8) | u8[cursor.offset + 2];
          if (usPerBeat > 0) tempoMap.push({ tick, usPerBeat });
        } else if (metaType === 0x03 && metaLen > 0) {
          const decoded = UTF8_DECODER.decode(u8.subarray(cursor.offset, dataEnd)).replace(/\0/g, "").trim();
          if (decoded && !trackName) trackName = decoded;
        }
        cursor.offset = dataEnd;
        if (metaType === 0x2f) break;
      } else if (status === 0xf0 || status === 0xf7) {
        const sysLen = readVlq(u8, cursor, chunkEnd);
        cursor.offset = Math.min(chunkEnd, cursor.offset + sysLen);
      } else {
        const type = status & 0xf0;
        const channel = status & 0x0f;
        if (type === 0x90 || type === 0x80) {
          if (cursor.offset + 2 > chunkEnd) break;
          const pitch = u8[cursor.offset++] & 0x7f;
          const velocity = u8[cursor.offset++] & 0x7f;
          const noteKey = (channel << 7) | pitch;
          if (type === 0x90 && velocity > 0) {
            channelCounts[channel] += 1;
            if (!activeNotes.has(noteKey)) activeNotes.set(noteKey, []);
            activeNotes.get(noteKey).push({ startTick: tick, velocity, channel, pitch });
          } else {
            const queue = activeNotes.get(noteKey);
            if (queue && queue.length) {
              const started = queue.shift();
              notes.push({
                pitch: started.pitch,
                channel: started.channel,
                velocity: started.velocity,
                startTick: started.startTick,
                endTick: Math.max(started.startTick + 1, tick),
              });
            }
          }
        } else if (type === 0xa0 || type === 0xb0 || type === 0xe0) {
          cursor.offset = Math.min(chunkEnd, cursor.offset + 2);
        } else if (type === 0xc0 || type === 0xd0) {
          cursor.offset = Math.min(chunkEnd, cursor.offset + 1);
        }
      }
    }

    // Close any unclosed hanging notes cleanly
    for (const queue of activeNotes.values()) {
      for (const started of queue) {
        notes.push({
          pitch: started.pitch,
          channel: started.channel,
          velocity: started.velocity,
          startTick: started.startTick,
          endTick: Math.max(started.startTick + ticksPerBeat, tick),
        });
      }
    }

    if (notes.length > 0) {
      let dominantChannel = 0;
      let maxChCount = -1;
      for (let ch = 0; ch < 16; ch += 1) {
        if (channelCounts[ch] > maxChCount) {
          maxChCount = channelCounts[ch];
          dominantChannel = ch;
        }
      }
      rawTracks.push({
        trackIndex: rawTracks.length,
        name: trackName || (dominantChannel === 9 ? `打击乐轨 #${rawTracks.length + 1}` : `音轨 ${rawTracks.length + 1}`),
        channel: dominantChannel,
        isDrum: dominantChannel === 9,
        notes,
      });
    }

    offset = chunkEnd;
  }

  if (!rawTracks.length) throw new Error("MIDI 文件中未找到任何音符音轨");

  const tickToMs = buildTickToMsConverter(tempoMap, ticksPerBeat);
  const initialUsPerBeat = tempoMap.length ? tempoMap[0].usPerBeat : 500_000;
  const bpm = Math.max(20, Math.min(300, Math.round(60_000_000 / initialUsPerBeat)));

  let maxEndMs = 0;
  const tracks = rawTracks.map((tr) => {
    let pitchSum = 0;
    let minPitch = 127;
    let maxPitch = 0;
    const timedNotes = tr.notes
      .map((n) => {
        const startMs = Math.max(0, Math.round(tickToMs(n.startTick)));
        const endMs = Math.max(startMs + 60, Math.round(tickToMs(n.endTick)));
        if (endMs > maxEndMs) maxEndMs = endMs;
        pitchSum += n.pitch;
        if (n.pitch < minPitch) minPitch = n.pitch;
        if (n.pitch > maxPitch) maxPitch = n.pitch;
        return {
          pitch: n.pitch,
          channel: n.channel,
          velocity: n.velocity,
          startMs,
          durationMs: Math.min(LIMITS.maxDurationMs, Math.max(60, endMs - startMs)),
        };
      })
      .sort((a, b) => a.startMs - b.startMs || a.pitch - b.pitch);

    return {
      index: tr.trackIndex,
      name: tr.name,
      channel: tr.channel,
      isDrum: tr.isDrum,
      noteCount: timedNotes.length,
      avgPitch: Math.round(pitchSum / timedNotes.length),
      minPitch,
      maxPitch,
      previewNotes: timedNotes.slice(0, 24),
      notes: timedNotes,
      suggestedMelody: false,
    };
  });

  // Identify suggested melody track(s): non-drum tracks with highest melody score
  const nonDrums = tracks.filter((t) => !t.isDrum);
  if (nonDrums.length <= 2) {
    nonDrums.forEach((t) => { t.suggestedMelody = true; });
  } else {
    const scored = nonDrums
      .map((t) => ({
        track: t,
        score: (t.avgPitch >= 55 && t.avgPitch <= 88 ? 40 : 10) + Math.min(40, t.noteCount / 10),
      }))
      .sort((a, b) => b.score - a.score);
    scored.slice(0, 2).forEach((s) => { s.track.suggestedMelody = true; });
  }

  return {
    format,
    ticksPerBeat,
    bpm,
    durationMs: maxEndMs,
    tempoMap,
    tracks,
  };
}

function snapToSky15Key(midiPitch, transpose, baseOctaveC) {
  const shifted = midiPitch + transpose;
  const pc = ((shifted % 12) + 12) % 12;
  const inScale = MAJOR_PCS.has(pc);

  let rel = shifted - baseOctaveC;
  while (rel < 0) rel += 12;
  while (rel > 24) rel -= 12;

  let bestKey = 0;
  let bestDist = Infinity;
  for (let k = 0; k < SKY_OFFSETS.length; k += 1) {
    const dist = Math.abs(SKY_OFFSETS[k] - rel);
    if (dist < bestDist) {
      bestDist = dist;
      bestKey = k;
    }
  }
  return { key: bestKey, inScale, folded: shifted < baseOctaveC || shifted > baseOctaveC + 24 };
}

function evaluateTranspose(notes, transpose) {
  let inScaleCount = 0;
  for (const n of notes) {
    const pc = (((n.pitch + transpose) % 12) + 12) % 12;
    if (MAJOR_PCS.has(pc)) inScaleCount += 1;
  }
  const coveragePct = notes.length ? Math.round((inScaleCount / notes.length) * 100) : 100;
  const outOfScaleCount = notes.length - inScaleCount;

  // Pick optimal C-octave anchor (C2=36, C3=48, C4=60, C5=72) minimizing octave folding
  let bestBase = 60;
  let bestFolded = Infinity;
  for (const baseC of [36, 48, 60, 72]) {
    let folded = 0;
    for (const n of notes) {
      const rel = n.pitch + transpose - baseC;
      if (rel < 0 || rel > 24) folded += 1;
    }
    if (folded < bestFolded || (folded === bestFolded && Math.abs(baseC - 60) < Math.abs(bestBase - 60))) {
      bestFolded = folded;
      bestBase = baseC;
    }
  }

  const origKeyIdx = (12 - (transpose % 12)) % 12;
  const health = coveragePct >= 92 ? "green" : coveragePct >= 75 ? "yellow" : "red";
  return {
    transpose,
    originalKey: `${KEY_NAMES[origKeyIdx]} 大调`,
    label: transpose === 0
      ? `原调 C (${coveragePct}%)`
      : `移调 +${transpose} 半音 · 原 ${KEY_NAMES[origKeyIdx]} 调 (${coveragePct}%)`,
    baseOctaveC: bestBase,
    coveragePct,
    inScaleCount,
    outOfScaleCount,
    foldedCount: bestFolded,
    health,
  };
}

export async function arrangeMidiTo15Keys(
  parsedMidi,
  {
    selectedTrackIndices = null,
    mode = "two-hand",
    transposeOverride = null,
    title = "MIDI 智能曲谱",
    author = "MIDI 自动编配",
  } = {},
) {
  if (!parsedMidi || !Array.isArray(parsedMidi.tracks) || !parsedMidi.tracks.length) {
    throw new Error("没有可用的 MIDI 音轨");
  }

  let pickedTracks;
  if (Array.isArray(selectedTrackIndices) && selectedTrackIndices.length > 0) {
    const idxSet = new Set(selectedTrackIndices);
    pickedTracks = parsedMidi.tracks.filter((t) => idxSet.has(t.index));
  } else {
    pickedTracks = parsedMidi.tracks.filter((t) => !t.isDrum);
    if (!pickedTracks.length) pickedTracks = parsedMidi.tracks;
  }

  const notes = [];
  for (const tr of pickedTracks) {
    for (const n of tr.notes) notes.push(n);
  }
  if (!notes.length) throw new Error("所选 MIDI 音轨没有音符");
  notes.sort((a, b) => a.startMs - b.startMs || a.pitch - b.pitch);

  // Evaluate all 12 semitone shifts
  const evaluated = [];
  for (let s = 0; s < 12; s += 1) evaluated.push(evaluateTranspose(notes, s));
  evaluated.sort((a, b) =>
    (b.inScaleCount - a.inScaleCount)
    || (a.foldedCount - b.foldedCount)
    || (a.transpose - b.transpose),
  );

  const recommendations = evaluated.slice(0, 3);
  const chosen = transposeOverride !== null && transposeOverride !== undefined
    ? evaluated.find((e) => e.transpose === (((Math.trunc(transposeOverride) % 12) + 12) % 12)) || recommendations[0]
    : recommendations[0];

  // Bucket near-simultaneous notes (within 15ms) into clean chords
  const rawEvents = [];
  for (const n of notes) {
    if (n.startMs >= LIMITS.maxTimeMs) continue;
    const { key } = snapToSky15Key(n.pitch, chosen.transpose, chosen.baseOctaveC);
    const maxDur = Math.max(1, LIMITS.maxTimeMs - n.startMs);
    const durationMs = Math.min(LIMITS.maxDurationMs, maxDur, Math.max(80, n.durationMs));
    const prev = rawEvents.at(-1);
    if (prev && Math.abs(n.startMs - prev.startMs) <= 15) {
      if (!prev.keys.includes(key)) prev.keys.push(key);
      prev.durationMs = Math.max(prev.durationMs, durationMs);
    } else {
      rawEvents.push({ startMs: n.startMs, durationMs, keys: [key] });
    }
    if (rawEvents.length >= LIMITS.maxEvents) break;
  }

  const full = normalizeEvents(rawEvents);
  const twoHand = simplifyEvents(full, "two-hand");
  const melody = simplifyEvents(full, "melody");
  const simplifiedVariants = { full, twoHand, melody };

  const activeEvents = mode === "melody"
    ? melody
    : mode === "full"
      ? full
      : twoHand;

  const song = {
    id: await contentId(activeEvents),
    title: String(title || "MIDI 智能曲谱").slice(0, LIMITS.maxTitleLength),
    author: String(author || "MIDI 自动编配").slice(0, LIMITS.maxAuthorLength),
    description: `MIDI 智能编配 · ${chosen.label}`,
    bpm: parsedMidi.bpm || 120,
    difficulty: "unknown",
    events: activeEvents,
  };

  return {
    song,
    bestTranspose: chosen.transpose,
    coveragePct: chosen.coveragePct,
    health: chosen.health,
    outOfScaleCount: chosen.outOfScaleCount,
    recommendations,
    simplifiedVariants,
  };
}

// Helper to write a valid SMF VLQ
function encodeVlq(value) {
  let v = value >>> 0;
  const bytes = [v & 0x7f];
  v >>>= 7;
  while (v > 0) {
    bytes.unshift((v & 0x7f) | 0x80);
    v >>>= 7;
  }
  return bytes;
}

function buildMidiTrackChunk(name, events) {
  const data = [];
  // Meta Track Name (delta 0, FF 03 len text)
  const nameBytes = new TextEncoder().encode(name);
  data.push(0x00, 0xff, 0x03, nameBytes.length, ...nameBytes);

  events.sort((a, b) => a.tick - b.tick || a.order - b.order);
  let lastTick = 0;
  for (const ev of events) {
    const dt = Math.max(0, ev.tick - lastTick);
    lastTick = ev.tick;
    data.push(...encodeVlq(dt), ...ev.bytes);
  }
  // End of Track
  data.push(0x00, 0xff, 0x2f, 0x00);

  const len = data.length;
  return [
    0x4d, 0x54, 0x72, 0x6b, // MTrk
    (len >>> 24) & 0xff, (len >>> 16) & 0xff, (len >>> 8) & 0xff, len & 0xff,
    ...data,
  ];
}

// Generates a genuine 2-track SMF Format 1 binary MIDI in G Major (so 12-key transpose recommends +5 to C Major!)
export function createDemoMidiBuffer() {
  const tpq = 480;
  // Tempo track + Melody in G Major (G4=67, A4=69, B4=71, C5=72, D5=74, E5=76, F#5=78, G5=79)
  const melodySeq = [
    [67, 0, 1], [71, 1, 1], [74, 2, 1], [79, 3, 2],
    [78, 5, 1], [74, 6, 1], [71, 7, 1], [72, 8, 2],
    [74, 10, 1], [76, 11, 1], [74, 12, 1], [71, 13, 1], [69, 14, 2],
    [67, 16, 1], [69, 17, 1], [71, 18, 1], [74, 19, 2],
    [79, 21, 1], [78, 22, 1], [76, 23, 1], [74, 24, 2],
    [72, 26, 1], [71, 27, 1], [69, 28, 1], [67, 29, 3],
  ];
  const melodyEvs = [
    // Set Tempo 108 BPM (555555 us/beat)
    { tick: 0, order: 0, bytes: [0xff, 0x51, 0x03, 0x08, 0x7a, 0x23] },
  ];
  for (const [pitch, beat, lenBeats] of melodySeq) {
    const start = beat * tpq;
    const end = start + Math.round(lenBeats * tpq * 0.9);
    melodyEvs.push({ tick: start, order: 2, bytes: [0x90, pitch, 96] });
    melodyEvs.push({ tick: end, order: 1, bytes: [0x80, pitch, 0] });
  }

  // Accompaniment chords (G, Em, C, D) in lower register
  const chordSeq = [
    [[55, 59, 62], 0, 4],
    [[52, 55, 59], 4, 4],
    [[48, 52, 55], 8, 4],
    [[50, 54, 57], 12, 4],
    [[55, 59, 62], 16, 4],
    [[52, 55, 59], 20, 4],
    [[48, 52, 55], 24, 4],
    [[55, 59, 62], 28, 4],
  ];
  const accompEvs = [];
  for (const [pitches, beat, lenBeats] of chordSeq) {
    const start = beat * tpq;
    const end = start + Math.round(lenBeats * tpq * 0.88);
    for (const p of pitches) {
      accompEvs.push({ tick: start, order: 2, bytes: [0x91, p, 72] });
      accompEvs.push({ tick: end, order: 1, bytes: [0x81, p, 0] });
    }
  }

  const track1 = buildMidiTrackChunk("星海主旋律 (Melody)", melodyEvs);
  const track2 = buildMidiTrackChunk("云端和声伴奏 (Chords)", accompEvs);
  const header = [
    0x4d, 0x54, 0x68, 0x64, // MThd
    0x00, 0x00, 0x00, 0x06, // length 6
    0x00, 0x01,             // Format 1
    0x00, 0x02,             // 2 tracks
    (tpq >>> 8) & 0xff, tpq & 0xff,
  ];
  return new Uint8Array([...header, ...track1, ...track2]);
}
