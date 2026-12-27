using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Text;
using System.IO;
using System.Linq;
using System.Threading;
using System.Windows.Forms;

namespace SkyPractice
{
    internal static class Program
    {
        [STAThread]
        static void Main()
        {
            using (var mutex = new Mutex(false, "Local\\SkyPractice.Windows.Preview"))
            {
                if (!mutex.WaitOne(0, false))
                {
                    MessageBox.Show("云间练琴已在运行，请从任务栏打开曲库。", "云间练琴");
                    return;
                }
                try
                {
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    Application.Run(new MainWindow(new Store(Store.DefaultPath)));
                }
                catch (Exception ex) { MessageBox.Show(ex.Message, "云间练琴无法启动", MessageBoxButtons.OK, MessageBoxIcon.Error); }
                finally { mutex.ReleaseMutex(); }
            }
        }
    }

    internal sealed class MainWindow : Form
    {
        static readonly double[] SpeedPresets = new[] { 0.25, 0.5, 0.6, 0.75, 0.85, 1.0, 1.15, 1.25, 1.5 };
        static readonly double[] CycleSpeeds = new[] { 0.25, 0.5, 0.75, 1.0, 1.25, 1.5 };

        readonly Store store;
        readonly Settings settings;
        readonly AudioEngine audio;
        readonly List<Song> builtIn;
        readonly List<Song> imports;
        readonly System.Windows.Forms.Timer timer;
        readonly Stopwatch clock = Stopwatch.StartNew();
        readonly DataGridView library;
        readonly TextBox search;
        readonly CheckBox singles;
        readonly Label status;
        readonly Label time;
        readonly Label current;
        readonly TrackBar progress;
        readonly ComboBox screens;
        readonly ComboBox speedBox;
        readonly ComboBox diffBox;
        readonly ComboBox visualBox;
        readonly ComboBox soundBox;
        readonly ComboBox transposeBox;
        readonly ComboBox skinBox;
        readonly ComboBox labelBox;
        readonly CheckBox loopBox;
        readonly CheckBox countdownBox;
        readonly CheckBox prelightBox;
        readonly Button abButton;
        readonly Button auditionButton;
        readonly Button play;
        readonly Button start;
        readonly Button lockLayout;
        readonly List<int> registered = new List<int>();
        VirtualPadWindow virtualPad;
        Player auditionPlayer;
        double auditionElapsedMs;
        int lastCountdownNumber;
        bool refreshing, filtering, overlaysVisible, closing, refreshingScreens, syncingControls;
        bool restorePlayingAfterSeek;
        bool seeking;
        long previousTick;
        Screen targetScreen;

        public Player Player { get; private set; }
        public GuideWindow Guide { get; private set; }
        public ScoreWindow Score { get; private set; }
        public FloatingControls Floating { get; private set; }
        public Settings CurrentSettings { get { return settings; } }

        public MainWindow(Store store)
        {
            this.store = store;
            settings = store.LoadSettings();
            audio = new AudioEngine();
            ApplyAudioSettings();
            builtIn = Songs.BuiltIn();
            imports = store.LoadImports();
            var song = AllSongs().FirstOrDefault(s => s.Id == settings.SelectedId) ?? builtIn.FirstOrDefault();
            Player = new Player(song)
            {
                Speed = settings.Speed,
                Loop = settings.Loop,
                Difficulty = Songs.ParseDifficulty(settings.Difficulty),
                UseCountdown = settings.Countdown
            };

            Text = "云间练琴 · Windows 悬浮练琴助手 v0.2.0";
            Font = new Font("Microsoft YaHei UI", 9);
            AutoScaleMode = AutoScaleMode.Dpi;
            AutoScaleDimensions = new SizeF(96, 96);
            ClientSize = new Size(1020, 700);
            MinimumSize = new Size(860, 580);
            StartPosition = FormStartPosition.CenterScreen;
            BackColor = Color.White;
            ForeColor = Theme.Ink;

            var root = new TableLayoutPanel { Dock = DockStyle.Fill, Padding = new Padding(18, 10, 18, 8), ColumnCount = 1, RowCount = 8 };
            foreach (float height in new[] { 46f, 44f, 40f, -1f, 42f, 40f, 38f, 24f })
                root.RowStyles.Add(height < 0 ? new RowStyle(SizeType.Percent, 100) : new RowStyle(SizeType.Absolute, height));
            Controls.Add(root);

            // Row 0: Header
            var headerPanel = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 2, Margin = new Padding(0) };
            headerPanel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 55));
            headerPanel.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 45));
            var heading = new Label
            {
                Text = "云间练琴 · SkyPractice",
                Font = new Font(Font.FontFamily, 17, FontStyle.Bold),
                Dock = DockStyle.Fill,
                TextAlign = ContentAlignment.MiddleLeft,
                ForeColor = Theme.Ink
            };
            var subtitle = new Label
            {
                Text = "透明星环HUD · 瀑布流 · 内置多音色 · SPZ1跨端秒传 · 虚拟琴房",
                Font = new Font(Font.FontFamily, 8.5f),
                Dock = DockStyle.Fill,
                TextAlign = ContentAlignment.MiddleRight,
                ForeColor = Theme.Muted
            };
            headerPanel.Controls.Add(heading, 0, 0);
            headerPanel.Controls.Add(subtitle, 1, 0);
            root.Controls.Add(headerPanel, 0, 0);

            // Row 1: Primary Commands
            var commands = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Margin = new Padding(0) };
            start = MakeActionButton("开始练习", Theme.Accent, Color.White, 86, delegate { ShowOverlay(); WindowState = FormWindowState.Minimized; });
            commands.Controls.Add(start);
            commands.Controls.Add(MakeActionButton("粘贴文字谱/SPZ1", Color.FromArgb(30, 64, 96), Color.White, 128, OpenQuickPaste));
            commands.Controls.Add(MakeActionButton("复制SPZ1码", Color.FromArgb(236, 244, 246), Theme.Ink, 96, CopySpzCode));
            commands.Controls.Add(MakeActionButton("虚拟琴房", Color.FromArgb(168, 92, 50), Color.White, 78, OpenVirtualPad));
            auditionButton = MakeActionButton("试听", Color.FromArgb(236, 244, 246), Theme.Ink, 50, ToggleAudition);
            commands.Controls.Add(auditionButton);

            lockLayout = Theme.Icon("\uE785", "锁定 / 编辑布局 · Ctrl+Alt+L", ToggleLock);
            commands.Controls.Add(lockLayout);
            commands.Controls.Add(Theme.Icon("\uE890", "显示 / 隐藏悬浮窗 · Ctrl+Alt+H", ToggleOverlays));
            commands.Controls.Add(Theme.Icon("\uE8A5", "显示 / 隐藏简谱", ToggleScore));
            commands.Controls.Add(Theme.Icon("\uE713", "自定义琴键标签", EditKeys));
            commands.Controls.Add(Theme.Icon("\uE777", "重置当前屏幕布局", ResetLayout));
            commands.Controls.Add(Theme.Icon("\uE8B5", "导入本地曲谱文件 (JSON/TXT/SPZ1)", Import));
            commands.Controls.Add(Theme.Icon("\uE74E", "导出用户曲库", Export));
            commands.Controls.Add(Theme.Icon("\uE74D", "删除选中的导入曲目", Delete));
            root.Controls.Add(commands, 0, 1);

            // Row 2: Search + Filters + HUD Appearance
            var filters = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Margin = new Padding(0) };
            search = new TextBox { Width = 148, Margin = new Padding(0, 6, 6, 0), AccessibleName = "搜索曲名或制谱者" };
            Theme.Tip(search, "搜索曲名或制谱者");
            search.TextChanged += delegate { Filter(); };
            singles = new CheckBox { Text = "仅单键", AutoSize = true, Margin = new Padding(0, 8, 6, 0) };
            singles.CheckedChanged += delegate { Filter(); };
            filters.Controls.Add(search);
            filters.Controls.Add(singles);

            screens = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 132, Margin = new Padding(0, 5, 5, 0) };
            Screen[] monitors = Screen.AllScreens;
            foreach (var screen in monitors)
                screens.Items.Add(screen.DeviceName + " " + screen.Bounds.Width + "×" + screen.Bounds.Height);
            targetScreen = Screen.PrimaryScreen;
            screens.SelectedIndex = Math.Max(0, Array.FindIndex(monitors, s => s.DeviceName == targetScreen.DeviceName));
            screens.SelectedIndexChanged += delegate
            {
                if (refreshingScreens || screens.SelectedIndex < 0) return;
                SaveLayouts();
                targetScreen = Screen.AllScreens[screens.SelectedIndex];
                if (Guide != null) { Player.Pause(); ApplyLayouts(); SetLocked(false); }
            };
            Theme.Tip(screens, "悬浮窗所在屏幕");
            filters.Controls.Add(screens);

            visualBox = MakeCombo(new[] { "星环缩圈", "治愈瀑布流" }, 84, "悬浮提示视图", delegate
            {
                settings.VisualMode = visualBox.SelectedIndex == 1 ? "Waterfall" : "Approach";
                SaveSettings();
                Render();
            });
            skinBox = MakeCombo(new[] { "云海星光", "霞谷暗夜" }, 76, "悬浮皮肤主题", delegate
            {
                settings.Skin = skinBox.SelectedIndex == 1 ? "Dusk" : "Starlight";
                SaveSettings();
                Render();
            });
            labelBox = MakeCombo(new[] { "PC键位", "简谱1-7", "数字1-15", "极简光点" }, 76, "琴键显示标签", delegate
            {
                string[] modes = { "KeyLabels", "Solfege", "Numbers", "Minimal" };
                settings.LabelMode = modes[Math.Max(0, Math.Min(3, labelBox.SelectedIndex))];
                SaveSettings();
                Render();
            });
            countdownBox = new CheckBox { Text = "倒计时", AutoSize = true, Margin = new Padding(4, 8, 4, 0) };
            Theme.Tip(countdownBox, "播放前 3-2-1 倒计时");
            countdownBox.CheckedChanged += delegate
            {
                if (syncingControls) return;
                settings.Countdown = countdownBox.Checked;
                Player.UseCountdown = settings.Countdown;
                SaveSettings();
            };
            prelightBox = new CheckBox { Text = "黄色预告", AutoSize = true, Margin = new Padding(2, 8, 0, 0) };
            Theme.Tip(prelightBox, "下一音黄色预告边框与星环，默认关闭（哪里亮了点哪里）");
            prelightBox.CheckedChanged += delegate
            {
                if (syncingControls) return;
                settings.ShowPrelight = prelightBox.Checked;
                SaveSettings();
                Render();
            };
            filters.Controls.Add(visualBox);
            filters.Controls.Add(skinBox);
            filters.Controls.Add(labelBox);
            filters.Controls.Add(countdownBox);
            filters.Controls.Add(prelightBox);
            root.Controls.Add(filters, 0, 2);

            // Row 3: Song Library DataGridView (newly imported pinned at top + difficulty stars)
            library = new DataGridView
            {
                Dock = DockStyle.Fill,
                BorderStyle = BorderStyle.None,
                BackgroundColor = Color.White,
                ReadOnly = true,
                AllowUserToAddRows = false,
                AllowUserToDeleteRows = false,
                AllowUserToResizeRows = false,
                AutoGenerateColumns = false,
                MultiSelect = false,
                SelectionMode = DataGridViewSelectionMode.FullRowSelect,
                RowHeadersVisible = false,
                EnableHeadersVisualStyles = false,
                CellBorderStyle = DataGridViewCellBorderStyle.SingleHorizontal,
                GridColor = Theme.Surface,
                ColumnHeadersHeight = 32,
                ColumnHeadersHeightSizeMode = DataGridViewColumnHeadersHeightSizeMode.DisableResizing
            };
            library.DefaultCellStyle.Font = Font;
            library.DefaultCellStyle.SelectionBackColor = Color.FromArgb(222, 242, 237);
            library.DefaultCellStyle.SelectionForeColor = Theme.Ink;
            library.DefaultCellStyle.Padding = new Padding(6, 0, 0, 0);
            library.ColumnHeadersDefaultCellStyle.BackColor = Theme.Surface;
            library.ColumnHeadersDefaultCellStyle.ForeColor = Theme.Muted;
            library.ColumnHeadersDefaultCellStyle.Font = Font;
            library.RowTemplate.Height = 35;
            library.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "曲名", AutoSizeMode = DataGridViewAutoSizeColumnMode.Fill, FillWeight = 38 });
            library.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "制谱者", AutoSizeMode = DataGridViewAutoSizeColumnMode.Fill, FillWeight = 22 });
            var starCol = new DataGridViewTextBoxColumn { HeaderText = "难度", Width = 86 };
            starCol.DefaultCellStyle.ForeColor = Color.FromArgb(204, 138, 22);
            library.Columns.Add(starCol);
            library.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "类型", Width = 58 });
            library.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "时长", Width = 62 });
            library.Columns.Add(new DataGridViewTextBoxColumn { HeaderText = "来源", Width = 68 });
            foreach (DataGridViewColumn column in library.Columns) column.SortMode = DataGridViewColumnSortMode.NotSortable;
            library.SelectionChanged += delegate
            {
                if (filtering || library.SelectedRows.Count == 0) return;
                SelectSong((Song)library.SelectedRows[0].Tag);
            };
            library.CellDoubleClick += delegate(object sender, DataGridViewCellEventArgs e) { if (e.RowIndex >= 0) TogglePlay(); };
            root.Controls.Add(library, 0, 3);

            // Row 4: Playback Transport & Practice Controls
            var transport = new FlowLayoutPanel { Dock = DockStyle.Fill, WrapContents = false, Margin = new Padding(0) };
            transport.Controls.Add(Theme.Icon("\uE72C", "回到开头 · Ctrl+Alt+R", delegate { Seek(0); }));
            transport.Controls.Add(Theme.Icon("\uE892", "后退 2 秒 · Ctrl+Alt+Left", delegate { Seek(Player.Position - 2000); }));
            play = Theme.Icon("\uE768", "播放 / 暂停 · Ctrl+Alt+P", TogglePlay);
            transport.Controls.Add(play);
            transport.Controls.Add(Theme.Icon("\uE893", "前进 2 秒 · Ctrl+Alt+Right", delegate { Seek(Player.Position + 2000); }));

            speedBox = MakeCombo(SpeedPresets.Select(v => v.ToString("0.##") + "×").ToArray(), 72, "播放倍速 (0.25×~1.5×)", delegate
            {
                if (speedBox.SelectedIndex >= 0)
                {
                    Player.Speed = SpeedPresets[speedBox.SelectedIndex];
                    settings.Speed = Player.Speed;
                    SaveSettings();
                    Render();
                }
            });
            transport.Controls.Add(speedBox);

            loopBox = new CheckBox { Text = "单曲循环", AutoSize = true, Checked = settings.Loop, Margin = new Padding(4, 9, 8, 0) };
            loopBox.CheckedChanged += delegate
            {
                if (syncingControls) return;
                Player.Loop = loopBox.Checked;
                settings.Loop = loopBox.Checked;
                SaveSettings();
            };
            transport.Controls.Add(loopBox);

            abButton = MakeActionButton("A-B循环", Color.FromArgb(236, 244, 246), Theme.Ink, 78, CycleAbLoop);
            abButton.Height = 28;
            abButton.Margin = new Padding(2, 5, 8, 0);
            Theme.Tip(abButton, "点击一次设A点，再点设B点区间循环，第三次清除");
            transport.Controls.Add(abButton);

            diffBox = MakeCombo(new[] { "原谱", "单指旋律", "双手精简" }, 86, "智能简化", delegate
            {
                string[] modes = { "Full", "MelodyOnly", "TwoHand" };
                settings.Difficulty = modes[Math.Max(0, Math.Min(2, diffBox.SelectedIndex))];
                Player.Difficulty = Songs.ParseDifficulty(settings.Difficulty);
                SaveSettings();
                Render();
            });
            soundBox = MakeCombo(new[] { "静音", "高音钢琴", "空灵竖琴", "木质卡林巴" }, 96, "内置合成音色", delegate
            {
                string[] insts = { "Off", "Piano", "Harp", "Kalimba" };
                settings.Instrument = insts[Math.Max(0, Math.Min(3, soundBox.SelectedIndex))];
                ApplyAudioSettings();
                SaveSettings();
                Render();
            });
            transposeBox = MakeCombo(Enumerable.Range(0, 12).Select(t => "调式 " + AudioEngine.TransposeLabel(t)).ToArray(), 76, "12调移调", delegate
            {
                settings.Transpose = Math.Max(0, Math.Min(11, transposeBox.SelectedIndex));
                ApplyAudioSettings();
                SaveSettings();
            });
            transport.Controls.Add(diffBox);
            transport.Controls.Add(soundBox);
            transport.Controls.Add(transposeBox);
            root.Controls.Add(transport, 0, 4);

            // Row 5: Current song & Progress bar
            var progressRow = new TableLayoutPanel { Dock = DockStyle.Fill, ColumnCount = 3, Margin = new Padding(0) };
            progressRow.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 190));
            progressRow.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 100));
            progressRow.ColumnStyles.Add(new ColumnStyle(SizeType.Absolute, 118));
            current = new Label { Dock = DockStyle.Fill, AutoEllipsis = true, TextAlign = ContentAlignment.MiddleLeft, Font = new Font(Font.FontFamily, 9f, FontStyle.Bold) };
            progress = new TrackBar { Dock = DockStyle.Fill, TickStyle = TickStyle.None, Maximum = 10000, AutoSize = false, Margin = new Padding(0) };
            progress.MouseDown += delegate { seeking = true; restorePlayingAfterSeek = Player.Playing; Player.Pause(); };
            progress.MouseUp += delegate { seeking = false; previousTick = clock.ElapsedMilliseconds; if (restorePlayingAfterSeek && !Player.Playing) Player.Toggle(); };
            progress.Scroll += delegate { if (!refreshing && Player.Song != null) Seek(progress.Value / 10000.0 * Player.Song.Duration); };
            time = new Label { Dock = DockStyle.Fill, TextAlign = ContentAlignment.MiddleRight, ForeColor = Theme.Muted };
            progressRow.Controls.Add(current, 0, 0);
            progressRow.Controls.Add(progress, 1, 0);
            progressRow.Controls.Add(time, 2, 0);
            root.Controls.Add(progressRow, 0, 5);

            // Row 6: Quick shortcut tip bar
            var tips = new Label
            {
                Dock = DockStyle.Fill,
                ForeColor = Theme.Muted,
                Font = new Font(Font.FontFamily, 8.25f),
                TextAlign = ContentAlignment.MiddleLeft,
                Text = "全局快捷键：Ctrl+Alt+P 播放/暂停 · Ctrl+Alt+L 锁定/编辑 · Ctrl+Alt+H 显隐悬浮窗 · Ctrl+Alt+←/→ 快退/快进 · Ctrl+Alt+R 回到开头"
            };
            root.Controls.Add(tips, 0, 6);

            // Row 7: Status bar
            status = new Label { Dock = DockStyle.Fill, ForeColor = Theme.Accent, AutoEllipsis = true, TextAlign = ContentAlignment.MiddleLeft };
            root.Controls.Add(status, 0, 7);

            SyncControlValues();

            timer = new System.Windows.Forms.Timer { Interval = 16 };
            timer.Tick += OnTick;
            Filter();
            Render();

            Shown += delegate
            {
                RegisterKeys();
                previousTick = clock.ElapsedMilliseconds;
                timer.Start();
                if (store.Warning != null) status.Text = store.Warning;
            };
            FormClosing += delegate
            {
                closing = true;
                timer.Stop();
                StopAudition();
                SaveLayouts();
                SaveSettings();
                if (virtualPad != null && !virtualPad.IsDisposed) virtualPad.Close();
                if (Guide != null) Guide.Close();
                if (Score != null) Score.Close();
                if (Floating != null) Floating.Close();
            };
            FormClosed += delegate
            {
                foreach (int id in registered) Native.UnregisterHotKey(Handle, id);
                timer.Dispose();
                audio.Dispose();
            };
            Microsoft.Win32.SystemEvents.DisplaySettingsChanged += DisplayChanged;
            Disposed += delegate { Microsoft.Win32.SystemEvents.DisplaySettingsChanged -= DisplayChanged; };
        }

        Button MakeActionButton(string text, Color back, Color fore, int width, Action onClick)
        {
            var btn = new Button
            {
                Text = text,
                Width = width,
                Height = 32,
                FlatStyle = FlatStyle.Flat,
                BackColor = back,
                ForeColor = fore,
                Margin = new Padding(0, 3, 6, 3),
                Cursor = Cursors.Hand,
                Font = new Font("Microsoft YaHei UI", 8.8f, FontStyle.Bold)
            };
            btn.FlatAppearance.BorderSize = 0;
            btn.Click += delegate { onClick(); };
            return btn;
        }

        ComboBox MakeCombo(string[] items, int width, string tip, Action onChange)
        {
            var box = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = width, Margin = new Padding(0, 5, 6, 0) };
            foreach (string item in items) box.Items.Add(item);
            box.SelectedIndexChanged += delegate { if (!syncingControls) onChange(); };
            Theme.Tip(box, tip);
            return box;
        }

        void SyncControlValues()
        {
            syncingControls = true;
            int speedIdx = 0;
            double bestDiff = Double.MaxValue;
            for (int i = 0; i < SpeedPresets.Length; i++)
            {
                double d = Math.Abs(SpeedPresets[i] - Player.Speed);
                if (d < bestDiff) { bestDiff = d; speedIdx = i; }
            }
            speedBox.SelectedIndex = speedIdx;
            loopBox.Checked = Player.Loop;
            countdownBox.Checked = settings.Countdown;
            prelightBox.Checked = settings.ShowPrelight;
            visualBox.SelectedIndex = settings.VisualMode == "Waterfall" ? 1 : 0;
            skinBox.SelectedIndex = settings.Skin == "Dusk" ? 1 : 0;
            diffBox.SelectedIndex = settings.Difficulty == "MelodyOnly" ? 1 : settings.Difficulty == "TwoHand" ? 2 : 0;
            soundBox.SelectedIndex = settings.Instrument == "Off" ? 0 : settings.Instrument == "Harp" ? 2 : settings.Instrument == "Kalimba" ? 3 : 1;
            transposeBox.SelectedIndex = Math.Max(0, Math.Min(11, settings.Transpose));
            labelBox.SelectedIndex = settings.LabelMode == "Solfege" ? 1 : settings.LabelMode == "Numbers" ? 2 : settings.LabelMode == "Minimal" ? 3 : 0;
            syncingControls = false;
        }

        void ApplyAudioSettings()
        {
            audio.Instrument = AudioEngine.ParseInstrument(settings.Instrument);
            audio.Transpose = settings.Transpose;
        }

        void OnTick(object sender, EventArgs e)
        {
            long now = clock.ElapsedMilliseconds;
            double dt = Math.Max(0, now - previousTick);
            previousTick = now;

            // Main player advance + live synth audio
            if (Player.IsCountingDown)
            {
                int num = Player.CountdownNumber;
                if (num != lastCountdownNumber && num > 0)
                {
                    lastCountdownNumber = num;
                    if (settings.Instrument != "Off") audio.PlayClick(num == 1);
                }
            }
            else lastCountdownNumber = 0;

            Player.Advance(dt);
            int[] triggered = Player.ConsumeTriggeredKeys();
            if (triggered.Length > 0 && settings.Instrument != "Off")
                audio.PlayChord(triggered);

            // Library 4-second audition player
            if (auditionPlayer != null)
            {
                auditionPlayer.Advance(dt);
                auditionElapsedMs += dt;
                int[] previewKeys = auditionPlayer.ConsumeTriggeredKeys();
                if (previewKeys.Length > 0)
                {
                    if (audio.Instrument == InstrumentKind.Off) audio.Instrument = InstrumentKind.Piano;
                    audio.PlayChord(previewKeys);
                }
                if (auditionElapsedMs >= 4500 || !auditionPlayer.Playing)
                    StopAudition();
            }

            Render();
        }

        IEnumerable<Song> AllSongs()
        {
            // Newly imported songs stay pinned at the top of the library
            return imports.Concat(builtIn);
        }

        void Filter()
        {
            if (library == null) return;
            filtering = true;
            library.Rows.Clear();
            string query = search.Text.Trim();
            foreach (var song in AllSongs().Where(s => (!singles.Checked || s.Single) &&
                (query.Length == 0 || s.Title.IndexOf(query, StringComparison.CurrentCultureIgnoreCase) >= 0 ||
                s.Author.IndexOf(query, StringComparison.CurrentCultureIgnoreCase) >= 0)))
            {
                int stars = Songs.DifficultyStars(song);
                int row = library.Rows.Add(
                    song.Title,
                    song.Author,
                    Songs.StarsText(stars),
                    song.Single ? "单键" : "和弦",
                    Theme.Time(song.Duration),
                    song.Imported ? "我的导入" : "内置");
                library.Rows[row].Tag = song;
            }
            library.ClearSelection();
            foreach (DataGridViewRow row in library.Rows)
            {
                if (Player.Song != null && ((Song)row.Tag).Id == Player.Song.Id)
                {
                    row.Selected = true;
                    library.CurrentCell = row.Cells[0];
                    break;
                }
            }
            filtering = false;
            status.Text = "共 " + library.Rows.Count + " 首曲谱（导入 " + imports.Count + " 首 · 内置 " + builtIn.Count + " 首）";
        }

        public void SelectSong(Song song)
        {
            if (song == null || Player.Song == song) return;
            StopAudition();
            Player.Select(song);
            settings.SelectedId = song.Id;
            SaveSettings();
            previousTick = clock.ElapsedMilliseconds;
            Render();
        }

        public void TogglePlay()
        {
            StopAudition();
            if (Guide != null && !Guide.Locked) SetLocked(true);
            previousTick = clock.ElapsedMilliseconds;
            lastCountdownNumber = 0;
            Player.Toggle();
            Render();
        }

        public void Seek(double position)
        {
            Player.Seek(position);
            previousTick = clock.ElapsedMilliseconds;
            Render();
        }

        void CycleSpeed()
        {
            int next = 0;
            for (int i = 0; i < CycleSpeeds.Length; i++)
                if (CycleSpeeds[i] > Player.Speed + 0.02) { next = i; break; }
            Player.Speed = CycleSpeeds[next];
            settings.Speed = Player.Speed;
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void CycleAbLoop()
        {
            if (Player.Song == null) return;
            if (!Player.LoopA.HasValue)
            {
                Player.SetLoopA();
                status.Text = "已设 A 点：" + Theme.Time(Player.LoopA.Value) + "（再次点击设 B 点）";
            }
            else if (!Player.LoopB.HasValue)
            {
                Player.SetLoopB();
                status.Text = "A-B 区间循环：" + Theme.Time(Player.LoopA.Value) + " ~ " + Theme.Time(Player.LoopB.Value);
            }
            else
            {
                Player.ClearLoop();
                status.Text = "已清除 A-B 区间循环";
            }
            Render();
        }

        void CycleDifficulty()
        {
            settings.Difficulty = settings.Difficulty == "Full" ? "MelodyOnly"
                : settings.Difficulty == "MelodyOnly" ? "TwoHand" : "Full";
            Player.Difficulty = Songs.ParseDifficulty(settings.Difficulty);
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void CycleVisualMode()
        {
            settings.VisualMode = settings.VisualMode == "Approach" ? "Waterfall" : "Approach";
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void CycleInstrument()
        {
            settings.Instrument = settings.Instrument == "Off" ? "Piano"
                : settings.Instrument == "Piano" ? "Harp"
                : settings.Instrument == "Harp" ? "Kalimba" : "Off";
            ApplyAudioSettings();
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void CycleLabelMode()
        {
            settings.LabelMode = settings.LabelMode == "KeyLabels" ? "Solfege"
                : settings.LabelMode == "Solfege" ? "Numbers"
                : settings.LabelMode == "Numbers" ? "Minimal" : "KeyLabels";
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void ToggleSkin()
        {
            settings.Skin = settings.Skin == "Starlight" ? "Dusk" : "Starlight";
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void TogglePrelight()
        {
            settings.ShowPrelight = !settings.ShowPrelight;
            SyncControlValues();
            SaveSettings();
            Render();
        }

        void ToggleAudition()
        {
            if (auditionPlayer != null) { StopAudition(); return; }
            if (Player.Song == null) return;
            Player.Pause();
            auditionPlayer = new Player(Player.Song) { Speed = 1.0, Difficulty = Player.Difficulty };
            auditionPlayer.Toggle();
            auditionElapsedMs = 0;
            auditionButton.Text = "停听";
            auditionButton.BackColor = Color.FromArgb(224, 152, 46);
            auditionButton.ForeColor = Color.White;
            status.Text = "正在试听：" + Player.Song.Title + "（前 4.5 秒）";
        }

        void StopAudition()
        {
            if (auditionPlayer == null) return;
            auditionPlayer = null;
            auditionElapsedMs = 0;
            ApplyAudioSettings();
            if (auditionButton != null && !auditionButton.IsDisposed)
            {
                auditionButton.Text = "试听";
                auditionButton.BackColor = Color.FromArgb(236, 244, 246);
                auditionButton.ForeColor = Theme.Ink;
            }
        }

        void Render()
        {
            if (closing || play == null) return;
            play.Text = Player.Playing ? "\uE769" : "\uE768";
            current.Text = Player.Song == null ? "暂无曲目" : Player.Song.Title;
            time.Text = Theme.Time(Player.Position) + " / " + Theme.Time(Player.Song == null ? 0 : Player.Song.Duration);
            abButton.Text = Player.HasAbLoop ? "清除A-B" : Player.LoopA.HasValue ? "设B点" : "A-B循环";
            abButton.BackColor = Player.HasAbLoop ? Color.FromArgb(226, 168, 56) : Player.LoopA.HasValue ? Theme.Accent : Color.FromArgb(236, 244, 246);
            abButton.ForeColor = Player.HasAbLoop || Player.LoopA.HasValue ? Color.White : Theme.Ink;

            refreshing = true;
            if (!seeking)
                progress.Value = Player.Song == null ? 0 : Math.Max(0, Math.Min(10000, (int)(Player.Position / Player.Song.Duration * 10000)));
            refreshing = false;

            if (Guide != null && overlaysVisible)
            {
                Guide.RenderLayered();
                if (Score.Visible) Score.RenderLayered();
                Floating.Render(Player, Guide.Locked, settings);
            }
        }

        public void ShowOverlay()
        {
            if (Guide == null)
            {
                Guide = new GuideWindow(Player, delegate { return settings; });
                Score = new ScoreWindow(Player, delegate { return settings; });
                Floating = new FloatingControls(new FloatingControlActions
                {
                    Play = TogglePlay,
                    LockLayout = ToggleLock,
                    Library = ShowLibrary,
                    Hide = ToggleOverlays,
                    Score = ToggleScore,
                    Exit = Close,
                    CycleSpeed = CycleSpeed,
                    CycleAbLoop = CycleAbLoop,
                    CycleDifficulty = CycleDifficulty,
                    CycleVisualMode = CycleVisualMode,
                    CycleInstrument = CycleInstrument,
                    CycleLabelMode = CycleLabelMode,
                    ToggleSkin = ToggleSkin,
                    TogglePrelight = TogglePrelight
                });
                Guide.LayoutEdited += SaveLayouts;
                Score.LayoutEdited += SaveLayouts;
                Floating.LayoutEdited += SaveLayouts;
                Floating.Seek += delegate(double value)
                {
                    if (value == -1) Seek(Player.Position - 2000);
                    else if (value == -2) Seek(Player.Position + 2000);
                    else if (Player.Song != null) Seek(value * Player.Song.Duration);
                };
                ApplyLayouts();
                SetLocked(false);
            }
            overlaysVisible = true;
            Guide.Show();
            if (settings.ScoreVisible) Score.Show();
            Floating.Show();
            start.Text = "显示悬浮窗";
            Render();
        }

        void ShowLibrary() { Show(); WindowState = FormWindowState.Normal; Activate(); }

        public void ToggleLock()
        {
            if (Guide == null) { ShowOverlay(); return; }
            if (!overlaysVisible) ShowOverlay();
            SetLocked(!Guide.Locked);
        }

        public void SetLocked(bool locked)
        {
            if (Guide == null) return;
            if (!locked) Player.Pause();
            Guide.SetLocked(locked);
            Score.SetLocked(locked);
            lockLayout.Text = locked ? "\uE72E" : "\uE785";
            Render();
        }

        public void ToggleOverlays()
        {
            if (Guide == null || !overlaysVisible) { ShowOverlay(); return; }
            Player.Pause();
            overlaysVisible = false;
            Guide.Hide();
            Score.Hide();
            Floating.Hide();
            Render();
        }

        void ToggleScore()
        {
            settings.ScoreVisible = !settings.ScoreVisible;
            if (Score != null) { if (settings.ScoreVisible && overlaysVisible) Score.Show(); else Score.Hide(); }
            SaveSettings();
            Render();
        }

        string LayoutKey(string name)
        {
            return targetScreen.DeviceName + ":" + targetScreen.Bounds.Width + "x" + targetScreen.Bounds.Height + ":" + name;
        }

        Rectangle Fit(Rectangle bounds, Size minimum)
        {
            var area = targetScreen.WorkingArea;
            bounds.Width = Math.Min(area.Width, Math.Max(minimum.Width, bounds.Width));
            bounds.Height = Math.Min(area.Height, Math.Max(minimum.Height, bounds.Height));
            bounds.X = Math.Max(area.Left, Math.Min(area.Right - bounds.Width, bounds.X));
            bounds.Y = Math.Max(area.Top, Math.Min(area.Bottom - bounds.Height, bounds.Y));
            return bounds;
        }

        void Apply(Form form, string name, Rectangle fallback)
        {
            LayoutState saved;
            Rectangle bounds = settings.Layouts.TryGetValue(LayoutKey(name), out saved) && saved != null ?
                new Rectangle(saved.X, saved.Y, saved.Width, saved.Height) : fallback;
            form.StartPosition = FormStartPosition.Manual;
            form.Bounds = Fit(bounds, form.MinimumSize);
        }

        void ApplyLayouts()
        {
            Rectangle area = targetScreen.WorkingArea;
            int width = Math.Min(680, (int)(area.Width * 0.54));
            int height = Math.Min(360, (int)(area.Height * 0.48));
            Apply(Guide, "guide", new Rectangle(area.Left + (area.Width - width) / 2, area.Top + (int)(area.Height * 0.30), width, height));
            Apply(Score, "score", new Rectangle(area.Left + 24, area.Bottom - 168, Math.Min(740, area.Width - 48), 132));
            Apply(Floating, "controls", new Rectangle(area.Right - Floating.Width - 24, area.Top + 24, Floating.Width, Floating.Height));
        }

        public void SaveLayouts()
        {
            if (Guide == null) return;
            foreach (var pair in new[] { new KeyValuePair<string, Form>("guide", Guide),
                new KeyValuePair<string, Form>("score", Score), new KeyValuePair<string, Form>("controls", Floating) })
            {
                var b = pair.Value.Bounds;
                settings.Layouts[LayoutKey(pair.Key)] = new LayoutState { X = b.X, Y = b.Y, Width = b.Width, Height = b.Height };
            }
            SaveSettings();
        }

        void ResetLayout()
        {
            foreach (string name in new[] { "guide", "score", "controls" }) settings.Layouts.Remove(LayoutKey(name));
            if (Guide != null) { ApplyLayouts(); SetLocked(false); }
            SaveSettings();
        }

        void DisplayChanged(object sender, EventArgs e)
        {
            if (closing || !IsHandleCreated) return;
            BeginInvoke(new Action(delegate
            {
                if (closing) return;
                Player.Pause();
                string device = targetScreen.DeviceName;
                refreshingScreens = true;
                screens.Items.Clear();
                foreach (var monitor in Screen.AllScreens) screens.Items.Add(monitor.DeviceName + " " + monitor.Bounds.Width + "×" + monitor.Bounds.Height);
                targetScreen = Screen.AllScreens.FirstOrDefault(s => s.DeviceName == device) ?? Screen.PrimaryScreen;
                screens.SelectedIndex = Math.Max(0, Array.FindIndex(Screen.AllScreens, s => s.DeviceName == targetScreen.DeviceName));
                refreshingScreens = false;
                if (Guide != null) { ApplyLayouts(); SetLocked(false); }
            }));
        }

        void SaveSettings()
        {
            try { store.SaveSettings(settings); }
            catch (Exception ex) { if (status != null) status.Text = "设置未保存：" + ex.Message; }
        }

        void RegisterKeys()
        {
            int[] keys = { (int)Keys.P, (int)Keys.L, (int)Keys.H, (int)Keys.Left, (int)Keys.Right, (int)Keys.R };
            var failed = new List<string>();
            for (int i = 0; i < keys.Length; i++)
            {
                if (Native.RegisterHotKey(Handle, i + 1, 0x4003, (uint)keys[i])) registered.Add(i + 1);
                else failed.Add(((Keys)keys[i]).ToString());
            }
            if (failed.Count > 0) status.Text = "快捷键被占用：Ctrl+Alt+" + String.Join(" / ", failed) + "；可使用窗口按钮";
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x0312 && Player != null)
            {
                switch (m.WParam.ToInt32())
                {
                    case 1: if (Guide == null || !overlaysVisible) ShowOverlay(); TogglePlay(); break;
                    case 2: ToggleLock(); break;
                    case 3: ToggleOverlays(); break;
                    case 4: Seek(Player.Position - 1000); break;
                    case 5: Seek(Player.Position + 1000); break;
                    case 6: Seek(0); break;
                }
            }
            base.WndProc(ref m);
        }

        bool TryAddImportedSongs(List<Song> incoming, out int addedCount, out int duplicateCount, out string error)
        {
            addedCount = 0;
            duplicateCount = 0;
            error = null;
            var ids = new HashSet<string>(AllSongs().Select(s => Songs.ContentId(s.Events)));
            int noteCount = imports.Sum(s => s.Events.Count);
            var unique = new List<Song>();
            foreach (Song s in incoming)
            {
                string cid = Songs.ContentId(s.Events);
                if (ids.Contains(cid)) { duplicateCount++; continue; }
                if (noteCount + s.Events.Count > Songs.MaxLibraryNotes || imports.Count + unique.Count >= 500)
                {
                    error = "用户曲库达到上限（500 首 / 100,000 个音符）";
                    return false;
                }
                s.Id = cid;
                s.Imported = true;
                ids.Add(cid);
                noteCount += s.Events.Count;
                unique.Add(s);
            }
            if (unique.Count == 0) return true;
            var updated = new List<Song>(unique.Count + imports.Count);
            updated.AddRange(unique);
            updated.AddRange(imports);
            try
            {
                store.SaveImports(updated);
                imports.InsertRange(0, unique);
                addedCount = unique.Count;
                SelectSong(unique[0]);
                Filter();
                return true;
            }
            catch (Exception ex) { error = ex.Message; return false; }
        }

        void OpenQuickPaste()
        {
            StopAudition();
            Player.Pause();
            using (var dlg = new QuickPasteDialog(audio))
            {
                if (dlg.ShowDialog(this) != DialogResult.OK || dlg.ParsedSong == null) return;
                int added, dup;
                string err;
                if (!TryAddImportedSongs(new List<Song> { dlg.ParsedSong }, out added, out dup, out err))
                {
                    MessageBox.Show(this, err, "导入失败");
                    return;
                }
                if (added > 0) status.Text = "已导入并置顶「" + dlg.ParsedSong.Title + "」（" + dlg.ParsedSong.Events.Count + " 个音符）";
                else if (dup > 0)
                {
                    Song existing = AllSongs().FirstOrDefault(s => Songs.ContentId(s.Events) == Songs.ContentId(dlg.ParsedSong.Events));
                    if (existing != null) SelectSong(existing);
                    Filter();
                    status.Text = "曲库中已有相同曲谱，已自动选中";
                }
            }
        }

        void CopySpzCode()
        {
            if (Player.Song == null) { status.Text = "请先选择一首曲谱"; return; }
            try
            {
                string code = SpzCodec.EncodeCompact(Player.Song, Player.Song.Bpm);
                Clipboard.SetText(code);
                status.Text = "已复制 SPZ1 分享码（" + code.Length + " 字符）—— 可直接发给好友或粘贴到网站/Android！";
            }
            catch (Exception ex) { MessageBox.Show(this, ex.Message, "生成分享码失败"); }
        }

        void OpenVirtualPad()
        {
            StopAudition();
            Player.Pause();
            if (Player.Song == null) { status.Text = "请先选择一首曲谱"; return; }
            if (virtualPad != null && !virtualPad.IsDisposed)
            {
                virtualPad.LoadSong(Player.Song, Player.Difficulty);
                virtualPad.Activate();
                return;
            }
            virtualPad = new VirtualPadWindow(Player.Song, settings, audio, delegate { SyncControlValues(); SaveSettings(); Render(); });
            virtualPad.FormClosed += delegate { virtualPad = null; ApplyAudioSettings(); };
            virtualPad.Show(this);
        }

        void Import()
        {
            using (var dialog = new OpenFileDialog { Filter = "曲谱文件 (*.json;*.txt;*.spz;*.abc)|*.json;*.txt;*.spz;*.abc|所有文件 (*.*)|*.*", Multiselect = true })
            {
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                var added = new List<Song>();
                var errors = new List<string>();
                var ids = new HashSet<string>(AllSongs().Select(s => Songs.ContentId(s.Events)));
                int noteCount = imports.Sum(s => s.Events.Count), duplicates = 0;
                foreach (string path in dialog.FileNames)
                {
                    try
                    {
                        if (new FileInfo(path).Length > Songs.MaxFileBytes) throw new FormatException("单文件不能超过 2 MB");
                        string content = Songs.ReadTextFile(path);
                        var parsed = Songs.ParseAny(content, Path.GetFileNameWithoutExtension(path));
                        foreach (var song in parsed)
                        {
                            string cid = Songs.ContentId(song.Events);
                            if (ids.Contains(cid)) { duplicates++; continue; }
                            if (noteCount + song.Events.Count > Songs.MaxLibraryNotes || imports.Count + added.Count >= 500)
                                throw new FormatException("用户曲库达到上限（500 首 / 100,000 个音符）");
                            song.Id = cid;
                            song.Imported = true;
                            ids.Add(cid);
                            noteCount += song.Events.Count;
                            added.Add(song);
                        }
                    }
                    catch (Exception ex) { errors.Add(Path.GetFileName(path) + "：" + ex.Message); }
                }
                if (added.Count > 0)
                {
                    using (var preview = new ImportPreview(added))
                    {
                        if (preview.ShowDialog(this) != DialogResult.OK) return;
                        added = preview.Selected;
                    }
                    if (added.Count > 0)
                    {
                        var updated = new List<Song>(added.Count + imports.Count);
                        updated.AddRange(added);
                        updated.AddRange(imports);
                        try { store.SaveImports(updated); imports.InsertRange(0, added); SelectSong(added[0]); }
                        catch (Exception ex) { MessageBox.Show(this, ex.Message, "导入未保存"); return; }
                    }
                }
                Filter();
                status.Text = "已导入并置顶 " + added.Count + " 首，跳过 " + duplicates + " 首重复曲谱";
                if (errors.Count > 0) MessageBox.Show(this, String.Join(Environment.NewLine, errors.Take(12)), "部分文件未导入");
            }
        }

        void Export()
        {
            if (imports.Count == 0) { status.Text = "暂无导入曲目"; return; }
            using (var dialog = new SaveFileDialog { FileName = "SkyPractice.sky-pack.json", Filter = "SkyPractice 曲谱包|*.sky-pack.json" })
                if (dialog.ShowDialog(this) == DialogResult.OK)
                    try { File.WriteAllText(dialog.FileName, Songs.Export(imports), new System.Text.UTF8Encoding(false)); status.Text = "曲库已导出"; }
                    catch (Exception ex) { MessageBox.Show(this, ex.Message, "导出失败"); }
        }

        void Delete()
        {
            Song song = library.SelectedRows.Count == 0 ? null : library.SelectedRows[0].Tag as Song;
            if (song == null || !song.Imported) { status.Text = "请选择一首导入曲目"; return; }
            if (MessageBox.Show(this, "删除“" + song.Title + "”？", "删除曲目", MessageBoxButtons.YesNo, MessageBoxIcon.Question) != DialogResult.Yes) return;
            try
            {
                store.SaveImports(imports.Where(s => s != song));
                imports.Remove(song);
                SelectSong(AllSongs().FirstOrDefault());
                Filter();
            }
            catch (Exception ex) { MessageBox.Show(this, ex.Message, "删除未保存"); }
        }

        void EditKeys()
        {
            using (var dialog = new KeyEditor(settings.KeyLabels))
            {
                if (dialog.ShowDialog(this) == DialogResult.OK)
                {
                    settings.KeyLabels = dialog.Labels;
                    SaveSettings();
                    if (Guide != null) Guide.RenderLayered();
                }
            }
        }
    }

    internal sealed class QuickPasteDialog : Form
    {
        readonly AudioEngine audio;
        readonly TextBox titleBox;
        readonly NumericUpDown bpmBox;
        readonly TextBox inputBox;
        readonly Label infoLabel;
        readonly Label previewLabel;
        readonly Button pitchButton;
        readonly Button auditionBtn;
        readonly Button importBtn;
        readonly System.Windows.Forms.Timer auditionTimer;
        readonly Stopwatch watch = Stopwatch.StartNew();
        PitchMode pitchMode = PitchMode.Auto;
        Player previewPlayer;
        double previewElapsed;
        long lastTick;

        public Song ParsedSong { get; private set; }

        public QuickPasteDialog(AudioEngine audio)
        {
            this.audio = audio;
            Text = "粘贴文字谱 / SPZ1 分享码 · 一键识别导入";
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(680, 536);
            MinimumSize = new Size(620, 480);
            Font = new Font("Microsoft YaHei UI", 9.5f);
            BackColor = Color.FromArgb(248, 250, 252);

            var hint = new Label
            {
                Bounds = new Rectangle(18, 12, 644, 36),
                ForeColor = Theme.Muted,
                Font = new Font("Microsoft YaHei UI", 8.5f),
                Text = "直接粘贴：SPZ1 / SPZ1Z 分享码、B站/小红书数字简谱 (1-7 / +1 / (15) / [357])、光遇坐标 (A1-C5)、1-15数字、PC键位 (YUIOP / QWERT)、唱名 (do re mi / 哆来咪) 或 JSON 曲谱"
            };
            Controls.Add(hint);

            var topRow = new FlowLayoutPanel { Bounds = new Rectangle(18, 52, 644, 34), WrapContents = false };
            topRow.Controls.Add(new Label { Text = "曲名：", AutoSize = true, Margin = new Padding(0, 6, 4, 0) });
            titleBox = new TextBox { Width = 240, Text = "我的快速曲谱", Margin = new Padding(0, 3, 14, 0) };
            titleBox.TextChanged += delegate { ReParse(); };
            topRow.Controls.Add(titleBox);
            topRow.Controls.Add(new Label { Text = "BPM：", AutoSize = true, Margin = new Padding(0, 6, 4, 0) });
            bpmBox = new NumericUpDown { Minimum = 40, Maximum = 240, Value = 100, Width = 66, Margin = new Padding(0, 3, 14, 0) };
            bpmBox.ValueChanged += delegate { ReParse(); };
            topRow.Controls.Add(bpmBox);
            var pasteBtn = new Button
            {
                Text = "从剪贴板粘贴",
                Width = 114,
                Height = 28,
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(228, 238, 244),
                ForeColor = Theme.Ink,
                Cursor = Cursors.Hand
            };
            pasteBtn.FlatAppearance.BorderSize = 0;
            pasteBtn.Click += delegate
            {
                try { if (Clipboard.ContainsText()) inputBox.Text = Clipboard.GetText(); }
                catch { }
            };
            topRow.Controls.Add(pasteBtn);
            Controls.Add(topRow);

            inputBox = new TextBox
            {
                Bounds = new Rectangle(18, 92, 644, 240),
                Multiline = true,
                AcceptsReturn = true,
                ScrollBars = ScrollBars.Vertical,
                Font = new Font("Consolas", 10.5f),
                BackColor = Color.White
            };
            inputBox.TextChanged += delegate { ReParse(); };
            Controls.Add(inputBox);

            // Live parse summary & solfege preview
            var card = new Panel { Bounds = new Rectangle(18, 342, 644, 78), BackColor = Color.FromArgb(234, 244, 244) };
            infoLabel = new Label
            {
                Bounds = new Rectangle(12, 8, 620, 24),
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                ForeColor = Theme.Accent,
                Text = "等待粘贴曲谱内容..."
            };
            previewLabel = new Label
            {
                Bounds = new Rectangle(12, 34, 620, 36),
                Font = new Font("Segoe UI", 9.5f),
                ForeColor = Theme.Ink,
                Text = "提示：粘贴简谱后如果不确定高低音，点击下方「换一种音高读法」会立刻试听前 4 秒！"
            };
            card.Controls.Add(infoLabel);
            card.Controls.Add(previewLabel);
            Controls.Add(card);

            // Big Pitch Switch + 4s Audition + Import bar
            pitchButton = new Button
            {
                Text = "换一种音高读法（自动试听4秒）",
                Bounds = new Rectangle(18, 434, 248, 42),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(224, 152, 46),
                ForeColor = Color.White,
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                Cursor = Cursors.Hand,
                Enabled = false
            };
            pitchButton.FlatAppearance.BorderSize = 0;
            pitchButton.Click += delegate
            {
                pitchMode = pitchMode == PitchMode.SkyLow ? PitchMode.StandardMid
                    : pitchMode == PitchMode.StandardMid ? PitchMode.Index15
                    : PitchMode.SkyLow;
                ReParse();
                StartAudition();
            };
            Controls.Add(pitchButton);

            auditionBtn = new Button
            {
                Text = "试听前 4 秒",
                Bounds = new Rectangle(276, 434, 114, 42),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(30, 64, 96),
                ForeColor = Color.White,
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                Cursor = Cursors.Hand,
                Enabled = false
            };
            auditionBtn.FlatAppearance.BorderSize = 0;
            auditionBtn.Click += delegate
            {
                if (previewPlayer != null) StopAudition();
                else StartAudition();
            };
            Controls.Add(auditionBtn);

            importBtn = new Button
            {
                Text = "一键导入并选中",
                Bounds = new Rectangle(430, 434, 138, 42),
                FlatStyle = FlatStyle.Flat,
                BackColor = Theme.Accent,
                ForeColor = Color.White,
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                Cursor = Cursors.Hand,
                DialogResult = DialogResult.OK,
                Enabled = false
            };
            importBtn.FlatAppearance.BorderSize = 0;
            Controls.Add(importBtn);

            var cancelBtn = new Button
            {
                Text = "取消",
                Bounds = new Rectangle(578, 434, 84, 42),
                FlatStyle = FlatStyle.Flat,
                BackColor = Color.FromArgb(226, 232, 236),
                ForeColor = Theme.Ink,
                DialogResult = DialogResult.Cancel,
                Cursor = Cursors.Hand
            };
            cancelBtn.FlatAppearance.BorderSize = 0;
            Controls.Add(cancelBtn);

            AcceptButton = importBtn;
            CancelButton = cancelBtn;

            auditionTimer = new System.Windows.Forms.Timer { Interval = 16 };
            auditionTimer.Tick += delegate
            {
                if (previewPlayer == null) return;
                long now = watch.ElapsedMilliseconds;
                double dt = Math.Max(0, now - lastTick);
                lastTick = now;
                previewPlayer.Advance(dt);
                previewElapsed += dt;
                int[] keys = previewPlayer.ConsumeTriggeredKeys();
                if (keys.Length > 0)
                {
                    if (audio.Instrument == InstrumentKind.Off) audio.Instrument = InstrumentKind.Piano;
                    audio.PlayChord(keys);
                }
                if (previewElapsed >= 4000 || !previewPlayer.Playing) StopAudition();
            };

            Shown += delegate
            {
                try
                {
                    if (Clipboard.ContainsText())
                    {
                        string clip = Clipboard.GetText().Trim();
                        if (SpzCodec.ContainsSpz(clip)) inputBox.Text = clip;
                    }
                }
                catch { }
            };
            FormClosed += delegate { StopAudition(); auditionTimer.Dispose(); };
        }

        void ReParse()
        {
            StopAudition();
            string raw = inputBox.Text.Trim();
            if (raw.Length == 0)
            {
                ParsedSong = null;
                infoLabel.ForeColor = Theme.Muted;
                infoLabel.Text = "等待粘贴曲谱内容...";
                previewLabel.Text = "支持 6 大文字谱方言、SPZ1 分享码与 JSON 曲谱";
                pitchButton.Enabled = auditionBtn.Enabled = importBtn.Enabled = false;
                return;
            }
            try
            {
                string dialect;
                bool isText = false;
                if (SpzCodec.ContainsSpz(raw))
                {
                    ParsedSong = SpzCodec.Decode(raw);
                    dialect = "SPZ1 跨端分享码";
                }
                else if (raw.StartsWith("{") || raw.StartsWith("["))
                {
                    ParsedSong = Songs.Parse(raw, titleBox.Text.Trim())[0];
                    dialect = "JSON 曲谱";
                }
                else
                {
                    TextParseResult res = TextNotation.Parse(raw, titleBox.Text.Trim(), pitchMode, (int)bpmBox.Value);
                    ParsedSong = res.Song;
                    pitchMode = res.ResolvedPitchMode;
                    isText = true;
                    string pitchName = res.ResolvedPitchMode == PitchMode.SkyLow ? "低音起步(1=C4)"
                        : res.ResolvedPitchMode == PitchMode.StandardMid ? "中音起步(1=C5)"
                        : "15键直译(1-15)";
                    dialect = res.DetectedDialect + " · " + pitchName;
                }

                int stars = Songs.DifficultyStars(ParsedSong);
                infoLabel.ForeColor = Theme.Accent;
                infoLabel.Text = "✓ 已识别：" + dialect + " · " + ParsedSong.Events.Count + " 音符 · " + Theme.Time(ParsedSong.Duration) + " · " + Songs.StarsText(stars);
                previewLabel.Text = "前段简谱：" + String.Join("  ", ParsedSong.Events.Take(18).Select(n =>
                    n.Keys.Length == 1 ? Songs.SolfegeLabel(n.Keys[0])
                    : "(" + String.Join(" ", n.Keys.Select(Songs.SolfegeLabel)) + ")"));
                pitchButton.Enabled = isText;
                auditionBtn.Enabled = true;
                importBtn.Enabled = true;
            }
            catch (Exception ex)
            {
                ParsedSong = null;
                infoLabel.ForeColor = Color.FromArgb(196, 56, 62);
                infoLabel.Text = "识别提示：" + ex.Message;
                previewLabel.Text = "可尝试补全曲谱内容或粘贴完整的 SPZ1 分享码";
                pitchButton.Enabled = auditionBtn.Enabled = importBtn.Enabled = false;
            }
        }

        void StartAudition()
        {
            if (ParsedSong == null) return;
            StopAudition();
            previewPlayer = new Player(ParsedSong) { Speed = 1.0 };
            previewPlayer.Toggle();
            previewElapsed = 0;
            lastTick = watch.ElapsedMilliseconds;
            auditionBtn.Text = "停止试听";
            auditionTimer.Start();
        }

        void StopAudition()
        {
            auditionTimer.Stop();
            previewPlayer = null;
            previewElapsed = 0;
            if (auditionBtn != null && !auditionBtn.IsDisposed) auditionBtn.Text = "试听前 4 秒";
        }
    }

    internal sealed class VirtualPadWindow : Form
    {
        static readonly char[] YuiopChars = { 'Y', 'U', 'I', 'O', 'P', 'H', 'J', 'K', 'L', ';', 'N', 'M', ',', '.', '/' };
        static readonly char[] QwertChars = { 'Q', 'W', 'E', 'R', 'T', 'A', 'S', 'D', 'F', 'G', 'Z', 'X', 'C', 'V', 'B' };

        readonly Settings settings;
        readonly AudioEngine audio;
        readonly Action onSettingsChanged;
        readonly PadSurface surface;
        readonly CheckBox waitModeCheck;
        readonly CheckBox prelightCheck;
        readonly ComboBox diffBox;
        readonly ComboBox instBox;
        readonly ComboBox transBox;
        readonly Label statsLabel;
        readonly System.Windows.Forms.Timer animTimer;
        readonly float[] keyPulse = new float[15];
        readonly float[] keyWrong = new float[15];
        Song song;
        DifficultyMode difficulty;
        WaitModeSession session;
        bool syncing;

        public VirtualPadWindow(Song song, Settings settings, AudioEngine audio, Action onSettingsChanged = null)
        {
            this.settings = settings;
            this.audio = audio;
            this.onSettingsChanged = onSettingsChanged;
            this.song = song;
            this.difficulty = Songs.ParseDifficulty(settings.Difficulty);
            this.session = new WaitModeSession(Songs.Simplify(song.Events, difficulty));

            OverlaySkin skin = OverlaySkin.ForName(settings.Skin);
            Text = "虚拟琴房 · 0ms 弹对才走跟弹练习";
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(860, 580);
            MinimumSize = new Size(760, 500);
            BackColor = skin.CapsuleBg;
            ForeColor = skin.CapsuleText;
            Font = new Font("Microsoft YaHei UI", 9.5f);
            KeyPreview = true;

            var topBar = new FlowLayoutPanel
            {
                Dock = DockStyle.Top,
                Height = 46,
                Padding = new Padding(14, 8, 14, 4),
                BackColor = Color.FromArgb(skin.CapsuleBg.R + 6, skin.CapsuleBg.G + 8, skin.CapsuleBg.B + 10),
                WrapContents = false
            };

            waitModeCheck = new CheckBox
            {
                Text = "弹对才走 (Wait-Mode)",
                Checked = true,
                AutoSize = true,
                ForeColor = skin.ApproachRing,
                Font = new Font("Microsoft YaHei UI", 9.5f, FontStyle.Bold),
                Margin = new Padding(0, 4, 14, 0)
            };
            waitModeCheck.CheckedChanged += delegate { surface.Invalidate(); UpdateStats(); };
            topBar.Controls.Add(waitModeCheck);

            prelightCheck = new CheckBox
            {
                Text = "黄色预告",
                Checked = settings.ShowPrelight,
                AutoSize = true,
                ForeColor = skin.CapsuleText,
                Margin = new Padding(0, 5, 10, 0),
                TabStop = false
            };
            prelightCheck.CheckedChanged += delegate
            {
                settings.ShowPrelight = prelightCheck.Checked;
                if (onSettingsChanged != null) onSettingsChanged();
                surface.Invalidate();
            };
            topBar.Controls.Add(prelightCheck);

            var restartBtn = new Button
            {
                Text = "重头练习",
                Width = 82,
                Height = 28,
                FlatStyle = FlatStyle.Flat,
                BackColor = skin.CapsuleAccent,
                ForeColor = Color.White,
                Cursor = Cursors.Hand,
                Margin = new Padding(0, 1, 10, 0),
                TabStop = false
            };
            restartBtn.FlatAppearance.BorderSize = 0;
            restartBtn.Click += delegate { session.Reset(); UpdateStats(); surface.Invalidate(); };
            topBar.Controls.Add(restartBtn);

            diffBox = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 86, Margin = new Padding(0, 2, 8, 0), TabStop = false };
            diffBox.Items.AddRange(new object[] { "原谱", "单指旋律", "双手精简" });
            diffBox.SelectedIndex = difficulty == DifficultyMode.MelodyOnly ? 1 : difficulty == DifficultyMode.TwoHand ? 2 : 0;
            diffBox.SelectedIndexChanged += delegate
            {
                if (syncing) return;
                difficulty = diffBox.SelectedIndex == 1 ? DifficultyMode.MelodyOnly : diffBox.SelectedIndex == 2 ? DifficultyMode.TwoHand : DifficultyMode.Full;
                session = new WaitModeSession(Songs.Simplify(this.song.Events, difficulty));
                UpdateStats();
                surface.Invalidate();
            };
            topBar.Controls.Add(diffBox);

            instBox = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 94, Margin = new Padding(0, 2, 8, 0), TabStop = false };
            instBox.Items.AddRange(new object[] { "高音钢琴", "空灵竖琴", "木质卡林巴" });
            instBox.SelectedIndex = audio.Instrument == InstrumentKind.Harp ? 1 : audio.Instrument == InstrumentKind.Kalimba ? 2 : 0;
            instBox.SelectedIndexChanged += delegate
            {
                if (syncing) return;
                audio.Instrument = instBox.SelectedIndex == 1 ? InstrumentKind.Harp : instBox.SelectedIndex == 2 ? InstrumentKind.Kalimba : InstrumentKind.Piano;
            };
            topBar.Controls.Add(instBox);

            transBox = new ComboBox { DropDownStyle = ComboBoxStyle.DropDownList, Width = 74, Margin = new Padding(0, 2, 12, 0), TabStop = false };
            for (int t = 0; t < 12; t++) transBox.Items.Add("调 " + AudioEngine.TransposeLabel(t));
            transBox.SelectedIndex = audio.Transpose;
            transBox.SelectedIndexChanged += delegate { if (!syncing) audio.Transpose = transBox.SelectedIndex; };
            topBar.Controls.Add(transBox);

            statsLabel = new Label
            {
                AutoSize = true,
                ForeColor = skin.CapsuleText,
                Font = new Font("Microsoft YaHei UI", 9f, FontStyle.Bold),
                Margin = new Padding(4, 5, 0, 0)
            };
            topBar.Controls.Add(statsLabel);
            Controls.Add(topBar);

            surface = new PadSurface(this) { Dock = DockStyle.Fill };
            Controls.Add(surface);
            surface.BringToFront();

            animTimer = new System.Windows.Forms.Timer { Interval = 16 };
            animTimer.Tick += delegate
            {
                bool dirty = false;
                for (int i = 0; i < 15; i++)
                {
                    if (keyPulse[i] > 0.01f) { keyPulse[i] = Math.Max(0f, keyPulse[i] - 0.065f); dirty = true; }
                    if (keyWrong[i] > 0.01f) { keyWrong[i] = Math.Max(0f, keyWrong[i] - 0.075f); dirty = true; }
                }
                if (dirty) surface.Invalidate();
            };
            animTimer.Start();
            FormClosed += delegate { animTimer.Stop(); animTimer.Dispose(); };
            UpdateStats();
        }

        public void LoadSong(Song nextSong, DifficultyMode nextDiff)
        {
            song = nextSong;
            difficulty = nextDiff;
            syncing = true;
            diffBox.SelectedIndex = difficulty == DifficultyMode.MelodyOnly ? 1 : difficulty == DifficultyMode.TwoHand ? 2 : 0;
            syncing = false;
            session = new WaitModeSession(Songs.Simplify(song.Events, difficulty));
            UpdateStats();
            surface.Invalidate();
        }

        void UpdateStats()
        {
            if (waitModeCheck.Checked)
            {
                if (session.Completed)
                    statsLabel.Text = "★ 演奏完成！最大连击 " + session.MaxCombo + " · 准确率 " + session.AccuracyPercent + "%";
                else
                    statsLabel.Text = song.Title + " · 步进 " + session.StepIndex + "/" + session.TotalSteps + " · 连击 " + session.Combo + " · 准确 " + session.AccuracyPercent + "%";
            }
            else
            {
                statsLabel.Text = "自由演奏模式 · 键盘 (YUIOP/HJKL;/NM,./ 或 QWERT) 与鼠标均可直接弹奏";
            }
        }

        public void TriggerPadKey(int key)
        {
            if (key < 0 || key > 14) return;
            if (audio.Instrument == InstrumentKind.Off) audio.Instrument = InstrumentKind.Piano;
            audio.PlayKey(key, 0.72f);
            keyPulse[key] = 1.0f;

            if (waitModeCheck.Checked)
            {
                WaitHitResult res = session.PressKey(key);
                if (res == WaitHitResult.WrongKey) keyWrong[key] = 1.0f;
            }
            UpdateStats();
            surface.Invalidate();
        }

        protected override bool ProcessCmdKey(ref Message msg, Keys keyData)
        {
            int mapped = MapPhysicalKey(keyData & Keys.KeyCode);
            if (mapped >= 0)
            {
                TriggerPadKey(mapped);
                return true;
            }
            if ((keyData & Keys.KeyCode) == Keys.Space && waitModeCheck.Checked && session.Completed)
            {
                session.Reset();
                UpdateStats();
                surface.Invalidate();
                return true;
            }
            return base.ProcessCmdKey(ref msg, keyData);
        }

        int MapPhysicalKey(Keys key)
        {
            char ch = KeyToChar(key);
            if (ch == '\0') return -1;
            // First check user's custom KeyLabels
            for (int i = 0; i < 15; i++)
            {
                string lbl = settings.KeyLabels[i];
                if (!String.IsNullOrEmpty(lbl) && lbl.Length == 1 && Char.ToUpperInvariant(lbl[0]) == ch)
                    return i;
            }
            int idx = Array.IndexOf(YuiopChars, ch);
            if (idx >= 0) return idx;
            return Array.IndexOf(QwertChars, ch);
        }

        static char KeyToChar(Keys key)
        {
            if (key >= Keys.A && key <= Keys.Z) return (char)('A' + (key - Keys.A));
            if (key == Keys.OemSemicolon || key == Keys.Oem1) return ';';
            if (key == Keys.Oemcomma) return ',';
            if (key == Keys.OemPeriod) return '.';
            if (key == Keys.OemQuestion || key == Keys.Oem2) return '/';
            return '\0';
        }

        sealed class PadSurface : Control
        {
            readonly VirtualPadWindow owner;
            readonly RectangleF[] keyRects = new RectangleF[15];

            public PadSurface(VirtualPadWindow owner)
            {
                this.owner = owner;
                DoubleBuffered = true;
                SetStyle(ControlStyles.AllPaintingInWmPaint | ControlStyles.UserPaint | ControlStyles.OptimizedDoubleBuffer | ControlStyles.ResizeRedraw, true);
                Cursor = Cursors.Hand;
            }

            protected override void OnMouseDown(MouseEventArgs e)
            {
                base.OnMouseDown(e);
                if (e.Button != MouseButtons.Left) return;
                for (int i = 0; i < 15; i++)
                {
                    if (keyRects[i].Contains(e.X, e.Y))
                    {
                        owner.TriggerPadKey(i);
                        return;
                    }
                }
            }

            protected override void OnPaint(PaintEventArgs e)
            {
                var g = e.Graphics;
                g.SmoothingMode = SmoothingMode.AntiAlias;
                g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
                OverlaySkin skin = OverlaySkin.ForName(owner.settings.Skin);
                g.Clear(skin.CapsuleBg);

                // Top upcoming chord ribbon (Wait-Mode)
                float stripH = 86f;
                RectangleF stripRect = new RectangleF(20, 14, Width - 40, stripH);
                using (var sp = Theme.RoundedRect(stripRect, 14f))
                using (var sb = new SolidBrush(Color.FromArgb(200, skin.KeyIdleFill)))
                using (var pen = new Pen(skin.GlassBorder, 1.1f))
                {
                    g.FillPath(sb, sp);
                    g.DrawPath(pen, sp);
                }

                bool waitOn = owner.waitModeCheck.Checked;
                List<Note> evs = Songs.Simplify(owner.song.Events, owner.difficulty);
                if (waitOn && owner.session.Completed)
                {
                    using (var f = new Font("Microsoft YaHei UI", 14f, FontStyle.Bold))
                        Theme.DrawStringCentered(g, "太棒了！演奏完成 · 准确率 " + owner.session.AccuracyPercent + "% · 按空格或点「重头练习」再弹一遍",
                            f, skin.ApproachRing, stripRect);
                }
                else if (waitOn)
                {
                    int curIdx = owner.session.StepIndex;
                    int show = Math.Min(9, Math.Max(0, evs.Count - curIdx));
                    float boxW = Math.Min(84f, (stripRect.Width - 28f) / Math.Max(1, show));
                    using (var bigF = new Font("Segoe UI", 13f, FontStyle.Bold))
                    using (var smallF = new Font("Segoe UI", 8.5f))
                    {
                        for (int i = 0; i < show; i++)
                        {
                            Note n = evs[curIdx + i];
                            RectangleF card = new RectangleF(stripRect.X + 16 + i * boxW, stripRect.Y + 12, boxW - 8, stripH - 24);
                            bool isCurrent = i == 0;
                            using (var cp = Theme.RoundedRect(card, 10f))
                            using (var fill = new SolidBrush(isCurrent ? skin.ActiveFillTop : Color.FromArgb(140, skin.CapsuleButtonBg)))
                            using (var rim = new Pen(isCurrent ? skin.ActiveRim : skin.GlassBorder, isCurrent ? 2.2f : 1f))
                            {
                                g.FillPath(fill, cp);
                                g.DrawPath(rim, cp);
                            }
                            string txt = String.Join(" ", n.Keys.Select(Songs.SolfegeLabel));
                            Theme.DrawStringCentered(g, txt, isCurrent ? bigF : smallF, isCurrent ? Color.White : skin.CapsuleText,
                                new RectangleF(card.X, card.Y + 4, card.Width, card.Height * 0.6f));
                            string keysHint = String.Join(" ", n.Keys.Select(k => owner.settings.KeyLabels[k]));
                            Theme.DrawStringCentered(g, keysHint, smallF, isCurrent ? Color.FromArgb(230, 255, 255, 255) : skin.CapsuleMuted,
                                new RectangleF(card.X, card.Y + card.Height * 0.56f, card.Width, card.Height * 0.4f));
                        }
                    }
                }
                else
                {
                    using (var f = new Font("Microsoft YaHei UI", 11f))
                        Theme.DrawStringCentered(g, "自由演奏中 · 用键盘 (YUIOP / HJKL; / NM,./ 或 QWERT) 或鼠标直接弹奏，0ms 响应！",
                            f, skin.CapsuleMuted, stripRect);
                }

                // 5x3 Interactive 15-Key Pad
                float gridTop = stripRect.Bottom + 18f;
                float gridH = Math.Max(180f, Height - gridTop - 22f);
                float gridW = Math.Min(Width - 48f, gridH * 1.85f);
                float startX = (Width - gridW) / 2f;
                float cellW = gridW / 5f, cellH = gridH / 3f;
                float padSize = Math.Min(cellW * 0.80f, cellH * 0.80f);

                Note target = waitOn ? owner.session.CurrentNote : null;
                Note next = waitOn ? owner.session.NextNote : null;
                var hitSoFar = new HashSet<int>(owner.session.HitKeysInCurrentStep);

                using (var keyFont = new Font("Segoe UI", Math.Max(11f, padSize * 0.24f), FontStyle.Bold))
                using (var solFont = new Font("Segoe UI", Math.Max(9f, padSize * 0.16f)))
                {
                    for (int i = 0; i < 15; i++)
                    {
                        float cx = startX + (i % 5 + 0.5f) * cellW;
                        float cy = gridTop + (i / 5 + 0.5f) * cellH;
                        float grow = owner.keyPulse[i] * 5f;
                        RectangleF rect = new RectangleF(cx - padSize / 2f - grow / 2f, cy - padSize / 2f - grow / 2f, padSize + grow, padSize + grow);
                        keyRects[i] = rect;

                        bool isTarget = target != null && Array.IndexOf(target.Keys, i) >= 0;
                        bool isHitInChord = isTarget && hitSoFar.Contains(i);
                        bool isNext = owner.settings.ShowPrelight && next != null && Array.IndexOf(next.Keys, i) >= 0 && !isTarget;
                        bool isWrong = owner.keyWrong[i] > 0.05f;

                        if (isTarget || owner.keyPulse[i] > 0.1f)
                        {
                            RectangleF glow = new RectangleF(rect.X - 6, rect.Y - 6, rect.Width + 12, rect.Height + 12);
                            using (var gp = Theme.RoundedRect(glow, 22f))
                            using (var gb = new SolidBrush(Color.FromArgb(isWrong ? 95 : 85, isWrong ? Color.Coral : skin.ActiveGlow)))
                                g.FillPath(gb, gp);
                        }

                        Color fillTop = isWrong ? Color.FromArgb(220, 198, 72, 86)
                            : isHitInChord ? Color.FromArgb(235, 62, 196, 132)
                            : (isTarget || owner.keyPulse[i] > 0.12f) ? skin.ActiveFillTop
                            : skin.KeyIdleFill;
                        Color fillBottom = isWrong ? Color.FromArgb(220, 152, 46, 58)
                            : isHitInChord ? Color.FromArgb(235, 36, 146, 98)
                            : (isTarget || owner.keyPulse[i] > 0.12f) ? skin.ActiveFillBottom
                            : Color.FromArgb(200, skin.CapsuleButtonBg);
                        Color rimColor = isWrong ? Color.FromArgb(255, 255, 146, 156)
                            : isTarget ? skin.ActiveRim
                            : isNext ? skin.ApproachRing
                            : skin.KeyIdleRim;

                        using (var path = Theme.RoundedRect(rect, 18f))
                        using (var fill = new LinearGradientBrush(rect, fillTop, fillBottom, LinearGradientMode.Vertical))
                        using (var rim = new Pen(rimColor, isTarget ? 3.2f : isNext ? 2.4f : 1.3f))
                        {
                            g.FillPath(fill, path);
                            g.DrawPath(rim, path);
                        }

                        string mainLbl = owner.settings.KeyLabels[i];
                        string subLbl = Songs.SolfegeLabel(i) + (isTarget ? " ●" : isNext ? " ◦" : "");
                        Theme.DrawStringCentered(g, mainLbl, keyFont, Color.White,
                            new RectangleF(rect.X, rect.Y + rect.Height * 0.12f, rect.Width, rect.Height * 0.48f));
                        Theme.DrawStringCentered(g, subLbl, solFont, isTarget ? Color.White : isNext ? skin.ApproachRing : skin.CapsuleMuted,
                            new RectangleF(rect.X, rect.Y + rect.Height * 0.56f, rect.Width, rect.Height * 0.34f));
                    }
                }
            }
        }
    }

    internal sealed class ImportPreview : Form
    {
        readonly CheckedListBox items;
        readonly List<Song> songs;
        public List<Song> Selected { get { return items.CheckedIndices.Cast<int>().Select(i => songs[i]).ToList(); } }
        public ImportPreview(List<Song> songs)
        {
            this.songs = songs;
            Text = "导入曲谱";
            StartPosition = FormStartPosition.CenterParent;
            ClientSize = new Size(560, 420);
            Font = new Font("Microsoft YaHei UI", 10);
            MinimizeBox = MaximizeBox = false;
            items = new CheckedListBox { Dock = DockStyle.Fill, CheckOnClick = true, BorderStyle = BorderStyle.None };
            foreach (var song in songs)
                items.Items.Add(song.Title + " · " + song.Author + " · " + Songs.StarsText(Songs.DifficultyStars(song)) + " · " + Theme.Time(song.Duration), true);
            var bottom = new FlowLayoutPanel { Dock = DockStyle.Bottom, Height = 48, FlowDirection = FlowDirection.RightToLeft, Padding = new Padding(8) };
            var ok = new Button { Text = "导入", DialogResult = DialogResult.OK, Width = 90 };
            var cancel = new Button { Text = "取消", DialogResult = DialogResult.Cancel, Width = 90 };
            bottom.Controls.Add(ok);
            bottom.Controls.Add(cancel);
            Controls.Add(items);
            Controls.Add(bottom);
            AcceptButton = ok;
            CancelButton = cancel;
        }
    }

    internal sealed class KeyEditor : Form
    {
        readonly TextBox[] inputs = new TextBox[15];
        public string[] Labels { get { return inputs.Select(t => t.Text.Trim()).ToArray(); } }
        public KeyEditor(string[] labels)
        {
            Text = "琴键标签";
            StartPosition = FormStartPosition.CenterParent;
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MinimizeBox = MaximizeBox = false;
            ClientSize = new Size(440, 236);
            Font = new Font("Microsoft YaHei UI", 10);
            for (int i = 0; i < 15; i++)
            {
                var label = new Label { Text = (i + 1) + " (" + Songs.SolfegeLabel(i) + ")", Bounds = new Rectangle(18 + i % 5 * 84, 12 + i / 5 * 56, 72, 20), ForeColor = Theme.Muted };
                inputs[i] = new TextBox { Text = labels[i], MaxLength = 8, Bounds = new Rectangle(label.Left, label.Top + 22, 65, 28), TextAlign = HorizontalAlignment.Center };
                Controls.Add(label);
                Controls.Add(inputs[i]);
            }
            var ok = new Button { Text = "保存", DialogResult = DialogResult.OK, Bounds = new Rectangle(334, 192, 88, 32) };
            Controls.Add(ok);
            AcceptButton = ok;
        }
    }
}
