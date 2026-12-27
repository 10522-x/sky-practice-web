using System;
using System.Collections.Generic;
using System.Drawing;
using System.IO;
using System.Linq;
using System.Text;
using System.Threading;
using System.Windows.Forms;

namespace SkyPractice
{
    internal static class Tests
    {
        static int passed;
        static void Check(bool condition, string message) { if (!condition) throw new Exception(message); }
        static void Test(string name, Action action) { action(); passed++; Console.WriteLine("PASS " + name); }
        static Song Song(string events)
        {
            return Songs.Parse("{\"title\":\"Test\",\"events\":" + events + "}", "Test")[0];
        }
        static void Invalid(string json)
        {
            bool failed = false;
            try { Songs.Parse(json, "Test"); } catch (FormatException) { failed = true; }
            Check(failed, "Invalid input was accepted: " + json);
        }
        static void InvalidSpz(string code)
        {
            bool failed = false;
            try { SpzCodec.Decode(code); } catch (FormatException) { failed = true; }
            Check(failed, "Invalid SPZ was accepted: " + code);
        }
        [STAThread]
        public static int Main(string[] args)
        {
            string folder = Path.Combine(Path.GetTempPath(), "SkyPractice-tests-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(folder);
            try
            {
                if (args.Contains("--windows"))
                {
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    Windows(folder);
                }
                else Core(folder);
                Console.WriteLine(passed + " tests passed.");
                return 0;
            }
            catch (Exception ex) { Console.Error.WriteLine(ex); return 1; }
            finally { Directory.Delete(folder, true); }
        }
        static void Core(string folder)
        {
            Test("178 embedded songs, all keys in range", delegate {
                var builtIn = Songs.BuiltIn();
                Check(builtIn.Count == 178, "Catalog count");
                Check(builtIn.All(s => s.Events.Count > 0 && s.Events.All(n => n.Keys.All(k => k >= 0 && k < 15))), "Catalog range");
            });
            Test("chords, long notes and overlapping active events", delegate {
                var player = new Player(Song("[[0,1000,0,2],[500,200,4]]"));
                Check(player.Active().SequenceEqual(new[] { 0, 2 }), "Initial chord");
                player.Seek(550);
                Check(player.Active().OrderBy(k => k).SequenceEqual(new[] { 0, 2, 4 }), "Overlap");
                player.Seek(700);
                Check(player.Active().SequenceEqual(new[] { 0, 2 }), "End-exclusive duration");
            });
            Test("prelight, speed, pause, seek and replay", delegate {
                var player = new Player(Song("[[0,200,0],[500,200,4]]"));
                player.Seek(250);
                Check(player.Active().Length == 0 && player.Upcoming().SequenceEqual(new[] { 4 }), "Prelight");
                player.Speed = 1.5;
                player.Toggle(); player.Advance(100);
                Check(player.Position == 400, "Speed");
                player.Pause(); player.Advance(1000);
                Check(player.Position == 400, "Pause");
                player.Seek(-10); Check(player.Position == 0, "Clamp start");
                player.Seek(Double.MaxValue); Check(player.Position == player.Song.Duration, "Clamp end");
                player.Toggle(); Check(player.Position == 0 && player.Playing, "Replay");
            });
            Test("finish stops, loop preserves overshoot, negative delta ignored", delegate {
                var player = new Player(Song("[[0,100,0]]"));
                player.Toggle(); player.Advance(-500);
                Check(player.Position == 0, "Negative delta");
                player.Advance(1200); Check(!player.Playing && player.Position == 1000, "Finish");
                player.Loop = true; player.Toggle(); player.Advance(1250);
                Check(player.Position == 250 && player.Playing, "Loop");
            });
            Test("selection resets playback while retaining speed", delegate {
                var player = new Player(Song("[[0,100,0]]")) { Speed = .7 };
                player.Toggle(); player.Advance(50);
                player.Select(Song("[[0,100,2]]"));
                Check(!player.Playing && player.Position == 0 && player.Speed == .7, "Selection");
            });
            Test("unordered events, duplicate keys and simultaneous rows normalize", delegate {
                var song = Song("[[500,120,4],[0,200,2,0,2],[500,180,3]]");
                Check(song.Events.Count == 2, "Merge count");
                Check(song.Events[0].Keys.SequenceEqual(new[] { 0, 2 }), "Sorted keys");
                Check(song.Events[1].Duration == 180 && song.Events[1].Keys.SequenceEqual(new[] { 3, 4 }), "Merged event");
            });
            Test("SkyStudio prefixes, case-insensitive Key and chord grouping", delegate {
                var song = Songs.Parse("[{\"name\":\"SkyStudio\",\"songNotes\":[{\"time\":0,\"key\":\"1key7\"},{\"time\":0,\"key\":\"KEY2\"},{\"time\":500,\"key\":\"Key4\"}]}]", "Test")[0];
                Check(song.Events.Count == 2 && song.Events[0].Keys.SequenceEqual(new[] { 2, 7 }) && song.Events[0].Duration == 360, "SkyStudio");
            });
            Test("single song envelope, BOM, pack and metadata-independent IDs", delegate {
                var song = Songs.Parse("\uFEFF{\"format\":\"skypractice-song\",\"version\":1,\"song\":{\"title\":\"First\",\"events\":[[0,180,5]]}}", "Test")[0];
                string id = song.Id;
                song.Title = "Renamed";
                var restored = Songs.Parse(Songs.Export(new[] { song }), "Test")[0];
                Check(restored.Title == "Renamed" && restored.Id == id, "Pack roundtrip");
                Check(id == "import_" + Hash("0,180,5"), "Android canonical ID");
                Check(id != Song("[[0,180,6]]").Id, "Content ID changes");
                var compatibility = Song("[[500,180,4,7],[0,200,5]]");
                compatibility.Title = "Windows compatibility";
                File.WriteAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "compatibility.sky-pack.json"), Songs.Export(new[] { compatibility }));
            });
            Test("malformed JSON, empty scores, invalid keys and times rejected", delegate {
                foreach (string json in new[] { "invalid", "{}", "[]",
                    "{\"events\":[[0,100,15]]}", "{\"events\":[[-1,100,0]]}", "{\"events\":[[0,0,0]]}",
                    "{\"events\":[[0,100,0.5]]}", "{\"events\":[[\"0\",100,0]]}", "{\"events\":[[0,60001,0]]}",
                    "{\"events\":[[7200000,100,0]]}", "{\"songNotes\":[{\"time\":0,\"key\":\"Key15\"}]}",
                    "{\"isEncrypted\":true,\"events\":[[0,100,0]]}", "{\"keyCount\":21,\"events\":[[0,100,0]]}",
                    "{\"timing\":\"seconds\",\"events\":[[0,100,0]]}",
                    "{\"format\":\"skypractice-song\",\"version\":2,\"song\":{\"events\":[[0,100,0]]}}" })
                    Invalid(json);
            });
            Test("oversized event count rejected", delegate {
                Invalid("{\"events\":[" + String.Join(",", Enumerable.Repeat("[0,100,0]", 30001)) + "]}");
            });
            Test("atomic settings save, negative monitor coordinates and empty library", delegate {
                var store = new Store(folder);
                Check(!new Settings().ShowPrelight && !store.LoadSettings().ShowPrelight, "ShowPrelight default off");
                var settings = new Settings
                {
                    SelectedId = "test",
                    Speed = .25,
                    Loop = true,
                    VisualMode = "Waterfall",
                    Skin = "Dusk",
                    Instrument = "Harp",
                    Transpose = 5,
                    Difficulty = "TwoHand",
                    Countdown = true,
                    LabelMode = "Solfege",
                    ShowPrelight = true
                };
                settings.Layouts["monitor"] = new LayoutState { X = -800, Y = 20, Width = 600, Height = 300 };
                store.SaveSettings(settings); store.SaveSettings(settings);
                var read = store.LoadSettings();
                Check(read.SelectedId == "test" && read.Layouts["monitor"].X == -800 && read.Loop && read.Speed == .25, "Settings core");
                Check(read.VisualMode == "Waterfall" && read.Skin == "Dusk" && read.Instrument == "Harp" &&
                    read.Transpose == 5 && read.Difficulty == "TwoHand" && read.Countdown && read.LabelMode == "Solfege" && read.ShowPrelight, "Settings new fields");
                store.SaveImports(new[] { Song("[[0,100,0]]") });
                Check(store.LoadImports().Count == 1, "Library");
                store.SaveImports(new Song[0]);
                Check(store.LoadImports().Count == 0 && store.Warning == null, "Empty library");
                Check(!Directory.GetFiles(folder, "*.tmp").Any(), "Atomic leftovers");
            });
            Test("corrupted library remains intact and cannot be overwritten", delegate {
                var path = Path.Combine(folder, "library.json");
                File.WriteAllText(path, "broken-data");
                var store = new Store(folder);
                Check(store.LoadImports().Count == 0 && store.LibraryUnreadable, "Corruption detection");
                bool blocked = false;
                try { store.SaveImports(new Song[0]); } catch (IOException) { blocked = true; }
                Check(blocked && File.ReadAllText(path) == "broken-data", "Corrupt data preservation");
            });

            // --- NEW 100X TESTS ---
            Test("SpzCodec SPZ1/SPZ1Z roundtrip, extraction, error rejection and cross-module export", delegate {
                var song = Song("[[500,180,4,7],[0,200,5]]");
                song.Title = "Windows compatibility";
                string rawCode = SpzCodec.Encode(song, 0, false);
                string zipCode = SpzCodec.Encode(song, 0, true);
                Check(rawCode.StartsWith("SPZ1:") && !rawCode.StartsWith("SPZ1Z:"), "Raw prefix");
                Check(zipCode.StartsWith("SPZ1Z:"), "Compressed prefix");
                Check(!rawCode.Contains("+") && !rawCode.Contains("/") && !rawCode.Contains("="), "Base64URL chars");
                File.WriteAllText(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, "compatibility.spz.txt"),
                    rawCode + "\n" + zipCode + "\n", new UTF8Encoding(false));

                Song decRaw = SpzCodec.Decode(rawCode);
                Song decZip = SpzCodec.Decode(zipCode);
                Check(decRaw.Id == song.Id && decZip.Id == song.Id, "Identical content ID");
                Check(decRaw.Title == "Windows compatibility" && decZip.Title == "Windows compatibility", "Title preserved");
                Check(decRaw.Events.Count == 2 && decRaw.Events[0].Keys.SequenceEqual(new[] { 5 }) &&
                    decRaw.Events[1].Time == 500 && decRaw.Events[1].Duration == 180 &&
                    decRaw.Events[1].Keys.SequenceEqual(new[] { 4, 7 }), "Events exact");

                // Chinese UTF-8 + BPM + chat/URL extraction
                var cn = Song("[[0,250,0,7,14],[320,180,2]]");
                cn.Title = "光遇·小星星";
                cn.Author = "云间谱师";
                string cnCode = SpzCodec.Encode(cn, 128, true);
                Song fromChat = SpzCodec.Decode("朋友分享了谱子：" + cnCode + " 快去试试！");
                Song fromHash = SpzCodec.Decode("https://sky.example/#s=" + cnCode);
                Song fromDeep = SpzCodec.Decode("skypractice://import?d=" + cnCode.Replace(":", "%3A"));
                Check(fromChat.Title == "光遇·小星星" && fromChat.Author == "云间谱师" && fromChat.Bpm == 128 && fromChat.Id == cn.Id, "Chat extraction");
                Check(fromHash.Id == cn.Id && fromDeep.Id == cn.Id, "URL & deep-link extraction");

                // Invalid SPZ rejected
                InvalidSpz("no code here");
                InvalidSpz("SPZ1:AAAAAAAAAAAA");
                InvalidSpz("SPZ1Z:not-valid-deflate-bytes");
                // Wrong version byte (0x02)
                InvalidSpz("SPZ1:" + Convert.ToBase64String(new byte[] { 2, 0, 0, 0, 1, 0, 100, 1, 0 }).Replace('+', '-').Replace('/', '_').TrimEnd('='));
                // Bit 15 set in keyMask (0x8001)
                InvalidSpz("SPZ1:" + Convert.ToBase64String(new byte[] { 1, 0, 0, 0, 1, 0, 100, 1, 0x80 }).Replace('+', '-').Replace('/', '_').TrimEnd('='));
            });

            Test("TextNotation parses all 6 dialects and 3 pitch modes", delegate {
                // 1. Numbered 1..7 with +, ', ·, ↑, ①~⑦, -, ., (15), [357], 0, _, |
                var lowRes = TextNotation.Parse("1 2 3 +1 1+ 1' 1· 1↑ ① (15) [357] 0 _ | 5", "NumTest", PitchMode.SkyLow, 120);
                Check(lowRes.Song.Events[0].Keys.SequenceEqual(new[] { 0 }), "Low 1 -> 0");
                Check(lowRes.Song.Events[3].Keys.SequenceEqual(new[] { 7 }), "+1 -> 7");
                Check(lowRes.Song.Events[4].Keys.SequenceEqual(new[] { 7 }), "1+ -> 7");
                Check(lowRes.Song.Events[5].Keys.SequenceEqual(new[] { 7 }), "1' -> 7");
                Check(lowRes.Song.Events[6].Keys.SequenceEqual(new[] { 7 }), "1· -> 7");
                Check(lowRes.Song.Events[7].Keys.SequenceEqual(new[] { 7 }), "1↑ -> 7");
                Check(lowRes.Song.Events[8].Keys.SequenceEqual(new[] { 7 }), "① -> 7");
                Check(lowRes.Song.Events[9].Keys.SequenceEqual(new[] { 0, 4 }), "(15) chord");
                Check(lowRes.Song.Events[10].Keys.SequenceEqual(new[] { 2, 4, 6 }), "[357] chord");
                Check(lowRes.Song.Events[11].Time > lowRes.Song.Events[10].Time + 500, "Rest 0/_/| advanced time");

                // Pitch modes: StandardMid vs SkyLow vs Index15
                var midRes = TextNotation.Parse("1- -2 3. 1 +1", "MidTest", PitchMode.StandardMid, 100);
                Check(midRes.Song.Events[0].Keys.SequenceEqual(new[] { 0 }), "Mid 1- -> 0");
                Check(midRes.Song.Events[1].Keys.SequenceEqual(new[] { 1 }), "Mid -2 -> 1");
                Check(midRes.Song.Events[2].Keys.SequenceEqual(new[] { 2 }), "Mid 3. -> 2");
                Check(midRes.Song.Events[3].Keys.SequenceEqual(new[] { 7 }), "Mid bare 1 -> 7");
                Check(midRes.Song.Events[4].Keys.SequenceEqual(new[] { 14 }), "Mid +1 -> 14");

                // Auto detects StandardMid when low markers present
                var autoMid = TextNotation.Parse("1- 2- 1 2 3", "AutoMid", PitchMode.Auto, 100);
                Check(autoMid.ResolvedPitchMode == PitchMode.StandardMid, "Auto StandardMid");

                // 2. Sky Grid A1..C5
                var grid = TextNotation.Parse("A1 A5 (B1 B5) C1 C5", "GridTest");
                Check(grid.Song.Events[0].Keys.SequenceEqual(new[] { 0 }), "A1 -> 0");
                Check(grid.Song.Events[1].Keys.SequenceEqual(new[] { 4 }), "A5 -> 4");
                Check(grid.Song.Events[2].Keys.SequenceEqual(new[] { 5, 9 }), "(B1 B5)");
                Check(grid.Song.Events[3].Keys.SequenceEqual(new[] { 10 }), "C1 -> 10");
                Check(grid.Song.Events[4].Keys.SequenceEqual(new[] { 14 }), "C5 -> 14");

                // 3. Direct 1..15 numbers
                var idx15 = TextNotation.Parse("1 5 8 12 15 (1 15)", "Idx15Test");
                Check(idx15.ResolvedPitchMode == PitchMode.Index15, "Auto Index15");
                Check(idx15.Song.Events[0].Keys.SequenceEqual(new[] { 0 }), "1 -> 0");
                Check(idx15.Song.Events[2].Keys.SequenceEqual(new[] { 7 }), "8 -> 7");
                Check(idx15.Song.Events[4].Keys.SequenceEqual(new[] { 14 }), "15 -> 14");
                Check(idx15.Song.Events[5].Keys.SequenceEqual(new[] { 0, 14 }), "(1 15)");

                // 4. YUIOP / HJKL; / NM,./
                var yuiop = TextNotation.Parse("Y U I O P H ; N /", "YuiopTest");
                Check(yuiop.Song.Events.Select(n => n.Keys[0]).SequenceEqual(new[] { 0, 1, 2, 3, 4, 5, 9, 10, 14 }), "YUIOP keys");

                // 5. QWERT / ASDFG / ZXCVB
                var qwert = TextNotation.Parse("Q W E R T A G Z B", "QwertTest");
                Check(qwert.Song.Events.Select(n => n.Keys[0]).SequenceEqual(new[] { 0, 1, 2, 3, 4, 5, 9, 10, 14 }), "QWERT keys");

                // 6. Solfege (English & Chinese)
                var solEn = TextNotation.Parse("do re mi fa sol la si do+", "SolEn", PitchMode.SkyLow);
                Check(solEn.Song.Events.Select(n => n.Keys[0]).SequenceEqual(new[] { 0, 1, 2, 3, 4, 5, 6, 7 }), "English solfege");
                var solCn = TextNotation.Parse("哆 来 咪 发 嗦 拉 西 +哆", "SolCn", PitchMode.SkyLow);
                Check(solCn.Song.Events.Select(n => n.Keys[0]).SequenceEqual(new[] { 0, 1, 2, 3, 4, 5, 6, 7 }), "Chinese solfege");
            });

            Test("Songs.ReadTextFile UTF-16LE/BE, ParseAny, DifficultyStars and Simplify", delegate {
                string sample = "{\"title\":\"UTF16\",\"events\":[[0,200,0,4,7,14]]}";
                string pLe = Path.Combine(folder, "utf16le.json");
                string pBe = Path.Combine(folder, "utf16be.json");
                File.WriteAllText(pLe, sample, Encoding.Unicode);
                File.WriteAllText(pBe, sample, Encoding.BigEndianUnicode);
                Check(Songs.ParseAny(Songs.ReadTextFile(pLe), "f")[0].Title == "UTF16", "UTF-16LE read");
                Check(Songs.ParseAny(Songs.ReadTextFile(pBe), "f")[0].Title == "UTF16", "UTF-16BE read");

                Song complex = Songs.ParseAny(sample, "f")[0];
                Check(Songs.Simplify(complex.Events, DifficultyMode.MelodyOnly)[0].Keys.SequenceEqual(new[] { 14 }), "MelodyOnly highest key");
                Check(Songs.Simplify(complex.Events, DifficultyMode.TwoHand)[0].Keys.SequenceEqual(new[] { 0, 14 }), "TwoHand low+high");
                Check(Songs.Simplify(complex.Events, DifficultyMode.Full)[0].Keys.SequenceEqual(new[] { 0, 4, 7, 14 }), "Full preserved");

                int easyStars = Songs.DifficultyStars(Song("[[0,300,0],[1500,300,2],[3000,300,4]]"));
                int hardStars = Songs.DifficultyStars(Song("[[0,100,0,4,7],[120,100,1,5,8],[240,100,2,6,9],[360,100,3,7,10],[480,100,4,8,11]]"));
                Check(easyStars >= 1 && easyStars <= 5 && hardStars >= 1 && hardStars <= 5 && hardStars > easyStars, "DifficultyStars ranking");

                // ParseAny handles SPZ1 and Text
                string spz = SpzCodec.Encode(complex, 110, true);
                Check(Songs.ParseAny(spz, "x")[0].Id == complex.Id, "ParseAny SPZ1Z");
                Check(Songs.ParseAny("A1 A2 A3", "grid")[0].Events.Count == 3, "ParseAny Text");
            });

            Test("Player 0.25x speed, Simplify, A-B loop, 3-2-1 countdown, UpcomingProgress and audio triggers", delegate {
                var s = Song("[[0,200,0,4,7],[400,200,2,9],[800,200,5,12],[1200,200,14]]");
                var p = new Player(s) { Speed = 0.25, Difficulty = DifficultyMode.MelodyOnly, UseCountdown = true };
                Check(p.Speed == 0.25, "0.25x speed");
                Check(p.CurrentEvents[0].Keys.SequenceEqual(new[] { 7 }), "Difficulty simplified");

                p.Toggle();
                Check(p.IsCountingDown && p.CountdownNumber == 3, "Countdown starts at 3");
                p.Advance(1500);
                Check(p.IsCountingDown && p.CountdownNumber == 2 && p.Position == 0, "Countdown holds position");
                p.Advance(1500);
                Check(!p.IsCountingDown && p.Position == 0, "Countdown finishes cleanly");

                p.Advance(400); // 400 * 0.25 = 100ms
                Check(Math.Abs(p.Position - 100) < 0.01, "0.25x advance");
                int[] fired = p.ConsumeTriggeredKeys();
                Check(fired.SequenceEqual(new[] { 7 }), "Triggered key 7 at t=0");
                Check(p.ConsumeTriggeredKeys().Length == 0, "Triggers drained");

                // UpcomingProgress
                var prog = p.UpcomingProgress(900);
                Check(prog.ContainsKey(9) && prog[9] > 0.6f && prog[9] < 0.7f, "UpcomingProgress 400ms from 100ms");

                // A-B loop
                p.UseCountdown = false;
                p.Speed = 1.0;
                p.Seek(400);
                p.SetLoopA();
                p.Seek(900);
                p.SetLoopB();
                Check(p.HasAbLoop && p.LoopA == 400 && p.LoopB == 900, "A-B configured");
                p.Seek(800);
                p.Advance(250); // 800 + 250 = 1050 -> wraps into 400 + 150 = 550
                Check(Math.Abs(p.Position - 550) < 0.01, "A-B loop wrap");
                p.ClearLoop();
                Check(!p.HasAbLoop, "A-B cleared");
            });

            Test("WaitModeSession single, chord, wrong key and completion", delegate {
                var s = Song("[[0,200,0],[300,200,4,7]]");
                var w = new WaitModeSession(s.Events);
                Check(w.PressKey(2) == WaitHitResult.WrongKey && w.Combo == 0 && w.WrongHits == 1, "Wrong key");
                Check(w.PressKey(0) == WaitHitResult.StepCompleted && w.StepIndex == 1 && w.Combo == 1, "Single note step");
                Check(w.PressKey(7) == WaitHitResult.ChordPartial && w.StepIndex == 1, "Chord first key");
                Check(w.PressKey(4) == WaitHitResult.SongCompleted && w.Completed && w.Combo == 2, "Chord finishes song");
            });

            Test("AudioEngine silent synthesis, timbres, transposition and clean Dispose", delegate {
                using (var eng = new AudioEngine(true))
                {
                    eng.Instrument = InstrumentKind.Piano;
                    float[] pianoC = eng.PeekWaveform(0);
                    Check(pianoC != null && pianoC.Length > 40000 && pianoC.Any(v => Math.Abs(v) > 0.1f), "Piano synth");
                    eng.Instrument = InstrumentKind.Harp;
                    float[] harpC = eng.PeekWaveform(0);
                    Check(harpC != null && harpC.Length > pianoC.Length, "Harp longer decay");
                    eng.Instrument = InstrumentKind.Kalimba;
                    eng.Transpose = 7;
                    float[] kalG = eng.PeekWaveform(0);
                    Check(kalG != null && kalG.Length > 20000, "Kalimba transposed");
                    eng.PlayKey(0);
                    eng.PlayChord(new[] { 0, 4, 7 });
                    eng.PlayClick(true);
                    eng.StopAll();
                }
            });
        }
        static string Hash(string input)
        {
            using (var hash = System.Security.Cryptography.SHA256.Create())
                return BitConverter.ToString(hash.ComputeHash(System.Text.Encoding.UTF8.GetBytes(input))).Replace("-", "").ToLowerInvariant();
        }
        static void Pump()
        {
            for (int i = 0; i < 5; i++) { Application.DoEvents(); Thread.Sleep(20); }
        }
        static void Image(Form form, string name)
        {
            using (var bitmap = new Bitmap(form.Width, form.Height))
            {
                form.DrawToBitmap(bitmap, new Rectangle(Point.Empty, form.Size));
                bitmap.Save(Path.Combine(AppDomain.CurrentDomain.BaseDirectory, name + ".png"));
            }
        }
        static void Windows(string folder)
        {
            using (var main = new MainWindow(new Store(folder)))
            using (var probe = new Form { Text = "SkyPractice test surface", StartPosition = FormStartPosition.Manual,
                Bounds = Screen.PrimaryScreen.WorkingArea, BackColor = Color.FromArgb(214, 221, 225) })
            {
                main.Show(); Pump();
                Test("main window renders at normal and minimum size", delegate {
                    Image(main, "ui-library");
                    main.Size = main.MinimumSize; Pump(); Image(main, "ui-library-minimum");
                    Check(main.Controls[0].Width > 700, "Main responsive width");
                });
                probe.Show(); probe.Activate(); Pump();
                IntPtr foreground = Native.GetForegroundWindow();
                main.ShowOverlay(); Pump();
                Test("three overlay windows visible without taking foreground", delegate {
                    Check(main.Guide.Visible && main.Score.Visible && main.Floating.Visible, "Visible windows");
                    Check(Native.GetForegroundWindow() == foreground, "Overlay stole foreground: before=" + foreground +
                        ", after=" + Native.GetForegroundWindow() + ", guide=" + main.Guide.Handle + ", score=" + main.Score.Handle +
                        ", floating=" + main.Floating.Handle + ", main=" + main.Handle + ", probe=" + probe.Handle);
                    Check(new[] { main.Guide.Handle, main.Score.Handle, main.Floating.Handle }.All(h =>
                        (Native.GetStyle(h, -20) & 8) != 0), "Topmost");
                });
                Test("layout editing can move and resize, with no pass-through", delegate {
                    Check(!main.Guide.Locked, "Initial editing");
                    Check((Native.GetStyle(main.Guide.Handle, -20) & Native.Transparent) == 0, "Editing style");
                    main.Guide.Bounds = new Rectangle(probe.Left + 100, probe.Top + 100, 600, 310);
                    main.Score.Bounds = new Rectangle(probe.Left + 100, probe.Top + 440, 700, 138);
                    main.Floating.Location = new Point(probe.Left + 750, probe.Top + 30);
                    Pump(); main.SaveLayouts();
                    Image(main.Guide, "ui-guide-edit");
                    Image(main.Score, "ui-score");
                    Image(main.Floating, "ui-controls");
                });
                Test("locked guides and score pass hit testing to underlying window", delegate {
                    main.SetLocked(true); Pump();
                    Check((Native.GetStyle(main.Guide.Handle, -20) & 0x80020) == 0x80020, "Guide layered + transparent");
                    Check((Native.GetStyle(main.Score.Handle, -20) & 0x80020) == 0x80020, "Score layered + transparent");
                    Point key = main.Guide.PointToScreen(new Point(74, 64));
                    IntPtr keyHit = Native.WindowFromPoint(key);
                    Check(keyHit == probe.Handle, "Guide blocks underlying window: hit=" + keyHit +
                        ", probe=" + probe.Handle + ", guide=" + main.Guide.Handle +
                        ", style=0x" + Native.GetStyle(main.Guide.Handle, -20).ToString("X") +
                        ", point=" + key.X + "," + key.Y);
                    Point score = main.Score.PointToScreen(new Point(30, 30));
                    IntPtr scoreHit = Native.WindowFromPoint(score);
                    Check(scoreHit == probe.Handle, "Score blocks underlying window: hit=" + scoreHit +
                        ", probe=" + probe.Handle + ", score=" + main.Score.Handle +
                        ", style=0x" + Native.GetStyle(main.Score.Handle, -20).ToString("X") +
                        ", point=" + score.X + "," + score.Y);
                });
                Test("floating playback remains clickable and does not steal foreground", delegate {
                    Point center = main.Floating.PlayButton.PointToScreen(new Point(16, 16));
                    Check(Native.WindowFromPoint(center) == main.Floating.PlayButton.Handle, "Playback button blocked");
                    Native.SendMessage(main.Floating.PlayButton.Handle, 0x201, new IntPtr(1), new IntPtr(16 | (16 << 16)));
                    Native.SendMessage(main.Floating.PlayButton.Handle, 0x202, IntPtr.Zero, new IntPtr(16 | (16 << 16)));
                    Pump();
                    Check(main.Player.Playing && main.Guide.Locked, "Playback starts");
                    Check(Native.GetForegroundWindow() == foreground, "Playback stole foreground");
                    main.Seek(1200);
                    Image(main.Guide, "ui-guide-playing");
                });
                Test("waterfall mode and dusk skin render cleanly without losing pass-through", delegate {
                    main.CurrentSettings.VisualMode = "Waterfall";
                    main.CurrentSettings.Skin = "Dusk";
                    main.Guide.RenderLayered();
                    main.Score.RenderLayered();
                    Pump();
                    Image(main.Guide, "ui-guide-waterfall");
                    Point key = main.Guide.PointToScreen(new Point(74, 64));
                    Check(Native.WindowFromPoint(key) == probe.Handle, "Waterfall pass-through");
                    main.CurrentSettings.VisualMode = "Approach";
                    main.CurrentSettings.Skin = "Starlight";
                    main.Guide.RenderLayered();
                    main.Score.RenderLayered();
                });
                Test("edit, hide, restore, seek and global hotkey message", delegate {
                    main.ToggleLock(); Check(!main.Player.Playing && !main.Guide.Locked, "Edit pauses");
                    main.ToggleOverlays(); Pump();
                    Check(!main.Guide.Visible && !main.Score.Visible && !main.Floating.Visible, "Hide");
                    main.ToggleOverlays(); Pump();
                    Check(main.Guide.Visible && main.Floating.Visible, "Restore");
                    Native.SendMessage(main.Handle, 0x0312, new IntPtr(1), IntPtr.Zero); Pump();
                    Check(main.Player.Playing && main.Guide.Locked, "Global play handler");
                    Native.SendMessage(main.Handle, 0x0312, new IntPtr(2), IntPtr.Zero);
                    Check(!main.Player.Playing && !main.Guide.Locked, "Global edit handler");
                });
                Test("layout persists after windows close", delegate {
                    main.SaveLayouts();
                    var saved = new Store(folder).LoadSettings();
                    Check(saved.Layouts.Values.Any(l => l.Width == 600 && l.Height == 310), "Saved grid bounds");
                });
                main.Close(); probe.Close(); Pump();
            }
            Test("fresh windows restore saved grid bounds", delegate {
                using (var restored = new MainWindow(new Store(folder)))
                {
                    restored.Show(); restored.ShowOverlay(); Pump();
                    Check(restored.Guide.Width == 600 && restored.Guide.Height == 310, "Restored window layout");
                    restored.Close(); Pump();
                }
            });
            Test("VirtualPadWindow and QuickPasteDialog instantiate and render cleanly", delegate {
                using (var silentAudio = new AudioEngine(true))
                using (var pad = new VirtualPadWindow(Song("[[0,200,0],[300,200,4,7]]"), new Settings(), silentAudio))
                using (var paste = new QuickPasteDialog(silentAudio))
                {
                    pad.Show(); Pump();
                    pad.TriggerPadKey(0);
                    Image(pad, "ui-virtual-pad");
                    pad.Close();
                    paste.Show(); Pump();
                    paste.Close();
                }
            });
        }
    }
}
