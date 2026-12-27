using System;
using System.Collections.Generic;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.Drawing.Text;
using System.Linq;
using System.Runtime.InteropServices;
using System.Windows.Forms;

namespace SkyPractice
{
    internal static class Native
    {
        public const int Layered = 0x80000, Transparent = 0x20, NoActivate = 0x08000000, ToolWindow = 0x80;

        [StructLayout(LayoutKind.Sequential)]
        public struct WinPoint { public int X, Y; }

        [StructLayout(LayoutKind.Sequential)]
        public struct WinSize { public int CX, CY; }

        [StructLayout(LayoutKind.Sequential, Pack = 1)]
        public struct BlendFunction
        {
            public byte BlendOp;
            public byte BlendFlags;
            public byte SourceConstantAlpha;
            public byte AlphaFormat;
        }

        [DllImport("user32.dll")] public static extern bool RegisterHotKey(IntPtr window, int id, uint modifiers, uint key);
        [DllImport("user32.dll")] public static extern bool UnregisterHotKey(IntPtr window, int id);
        [DllImport("user32.dll", EntryPoint = "GetWindowLongW")] public static extern int GetStyle(IntPtr window, int index);
        [DllImport("user32.dll", EntryPoint = "SetWindowLongW")] static extern int SetStyle(IntPtr window, int index, int value);
        [DllImport("user32.dll")] static extern bool SetWindowPos(IntPtr window, IntPtr after, int x, int y, int width, int height, uint flags);
        [DllImport("user32.dll")] public static extern IntPtr WindowFromPoint(Point point);
        [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
        [DllImport("user32.dll")] public static extern IntPtr SendMessage(IntPtr window, int message, IntPtr wParam, IntPtr lParam);
        [DllImport("user32.dll")] public static extern bool ReleaseCapture();
        [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
        static extern bool UpdateLayeredWindow(IntPtr hwnd, IntPtr hdcDst, ref WinPoint pptDst, ref WinSize psize,
            IntPtr hdcSrc, ref WinPoint pptSrc, int crKey, ref BlendFunction pblend, int dwFlags);
        [DllImport("user32.dll", ExactSpelling = true, SetLastError = true)]
        static extern IntPtr GetDC(IntPtr hWnd);
        [DllImport("user32.dll", ExactSpelling = true)]
        static extern int ReleaseDC(IntPtr hWnd, IntPtr hDC);
        [DllImport("gdi32.dll", ExactSpelling = true, SetLastError = true)]
        static extern IntPtr CreateCompatibleDC(IntPtr hDC);
        [DllImport("gdi32.dll", ExactSpelling = true, SetLastError = true)]
        static extern bool DeleteDC(IntPtr hDC);
        [DllImport("gdi32.dll", ExactSpelling = true)]
        static extern IntPtr SelectObject(IntPtr hDC, IntPtr hObject);
        [DllImport("gdi32.dll", ExactSpelling = true, SetLastError = true)]
        static extern bool DeleteObject(IntPtr hObject);
        [DllImport("gdi32.dll")]
        static extern IntPtr CreateRoundRectRgn(int left, int top, int right, int bottom, int rx, int ry);

        public static void PassThrough(Form form, bool enabled)
        {
            int style = GetStyle(form.Handle, -20);
            int next = enabled ? (style | Layered | Transparent | NoActivate) : ((style | NoActivate) & ~Transparent);
            SetStyle(form.Handle, -20, next);
            RaiseWithoutActivation(form);
        }

        public static void RaiseWithoutActivation(Form form)
        {
            SetWindowPos(form.Handle, new IntPtr(-1), 0, 0, 0, 0, 0x0033);
        }

        public static void Drag(Form form)
        {
            ReleaseCapture();
            SendMessage(form.Handle, 0xA1, new IntPtr(2), IntPtr.Zero);
        }

        public static void ApplyRoundRegion(Form form, int radius)
        {
            if (form == null || form.Width <= 0 || form.Height <= 0) return;
            IntPtr rgn = CreateRoundRectRgn(0, 0, form.Width + 1, form.Height + 1, radius * 2, radius * 2);
            if (rgn != IntPtr.Zero)
            {
                Region old = form.Region;
                form.Region = Region.FromHrgn(rgn);
                DeleteObject(rgn);
                if (old != null) old.Dispose();
            }
        }

        public static void UpdateLayered(Form form, Bitmap bitmap)
        {
            if (form == null || !form.IsHandleCreated || bitmap == null || bitmap.Width <= 0 || bitmap.Height <= 0) return;
            IntPtr screenDc = GetDC(IntPtr.Zero);
            if (screenDc == IntPtr.Zero) return;
            IntPtr memDc = CreateCompatibleDC(screenDc);
            IntPtr hBitmap = IntPtr.Zero;
            IntPtr oldBitmap = IntPtr.Zero;
            try
            {
                hBitmap = bitmap.GetHbitmap(Color.FromArgb(0));
                oldBitmap = SelectObject(memDc, hBitmap);
                var size = new WinSize { CX = bitmap.Width, CY = bitmap.Height };
                var src = new WinPoint { X = 0, Y = 0 };
                var dst = new WinPoint { X = form.Left, Y = form.Top };
                var blend = new BlendFunction { BlendOp = 0, BlendFlags = 0, SourceConstantAlpha = 255, AlphaFormat = 1 };
                UpdateLayeredWindow(form.Handle, screenDc, ref dst, ref size, memDc, ref src, 0, ref blend, 2);
            }
            finally
            {
                if (hBitmap != IntPtr.Zero)
                {
                    SelectObject(memDc, oldBitmap);
                    DeleteObject(hBitmap);
                }
                if (memDc != IntPtr.Zero) DeleteDC(memDc);
                ReleaseDC(IntPtr.Zero, screenDc);
            }
        }
    }

    internal sealed class OverlaySkin
    {
        public Color EditFill;
        public Color GlassPanel;
        public Color GlassBorder;
        public Color KeyIdleFill;
        public Color KeyIdleRim;
        public Color KeyIdleText;
        public Color ActiveGlow;
        public Color ActiveFillTop;
        public Color ActiveFillBottom;
        public Color ActiveRim;
        public Color ApproachRing;
        public Color GuideLine;
        public Color HitLine;
        public Color WaterfallSingle;
        public Color WaterfallChord;
        public Color CapsuleBg;
        public Color CapsuleButtonBg;
        public Color CapsuleButtonHover;
        public Color CapsuleAccent;
        public Color CapsuleWarm;
        public Color CapsuleText;
        public Color CapsuleMuted;
        public Color PreviewBackdrop;

        public static readonly OverlaySkin Starlight = new OverlaySkin
        {
            EditFill = Color.FromArgb(182, 16, 26, 42),
            GlassPanel = Color.FromArgb(208, 15, 24, 39),
            GlassBorder = Color.FromArgb(115, 165, 218, 245),
            KeyIdleFill = Color.FromArgb(152, 19, 31, 50),
            KeyIdleRim = Color.FromArgb(175, 185, 222, 242),
            KeyIdleText = Color.FromArgb(238, 224, 244, 255),
            ActiveGlow = Color.FromArgb(110, 92, 240, 224),
            ActiveFillTop = Color.FromArgb(238, 42, 182, 170),
            ActiveFillBottom = Color.FromArgb(242, 19, 122, 118),
            ActiveRim = Color.FromArgb(255, 232, 255, 252),
            ApproachRing = Color.FromArgb(255, 255, 214, 108),
            GuideLine = Color.FromArgb(145, 255, 224, 136),
            HitLine = Color.FromArgb(235, 255, 214, 108),
            WaterfallSingle = Color.FromArgb(228, 72, 224, 210),
            WaterfallChord = Color.FromArgb(232, 255, 206, 106),
            CapsuleBg = Color.FromArgb(20, 30, 46),
            CapsuleButtonBg = Color.FromArgb(32, 46, 68),
            CapsuleButtonHover = Color.FromArgb(46, 66, 94),
            CapsuleAccent = Color.FromArgb(28, 166, 154),
            CapsuleWarm = Color.FromArgb(226, 168, 56),
            CapsuleText = Color.FromArgb(236, 246, 255),
            CapsuleMuted = Color.FromArgb(148, 174, 198),
            PreviewBackdrop = Color.FromArgb(255, 18, 28, 44)
        };

        public static readonly OverlaySkin Dusk = new OverlaySkin
        {
            EditFill = Color.FromArgb(186, 32, 20, 44),
            GlassPanel = Color.FromArgb(212, 28, 18, 40),
            GlassBorder = Color.FromArgb(120, 234, 182, 224),
            KeyIdleFill = Color.FromArgb(156, 36, 23, 50),
            KeyIdleRim = Color.FromArgb(178, 232, 188, 226),
            KeyIdleText = Color.FromArgb(245, 252, 236, 248),
            ActiveGlow = Color.FromArgb(112, 255, 144, 182),
            ActiveFillTop = Color.FromArgb(240, 228, 86, 138),
            ActiveFillBottom = Color.FromArgb(244, 152, 44, 96),
            ActiveRim = Color.FromArgb(255, 255, 234, 242),
            ApproachRing = Color.FromArgb(255, 255, 196, 118),
            GuideLine = Color.FromArgb(148, 255, 192, 150),
            HitLine = Color.FromArgb(238, 255, 194, 118),
            WaterfallSingle = Color.FromArgb(228, 248, 128, 172),
            WaterfallChord = Color.FromArgb(234, 255, 194, 114),
            CapsuleBg = Color.FromArgb(30, 20, 42),
            CapsuleButtonBg = Color.FromArgb(48, 32, 66),
            CapsuleButtonHover = Color.FromArgb(68, 45, 92),
            CapsuleAccent = Color.FromArgb(216, 78, 128),
            CapsuleWarm = Color.FromArgb(236, 162, 74),
            CapsuleText = Color.FromArgb(252, 240, 248),
            CapsuleMuted = Color.FromArgb(196, 166, 204),
            PreviewBackdrop = Color.FromArgb(255, 30, 20, 42)
        };

        public static OverlaySkin ForName(string skin)
        {
            return String.Equals(skin, "Dusk", StringComparison.OrdinalIgnoreCase) ? Dusk : Starlight;
        }
    }

    internal static class Theme
    {
        public static readonly Color Ink = Color.FromArgb(33, 42, 46);
        public static readonly Color Muted = Color.FromArgb(100, 113, 120);
        public static readonly Color Accent = Color.FromArgb(0, 132, 118);
        public static readonly Color Surface = Color.FromArgb(242, 245, 246);
        public static readonly Color Active = Color.FromArgb(63, 228, 204);
        public static readonly Color Next = Color.FromArgb(255, 203, 89);
        static readonly ToolTip Tips = new ToolTip { AutoPopDelay = 8000, InitialDelay = 420 };

        public static Button Icon(string glyph, string name, Action action)
        {
            var button = new PassiveButton
            {
                Text = glyph,
                Width = 36,
                Height = 32,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe MDL2 Assets", 11.5f),
                ForeColor = Ink,
                BackColor = Color.White,
                Margin = new Padding(2),
                AccessibleName = name,
                TabStop = false,
                Cursor = Cursors.Hand
            };
            button.FlatAppearance.BorderSize = 0;
            button.FlatAppearance.MouseOverBackColor = Color.FromArgb(230, 242, 240);
            button.Click += delegate { action(); };
            Tips.SetToolTip(button, name);
            return button;
        }

        public static Button DarkIcon(string glyph, string name, Action action, int width = 36, int height = 32)
        {
            var button = new PassiveButton
            {
                Text = glyph,
                Width = width,
                Height = height,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Segoe MDL2 Assets", 11f),
                ForeColor = OverlaySkin.Starlight.CapsuleText,
                BackColor = OverlaySkin.Starlight.CapsuleButtonBg,
                Margin = new Padding(2),
                AccessibleName = name,
                TabStop = false,
                Cursor = Cursors.Hand
            };
            button.FlatAppearance.BorderSize = 0;
            button.FlatAppearance.MouseOverBackColor = OverlaySkin.Starlight.CapsuleButtonHover;
            button.Click += delegate { action(); };
            Tips.SetToolTip(button, name);
            return button;
        }

        public static Button DarkPill(string text, string tip, Action action, int width = 62, int height = 28)
        {
            var button = new PassiveButton
            {
                Text = text,
                Width = width,
                Height = height,
                FlatStyle = FlatStyle.Flat,
                Font = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold),
                ForeColor = OverlaySkin.Starlight.CapsuleText,
                BackColor = OverlaySkin.Starlight.CapsuleButtonBg,
                Margin = new Padding(2),
                AccessibleName = tip,
                TabStop = false,
                Cursor = Cursors.Hand
            };
            button.FlatAppearance.BorderSize = 0;
            button.FlatAppearance.MouseOverBackColor = OverlaySkin.Starlight.CapsuleButtonHover;
            button.Click += delegate { action(); };
            Tips.SetToolTip(button, tip);
            return button;
        }

        public static void Tip(Control control, string text) { Tips.SetToolTip(control, text); }

        public static string Time(double ms)
        {
            if (ms < 0) ms = 0;
            var span = TimeSpan.FromMilliseconds(ms);
            return ((int)span.TotalMinutes).ToString("00") + ":" + span.Seconds.ToString("00");
        }

        public static GraphicsPath RoundedRect(RectangleF rect, float radius)
        {
            float r = Math.Max(0.5f, Math.Min(radius, Math.Min(rect.Width, rect.Height) / 2f));
            float d = r * 2f;
            var path = new GraphicsPath();
            path.AddArc(rect.X, rect.Y, d, d, 180, 90);
            path.AddArc(rect.Right - d, rect.Y, d, d, 270, 90);
            path.AddArc(rect.Right - d, rect.Bottom - d, d, d, 0, 90);
            path.AddArc(rect.X, rect.Bottom - d, d, d, 90, 90);
            path.CloseFigure();
            return path;
        }

        public static void DrawStringCentered(Graphics g, string text, Font font, Color color, RectangleF rect)
        {
            if (String.IsNullOrEmpty(text) || rect.Width <= 1 || rect.Height <= 1) return;
            using (var brush = new SolidBrush(color))
            using (var sf = new StringFormat { Alignment = StringAlignment.Center, LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter, FormatFlags = StringFormatFlags.NoWrap })
            {
                g.DrawString(text, font, brush, rect, sf);
            }
        }
    }

    internal sealed class PassiveButton : Button
    {
        public PassiveButton() { SetStyle(ControlStyles.Selectable, false); TabStop = false; }
        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x21) { m.Result = new IntPtr(3); return; }
            base.WndProc(ref m);
        }
    }

    internal sealed class PassiveTrackBar : TrackBar
    {
        public PassiveTrackBar() { SetStyle(ControlStyles.Selectable, false); TabStop = false; }
        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x21) { m.Result = new IntPtr(3); return; }
            base.WndProc(ref m);
        }
    }

    internal class OverlayWindow : Form
    {
        protected override bool ShowWithoutActivation { get { return true; } }
        protected override CreateParams CreateParams
        {
            get { var cp = base.CreateParams; cp.ExStyle |= Native.ToolWindow | Native.NoActivate; return cp; }
        }
        protected override void SetVisibleCore(bool value)
        {
            base.SetVisibleCore(value);
            if (value) Native.RaiseWithoutActivation(this);
        }
        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x21) { m.Result = new IntPtr(3); return; }
            base.WndProc(ref m);
        }
    }

    internal abstract class LayeredOverlayWindow : OverlayWindow
    {
        protected override CreateParams CreateParams
        {
            get { var cp = base.CreateParams; cp.ExStyle |= Native.Layered; return cp; }
        }

        protected override void SetVisibleCore(bool value)
        {
            base.SetVisibleCore(value);
            if (value) RenderLayered();
        }

        protected override void OnResize(EventArgs e)
        {
            base.OnResize(e);
            if (Visible && IsHandleCreated) RenderLayered();
        }

        public void RenderLayered()
        {
            if (!IsHandleCreated || !Visible || Width <= 0 || Height <= 0) return;
            using (var bmp = new Bitmap(Width, Height, PixelFormat.Format32bppPArgb))
            {
                using (var g = Graphics.FromImage(bmp))
                {
                    g.SmoothingMode = SmoothingMode.AntiAlias;
                    g.PixelOffsetMode = PixelOffsetMode.HighQuality;
                    g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
                    g.Clear(Color.FromArgb(0, 0, 0, 0));
                    PaintLayered(g, Width, Height, false);
                }
                Native.UpdateLayered(this, bmp);
            }
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            // Used by Control.DrawToBitmap (WM_PRINT) in Smoke captures
            var g = e.Graphics;
            g.SmoothingMode = SmoothingMode.AntiAlias;
            g.PixelOffsetMode = PixelOffsetMode.HighQuality;
            g.TextRenderingHint = TextRenderingHint.AntiAliasGridFit;
            PaintLayered(g, Width, Height, true);
        }

        protected abstract void PaintLayered(Graphics g, int width, int height, bool snapshotMode);
    }

    internal sealed class GuideWindow : LayeredOverlayWindow
    {
        readonly Player player;
        readonly Func<Settings> getSettings;
        public bool Locked { get; private set; }
        public event Action LayoutEdited;

        public GuideWindow(Player player, Func<Settings> getSettings)
        {
            this.player = player;
            this.getSettings = getSettings;
            Text = "云间练琴 · 琴键提示";
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            MinimumSize = new Size(300, 190);
            Font = new Font("Microsoft YaHei UI", 10);
            ResizeEnd += delegate { if (LayoutEdited != null) LayoutEdited(); };
        }

        public void SetLocked(bool value)
        {
            Locked = value;
            Native.PassThrough(this, value);
            RenderLayered();
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x84)
            {
                if (Locked) { m.Result = new IntPtr(-1); return; }
                Point point = PointToClient(new Point(unchecked((short)m.LParam.ToInt64()), unchecked((short)(m.LParam.ToInt64() >> 16))));
                m.Result = new IntPtr(HitTest(point));
                return;
            }
            base.WndProc(ref m);
        }

        int HitTest(Point p)
        {
            const int edge = 16;
            if (p.X < edge && p.Y < edge) return 13;
            if (p.X > Width - edge && p.Y < edge) return 14;
            if (p.X < edge && p.Y > Height - edge) return 16;
            if (p.X > Width - edge && p.Y > Height - edge) return 17;
            if (p.X < edge) return 10;
            if (p.X > Width - edge) return 11;
            if (p.Y < edge) return 12;
            if (p.Y > Height - edge) return 15;
            return 2;
        }

        protected override void PaintLayered(Graphics g, int width, int height, bool snapshotMode)
        {
            Settings cfg = getSettings();
            OverlaySkin skin = OverlaySkin.ForName(cfg.Skin);
            if (snapshotMode) g.Clear(skin.PreviewBackdrop);

            if (!Locked)
            {
                using (var path = Theme.RoundedRect(new RectangleF(1, 1, width - 3, height - 3), 18f))
                using (var fill = new SolidBrush(skin.EditFill))
                using (var pen = new Pen(skin.ActiveRim, 1.6f) { DashStyle = DashStyle.Dash })
                {
                    g.FillPath(fill, path);
                    g.DrawPath(pen, path);
                }
                using (var cornerBrush = new SolidBrush(skin.ApproachRing))
                {
                    foreach (var pt in new[] { new PointF(4, 4), new PointF(width - 13, 4), new PointF(4, height - 13), new PointF(width - 13, height - 13) })
                        g.FillEllipse(cornerBrush, pt.X, pt.Y, 9, 9);
                }
                using (var hintFont = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold))
                    Theme.DrawStringCentered(g, "布局编辑 · 拖动移动 / 边缘缩放 · 锁定后穿透游戏", hintFont,
                        Color.FromArgb(225, skin.KeyIdleText), new RectangleF(16, 4, width - 32, 20));
            }

            if (cfg.VisualMode == "Waterfall")
                PaintWaterfall(g, width, height, cfg, skin);
            else
                PaintApproachGrid(g, width, height, cfg, skin);

            if (player.IsCountingDown)
                PaintCountdownRing(g, width, height, skin);
        }

        void PaintApproachGrid(Graphics g, int width, int height, Settings cfg, OverlaySkin skin)
        {
            int[] active = player.Active();
            var activeSet = new HashSet<int>(active);
            Dictionary<int, float> upcoming = cfg.ShowPrelight ? player.UpcomingProgress(920) : new Dictionary<int, float>();
            int[] nextEvent = cfg.ShowPrelight ? player.NextEventKeys() : new int[0];

            float topPad = Locked ? 16f : 26f;
            float sidePad = 18f;
            float cellW = (width - sidePad * 2f) / 5f;
            float cellH = (height - topPad - 16f) / 3f;
            float diameter = Math.Max(26f, Math.Min(cellW * 0.66f, cellH * 0.74f));
            float radius = diameter / 2f;

            var centers = new PointF[15];
            for (int i = 0; i < 15; i++)
                centers[i] = new PointF(sidePad + (i % 5 + 0.5f) * cellW, topPad + (i / 5 + 0.5f) * cellH);

            // Subtle starlight guide line from current active centroid to next upcoming event centroid
            if (active.Length > 0 && nextEvent.Length > 0)
            {
                PointF from = Centroid(centers, active);
                PointF to = Centroid(centers, nextEvent);
                float dx = to.X - from.X, dy = to.Y - from.Y;
                float dist = (float)Math.Sqrt(dx * dx + dy * dy);
                if (dist > diameter * 0.45f)
                {
                    using (var lineBrush = new LinearGradientBrush(from, to, Color.FromArgb(40, skin.GuideLine), Color.FromArgb(175, skin.GuideLine)))
                    using (var pen = new Pen(lineBrush, 2.2f) { DashStyle = DashStyle.Dot, StartCap = LineCap.Round, EndCap = LineCap.Round })
                    {
                        g.DrawLine(pen, from, to);
                    }
                    using (var dotBrush = new SolidBrush(Color.FromArgb(190, skin.ApproachRing)))
                        g.FillEllipse(dotBrush, to.X - 4f, to.Y - 4f, 8f, 8f);
                }
            }

            // Shrinking approach rings (星环缩圈) drawn behind key rims
            foreach (var kv in upcoming)
            {
                int k = kv.Key;
                float prog = kv.Value;
                PointF c = centers[k];
                float ringR = radius * (1.72f - 0.70f * prog);
                int alpha = Math.Max(45, Math.Min(245, (int)(55 + 190 * prog)));
                RectangleF outerRect = new RectangleF(c.X - ringR, c.Y - ringR, ringR * 2f, ringR * 2f);
                using (var glowPen = new Pen(Color.FromArgb(alpha / 3, skin.ApproachRing), 6.5f))
                    g.DrawEllipse(glowPen, outerRect);
                using (var ringPen = new Pen(Color.FromArgb(alpha, skin.ApproachRing), 2.2f + prog * 1.4f))
                    g.DrawEllipse(ringPen, outerRect);
            }

            string[] mapping = cfg.KeyLabels;
            string labelMode = cfg.LabelMode ?? "KeyLabels";
            float mainSize = Math.Max(9f, Math.Min(15f, diameter * 0.27f));
            float subSize = Math.Max(7f, Math.Min(9.5f, diameter * 0.16f));

            using (var mainFont = new Font("Segoe UI", mainSize, FontStyle.Bold))
            using (var subFont = new Font("Segoe UI", subSize, FontStyle.Regular))
            {
                for (int i = 0; i < 15; i++)
                {
                    bool on = activeSet.Contains(i);
                    float prog;
                    bool isUp = upcoming.TryGetValue(i, out prog);
                    PointF c = centers[i];
                    RectangleF circle = new RectangleF(c.X - radius, c.Y - radius, diameter, diameter);

                    if (on)
                    {
                        // Soft multi-layer radiant bloom
                        for (int b = 3; b >= 1; b--)
                        {
                            float pad = b * 4.5f;
                            RectangleF glow = new RectangleF(circle.X - pad, circle.Y - pad, circle.Width + pad * 2f, circle.Height + pad * 2f);
                            using (var gb = new SolidBrush(Color.FromArgb(Math.Max(18, 90 / b), skin.ActiveGlow)))
                                g.FillEllipse(gb, glow);
                        }
                        using (var fill = new LinearGradientBrush(circle, skin.ActiveFillTop, skin.ActiveFillBottom, LinearGradientMode.Vertical))
                            g.FillEllipse(fill, circle);
                        using (var rim = new Pen(skin.ActiveRim, 3.2f))
                            g.DrawEllipse(rim, circle);
                    }
                    else
                    {
                        Color baseFill = isUp
                            ? BlendColor(skin.KeyIdleFill, Color.FromArgb(200, skin.ApproachRing), prog * 0.35f)
                            : skin.KeyIdleFill;
                        using (var fill = new SolidBrush(baseFill))
                            g.FillEllipse(fill, circle);

                        // Soft top glass specular sheen
                        RectangleF gloss = new RectangleF(circle.X + radius * 0.25f, circle.Y + radius * 0.12f, diameter * 0.75f, diameter * 0.36f);
                        using (var sheen = new SolidBrush(Color.FromArgb(30, 255, 255, 255)))
                            g.FillEllipse(sheen, gloss);

                        Color rimColor = isUp
                            ? Color.FromArgb(Math.Max(140, (int)(150 + prog * 105)), skin.ApproachRing)
                            : skin.KeyIdleRim;
                        using (var rim = new Pen(rimColor, isUp ? 2.4f : 1.35f))
                            g.DrawEllipse(rim, circle);
                    }

                    if (labelMode == "Minimal")
                    {
                        float dot = on ? diameter * 0.22f : isUp ? diameter * 0.16f : diameter * 0.10f;
                        Color dotColor = on ? Color.White : isUp ? skin.ApproachRing : Color.FromArgb(140, skin.KeyIdleRim);
                        using (var db = new SolidBrush(dotColor))
                            g.FillEllipse(db, c.X - dot / 2f, c.Y - dot / 2f, dot, dot);
                    }
                    else
                    {
                        string primary, secondary;
                        if (labelMode == "Solfege") { primary = Songs.SolfegeLabel(i); secondary = mapping[i]; }
                        else if (labelMode == "Numbers") { primary = (i + 1).ToString(); secondary = mapping[i]; }
                        else { primary = mapping[i]; secondary = Songs.SolfegeLabel(i); }

                        Color primaryColor = on ? Color.White : isUp ? Color.FromArgb(255, 255, 240, 198) : skin.KeyIdleText;
                        Color subColor = on ? Color.FromArgb(225, 240, 255, 250) : Color.FromArgb(170, skin.KeyIdleRim);
                        Theme.DrawStringCentered(g, primary, mainFont, primaryColor,
                            new RectangleF(circle.X, circle.Y + diameter * 0.08f, circle.Width, diameter * 0.56f));
                        Theme.DrawStringCentered(g, secondary, subFont, subColor,
                            new RectangleF(circle.X, circle.Y + diameter * 0.58f, circle.Width, diameter * 0.32f));
                    }
                }
            }
        }

        void PaintWaterfall(Graphics g, int width, int height, Settings cfg, OverlaySkin skin)
        {
            float padX = 14f;
            float topY = Locked ? 12f : 26f;
            float keyStripH = Math.Max(36f, Math.Min(54f, height * 0.24f));
            float hitY = height - keyStripH - 10f;
            float laneH = Math.Max(40f, hitY - topY);
            float laneW = (width - padX * 2f) / 15f;
            const double lookaheadMs = 2200.0;

            // Subtle translucent canopy behind falling lanes
            using (var canopyPath = Theme.RoundedRect(new RectangleF(padX - 4, topY, width - padX * 2 + 8, height - topY - 6), 14f))
            using (var canopy = new SolidBrush(Color.FromArgb(Locked ? 142 : 95, skin.GlassPanel.R, skin.GlassPanel.G, skin.GlassPanel.B)))
            using (var border = new Pen(skin.GlassBorder, 1f))
            {
                g.FillPath(canopy, canopyPath);
                g.DrawPath(border, canopyPath);
            }

            // 15 vertical lane guides
            for (int i = 0; i < 15; i++)
            {
                float lx = padX + i * laneW;
                if (i == 7 || i == 14)
                {
                    using (var sep = new Pen(Color.FromArgb(95, skin.GlassBorder), 1.2f))
                        g.DrawLine(sep, lx, topY + 4, lx, hitY);
                }
                else if (i > 0)
                {
                    using (var sep = new Pen(Color.FromArgb(35, skin.GlassBorder), 1f))
                        g.DrawLine(sep, lx, topY + 6, lx, hitY);
                }
            }

            // Falling note bars clipped to lane area
            var state = g.Save();
            g.SetClip(new RectangleF(padX, topY + 2, width - padX * 2f, laneH));
            List<Note> events = player.CurrentEvents;
            double pos = player.IsCountingDown ? player.Position - player.CountdownMs : player.Position;
            for (int eIdx = 0; eIdx < events.Count; eIdx++)
            {
                Note n = events[eIdx];
                if (n.Time + n.Duration < pos - 120) continue;
                if (n.Time > pos + lookaheadMs) break;
                bool isChord = n.Keys.Length > 1;
                float yBottom = hitY - (float)((n.Time - pos) / lookaheadMs * laneH);
                float barH = Math.Max(14f, (float)(n.Duration / lookaheadMs * laneH));
                float yTop = yBottom - barH;
                Color baseColor = isChord ? skin.WaterfallChord : skin.WaterfallSingle;

                for (int ki = 0; ki < n.Keys.Length; ki++)
                {
                    int k = n.Keys[ki];
                    float x = padX + k * laneW + 2.5f;
                    float w = Math.Max(8f, laneW - 5f);
                    RectangleF pill = new RectangleF(x, yTop, w, barH);
                    RectangleF glowPill = new RectangleF(x - 2f, yTop - 2f, w + 4f, barH + 4f);
                    using (var gp = Theme.RoundedRect(glowPill, 7f))
                    using (var gb = new SolidBrush(Color.FromArgb(55, baseColor)))
                        g.FillPath(gb, gp);
                    using (var path = Theme.RoundedRect(pill, 6f))
                    using (var fill = new LinearGradientBrush(pill, Color.FromArgb(245, baseColor), Color.FromArgb(190, baseColor), LinearGradientMode.Vertical))
                        g.FillPath(fill, path);
                    // Bright leading edge cap
                    RectangleF cap = new RectangleF(x + 1f, Math.Max(yTop, yBottom - 5f), Math.Max(4f, w - 2f), Math.Min(5f, barH));
                    using (var capBrush = new SolidBrush(Color.FromArgb(230, 255, 255, 255)))
                        g.FillRectangle(capBrush, cap);
                }
            }
            g.Restore(state);

            // Golden horizontal hit-line with soft bloom
            using (var glow = new Pen(Color.FromArgb(80, skin.HitLine), 7f))
                g.DrawLine(glow, padX, hitY, width - padX, hitY);
            using (var line = new Pen(skin.HitLine, 2.2f))
                g.DrawLine(line, padX, hitY, width - padX, hitY);

            // Bottom 15-key aligned dock
            var activeSet = new HashSet<int>(player.Active());
            string[] mapping = cfg.KeyLabels;
            string labelMode = cfg.LabelMode ?? "KeyLabels";
            using (var keyFont = new Font("Segoe UI", laneW < 30 ? 8f : 9.5f, FontStyle.Bold))
            using (var subFont = new Font("Segoe UI", 7f))
            {
                for (int i = 0; i < 15; i++)
                {
                    bool on = activeSet.Contains(i);
                    float x = padX + i * laneW + 1.8f;
                    float w = Math.Max(10f, laneW - 3.6f);
                    RectangleF pad = new RectangleF(x, hitY + 4f, w, keyStripH - 4f);
                    using (var path = Theme.RoundedRect(pad, 7f))
                    {
                        if (on)
                        {
                            using (var fill = new LinearGradientBrush(pad, skin.ActiveFillTop, skin.ActiveFillBottom, LinearGradientMode.Vertical))
                                g.FillPath(fill, path);
                            using (var rim = new Pen(skin.ActiveRim, 2f))
                                g.DrawPath(rim, path);
                        }
                        else
                        {
                            using (var fill = new SolidBrush(skin.KeyIdleFill))
                                g.FillPath(fill, path);
                            using (var rim = new Pen(Color.FromArgb(130, skin.KeyIdleRim), 1f))
                                g.DrawPath(rim, path);
                        }
                    }
                    if (labelMode != "Minimal")
                    {
                        string primary = labelMode == "Solfege" ? Songs.SolfegeLabel(i)
                            : labelMode == "Numbers" ? (i + 1).ToString()
                            : mapping[i];
                        Theme.DrawStringCentered(g, primary, keyFont, on ? Color.White : skin.KeyIdleText,
                            new RectangleF(pad.X, pad.Y + 2f, pad.Width, pad.Height * 0.56f));
                        Theme.DrawStringCentered(g, Songs.SolfegeLabel(i), subFont, Color.FromArgb(180, skin.KeyIdleRim),
                            new RectangleF(pad.X, pad.Y + pad.Height * 0.54f, pad.Width, pad.Height * 0.42f));
                    }
                }
            }
        }

        void PaintCountdownRing(Graphics g, int width, int height, OverlaySkin skin)
        {
            int num = player.CountdownNumber;
            if (num <= 0) return;
            float frac = (float)((player.CountdownMs % 1000.0) / 1000.0);
            if (frac == 0f) frac = 1f;
            float pulse = 1f + 0.08f * (float)Math.Sin(frac * Math.PI);
            float r = Math.Min(width, height) * 0.24f * pulse;
            r = Math.Max(34f, Math.Min(64f, r));
            float cx = width / 2f, cy = height / 2f;
            RectangleF medallion = new RectangleF(cx - r, cy - r, r * 2f, r * 2f);

            using (var bg = new SolidBrush(Color.FromArgb(215, skin.GlassPanel.R, skin.GlassPanel.G, skin.GlassPanel.B)))
                g.FillEllipse(bg, medallion);
            using (var track = new Pen(Color.FromArgb(70, skin.GlassBorder), 5f))
                g.DrawEllipse(track, medallion);
            using (var arc = new Pen(skin.ApproachRing, 5.5f) { StartCap = LineCap.Round, EndCap = LineCap.Round })
                g.DrawArc(arc, medallion, -90f, 360f * frac);
            using (var numFont = new Font("Segoe UI", r * 0.62f, FontStyle.Bold))
                Theme.DrawStringCentered(g, num.ToString(), numFont, Color.White, new RectangleF(cx - r, cy - r * 0.72f, r * 2f, r * 1.25f));
            using (var capFont = new Font("Microsoft YaHei UI", 8.5f, FontStyle.Bold))
                Theme.DrawStringCentered(g, "准备", capFont, skin.ApproachRing, new RectangleF(cx - r, cy + r * 0.34f, r * 2f, r * 0.5f));
        }

        static PointF Centroid(PointF[] pts, int[] keys)
        {
            float sx = 0, sy = 0;
            for (int i = 0; i < keys.Length; i++) { sx += pts[keys[i]].X; sy += pts[keys[i]].Y; }
            return new PointF(sx / keys.Length, sy / keys.Length);
        }

        static Color BlendColor(Color a, Color b, float t)
        {
            t = Math.Max(0f, Math.Min(1f, t));
            return Color.FromArgb(
                (int)(a.A + (b.A - a.A) * t),
                (int)(a.R + (b.R - a.R) * t),
                (int)(a.G + (b.G - a.G) * t),
                (int)(a.B + (b.B - a.B) * t));
        }
    }

    internal sealed class ScoreWindow : LayeredOverlayWindow
    {
        readonly Player player;
        readonly Func<Settings> getSettings;
        public bool Locked { get; private set; }
        public event Action LayoutEdited;

        public ScoreWindow(Player player, Func<Settings> getSettings)
        {
            this.player = player;
            this.getSettings = getSettings;
            Text = "云间练琴 · 简谱";
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            MinimumSize = new Size(340, 108);
            Font = new Font("Microsoft YaHei UI", 10);
            ResizeEnd += delegate { if (LayoutEdited != null) LayoutEdited(); };
        }

        public void SetLocked(bool value)
        {
            Locked = value;
            Native.PassThrough(this, value);
            RenderLayered();
        }

        protected override void WndProc(ref Message m)
        {
            if (m.Msg == 0x84)
            {
                if (Locked) { m.Result = new IntPtr(-1); return; }
                var p = PointToClient(new Point(unchecked((short)m.LParam.ToInt64()), unchecked((short)(m.LParam.ToInt64() >> 16))));
                m.Result = new IntPtr(p.X > Width - 18 && p.Y > Height - 18 ? 17 : 2);
                return;
            }
            base.WndProc(ref m);
        }

        protected override void PaintLayered(Graphics g, int width, int height, bool snapshotMode)
        {
            Settings cfg = getSettings();
            OverlaySkin skin = OverlaySkin.ForName(cfg.Skin);
            if (snapshotMode) g.Clear(skin.PreviewBackdrop);

            // Frosted rounded glass capsule
            using (var bgPath = Theme.RoundedRect(new RectangleF(1, 1, width - 3, height - 3), 16f))
            using (var bgBrush = new SolidBrush(skin.GlassPanel))
            using (var border = new Pen(Locked ? skin.GlassBorder : skin.ActiveRim, Locked ? 1.2f : 2f))
            {
                g.FillPath(bgBrush, bgPath);
                g.DrawPath(border, bgPath);
            }

            // Header bar: song title + badges + clock
            string titleText = player.Song == null ? "暂无曲目" : player.Song.Title;
            string meta = Theme.Time(player.Position) + " / " + Theme.Time(player.Song == null ? 0 : player.Song.Duration)
                + "  ·  " + player.Speed.ToString("0.00") + "×";
            if (player.HasAbLoop) meta += "  ·  A-B";
            using (var titleFont = new Font("Microsoft YaHei UI", 9f, FontStyle.Bold))
            using (var metaFont = new Font("Segoe UI", 8.5f))
            using (var titleBrush = new SolidBrush(skin.KeyIdleText))
            using (var metaBrush = new SolidBrush(skin.CapsuleMuted))
            using (var leftFmt = new StringFormat { Alignment = StringAlignment.Near, LineAlignment = StringAlignment.Center, Trimming = StringTrimming.EllipsisCharacter, FormatFlags = StringFormatFlags.NoWrap })
            using (var rightFmt = new StringFormat { Alignment = StringAlignment.Far, LineAlignment = StringAlignment.Center, FormatFlags = StringFormatFlags.NoWrap })
            {
                g.DrawString(titleText, titleFont, titleBrush, new RectangleF(14, 6, width * 0.56f, 22), leftFmt);
                g.DrawString(meta, metaFont, metaBrush, new RectangleF(width * 0.56f, 6, width * 0.44f - 14, 22), rightFmt);
            }

            if (player.Song == null) return;

            float trackTop = 32f;
            float trackBottom = height - 12f;
            float trackH = Math.Max(36f, trackBottom - trackTop);
            float hitX = Math.Max(68f, width * 0.20f);
            float pxPerMs = 0.145f;
            double pos = player.IsCountingDown ? player.Position - player.CountdownMs : player.Position;

            // Clip timeline inside rounded track
            var state = g.Save();
            g.SetClip(new RectangleF(10, trackTop, width - 20, trackH));

            // Subtle scrolling beat gridlines every 1000 ms
            double firstSec = Math.Floor((pos - hitX / pxPerMs) / 1000.0) * 1000.0;
            double endMs = pos + (width - hitX) / pxPerMs + 500;
            using (var gridPen = new Pen(Color.FromArgb(30, skin.GlassBorder), 1f))
            {
                for (double t = Math.Max(0, firstSec); t <= endMs; t += 1000.0)
                {
                    float gx = hitX + (float)((t - pos) * pxPerMs);
                    g.DrawLine(gridPen, gx, trackTop + 2, gx, trackBottom - 2);
                }
            }

            // A-B Loop highlight band
            if (player.LoopA.HasValue)
            {
                float ax = hitX + (float)((player.LoopA.Value - pos) * pxPerMs);
                float bx = player.LoopB.HasValue ? hitX + (float)((player.LoopB.Value - pos) * pxPerMs) : width - 10;
                if (player.LoopB.HasValue && bx > ax)
                {
                    using (var abFill = new SolidBrush(Color.FromArgb(30, skin.ApproachRing)))
                        g.FillRectangle(abFill, Math.Max(10, ax), trackTop, Math.Min(width - 10, bx) - Math.Max(10, ax), trackH);
                }
                using (var abPen = new Pen(Color.FromArgb(190, skin.ApproachRing), 1.8f) { DashStyle = DashStyle.Dash })
                {
                    if (ax >= 10 && ax <= width - 10) g.DrawLine(abPen, ax, trackTop, ax, trackBottom);
                    if (player.LoopB.HasValue && bx >= 10 && bx <= width - 10) g.DrawLine(abPen, bx, trackTop, bx, trackBottom);
                }
            }

            // Golden vertical hit-line with luminous aura
            using (var hitGlow = new Pen(Color.FromArgb(65, skin.HitLine), 8f))
                g.DrawLine(hitGlow, hitX, trackTop, hitX, trackBottom);
            using (var hitLine = new Pen(skin.HitLine, 2.4f))
                g.DrawLine(hitLine, hitX, trackTop, hitX, trackBottom);

            // True millisecond-proportional smooth-scrolling rhythmic notes
            List<Note> events = player.CurrentEvents;
            double minVisible = pos - (hitX + 80) / pxPerMs;
            double maxVisible = pos + (width - hitX + 80) / pxPerMs;
            using (var singleFont = new Font("Segoe UI", trackH < 64 ? 12.5f : 14.5f, FontStyle.Bold))
            using (var chordFont = new Font("Segoe UI", trackH < 64 ? 9.5f : 10.5f, FontStyle.Bold))
            {
                for (int i = 0; i < events.Count; i++)
                {
                    Note note = events[i];
                    if (note.Time + note.Duration < minVisible) continue;
                    if (note.Time > maxVisible) break;

                    float x = hitX + (float)((note.Time - pos) * pxPerMs);
                    float tailW = Math.Max(10f, note.Duration * pxPerMs);
                    bool active = !player.IsCountingDown && note.Time <= pos && pos < note.Time + note.Duration;
                    bool passed = note.Time + note.Duration <= pos;
                    bool isChord = note.Keys.Length > 1;
                    int alpha = passed ? 95 : 245;

                    // Duration tail ribbon
                    float ribbonY = trackTop + trackH * 0.43f;
                    RectangleF ribbon = new RectangleF(x, ribbonY, tailW, Math.Max(8f, trackH * 0.16f));
                    Color tailColor = active ? Color.FromArgb(190, skin.ActiveFillTop)
                        : passed ? Color.FromArgb(45, skin.GlassBorder)
                        : Color.FromArgb(85, isChord ? skin.WaterfallChord : skin.WaterfallSingle);
                    using (var rp = Theme.RoundedRect(ribbon, 4f))
                    using (var rb = new SolidBrush(tailColor))
                        g.FillPath(rb, rp);

                    // Note pill / vertical chord stack
                    if (!isChord)
                    {
                        float pillW = 34f, pillH = Math.Min(36f, trackH - 12f);
                        RectangleF pill = new RectangleF(x - pillW * 0.3f, trackTop + (trackH - pillH) / 2f, pillW, pillH);
                        Color bg = active ? skin.ActiveFillTop : passed ? Color.FromArgb(95, skin.KeyIdleFill) : Color.FromArgb(228, skin.KeyIdleFill);
                        Color rim = active ? skin.ActiveRim : passed ? Color.FromArgb(90, skin.KeyIdleRim) : skin.WaterfallSingle;
                        using (var pp = Theme.RoundedRect(pill, 9f))
                        using (var fill = new SolidBrush(bg))
                        using (var pen = new Pen(rim, active ? 2.2f : 1.3f))
                        {
                            g.FillPath(fill, pp);
                            g.DrawPath(pen, pp);
                        }
                        Theme.DrawStringCentered(g, Songs.SolfegeLabel(note.Keys[0]), singleFont,
                            Color.FromArgb(alpha, active ? Color.White : skin.KeyIdleText), pill);
                    }
                    else
                    {
                        int showCount = Math.Min(4, note.Keys.Length);
                        float pillW = 38f;
                        float pillH = Math.Min(trackH - 6f, Math.Max(36f, showCount * 16f + 6f));
                        RectangleF pill = new RectangleF(x - pillW * 0.3f, trackTop + (trackH - pillH) / 2f, pillW, pillH);
                        Color bg = active ? skin.ActiveFillTop : passed ? Color.FromArgb(95, skin.KeyIdleFill) : Color.FromArgb(232, skin.KeyIdleFill);
                        Color rim = active ? skin.ActiveRim : passed ? Color.FromArgb(90, skin.KeyIdleRim) : skin.WaterfallChord;
                        using (var pp = Theme.RoundedRect(pill, 10f))
                        using (var fill = new SolidBrush(bg))
                        using (var pen = new Pen(rim, active ? 2.2f : 1.4f))
                        {
                            g.FillPath(fill, pp);
                            g.DrawPath(pen, pp);
                        }
                        // Stack highest pitch on top, lowest on bottom
                        float rowH = pillH / showCount;
                        for (int r = 0; r < showCount; r++)
                        {
                            int keyIdx = note.Keys[note.Keys.Length - 1 - r];
                            RectangleF rowRect = new RectangleF(pill.X, pill.Y + r * rowH, pill.Width, rowH);
                            Theme.DrawStringCentered(g, Songs.SolfegeLabel(keyIdx), chordFont,
                                Color.FromArgb(alpha, active ? Color.White : skin.WaterfallChord), rowRect);
                        }
                    }
                }
            }
            g.Restore(state);

            if (!Locked)
            {
                using (var pen = new Pen(skin.ApproachRing, 2f))
                    g.DrawLine(pen, width - 16, height - 5, width - 5, height - 16);
            }
        }
    }

    internal sealed class FloatingControlActions
    {
        public Action Play;
        public Action LockLayout;
        public Action Library;
        public Action Hide;
        public Action Score;
        public Action Exit;
        public Action CycleSpeed;
        public Action CycleAbLoop;
        public Action CycleDifficulty;
        public Action CycleVisualMode;
        public Action CycleInstrument;
        public Action CycleLabelMode;
        public Action ToggleSkin;
        public Action TogglePrelight;
    }

    internal sealed class FloatingControls : OverlayWindow
    {
        public readonly Button PlayButton;
        public readonly Button LockButton;
        public readonly TrackBar Progress;
        readonly Button speedBtn;
        readonly Button abBtn;
        readonly Button diffBtn;
        readonly Button modeBtn;
        readonly Button soundBtn;
        readonly Button labelBtn;
        readonly Button skinBtn;
        readonly Button prelightBtn;
        readonly Button scoreBtn;
        readonly List<Button> themedButtons = new List<Button>();
        readonly Label title;
        readonly Label time;
        OverlaySkin currentSkin = OverlaySkin.Starlight;
        bool refreshing;
        public event Action<double> Seek;
        public event Action LayoutEdited;

        public FloatingControls(FloatingControlActions actions)
        {
            Text = "云间练琴 · 播放控制";
            FormBorderStyle = FormBorderStyle.None;
            ShowInTaskbar = false;
            BackColor = currentSkin.CapsuleBg;
            Font = new Font("Microsoft YaHei UI", 8.5f);
            Opacity = 0.95;
            DoubleBuffered = true;
            ClientSize = new Size(548, 148);
            MinimumSize = new Size(548, 148);

            title = new Label
            {
                Bounds = new Rectangle(14, 6, 396, 24),
                ForeColor = currentSkin.CapsuleText,
                BackColor = Color.Transparent,
                Font = new Font("Microsoft YaHei UI", 9f, FontStyle.Bold),
                AutoEllipsis = true,
                TextAlign = ContentAlignment.MiddleLeft,
                Cursor = Cursors.SizeAll
            };
            title.MouseDown += delegate(object s, MouseEventArgs e) { if (e.Button == MouseButtons.Left) Native.Drag(this); };
            Controls.Add(title);

            time = new Label
            {
                Bounds = new Rectangle(414, 6, 120, 24),
                TextAlign = ContentAlignment.MiddleRight,
                ForeColor = currentSkin.CapsuleMuted,
                BackColor = Color.Transparent,
                Font = new Font("Segoe UI", 8.5f),
                Cursor = Cursors.SizeAll
            };
            time.MouseDown += delegate(object s, MouseEventArgs e) { if (e.Button == MouseButtons.Left) Native.Drag(this); };
            Controls.Add(time);

            // Row 1: Transport & Overlay actions
            var row1 = new FlowLayoutPanel
            {
                Bounds = new Rectangle(10, 32, 528, 36),
                WrapContents = false,
                BackColor = Color.Transparent
            };
            row1.Controls.Add(AddBtn(Theme.DarkIcon("\uE8F1", "打开曲库", actions.Library, 36, 32)));
            row1.Controls.Add(AddBtn(Theme.DarkIcon("\uE892", "后退 2 秒", delegate { if (Seek != null) Seek(-1); }, 36, 32)));
            PlayButton = Theme.DarkIcon("\uE768", "播放 / 暂停 · Ctrl+Alt+P", actions.Play, 44, 32);
            row1.Controls.Add(PlayButton);
            row1.Controls.Add(AddBtn(Theme.DarkIcon("\uE893", "前进 2 秒", delegate { if (Seek != null) Seek(-2); }, 36, 32)));
            speedBtn = AddBtn(Theme.DarkPill("1.0×", "切换倍速 (0.25×~1.5×)", actions.CycleSpeed, 56, 32));
            row1.Controls.Add(speedBtn);
            abBtn = AddBtn(Theme.DarkPill("A-B", "A-B 片段循环 (点一次设A / 再点设B / 再点清除)", actions.CycleAbLoop, 54, 32));
            row1.Controls.Add(abBtn);
            LockButton = AddBtn(Theme.DarkIcon("\uE785", "锁定 / 编辑布局 · Ctrl+Alt+L", actions.LockLayout, 36, 32));
            row1.Controls.Add(LockButton);
            scoreBtn = AddBtn(Theme.DarkIcon("\uE8A5", "显示 / 隐藏简谱", actions.Score, 36, 32));
            row1.Controls.Add(scoreBtn);
            row1.Controls.Add(AddBtn(Theme.DarkIcon("\uE890", "隐藏悬浮窗 · Ctrl+Alt+H", actions.Hide, 36, 32)));
            row1.Controls.Add(AddBtn(Theme.DarkIcon("\uE8BB", "退出程序", actions.Exit, 36, 32)));
            Controls.Add(row1);

            // Row 2: Practice superpowers (Simplify, VisualMode, Sound, Labels, Skin, Prelight)
            var row2 = new FlowLayoutPanel
            {
                Bounds = new Rectangle(10, 72, 528, 32),
                WrapContents = false,
                BackColor = Color.Transparent
            };
            diffBtn = AddBtn(Theme.DarkPill("原谱", "简化模式：原谱 / 单指旋律 / 双手精简", actions.CycleDifficulty, 72, 28));
            modeBtn = AddBtn(Theme.DarkPill("星环", "提示视图：星环缩圈 / 治愈瀑布流", actions.CycleVisualMode, 72, 28));
            soundBtn = AddBtn(Theme.DarkPill("钢琴", "内置音色：静音 / 高音钢琴 / 空灵竖琴 / 木质卡林巴", actions.CycleInstrument, 76, 28));
            labelBtn = AddBtn(Theme.DarkPill("键位", "琴键标签：PC键位 / 简谱 / 1-15 / 极简", actions.CycleLabelMode, 74, 28));
            skinBtn = AddBtn(Theme.DarkPill("星光", "切换悬浮皮肤：云海星光 / 霞谷暗夜", actions.ToggleSkin, 72, 28));
            prelightBtn = AddBtn(Theme.DarkPill("预告:关", "下一音黄色预告边框与星环：默认关闭（哪里亮了点哪里）", actions.TogglePrelight, 86, 28));
            row2.Controls.Add(diffBtn);
            row2.Controls.Add(modeBtn);
            row2.Controls.Add(soundBtn);
            row2.Controls.Add(labelBtn);
            row2.Controls.Add(skinBtn);
            row2.Controls.Add(prelightBtn);
            Controls.Add(row2);

            Progress = new PassiveTrackBar
            {
                Bounds = new Rectangle(10, 108, 528, 34),
                Maximum = 10000,
                TickStyle = TickStyle.None,
                AutoSize = false,
                BackColor = currentSkin.CapsuleBg
            };
            Progress.Scroll += delegate { if (!refreshing && Seek != null) Seek(Progress.Value / 10000.0); };
            Controls.Add(Progress);

            MouseDown += delegate(object s, MouseEventArgs e) { if (e.Button == MouseButtons.Left) Native.Drag(this); };
            ResizeEnd += delegate { if (LayoutEdited != null) LayoutEdited(); };
            Native.ApplyRoundRegion(this, 14);
        }

        Button AddBtn(Button btn)
        {
            themedButtons.Add(btn);
            return btn;
        }

        protected override void OnPaint(PaintEventArgs e)
        {
            base.OnPaint(e);
            using (var path = Theme.RoundedRect(new RectangleF(0.5f, 0.5f, Width - 2f, Height - 2f), 14f))
            using (var pen = new Pen(currentSkin.GlassBorder, 1.2f))
                e.Graphics.DrawPath(pen, path);
        }

        public void Render(Player player, bool locked, Settings cfg)
        {
            OverlaySkin skin = OverlaySkin.ForName(cfg.Skin);
            if (skin != currentSkin)
            {
                currentSkin = skin;
                BackColor = skin.CapsuleBg;
                Progress.BackColor = skin.CapsuleBg;
                title.ForeColor = skin.CapsuleText;
                time.ForeColor = skin.CapsuleMuted;
                foreach (var btn in themedButtons)
                {
                    btn.BackColor = skin.CapsuleButtonBg;
                    btn.ForeColor = skin.CapsuleText;
                    btn.FlatAppearance.MouseOverBackColor = skin.CapsuleButtonHover;
                }
                Invalidate();
            }

            string badge = player.IsCountingDown ? (" · 倒计时 " + player.CountdownNumber)
                : (!locked ? " · 布局编辑" : (player.HasAbLoop ? " · A-B 循环" : ""));
            title.Text = (player.Song == null ? "云间练琴" : player.Song.Title) + badge;
            PlayButton.Text = player.Playing ? "\uE769" : "\uE768";
            PlayButton.BackColor = player.Playing ? skin.CapsuleWarm : skin.CapsuleAccent;
            PlayButton.ForeColor = Color.White;
            PlayButton.FlatAppearance.MouseOverBackColor = player.Playing ? skin.CapsuleWarm : skin.CapsuleAccent;

            LockButton.Text = locked ? "\uE72E" : "\uE785";
            LockButton.BackColor = locked ? skin.CapsuleButtonBg : skin.CapsuleWarm;
            LockButton.ForeColor = locked ? skin.CapsuleText : Color.FromArgb(24, 24, 24);

            scoreBtn.BackColor = cfg.ScoreVisible ? skin.CapsuleAccent : skin.CapsuleButtonBg;

            speedBtn.Text = player.Speed.ToString("0.##") + "×";
            if (player.HasAbLoop)
            {
                abBtn.Text = "A⇄B";
                abBtn.BackColor = skin.CapsuleWarm;
                abBtn.ForeColor = Color.FromArgb(24, 24, 24);
            }
            else if (player.LoopA.HasValue)
            {
                abBtn.Text = "设B点";
                abBtn.BackColor = skin.CapsuleAccent;
                abBtn.ForeColor = Color.White;
            }
            else
            {
                abBtn.Text = "A-B";
                abBtn.BackColor = skin.CapsuleButtonBg;
                abBtn.ForeColor = skin.CapsuleText;
            }

            diffBtn.Text = player.Difficulty == DifficultyMode.MelodyOnly ? "单指"
                : player.Difficulty == DifficultyMode.TwoHand ? "双手" : "原谱";
            modeBtn.Text = cfg.VisualMode == "Waterfall" ? "瀑布流" : "星环";
            soundBtn.Text = cfg.Instrument == "Off" ? "静音"
                : cfg.Instrument == "Harp" ? "竖琴"
                : cfg.Instrument == "Kalimba" ? "卡林巴" : "钢琴";
            labelBtn.Text = cfg.LabelMode == "Solfege" ? "简谱"
                : cfg.LabelMode == "Numbers" ? "1-15"
                : cfg.LabelMode == "Minimal" ? "极简" : "PC键位";
            skinBtn.Text = cfg.Skin == "Dusk" ? "霞谷" : "星光";
            prelightBtn.Text = cfg.ShowPrelight ? "预告:开" : "预告:关";
            prelightBtn.BackColor = cfg.ShowPrelight ? skin.CapsuleWarm : skin.CapsuleButtonBg;
            prelightBtn.ForeColor = cfg.ShowPrelight ? Color.FromArgb(24, 24, 24) : skin.CapsuleText;

            time.Text = Theme.Time(player.Position) + " / " + Theme.Time(player.Song == null ? 0 : player.Song.Duration);
            refreshing = true;
            Progress.Value = player.Song == null ? 0 : Math.Max(0, Math.Min(10000, (int)(player.Position / player.Song.Duration * 10000)));
            refreshing = false;
        }
    }
}
