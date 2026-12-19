using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Threading;
using System.Threading.Tasks;
using System.Windows.Forms;

namespace Grass
{
    using Obj = Dictionary<string, object>;
    using Timer = System.Windows.Forms.Timer;

    static class Program
    {
        [STAThread]
        static void Main()
        {
            using (var onlyInstance = new Mutex(false, @"Local\grass.desktop." + Api.Hash(Disk.Home)))
            {
                try { if (!onlyInstance.WaitOne(0)) return; }
                catch (AbandonedMutexException) {}
                try
                {
                    Application.EnableVisualStyles();
                    Application.SetCompatibleTextRenderingDefault(false);
                    Application.Run(new Desktop());
                }
                finally { onlyInstance.ReleaseMutex(); }
            }
        }
    }

    sealed class Desktop : Form
    {
        static readonly Color Paper = Color.FromArgb(247, 248, 244);
        static readonly Color Forest = Color.FromArgb(30, 60, 50);
        static readonly Color Ink = Color.FromArgb(32, 47, 42);
        static readonly Color Muted = Color.FromArgb(91, 109, 100);
        static readonly Color Pale = Color.FromArgb(222, 237, 221);
        static readonly Dictionary<string, string> BuiltIn = new Dictionary<string, string>
        {{"finance","理财"},{"diary","电波"},{"art","艺术"},{"interests","技术与兴趣"},{"recommendations","推荐"}};

        readonly Label account = new Label(), status = new Label(), count = new Label();
        readonly TextBox search = new TextBox();
        readonly ComboBox category = new ComboBox(), filter = new ComboBox();
        readonly ListBox list = new ListBox();
        readonly FlowLayoutPanel reader = new FlowLayoutPanel();
        readonly Panel readerHost = new Panel();
        readonly Button read = Button("标为未读"), star = Button("收藏"), original = Button("打开原文");
        readonly Button refresh = Button("同步"), settings = Button("连接"), feeds = Button("订阅");
        readonly Timer periodic = new Timer {Interval = 30000}, syncSoon = new Timer {Interval = 1400},
            scrollIdle = new Timer {Interval = 650};
        Library library;
        Article selected;
        List<Article> visible = new List<Article>();
        bool building, busy, pendingSync, fetchLater, needSignIn, scrollTouched;
        double displayedProgress, savedProgress;
        int readerGeneration, feedTicks;

        [DllImport("user32.dll", CharSet = CharSet.Unicode)]
        static extern IntPtr SendMessage(IntPtr window, int message, IntPtr wParam, string text);

        public Desktop()
        {
            Text = "grass";
            Font = new Font("Microsoft YaHei UI", 9);
            BackColor = Paper;
            ForeColor = Ink;
            StartPosition = FormStartPosition.CenterScreen;
            ClientSize = new Size(1120, 750);
            MinimumSize = new Size(850, 570);
            AutoScaleMode = AutoScaleMode.Dpi;
            Build();
            filter.SelectedIndex = 1;
            Bind();
            Shown += async delegate
            {
                try
                {
                    var session = Disk.LoadSession();
                    if (session != null) library = new Library(session);
                }
                catch (Exception) { SetStatus("本机连接或缓存读取失败，请重新连接。"); }
                Redraw();
                ShowReader();
                periodic.Start();
                if (library != null) await Sync(true);
            };
        }

        static Font Type(float size, FontStyle weight = FontStyle.Regular)
        {
            return new Font("Microsoft YaHei UI", size, weight);
        }
        static Button Button(string title)
        {
            var button = new Button {Text = title, AutoSize = true, MinimumSize = new Size(72, 30), FlatStyle = FlatStyle.Flat,
                BackColor = Color.White, ForeColor = Ink, Margin = new Padding(5, 2, 0, 2), Cursor = Cursors.Hand};
            button.FlatAppearance.BorderColor = Color.FromArgb(207, 219, 209);
            return button;
        }
        static Label Label(string text, Color color)
        {
            return new Label {Text = text, ForeColor = color, AutoSize = true, UseMnemonic = false};
        }
        void Build()
        {
            var top = new Panel {Dock = DockStyle.Top, Height = 66, BackColor = Forest};
            var logo = Label("grass", Color.White);
            logo.Font = Type(21, FontStyle.Bold);
            logo.Location = new Point(19, 12);
            account.ForeColor = Color.FromArgb(205, 224, 214);
            account.AutoSize = true;
            account.Location = new Point(128, 24);
            var topActions = new FlowLayoutPanel {Dock = DockStyle.Right, FlowDirection = FlowDirection.RightToLeft,
                Width = 310, WrapContents = false, Padding = new Padding(8, 15, 16, 0)};
            topActions.Controls.Add(settings);
            topActions.Controls.Add(feeds);
            topActions.Controls.Add(refresh);
            top.Controls.Add(topActions);
            top.Controls.Add(logo);
            top.Controls.Add(account);
            status.Dock = DockStyle.Bottom;
            status.Height = 30;
            status.Padding = new Padding(17, 6, 0, 0);
            status.ForeColor = Muted;
            status.BackColor = Color.FromArgb(236, 241, 235);
            status.Text = "连接 grass 服务器后即可阅读。";

            var split = new SplitContainer {Dock = DockStyle.Fill, SplitterWidth = 5, BackColor = Color.FromArgb(223, 230, 222)};
            split.Size = new Size(1100, 640);
            split.SplitterDistance = 365;
            split.Panel1MinSize = 295;
            split.Panel2MinSize = 420;
            split.Panel1.BackColor = Paper;
            split.Panel2.BackColor = Color.White;
            var tools = new TableLayoutPanel {Dock = DockStyle.Top, Height = 120, Padding = new Padding(14, 9, 14, 4),
                ColumnCount = 2, RowCount = 3};
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 57));
            tools.ColumnStyles.Add(new ColumnStyle(SizeType.Percent, 43));
            tools.RowStyles.Add(new RowStyle(SizeType.Absolute, 36));
            tools.RowStyles.Add(new RowStyle(SizeType.Absolute, 36));
            search.Dock = DockStyle.Fill;
            search.AccessibleName = "搜索文章";
            search.HandleCreated += delegate { SendMessage(search.Handle, 0x1501, IntPtr.Zero, "搜索标题、正文或作者"); };
            search.Font = Type(10);
            search.Margin = new Padding(0, 2, 0, 0);
            tools.Controls.Add(search, 0, 0);
            tools.SetColumnSpan(search, 2);
            category.DropDownStyle = filter.DropDownStyle = ComboBoxStyle.DropDownList;
            category.Dock = filter.Dock = DockStyle.Fill;
            category.AccessibleName = "文章分类";
            filter.AccessibleName = "阅读筛选";
            category.Margin = new Padding(0, 3, 7, 0);
            filter.Margin = new Padding(0, 3, 0, 0);
            filter.Items.AddRange(new object[] {"全部文章", "未读", "收藏"});
            tools.Controls.Add(category, 0, 1);
            tools.Controls.Add(filter, 1, 1);
            count.AutoSize = true;
            count.ForeColor = Muted;
            count.Margin = new Padding(0, 5, 0, 0);
            tools.Controls.Add(count, 0, 2);
            tools.SetColumnSpan(count, 2);
            list.Dock = DockStyle.Fill;
            list.BorderStyle = BorderStyle.None;
            list.BackColor = Paper;
            list.DrawMode = DrawMode.OwnerDrawFixed;
            list.ItemHeight = 65;
            list.IntegralHeight = false;
            list.AccessibleName = "文章列表";
            split.Panel1.Controls.Add(list);
            split.Panel1.Controls.Add(tools);

            var actions = new FlowLayoutPanel {Dock = DockStyle.Top, Height = 45, Padding = new Padding(16, 5, 4, 0),
                BackColor = Color.FromArgb(250, 252, 249), WrapContents = false};
            actions.Controls.Add(read);
            actions.Controls.Add(star);
            actions.Controls.Add(original);
            readerHost.Dock = DockStyle.Fill;
            readerHost.BackColor = Color.White;
            reader.Dock = DockStyle.Fill;
            reader.AutoScroll = true;
            reader.WrapContents = false;
            reader.FlowDirection = FlowDirection.TopDown;
            reader.Padding = new Padding(28, 18, 23, 40);
            reader.TabStop = true;
            readerHost.Controls.Add(reader);
            split.Panel2.Controls.Add(readerHost);
            split.Panel2.Controls.Add(actions);
            Controls.Add(split);
            Controls.Add(status);
            Controls.Add(top);
        }

        void Bind()
        {
            search.TextChanged += delegate { if (!building) DrawList(); };
            category.SelectedIndexChanged += delegate { if (!building) DrawList(); };
            filter.SelectedIndexChanged += delegate { if (!building) DrawList(); };
            list.DrawItem += DrawRow;
            list.MouseUp += delegate(object sender, MouseEventArgs e)
            {
                var index = list.IndexFromPoint(e.Location);
                if (e.Button == MouseButtons.Left && index >= 0 && index < visible.Count) Open(visible[index]);
            };
            list.KeyDown += delegate(object sender, KeyEventArgs e)
            {
                if (e.KeyCode == Keys.Enter && list.SelectedIndex >= 0 && list.SelectedIndex < visible.Count)
                { Open(visible[list.SelectedIndex]); e.Handled = true; }
            };
            refresh.Click += async delegate { SaveProgress(); await Sync(true); };
            settings.Click += async delegate { await Connect(); };
            feeds.Click += async delegate { await EditFeeds(); };
            read.Click += delegate { if (selected != null) Change(new Obj {{"read", !selected.Read}}); };
            star.Click += delegate { if (selected != null) Change(new Obj {{"starred", !selected.Starred}}); };
            original.Click += delegate
            {
                if (selected == null) return;
                var uri = Api.WebUri(selected.Link);
                if (uri != null)
                {
                    try { Process.Start(new ProcessStartInfo(uri.AbsoluteUri) {UseShellExecute = true}); }
                    catch (Exception) { SetStatus("无法打开系统浏览器。"); }
                }
            };
            reader.Resize += delegate { SizeReader(); };
            reader.Scroll += delegate { OnScroll(); };
            reader.MouseWheel += delegate { if (IsHandleCreated) BeginInvoke(new Action(OnScroll)); };
            scrollIdle.Tick += delegate { scrollIdle.Stop(); SaveProgress(); };
            periodic.Tick += async delegate { await Sync(++feedTicks % 20 == 0); };
            syncSoon.Tick += async delegate { syncSoon.Stop(); await Sync(false); };
            FormClosing += delegate { SaveProgress(); };
            KeyPreview = true;
            KeyDown += async delegate(object sender, KeyEventArgs e)
            {
                if (e.KeyCode == Keys.F5) { e.Handled = true; SaveProgress(); await Sync(true); }
                if (e.Control && e.KeyCode == Keys.F) { e.Handled = true; search.Focus(); search.SelectAll(); }
            };
        }

        async Task Connect()
        {
            if (busy) return;
            SaveProgress();
            using (var dialog = new ConnectionDialog(library == null ? null : library.Api))
            {
                if (dialog.ShowDialog(this) != DialogResult.OK) return;
                if (dialog.Disconnect)
                {
                    try { Disk.ClearSession(); }
                    catch (Exception) { SetStatus("无法清除本机登录，请稍后重试。"); return; }
                    needSignIn = false;
                    library = null;
                    selected = null;
                    SetStatus("已退出本机。");
                    Redraw();
                    ShowReader();
                    return;
                }
                busy = true;
                SetStatus("正在连接 grass…");
                Redraw();
                try
                {
                    var api = await Task.Run(() => new Api(dialog.Address, dialog.User, "").Login(dialog.Password));
                    var next = new Library(api);
                    Disk.SaveSession(api);
                    library = next;
                    selected = null;
                    needSignIn = false;
                    ShowReader();
                }
                catch (Exception error) { SetStatus(Error(error)); }
                finally { busy = false; Redraw(); }
            }
            if (library != null && !needSignIn) await Sync(true);
        }

        async Task Sync(bool fetchFeeds)
        {
            if (library == null || needSignIn) return;
            if (busy)
            {
                pendingSync = true;
                fetchLater |= fetchFeeds;
                return;
            }
            busy = true;
            var source = library;
            SetStatus("正在同步…");
            Redraw();
            var failed = false;
            try
            {
                var message = await Task.Run(() => source.Synchronize(fetchFeeds));
                if (!IsDisposed) SetStatus(message + "  " + DateTime.Now.ToString("HH:mm", CultureInfo.CurrentCulture));
            }
            catch (Exception error)
            {
                failed = true;
                var auth = error as ApiError;
                if (auth != null && auth.Status == 401) needSignIn = true;
                if (!IsDisposed) SetStatus(Error(error));
            }
            finally
            {
                busy = false;
                if (!IsDisposed) Redraw();
            }
            if (IsDisposed) return;
            var again = pendingSync;
            var fetch = fetchLater;
            pendingSync = fetchLater = false;
            if (!failed && (again || source.Pending > 0)) await Sync(fetch);
        }

        static string Error(Exception error)
        {
            return error is IOException || error is ArgumentException ? error.Message : "操作未完成，请检查连接或本机存储后重试。";
        }
        void SetStatus(string text) { status.Text = text; }
        void Redraw()
        {
            settings.Enabled = !busy;
            refresh.Enabled = library != null && !busy && !needSignIn;
            feeds.Enabled = library != null && !busy;
            settings.Text = library == null || needSignIn ? "连接" : "账号";
            account.Text = library == null ? "Windows 阅读器" : library.Api.User + (library.Pending == 0 ? "" : "   ·   " + library.Pending + " 项待同步");
            building = true;
            var prior = category.SelectedItem as Choice;
            category.Items.Clear();
            category.Items.Add(new Choice("", "全部分类"));
            foreach (var item in BuiltIn) category.Items.Add(new Choice(item.Key, item.Value));
            if (library != null)
                foreach (var group in library.Groups.Where(g => !BuiltIn.ContainsKey(g.Text("id"))))
                    category.Items.Add(new Choice(group.Text("id"), group.Object("data").Text("title")));
            category.SelectedIndex = Math.Max(0, category.Items.Cast<Choice>().ToList().FindIndex(g => g.Id == (prior == null ? "" : prior.Id)));
            building = false;
            DrawList();
        }
        void DrawList()
        {
            var all = library == null ? new List<Article>() : library.Articles();
            if (selected != null)
            {
                var update = all.FirstOrDefault(a => a.Id == selected.Id);
                if (update != null)
                {
                    var changed = update.Data != selected.Data && Json.Encode(update.Data) != Json.Encode(selected.Data);
                    var remoteProgress = !scrollTouched && Math.Abs(savedProgress - update.Progress) >= .005;
                    selected = update;
                    if (changed) ShowReader(displayedProgress);
                    else if (remoteProgress) RestoreProgress(update.Progress);
                }
                else
                {
                    selected = null;
                    ShowReader();
                }
            }
            var group = category.SelectedItem as Choice;
            var query = search.Text.Trim();
            var mode = filter.SelectedIndex;
            var first = list.Items.Count > 0 && list.TopIndex >= 0 && list.TopIndex < visible.Count ? visible[list.TopIndex].Id : "";
            visible = all.Where(a => (group == null || group.Id == "" || a.Category == group.Id) &&
                (mode != 1 || !a.Read) && (mode != 2 || a.Starred) &&
                (query.Length == 0 || Contains(a.Title,query) || Contains(a.Source,query) || Contains(a.Author,query) || Contains(a.Body,query))).ToList();
            list.BeginUpdate();
            try
            {
                list.Items.Clear();
                list.Items.AddRange(visible.Select(a => a.Title).Cast<object>().ToArray());
                var active = selected == null ? -1 : visible.FindIndex(a => a.Id == selected.Id);
                if (active >= 0) list.SelectedIndex = active;
                var next = visible.FindIndex(a => a.Id == first);
                if (next >= 0) list.TopIndex = next;
            }
            finally { list.EndUpdate(); }
            count.Text = visible.Count + " 篇   ·   " + all.Count(a => !a.Read) + " 篇未读";
            UpdateActions();
        }
        static bool Contains(string text, string query) { return text.IndexOf(query, StringComparison.CurrentCultureIgnoreCase) >= 0; }
        static string SourceLabel(string value)
        {
            switch (value)
            {
                case "bilibili": return "B 站";
                case "tieba": return "贴吧";
                case "xhs":
                case "xiaohongshu": return "小红书";
                case "ruanyifeng": return "阮一峰";
                case "": return "grass";
                default: return value;
            }
        }
        static string ArticleDate(Article a)
        {
            DateTimeOffset stamp;
            if (!DateTimeOffset.TryParse(a.Date, out stamp)) return a.Data.Object("context").Text("displayed_time");
            var format = a.Data.Text("published_precision") == "day" ? "MM-dd" : "MM-dd HH:mm";
            return stamp.LocalDateTime.ToString(format, CultureInfo.CurrentCulture);
        }
        void DrawRow(object sender, DrawItemEventArgs e)
        {
            if (e.Index < 0 || e.Index >= visible.Count) return;
            var article = visible[e.Index];
            var active = (e.State & DrawItemState.Selected) != 0;
            using (var fill = new SolidBrush(active ? Pale : Paper))
            using (var border = new Pen(Color.FromArgb(228, 235, 227)))
            using (var dot = new SolidBrush(Forest))
            {
                e.Graphics.FillRectangle(fill, e.Bounds);
                e.Graphics.DrawLine(border, e.Bounds.Left + 12, e.Bounds.Bottom - 1, e.Bounds.Right - 12, e.Bounds.Bottom - 1);
                if (!article.Read) e.Graphics.FillEllipse(dot, e.Bounds.Left + 11, e.Bounds.Top + 18, 6, 6);
            }
            var title = new Rectangle(e.Bounds.Left + 25, e.Bounds.Top + 9, e.Bounds.Width - 35, 29);
            var caption = new Rectangle(title.X, e.Bounds.Top + 39, title.Width, 20);
            using (var bold = Type(10, article.Read ? FontStyle.Regular : FontStyle.Bold))
                TextRenderer.DrawText(e.Graphics, (article.Starred ? "★  " : "") + article.Title, bold, title, Ink,
                    TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine | TextFormatFlags.NoPrefix);
            TextRenderer.DrawText(e.Graphics, SourceLabel(article.Source) + "   " + ArticleDate(article), Font, caption, Muted,
                TextFormatFlags.EndEllipsis | TextFormatFlags.SingleLine | TextFormatFlags.NoPrefix);
        }
        void Open(Article article)
        {
            if (selected != null && selected.Id == article.Id) return;
            SaveProgress();
            selected = article;
            ShowReader();
            if (!article.Read) Change(new Obj {{"read",true}});
        }
        void UpdateActions()
        {
            read.Enabled = star.Enabled = selected != null;
            original.Enabled = selected != null && Api.WebUri(selected.Link) != null;
            read.Text = selected != null && selected.Read ? "标为未读" : "标为已读";
            star.Text = selected != null && selected.Starred ? "取消收藏" : "收藏";
        }
        void Change(Obj patch)
        {
            if (library == null || selected == null) return;
            try
            {
                library.ChangeState(selected, patch);
                Redraw();
                ScheduleSync();
            }
            catch (Exception error) { SetStatus(Error(error)); }
        }
        void ScheduleSync() { syncSoon.Stop(); syncSoon.Start(); }
        void OnScroll()
        {
            if (selected == null) return;
            var max = Math.Max(0, reader.DisplayRectangle.Height - reader.ClientSize.Height);
            if (max == 0) return;
            displayedProgress = Math.Max(0, Math.Min(1, (double)-reader.AutoScrollPosition.Y / max));
            if (Math.Abs(displayedProgress - savedProgress) < .005) return;
            scrollTouched = true;
            scrollIdle.Stop();
            scrollIdle.Start();
        }
        void SaveProgress()
        {
            if (!scrollTouched || selected == null || library == null) return;
            scrollTouched = false;
            if (Math.Abs(displayedProgress - savedProgress) < .005) return;
            try
            {
                library.ChangeState(selected, new Obj {{"progress",displayedProgress}});
                savedProgress = displayedProgress;
                ScheduleSync();
            }
            catch (Exception error) { scrollTouched = true; SetStatus(Error(error)); }
        }
        void RestoreProgress(double progress)
        {
            scrollTouched = false;
            savedProgress = displayedProgress = progress;
            var max = Math.Max(0, reader.DisplayRectangle.Height - reader.ClientSize.Height);
            reader.AutoScrollPosition = new Point(0, (int)Math.Round(progress * max));
        }
        Label ReaderText(string text, float size, Color color, bool bold = false)
        {
            var label = Label(text, color);
            label.Font = Type(size, bold ? FontStyle.Bold : FontStyle.Regular);
            label.Margin = new Padding(0, 5, 0, 9);
            reader.Controls.Add(label);
            return label;
        }
        void SizeReader()
        {
            var width = Math.Max(200, reader.ClientSize.Width - 72);
            foreach (Control item in reader.Controls)
            {
                var label = item as Label;
                if (label != null) label.MaximumSize = new Size(width, 0);
                var picture = item as PictureBox;
                if (picture != null && picture.Image != null)
                {
                    var scale = Math.Min(1.0, (double)width / picture.Image.Width);
                    picture.Size = new Size(Math.Max(1,(int)(picture.Image.Width * scale)), Math.Max(1,(int)(picture.Image.Height * scale)));
                }
            }
        }
        void ShowReader(double? position = null)
        {
            var generation = ++readerGeneration;
            reader.SuspendLayout();
            foreach (var item in reader.Controls.Cast<Control>().ToArray())
            {
                var picture = item as PictureBox;
                if (picture != null && picture.Image != null) picture.Image.Dispose();
                item.Dispose();
            }
            if (selected == null)
            {
                ReaderText(library == null ? "连接后开始阅读" : "选择一篇文章", 22, Forest, true);
                ReaderText(library == null ? "使用安卓端的 grass 账号登录。" : "点击左侧文章，或选中后按 Enter。", 11, Muted);
                SizeReader();
                reader.ResumeLayout(true);
                UpdateActions();
                return;
            }
            var article = selected;
            var place = position ?? article.Progress;
            ReaderText(SourceLabel(article.Source) + "   " + article.Author + "   " + ArticleDate(article), 10, Muted);
            ReaderText(article.Title, 22, Ink, true);
            var reason = article.Data.Text("recommendation_reason");
            if (reason.Length > 0) ReaderText(reason, 11, Forest);
            var paragraphs = article.Body.Replace("\r\n", "\n").Split(new[] {"\n\n"}, StringSplitOptions.RemoveEmptyEntries);
            foreach (var paragraph in paragraphs) ReaderText(paragraph.Trim(), 12, Ink);
            var boxes = new List<KeyValuePair<string, PictureBox>>();
            foreach (var key in article.Images.Distinct().Take(100))
            {
                var picture = new PictureBox {SizeMode = PictureBoxSizeMode.Zoom, Size = new Size(200, 60),
                    Margin = new Padding(0, 8, 0, 8), BackColor = Paper, AccessibleName = "文章配图"};
                reader.Controls.Add(picture);
                boxes.Add(new KeyValuePair<string, PictureBox>(key,picture));
            }
            SizeReader();
            reader.ResumeLayout(true);
            RestoreProgress(place);
            UpdateActions();
            if (boxes.Count > 0) LoadImages(library, generation, boxes, place);
        }
        async void LoadImages(Library source, int generation, IEnumerable<KeyValuePair<string, PictureBox>> boxes, double place)
        {
            foreach (var pair in boxes)
            {
                Bitmap bitmap = null;
                try
                {
                    bitmap = await Task.Run(() => DecodeImage(source.Image(pair.Key)));
                }
                catch (Exception) {}
                if (IsDisposed || generation != readerGeneration)
                {
                    if (bitmap != null) bitmap.Dispose();
                    return;
                }
                if (bitmap == null)
                {
                    var index = reader.Controls.GetChildIndex(pair.Value);
                    pair.Value.Dispose();
                    var unavailable = ReaderText("图片暂时无法显示", 9, Muted);
                    reader.Controls.SetChildIndex(unavailable, index);
                }
                else pair.Value.Image = bitmap;
                SizeReader();
                reader.PerformLayout();
                if (!scrollTouched && Math.Abs(savedProgress - place) < .005) RestoreProgress(place);
            }
        }

        internal static Bitmap DecodeImage(byte[] bytes)
        {
            if (WebP.IsWebP(bytes)) return WebP.Decode(bytes);
            using (var stream = new MemoryStream(bytes))
            {
                try
                {
                    using (var image = Image.FromStream(stream, true, true))
                    {
                        if ((long)image.Width * image.Height > 32000000)
                            throw new InvalidDataException("图片像素过多。");
                        return new Bitmap(image);
                    }
                }
                catch (ArgumentException)
                {
                    stream.Position = 0;
                    var source = System.Windows.Media.Imaging.BitmapFrame.Create(stream,
                        System.Windows.Media.Imaging.BitmapCreateOptions.PreservePixelFormat,
                        System.Windows.Media.Imaging.BitmapCacheOption.OnLoad);
                    if ((long)source.PixelWidth * source.PixelHeight > 32000000)
                        throw new InvalidDataException("图片像素过多。");
                    var pixels = new System.Windows.Media.Imaging.FormatConvertedBitmap(source,
                        System.Windows.Media.PixelFormats.Bgra32, null, 0);
                    var stride = pixels.PixelWidth * 4;
                    var buffer = new byte[stride * pixels.PixelHeight];
                    pixels.CopyPixels(buffer, stride, 0);
                    var bitmap = new Bitmap(pixels.PixelWidth, pixels.PixelHeight, System.Drawing.Imaging.PixelFormat.Format32bppArgb);
                    var locked = bitmap.LockBits(new Rectangle(0, 0, bitmap.Width, bitmap.Height),
                        System.Drawing.Imaging.ImageLockMode.WriteOnly, bitmap.PixelFormat);
                    try
                    {
                        for (var row = 0; row < bitmap.Height; row++)
                            Marshal.Copy(buffer, row * stride, IntPtr.Add(locked.Scan0, row * locked.Stride), stride);
                    }
                    finally { bitmap.UnlockBits(locked); }
                    return bitmap;
                }
            }
        }

        async Task EditFeeds()
        {
            if (library == null) return;
            using (var dialog = new FeedDialog(library))
            {
                dialog.ShowDialog(this);
                Redraw();
                if (dialog.Changed) await Sync(true);
            }
        }
    }

    sealed class Choice
    {
        public readonly string Id, Title;
        public Choice(string id, string title) { Id=id; Title=title; }
        public override string ToString() { return Title; }
    }

    sealed class ConnectionDialog : Form
    {
        readonly ComboBox address = new ComboBox();
        readonly TextBox user = new TextBox(), password = new TextBox();
        public string Address { get { return address.Text; } }
        public string User { get { return user.Text.Trim(); } }
        public string Password { get { return password.Text; } }
        public bool Disconnect { get; private set; }
        public ConnectionDialog(Api current)
        {
            Text = "连接 grass";
            Font = new Font("Microsoft YaHei UI", 9);
            ClientSize = new Size(470, 235);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            StartPosition = FormStartPosition.CenterParent;
            address.Items.AddRange(new object[] {Api.Lan,Api.Public});
            address.Text = current == null ? Api.Lan : current.Base;
            user.Text = current == null ? "" : current.User;
            password.UseSystemPasswordChar = true;
            AddRow("服务器地址",address,25);
            AddRow("grass 用户名",user,70);
            AddRow("grass 密码",password,115);
            var connect = new Button {Text = "登录", Width = 83, Left = 274, Top = 178, Height = 30};
            var cancel = new Button {Text = "取消", Width = 76, Left = 370, Top = 178, Height = 30, DialogResult = DialogResult.Cancel};
            var logout = new Button {Text = "退出本机", Width = 88, Left = 24, Top = 178, Height = 30, Visible = current != null};
            connect.Click += delegate
            {
                try
                {
                    Api.Normalize(Address);
                    if (User.Length == 0 || Password.Length == 0) throw new ArgumentException("请输入 grass 的用户名和密码。");
                    DialogResult = DialogResult.OK;
                }
                catch (ArgumentException e) { MessageBox.Show(this,e.Message,Text); }
            };
            logout.Click += delegate { Disconnect = true; DialogResult = DialogResult.OK; };
            Controls.AddRange(new Control[] {connect,cancel,logout});
            AcceptButton = connect;
            CancelButton = cancel;
        }
        void AddRow(string title, Control input, int top)
        {
            input.SetBounds(133,top,312,26);
            input.AccessibleName = title;
            Controls.Add(new Label {Text = title, Left = 24, Top = top + 4, AutoSize = true});
            Controls.Add(input);
        }
    }

    sealed class FeedDialog : Form
    {
        readonly Library library;
        readonly ListBox list = new ListBox();
        readonly TextBox title = new TextBox(), url = new TextBox();
        readonly ComboBox group = new ComboBox();
        readonly CheckBox enabled = new CheckBox {Text = "启用订阅", Checked = true};
        List<Obj> rows;
        bool refreshing;
        public bool Changed { get; private set; }
        public FeedDialog(Library library)
        {
            this.library = library;
            Text = "订阅";
            Font = new Font("Microsoft YaHei UI", 9);
            ClientSize = new Size(675, 355);
            FormBorderStyle = FormBorderStyle.FixedDialog;
            MaximizeBox = MinimizeBox = false;
            StartPosition = FormStartPosition.CenterParent;
            list.SetBounds(14,15,237,325);
            list.AccessibleName = "已同步的订阅";
            Controls.Add(list);
            Add("名称", title, 20);
            Add("订阅地址", url, 70);
            Add("主分组", group, 120);
            group.DropDownStyle = ComboBoxStyle.DropDownList;
            group.Items.Add(new Choice("","无分组"));
            foreach (var g in library.Groups) group.Items.Add(new Choice(g.Text("id"),g.Object("data").Text("title")));
            enabled.SetBounds(272,166,210,27);
            Controls.Add(enabled);
            var add = new Button {Text="新订阅",Left=272,Top=217,Width=80,Height=31};
            var save = new Button {Text="保存",Left=361,Top=217,Width=80,Height=31};
            var remove = new Button {Text="移除",Left=450,Top=217,Width=80,Height=31};
            var done = new Button {Text="完成",Left=575,Top=299,Width=80,Height=31,DialogResult=DialogResult.OK};
            list.SelectedIndexChanged += delegate { if (!refreshing) Fill(); };
            add.Click += delegate { list.ClearSelected(); Fill(); title.Focus(); };
            save.Click += delegate { SaveFeed(); };
            remove.Click += delegate
            {
                var row = Selected();
                if (row == null || MessageBox.Show(this,"从账号移除此订阅？安卓端将在同步后更新。",Text,MessageBoxButtons.OKCancel) != DialogResult.OK) return;
                try { library.ChangeSubscription(row.Text("id"), new Obj(), true); Changed=true; Reload(""); }
                catch (IOException e) { MessageBox.Show(this,e.Message,Text); }
            };
            Controls.AddRange(new Control[] {add,save,remove,done});
            Reload("");
        }
        void Add(string label, Control control, int top)
        {
            Controls.Add(new Label {Text=label,Left=271,Top=top+3,AutoSize=true});
            control.SetBounds(355,top,298,27);
            control.AccessibleName = label;
            Controls.Add(control);
        }
        Obj Selected() { return list.SelectedIndex >= 0 ? rows[list.SelectedIndex] : null; }
        void Reload(string id)
        {
            refreshing=true;
            rows=library.Subscriptions;
            list.Items.Clear();
            foreach (var r in rows)
            {
                var data = r.Object("data");
                list.Items.Add(data.Text("title").Length > 0 ? data.Text("title") : data.Text("url"));
            }
            list.SelectedIndex=rows.FindIndex(r => r.Text("id")==id);
            refreshing=false;
            Fill();
        }
        void Fill()
        {
            var data=Selected().Object("data");
            title.Text=data.Text("title");
            url.Text=data.Text("url");
            enabled.Checked=data.Bool("enabled",true);
            var id=data.Array("group_ids").OfType<string>().FirstOrDefault() ?? "";
            group.SelectedIndex=Math.Max(0,group.Items.Cast<Choice>().ToList().FindIndex(x=>x.Id==id));
        }
        void SaveFeed()
        {
            try
            {
                var address=url.Text.Trim();
                var uri=Api.WebUri(address);
                if (uri == null || uri.Scheme != Uri.UriSchemeHttps || uri.Fragment.Length > 0) throw new ArgumentException("请输入 HTTPS 订阅地址。");
                var row=Selected();
                var id=row == null ? Guid.NewGuid().ToString() : row.Text("id");
                if (rows.Any(r=>r.Text("id")!=id && r.Object("data").Text("url")==address)) throw new ArgumentException("此地址已订阅。");
                var data=row.Object("data");
                var oldGroups=data.Array("group_ids").OfType<string>().ToArray();
                var chosen=((Choice)group.SelectedItem).Id;
                var groups=String.IsNullOrEmpty(chosen) ? new string[0] : new[] {chosen}.Concat(oldGroups.Skip(1).Where(g=>g!=chosen)).ToArray();
                var patch=new Obj();
                var name=title.Text.Trim();
                if (name.Length > 200 || address.Length > 2000) throw new ArgumentException("订阅名称或地址过长。");
                if (row == null || data.Text("url")!=address) patch["url"]=address;
                if (row == null || data.Text("title")!=name) patch["title"]=name;
                if (row == null || data.Bool("enabled",true)!=enabled.Checked) patch["enabled"]=enabled.Checked;
                if (row == null || !oldGroups.SequenceEqual(groups)) patch["group_ids"]=groups;
                if (row == null) patch["order"]=rows.Count;
                if (patch.Count == 0) return;
                library.ChangeSubscription(id,patch);
                Changed=true;
                Reload(id);
            }
            catch (ArgumentException e) { MessageBox.Show(this,e.Message,Text); }
            catch (IOException e) { MessageBox.Show(this,e.Message,Text); }
        }
    }
}
