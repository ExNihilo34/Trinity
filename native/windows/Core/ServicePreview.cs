using System.Buffers.Binary;
using System.IO;
using System.Text.Json;

namespace TrinityNative.Core;

// The 2.81 service accepts more formats than the native renderer. Keep these inputs
// separate so a successful preview never expands the native rendering contract.
internal static class ServicePreview
{
    static TrinityException Invalid() =>
        new("Choose a readable WebP image, WebM video or MP4 video that matches its filename.");

    internal static async Task<byte[]> ReadAsync(MediaTools tools, string path, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        using var timeout = CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(15));
        try
        {
            if (!tools.HasVideoTools)
                throw new TrinityException("Restore Trinity’s verified FFmpeg and FFprobe tools to open this file.");
            var token = timeout.Token;
            string extension = Path.GetExtension(path).ToLowerInvariant();
            if (extension is not (".webp" or ".webm" or ".mp4") || Protocol.Sensitive(Path.GetFileName(path)))
                throw Invalid();
            using var source = NativeRender.LockSource(path);
            if (source.Length < 24 || source.Length > (extension == ".webp" ? 128L : 1024L) * 1024 * 1024)
                throw new TrinityException("Choose a complete WebP up to 128 MiB or a video up to 1 GiB.");
            byte[] header = new byte[Math.Min(source.Length, 4096)];
            await source.ReadExactlyAsync(header, token).ConfigureAwait(false);
            string demuxer = Demuxer(extension, header, source.Length);
            string[] options = demuxer == "mov" ? ["-enable_drefs", "0", "-use_absolute_path", "0"] : [];
            string[] input = ["-protocol_whitelist", "file", "-max_pixels", "67108864", "-threads", "2", "-err_detect", "explode",
                "-f", demuxer, ..options, "-i", path];
            // Uppercase V ignores cover art. Probe and decode the same first video stream.
            string json = await tools.Probe(["-v", "error", "-select_streams", "V:0", "-of", "json",
                "-show_entries", "stream=codec_name,width,height", ..input], token).ConfigureAwait(false);
            using var doc = JsonDocument.Parse(json);
            if (!doc.RootElement.TryGetProperty("streams", out var streams) || streams.GetArrayLength() != 1 ||
                !streams[0].TryGetProperty("codec_name", out var codec) ||
                extension == ".webm" && codec.GetString() is not ("vp8" or "vp9" or "av1") ||
                extension == ".webp" && codec.GetString() != (demuxer == "webp_anim" ? "webp_anim" : "webp") ||
                !streams[0].TryGetProperty("width", out var w) || !w.TryGetInt32(out int width) ||
                !streams[0].TryGetProperty("height", out var h) || !h.TryGetInt32(out int height) ||
                width is < 1 or > 16384 || height is < 1 or > 16384 || (long)width * height > 67108864)
                throw Invalid();
            return await FirstFrame(tools, input, token).ConfigureAwait(false);
        }
        catch (OperationCanceledException) when (!ct.IsCancellationRequested)
        {
            throw new TrinityException("Preview took too long. Try a smaller file or export the clip again.");
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException or JsonException)
        {
            ct.ThrowIfCancellationRequested();
            throw new TrinityException("Can’t read this file. Check that the file is complete and saved on this PC.");
        }
    }

    static string Demuxer(string extension, ReadOnlySpan<byte> header, long size)
    {
        if (extension == ".mp4" && header[4..8].SequenceEqual("ftyp"u8))
        {
            uint boxSize = BinaryPrimitives.ReadUInt32BigEndian(header);
            if (boxSize >= 16 && boxSize <= size && !header[8..12].SequenceEqual("qt  "u8))
                return "mov";
        }
        if (extension == ".webm" && BinaryPrimitives.ReadUInt32BigEndian(header) == 0x1A45DFA3 && IsWebM(header[4..]))
            return "matroska";
        if (extension == ".webp" && header.StartsWith("RIFF"u8) && header[8..12].SequenceEqual("WEBP"u8) &&
            BinaryPrimitives.ReadUInt32LittleEndian(header[4..]) == size - 8)
        {
            bool extended = header[12..16].SequenceEqual("VP8X"u8);
            if (extended && (header[20] & 2) != 0) return "webp_anim";
            if (extended || header[12..16].SequenceEqual("VP8 "u8) || header[12..16].SequenceEqual("VP8L"u8))
                return "webp_pipe";
        }
        throw Invalid();
    }

    // Matroska and WebM share a demuxer. Read DocType only in the bounded EBML header.
    // In EBML the first set bit marks the integer width. IDs keep that bit, sizes drop it.
    static bool IsWebM(ReadOnlySpan<byte> bytes)
    {
        static long Number(ref ReadOnlySpan<byte> input, bool id)
        {
            if (input.IsEmpty || input[0] == 0) throw Invalid();
            int marker = 128, width = 1;
            while ((input[0] & marker) == 0) { marker >>= 1; width++; }
            if (width > input.Length || id && width > 4) throw Invalid();
            long value = id ? input[0] : input[0] - marker;
            for (int i = 1; i < width; i++) value = (value << 8) | input[i];
            input = input[width..];
            return value;
        }

        long size = Number(ref bytes, false);
        if (size > bytes.Length) return false;
        bytes = bytes[..(int)size];
        while (!bytes.IsEmpty)
        {
            long id = Number(ref bytes, true);
            long length = Number(ref bytes, false);
            if (length > bytes.Length) return false;
            if (id == 0x4282) return bytes[..(int)length].TrimEnd((byte)0).SequenceEqual("webm"u8);
            bytes = bytes[(int)length..];
        }
        return false;
    }

    static async Task<byte[]> FirstFrame(MediaTools tools, string[] input, CancellationToken ct)
    {
        var scratch = Directory.CreateTempSubdirectory("Trinity-preview-");
        string frame = Path.Combine(scratch.FullName, "frame.png");
        try
        {
            const string filter = "scale='min(1600,iw)':'min(1600,ih)':force_original_aspect_ratio=decrease:flags=lanczos,setsar=1,format=rgba";
            await tools.Encode([..input, "-map", "0:V:0", "-an", "-sn", "-dn", "-map_metadata", "-1",
                "-frames:v", "1", "-vf", filter, "-threads", "3", "-c:v", "png", "-f", "image2", "-update", "1", frame],
                ct).ConfigureAwait(false);
            using var output = NativeRender.LockSource(frame);
            if (output.Length is < 45 or > 12582912) throw Invalid();
            byte[] png = new byte[output.Length];
            await output.ReadExactlyAsync(png, ct).ConfigureAwait(false);
            ct.ThrowIfCancellationRequested();
            if (!png.AsSpan(0, 8).SequenceEqual(new byte[] { 137, 80, 78, 71, 13, 10, 26, 10 }) ||
                !png.AsSpan(12, 4).SequenceEqual("IHDR"u8) || !png.AsSpan(png.Length - 8, 4).SequenceEqual("IEND"u8) ||
                BinaryPrimitives.ReadUInt32BigEndian(png.AsSpan(16)) is < 1 or > 1600 ||
                BinaryPrimitives.ReadUInt32BigEndian(png.AsSpan(20)) is < 1 or > 1600)
                throw Invalid();
            return png;
        }
        finally
        {
            File.Delete(frame);
            scratch.Delete();
        }
    }
}
