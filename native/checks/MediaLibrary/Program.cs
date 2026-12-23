using System.Runtime.InteropServices;
using TrinityNative.Core;

static void Check(bool ok, string name)
{
    if (!ok) throw new InvalidOperationException(name);
}
static void Rejected(Action action, string name)
{
    try { action(); }
    catch (TrinityException) { return; }
    throw new InvalidOperationException(name);
}

[DllImport("kernel32.dll", EntryPoint = "CreateHardLinkW", CharSet = CharSet.Unicode, ExactSpelling = true, SetLastError = true)]
static extern bool CreateHardLink(string name, string target, IntPtr reserved);

var sandbox = Directory.CreateTempSubdirectory("Trinity-library-test-");
try
{
    var root = Path.Combine(sandbox.FullName, "install");
    var metadata = Path.Combine(sandbox.FullName, "preferences", "library.json");
    var library = new MediaLibrary(root, metadata);
    Check(library.Scan().Count == 0 && !Directory.Exists(root), "scan leaves missing installations untouched");
    Rejected(() => library.EnsureOutputFolder(), "missing engine");
    var engine = Directory.CreateDirectory(Path.Combine(root, "Trinity-v2.81.0"));
    var folder = library.EnsureOutputFolder();
    Check(folder == Path.Combine(engine.FullName, "output") && Directory.Exists(folder), "current output");

    var incoming = Path.Combine(sandbox.FullName, "clip.MP4");
    File.WriteAllBytes(incoming, [0,0,0,24,102,116,121,112,105,115,111,109,0,0,0,1,105,115,111,109,97,118,99,49]);
    Check(library.CopyDestination(incoming) == Path.Combine(folder, "clip.MP4") &&
          !Directory.EnumerateFiles(folder).Any(), "recognize MP4 header without creating a copy");
    var mismatch = Path.Combine(sandbox.FullName, "wrong.png");
    File.Copy(incoming, mismatch);
    Rejected(() => library.CopyDestination(mismatch), "reject renamed MP4 as PNG");

    string Fixture(string directory, string name)
    {
        Directory.CreateDirectory(directory);
        string file = Path.Combine(directory, name);
        File.WriteAllText(file, "synthetic fixture");
        return file;
    }
    var picture = Fixture(folder, "one.PNG");
    var clip = Fixture(folder, "two.Mp4");
    var previous = Fixture(Path.Combine(root, "Trinity-v1.0.0", "output"), "one.PNG");
    File.SetLastWriteTimeUtc(previous, new DateTime(2023, 1, 1, 0, 0, 0, DateTimeKind.Utc));
    Fixture(folder, "extra.jpg");
    Fixture(folder, "other.jpeg");
    Fixture(folder, "unfinished.tmp");
    Fixture(folder, "rejected.png.exe");
    Fixture(Path.Combine(folder, "subfolder"), "nested.png");
    Fixture(Path.Combine(root, "Trinity-v2.81.0-backup", "output"), "copy.png");
    Fixture(Path.Combine(root, "Trinity-v2.81.0", "scratch"), "temporary.png");
    File.WriteAllBytes(Path.Combine(folder, "zero.png"), []);
    using (var held = File.Open(Path.Combine(folder, "extra.jpg"), FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        Check(library.Scan().Count == 4, "locked file skipped");
    var items = library.Scan();
    Check(items.Count == 5 && items[^1].Version == "1.0.0", "formats, versions, depth, chronology");
    Check(items.Single(f => f.Video).FullPath == clip, "video detection");
    var photo = items.Single(f => f.FullPath == picture);
    Check(photo.Title == "one.PNG" && !photo.Favorite, "initial name");
    Check(!File.Exists(metadata), "read-only scan");
    try { library.Scan(new CancellationToken(true)); throw new InvalidOperationException("cancellation"); }
    catch (OperationCanceledException) { }
    Rejected(() => library.Validate(photo with { Version = "../" }), "version traversal");
    Rejected(() => library.Validate(photo with { FullPath = previous }), "wrong release");
    Rejected(() => library.Update(photo, true, new string('a', 121)), "long label");
    Rejected(() => library.Update(photo, true, "two\nlines"), "multiline label");

    var favorite = library.Update(photo, true, "  Night sky  ");
    Check(favorite.Label == "Night sky" && favorite.Title == "Night sky" && favorite.Favorite, "friendly label");
    var otherWindow = new MediaLibrary(root, metadata);
    Rejected(() => otherWindow.Update(photo, true, ""), "stale window cannot overwrite a label or favorite");
    var fresh = new MediaLibrary(root, metadata).Scan();
    Check(fresh.Single(f => f.Favorite) == favorite &&
          fresh.Single(f => f.FullPath == previous).Label == "", "persistent independent favorites");
    Check(!File.ReadAllText(metadata).Contains("install") && !File.ReadAllText(metadata).Contains("synthetic"),
          "relative metadata only");
    Check(!Directory.EnumerateFiles(Path.GetDirectoryName(metadata)!, "*.tmp").Any(), "no leftover temp files");
    Check(File.ReadAllText(picture) == "synthetic fixture" && File.GetLastWriteTimeUtc(picture) == photo.ModifiedUtc,
          "original preserved");
    Check(library.Update(favorite, false, "") == photo && library.Scan().Contains(photo), "clear metadata");
    Rejected(() => otherWindow.Update(favorite, true, "Old label"), "stale window cannot restore cleared notes");
    library.Update(photo, true, "Before");
    File.SetLastWriteTimeUtc(picture, photo.ModifiedUtc.AddMinutes(1));
    Rejected(() => library.Validate(photo), "modified file");
    Check(!library.Scan().Any(f => f.Favorite), "replacement does not inherit metadata");
    File.Delete(picture);
    Rejected(() => library.Update(photo, true, "After"), "missing file");
    File.WriteAllText(metadata, "{");
    Check(library.Scan().Count == 4, "damaged catalog does not hide outputs");
    Rejected(() => library.Update(items.Single(f => f.Video), true, "Clip"), "preserve damaged catalog");
    Check(File.ReadAllText(metadata) == "{", "original catalog retained");

    if (OperatingSystem.IsWindows())
    {
        var linked = Path.Combine(folder, "linked.mp4");
        if (CreateHardLink(linked, clip, IntPtr.Zero))
        {
            Check(library.Scan().Count == 3, "both hard links skipped");
            Rejected(() => library.Validate(items.Single(f => f.Video)), "link added after scan");
            File.Delete(linked);
        }
        else if (Marshal.GetLastWin32Error() == 5) Console.WriteLine("Permission to create test hard links denied.");
        else throw new InvalidOperationException($"Hard link creation failed ({Marshal.GetLastWin32Error()})");
    }
    try
    {
        Directory.CreateSymbolicLink(Path.Combine(root, "Trinity-v9.9.9"), engine.FullName);
        File.CreateSymbolicLink(Path.Combine(folder, "pointer.mp4"), clip);
        Check(library.Scan().Count == 4, "symbolic links skipped");
    }
    catch (Exception ex) when (ex is IOException or UnauthorizedAccessException)
    { Console.WriteLine("Symbolic links unavailable on this machine."); }
    Console.WriteLine("Media library checks passed.");
}
finally
{
    if (sandbox.Parent?.FullName == Path.TrimEndingDirectorySeparator(Path.GetTempPath()) &&
        sandbox.Name.StartsWith("Trinity-library-test-", StringComparison.Ordinal)) sandbox.Delete(true);
}
