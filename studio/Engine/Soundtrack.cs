using System.IO;
using System.Text.Json;

namespace Trinity.Engine;

/// <summary>Checks a music file before it is mixed into a video.</summary>
internal static class Soundtrack
{
    const long MaximumSize = 128L << 20;

    internal static string[] Input(string path)
    {
        string format = Path.GetExtension(path).ToLowerInvariant() switch
        {
            ".wav" => "wav", ".mp3" => "mp3", ".m4a" => "mov", ".flac" => "flac",
            _ => throw new TrinityException("Choose a WAV, MP3, M4A or FLAC music file.")
        };
        return ["-protocol_whitelist", "file", "-f", format, "-i", path];
    }

    /// <summary>Returns the length in seconds, or zero when the file does not say.</summary>
    internal static async Task<double> Check(MediaTools tools, string path, CancellationToken ct)
    {
        var input = Input(path);
        if (new FileInfo(path).Length is < 16 or > MaximumSize)
            throw new TrinityException("Choose a music file up to 128 MB.");
        string raw;
        try
        {
            raw = await tools.Probe(["-v", "error", "-of", "json", "-show_entries",
                "stream=codec_type:stream_disposition=attached_pic:format=duration", .. input], ct).ConfigureAwait(false);
        }
        catch (TrinityException) { throw new TrinityException("Trinity can't read that music file. Try exporting it again as WAV or MP3."); }
        using var doc = JsonDocument.Parse(raw);
        if (!doc.RootElement.TryGetProperty("streams", out var streams) ||
            !streams.EnumerateArray().Any(s => s.Text("codec_type") == "audio"))
            throw new TrinityException("That file has no sound in it. Choose another music file.");
        return doc.RootElement.TryGetProperty("format", out var format) &&
            double.TryParse(format.Text("duration"), System.Globalization.CultureInfo.InvariantCulture, out double seconds) &&
            double.IsFinite(seconds) ? seconds : 0;
    }
}
