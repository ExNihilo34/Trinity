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
    var named = photo with {
        Label = "Northern lights", ModifiedUtc = new DateTime(2025, 6, 18, 12, 0, 0, DateTimeKind.Utc)
    };
    Check(new LibrarySearch("  PNG  2025-06 \t LIGHTS   image v2.81   north ").Matches(named),
          "search across nonadjacent label, filename, type, version, and local date terms");
    Check(!new LibrarySearch("lights Video").Matches(named) && !new LibrarySearch("image 2023").Matches(named),
          "all search words required");
    Check(new LibrarySearch(" \t ").Matches(named) && new LibrarySearch("video TWO mp4").Matches(items.Single(f => f.Video)),
          "empty and video search");
    Check(!new LibrarySearch("install").Matches(named) && !new LibrarySearch(".*").Matches(named),
          "only public file attributes searched, terms are literal");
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
    Check(library.ScanWithStatus().SkippedNativeCatalog, "warn about an unreadable native catalog");
    Rejected(() => library.Update(items.Single(f => f.Video), true, "Clip"), "preserve damaged catalog");
    Check(File.ReadAllText(metadata) == "{", "original catalog retained");

    // Java catalogs belong to one release and never become writable Native metadata.
    var archive = Path.Combine(sandbox.FullName, "legacy-fixture");
    string versionA = Path.Combine(archive, "Trinity-v2.80.0");
    string versionB = Path.Combine(archive, "Trinity-v2.81.0");
    string outputA = Path.Combine(versionA, "output"), outputB = Path.Combine(versionB, "output");
    string starsA = Path.Combine(versionA, "library-stars.json"), starsB = Path.Combine(versionB, "library-stars.json");
    string localNotes = Path.Combine(sandbox.FullName, "preferences", "native-fixture.json");
    var mixed = new MediaLibrary(archive, localNotes);
    Rejected(() => new MediaLibrary(archive, starsA), "cannot accidentally use the Java catalog to store Native metadata");
    string a = new('a', 32), b = new('b', 32);
    string still = Fixture(outputA, $"Trinity-{a}-1.png");
    string movie = Fixture(outputA, $"Trinity-{b}-1.mp4");
    string otherRelease = Fixture(outputB, $"Trinity-{a}-1.png");
    Fixture(outputA, $"Trinity-{a}-2.png");
    Fixture(outputA, $"Trinity-{a}-1.jpg");
    Fixture(outputA, $"Copy-Trinity-{a}-1.png");
    string javaJson = $$"""{"version":1,"ids":["{{a}}","{{b}}"]}""";
    File.WriteAllText(starsA, javaJson);
    var beforeStars = File.GetLastWriteTimeUtc(starsA);
    var combined = mixed.ScanWithStatus();
    Check(combined.Files.Count == 6 && combined.SkippedJavaCatalogs == 0 && !combined.SkippedNativeCatalog &&
          !File.Exists(localNotes) && !File.Exists(starsB), "reading Java does not create a catalog");
    Check(combined.Files.Count(f => f.AnyFavorite) == 2 &&
          combined.Files.Single(f => f.FullPath == movie).JavaFavorite &&
          !combined.Files.Single(f => f.FullPath == otherRelease).JavaFavorite &&
          !combined.Files.Any(f => f.Favorite), "Java stars only match exact filenames in the right release");
    var oldStill = combined.Files.Single(f => f.FullPath == still);
    Check(oldStill.JavaFavorite, "recognized legacy picture");
    var labelOnly = mixed.Update(oldStill, false, "Old photo");
    Check(!labelOnly.Favorite && labelOnly.JavaFavorite && labelOnly.AnyFavorite &&
          !File.ReadAllText(localNotes).Contains("JavaFavorite"), "label cannot copy a legacy star");
    var both = mixed.Update(labelOnly, true, labelOnly.Label);
    Check(both.JavaFavorite && both.Favorite && mixed.Scan().Contains(both), "independent stars may coexist");
    var nativeCleared = mixed.Update(both, false, labelOnly.Label);
    Check(mixed.Scan().Contains(nativeCleared) && nativeCleared == labelOnly, "clear only the Native favorite");
    Check(File.ReadAllText(starsA) == javaJson && File.GetLastWriteTimeUtc(starsA) == beforeStars,
          "preserve original Java catalog bytes and timestamp");
    mixed.Update(nativeCleared, true, "Still here");
    File.WriteAllText(starsB, javaJson);
    foreach (string corrupt in new[] {
        "", "{", "null", "[]", "{}", """{"version":"1","ids":[]}""",
        """{"version":1,"version":1,"ids":[]}""", """{"version":1,"ids":[false]}""",
        """{"version":1,"ids":["\uD800"]}""", javaJson.Replace("1,", "2,"),
        javaJson.Replace(b, "../no"), javaJson.Replace(b, b.ToUpperInvariant()), new string(' ', 1048577)
    })
    {
        File.WriteAllText(starsA, corrupt);
        var damaged = mixed.ScanWithStatus();
        var kept = damaged.Files.Single(f => f.FullPath == still);
        Check(damaged.Files.Count == 6 && damaged.SkippedJavaCatalogs == 1 && !damaged.SkippedNativeCatalog &&
              kept is { Favorite:true, JavaFavorite:false, Label:"Still here" } &&
              damaged.Files.Single(f => f.JavaFavorite).FullPath == otherRelease, "isolate each unreadable Java catalog");
        Check(File.ReadAllText(starsA) == corrupt, "malformed catalog remains intact");
    }
    File.WriteAllText(starsA, javaJson);
    using (var locked = File.Open(starsA, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        Check(mixed.ScanWithStatus() is { SkippedJavaCatalogs:1, Files.Count:6 }, "locked catalog does not hide media");
    Check(mixed.ScanWithStatus().SkippedJavaCatalogs == 0 && mixed.Scan().Count(f => f.JavaFavorite) == 3,
          "refresh recovers Java favorites");

    if (OperatingSystem.IsWindows())
    {
        var linked = Path.Combine(folder, "linked.mp4");
        if (CreateHardLink(linked, clip, IntPtr.Zero))
        {
            Check(library.Scan().Count == 3, "both hard links skipped");
            Rejected(() => library.Validate(items.Single(f => f.Video)), "link added after scan");
            File.Delete(linked);
            Check(CreateHardLink(linked, starsA, IntPtr.Zero), "create linked Java catalog fixture");
            Check(mixed.ScanWithStatus().SkippedJavaCatalogs == 1, "do not open a hard-linked stars file");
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
    Console.WriteLine("Media library checks passed, including multi-word search and read-only Java favorites.");
}
finally
{
    if (sandbox.Parent?.FullName == Path.TrimEndingDirectorySeparator(Path.GetTempPath()) &&
        sandbox.Name.StartsWith("Trinity-library-test-", StringComparison.Ordinal)) sandbox.Delete(true);
}
