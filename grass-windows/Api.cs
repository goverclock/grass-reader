using System;
using System.Collections;
using System.Collections.Generic;
using System.Globalization;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Security;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.RegularExpressions;
using System.Web.Script.Serialization;

[assembly: System.Runtime.Versioning.TargetFramework(".NETFramework,Version=v4.8")]

namespace Grass
{
    using Obj = Dictionary<string, object>;

    static class Json
    {
        static JavaScriptSerializer Serializer()
        {
            return new JavaScriptSerializer { MaxJsonLength = int.MaxValue };
        }

        public static Obj Decode(string text) { return Serializer().Deserialize<Obj>(text); }
        public static string Encode(Obj value) { return Serializer().Serialize(value); }
        public static object Get(this Obj value, string key)
        {
            object result;
            return value != null && value.TryGetValue(key, out result) ? result : null;
        }
        public static Obj Object(this Obj value, string key) { return value.Get(key) as Obj ?? new Obj(); }
        public static object[] Array(this Obj value, string key)
        {
            var array = value.Get(key) as IList;
            return array == null ? new object[0] : array.Cast<object>().ToArray();
        }
        public static string Text(this Obj value, string key) { return value.Get(key) as string ?? ""; }
        public static long Long(this Obj value, string key) { return Convert.ToInt64(value.Get(key), CultureInfo.InvariantCulture); }
        public static bool Bool(this Obj value, string key, bool fallback = false) { return value.Get(key) is bool ? (bool)value.Get(key) : fallback; }
        public static double Number(this Obj value, string key) { return Convert.ToDouble(value.Get(key), CultureInfo.InvariantCulture); }
        public static Obj Merge(Obj data, Obj patch)
        {
            var merged = new Obj(data);
            foreach (var field in patch) merged[field.Key] = field.Value;
            return merged;
        }
    }

    sealed class ApiError : IOException
    {
        public readonly int Status;
        public readonly string Code;
        public ApiError(int status, string code) : base(MessageFor(status, code))
        {
            Status = status;
            Code = code;
        }

        static string MessageFor(int status, string code)
        {
            if (status == 401) return "登录已过期或账号密码错误，请重新登录。";
            if (status == 403) return "此入口或账号没有该操作的权限。";
            if (status == 429 || status == 503) return "服务器繁忙，请稍后再试。";
            return "服务器返回 " + status + "（" + code + "）";
        }
    }

    sealed class Api
    {
        public const string Lan = "https://192.168.0.106:9090/feeds/";
        public const string Public = "https://goverclock.cpolar.top/feeds/";
        const string LanFingerprint = "48be71e3dfe4134de76afdb34c89ddacff9906a60c27734b84b630d96f2144f1";
        public readonly string Base, User, Token;
        readonly RemoteCertificateValidationCallback certificate;
        static readonly UTF8Encoding Utf8 = new UTF8Encoding(false);

        static Api()
        {
            ServicePointManager.SecurityProtocol = SecurityProtocolType.SystemDefault;
        }

        public Api(string address, string user, string token, RemoteCertificateValidationCallback testCertificate = null)
        {
            Base = Normalize(address);
            User = user;
            Token = token;
            var uri = new Uri(Base);
            certificate = testCertificate;
            if (certificate == null && uri.Host == "192.168.0.106" && uri.Port == 9090)
            {
                certificate = (sender, cert, chain, errors) =>
                {
                    if (cert == null || (errors & ~SslPolicyErrors.RemoteCertificateChainErrors) != SslPolicyErrors.None ||
                        Hash(cert.GetRawCertData()) != LanFingerprint) return false;
                    using (var pinned = new X509Certificate2(cert))
                        return DateTime.Now >= pinned.NotBefore && DateTime.Now <= pinned.NotAfter;
                };
            }
        }

        public static Uri WebUri(string value)
        {
            Uri uri;
            return Uri.TryCreate(value, UriKind.Absolute, out uri) && String.IsNullOrEmpty(uri.UserInfo) &&
                (uri.Scheme == Uri.UriSchemeHttp || uri.Scheme == Uri.UriSchemeHttps) ? uri : null;
        }

        public static string Normalize(string address)
        {
            var uri = WebUri((address ?? "").Trim());
            if (uri == null || uri.Scheme != Uri.UriSchemeHttps || uri.Query.Length != 0 || uri.Fragment.Length != 0)
                throw new ArgumentException("请输入有效的 HTTPS 服务器地址。");
            return uri.AbsoluteUri.TrimEnd('/') + "/";
        }

        public Api Login(string password)
        {
            if (Request("api/info").Long("api_version") != 1)
                throw new InvalidDataException("服务器的同步协议版本不受支持。");
            var token = Request("api/login", new Obj { {"username", User}, {"password", password} }).Text("token");
            if (String.IsNullOrEmpty(token)) throw new InvalidDataException("服务器没有返回会话。");
            return new Api(Base, User, token, certificate);
        }

        public Obj Request(string path, Obj body = null)
        {
            var uri = new Uri(new Uri(Base), path);
            var bytes = Send(uri, body == null ? "GET" : "POST",
                body == null ? null : Utf8.GetBytes(Json.Encode(body)), "application/json", 3 * 1024 * 1024,
                Token, certificate, "application/json").Bytes;
            var result = Json.Decode(Utf8.GetString(bytes));
            if (result == null) throw new InvalidDataException("服务器没有返回有效的 JSON。");
            return result;
        }

        public byte[] DownloadImage(string key)
        {
            if (!key.StartsWith("media:", StringComparison.Ordinal)) return Fetch(key, 16 * 1024 * 1024).Bytes;
            var hash = key.Substring(6);
            if (!Regex.IsMatch(hash, "^[a-f0-9]{64}$")) throw new InvalidDataException("图片编号无效。");
            var bytes = Send(new Uri(Base + "media/" + hash), "GET", null, null, 16 * 1024 * 1024, Token, certificate).Bytes;
            if (Hash(bytes) != hash) throw new InvalidDataException("图片校验失败。");
            return bytes;
        }

        public void UploadImage(string hash, byte[] bytes)
        {
            Send(new Uri(Base + "api/media/" + hash), "PUT", bytes, "application/octet-stream", 65536, Token, certificate);
        }

        public static Response Fetch(string url, int maximum)
        {
            var uri = WebUri(url);
            for (var redirects = 0; redirects < 6; redirects++)
            {
                if (uri == null || uri.Scheme != Uri.UriSchemeHttps)
                    throw new ArgumentException("RSS 和外部图片需要 HTTPS 地址。");
                var response = Send(uri, "GET", null, null, maximum, "", null, "*/*", true);
                if (response.Location == null) return response;
                Uri next;
                uri = Uri.TryCreate(uri, response.Location, out next) ? WebUri(next.AbsoluteUri) : null;
            }
            throw new IOException("重定向次数过多。");
        }

        public sealed class Response
        {
            public byte[] Bytes;
            public string Location;
            public Uri Uri;
        }

        static Response Send(Uri uri, string method, byte[] bytes, string type, int maximum, string token,
            RemoteCertificateValidationCallback certificate, string accept = "*/*", bool redirects = false)
        {
            var request = (HttpWebRequest)WebRequest.Create(uri);
            request.Method = method;
            request.Accept = accept;
            request.UserAgent = "grass/0.1 Windows";
            request.Timeout = 12000;
            request.ReadWriteTimeout = 20000;
            request.AllowAutoRedirect = false;
            if (uri.IsLoopback || (uri.Host == "192.168.0.106" && uri.Port == 9090)) request.Proxy = null;
            request.AutomaticDecompression = DecompressionMethods.GZip | DecompressionMethods.Deflate;
            if (!String.IsNullOrEmpty(token)) request.Headers[HttpRequestHeader.Authorization] = "Bearer " + token;
            if (certificate != null) request.ServerCertificateValidationCallback = certificate;
            try
            {
                if (bytes != null)
                {
                    request.ContentType = type;
                    request.ContentLength = bytes.Length;
                    using (var stream = request.GetRequestStream()) stream.Write(bytes, 0, bytes.Length);
                }
                using (var response = (HttpWebResponse)request.GetResponse())
                {
                    var status = (int)response.StatusCode;
                    if (redirects && System.Array.IndexOf(new[] {301,302,303,307,308}, status) >= 0)
                    {
                        var location = response.Headers["Location"];
                        if (String.IsNullOrWhiteSpace(location)) throw new IOException("重定向地址无效。");
                        return new Response {Location = location};
                    }
                    if (status < 200 || status >= 300) throw new ApiError(status, "unexpected_response");
                    return new Response {Bytes = Read(response.GetResponseStream(), maximum), Uri = uri};
                }
            }
            catch (WebException error)
            {
                using (var response = error.Response as HttpWebResponse)
                {
                    if (response != null)
                    {
                        var code = "http_error";
                        try
                        {
                            var parsed = Json.Decode(Utf8.GetString(Read(response.GetResponseStream(), 32768)));
                            var value = parsed.Text("error");
                            if (Regex.IsMatch(value, "^[a-zA-Z0-9_-]{1,80}$")) code = value;
                        }
                        catch (Exception) {}
                        throw new ApiError((int)response.StatusCode, code);
                    }
                }
                if (error.Status == WebExceptionStatus.TrustFailure || error.Status == WebExceptionStatus.SecureChannelFailure)
                    throw new IOException("HTTPS 证书校验失败，请核对服务器地址和证书。", error);
                throw new IOException("连接失败或超时。已保存的待同步修改会保留。", error);
            }
        }

        static byte[] Read(Stream stream, int limit)
        {
            using (stream)
            using (var output = new MemoryStream())
            {
                var buffer = new byte[16384];
                int count;
                while ((count = stream.Read(buffer, 0, buffer.Length)) != 0)
                {
                    if (output.Length + count > limit) throw new InvalidDataException("服务器返回的内容过大。");
                    output.Write(buffer, 0, count);
                }
                return output.ToArray();
            }
        }

        public static string Hash(string value) { return Hash(Utf8.GetBytes(value)); }
        public static string Hash(byte[] value)
        {
            using (var sha = SHA256.Create()) return BitConverter.ToString(sha.ComputeHash(value)).Replace("-", "").ToLowerInvariant();
        }
    }
}
