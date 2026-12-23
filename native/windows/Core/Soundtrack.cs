using System.Globalization;
using System.IO;
using System.Security.Cryptography;
using System.Text.Json;

namespace TrinityNative.Core;

/// <summary>A session-only reference to the bytes chosen for the next video.</summary>
internal sealed class Soundtrack
{
    const int MaximumSize = 128 * 1024 * 1024;
    readonly byte[] digest;
    readonly long length;
    internal string FileName { get; }
    internal double? Seconds { get; }

    Soundtrack(string path, byte[] fingerprint, long size, double? seconds)
    {
        FileName = path;
        digest = fingerprint;
        length = size;
        Seconds = seconds;
    }

    static FileStream Open(string path)
    {
        try
        {
            return NativeRender.LockSource(path);
        }
        catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
        {
            throw new TrinityException("Can't read the soundtrack. Close any editor using it or choose the audio file again.");
        }
    }

    internal static async Task<Soundtrack> SelectAsync(string path, MediaTools tools, CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        string demuxer = Path.GetExtension(path).ToLowerInvariant() switch
        {
            ".wav" => "wav",
            ".mp3" => "mp3",
            ".m4a" => "mov",
            _ => throw new TrinityException("Choose WAV, MP3 or M4A audio.")
        };
        if (Protocol.Sensitive(Path.GetFileName(path)))
            throw new TrinityException("Use an audio filename without private information.");
        using var input = Open(path);
        if (input.Length is < 16 or > MaximumSize)
            throw new TrinityException("Choose a nonempty audio file up to 128 MiB.");
        byte[] prefix = new byte[12];
        await input.ReadExactlyAsync(prefix, ct).ConfigureAwait(false);
        bool recognized = demuxer switch
        {
            "wav" => (prefix.AsSpan(0,4).SequenceEqual("RIFF"u8) || prefix.AsSpan(0,4).SequenceEqual("RF64"u8))
                     && prefix.AsSpan(8,4).SequenceEqual("WAVE"u8),
            "mp3" => prefix.AsSpan(0,3).SequenceEqual("ID3"u8) || prefix[0] == 255 && (prefix[1] & 224) == 224,
            _ => prefix.AsSpan(4,4).SequenceEqual("ftyp"u8)
        };
        if (!recognized) throw new TrinityException("The file doesn't match its extension. Export it as WAV, MP3 or M4A first.");
        double? duration = null;
        if (tools.HasVideoTools)
        {
            string raw = await tools.Probe(["-v", "error", "-of", "json",
                "-show_entries", "stream=codec_name,codec_type:stream_disposition=attached_pic:format=duration", "-protocol_whitelist", "file",
                "-f", demuxer, "-i", path], ct).ConfigureAwait(false);
            using var doc = JsonDocument.Parse(raw);
            if (!doc.RootElement.TryGetProperty("streams", out var tracks) ||
                !tracks.EnumerateArray().Any(track => track.TryGetProperty("codec_type", out var kind) &&
                    kind.GetString() == "audio" && track.TryGetProperty("codec_name", out _)))
                throw new TrinityException("No audio track was found. Choose a WAV, MP3 or M4A file with sound.");
            foreach (var track in tracks.EnumerateArray())
                if (track.TryGetProperty("codec_type", out var kind) && kind.GetString() == "video" &&
                    !(track.TryGetProperty("disposition", out var flags) &&
                      flags.TryGetProperty("attached_pic", out var cover) && cover.GetInt32() == 1))
                    throw new TrinityException("This soundtrack contains video. Export the sound alone, then choose the audio file.");
            if (doc.RootElement.TryGetProperty("format", out var format) &&
                format.TryGetProperty("duration", out var value) &&
                double.TryParse(value.ToString(), NumberStyles.Float, CultureInfo.InvariantCulture, out var seconds)
                && double.IsFinite(seconds) && seconds > 0)
                duration = seconds;
        }
        input.Position = 0;
        var hash = await SHA256.HashDataAsync(input, ct).ConfigureAwait(false);
        return new Soundtrack(path, hash, input.Length, duration);
    }

    // Keep the verified handle open until the caller finishes sending the file.
    // The read lock prevents substitution between this check and the upload.
    internal async Task<FileStream> OpenVerifiedAsync(CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        var input = Open(FileName);
        try
        {
            byte[] actual = input.Length == length ? await SHA256.HashDataAsync(input, ct).ConfigureAwait(false) : [];
            if (!digest.SequenceEqual(actual))
                throw new TrinityException("The soundtrack changed. Choose the audio file again to review the new version.");
            input.Position = 0;
            return input;
        }
        catch
        {
            input.Dispose();
            throw;
        }
    }
}
