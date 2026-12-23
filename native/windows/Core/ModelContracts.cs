namespace TrinityNative.Core;

// Catalog metadata never determines a filesystem path, except for the three shipped names.
public sealed record ModelOffer(string Name, string Description, string FileName, string Hash, long Size,
    string Source, string Terms, string DownloadUrl);
public sealed record InstalledModel(string Name, string FileName, string Hash, long Size, bool Selected,
    string Source, string Terms)
{
    // Session-only file identity. Never include local identifiers in saved metadata.
    internal ModelLibrary.ModelStamp? Stamp { get; init; }
}
public sealed record ModelProgress(string Stage, long Done, long Total);
