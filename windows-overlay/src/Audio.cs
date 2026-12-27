using System;
using System.Collections.Generic;
using System.Runtime.InteropServices;
using System.Threading;

namespace SkyPractice
{
    public enum InstrumentKind
    {
        Off,
        Piano,
        Harp,
        Kalimba
    }

    public sealed class AudioEngine : IDisposable
    {
        const int SampleRate = 44100;
        const int BufferSamples = 1024;
        const int BufferCount = 4;
        const int MaxVoices = 24;
        const uint CallbackEvent = 0x00050000;
        const int WhdrDone = 0x00000001;
        const int WhdrPrepared = 0x00000002;
        static readonly int[] BaseMidi = new[] { 60, 62, 64, 65, 67, 69, 71, 72, 74, 76, 77, 79, 81, 83, 84 };

        [StructLayout(LayoutKind.Sequential)]
        struct WaveFormatEx
        {
            public ushort wFormatTag;
            public ushort nChannels;
            public uint nSamplesPerSec;
            public uint nAvgBytesPerSec;
            public ushort nBlockAlign;
            public ushort wBitsPerSample;
            public ushort cbSize;
        }

        [StructLayout(LayoutKind.Sequential)]
        struct WaveHdr
        {
            public IntPtr lpData;
            public uint dwBufferLength;
            public uint dwBytesRecorded;
            public IntPtr dwUser;
            public int dwFlags;
            public uint dwLoops;
            public IntPtr lpNext;
            public IntPtr reserved;
        }

        [DllImport("winmm.dll")] static extern uint waveOutGetNumDevs();
        [DllImport("winmm.dll")] static extern int waveOutOpen(out IntPtr hWaveOut, int uDeviceID, ref WaveFormatEx lpFormat, IntPtr dwCallback, IntPtr dwInstance, uint fdwOpen);
        [DllImport("winmm.dll")] static extern int waveOutPrepareHeader(IntPtr hWaveOut, IntPtr lpWaveOutHdr, int uSize);
        [DllImport("winmm.dll")] static extern int waveOutUnprepareHeader(IntPtr hWaveOut, IntPtr lpWaveOutHdr, int uSize);
        [DllImport("winmm.dll")] static extern int waveOutWrite(IntPtr hWaveOut, IntPtr lpWaveOutHdr, int uSize);
        [DllImport("winmm.dll")] static extern int waveOutReset(IntPtr hWaveOut);
        [DllImport("winmm.dll")] static extern int waveOutClose(IntPtr hWaveOut);

        sealed class ActiveVoice
        {
            public float[] Samples;
            public int Position;
            public float Gain;
        }

        readonly object gate = new object();
        readonly List<ActiveVoice> voices = new List<ActiveVoice>(MaxVoices);
        readonly bool silentOnly;
        float[][] noteBank = new float[15][];
        float[] clickLow;
        float[] clickHigh;

        InstrumentKind instrument = InstrumentKind.Piano;
        int transpose;
        bool bankDirty = true;

        IntPtr waveOut = IntPtr.Zero;
        AutoResetEvent bufferEvent;
        Thread mixThread;
        byte[][] pcmBuffers;
        GCHandle[] pcmPins;
        IntPtr[] headerPtrs;
        volatile bool running;
        volatile bool disposed;
        bool openAttempted;

        public bool Available { get; private set; }
        public InstrumentKind Instrument
        {
            get { return instrument; }
            set
            {
                lock (gate)
                {
                    if (instrument == value) return;
                    instrument = value;
                    bankDirty = true;
                }
            }
        }
        public int Transpose
        {
            get { return transpose; }
            set
            {
                int normalized = ((value % 12) + 12) % 12;
                lock (gate)
                {
                    if (transpose == normalized) return;
                    transpose = normalized;
                    bankDirty = true;
                }
            }
        }

        public AudioEngine(bool silentOnly = false)
        {
            this.silentOnly = silentOnly;
            clickLow = SynthesizeClick(784.0);
            clickHigh = SynthesizeClick(1174.66);
            RebuildBankIfNeeded();
        }

        public static InstrumentKind ParseInstrument(string name)
        {
            if (String.Equals(name, "Off", StringComparison.OrdinalIgnoreCase)) return InstrumentKind.Off;
            if (String.Equals(name, "Harp", StringComparison.OrdinalIgnoreCase)) return InstrumentKind.Harp;
            if (String.Equals(name, "Kalimba", StringComparison.OrdinalIgnoreCase)) return InstrumentKind.Kalimba;
            return InstrumentKind.Piano;
        }

        public static string TransposeLabel(int transpose)
        {
            string[] names = { "C", "C#", "D", "Eb", "E", "F", "F#", "G", "Ab", "A", "Bb", "B" };
            return names[((transpose % 12) + 12) % 12];
        }

        public void EnsureStarted()
        {
            if (disposed || silentOnly || openAttempted) return;
            openAttempted = true;
            try
            {
                if (waveOutGetNumDevs() == 0) { Available = false; return; }
                bufferEvent = new AutoResetEvent(false);
                var fmt = new WaveFormatEx
                {
                    wFormatTag = 1,
                    nChannels = 1,
                    nSamplesPerSec = SampleRate,
                    wBitsPerSample = 16,
                    nBlockAlign = 2,
                    nAvgBytesPerSec = SampleRate * 2,
                    cbSize = 0
                };
                IntPtr hEvent = bufferEvent.SafeWaitHandle.DangerousGetHandle();
                int res = waveOutOpen(out waveOut, -1, ref fmt, hEvent, IntPtr.Zero, CallbackEvent);
                if (res != 0 || waveOut == IntPtr.Zero)
                {
                    CleanupDevice();
                    Available = false;
                    return;
                }

                pcmBuffers = new byte[BufferCount][];
                pcmPins = new GCHandle[BufferCount];
                headerPtrs = new IntPtr[BufferCount];
                int hdrSize = Marshal.SizeOf(typeof(WaveHdr));
                for (int i = 0; i < BufferCount; i++)
                {
                    pcmBuffers[i] = new byte[BufferSamples * 2];
                    pcmPins[i] = GCHandle.Alloc(pcmBuffers[i], GCHandleType.Pinned);
                    headerPtrs[i] = Marshal.AllocHGlobal(hdrSize);
                    var hdr = new WaveHdr
                    {
                        lpData = pcmPins[i].AddrOfPinnedObject(),
                        dwBufferLength = (uint)pcmBuffers[i].Length,
                        dwFlags = 0
                    };
                    Marshal.StructureToPtr(hdr, headerPtrs[i], false);
                    if (waveOutPrepareHeader(waveOut, headerPtrs[i], hdrSize) != 0)
                    {
                        CleanupDevice();
                        Available = false;
                        return;
                    }
                    // Queue initial silent buffer so the stream stays hot and responsive
                    waveOutWrite(waveOut, headerPtrs[i], hdrSize);
                }

                Available = true;
                running = true;
                mixThread = new Thread(MixLoop)
                {
                    IsBackground = true,
                    Priority = ThreadPriority.AboveNormal,
                    Name = "SkyPractice.AudioMix"
                };
                mixThread.Start();
            }
            catch
            {
                CleanupDevice();
                Available = false;
            }
        }

        public void PlayKey(int key, float gain = 0.65f)
        {
            if (disposed || key < 0 || key > 14 || instrument == InstrumentKind.Off) return;
            EnsureStarted();
            lock (gate)
            {
                RebuildBankIfNeeded();
                float[] samples = noteBank[key];
                if (samples == null) return;
                AddVoiceLocked(samples, gain);
            }
        }

        public void PlayChord(int[] keys, float gain = 0.62f)
        {
            if (disposed || keys == null || keys.Length == 0 || instrument == InstrumentKind.Off) return;
            EnsureStarted();
            float perKeyGain = keys.Length <= 1 ? gain : (float)(gain / Math.Sqrt(keys.Length));
            lock (gate)
            {
                RebuildBankIfNeeded();
                for (int i = 0; i < keys.Length; i++)
                {
                    int k = keys[i];
                    if (k >= 0 && k < 15 && noteBank[k] != null)
                        AddVoiceLocked(noteBank[k], perKeyGain);
                }
            }
        }

        public void PlayClick(bool accent)
        {
            if (disposed || instrument == InstrumentKind.Off) return;
            EnsureStarted();
            lock (gate)
            {
                AddVoiceLocked(accent ? clickHigh : clickLow, accent ? 0.55f : 0.42f);
            }
        }

        public void StopAll()
        {
            lock (gate) { voices.Clear(); }
        }

        void AddVoiceLocked(float[] samples, float gain)
        {
            if (voices.Count >= MaxVoices) voices.RemoveAt(0);
            voices.Add(new ActiveVoice { Samples = samples, Position = 0, Gain = gain });
        }

        void RebuildBankIfNeeded()
        {
            if (!bankDirty) return;
            bankDirty = false;
            if (instrument == InstrumentKind.Off) return;
            for (int k = 0; k < 15; k++)
            {
                double midi = BaseMidi[k] + transpose;
                double freq = 440.0 * Math.Pow(2.0, (midi - 69.0) / 12.0);
                noteBank[k] = SynthesizeNote(freq, instrument);
            }
        }

        public float[] PeekWaveform(int key)
        {
            if (key < 0 || key > 14) return null;
            lock (gate)
            {
                RebuildBankIfNeeded();
                return noteBank[key];
            }
        }

        static float[] SynthesizeNote(double freq, InstrumentKind kind)
        {
            double durationSec = kind == InstrumentKind.Harp ? 1.55 : kind == InstrumentKind.Kalimba ? 0.95 : 1.35;
            int count = (int)(SampleRate * durationSec);
            float[] buf = new float[count];
            double twoPi = Math.PI * 2.0;

            for (int i = 0; i < count; i++)
            {
                double t = (double)i / SampleRate;
                double sample;
                if (kind == InstrumentKind.Harp)
                {
                    double env = (1.0 - Math.Exp(-t * 480.0)) * Math.Exp(-t * 2.55);
                    double s1 = Math.Sin(twoPi * freq * t);
                    double s2 = 0.34 * Math.Sin(twoPi * freq * 2.0 * t + 0.3) * Math.Exp(-t * 1.4);
                    double s3 = 0.14 * Math.Sin(twoPi * freq * 3.0 * t) * Math.Exp(-t * 2.8);
                    double s4 = 0.08 * Math.Sin(twoPi * freq * 4.0 * t) * Math.Exp(-t * 4.2);
                    double shimmer = 0.95 + 0.05 * Math.Sin(twoPi * 4.2 * t);
                    sample = (s1 + s2 + s3 + s4) * env * shimmer * 0.62;
                }
                else if (kind == InstrumentKind.Kalimba)
                {
                    double env = (1.0 - Math.Exp(-t * 950.0)) * Math.Exp(-t * 4.1);
                    double s1 = Math.Sin(twoPi * freq * t);
                    double s2 = 0.16 * Math.Sin(twoPi * freq * 2.0 * t) * Math.Exp(-t * 5.0);
                    double tine = 0.28 * Math.Sin(twoPi * freq * 2.92 * t) * Math.Exp(-t * 24.0);
                    double click = 0.10 * Math.Sin(twoPi * freq * 6.2 * t) * Math.Exp(-t * 65.0);
                    sample = (s1 + s2 + tine + click) * env * 0.72;
                }
                else
                {
                    // Warm Sky Piano (高音钢琴)
                    double env = (1.0 - Math.Exp(-t * 720.0)) * (0.78 * Math.Exp(-t * 2.8) + 0.22 * Math.Exp(-t * 9.0));
                    double s1 = 0.54 * Math.Sin(twoPi * freq * t) + 0.46 * Math.Sin(twoPi * (freq + 0.35) * t);
                    double s2 = 0.40 * Math.Sin(twoPi * freq * 2.0 * t) * Math.Exp(-t * 1.8);
                    double s3 = 0.18 * Math.Sin(twoPi * freq * 3.0 * t) * Math.Exp(-t * 3.4);
                    double s4 = 0.09 * Math.Sin(twoPi * freq * 4.0 * t) * Math.Exp(-t * 5.2);
                    double s5 = 0.04 * Math.Sin(twoPi * freq * 5.0 * t) * Math.Exp(-t * 7.5);
                    sample = (s1 + s2 + s3 + s4 + s5) * env * 0.62;
                }
                // Gentle fade-out at end to guarantee zero click
                if (i > count - 440)
                    sample *= (double)(count - i) / 440.0;
                buf[i] = (float)sample;
            }
            return buf;
        }

        static float[] SynthesizeClick(double freq)
        {
            int count = (int)(SampleRate * 0.065);
            float[] buf = new float[count];
            double twoPi = Math.PI * 2.0;
            for (int i = 0; i < count; i++)
            {
                double t = (double)i / SampleRate;
                double env = (1.0 - Math.Exp(-t * 1400.0)) * Math.Exp(-t * 68.0);
                double s = Math.Sin(twoPi * freq * t) + 0.35 * Math.Sin(twoPi * freq * 2.4 * t) * Math.Exp(-t * 95.0);
                buf[i] = (float)(s * env * 0.65);
            }
            return buf;
        }

        void MixLoop()
        {
            float[] mix = new float[BufferSamples];
            int hdrSize = Marshal.SizeOf(typeof(WaveHdr));
            while (running && !disposed)
            {
                if (bufferEvent != null) bufferEvent.WaitOne(35);
                if (!running || disposed) break;

                for (int b = 0; b < BufferCount; b++)
                {
                    if (!running || disposed) break;
                    var hdr = (WaveHdr)Marshal.PtrToStructure(headerPtrs[b], typeof(WaveHdr));
                    if ((hdr.dwFlags & WhdrDone) == 0) continue;

                    Array.Clear(mix, 0, BufferSamples);
                    lock (gate)
                    {
                        for (int v = voices.Count - 1; v >= 0; v--)
                        {
                            ActiveVoice voice = voices[v];
                            float[] src = voice.Samples;
                            int pos = voice.Position;
                            int avail = Math.Min(BufferSamples, src.Length - pos);
                            float g = voice.Gain;
                            for (int i = 0; i < avail; i++) mix[i] += src[pos + i] * g;
                            voice.Position = pos + avail;
                            if (voice.Position >= src.Length) voices.RemoveAt(v);
                        }
                    }

                    byte[] dst = pcmBuffers[b];
                    for (int i = 0; i < BufferSamples; i++)
                    {
                        double x = mix[i];
                        if (x > 0.85 || x < -0.85) x = Math.Tanh(x);
                        short pcm = (short)Math.Max(-32767, Math.Min(32767, (int)(x * 32767.0)));
                        dst[i * 2] = (byte)(pcm & 0xFF);
                        dst[i * 2 + 1] = (byte)((pcm >> 8) & 0xFF);
                    }
                    waveOutWrite(waveOut, headerPtrs[b], hdrSize);
                }
            }
        }

        void CleanupDevice()
        {
            running = false;
            try { if (bufferEvent != null) bufferEvent.Set(); } catch { }
            if (mixThread != null && mixThread.IsAlive)
            {
                try { mixThread.Join(350); } catch { }
                mixThread = null;
            }
            if (waveOut != IntPtr.Zero)
            {
                try { waveOutReset(waveOut); } catch { }
                int hdrSize = Marshal.SizeOf(typeof(WaveHdr));
                if (headerPtrs != null)
                {
                    for (int i = 0; i < headerPtrs.Length; i++)
                    {
                        if (headerPtrs[i] != IntPtr.Zero)
                        {
                            try
                            {
                                var hdr = (WaveHdr)Marshal.PtrToStructure(headerPtrs[i], typeof(WaveHdr));
                                if ((hdr.dwFlags & WhdrPrepared) != 0)
                                    waveOutUnprepareHeader(waveOut, headerPtrs[i], hdrSize);
                            }
                            catch { }
                            Marshal.FreeHGlobal(headerPtrs[i]);
                            headerPtrs[i] = IntPtr.Zero;
                        }
                    }
                }
                try { waveOutClose(waveOut); } catch { }
                waveOut = IntPtr.Zero;
            }
            if (pcmPins != null)
            {
                for (int i = 0; i < pcmPins.Length; i++)
                    if (pcmPins[i].IsAllocated) pcmPins[i].Free();
                pcmPins = null;
            }
            if (bufferEvent != null)
            {
                try { bufferEvent.Close(); } catch { }
                bufferEvent = null;
            }
            headerPtrs = null;
            pcmBuffers = null;
        }

        public void Dispose()
        {
            if (disposed) return;
            disposed = true;
            CleanupDevice();
        }
    }
}
