// Zero-Asset Offline Multi-Model Physical Synthesis Engine for all 23 Sky Instruments
// Supports: hammered pianos, plucked strings + overdrive guitar, modal/FM mallets & bells,
// sustained breath winds / vibrato bowed strings / 3-formant Aurora voice (true noteOn/noteOff),
// 8-piece unpitched Prophecy Drum kit, dual-instrument layering, and 1-click chord audition.

import {
  INSTRUMENTS,
  SKY_MAP_PITCH_PRESETS,
  getInstrument,
  isValidInstrumentId,
} from "./instruments.js";

export const BASE_KEY_MIDI = Object.freeze([
  60, 62, 64, 65, 67,
  69, 71, 72, 74, 76,
  77, 79, 81, 83, 84,
]);

export const INSTRUMENT_OPTIONS = Object.freeze([
  ...INSTRUMENTS.map((inst) => ({ id: inst.id, label: inst.name, keyCount: inst.keyCount })),
  { id: "mute", label: "静音", keyCount: 15 },
]);

export const KEY_SIGNATURE_NAMES = Object.freeze(
  SKY_MAP_PITCH_PRESETS.map((p) => p.label),
);

// Backward-compatible exact C4..C6 pitch helper (DO NOT alter formula!)
export function keyToFrequency(key, transposeSemitones = 0) {
  const safeKey = Math.max(0, Math.min(14, Math.trunc(key)));
  const midi = BASE_KEY_MIDI[safeKey] + (Math.trunc(transposeSemitones) || 0);
  return 440 * (2 ** ((midi - 69) / 12));
}

export function resolveInstrumentFrequency(instId, key, transposeSemitones = 0) {
  const inst = getInstrument(instId);
  if (!inst || inst.behavior === "percussion-unpitched") return null;
  const shift = (Math.trunc(transposeSemitones) || 0) + (inst.octaveShift || 0);
  if (inst.keyCount === 8 && Array.isArray(inst.keyMidi)) {
    const safeIdx = ((Math.trunc(key) % 8) + 8) % 8;
    const midi = inst.keyMidi[safeIdx] + shift;
    return 440 * (2 ** ((midi - 69) / 12));
  }
  const safeKey = Math.max(0, Math.min(14, Math.trunc(key)));
  const midi = BASE_KEY_MIDI[safeKey] + shift;
  return 440 * (2 ** ((midi - 69) / 12));
}

function buildCozyReverbImpulse(ctx, seconds = 1.75, decay = 2.65) {
  const rate = ctx.sampleRate;
  const length = Math.floor(rate * seconds);
  const impulse = ctx.createBuffer(2, length, rate);
  for (let ch = 0; ch < 2; ch += 1) {
    const channel = impulse.getChannelData(ch);
    let lp = 0;
    for (let i = 0; i < length; i += 1) {
      const env = (1 - i / length) ** decay;
      const white = Math.random() * 2 - 1;
      lp = lp * 0.72 + white * 0.28;
      channel[i] = lp * env * 0.54;
    }
  }
  return impulse;
}

function buildSharedNoiseBuffer(ctx) {
  const length = ctx.sampleRate; // 1.0s reusable white noise buffer
  const buffer = ctx.createBuffer(1, length, ctx.sampleRate);
  const data = buffer.getChannelData(0);
  for (let i = 0; i < length; i += 1) data[i] = Math.random() * 2 - 1;
  return buffer;
}

function buildSoftClipCurve(amount = 28) {
  const samples = 512;
  const curve = new Float32Array(samples);
  for (let i = 0; i < samples; i += 1) {
    const x = (i * 2) / samples - 1;
    curve[i] = Math.tanh(x * (1 + amount / 10));
  }
  return curve;
}

export class SkyAudioSynth {
  constructor() {
    this.ctx = null;
    this.masterGain = null;
    this.dryGain = null;
    this.wetGain = null;
    this.reverb = null;
    this.compressor = null;
    this.recordTap = null;
    this.noiseBuffer = null;
    this.overdriveCurve = null;

    this.instrument = "piano";
    this.layerInstrument = null;
    this.transpose = 0;
    this.reverbEnabled = true;
    this.volume = 0.78;

    this.activeVoices = new Map(); // Map<number, Array<{ stop: (atTime?) => void, timer: number }>>
    this.auditionTimers = [];
  }

  isAvailable() {
    return typeof globalThis !== "undefined"
      && (typeof globalThis.AudioContext === "function" || typeof globalThis.webkitAudioContext === "function");
  }

  _ensureContext() {
    if (this.ctx) return this.ctx;
    if (!this.isAvailable()) return null;
    const AudioCtx = globalThis.AudioContext || globalThis.webkitAudioContext;
    const ctx = new AudioCtx();
    this.ctx = ctx;

    this.compressor = ctx.createDynamicsCompressor();
    this.compressor.threshold.value = -13;
    this.compressor.knee.value = 18;
    this.compressor.ratio.value = 4.2;
    this.compressor.attack.value = 0.003;
    this.compressor.release.value = 0.16;

    this.masterGain = ctx.createGain();
    this.masterGain.gain.value = this.volume;

    this.dryGain = ctx.createGain();
    this.dryGain.gain.value = 0.86;

    this.wetGain = ctx.createGain();
    this.wetGain.gain.value = this.reverbEnabled ? 0.30 : 0.0;

    this.noiseBuffer = buildSharedNoiseBuffer(ctx);
    this.overdriveCurve = buildSoftClipCurve(24);

    try {
      this.reverb = ctx.createConvolver();
      this.reverb.buffer = buildCozyReverbImpulse(ctx);
      this.dryGain.connect(this.compressor);
      this.reverb.connect(this.wetGain);
      this.wetGain.connect(this.compressor);
    } catch {
      this.dryGain.connect(this.compressor);
    }

    this.compressor.connect(this.masterGain);
    this.masterGain.connect(ctx.destination);
    return ctx;
  }

  async unlockAudio() {
    const ctx = this._ensureContext();
    if (!ctx) return false;
    if (ctx.state === "suspended") {
      try { await ctx.resume(); } catch { return false; }
    }
    try {
      const osc = ctx.createOscillator();
      const gain = ctx.createGain();
      gain.gain.value = 0.0001;
      osc.connect(gain);
      gain.connect(ctx.destination);
      const now = ctx.currentTime;
      osc.start(now);
      osc.stop(now + 0.01);
    } catch { /* ignore */ }
    return ctx.state === "running";
  }

  getAudioContext() {
    return this._ensureContext();
  }

  setInstrument(instrument) {
    if (isValidInstrumentId(instrument)) {
      this.stopAllNotes();
      this.instrument = instrument;
    }
  }

  setLayerInstrument(idOrNull) {
    this.stopAllNotes();
    if (!idOrNull || idOrNull === "none" || idOrNull === "mute") {
      this.layerInstrument = null;
      return;
    }
    if (isValidInstrumentId(idOrNull) && getInstrument(idOrNull).keyCount === 15) {
      this.layerInstrument = idOrNull;
    }
  }

  setTranspose(semitones) {
    const n = Math.trunc(Number(semitones) || 0);
    this.transpose = ((n % 12) + 12) % 12;
  }

  setReverb(enabled) {
    this.reverbEnabled = Boolean(enabled);
    if (this.wetGain && this.ctx) {
      this.wetGain.gain.setTargetAtTime(this.reverbEnabled ? 0.30 : 0.0, this.ctx.currentTime, 0.03);
    }
  }

  setVolume(vol) {
    this.volume = Math.max(0, Math.min(1, Number(vol) || 0));
    if (this.masterGain && this.ctx) {
      this.masterGain.gain.setTargetAtTime(this.volume, this.ctx.currentTime, 0.02);
    }
  }

  attachRecordingDestination(destNode) {
    this._ensureContext();
    if (!this.masterGain) return;
    if (this.recordTap) {
      try { this.masterGain.disconnect(this.recordTap); } catch { /* ignore */ }
      this.recordTap = null;
    }
    if (destNode) {
      this.masterGain.connect(destNode);
      this.recordTap = destNode;
    }
  }

  _connectOutput(ctx, node, wetBoost = 1.0) {
    node.connect(this.dryGain);
    if (this.reverb) {
      if (wetBoost === 1.0) {
        node.connect(this.reverb);
      } else {
        const send = ctx.createGain();
        send.gain.value = wetBoost;
        node.connect(send);
        send.connect(this.reverb);
      }
    }
  }

  // Sustained hold lifecycle for live play (mouse / multi-touch / keyboard)
  noteOn(key, opts = {}) {
    const instId = opts.instrument ?? this.instrument;
    if (instId === "mute") return;
    const ctx = this._ensureContext();
    if (!ctx) return;
    if (ctx.state === "suspended") ctx.resume().catch(() => {});

    const safeKey = Math.trunc(key);
    if (!Number.isInteger(safeKey) || safeKey < 0 || safeKey > 14) return;

    const transpose = opts.transpose ?? this.transpose;
    const primaryInst = getInstrument(instId);
    const layerId = opts.disableLayer ? null : (this.layerInstrument && primaryInst.keyCount === 15 && this.layerInstrument !== instId ? this.layerInstrument : null);
    const mainVol = (opts.volume ?? 0.34) * (layerId ? 0.76 : 1.0);

    // Release any prior held voice on the same key cleanly
    if (this.activeVoices.has(safeKey)) this.noteOff(safeKey);

    const handles = [];
    const h1 = this._triggerInstrumentVoice(ctx, instId, safeKey, transpose, ctx.currentTime, null, mainVol);
    if (h1) handles.push(h1);

    if (layerId) {
      const h2 = this._triggerInstrumentVoice(ctx, layerId, safeKey, transpose, ctx.currentTime, null, (opts.volume ?? 0.34) * 0.48);
      if (h2) handles.push(h2);
    }

    if (handles.length) {
      // 12-second safety release guard to prevent stuck notes
      const safetyTimer = setTimeout(() => this.noteOff(safeKey), 12_000);
      this.activeVoices.set(safeKey, { handles, safetyTimer });
    }
  }

  noteOff(key) {
    const entry = this.activeVoices.get(Math.trunc(key));
    if (!entry) return;
    clearTimeout(entry.safetyTimer);
    this.activeVoices.delete(Math.trunc(key));
    const now = this.ctx ? this.ctx.currentTime : 0;
    for (const h of entry.handles) {
      try { h.stop(now); } catch { /* ignore */ }
    }
  }

  stopAllNotes() {
    for (const key of [...this.activeVoices.keys()]) {
      this.noteOff(key);
    }
    while (this.auditionTimers.length) {
      clearTimeout(this.auditionTimers.pop());
    }
  }

  playKeys(keys, durationMs = 450, opts = {}) {
    const instId = opts.instrument ?? this.instrument;
    if (instId === "mute") return;
    const keyList = Array.isArray(keys) ? keys : [keys];
    if (!keyList.length) return;

    const ctx = this._ensureContext();
    if (!ctx) return;
    if (ctx.state === "suspended") ctx.resume().catch(() => {});

    const now = opts.when ?? ctx.currentTime;
    const transpose = opts.transpose ?? this.transpose;
    const primaryInst = getInstrument(instId);
    const layerId = opts.disableLayer ? null : (this.layerInstrument && primaryInst.keyCount === 15 && this.layerInstrument !== instId ? this.layerInstrument : null);
    const polyScale = 1 / Math.sqrt(Math.max(1, keyList.length));
    const baseVol = (opts.volume ?? 0.34) * polyScale;
    const holdSec = Math.max(0.12, Math.min(2.8, (Number(durationMs) || 450) / 1000));

    for (const rawKey of keyList) {
      if (!Number.isInteger(rawKey) || rawKey < 0 || rawKey > 14) continue;
      const safeKey = primaryInst.keyCount === 8 ? rawKey % 8 : rawKey;
      this._triggerInstrumentVoice(ctx, instId, safeKey, transpose, now, holdSec, baseVol * (layerId ? 0.76 : 1.0));
      if (layerId) {
        this._triggerInstrumentVoice(ctx, layerId, rawKey, transpose, now, holdSec, baseVol * 0.48);
      }
    }
  }

  playAuditionChord(instrumentId) {
    if (!instrumentId || instrumentId === "mute") return;
    const inst = getInstrument(instrumentId);
    if (!inst) return;
    this.stopAllNotes();

    let seq;
    let stepMs = 115;
    let holdMs = inst.sustained ? 480 : 420;
    if (inst.id === "drum") {
      seq = [0, 4, 5, 7];
      stepMs = 165;
      holdMs = 260;
    } else if (inst.id === "small-bell" || inst.id === "large-bell") {
      seq = [0, 1, 2, 7];
      stepMs = 140;
      holdMs = 600;
    } else if (inst.id === "handpan") {
      seq = [0, 2, 4, 7];
      stepMs = 135;
      holdMs = 560;
    } else {
      seq = [0, 2, 4, 7];
    }

    this.unlockAudio();
    seq.forEach((k, idx) => {
      const id = setTimeout(() => {
        this.playKeys([k], holdMs, { instrument: inst.id, disableLayer: true, volume: 0.36 });
      }, idx * stepMs);
      this.auditionTimers.push(id);
    });
  }

  _triggerInstrumentVoice(ctx, instId, key, transpose, now, timedHoldSec, peakGain) {
    const inst = getInstrument(instId);
    if (inst.behavior === "percussion-unpitched") {
      this._playDrumVoice(ctx, key % 8, now, peakGain);
      return null;
    }

    const freq = resolveInstrumentFrequency(inst.id, key, transpose);
    if (!freq) return null;

    if (inst.behavior === "hammered") {
      this._playHammeredVoice(ctx, inst.id, freq, now, timedHoldSec || 0.7, peakGain);
      return null;
    }
    if (inst.behavior === "mallet" || inst.behavior === "percussion-pitched") {
      this._playMalletOrBellVoice(ctx, inst.id, key, freq, now, timedHoldSec || 0.7, peakGain);
      return null;
    }
    if (inst.behavior === "plucked" && !inst.sustained) {
      this._playPluckedVoice(ctx, inst.id, freq, now, timedHoldSec || 0.65, peakGain);
      return null;
    }
    // Sustained models: electric-guitar, wind (flute/panflute/ocarina/horn/sax), bowed (violin/cello), voice (aurora)
    return this._playSustainedVoice(ctx, inst.id, freq, now, timedHoldSec, peakGain);
  }

  // 1. Hammered Pianos (piano, grand-piano, winter-piano)
  _playHammeredVoice(ctx, instId, freq, now, holdSec, peakGain) {
    const bus = ctx.createGain();
    this._connectOutput(ctx, bus, instId === "grand-piano" ? 1.25 : 1.0);

    const isGrand = instId === "grand-piano";
    const isWinter = instId === "winter-piano";

    const filter = ctx.createBiquadFilter();
    filter.type = "lowpass";
    filter.Q.value = isWinter ? 1.1 : 0.75;
    filter.frequency.setValueAtTime(Math.min(8200, freq * (isWinter ? 6.8 : 5.4)), now);
    filter.frequency.exponentialRampToValueAtTime(Math.max(820, freq * (isWinter ? 2.6 : 1.85)), now + (isGrand ? 0.85 : 0.55));
    filter.connect(bus);

    // 10ms soft hammer transient noise
    if (this.noiseBuffer) {
      const nSrc = ctx.createBufferSource();
      nSrc.buffer = this.noiseBuffer;
      const nFilter = ctx.createBiquadFilter();
      nFilter.type = "bandpass";
      nFilter.frequency.value = Math.min(4800, freq * 3.5);
      nFilter.Q.value = 1.4;
      const nGain = ctx.createGain();
      nGain.gain.setValueAtTime(peakGain * 0.14, now);
      nGain.gain.exponentialRampToValueAtTime(0.0001, now + 0.014);
      nSrc.connect(nFilter);
      nFilter.connect(nGain);
      nGain.connect(bus);
      nSrc.start(now);
      nSrc.stop(now + 0.02);
    }

    const osc1 = ctx.createOscillator();
    const osc2 = ctx.createOscillator();
    const osc3 = ctx.createOscillator();
    const g2 = ctx.createGain();
    const g3 = ctx.createGain();

    osc1.type = "triangle";
    osc1.frequency.setValueAtTime(freq, now);
    osc2.type = "sine";
    osc2.frequency.setValueAtTime(freq * 2, now);
    osc3.type = "sine";
    osc3.frequency.setValueAtTime(freq * 3, now);

    g2.gain.value = isWinter ? 0.42 : 0.34;
    g3.gain.value = isWinter ? 0.24 : 0.11;

    osc1.connect(filter);
    osc2.connect(g2); g2.connect(filter);
    osc3.connect(g3); g3.connect(filter);

    const extras = [osc1, osc2, osc3];
    if (isGrand) {
      // Sympathetic detuned chorus pair for Grand Piano richness
      const osc1b = ctx.createOscillator();
      osc1b.type = "triangle";
      osc1b.frequency.setValueAtTime(freq, now);
      osc1b.detune.setValueAtTime(2.6, now);
      osc1.detune.setValueAtTime(-2.2, now);
      const g1b = ctx.createGain();
      g1b.gain.value = 0.65;
      osc1b.connect(g1b);
      g1b.connect(filter);
      extras.push(osc1b);
    }

    const decayEnd = now + (isGrand ? Math.max(1.75, holdSec + 1.1) : Math.max(1.0, holdSec + 0.65));
    bus.gain.setValueAtTime(0.0001, now);
    bus.gain.linearRampToValueAtTime(peakGain, now + 0.006);
    bus.gain.exponentialRampToValueAtTime(peakGain * (isGrand ? 0.56 : 0.45), now + 0.20);
    bus.gain.exponentialRampToValueAtTime(0.0001, decayEnd);

    extras.forEach((o) => { o.start(now); o.stop(decayEnd + 0.04); });
  }

  // 2. Plucked Strings (harp, guitar, ukulele, pipa)
  _playPluckedVoice(ctx, instId, freq, now, holdSec, peakGain) {
    const bus = ctx.createGain();
    this._connectOutput(ctx, bus, instId === "harp" ? 1.25 : 0.9);

    const filter = ctx.createBiquadFilter();
    filter.type = "lowpass";
    filter.Q.value = instId === "pipa" ? 3.5 : 1.0;
    const brightMul = instId === "pipa" ? 8.0 : instId === "ukulele" ? 6.5 : 6.2;
    const darkMul = instId === "guitar" ? 1.6 : instId === "pipa" ? 2.4 : 2.0;
    filter.frequency.setValueAtTime(Math.min(8600, freq * brightMul), now);
    filter.frequency.exponentialRampToValueAtTime(Math.max(480, freq * darkMul), now + (instId === "pipa" ? 0.16 : 0.38));

    if (instId === "guitar") {
      const body = ctx.createBiquadFilter();
      body.type = "peaking";
      body.frequency.value = 220;
      body.Q.value = 1.5;
      body.gain.value = 4.5;
      filter.connect(body);
      body.connect(bus);
    } else {
      filter.connect(bus);
    }

    const osc1 = ctx.createOscillator();
    const osc2 = ctx.createOscillator();
    const g2 = ctx.createGain();

    osc1.type = instId === "harp" ? "triangle" : "sawtooth";
    osc1.frequency.setValueAtTime(freq, now);
    osc2.type = instId === "pipa" ? "square" : "sine";
    osc2.frequency.setValueAtTime(instId === "pipa" ? freq * 3 : freq * 2, now);
    if (instId === "harp") osc2.detune.setValueAtTime(3.2, now);
    g2.gain.value = instId === "harp" ? 0.32 : instId === "pipa" ? 0.24 : 0.20;

    osc1.connect(filter);
    osc2.connect(g2);
    g2.connect(filter);

    const tail = instId === "harp" ? 1.45 : instId === "guitar" ? 1.2 : instId === "pipa" ? 0.58 : 0.72;
    const decayEnd = now + Math.max(tail, holdSec + 0.3);
    bus.gain.setValueAtTime(0.0001, now);
    bus.gain.linearRampToValueAtTime(peakGain * (instId === "guitar" ? 0.85 : 1.0), now + 0.003);
    bus.gain.exponentialRampToValueAtTime(peakGain * 0.34, now + (instId === "pipa" ? 0.09 : 0.20));
    bus.gain.exponentialRampToValueAtTime(0.0001, decayEnd);

    osc1.start(now);
    osc2.start(now);
    osc1.stop(decayEnd + 0.04);
    osc2.stop(decayEnd + 0.04);
  }

  // 3. Mallets & Pitched Percussion (kalimba, xylophone, music-box, handpan, small-bell, large-bell)
  _playMalletOrBellVoice(ctx, instId, key, freq, now, holdSec, peakGain) {
    const bus = ctx.createGain();
    const wetBoost = (instId === "handpan" || instId === "large-bell" || instId === "music-box") ? 1.3 : 1.0;
    this._connectOutput(ctx, bus, wetBoost);

    if (instId === "kalimba" || instId === "xylophone" || instId === "music-box") {
      const osc1 = ctx.createOscillator();
      const osc2 = ctx.createOscillator();
      const tGain = ctx.createGain();
      osc1.type = "sine";
      osc1.frequency.setValueAtTime(freq, now);
      osc2.type = "sine";
      const ratio = instId === "xylophone" ? 3.0 : instId === "music-box" ? 2.756 : 2.92;
      osc2.frequency.setValueAtTime(freq * ratio, now);

      const pingDur = instId === "music-box" ? 0.26 : instId === "xylophone" ? 0.055 : 0.075;
      tGain.gain.setValueAtTime(peakGain * (instId === "music-box" ? 0.36 : 0.44), now);
      tGain.gain.exponentialRampToValueAtTime(0.0001, now + pingDur);

      const tail = instId === "xylophone" ? 0.36 : instId === "music-box" ? 1.35 : 0.88;
      const decayEnd = now + Math.max(tail, Math.min(1.8, holdSec + 0.4));
      bus.gain.setValueAtTime(0.0001, now);
      bus.gain.linearRampToValueAtTime(peakGain * 1.08, now + 0.004);
      bus.gain.exponentialRampToValueAtTime(peakGain * 0.36, now + (instId === "xylophone" ? 0.07 : 0.16));
      bus.gain.exponentialRampToValueAtTime(0.0001, decayEnd);

      osc1.connect(bus);
      osc2.connect(tGain);
      tGain.connect(bus);
      osc1.start(now); osc2.start(now);
      osc1.stop(decayEnd + 0.03); osc2.stop(now + pingDur + 0.03);
      return;
    }

    if (instId === "handpan") {
      // Sanctuary Handpan: warm 1x + 2x + 3x metallic dome harmonics + 80Hz palm thump
      const thump = ctx.createOscillator();
      const tGain = ctx.createGain();
      thump.type = "sine";
      thump.frequency.setValueAtTime(110, now);
      thump.frequency.exponentialRampToValueAtTime(58, now + 0.06);
      tGain.gain.setValueAtTime(peakGain * 0.45, now);
      tGain.gain.exponentialRampToValueAtTime(0.0001, now + 0.065);
      thump.connect(tGain); tGain.connect(bus);
      thump.start(now); thump.stop(now + 0.075);

      const partials = [[1, 1.0, 1.8], [2, 0.34, 1.15], [3, 0.14, 0.65]];
      partials.forEach(([mul, amp, dur]) => {
        const osc = ctx.createOscillator();
        const pg = ctx.createGain();
        osc.type = "sine";
        osc.frequency.setValueAtTime(freq * mul, now);
        pg.gain.setValueAtTime(0.0001, now);
        pg.gain.linearRampToValueAtTime(peakGain * amp, now + 0.006);
        pg.gain.exponentialRampToValueAtTime(0.0001, now + dur);
        osc.connect(pg); pg.connect(bus);
        osc.start(now); osc.stop(now + dur + 0.04);
      });
      bus.gain.setValueAtTime(1.0, now);
      return;
    }

    // Small Bell & Large Bell (dual-timbre top row 0..3 vs bottom row 4..7!)
    const isLowerRow = (key % 8) >= 4;
    const isLarge = instId === "large-bell";
    const partials = isLarge
      ? (isLowerRow
        ? [[0.5, 0.42, 2.5], [1.0, 0.85, 2.3], [2.0, 0.25, 1.6], [2.4, 0.22, 1.2]]
        : [[0.5, 0.55, 2.2], [1.0, 1.0, 2.1], [2.0, 0.42, 1.4], [2.4, 0.35, 1.05], [3.0, 0.18, 0.7]])
      : (isLowerRow
        ? [[1.0, 0.9, 1.65], [1.0035, 0.6, 1.55], [2.4, 0.30, 0.9], [3.0, 0.16, 0.65]]
        : [[1.0, 1.0, 0.85], [2.0, 0.45, 0.62], [2.4, 0.35, 0.45], [3.0, 0.22, 0.32]]);

    bus.gain.setValueAtTime(1.0, now);
    partials.forEach(([mul, amp, dur]) => {
      const osc = ctx.createOscillator();
      const pg = ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(freq * mul, now);
      pg.gain.setValueAtTime(0.0001, now);
      pg.gain.linearRampToValueAtTime(peakGain * amp * 0.75, now + (isLowerRow ? 0.012 : 0.003));
      pg.gain.exponentialRampToValueAtTime(0.0001, now + dur);
      osc.connect(pg); pg.connect(bus);
      osc.start(now); osc.stop(now + dur + 0.04);
    });
  }

  // 4. Sustained Instruments (electric-guitar, flute, panflute, ocarina, horn, saxophone, violin, cello, aurora)
  _playSustainedVoice(ctx, instId, freq, now, timedHoldSec, peakGain) {
    const bus = ctx.createGain();
    const wetBoost = instId === "aurora" ? 1.5 : (instId === "panflute" || instId === "violin" ? 1.2 : 1.0);
    this._connectOutput(ctx, bus, wetBoost);

    const stopNodes = [];
    let attackSec = 0.055;
    let releaseSec = 0.18;
    let sustainLevel = peakGain * 0.85;

    if (instId === "electric-guitar") {
      attackSec = 0.006;
      releaseSec = 0.22;
      sustainLevel = peakGain * 0.62;
      const osc1 = ctx.createOscillator();
      const osc2 = ctx.createOscillator();
      osc1.type = "sawtooth"; osc1.frequency.setValueAtTime(freq, now);
      osc2.type = "triangle"; osc2.frequency.setValueAtTime(freq, now); osc2.detune.setValueAtTime(4, now);
      const shaper = ctx.createWaveShaper();
      shaper.curve = this.overdriveCurve;
      const cab = ctx.createBiquadFilter();
      cab.type = "lowpass"; cab.frequency.setValueAtTime(2600, now); cab.Q.value = 1.2;
      osc1.connect(shaper); osc2.connect(shaper);
      shaper.connect(cab); cab.connect(bus);
      osc1.start(now); osc2.start(now);
      stopNodes.push(osc1, osc2);
    } else if (instId === "aurora") {
      // 3-Formant Ethereal Voice Choir
      attackSec = 0.10;
      releaseSec = 0.28;
      sustainLevel = peakGain * 0.92;
      const osc1 = ctx.createOscillator();
      const osc2 = ctx.createOscillator();
      osc1.type = "sawtooth"; osc1.frequency.setValueAtTime(freq, now); osc1.detune.setValueAtTime(-5, now);
      osc2.type = "triangle"; osc2.frequency.setValueAtTime(freq, now); osc2.detune.setValueAtTime(5, now);

      const lfo = ctx.createOscillator();
      const lfoGain = ctx.createGain();
      lfo.frequency.value = 5.1;
      lfoGain.gain.value = 9;
      lfo.connect(lfoGain);
      lfoGain.connect(osc1.detune);
      lfoGain.connect(osc2.detune);

      const formants = [[580, 3.2, 0.9], [1080, 4.0, 0.65], [2550, 5.0, 0.35]];
      formants.forEach(([f, q, g]) => {
        const bp = ctx.createBiquadFilter();
        bp.type = "bandpass"; bp.frequency.value = f; bp.Q.value = q;
        const fg = ctx.createGain(); fg.gain.value = g;
        osc1.connect(bp); osc2.connect(bp);
        bp.connect(fg); fg.connect(bus);
      });

      if (this.noiseBuffer) {
        const breath = ctx.createBufferSource();
        breath.buffer = this.noiseBuffer; breath.loop = true;
        const bf = ctx.createBiquadFilter();
        bf.type = "bandpass"; bf.frequency.value = 1800; bf.Q.value = 2.0;
        const bg = ctx.createGain(); bg.gain.value = 0.06;
        breath.connect(bf); bf.connect(bg); bg.connect(bus);
        breath.start(now);
        stopNodes.push(breath);
      }

      osc1.start(now); osc2.start(now); lfo.start(now);
      stopNodes.push(osc1, osc2, lfo);
    } else if (instId === "violin" || instId === "cello") {
      // Bowed Strings: detuned dual saw + delayed 5.6Hz vibrato + wooden body formant
      attackSec = instId === "cello" ? 0.09 : 0.075;
      releaseSec = 0.22;
      sustainLevel = peakGain * 0.72;
      const osc1 = ctx.createOscillator();
      const osc2 = ctx.createOscillator();
      osc1.type = "sawtooth"; osc1.frequency.setValueAtTime(freq, now); osc1.detune.setValueAtTime(-4, now);
      osc2.type = "sawtooth"; osc2.frequency.setValueAtTime(freq, now); osc2.detune.setValueAtTime(4, now);

      const lfo = ctx.createOscillator();
      const lfoGain = ctx.createGain();
      lfo.frequency.value = instId === "cello" ? 4.9 : 5.6;
      lfoGain.gain.setValueAtTime(0.001, now);
      lfoGain.gain.linearRampToValueAtTime(14, now + 0.32);
      lfo.connect(lfoGain);
      lfoGain.connect(osc1.detune);
      lfoGain.connect(osc2.detune);

      const lp = ctx.createBiquadFilter();
      lp.type = "lowpass";
      lp.frequency.setValueAtTime(instId === "cello" ? 1350 : 2850, now);
      lp.Q.value = 1.2;

      const body = ctx.createBiquadFilter();
      body.type = "peaking";
      body.frequency.value = instId === "cello" ? 260 : 520;
      body.Q.value = 2.0;
      body.gain.value = 4.2;

      osc1.connect(lp); osc2.connect(lp);
      lp.connect(body); body.connect(bus);
      osc1.start(now); osc2.start(now); lfo.start(now);
      stopNodes.push(osc1, osc2, lfo);
    } else {
      // Winds: flute, panflute, ocarina, horn, saxophone
      const isBrass = instId === "horn" || instId === "saxophone";
      attackSec = instId === "ocarina" ? 0.035 : isBrass ? 0.055 : 0.06;
      releaseSec = 0.16;
      sustainLevel = peakGain * (isBrass ? 0.72 : 0.88);

      const osc = ctx.createOscillator();
      osc.type = isBrass ? "sawtooth" : instId === "ocarina" ? "sine" : "triangle";
      osc.frequency.setValueAtTime(freq, now);

      const lfo = ctx.createOscillator();
      const lfoGain = ctx.createGain();
      lfo.frequency.value = instId === "saxophone" ? 5.4 : 5.0;
      lfoGain.gain.setValueAtTime(0.001, now);
      lfoGain.gain.linearRampToValueAtTime(isBrass ? 10 : 8, now + 0.28);
      lfo.connect(lfoGain);
      lfoGain.connect(osc.detune);

      const lp = ctx.createBiquadFilter();
      lp.type = "lowpass";
      if (isBrass) {
        lp.frequency.setValueAtTime(Math.max(500, freq * 1.4), now);
        lp.frequency.linearRampToValueAtTime(Math.min(3400, freq * (instId === "saxophone" ? 4.8 : 3.4)), now + 0.11);
        lp.Q.value = 1.3;
      } else {
        lp.frequency.setValueAtTime(Math.min(5200, freq * (instId === "ocarina" ? 2.4 : 4.0)), now);
      }

      if (instId === "saxophone") {
        const nasal = ctx.createBiquadFilter();
        nasal.type = "peaking"; nasal.frequency.value = 1150; nasal.Q.value = 2.4; nasal.gain.value = 5.0;
        osc.connect(lp); lp.connect(nasal); nasal.connect(bus);
      } else {
        osc.connect(lp); lp.connect(bus);
      }

      // Breath noise layer for flute & panflute
      if (this.noiseBuffer && (instId === "flute" || instId === "panflute")) {
        const breath = ctx.createBufferSource();
        breath.buffer = this.noiseBuffer; breath.loop = true;
        const bf = ctx.createBiquadFilter();
        bf.type = "bandpass";
        bf.frequency.value = Math.min(4200, freq * 2.2);
        bf.Q.value = 2.5;
        const bg = ctx.createGain();
        bg.gain.value = instId === "panflute" ? 0.16 : 0.08;
        breath.connect(bf); bf.connect(bg); bg.connect(bus);
        breath.start(now);
        stopNodes.push(breath);
      }

      osc.start(now); lfo.start(now);
      stopNodes.push(osc, lfo);
    }

    // Attack envelope
    bus.gain.setValueAtTime(0.0001, now);
    bus.gain.linearRampToValueAtTime(peakGain, now + attackSec);
    bus.gain.linearRampToValueAtTime(sustainLevel, now + attackSec + 0.08);

    let stopped = false;
    const stop = (releaseAt = ctx.currentTime) => {
      if (stopped) return;
      stopped = true;
      const t = Math.max(releaseAt, now + attackSec * 0.5);
      try {
        bus.gain.cancelScheduledValues(t);
        bus.gain.setValueAtTime(Math.max(0.0001, bus.gain.value || sustainLevel), t);
        bus.gain.exponentialRampToValueAtTime(0.0001, t + releaseSec);
      } catch { /* ignore */ }
      stopNodes.forEach((n) => {
        try { n.stop(t + releaseSec + 0.03); } catch { /* ignore */ }
      });
    };

    if (timedHoldSec !== null && timedHoldSec !== undefined) {
      stop(now + timedHoldSec);
      return null;
    }
    return { stop };
  }

  // 5. 8-Piece Prophecy Drum Kit (keys 0..7)
  _playDrumVoice(ctx, padIndex, now, peakGain) {
    const bus = ctx.createGain();
    bus.gain.setValueAtTime(1.0, now);
    this._connectOutput(ctx, bus, 0.45);
    const v = peakGain * 1.25;

    const pitchDrum = (startF, endF, dur, gainMul = 1.0) => {
      const osc = ctx.createOscillator();
      const g = ctx.createGain();
      osc.type = "sine";
      osc.frequency.setValueAtTime(startF, now);
      osc.frequency.exponentialRampToValueAtTime(endF, now + dur * 0.65);
      g.gain.setValueAtTime(v * gainMul, now);
      g.gain.exponentialRampToValueAtTime(0.0001, now + dur);
      osc.connect(g); g.connect(bus);
      osc.start(now); osc.stop(now + dur + 0.02);
    };

    const noiseBurst = (filterType, freq, q, dur, gainMul) => {
      if (!this.noiseBuffer) return;
      const src = ctx.createBufferSource();
      src.buffer = this.noiseBuffer;
      const flt = ctx.createBiquadFilter();
      flt.type = filterType; flt.frequency.value = freq; flt.Q.value = q;
      const g = ctx.createGain();
      g.gain.setValueAtTime(v * gainMul, now);
      g.gain.exponentialRampToValueAtTime(0.0001, now + dur);
      src.connect(flt); flt.connect(g); g.connect(bus);
      src.start(now); src.stop(now + dur + 0.02);
    };

    switch (padIndex) {
      case 0: // Kick
        pitchDrum(102, 42, 0.28, 1.15);
        noiseBurst("lowpass", 420, 1.0, 0.025, 0.35);
        break;
      case 1: // Low Tom
        pitchDrum(142, 82, 0.26, 1.0);
        break;
      case 2: // Mid Tom
        pitchDrum(196, 124, 0.22, 0.95);
        break;
      case 3: // Hand Slap
        pitchDrum(290, 185, 0.14, 0.8);
        noiseBurst("bandpass", 1250, 1.8, 0.075, 0.72);
        break;
      case 4: // Snare
        pitchDrum(188, 128, 0.13, 0.75);
        noiseBurst("bandpass", 1850, 1.1, 0.18, 0.85);
        break;
      case 5: // Wood Rim
        pitchDrum(840, 790, 0.06, 0.65);
        pitchDrum(1420, 1340, 0.045, 0.45);
        break;
      case 6: // Shaker
        noiseBurst("highpass", 4200, 1.2, 0.09, 0.55);
        break;
      case 7: // Prophecy Metallic Chime
      default:
        [[2150, 0.45, 0.42], [3480, 0.35, 0.34], [5190, 0.24, 0.25]].forEach(([f, a, d]) => {
          const osc = ctx.createOscillator();
          const g = ctx.createGain();
          osc.type = "sine"; osc.frequency.setValueAtTime(f, now);
          g.gain.setValueAtTime(v * a, now);
          g.gain.exponentialRampToValueAtTime(0.0001, now + d);
          osc.connect(g); g.connect(bus);
          osc.start(now); osc.stop(now + d + 0.02);
        });
        break;
    }
  }

  playMetronome(accent = false) {
    const ctx = this._ensureContext();
    if (!ctx) return;
    if (ctx.state === "suspended") ctx.resume().catch(() => {});
    const now = ctx.currentTime;
    const osc = ctx.createOscillator();
    const gain = ctx.createGain();
    osc.type = "triangle";
    osc.frequency.setValueAtTime(accent ? 1120 : 820, now);
    osc.frequency.exponentialRampToValueAtTime(accent ? 760 : 540, now + 0.035);
    gain.gain.setValueAtTime(0.0001, now);
    gain.gain.linearRampToValueAtTime(accent ? 0.24 : 0.16, now + 0.003);
    gain.gain.exponentialRampToValueAtTime(0.0001, now + 0.045);
    osc.connect(gain);
    gain.connect(this.dryGain || ctx.destination);
    osc.start(now);
    osc.stop(now + 0.055);
  }
}

export const defaultSynth = new SkyAudioSynth();
export const playKeys = (...args) => defaultSynth.playKeys(...args);
export const playMetronome = (...args) => defaultSynth.playMetronome(...args);
export const unlockAudio = () => defaultSynth.unlockAudio();
