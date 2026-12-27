using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

namespace SkyPractice
{
    public enum DifficultyMode
    {
        Full,
        MelodyOnly,
        TwoHand
    }

    public enum PitchMode
    {
        Auto,
        SkyLow,
        StandardMid,
        Index15
    }

    public enum WaitHitResult
    {
        Ignored,
        WrongKey,
        ChordPartial,
        StepCompleted,
        SongCompleted
    }

    public sealed class Note
    {
        public int Time;
        public int Duration;
        public int[] Keys;
    }

    public sealed class Song
    {
        public string Id;
        public string Title;
        public string Author;
        public List<Note> Events;
        public bool Imported;
        public int Bpm;
        public int Duration { get { return Events.Max(n => n.Time + n.Duration) + 900; } }
        public bool Single { get { return Events.All(n => n.Keys.Length == 1); } }
        public override string ToString() { return Title; }
    }

    public sealed class TextParseResult
    {
        public Song Song;
        public string DetectedDialect;
        public PitchMode ResolvedPitchMode;
        public int Bpm;
        public int NoteCount;
    }

    public static class SpzCodec
    {
        public const byte FormatVersion = 0x01;
        public const int MaxHeaderStringBytes = 300;
        public const int MaxEvents = 30000;
        public const int MaxDecompressedBytes = 2 * 1024 * 1024;
        static readonly Regex CodeRegex = new Regex(@"SPZ1Z?:[A-Za-z0-9_-]{8,}", RegexOptions.Compiled);

        public static bool ContainsSpz(string raw)
        {
            return ExtractCode(raw) != null;
        }

        public static string ExtractCode(string raw)
        {
            if (String.IsNullOrWhiteSpace(raw)) return null;
            Match match = CodeRegex.Match(raw);
            if (match.Success) return match.Value;
            if (raw.IndexOf("%3A", StringComparison.OrdinalIgnoreCase) >= 0)
            {
                string decoded = raw.Replace("%3A", ":").Replace("%3a", ":");
                match = CodeRegex.Match(decoded);
                if (match.Success) return match.Value;
            }
            return null;
        }

        public static string Encode(Song song, int bpm = 0, bool compress = true)
        {
            if (song == null) throw new ArgumentNullException("song");
            if (song.Events == null || song.Events.Count < 1) throw new FormatException("SPZ1 曲谱至少需要 1 个音符");
            if (bpm < 0 || bpm > 999) throw new FormatException("SPZ1 BPM 超出范围 (0..999)");

            List<Note> events = Songs.NormalizeEvents(song.Events);
            if (events.Count < 1 || events.Count > MaxEvents)
                throw new FormatException("SPZ1 音符数量应为 1..30000");

            byte[] wire = EncodeWire(song.Title ?? "", song.Author ?? "", bpm, events);
            if (compress)
                return "SPZ1Z:" + ToBase64Url(DeflateRaw(wire));
            return "SPZ1:" + ToBase64Url(wire);
        }

        public static string EncodeCompact(Song song, int bpm = 0)
        {
            string compressed = Encode(song, bpm, true);
            string raw = Encode(song, bpm, false);
            return compressed.Length <= raw.Length ? compressed : raw;
        }

        public static Song Decode(string raw)
        {
            string code = ExtractCode(raw);
            if (code == null) throw new FormatException("未找到有效的 SPZ1 / SPZ1Z 分享码");

            bool compressed = code.StartsWith("SPZ1Z:", StringComparison.Ordinal);
            string payload = code.Substring(compressed ? 6 : 5);
            byte[] payloadBytes = FromBase64Url(payload);
            byte[] wire = compressed ? InflateRaw(payloadBytes) : payloadBytes;
            return DecodeWire(wire);
        }

        static byte[] EncodeWire(string title, string author, int bpm, List<Note> events)
        {
            byte[] titleBytes = TruncateUtf8(title.Trim(), MaxHeaderStringBytes);
            byte[] authorBytes = TruncateUtf8(author.Trim(), MaxHeaderStringBytes);
            using (var ms = new MemoryStream())
            {
                ms.WriteByte(FormatVersion);
                WriteVarInt(ms, (uint)titleBytes.Length);
                ms.Write(titleBytes, 0, titleBytes.Length);
                WriteVarInt(ms, (uint)authorBytes.Length);
                ms.Write(authorBytes, 0, authorBytes.Length);
                WriteVarInt(ms, (uint)bpm);
                WriteVarInt(ms, (uint)events.Count);

                int prevStart = 0;
                for (int i = 0; i < events.Count; i++)
                {
                    Note n = events[i];
                    if (n.Time < 0 || n.Time > 7200000) throw new FormatException("SPZ1 音符时间超出范围");
                    int delta = i == 0 ? n.Time : n.Time - prevStart;
                    if (delta < 0) throw new FormatException("SPZ1 音符时间未按顺序排列");
                    prevStart = n.Time;

                    int dur = Math.Max(1, Math.Min(60000, n.Duration));
                    ushort mask = 0;
                    for (int k = 0; k < n.Keys.Length; k++)
                    {
                        int key = n.Keys[k];
                        if (key < 0 || key > 14) throw new FormatException("SPZ1 键位超出 0..14 范围");
                        mask |= (ushort)(1 << key);
                    }
                    if (mask == 0 || (mask & 0x8000) != 0) throw new FormatException("SPZ1 键位掩码无效");

                    WriteVarInt(ms, (uint)delta);
                    WriteVarInt(ms, (uint)dur);
                    ms.WriteByte((byte)(mask & 0xFF));
                    ms.WriteByte((byte)((mask >> 8) & 0xFF));
                }
                return ms.ToArray();
            }
        }

        static Song DecodeWire(byte[] data)
        {
            if (data == null || data.Length < 6) throw new FormatException("SPZ1 二进制数据长度不足");
            int offset = 0;
            byte version = data[offset++];
            if (version != FormatVersion) throw new FormatException("不支持的 SPZ 版本：" + version);

            uint titleLen = ReadVarInt(data, ref offset);
            if (titleLen > MaxHeaderStringBytes || offset + (int)titleLen > data.Length)
                throw new FormatException("SPZ1 曲名长度超出限制");
            string title = Encoding.UTF8.GetString(data, offset, (int)titleLen).Trim();
            offset += (int)titleLen;

            uint authorLen = ReadVarInt(data, ref offset);
            if (authorLen > MaxHeaderStringBytes || offset + (int)authorLen > data.Length)
                throw new FormatException("SPZ1 作者长度超出限制");
            string author = Encoding.UTF8.GetString(data, offset, (int)authorLen).Trim();
            offset += (int)authorLen;

            uint bpm = ReadVarInt(data, ref offset);
            if (bpm > 999) throw new FormatException("SPZ1 BPM 超出范围");

            uint eventCount = ReadVarInt(data, ref offset);
            if (eventCount < 1 || eventCount > MaxEvents)
                throw new FormatException("SPZ1 音符数量超出范围 (1..30000)");

            var notes = new List<Note>((int)eventCount);
            long currentTime = 0;
            for (uint i = 0; i < eventCount; i++)
            {
                uint delta = ReadVarInt(data, ref offset);
                uint duration = ReadVarInt(data, ref offset);
                if (offset + 2 > data.Length) throw new FormatException("SPZ1 音符键位掩码截断");
                ushort mask = (ushort)(data[offset] | (data[offset + 1] << 8));
                offset += 2;

                currentTime += delta;
                if (currentTime > 7200000) throw new FormatException("SPZ1 曲谱时间超过 120 分钟");
                if (duration < 1 || duration > 60000) throw new FormatException("SPZ1 音符时长超出范围");
                if (mask == 0 || (mask & 0x8000) != 0) throw new FormatException("SPZ1 键位掩码无效");

                var keys = new List<int>(4);
                for (int k = 0; k < 15; k++)
                    if ((mask & (1 << k)) != 0) keys.Add(k);
                notes.Add(new Note { Time = (int)currentTime, Duration = (int)duration, Keys = keys.ToArray() });
            }
            if (offset != data.Length) throw new FormatException("SPZ1 末尾存在多余字节");

            List<Note> normalized = Songs.NormalizeEvents(notes);
            if (normalized.Max(n => n.Time + n.Duration) > 7200000)
                throw new FormatException("SPZ1 曲谱超过 120 分钟");

            if (title.Length == 0) title = "SPZ 分享谱";
            if (title.Length > 100) title = title.Substring(0, 100);
            if (author.Length == 0) author = "未注明";
            if (author.Length > 100) author = author.Substring(0, 100);

            return new Song
            {
                Id = Songs.ContentId(normalized),
                Title = title,
                Author = author,
                Events = normalized,
                Imported = true,
                Bpm = (int)bpm
            };
        }

        static byte[] TruncateUtf8(string value, int maxBytes)
        {
            byte[] bytes = Encoding.UTF8.GetBytes(value);
            if (bytes.Length <= maxBytes) return bytes;
            char[] chars = value.ToCharArray();
            int len = chars.Length;
            while (len > 0 && Encoding.UTF8.GetByteCount(chars, 0, len) > maxBytes) len--;
            return Encoding.UTF8.GetBytes(chars, 0, len);
        }

        static void WriteVarInt(Stream s, uint value)
        {
            while (value >= 0x80)
            {
                s.WriteByte((byte)((value & 0x7F) | 0x80));
                value >>= 7;
            }
            s.WriteByte((byte)value);
        }

        static uint ReadVarInt(byte[] data, ref int offset)
        {
            uint result = 0;
            int shift = 0;
            while (true)
            {
                if (offset >= data.Length) throw new FormatException("SPZ1 数据意外结束");
                byte b = data[offset++];
                if (shift > 28 || (shift == 28 && (b & 0xF0) != 0))
                    throw new FormatException("SPZ1 VarInt 溢出");
                result |= (uint)(b & 0x7F) << shift;
                if ((b & 0x80) == 0) return result;
                shift += 7;
            }
        }

        static byte[] DeflateRaw(byte[] input)
        {
            using (var ms = new MemoryStream())
            {
                using (var ds = new DeflateStream(ms, CompressionLevel.Optimal, true))
                    ds.Write(input, 0, input.Length);
                return ms.ToArray();
            }
        }

        static byte[] InflateRaw(byte[] input)
        {
            try
            {
                using (var src = new MemoryStream(input))
                using (var ds = new DeflateStream(src, CompressionMode.Decompress))
                using (var dst = new MemoryStream())
                {
                    byte[] buf = new byte[4096];
                    int read;
                    while ((read = ds.Read(buf, 0, buf.Length)) > 0)
                    {
                        if (dst.Length + read > MaxDecompressedBytes)
                            throw new FormatException("SPZ1Z 解压数据超过 2 MB 上限");
                        dst.Write(buf, 0, read);
                    }
                    return dst.ToArray();
                }
            }
            catch (FormatException) { throw; }
            catch (Exception ex) { throw new FormatException("SPZ1Z 解压失败：" + ex.Message); }
        }

        static string ToBase64Url(byte[] bytes)
        {
            return Convert.ToBase64String(bytes).Replace('+', '-').Replace('/', '_').TrimEnd('=');
        }

        static byte[] FromBase64Url(string text)
        {
            try
            {
                string s = text.Replace('-', '+').Replace('_', '/');
                int mod = s.Length % 4;
                if (mod == 1) throw new FormatException("SPZ1 Base64URL 长度无效");
                if (mod == 2) s += "==";
                else if (mod == 3) s += "=";
                return Convert.FromBase64String(s);
            }
            catch (FormatException) { throw; }
            catch (Exception ex) { throw new FormatException("SPZ1 Base64URL 解码失败：" + ex.Message); }
        }
    }

    public static class TextNotation
    {
        static readonly Regex GridInnerRegex = new Regex(@"[ABC][1-5]", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex SolfegeWordRegex = new Regex(@"(?<![A-Za-z])(sol|do|re|mi|fa|so|la|si|ti)(?![A-Za-z])", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex ChineseSolfegeRegex = new Regex(@"[哆多来瑞莱咪米发法嗦索梭拉啦西希席]", RegexOptions.Compiled);
        static readonly Regex HeaderTitleRegex = new Regex(@"^\s*(?:曲名|歌名|标题|title|name)\s*[:：=]\s*(.+)$", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex HeaderAuthorRegex = new Regex(@"^\s*(?:作者|制谱|制谱者|谱师|author|by)\s*[:：=]\s*(.+)$", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly Regex HeaderBpmRegex = new Regex(@"^\s*(?:bpm|速度|节拍)\s*[:：=]?\s*(\d{2,3})\b", RegexOptions.IgnoreCase | RegexOptions.Compiled);

        static readonly Dictionary<char, int> YuiopMap = new Dictionary<char, int>
        {
            {'Y', 0}, {'U', 1}, {'I', 2}, {'O', 3}, {'P', 4},
            {'H', 5}, {'J', 6}, {'K', 7}, {'L', 8}, {';', 9}, {'；', 9},
            {'N', 10}, {'M', 11}, {',', 12}, {'，', 12}, {'.', 13}, {'。', 13}, {'/', 14}
        };

        static readonly Dictionary<char, int> QwertMap = new Dictionary<char, int>
        {
            {'Q', 0}, {'W', 1}, {'E', 2}, {'R', 3}, {'T', 4},
            {'A', 5}, {'S', 6}, {'D', 7}, {'F', 8}, {'G', 9},
            {'Z', 10}, {'X', 11}, {'C', 12}, {'V', 13}, {'B', 14}
        };

        public static bool TryParse(string text, string fallbackTitle, PitchMode pitchMode, int bpm, out TextParseResult result)
        {
            try { result = Parse(text, fallbackTitle, pitchMode, bpm); return true; }
            catch { result = null; return false; }
        }

        public static TextParseResult Parse(string text, string fallbackTitle = "文字导入曲谱", PitchMode pitchMode = PitchMode.Auto, int bpm = 100)
        {
            if (String.IsNullOrWhiteSpace(text)) throw new FormatException("请输入曲谱内容");
            string title = String.IsNullOrWhiteSpace(fallbackTitle) ? "文字导入曲谱" : fallbackTitle.Trim();
            string author = "文字导入";
            int effectiveBpm = Math.Max(30, Math.Min(300, bpm > 0 ? bpm : 100));

            var bodyLines = new List<string>();
            string[] rawLines = text.Replace("\r\n", "\n").Replace('\r', '\n').Split('\n');
            foreach (string rawLine in rawLines)
            {
                string line = rawLine.Trim();
                if (line.Length == 0) { bodyLines.Add(""); continue; }
                if (line.StartsWith("//") || line.StartsWith("#")) continue;
                Match tm = HeaderTitleRegex.Match(line);
                if (tm.Success) { title = tm.Groups[1].Value.Trim(); continue; }
                Match am = HeaderAuthorRegex.Match(line);
                if (am.Success) { author = am.Groups[1].Value.Trim(); continue; }
                Match bm = HeaderBpmRegex.Match(line);
                if (bm.Success && line.Length < 24)
                {
                    int parsedBpm;
                    if (Int32.TryParse(bm.Groups[1].Value, out parsedBpm))
                        effectiveBpm = Math.Max(30, Math.Min(300, parsedBpm));
                    continue;
                }
                bodyLines.Add(line);
            }

            string body = String.Join("\n", bodyLines);
            int stepMs = Math.Max(100, Math.Min(700, (int)Math.Round(60000.0 / effectiveBpm / 2.0)));

            string dialect;
            PitchMode resolvedPitch = pitchMode;
            List<Note> notes;

            int gridHits = GridInnerRegex.Matches(body).Count;
            int solfegeWordHits = SolfegeWordRegex.Matches(body).Count;
            int chineseSolfegeHits = ChineseSolfegeRegex.Matches(body).Count;
            int digitHits = CountDigits(body);

            if (solfegeWordHits >= 2 || chineseSolfegeHits >= 2 || (digitHits == 0 && (solfegeWordHits > 0 || chineseSolfegeHits > 0)))
            {
                dialect = chineseSolfegeHits > solfegeWordHits ? "中文唱名 (哆来咪)" : "英文唱名 (Do-Re-Mi)";
                string converted = ConvertSolfegeToNumbered(body);
                resolvedPitch = ResolveNumberedPitch(converted, pitchMode);
                notes = ParseNumbered(converted, resolvedPitch, stepMs);
            }
            else if (gridHits >= 2 || (gridHits > 0 && digitHits <= gridHits))
            {
                dialect = "光遇坐标 (A1-C5)";
                resolvedPitch = PitchMode.Index15;
                notes = ParseGrid(body, stepMs);
            }
            else if (digitHits == 0 && CountKeyboardDialect(body, QwertMap) + CountKeyboardDialect(body, YuiopMap) > 0)
            {
                int qHits = CountKeyboardLettersOnly(body, QwertMap);
                int yHits = CountKeyboardLettersOnly(body, YuiopMap);
                if (qHits > yHits)
                {
                    dialect = "PC键位 (QWERT)";
                    resolvedPitch = PitchMode.Index15;
                    notes = ParseKeyboard(body, QwertMap, stepMs);
                }
                else
                {
                    dialect = "PC键位 (YUIOP)";
                    resolvedPitch = PitchMode.Index15;
                    notes = ParseKeyboard(body, YuiopMap, stepMs);
                }
            }
            else
            {
                resolvedPitch = ResolveNumberedPitch(body, pitchMode);
                dialect = resolvedPitch == PitchMode.Index15 ? "15键数字 (1-15)" : "数字简谱 (1-7)";
                notes = ParseNumbered(body, resolvedPitch, stepMs);
            }

            if (notes.Count == 0) throw new FormatException("未识别到可演奏的音符，请检查曲谱格式");
            if (notes.Count > SpzCodec.MaxEvents) throw new FormatException("音符数量超过 30,000 上限");

            List<Note> normalized = Songs.NormalizeEvents(notes);
            if (normalized.Max(n => n.Time + n.Duration) > 7200000)
                throw new FormatException("曲谱时长超过 120 分钟上限");

            if (title.Length == 0) title = "文字导入曲谱";
            if (title.Length > 100) title = title.Substring(0, 100);
            if (author.Length == 0) author = "文字导入";
            if (author.Length > 100) author = author.Substring(0, 100);

            var song = new Song
            {
                Id = Songs.ContentId(normalized),
                Title = title,
                Author = author,
                Events = normalized,
                Imported = true,
                Bpm = effectiveBpm
            };

            return new TextParseResult
            {
                Song = song,
                DetectedDialect = dialect,
                ResolvedPitchMode = resolvedPitch,
                Bpm = effectiveBpm,
                NoteCount = normalized.Count
            };
        }

        static int CountDigits(string text)
        {
            int c = 0;
            for (int i = 0; i < text.Length; i++)
            {
                char ch = text[i];
                if ((ch >= '1' && ch <= '9') || (ch >= '\u2460' && ch <= '\u246E')) c++;
            }
            return c;
        }

        static int CountKeyboardDialect(string text, Dictionary<char, int> map)
        {
            int c = 0;
            for (int i = 0; i < text.Length; i++)
                if (map.ContainsKey(Char.ToUpperInvariant(text[i]))) c++;
            return c;
        }

        static int CountKeyboardLettersOnly(string text, Dictionary<char, int> map)
        {
            int c = 0;
            for (int i = 0; i < text.Length; i++)
            {
                char ch = Char.ToUpperInvariant(text[i]);
                if (ch >= 'A' && ch <= 'Z' && map.ContainsKey(ch)) c++;
            }
            return c;
        }

        static string ConvertSolfegeToNumbered(string body)
        {
            string s = body;
            s = s.Replace("高音", "+").Replace("高", "+").Replace("低音", "-").Replace("低", "-");
            s = Regex.Replace(s, @"[哆多]", "1");
            s = Regex.Replace(s, @"[来瑞莱]", "2");
            s = Regex.Replace(s, @"[咪米]", "3");
            s = Regex.Replace(s, @"[发法]", "4");
            s = Regex.Replace(s, @"[嗦索梭]", "5");
            s = Regex.Replace(s, @"[拉啦]", "6");
            s = Regex.Replace(s, @"[西希席]", "7");
            s = Regex.Replace(s, @"(?<![A-Za-z])sol(?![A-Za-z])", "5", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])do(?![A-Za-z])", "1", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])re(?![A-Za-z])", "2", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])mi(?![A-Za-z])", "3", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])fa(?![A-Za-z])", "4", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])so(?![A-Za-z])", "5", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])la(?![A-Za-z])", "6", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])si(?![A-Za-z])", "7", RegexOptions.IgnoreCase);
            s = Regex.Replace(s, @"(?<![A-Za-z])ti(?![A-Za-z])", "7", RegexOptions.IgnoreCase);
            return s;
        }

        static PitchMode ResolveNumberedPitch(string body, PitchMode requested)
        {
            if (requested != PitchMode.Auto) return requested;

            // Detect circled 8..15
            for (int i = 0; i < body.Length; i++)
                if (body[i] >= '\u2467' && body[i] <= '\u246E') return PitchMode.Index15;

            // Detect standalone numbers 8..15 outside packed chord brackets
            string strippedBrackets = Regex.Replace(body, @"[\(\[\{（【][^\)\]\}\]）】]*[\)\]\}\]）】]", " ");
            bool hasOctaveMarkers = Regex.IsMatch(body, @"[+''·•↑↓①②③④⑤⑥⑦]");
            bool hasLowMarkers = Regex.IsMatch(body, @"(?:^|[\s\(\[\{（【|])[-.↓][1-7]|[1-7][-.↓](?=$|[\s\)\]\}\]）】|,，])");

            MatchCollection nums = Regex.Matches(strippedBrackets, @"(?<![0-9])(\d{1,2})(?![0-9])");
            int highIndexCount = 0;
            foreach (Match m in nums)
            {
                int val;
                if (Int32.TryParse(m.Groups[1].Value, out val) && val >= 8 && val <= 15)
                    highIndexCount++;
            }
            if (highIndexCount > 0 && !hasOctaveMarkers) return PitchMode.Index15;
            if (hasLowMarkers) return PitchMode.StandardMid;
            return PitchMode.SkyLow;
        }

        static bool IsOpenGroup(char ch) { return ch == '(' || ch == '[' || ch == '{' || ch == '（' || ch == '【'; }
        static bool IsCloseGroup(char ch) { return ch == ')' || ch == ']' || ch == '}' || ch == '）' || ch == '】'; }

        static List<Note> ParseGrid(string body, int stepMs)
        {
            var notes = new List<Note>();
            int time = 0;
            int dur = Math.Max(80, (int)(stepMs * 0.78));
            int i = 0;
            while (i < body.Length)
            {
                char ch = body[i];
                if (IsOpenGroup(ch))
                {
                    int end = FindGroupEnd(body, i + 1);
                    string inside = body.Substring(i + 1, end - i - 1);
                    var keys = new List<int>();
                    foreach (Match m in GridInnerRegex.Matches(inside))
                    {
                        int k = GridTokenToKey(m.Value);
                        if (k >= 0) keys.Add(k);
                    }
                    if (keys.Count > 0)
                    {
                        notes.Add(new Note { Time = time, Duration = dur, Keys = keys.Distinct().OrderBy(k => k).ToArray() });
                        time += stepMs;
                    }
                    i = Math.Min(body.Length, end + 1);
                }
                else if ((ch == 'A' || ch == 'B' || ch == 'C' || ch == 'a' || ch == 'b' || ch == 'c') &&
                    i + 1 < body.Length && body[i + 1] >= '1' && body[i + 1] <= '5')
                {
                    int k = GridTokenToKey(body.Substring(i, 2));
                    notes.Add(new Note { Time = time, Duration = dur, Keys = new[] { k } });
                    time += stepMs;
                    i += 2;
                }
                else if (ch == '0' || ch == '-')
                {
                    if (ch == '-' && notes.Count > 0) notes[notes.Count - 1].Duration = Math.Min(60000, notes[notes.Count - 1].Duration + stepMs);
                    time += stepMs;
                    i++;
                }
                else if (ch == '_')
                {
                    time += stepMs / 2;
                    i++;
                }
                else if (ch == '|' || ch == '/')
                {
                    time += stepMs / 2;
                    i++;
                }
                else i++;
            }
            return notes;
        }

        static int GridTokenToKey(string tok)
        {
            if (tok.Length != 2) return -1;
            int row = Char.ToUpperInvariant(tok[0]) - 'A';
            int col = tok[1] - '1';
            if (row < 0 || row > 2 || col < 0 || col > 4) return -1;
            return row * 5 + col;
        }

        static List<Note> ParseKeyboard(string body, Dictionary<char, int> map, int stepMs)
        {
            var notes = new List<Note>();
            int time = 0;
            int dur = Math.Max(80, (int)(stepMs * 0.78));
            int i = 0;
            while (i < body.Length)
            {
                char ch = body[i];
                if (IsOpenGroup(ch))
                {
                    int end = FindGroupEnd(body, i + 1);
                    string inside = body.Substring(i + 1, end - i - 1);
                    var keys = new List<int>();
                    for (int j = 0; j < inside.Length; j++)
                    {
                        int k;
                        if (map.TryGetValue(Char.ToUpperInvariant(inside[j]), out k)) keys.Add(k);
                    }
                    if (keys.Count > 0)
                    {
                        notes.Add(new Note { Time = time, Duration = dur, Keys = keys.Distinct().OrderBy(k => k).ToArray() });
                        time += stepMs;
                    }
                    i = Math.Min(body.Length, end + 1);
                }
                else
                {
                    int k;
                    if (map.TryGetValue(Char.ToUpperInvariant(ch), out k))
                    {
                        notes.Add(new Note { Time = time, Duration = dur, Keys = new[] { k } });
                        time += stepMs;
                    }
                    else if (ch == '0' || ch == '-')
                    {
                        if (ch == '-' && notes.Count > 0) notes[notes.Count - 1].Duration = Math.Min(60000, notes[notes.Count - 1].Duration + stepMs);
                        time += stepMs;
                    }
                    else if (ch == '_' || ch == '|')
                    {
                        time += stepMs / 2;
                    }
                    i++;
                }
            }
            return notes;
        }

        static List<Note> ParseNumbered(string body, PitchMode mode, int stepMs)
        {
            var notes = new List<Note>();
            int time = 0;
            int dur = Math.Max(80, (int)(stepMs * 0.78));
            int i = 0;
            while (i < body.Length)
            {
                char ch = body[i];
                if (IsOpenGroup(ch))
                {
                    int end = FindGroupEnd(body, i + 1);
                    string inside = body.Substring(i + 1, end - i - 1);
                    List<int> keys = ParseNumberedChunk(inside, mode, true);
                    if (keys.Count > 0)
                    {
                        notes.Add(new Note { Time = time, Duration = dur, Keys = keys.Distinct().OrderBy(k => k).ToArray() });
                        time += stepMs;
                    }
                    i = Math.Min(body.Length, end + 1);
                    continue;
                }
                if (ch == '0')
                {
                    time += stepMs;
                    i++;
                    continue;
                }
                if (ch == '_')
                {
                    time += stepMs / 2;
                    i++;
                    continue;
                }
                if (ch == '|' || ch == '/')
                {
                    time += stepMs / 2;
                    i++;
                    continue;
                }
                // Standalone sustain dash(es)
                if (ch == '-')
                {
                    bool followedByDigit = i + 1 < body.Length && body[i + 1] >= '1' && body[i + 1] <= '7';
                    bool prevIsDelimiter = i == 0 || Char.IsWhiteSpace(body[i - 1]) || body[i - 1] == '|' || IsOpenGroup(body[i - 1]);
                    if (followedByDigit && prevIsDelimiter && mode != PitchMode.Index15)
                    {
                        // prefix low octave marker, fall through to note parsing
                    }
                    else
                    {
                        if (notes.Count > 0)
                            notes[notes.Count - 1].Duration = Math.Min(60000, notes[notes.Count - 1].Duration + stepMs);
                        time += stepMs;
                        i++;
                        continue;
                    }
                }

                int nextIdx;
                int key = ReadSingleNumberedNote(body, i, mode, false, out nextIdx);
                if (key >= 0)
                {
                    notes.Add(new Note { Time = time, Duration = dur, Keys = new[] { key } });
                    time += stepMs;
                    i = nextIdx;
                }
                else
                {
                    i++;
                }
            }
            return notes;
        }

        static List<int> ParseNumberedChunk(string chunk, PitchMode mode, bool insideChord)
        {
            var keys = new List<int>();
            int i = 0;
            while (i < chunk.Length)
            {
                int nextIdx;
                int key = ReadSingleNumberedNote(chunk, i, mode, insideChord, out nextIdx);
                if (key >= 0)
                {
                    keys.Add(key);
                    i = nextIdx;
                }
                else i++;
            }
            return keys;
        }

        static bool IsHighMarker(char ch)
        {
            return ch == '+' || ch == '\'' || ch == '’' || ch == '·' || ch == '•' || ch == '↑' || ch == '^' || ch == '°' || ch == '*';
        }

        static bool IsLowMarker(char ch)
        {
            return ch == '-' || ch == '.' || ch == '↓';
        }

        static int ReadSingleNumberedNote(string text, int index, PitchMode mode, bool insideChord, out int nextIndex)
        {
            nextIndex = index + 1;
            int i = index;

            // Circled numbers ①..⑮
            char first = text[i];
            if (first >= '\u2460' && first <= '\u2466')
            {
                int digit = first - '\u2460' + 1;
                nextIndex = i + 1;
                return MapSolfegeKey(digit, 1, mode);
            }
            if (first >= '\u2467' && first <= '\u246E')
            {
                nextIndex = i + 1;
                return (first - '\u2460'); // 7..14
            }
            if (first >= '\u2081' && first <= '\u2087')
            {
                int digit = first - '\u2081' + 1;
                nextIndex = i + 1;
                return MapSolfegeKey(digit, -1, mode);
            }

            // Prefix octave markers
            int octaveShift = 0;
            int start = i;
            if (mode != PitchMode.Index15)
            {
                while (i < text.Length && (IsHighMarker(text[i]) || IsLowMarker(text[i])))
                {
                    if (IsHighMarker(text[i])) octaveShift++;
                    else if (IsLowMarker(text[i])) octaveShift--;
                    i++;
                }
                if (i >= text.Length || !(text[i] >= '1' && text[i] <= '7'))
                {
                    nextIndex = start + 1;
                    return -1;
                }
            }

            if (mode == PitchMode.Index15)
            {
                if (i >= text.Length || text[i] < '0' || text[i] > '9') return -1;
                // Read 1 or 2 digits (1..15)
                if (text[i] == '1' && i + 1 < text.Length && text[i + 1] >= '0' && text[i + 1] <= '5')
                {
                    int val = (text[i] - '0') * 10 + (text[i + 1] - '0');
                    nextIndex = i + 2;
                    return val - 1;
                }
                if (text[i] >= '1' && text[i] <= '9')
                {
                    int val = text[i] - '0';
                    nextIndex = i + 1;
                    return val - 1;
                }
                return -1;
            }

            if (text[i] < '1' || text[i] > '7') return -1;
            int noteDigit = text[i] - '0';
            i++;

            // Suffix octave markers (only consume '-' if NOT followed directly by another digit when outside chord, and not '--')
            int suffixShift = 0;
            while (i < text.Length)
            {
                char c = text[i];
                if (IsHighMarker(c))
                {
                    suffixShift++;
                    i++;
                }
                else if (c == '.' || c == '↓')
                {
                    suffixShift--;
                    i++;
                }
                else if (c == '-')
                {
                    bool nextIsDash = i + 1 < text.Length && text[i + 1] == '-';
                    bool nextIsDigit = i + 1 < text.Length && text[i + 1] >= '1' && text[i + 1] <= '7';
                    if (!nextIsDash && (!nextIsDigit || insideChord))
                    {
                        suffixShift--;
                        i++;
                    }
                    else break;
                }
                else break;
            }

            nextIndex = i;
            return MapSolfegeKey(noteDigit, octaveShift + suffixShift, mode);
        }

        static int MapSolfegeKey(int digit1To7, int octaveShift, PitchMode mode)
        {
            int degree = digit1To7 - 1; // 0..6
            int baseOctave = mode == PitchMode.StandardMid ? 1 : 0;
            int totalOctave = baseOctave + octaveShift;
            int key = degree + totalOctave * 7;
            while (key < 0) key += 7;
            while (key > 14) key -= 7;
            return key;
        }

        static int FindGroupEnd(string text, int start)
        {
            for (int i = start; i < text.Length; i++)
                if (IsCloseGroup(text[i])) return i;
            return text.Length;
        }
    }

    public static class Songs
    {
        public const int MaxFileBytes = 2 * 1024 * 1024;
        public const int MaxLibraryNotes = 100000;
        static readonly Regex SkyStudioKeyRegex = new Regex(@"^(?:[0-9])?Key([0-9]{1,2})$", RegexOptions.IgnoreCase | RegexOptions.Compiled);
        static readonly string[] SolfegeNames = new[]
        {
            "1", "2", "3", "4", "5", "6", "7",
            "1•", "2•", "3•", "4•", "5•", "6•", "7•",
            "1••"
        };

        public static string SolfegeLabel(int key)
        {
            return key >= 0 && key < 15 ? SolfegeNames[key] : "?";
        }

        public static JavaScriptSerializer Json()
        {
            return new JavaScriptSerializer { MaxJsonLength = 8 * 1024 * 1024, RecursionLimit = 64 };
        }
        static IDictionary<string, object> Object(object value)
        {
            var obj = value as IDictionary<string, object>;
            if (obj == null) throw new FormatException("曲谱对象格式错误");
            return obj;
        }
        static object Value(IDictionary<string, object> obj, string key)
        {
            object value;
            return obj.TryGetValue(key, out value) ? value : null;
        }
        static string Text(IDictionary<string, object> obj, string key, string fallback)
        {
            var value = Value(obj, key) as string;
            return String.IsNullOrWhiteSpace(value) ? fallback : value.Trim();
        }
        static object[] ArrayOf(object value)
        {
            var array = value as object[];
            if (array != null) return array;
            var list = value as ArrayList;
            if (list != null) return list.ToArray();
            throw new FormatException("曲谱数组格式错误");
        }
        static int Integer(object value, int min, int max, string label)
        {
            if (!(value is int || value is long || value is decimal || value is double))
                throw new FormatException(label + "必须是整数");
            double number = Convert.ToDouble(value, CultureInfo.InvariantCulture);
            if (Double.IsNaN(number) || Double.IsInfinity(number) || number != Math.Truncate(number) || number < min || number > max)
                throw new FormatException(label + "超出范围");
            return (int)number;
        }
        public static string ReadTextFile(string path)
        {
            byte[] bytes = File.ReadAllBytes(path);
            return DecodeTextBytes(bytes);
        }
        public static string DecodeTextBytes(byte[] bytes)
        {
            if (bytes == null || bytes.Length == 0) return "";
            if (bytes.Length >= 2 && bytes[0] == 0xFF && bytes[1] == 0xFE)
                return Encoding.Unicode.GetString(bytes, 2, bytes.Length - 2);
            if (bytes.Length >= 2 && bytes[0] == 0xFE && bytes[1] == 0xFF)
                return Encoding.BigEndianUnicode.GetString(bytes, 2, bytes.Length - 2);
            if (bytes.Length >= 3 && bytes[0] == 0xEF && bytes[1] == 0xBB && bytes[2] == 0xBF)
                return Encoding.UTF8.GetString(bytes, 3, bytes.Length - 3);
            // Heuristic for BOM-less UTF-16LE / UTF-16BE
            if (bytes.Length >= 4 && bytes.Length % 2 == 0)
            {
                int sample = Math.Min(bytes.Length, 128);
                int evenZeros = 0, oddZeros = 0;
                for (int i = 0; i < sample; i += 2)
                {
                    if (bytes[i] == 0) evenZeros++;
                    if (bytes[i + 1] == 0) oddZeros++;
                }
                int pairs = sample / 2;
                if (oddZeros >= pairs / 2 && evenZeros < pairs / 4)
                    return Encoding.Unicode.GetString(bytes);
                if (evenZeros >= pairs / 2 && oddZeros < pairs / 4)
                    return Encoding.BigEndianUnicode.GetString(bytes);
            }
            try { return new UTF8Encoding(false, true).GetString(bytes); }
            catch (DecoderFallbackException)
            {
                try { return Encoding.GetEncoding(936).GetString(bytes); }
                catch { return Encoding.Default.GetString(bytes); }
            }
        }
        public static List<Note> NormalizeEvents(IEnumerable<Note> notes)
        {
            return notes.GroupBy(n => n.Time).OrderBy(g => g.Key).Select(g => new Note
            {
                Time = g.Key,
                Duration = g.Max(n => n.Duration),
                Keys = g.SelectMany(n => n.Keys).Distinct().OrderBy(k => k).ToArray()
            }).ToList();
        }
        public static List<Song> BuiltIn()
        {
            using (var stream = Assembly.GetExecutingAssembly().GetManifestResourceStream("SkyPractice.songs.json"))
            using (var reader = new StreamReader(stream, Encoding.UTF8))
                return Parse(reader.ReadToEnd(), "内置曲谱", true);
        }
        public static List<Song> ParseAny(string text, string fallback, PitchMode pitchMode = PitchMode.Auto, int bpm = 100)
        {
            if (String.IsNullOrWhiteSpace(text)) throw new FormatException("曲谱内容为空");
            string trimmed = text.Trim().TrimStart('\uFEFF');
            if (SpzCodec.ContainsSpz(trimmed))
                return new List<Song> { SpzCodec.Decode(trimmed) };
            if (trimmed.StartsWith("{") || trimmed.StartsWith("["))
                return Parse(trimmed, fallback, false, false);
            return new List<Song> { TextNotation.Parse(trimmed, fallback, pitchMode, bpm).Song };
        }
        public static List<Song> Parse(string text, string fallback, bool builtIn = false, bool allowEmpty = false)
        {
            object root;
            string source = text.Trim().TrimStart('\uFEFF');
            try { root = Json().DeserializeObject(source); }
            catch (Exception ex) { throw new FormatException("JSON 无法读取：" + ex.Message); }
            var obj = root as IDictionary<string, object>;
            object[] sheets;
            if (obj == null) sheets = ArrayOf(root);
            else
            {
                string format = Text(obj, "format", "");
                if (format == "skypractice-song" || format == "skypractice-pack")
                {
                    if (Integer(Value(obj, "version"), 1, 1, "格式版本") != 1)
                        throw new FormatException("不支持此格式版本");
                }
                else if (format.Length != 0) throw new FormatException("不支持的曲谱格式：" + format);
                if (format == "skypractice-song") sheets = new[] { Value(obj, "song") };
                else if (Value(obj, "songs") != null) sheets = ArrayOf(Value(obj, "songs"));
                else sheets = new object[] { obj };
            }
            if ((!allowEmpty && sheets.Length < 1) || sheets.Length > 500) throw new FormatException("单文件应包含 1–500 首曲谱");
            var songs = new List<Song>();
            foreach (object sheet in sheets)
            {
                var data = Object(sheet);
                if (System.Object.Equals(Value(data, "isEncrypted"), true)) throw new FormatException("暂不支持加密曲谱");
                if (Value(data, "tracks") != null && Value(data, "songNotes") == null)
                    throw new FormatException("此文件的 tracks 是加密数据，暂不支持；请从制谱软件导出未加密的 SkyStudio JSON/TXT");
                string title = Text(data, "title", Text(data, "name", fallback));
                string author = Text(data, "author", Text(data, "transcribedBy", "未注明"));
                if (title.Length < 1 || title.Length > 100 || author.Length > 100)
                    throw new FormatException("曲名和作者应不超过 100 字");
                if (Value(data, "keyCount") != null) Integer(Value(data, "keyCount"), 15, 15, "键位数量");
                if (Value(data, "timing") != null && Text(data, "timing", "") != "milliseconds")
                    throw new FormatException("只支持毫秒时间单位");
                bool legacy = Value(data, "songNotes") != null;
                var raw = ArrayOf(Value(data, legacy ? "songNotes" : "events"));
                if (raw.Length < 1 || raw.Length > 30000) throw new FormatException(title + "：音符数量应为 1–30,000");
                var notes = new List<Note>();
                for (int i = 0; i < raw.Length; i++)
                {
                    int time, duration;
                    int[] keys;
                    string label = title + "，第 " + (i + 1) + " 个音符：";
                    if (legacy)
                    {
                        var note = Object(raw[i]);
                        time = Integer(Value(note, "time"), 0, 7200000, label + "时间");
                        var match = SkyStudioKeyRegex.Match(Text(note, "key", ""));
                        if (!match.Success) throw new FormatException(label + "键位格式错误");
                        int key = Int32.Parse(match.Groups[1].Value, CultureInfo.InvariantCulture);
                        if (key > 14) throw new FormatException(label + "超出 15 键范围");
                        keys = new[] { key };
                        duration = 260;
                    }
                    else
                    {
                        var row = ArrayOf(raw[i]);
                        if (row.Length < 3) throw new FormatException(label + "缺少键位");
                        time = Integer(row[0], 0, 7200000, label + "时间");
                        duration = Integer(row[1], 1, 60000, label + "时长");
                        keys = row.Skip(2).Select(k => Integer(k, 0, 14, label + "键位")).Distinct().OrderBy(k => k).ToArray();
                    }
                    notes.Add(new Note { Time = time, Duration = duration, Keys = keys });
                }
                notes = NormalizeEvents(notes);
                if (legacy)
                    for (int i = 0; i < notes.Count; i++)
                    {
                        int next = i + 1 < notes.Count ? notes[i + 1].Time : notes[i].Time + 300;
                        notes[i].Duration = Math.Max(80, Math.Min(500, (int)((next - notes[i].Time) * 0.72)));
                    }
                if (notes.Max(n => n.Time + n.Duration) > 7200000) throw new FormatException(title + "：曲谱超过 120 分钟");
                songs.Add(new Song
                {
                    Id = builtIn ? Text(data, "id", ContentId(notes)) : ContentId(notes),
                    Title = title,
                    Author = author,
                    Events = notes,
                    Imported = !builtIn
                });
            }
            return songs;
        }
        public static List<Note> Simplify(List<Note> events, DifficultyMode mode)
        {
            if (events == null) return new List<Note>();
            if (mode == DifficultyMode.Full)
                return events.Select(n => new Note { Time = n.Time, Duration = n.Duration, Keys = (int[])n.Keys.Clone() }).ToList();

            var result = new List<Note>(events.Count);
            foreach (Note n in events)
            {
                if (n.Keys == null || n.Keys.Length == 0) continue;
                int[] keys;
                if (mode == DifficultyMode.MelodyOnly)
                {
                    keys = new[] { n.Keys[n.Keys.Length - 1] };
                }
                else
                {
                    if (n.Keys.Length <= 2) keys = (int[])n.Keys.Clone();
                    else keys = new[] { n.Keys[0], n.Keys[n.Keys.Length - 1] };
                }
                result.Add(new Note { Time = n.Time, Duration = n.Duration, Keys = keys });
            }
            return result;
        }
        public static int DifficultyStars(Song song)
        {
            if (song == null || song.Events == null || song.Events.Count == 0) return 1;
            double durSec = Math.Max(1.0, song.Duration / 1000.0);
            double nps = song.Events.Count / durSec;
            double chordRatio = (double)song.Events.Count(e => e.Keys.Length >= 2) / song.Events.Count;
            double bigChordRatio = (double)song.Events.Count(e => e.Keys.Length >= 3) / song.Events.Count;
            double score = nps * 0.85 + chordRatio * 2.2 + bigChordRatio * 1.5;
            if (score < 1.35) return 1;
            if (score < 2.35) return 2;
            if (score < 3.55) return 3;
            if (score < 4.95) return 4;
            return 5;
        }
        public static string StarsText(int stars)
        {
            int clamped = Math.Max(1, Math.Min(5, stars));
            return new string('★', clamped) + new string('☆', 5 - clamped);
        }
        public static string ContentId(IEnumerable<Note> notes)
        {
            string canonical = String.Join(";", notes.OrderBy(n => n.Time).Select(n =>
                n.Time.ToString(CultureInfo.InvariantCulture) + "," + n.Duration.ToString(CultureInfo.InvariantCulture) + "," +
                String.Join(",", n.Keys.Distinct().OrderBy(k => k))));
            using (var sha = SHA256.Create())
                return "import_" + BitConverter.ToString(sha.ComputeHash(Encoding.UTF8.GetBytes(canonical))).Replace("-", "").ToLowerInvariant();
        }
        public static string Export(IEnumerable<Song> songs)
        {
            return Json().Serialize(new
            {
                format = "skypractice-pack",
                version = 1,
                name = "云间练琴 Windows 曲库",
                songs = songs.Select(s => new
                {
                    id = s.Id,
                    title = s.Title,
                    author = s.Author,
                    keyCount = 15,
                    timing = "milliseconds",
                    events = s.Events.Select(n => new[] { n.Time, n.Duration }.Concat(n.Keys).ToArray()).ToArray()
                }).ToArray()
            });
        }
        public static DifficultyMode ParseDifficulty(string name)
        {
            if (String.Equals(name, "MelodyOnly", StringComparison.OrdinalIgnoreCase)) return DifficultyMode.MelodyOnly;
            if (String.Equals(name, "TwoHand", StringComparison.OrdinalIgnoreCase)) return DifficultyMode.TwoHand;
            return DifficultyMode.Full;
        }
    }

    public sealed class Player
    {
        double speed = 1;
        DifficultyMode difficulty = DifficultyMode.Full;
        List<Note> activeEvents = new List<Note>();
        readonly List<int> triggeredKeys = new List<int>();
        double lastTriggerPos = -0.0001;

        public Song Song { get; private set; }
        public List<Note> CurrentEvents { get { return activeEvents; } }
        public double Position { get; private set; }
        public double Speed
        {
            get { return speed; }
            set { speed = Math.Max(0.25, Math.Min(1.5, value)); }
        }
        public DifficultyMode Difficulty
        {
            get { return difficulty; }
            set
            {
                if (difficulty == value) return;
                difficulty = value;
                RebuildActiveEvents();
            }
        }
        public bool Playing { get; private set; }
        public bool Loop;
        public bool UseCountdown;
        public double CountdownMs { get; private set; }
        public bool IsCountingDown { get { return Playing && CountdownMs > 0; } }
        public int CountdownNumber { get { return CountdownMs <= 0 ? 0 : (int)Math.Ceiling(CountdownMs / 1000.0); } }
        public double PrelightMs = 280;
        public double? LoopA { get; private set; }
        public double? LoopB { get; private set; }
        public bool HasAbLoop { get { return LoopA.HasValue && LoopB.HasValue && LoopB.Value > LoopA.Value; } }

        public Player(Song song) { Select(song); }

        void RebuildActiveEvents()
        {
            activeEvents = Song == null ? new List<Note>() : Songs.Simplify(Song.Events, difficulty);
        }

        public void Select(Song song)
        {
            Song = song;
            Position = 0;
            Playing = false;
            CountdownMs = 0;
            LoopA = null;
            LoopB = null;
            triggeredKeys.Clear();
            lastTriggerPos = -0.0001;
            RebuildActiveEvents();
        }

        public void SetLoopA()
        {
            if (Song == null) return;
            LoopA = Math.Max(0, Math.Min(Song.Duration - 100, Position));
            if (LoopB.HasValue && LoopB.Value <= LoopA.Value + 100) LoopB = null;
        }

        public void SetLoopB()
        {
            if (Song == null) return;
            double b = Math.Max(100, Math.Min(Song.Duration, Position));
            if (!LoopA.HasValue) LoopA = Math.Max(0, b - 2000);
            if (b <= LoopA.Value + 100)
            {
                double a = LoopA.Value;
                LoopA = Math.Max(0, b - 1000);
                LoopB = Math.Max(LoopA.Value + 200, a);
            }
            else LoopB = b;
        }

        public void SetLoop(double a, double b)
        {
            if (Song == null) return;
            double start = Math.Max(0, Math.Min(Song.Duration, Math.Min(a, b)));
            double end = Math.Max(0, Math.Min(Song.Duration, Math.Max(a, b)));
            if (end - start < 50) return;
            LoopA = start;
            LoopB = end;
        }

        public void ClearLoop()
        {
            LoopA = null;
            LoopB = null;
        }

        public void Toggle()
        {
            if (Song == null) return;
            if (!Playing)
            {
                if (Position >= Song.Duration)
                {
                    Position = HasAbLoop ? LoopA.Value : 0;
                    lastTriggerPos = Position - 0.0001;
                }
                else if (HasAbLoop && (Position < LoopA.Value || Position >= LoopB.Value))
                {
                    Position = LoopA.Value;
                    lastTriggerPos = Position - 0.0001;
                }
                Playing = true;
                CountdownMs = UseCountdown ? 3000 : 0;
            }
            else
            {
                Playing = false;
                CountdownMs = 0;
            }
        }

        public void Pause()
        {
            Playing = false;
            CountdownMs = 0;
            triggeredKeys.Clear();
        }

        public void Seek(double position)
        {
            Position = Song == null ? 0 : Math.Max(0, Math.Min(Song.Duration, position));
            lastTriggerPos = Position - 0.0001;
            triggeredKeys.Clear();
        }

        public void Advance(double delta)
        {
            if (!Playing || Song == null || Double.IsNaN(delta) || Double.IsInfinity(delta)) return;
            double dt = Math.Max(0, delta);
            if (CountdownMs > 0)
            {
                if (dt < CountdownMs)
                {
                    CountdownMs -= dt;
                    return;
                }
                dt -= CountdownMs;
                CountdownMs = 0;
                if (dt <= 0) return;
            }

            double nextPos = Position + dt * speed;
            if (HasAbLoop && nextPos >= LoopB.Value)
            {
                CollectTriggers(lastTriggerPos, LoopB.Value, false);
                double span = LoopB.Value - LoopA.Value;
                Position = LoopA.Value + ((nextPos - LoopA.Value) % span);
                CollectTriggers(LoopA.Value - 0.0001, Position, true);
                lastTriggerPos = Position;
                return;
            }

            if (nextPos >= Song.Duration)
            {
                CollectTriggers(lastTriggerPos, Song.Duration, true);
                if (Loop)
                {
                    Position = nextPos % Song.Duration;
                    CollectTriggers(-0.0001, Position, true);
                    lastTriggerPos = Position;
                }
                else
                {
                    Position = Song.Duration;
                    Playing = false;
                    lastTriggerPos = Position;
                }
                return;
            }

            Position = nextPos;
            CollectTriggers(lastTriggerPos, Position, true);
            lastTriggerPos = Position;
        }

        void CollectTriggers(double fromExclusive, double toBoundary, bool inclusiveEnd)
        {
            for (int i = 0; i < activeEvents.Count; i++)
            {
                Note n = activeEvents[i];
                if (n.Time > fromExclusive && (inclusiveEnd ? n.Time <= toBoundary : n.Time < toBoundary))
                {
                    for (int k = 0; k < n.Keys.Length; k++) triggeredKeys.Add(n.Keys[k]);
                }
            }
        }

        public int[] ConsumeTriggeredKeys()
        {
            if (triggeredKeys.Count == 0) return new int[0];
            int[] result = triggeredKeys.Distinct().ToArray();
            triggeredKeys.Clear();
            return result;
        }

        public int[] Active()
        {
            if (Song == null || IsCountingDown) return new int[0];
            return activeEvents.Where(n => n.Time <= Position && Position < n.Time + n.Duration)
                .SelectMany(n => n.Keys).Distinct().ToArray();
        }

        public int[] Upcoming()
        {
            if (Song == null) return new int[0];
            var next = activeEvents.FirstOrDefault(n => n.Time > Position && n.Time - Position <= PrelightMs);
            return next == null ? new int[0] : next.Keys;
        }

        public Dictionary<int, float> UpcomingProgress(double windowMs = 900)
        {
            var map = new Dictionary<int, float>();
            if (Song == null || windowMs <= 0) return map;
            double effectivePos = IsCountingDown ? Position - CountdownMs : Position;
            for (int i = 0; i < activeEvents.Count; i++)
            {
                Note n = activeEvents[i];
                double dist = n.Time - effectivePos;
                if (dist <= 0) continue;
                if (dist > windowMs) break;
                float prog = (float)Math.Max(0.0, Math.Min(1.0, 1.0 - dist / windowMs));
                for (int k = 0; k < n.Keys.Length; k++)
                {
                    int key = n.Keys[k];
                    float existing;
                    if (!map.TryGetValue(key, out existing) || prog > existing)
                        map[key] = prog;
                }
            }
            return map;
        }

        public int[] NextEventKeys()
        {
            if (Song == null) return new int[0];
            var next = activeEvents.FirstOrDefault(n => n.Time > Position);
            return next == null ? new int[0] : next.Keys;
        }
    }

    public sealed class WaitModeSession
    {
        readonly List<Note> events;
        readonly HashSet<int> hitInStep = new HashSet<int>();
        public int StepIndex { get; private set; }
        public int TotalSteps { get { return events.Count; } }
        public int Combo { get; private set; }
        public int MaxCombo { get; private set; }
        public int CorrectHits { get; private set; }
        public int WrongHits { get; private set; }
        public bool Completed { get { return StepIndex >= events.Count; } }
        public Note CurrentNote { get { return StepIndex < events.Count ? events[StepIndex] : null; } }
        public Note NextNote { get { return StepIndex + 1 < events.Count ? events[StepIndex + 1] : null; } }
        public IEnumerable<int> HitKeysInCurrentStep { get { return hitInStep; } }
        public int AccuracyPercent
        {
            get
            {
                int total = CorrectHits + WrongHits;
                return total == 0 ? 100 : (int)Math.Round(100.0 * CorrectHits / total);
            }
        }

        public WaitModeSession(List<Note> events)
        {
            this.events = events ?? new List<Note>();
        }

        public void Reset()
        {
            StepIndex = 0;
            Combo = 0;
            MaxCombo = 0;
            CorrectHits = 0;
            WrongHits = 0;
            hitInStep.Clear();
        }

        public WaitHitResult PressKey(int key)
        {
            if (Completed || key < 0 || key > 14) return WaitHitResult.Ignored;
            Note cur = events[StepIndex];
            if (Array.IndexOf(cur.Keys, key) < 0)
            {
                WrongHits++;
                Combo = 0;
                return WaitHitResult.WrongKey;
            }
            if (hitInStep.Add(key)) CorrectHits++;
            bool allHit = true;
            for (int i = 0; i < cur.Keys.Length; i++)
                if (!hitInStep.Contains(cur.Keys[i])) { allHit = false; break; }
            if (!allHit) return WaitHitResult.ChordPartial;

            hitInStep.Clear();
            StepIndex++;
            Combo++;
            if (Combo > MaxCombo) MaxCombo = Combo;
            return Completed ? WaitHitResult.SongCompleted : WaitHitResult.StepCompleted;
        }
    }

    public sealed class LayoutState
    {
        public int X, Y, Width, Height;
    }

    public sealed class Settings
    {
        public string SelectedId;
        public string[] KeyLabels = new[] { "Y", "U", "I", "O", "P", "H", "J", "K", "L", ";", "N", "M", ",", ".", "/" };
        public Dictionary<string, LayoutState> Layouts = new Dictionary<string, LayoutState>();
        public bool ScoreVisible = true;
        public double Speed = 1;
        public bool Loop;
        public string VisualMode = "Approach";
        public string Skin = "Starlight";
        public string Instrument = "Piano";
        public int Transpose = 0;
        public string Difficulty = "Full";
        public bool Countdown = false;
        public string LabelMode = "KeyLabels";
        public bool ShowPrelight = false;
    }

    public sealed class Store
    {
        readonly string directory;
        public string Warning;
        public Store(string path) { directory = path; }
        public static string DefaultPath { get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "SkyPractice", "Windows"); } }
        public Settings LoadSettings()
        {
            try
            {
                string path = Path.Combine(directory, "settings.json");
                var settings = File.Exists(path) ? Songs.Json().Deserialize<Settings>(File.ReadAllText(path, Encoding.UTF8)) : new Settings();
                if (settings == null || settings.Layouts == null || settings.KeyLabels == null || settings.KeyLabels.Length != 15 ||
                    settings.KeyLabels.Any(s => s == null || s.Length > 8)) throw new FormatException("布局数据格式错误");
                settings.Speed = Math.Max(0.25, Math.Min(1.5, settings.Speed));
                if (settings.VisualMode != "Approach" && settings.VisualMode != "Waterfall") settings.VisualMode = "Approach";
                if (settings.Skin != "Starlight" && settings.Skin != "Dusk") settings.Skin = "Starlight";
                if (settings.Instrument != "Off" && settings.Instrument != "Piano" && settings.Instrument != "Harp" && settings.Instrument != "Kalimba")
                    settings.Instrument = "Piano";
                settings.Transpose = ((settings.Transpose % 12) + 12) % 12;
                if (settings.Difficulty != "Full" && settings.Difficulty != "MelodyOnly" && settings.Difficulty != "TwoHand")
                    settings.Difficulty = "Full";
                if (settings.LabelMode != "KeyLabels" && settings.LabelMode != "Solfege" && settings.LabelMode != "Numbers" && settings.LabelMode != "Minimal")
                    settings.LabelMode = "KeyLabels";
                return settings;
            }
            catch (Exception ex) { Warning = "布局读取失败，已使用默认布局：" + ex.Message; return new Settings(); }
        }
        public List<Song> LoadImports()
        {
            try
            {
                string path = Path.Combine(directory, "library.json");
                var songs = File.Exists(path) ? Songs.Parse(File.ReadAllText(path, Encoding.UTF8), "导入曲目", false, true) : new List<Song>();
                if (songs.Sum(s => s.Events.Count) > Songs.MaxLibraryNotes) throw new FormatException("曲库超过 100,000 个音符");
                return songs;
            }
            catch (Exception ex) { LibraryUnreadable = true; Warning = "导入曲库读取失败，原文件已保留：" + ex.Message; return new List<Song>(); }
        }
        public bool LibraryUnreadable { get; private set; }
        public void SaveSettings(Settings settings) { Write("settings.json", Songs.Json().Serialize(settings)); }
        public void SaveImports(IEnumerable<Song> songs)
        {
            if (LibraryUnreadable) throw new IOException("曲库文件损坏，已禁止覆盖；请先备份并修复 library.json");
            Write("library.json", Songs.Export(songs));
        }
        void Write(string name, string text)
        {
            Directory.CreateDirectory(directory);
            string target = Path.Combine(directory, name), temp = target + ".tmp";
            File.WriteAllText(temp, text, new UTF8Encoding(false));
            if (File.Exists(target)) File.Replace(temp, target, null);
            else File.Move(temp, target);
        }
    }
}
