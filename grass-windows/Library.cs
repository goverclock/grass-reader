using System;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Security.Cryptography;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Xml;
using System.Xml.Linq;

namespace Grass
{
    using Obj = Dictionary<string, object>;

    static class Disk
    {
        public static readonly string Home = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData), "grass");
        static readonly UTF8Encoding Utf8 = new UTF8Encoding(false);
        public static void Write(string path, byte[] bytes)
        {
            Directory.CreateDirectory(Path.GetDirectoryName(path));
            var temp = path + "." + Guid.NewGuid().ToString("N") + ".tmp";
            try
            {
                using (var stream = File.Open(temp, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    stream.Write(bytes, 0, bytes.Length);
                    stream.Flush(true);
                }
                if (File.Exists(path)) File.Replace(temp, path, null);
                else File.Move(temp, path);
            }
            finally { if (File.Exists(temp)) File.Delete(temp); }
        }
        static string SessionFile { get { return Path.Combine(Home, "session.dat"); } }
        public static Api LoadSession()
        {
            if (!File.Exists(SessionFile)) return null;
            var data = Json.Decode(Utf8.GetString(ProtectedData.Unprotect(File.ReadAllBytes(SessionFile), null, DataProtectionScope.CurrentUser)));
            return new Api(data.Text("base"), data.Text("user"), data.Text("token"));
        }
        public static void SaveSession(Api api)
        {
            Write(SessionFile, ProtectedData.Protect(Utf8.GetBytes(Json.Encode(new Obj
            {{"base",api.Base},{"user",api.User},{"token",api.Token}})), null, DataProtectionScope.CurrentUser));
        }
        public static void ClearSession() { File.Delete(SessionFile); }
    }

    sealed class Article
    {
        public string Id;
        public Obj Data, State;
        public bool Local;
        public string Title { get { return Data.Text("title"); } }
        public bool Read { get { return State.Bool("read"); } }
        public bool Starred { get { return State.Bool("starred"); } }
        public double Progress { get { return Math.Max(0, Math.Min(1, State.Number("progress"))); } }
        public string Date { get { return Data.Text("published_at"); } }
        public string Link { get { return Data.Text("original_url"); } }
        public string Category { get { return Data.Text("category"); } }
        public string Source
        {
            get
            {
                var title = Data.Text("source_title");
                return title.Length != 0 ? title : Data.Text("platform");
            }
        }
        public string Author { get { return Data.Object("author").Text("name"); } }
        public string Body { get { return Content.Plain(Data); } }
        public IEnumerable<string> Images
        {
            get
            {
                return Local ? Data.Array("external_images").OfType<string>() :
                    Data.Array("images").OfType<Obj>().Select(item => "media:" + item.Text("sha256"));
            }
        }
    }

    sealed class Library
    {
        readonly object gate = new object();
        readonly object sync = new object();
        readonly object mediaGate = new object();
        readonly string file, media;
        readonly Dictionary<string, Obj> docs = new Dictionary<string, Obj>();
        readonly List<Obj> pending = new List<Obj>();
        long cursor;
        public readonly Api Api;
        const int BatchSize = 30;

        public Library(Api api, string home = null)
        {
            Api = api;
            var account = Path.Combine(home ?? Disk.Home, "accounts", Grass.Api.Hash(api.Base + "\n" + api.User));
            file = Path.Combine(account, "library.json");
            media = Path.Combine(account, "media");
            if (!File.Exists(file)) return;
            var data = Json.Decode(File.ReadAllText(file, Encoding.UTF8));
            foreach (var doc in data.Array("docs").OfType<Obj>()) docs.Add(Key(doc.Text("kind"), doc.Text("id")), doc);
            pending.AddRange(data.Array("pending").OfType<Obj>());
            cursor = data.Long("cursor");
        }

        static string Key(string kind, string id) { return kind + "\n" + id; }
        Obj Current(string kind, string id)
        {
            Obj result;
            return docs.TryGetValue(Key(kind, id), out result) ? result : new Obj();
        }
        void Put(Obj doc)
        {
            var kind = doc.Text("kind");
            var id = doc.Text("id");
            if (kind.Length == 0 || id.Length == 0) throw new InvalidDataException("服务器返回的文档缺少编号。");
            if (Current(kind, id).Long("rev") <= doc.Long("rev")) docs[Key(kind, id)] = doc;
        }
        void Save()
        {
            Disk.Write(file, Encoding.UTF8.GetBytes(Json.Encode(new Obj
            {{"cursor",cursor},{"docs",docs.Values.ToArray()},{"pending",pending.ToArray()}})));
        }
        List<Obj> View(string kind)
        {
            var view = docs.Values.Where(d => d.Text("kind") == kind).ToDictionary(d => d.Text("id"));
            foreach (var change in pending.Where(p => p.Text("kind") == kind))
            {
                var id = change.Text("id");
                Obj old;
                view.TryGetValue(id, out old);
                if (old.Bool("deleted")) continue;
                view[id] = new Obj {{"id",id},{"kind",kind},{"deleted",change.Bool("deleted")},
                    {"data",Json.Merge(old.Object("data"),change.Object("patch"))}};
            }
            return view.Values.Where(d => !d.Bool("deleted")).ToList();
        }
        public int Pending { get { lock (gate) return pending.Count; } }
        public List<Obj> Subscriptions { get { lock (gate) return View("subscription").OrderBy(d => d.Object("data").Long("order")).ToList(); } }
        public List<Obj> Groups { get { lock (gate) return View("group").OrderBy(d => d.Object("data").Long("order")).ToList(); } }
        public List<Obj> Statuses { get { lock (gate) return View("collection_status"); } }
        public List<Article> Articles()
        {
            lock (gate)
            {
                var states = View("read_state").ToDictionary(d => d.Text("id"), d => d.Object("data"));
                var feeds = new HashSet<string>(View("subscription").Select(d => d.Text("id")));
                var result = new Dictionary<string, Article>();
                foreach (var doc in View("article").Concat(View("local_article")).Concat(
                    docs.Values.Where(d => d.Text("kind") == "favorite_article" && !d.Bool("deleted"))))
                {
                    var id = doc.Text("id");
                    var kind = doc.Text("kind");
                    Obj state;
                    if (!states.TryGetValue(id, out state)) state = new Obj();
                    var data = doc.Object("data");
                    if (kind == "local_article" && !feeds.Contains(data.Text("subscription_id")) && !state.Bool("starred")) continue;
                    if (result.ContainsKey(id) && !(kind == "favorite_article" && state.Bool("starred"))) continue;
                    result[id] = new Article {Id = id, Data = data, State = state, Local = kind == "local_article"};
                }
                return result.Values.OrderByDescending(a => Content.SortTime(a.Date, a.Data.Text("collected_at"))).ToList();
            }
        }
        public void ChangeState(Article article, Obj patch)
        {
            patch = new Obj(patch) {{"article_id",article.Id}};
            if (!String.IsNullOrWhiteSpace(article.Link)) patch["article_url"] = article.Link;
            lock (gate)
            {
                Queue("read_state", article.Id, patch, false);
                if (patch.Bool("starred") && article.Local && Current("favorite_article", article.Id).Count == 0 &&
                    !pending.Any(p => p.Text("kind") == "favorite_article" && p.Text("id") == article.Id))
                    Queue("favorite_article", article.Id, article.Data, false);
                Save();
            }
        }
        public void ChangeSubscription(string id, Obj patch, bool deleted = false)
        {
            lock (gate)
            {
                Queue("subscription", id, patch, deleted);
                Save();
            }
        }
        void Queue(string kind, string id, Obj patch, bool deleted)
        {
            var last = pending.LastOrDefault(p => p.Text("kind") == kind && p.Text("id") == id);
            if (last != null && last.Get("request") == null && kind == "read_state")
            {
                last["patch"] = Json.Merge(last.Object("patch"), patch);
                return;
            }
            pending.Add(new Obj {{"kind",kind},{"id",id},{"patch",new Obj(patch)},{"deleted",deleted}});
        }

        public string Synchronize(bool feeds)
        {
            lock (sync)
            {
                var discarded = Push();
                Pull();
                var failures = 0;
                if (feeds)
                {
                    foreach (var subscription in Subscriptions.Where(d => d.Object("data").Bool("enabled", true)))
                    {
                        try { FetchFeed(subscription); }
                        catch (IOException) { failures++; }
                        catch (InvalidDataException) { failures++; }
                        catch (XmlException) { failures++; }
                        catch (ArgumentException) { failures++; }
                    }
                }
                var note = failures == 0 ? "同步完成" : "云同步完成，" + failures + " 个外部订阅暂时无法读取";
                return discarded == 0 ? note : note + "，保留了 " + discarded + " 个在其他设备删除的项目";
            }
        }

        int Push()
        {
            var discarded = 0;
            for (var attempt = 0; attempt < 250; attempt++)
            {
                List<Obj> batch;
                lock (gate)
                {
                    discarded += pending.RemoveAll(p => p.Get("request") == null &&
                        Current(p.Text("kind"), p.Text("id")).Bool("deleted"));
                    if (pending.Count == 0)
                    {
                        if (discarded != 0) Save();
                        return discarded;
                    }
                    var independent = new HashSet<string>();
                    batch = pending.Where(p => p.Text("kind") != "favorite_article")
                        .Where(p => independent.Add(Key(p.Text("kind"), p.Text("id")))).Take(BatchSize).ToList();
                    if (batch.Count == 0) batch.Add(pending[0]);
                }
                foreach (var change in batch) Prepare(change);
                var operations = batch.Select(p => p.Object("request")).ToArray();
                var response = Api.Request("api/sync", new Obj {{"operations",operations}}).Array("results").OfType<Obj>()
                    .ToDictionary(d => d.Text("op_id"));
                lock (gate)
                {
                    foreach (var change in batch)
                    {
                        Obj result;
                        if (!response.TryGetValue(change.Object("request").Text("op_id"), out result))
                            throw new InvalidDataException("服务器缺少同步回执。");
                        switch (result.Text("status"))
                        {
                            case "applied":
                                Put(result.Object("document"));
                                pending.Remove(change);
                                break;
                            case "conflict":
                                var current = result.Get("current") as Obj;
                                if (current == null) docs.Remove(Key(change.Text("kind"), change.Text("id")));
                                else Put(current);
                                change.Remove("request");
                                break;
                            default: throw new InvalidDataException("服务器未接受待同步修改。");
                        }
                    }
                    Save();
                }
            }
            throw new IOException("还有待同步修改，请稍后再试。");
        }
        void Prepare(Obj change)
        {
            Obj data, request;
            lock (gate)
            {
                if (change.Get("request") != null) return;
                var kind = change.Text("kind");
                var id = change.Text("id");
                var old = Current(kind, id);
                request = new Obj {{"op_id",Guid.NewGuid().ToString()},{"kind",kind},{"id",id},
                    {"base_rev",old.Long("rev")},{"deleted",change.Bool("deleted")}};
                data = Json.Merge(old.Object("data"), change.Object("patch"));
                // Freeze the exact request before the network write and before the next local edit.
                if (kind != "favorite_article")
                {
                    if (!change.Bool("deleted")) request["data"] = data;
                    change["request"] = request;
                    Save();
                    return;
                }
            }
            if (!change.Bool("deleted")) request["data"] = Archive(data);
            lock (gate) { change["request"] = request; Save(); }
        }
        void Pull()
        {
            long until = -1;
            for (;;)
            {
                long after;
                lock (gate) after = cursor;
                var path = "api/sync?cursor=" + after.ToString(CultureInfo.InvariantCulture) + "&limit=100";
                if (until >= 0) path += "&until=" + until.ToString(CultureInfo.InvariantCulture);
                var page = Api.Request(path);
                var next = page.Long("next_cursor");
                var more = page.Bool("has_more");
                until = page.Long("until");
                if (next < after || (more && next == after)) throw new InvalidDataException("同步游标没有前进。");
                lock (gate)
                {
                    foreach (var doc in page.Array("changes").OfType<Obj>()) Put(doc);
                    cursor = next;
                    if (next != after || page.Array("changes").Length > 0) Save();
                }
                if (!more) return;
            }
        }
        void FetchFeed(Obj subscription)
        {
            var feed = subscription.Object("data");
            var url = feed.Text("url");
            var response = Grass.Api.Fetch(url, 4 * 1024 * 1024);
            var entries = Content.ParseFeed(response.Bytes, response.Uri, url, subscription);
            lock (gate)
            {
                foreach (var doc in entries)
                {
                    var old = Current("local_article", doc.Text("id")).Object("data").Text("collected_at");
                    if (old.Length != 0) doc.Object("data")["collected_at"] = old;
                    Put(doc);
                }
                if (entries.Count != 0) Save();
            }
        }
        Obj Archive(Obj data)
        {
            var failures = new List<Obj>();
            var images = new List<Obj>();
            var keys = data.Array("external_images").OfType<string>().Distinct().ToArray();
            for (var index = 0; index < keys.Length; index++)
            {
                var key = keys[index];
                byte[] bytes;
                try
                {
                    bytes = Image(key);
                }
                catch (ArgumentException) { failures.Add(new Obj {{"original_url",key},{"reason","图片不是 HTTPS 地址"}}); continue; }
                catch (IOException) { failures.Add(new Obj {{"original_url",key},{"reason","来源配图无法取得"}}); continue; }
                catch (InvalidDataException) { failures.Add(new Obj {{"original_url",key},{"reason","来源配图未通过校验"}}); continue; }
                try
                {
                    var hash = Grass.Api.Hash(bytes);
                    Api.UploadImage(hash, bytes);
                    images.Add(new Obj {{"sha256",hash},{"alt",""}});
                }
                catch (ApiError error)
                {
                    if (error.Status != 403 && error.Status != 404 && error.Status != 415 && error.Status != 507) throw;
                    failures.Add(new Obj {{"original_url",key},{"reason","服务器未接受此配图"}});
                    if (error.Status == 403 || error.Status == 404)
                    {
                        foreach (var remaining in keys.Skip(index + 1))
                            failures.Add(new Obj {{"original_url",remaining},{"reason","此服务器入口不支持上传配图"}});
                        break;
                    }
                }
            }
            data["images"] = images.ToArray();
            data["body_html"] = "<p>" + WebUtility.HtmlEncode(Content.Plain(data)).Replace("\n", "<br>") + "</p>";
            data["source_media_failures"] = failures.ToArray();
            data.Remove("external_images");
            return data;
        }
        public byte[] Image(string key)
        {
            var path = Path.Combine(media, Grass.Api.Hash(key));
            lock (mediaGate) if (File.Exists(path)) return File.ReadAllBytes(path);
            var data = Api.DownloadImage(key);
            lock (mediaGate)
            {
                Disk.Write(path, data);
                var files = new DirectoryInfo(media).GetFiles().OrderBy(f => f.LastWriteTimeUtc).ToList();
                var bytes = files.Sum(f => f.Length);
                foreach (var file in files)
                {
                    if (bytes <= 256L * 1024 * 1024) break;
                    if (file.FullName == path) continue;
                    var size = file.Length;
                    file.Delete();
                    bytes -= size;
                }
            }
            return data;
        }
    }

    static class Content
    {
        static readonly Regex ImageTag = new Regex(@"<img\b[^>]*?\bsrc\s*=\s*(?:""([^""]*)""|'([^']*)'|([^\s>]+))[^>]*>", RegexOptions.IgnoreCase);
        static readonly Regex NonText = new Regex(@"<(script|style|iframe|object)\b[^>]*>[\s\S]*?</\1\s*>", RegexOptions.IgnoreCase);
        static readonly Regex Breaks = new Regex(@"<br\b[^>]*>|</(?:p|div|li|ul|ol|blockquote|pre|h[1-6]|tr)\s*>", RegexOptions.IgnoreCase);
        static readonly Regex Tags = new Regex(@"<!--[\s\S]*?-->|<[^>]+>");
        public static string Plain(Obj data)
        {
            var text = data.Text("body_text");
            return text.Length != 0 ? text : PlainHtml(data.Text("body_html"));
        }
        static string PlainHtml(string html)
        {
            var text = WebUtility.HtmlDecode(Tags.Replace(Breaks.Replace(NonText.Replace(html, ""), "\n"), ""));
            return Regex.Replace(text.Replace("\r\n", "\n"), @"\n[ \t]*\n[ \t]*\n+", "\n\n").Trim();
        }
        public static DateTimeOffset SortTime(string primary, string backup)
        {
            DateTimeOffset result;
            return DateTimeOffset.TryParse(primary, out result) || DateTimeOffset.TryParse(backup, out result) ? result : DateTimeOffset.MinValue;
        }
        static IEnumerable<XElement> Children(XElement parent, string name)
        {
            return parent.Elements().Where(x => x.Name.LocalName == name);
        }
        static string Value(XElement parent, string name)
        {
            var node = Children(parent, name).FirstOrDefault();
            return node == null ? "" : node.Value.Trim();
        }
        static string Attr(XElement node, string name) { return (string)node.Attribute(name) ?? ""; }
        static string Resolve(XElement node, Uri fallback, string address)
        {
            if (String.IsNullOrWhiteSpace(address)) return "";
            var resolved = fallback;
            foreach (var parent in node.AncestorsAndSelf().Reverse())
            {
                var own = (string)parent.Attribute(XNamespace.Xml + "base");
                Uri next;
                if (!String.IsNullOrWhiteSpace(own) && Uri.TryCreate(resolved, own, out next)) resolved = next;
            }
            Uri result;
            return Uri.TryCreate(resolved, address.Trim(), out result) && Grass.Api.WebUri(result.AbsoluteUri) != null ?
                result.GetComponents(UriComponents.AbsoluteUri, UriFormat.UriEscaped) : "";
        }
        public static List<Obj> ParseFeed(byte[] bytes, Uri finalUrl, string subscriptionUrl, Obj subscription)
        {
            XDocument xml;
            using (var stream = new MemoryStream(bytes))
            using (var reader = XmlReader.Create(stream, new XmlReaderSettings
                { DtdProcessing = DtdProcessing.Prohibit, XmlResolver = null, MaxCharactersInDocument = 4 * 1024 * 1024 }))
                xml = XDocument.Load(reader);
            var root = xml.Root;
            if (root == null) throw new InvalidDataException("空订阅。");
            var atom = root.Name.LocalName == "feed";
            var rdf = root.Name.LocalName == "RDF";
            var channel = atom ? root : Children(root, "channel").FirstOrDefault();
            if (channel == null) throw new InvalidDataException("地址没有返回有效的 RSS / Atom。");
            var entries = Children(atom || rdf ? root : channel, atom ? "entry" : "item");
            var info = subscription.Object("data");
            var source = info.Text("title");
            if (source.Length == 0) source = Value(channel, "title");
            var group = info.Array("group_ids").OfType<string>().FirstOrDefault() ?? "";
            var seen = new HashSet<string>();
            var result = new List<Obj>();
            foreach (var entry in entries.Take(300))
            {
                var a = atom ? Children(entry,"link").FirstOrDefault(n => Attr(n,"rel") == "" || Attr(n,"rel") == "alternate") : null;
                var link = atom ? (a == null ? "" : Resolve(a, finalUrl, Attr(a,"href"))) : Resolve(entry, finalUrl, Value(entry,"link"));
                var title = Value(entry,"title");
                if (title.Length == 0) title = "未命名文章";
                if (title.Length > 1000) title = title.Substring(0, 1000);
                var stamp = Value(entry, atom ? "published" : "pubDate");
                if (stamp.Length == 0) stamp = Value(entry, atom ? "updated" : "date");
                var guid = Value(entry, atom ? "id" : "guid");
                if (guid.Length == 0) guid = link.Length != 0 ? link : Grass.Api.Hash(title + "\n" + stamp);
                if (!seen.Add(guid)) continue;
                var node = Children(entry,atom ? "content" : "encoded").FirstOrDefault() ??
                    Children(entry,atom ? "summary" : "description").FirstOrDefault();
                var html = node == null ? "" : Attr(node,"type") == "xhtml" ? String.Concat(node.Nodes()) :
                    atom && (Attr(node,"type") == "text" || Attr(node,"type") == "") ? WebUtility.HtmlEncode(node.Value).Replace("\n","<br>") : node.Value;
                if (html.Length > 200000) html = html.Substring(0, 200000);
                var images = ImageTag.Matches(html).Cast<Match>().Select(m =>
                    Resolve(node ?? entry, finalUrl, WebUtility.HtmlDecode(m.Groups.Cast<Group>().Skip(1).First(g => g.Success).Value))).ToList();
                foreach (var image in entry.Elements().Where(im => new[] {"thumbnail","content","enclosure"}.Contains(im.Name.LocalName)))
                    if (image.Name.LocalName == "thumbnail" || Attr(image,"type").StartsWith("image/") || Attr(image,"medium") == "image")
                        images.Add(Resolve(image,finalUrl,Attr(image,"url")));
                var author = Value(entry,"creator");
                if (atom)
                {
                    var element = Children(entry,"author").FirstOrDefault() ?? Children(root,"author").FirstOrDefault();
                    if (element != null) author = Value(element,"name");
                }
                else if (author.Length == 0) author = Value(entry,"author");
                if (author.Length > 500) author = author.Substring(0, 500);
                DateTimeOffset date;
                var time = DateTimeOffset.TryParse(stamp, CultureInfo.InvariantCulture, DateTimeStyles.AssumeUniversal, out date) ?
                    date.UtcDateTime.ToString("o", CultureInfo.InvariantCulture) : "";
                var data = new Obj {{"title",title},{"original_url",link},{"platform","rss"},{"source_title",source},
                    {"subscription_id",subscription.Text("id")},{"category",group},{"author",new Obj {{"name",author}}},
                    {"published_at",time},{"published_precision",time.Length == 0 ? "unknown" : "second"},
                    {"collected_at",DateTime.UtcNow.ToString("o")},{"body_text",PlainHtml(html)},
                    {"external_images",images.Where(x => x.Length != 0).Distinct().Take(100).ToArray()}};
                result.Add(new Obj {{"kind","local_article"},{"id",Grass.Api.Hash(subscriptionUrl+"\n"+guid)},{"rev",0},{"data",data}});
            }
            return result;
        }
    }
}
