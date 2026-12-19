using System;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.Reflection;
using System.Text;

namespace Grass
{
    static class WebP
    {
        static readonly object InstallGate = new object();
        static string decoder;
        public static bool IsWebP(byte[] bytes)
        {
            return bytes.Length >= 30 && Chunk(bytes, 0) == "RIFF" && Chunk(bytes, 8) == "WEBP";
        }
        static string Chunk(byte[] data, int offset) { return Encoding.ASCII.GetString(data, offset, 4); }
        static int Int24(byte[] data, int offset) { return data[offset] | data[offset + 1] << 8 | data[offset + 2] << 16; }
        static void ValidateSize(byte[] data)
        {
            int width, height;
            switch (Chunk(data, 12))
            {
                case "VP8X":
                    width = 1 + Int24(data, 24);
                    height = 1 + Int24(data, 27);
                    break;
                case "VP8L":
                    width = 1 + (data[21] | (data[22] & 63) << 8);
                    height = 1 + (data[22] >> 6 | data[23] << 2 | (data[24] & 15) << 10);
                    break;
                case "VP8 ":
                    width = (data[26] | data[27] << 8) & 16383;
                    height = (data[28] | data[29] << 8) & 16383;
                    break;
                default: throw new InvalidDataException("WebP 图片头无效。");
            }
            if (width <= 0 || height <= 0 || (long)width * height > 32000000)
                throw new InvalidDataException("图片尺寸超过阅读器上限。");
        }
        static string Decoder()
        {
            lock (InstallGate)
            {
                if (decoder != null) return decoder;
                byte[] bytes;
                using (var resource = Assembly.GetExecutingAssembly().GetManifestResourceStream("grass.dwebp"))
                using (var output = new MemoryStream())
                {
                    if (resource == null) throw new InvalidDataException("应用缺少 WebP 解码组件。");
                    resource.CopyTo(output);
                    bytes = output.ToArray();
                }
                var hash = Api.Hash(bytes);
                var path = Path.Combine(Disk.Home, "codecs", hash, "dwebp.exe");
                if (!File.Exists(path) || Api.Hash(File.ReadAllBytes(path)) != hash) Disk.Write(path, bytes);
                decoder = path;
                return path;
            }
        }
        public static Bitmap Decode(byte[] bytes)
        {
            ValidateSize(bytes);
            var directory = Path.Combine(Path.GetTempPath(), "grass-" + Guid.NewGuid().ToString("N"));
            Directory.CreateDirectory(directory);
            var input = Path.Combine(directory, "image.webp");
            var output = Path.Combine(directory, "image.png");
            try
            {
                File.WriteAllBytes(input, bytes);
                using (var task = Process.Start(new ProcessStartInfo(Decoder(), "-quiet \"" + input + "\" -o \"" + output + "\"")
                { UseShellExecute = false, CreateNoWindow = true }))
                {
                    if (!task.WaitForExit(12000))
                    {
                        task.Kill();
                        task.WaitForExit(1500);
                        throw new IOException("图片解码超时。");
                    }
                    if (task.ExitCode != 0) throw new InvalidDataException("WebP 图片无法解码。");
                }
                using (var image = Image.FromFile(output)) return new Bitmap(image);
            }
            finally
            {
                try { File.Delete(input); File.Delete(output); Directory.Delete(directory); }
                catch (IOException) {}
                catch (UnauthorizedAccessException) {}
            }
        }
    }
}
