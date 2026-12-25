using System.Buffers.Binary;
using System.IO;
using System.Windows.Media.Imaging;
using Trinity.Engine;

namespace Trinity;

/// <summary>Loads pictures and video posters at the size the screen needs.</summary>
internal sealed class Pictures(Renderer renderer)
{
    readonly Dictionary<(string, DateTime, int), Task<BitmapSource?>> cache = [];
    readonly Queue<(string, DateTime, int)> order = new();
    readonly SemaphoreSlim gate = new(4, 4);

    internal static BitmapSource? Decode(byte[] bytes, int width = 0)
    {
        try
        {
            using var stream = new MemoryStream(bytes);
            var image = new BitmapImage();
            image.BeginInit();
            image.CacheOption = BitmapCacheOption.OnLoad;
            if (width > 0) image.DecodePixelWidth = width;
            image.StreamSource = stream;
            image.EndInit();
            image.Freeze();
            return image;
        }
        catch (Exception ex) when (ex is NotSupportedException or IOException or ArgumentException or System.Runtime.InteropServices.COMException or OverflowException) { return null; }
    }

    internal Task<BitmapSource?> Thumbnail(string file, DateTime modified, int width)
    {
        var key = (file, modified, width);
        if (cache.TryGetValue(key, out var known)) return known;
        var work = Task.Run(() => Load(file, width));
        cache[key] = work;
        order.Enqueue(key);
        while (order.Count > 320) cache.Remove(order.Dequeue());
        return work;
    }

    async Task<BitmapSource?> Load(string file, int width)
    {
        await gate.WaitAsync();
        try
        {
            return Upscaler.IsVideo(file)
                ? Decode(await renderer.FramePreview(file, 0, default), width)
                : Decode(await File.ReadAllBytesAsync(file), width);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or TrinityException) { return null; }
        finally { gate.Release(); }
    }

    // Trinity's own results are ordinary PNG files. Opening them here skips starting a helper program,
    // which takes a second or more on a busy PC. Anything large, turned or unusual goes the careful way.
    static BitmapSource? Quick(string file)
    {
        if (!file.EndsWith(".png", StringComparison.OrdinalIgnoreCase) || new FileInfo(file).Length > 48 << 20) return null;
        byte[] bytes = File.ReadAllBytes(file);
        if (bytes.Length < 33 || !bytes.AsSpan(0, 8).SequenceEqual((ReadOnlySpan<byte>)[0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A])) return null;
        int width = BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(16)), height = BinaryPrimitives.ReadInt32BigEndian(bytes.AsSpan(20));
        return width is > 0 and <= 4096 && height is > 0 and <= 4096 && bytes.AsSpan().IndexOf("eXIf"u8) < 0 ? Decode(bytes) : null;
    }

    /// <summary>The full picture, turned the right way up and limited to what a screen can show.</summary>
    internal static async Task<BitmapSource?> Full(string file)
    {
        try { return await Task.Run(() => Quick(file)) ?? Decode(await Upscaler.PreviewAsync(file)); }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { return null; }
    }
}
