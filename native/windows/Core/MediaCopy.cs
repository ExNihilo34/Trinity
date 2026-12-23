using System.Diagnostics;
using System.IO;

namespace TrinityNative.Core;

// Keep the same read lock from validation to publication. Slow disks, metadata
// checks and flushes run off the UI thread. Only a completed file gets its name.
internal static class MediaCopy
{
    internal static Task<string> Save(string source, string? destination, CancellationToken token,
        MediaLibrary? library = null, LibraryFile? selected = null,
        IProgress<(long Bytes, long Total)>? progress = null, Action<long,long>? checkpoint = null,
        MediaStamp? expected = null)
        => Task.Run(() =>
        {
            token.ThrowIfCancellationRequested();
            using var input = NativeRender.LockSource(source, expected);
            if (selected != null)
            {
                if (selected.FullPath != source || library == null)
                    throw new TrinityException("Select this file again in Files.");
                library.Validate(selected);
            }

            var target = destination ?? library!.CopyDestination(source);
            CheckTarget(target);
            var stage = Path.Combine(Path.GetDirectoryName(target)!,
                ".trinity-upscale-" + Guid.NewGuid().ToString("N") + ".tmp");
            bool owned = false;
            try
            {
                const int block = 131072;
                var buffer = new byte[block];
                var total = input.Length;
                if (total == 0) throw new TrinityException("The file is empty. Choose another file.");
                using (var output = new FileStream(stage, FileMode.CreateNew, FileAccess.Write, FileShare.None, block))
                {
                    owned = true;
                    var since = Stopwatch.StartNew();
                    long bytes = 0;
                    while (bytes < total)
                    {
                        token.ThrowIfCancellationRequested();
                        int count = input.Read(buffer);
                        if (count == 0) throw new EndOfStreamException();
                        output.Write(buffer, 0, count);
                        bytes += count;
                        if (bytes == count || bytes == total || since.ElapsedMilliseconds >= 80)
                        {
                            progress?.Report((bytes,total));
                            since.Restart();
                        }
                        checkpoint?.Invoke(bytes,total);
                    }
                }
                token.ThrowIfCancellationRequested();
                if (selected != null) library!.Validate(selected);
                token.ThrowIfCancellationRequested();
                File.Move(stage, target, overwrite:false);
                owned = false;
                return target;
            }
            finally
            {
                if (owned)
                {
                    try { File.Delete(stage); }
                    catch (IOException) { }
                    catch (UnauthorizedAccessException) { }
                }
            }
        }, token);

    static void CheckTarget(string target)
    {
        if (!Path.IsPathFullyQualified(target) || target[1] != ':' || target.AsSpan(2).Contains(':') ||
            new DriveInfo(Path.GetPathRoot(target)!).DriveType == DriveType.Network)
            throw new TrinityException("Save to a local folder on this computer.");
        for (var folder = Path.GetDirectoryName(target); folder != null; folder = Path.GetDirectoryName(folder))
            if (File.GetAttributes(folder).HasFlag(FileAttributes.ReparsePoint))
                throw new TrinityException("Choose a local folder without links.");
        if (File.Exists(target) || Directory.Exists(target))
            throw new TrinityException("That name is already in use. Choose another name to keep both files.");
    }
}
