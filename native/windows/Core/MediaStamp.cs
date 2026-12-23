using System.IO;

namespace TrinityNative.Core;

// Keep this in memory with the preview. Length and date alone cannot
// distinguish two files placed at the same path by a synchronization tool.
internal readonly record struct MediaStamp(long Length, DateTime Modified, string Identity)
{
    internal static MediaStamp Read(FileStream held)
    {
        var handle = held.SafeFileHandle;
        string identity = MediaLibrary.CheckedIdentity(handle);
        if (identity.Length == 0)
            throw new TrinityException("Trinity cannot verify this file. Copy it to a local folder and try again.");
        return new(held.Length, File.GetLastWriteTimeUtc(handle), identity);
    }

    internal static MediaStamp From(LibraryFile item) => new(item.Size, item.ModifiedUtc, item.Identity);
}
