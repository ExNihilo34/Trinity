namespace Trinity;

/// <summary>Plain-language numbers.</summary>
internal static class Text
{
    internal static string Duration(double seconds) => seconds switch
    {
        < 1.5 => "1 second",
        < 60 => $"{seconds:0} seconds",
        < 3600 => $"{(int)seconds / 60} min {(int)seconds % 60:00} s",
        _ => $"{(int)seconds / 3600} h {(int)seconds % 3600 / 60} min"
    };
    internal static string Clock(double seconds) =>
        $"{(int)seconds / 60}:{(int)seconds % 60:00}.{(int)(seconds * 10) % 10}";
    internal static string Size(long bytes) => bytes switch
    {
        < 1 << 20 => $"{Math.Max(1, bytes / 1024d):0} KB",
        < 1 << 30 => $"{bytes / 1048576d:0.#} MB",
        _ => $"{bytes / 1073741824d:0.0} GB"
    };
    internal static string When(DateTime utc)
    {
        var local = utc.ToLocalTime();
        var days = (DateTime.Today - local.Date).Days;
        return days switch { 0 => $"Today, {local:h:mm tt}", 1 => $"Yesterday, {local:h:mm tt}", < 7 and > 0 => $"{local:dddd}", _ => $"{local:MMM d, yyyy}" };
    }
}
