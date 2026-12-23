using System.Runtime.InteropServices;
using System.Text;
using System.Text.Json;
using TrinityNative.Core;

static void Check(bool ok, string name)
{
    if (!ok) throw new InvalidOperationException(name);
}
static TrinityException Rejected(Action action, string name)
{
    try { action(); }
    catch (TrinityException ex) { return ex; }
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
    Rejected(() => library.Update(photo, true, null!), "missing label");
    Rejected(() => library.Update(photo, true, "\uD800"), "unpaired surrogate cannot silently change on disk");
    Rejected(() => library.Update(photo with { ModifiedUtc = DateTime.SpecifyKind(photo.ModifiedUtc, DateTimeKind.Unspecified) },
        true, "Invalid date"), "require UTC even when ticks are identical");
    Check(!File.Exists(metadata), "invalid edits leave the catalog absent");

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

    // A single malformed row must never disappear in an unrelated save. Include
    // a real, otherwise valid favorite to catch partial reads and partial repairs.
    var catalog = File.ReadAllText(metadata);
    var video = items.Single(f => f.Video);
    var row = JsonSerializer.Serialize(new { photo.Size, photo.ModifiedUtc, Favorite = true, Label = "Night sky" });
    string WithEntry(string key, string value) => catalog[..^1] + ",\"" + key + "\":" + value + "}";
    string BadRow(string value) => WithEntry("1.0.0/offline.png", value);
    string BoundRow(string? identity) => row[..^1] + ",\"Identity\":" + JsonSerializer.Serialize(identity) + "}";
    void RejectCatalog(byte[] data, string reason)
    {
        File.WriteAllBytes(metadata, data);
        var timestamp = File.GetLastWriteTimeUtc(metadata);
        var scan = library.ScanWithStatus();
        Check(scan.SkippedNativeCatalog && scan.Files.Count == items.Count &&
              scan.Files.All(f => !f.Favorite && f.Label == ""), "ignore entire damaged catalog: " + reason);
        Rejected(() => otherWindow.Update(video, true, "Do not write"), "refuse catalog rewrite: " + reason);
        Check(File.ReadAllBytes(metadata).SequenceEqual(data) && File.GetLastWriteTimeUtc(metadata) == timestamp,
            "damaged bytes and timestamp preserved: " + reason);
    }
    foreach (var (reason, text) in new (string, string)[] {
        ("empty", ""), ("null root", "null"), ("wrong root", "[]"), ("trailing data", catalog + "{}"),
        ("duplicate ID", WithEntry(photo.Id, row)),
        ("escaped duplicate ID", WithEntry(photo.Id.Replace("/", @"\u002f"), row)),
        ("duplicate field", BadRow(row[..^1] + ",\"Label\":\"Other\"}")),
        ("escaped duplicate field", BadRow(row[..^1] + ""","Lab\u0065l":"Other"}""")),
        ("future field", BadRow(row[..^1] + ",\"Rating\":3}")),
        ("null identity", BadRow(BoundRow(null))), ("empty identity", BadRow(BoundRow(""))),
        ("truncated identity", BadRow(BoundRow(new string('A', 63)))),
        ("long identity", BadRow(BoundRow(new string('A', 65)))),
        ("not hex", BadRow(BoundRow(new string('Z', 64)))),
        ("noncanonical identity", BadRow(BoundRow(new string('a', 64)))),
        ("duplicate identity", BadRow(BoundRow(photo.Identity)[..^1] + ",\"Identity\":null}")),
        ("invalid v2 secondary", WithEntry(photo.Id + "|" + video.Identity[..63], row)),
        ("nonhex v2 secondary", WithEntry(photo.Id + "|" + new string('Z', 64), row)),
        ("v2 secondary with explicit null", WithEntry(photo.Id + "|" + video.Identity, BoundRow(null))),
        ("v2 secondary duplicates primary", WithEntry(photo.Id + "|" + photo.Identity, row)),
        ("wrong secondary", WithEntry(photo.Id + "|" + video.Identity, BoundRow(photo.Identity))),
        ("empty suffix", WithEntry(photo.Id + "|", BoundRow(video.Identity))),
        ("duplicate binding", WithEntry(photo.Id + "|" + photo.Identity, BoundRow(photo.Identity))),
        ("null note", BadRow("null")), ("empty note", BadRow("{}")),
        ("missing size", BadRow(JsonSerializer.Serialize(new { photo.ModifiedUtc, Favorite = true, Label = "" }))),
        ("missing date", BadRow(JsonSerializer.Serialize(new { photo.Size, Favorite = true, Label = "" }))),
        ("missing star", BadRow(JsonSerializer.Serialize(new { photo.Size, photo.ModifiedUtc, Label = "Text" }))),
        ("missing label", BadRow(JsonSerializer.Serialize(new { photo.Size, photo.ModifiedUtc, Favorite = true }))),
        ("null label", BadRow(row.Replace("\"Night sky\"", "null"))),
        ("control character", BadRow(row.Replace("Night sky", @"two\nlines"))),
        ("invalid Unicode", BadRow(row.Replace("Night sky", @"\uD800"))),
        ("long label", BadRow(row.Replace("Night sky", new string('a', 121)))),
        ("nonpositive size", BadRow(JsonSerializer.Serialize(new { Size = 0, photo.ModifiedUtc, Favorite = true, Label = "" }))),
        ("ambiguous time", BadRow(JsonSerializer.Serialize(new { photo.Size, ModifiedUtc = "2024-01-01", Favorite = true, Label = "" }))),
        ("wrong star type", BadRow(row.Replace("true", "1"))),
        ("invalid release", WithEntry("v1.0.0/file.png", row)), ("unknown media", WithEntry("1.0.0/file.txt", row)),
        ("nested path", WithEntry("1.0.0/dir/file.png", row)), ("relative path", WithEntry(@"1.0.0/..\\file.png", row)),
        ("missing release", WithEntry("file.png", row)), ("invalid ID", WithEntry(@"1.0.0/\uD800.png", row))
    }) RejectCatalog(Encoding.UTF8.GetBytes(text), reason);
    RejectCatalog([0xff, 0xfe], "invalid UTF-8");
    RejectCatalog(new byte[8 * 1024 * 1024 + 1], "too large");

    const string offlineId = "1.0.0/été 🌙.JPEG";
    File.WriteAllText(metadata, WithEntry(offlineId, row), Encoding.UTF8);
    Check(!library.ScanWithStatus().SkippedNativeCatalog && library.Scan().Contains(favorite), "valid v2 and offline notes");
    var validBefore = File.ReadAllBytes(metadata);
    void BusySave(string reason)
    {
        var error = Rejected(() => otherWindow.Update(video, true, "Later"), reason);
        Check(error.Message.Contains("busy", StringComparison.OrdinalIgnoreCase), "clear busy message: " + reason);
    }
    using (var held = File.Open(metadata + ".lock", FileMode.Open, FileAccess.ReadWrite, FileShare.None))
        BusySave("second writer blocked");
    using (var held = File.Open(metadata, FileMode.Open, FileAccess.ReadWrite, FileShare.None))
    {
        Check(library.ScanWithStatus().SkippedNativeCatalog, "busy catalog warning");
        BusySave("catalog unavailable");
    }
    if (OperatingSystem.IsWindows())
    {
        using (var held = File.Open(metadata, FileMode.Open, FileAccess.Read, FileShare.Read))
            BusySave("blocked atomic replacement");
        var originalAttributes = File.GetAttributes(metadata);
        try
        {
            File.SetAttributes(metadata, originalAttributes | FileAttributes.ReadOnly);
            var denied = Rejected(() => otherWindow.Update(video, true, "Later"), "read-only metadata");
            Check(denied.Message.Contains("permission", StringComparison.OrdinalIgnoreCase), "clear permission message");
        }
        finally { File.SetAttributes(metadata, originalAttributes); }
        using var writer = File.Open(clip, FileMode.Open, FileAccess.Write, FileShare.ReadWrite | FileShare.Delete);
        Rejected(() => otherWindow.Update(video, true, "Later"), "cannot label a source already open for writing");
    }
    Check(File.ReadAllBytes(metadata).SequenceEqual(validBefore) &&
          !Directory.EnumerateFiles(Path.GetDirectoryName(metadata)!, "*.tmp").Any(), "failed saves preserve bytes and clean pending writes");
    var noted = otherWindow.Update(video, false, "Clip 🎞️");
    Check(library.Scan().Contains(noted) && library.Scan().Contains(favorite), "retry merges edits to separate items");
    using (var saved = JsonDocument.Parse(File.ReadAllBytes(metadata)))
    {
        var offline = saved.RootElement.GetProperty(offlineId);
        Check(offline.GetProperty("Label").GetString() == "Night sky" &&
              offline.EnumerateObject().Count() == 4, "preserve offline notes and v2 row shape");
    }
    using (var exclusive = File.Open(clip, FileMode.Open, FileAccess.ReadWrite, FileShare.None)) { }
    Check(otherWindow.Update(noted, false, "") == video, "remove only the new note");
    Console.WriteLine("Passed strict Native catalog, blocked writes, retries and compatibility with v2 notes.");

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

    // Same catalog, release, name, size, timestamp and bytes, but separate files.
    var common = Path.Combine(sandbox.FullName, "collisions");
    var shared = Path.Combine(common, "notes.json");
    var leftRoot = Path.Combine(common, "first-install");
    var rightRoot = Path.Combine(common, "second-install");
    var left = new MediaLibrary(leftRoot, shared);
    var right = new MediaLibrary(rightRoot, shared);
    var leftPath = Fixture(left.OutputFolder, "same.PNG");
    var rightPath = Fixture(right.OutputFolder, "same.PNG");
    foreach (var file in new[] { leftPath, rightPath })
        File.SetLastWriteTimeUtc(file, new DateTime(2026, 5, 1, 0, 0, 0, DateTimeKind.Utc));
    var first = left.Scan().Single();
    var second = right.Scan().Single();
    Check(first.Id == second.Id && first.Size == second.Size && first.ModifiedUtc == second.ModifiedUtc &&
          first.Identity.Length == 64 && second.Identity.Length == 64 && first.Identity != second.Identity &&
          first == left.Scan().Single(), "stable separate file identities");
    Rejected(() => left.Validate(first with { Identity = "" }), "missing identity cannot bypass validation");
    Rejected(() => left.Update(second with { FullPath = first.FullPath }, true, "Not mine"), "reject swapped identity");
    var firstNote = left.Update(first, true, "First");
    Check(right.Scan().Single() == second, "matching filename and stamp cannot inherit a bound note");
    var secondNote = right.Update(second, false, "Second");
    Check(left.Scan().Single() == firstNote && right.Scan().Single() == secondNote, "independent notes for two installations");
    var sharedText = File.ReadAllText(shared);
    Check(!sharedText.Contains("first-install") && !sharedText.Contains("second-install") &&
          !sharedText.Contains(common), "identity metadata contains no installation path");
    using (var document = JsonDocument.Parse(sharedText))
    {
        var entries = document.RootElement;
        Check(entries.EnumerateObject().Count() == 2 &&
              entries.GetProperty(first.Id).GetProperty("Identity").GetString() == first.Identity &&
              entries.GetProperty(second.Id + "|" + second.Identity).GetProperty("Identity").GetString() == second.Identity,
              "ordinary primary key and bound collision key");
    }
    var oldReader = JsonSerializer.Deserialize<Dictionary<string, V2Note>>(sharedText)!;
    Check(oldReader[first.Id] == new V2Note(first.Size, first.ModifiedUtc, true, "First"),
          "v2 readers still understand the primary note");
    // A save by v2 removes fields it does not understand but keeps dictionary keys.
    var roundTrip = Path.Combine(common, "saved-again-by-v2.json");
    var rewritten = JsonSerializer.SerializeToUtf8Bytes(oldReader);
    File.WriteAllBytes(roundTrip, rewritten);
    var reopenedLeft = new MediaLibrary(leftRoot, roundTrip);
    var reopenedRight = new MediaLibrary(rightRoot, roundTrip);
    Check(!reopenedRight.ScanWithStatus().SkippedNativeCatalog && reopenedLeft.Scan().Single() == firstNote &&
          reopenedRight.Scan().Single() == secondNote && rewritten.SequenceEqual(File.ReadAllBytes(roundTrip)),
          "after v2 save use a valid secondary key before a matching legacy stamp");
    var rebound = reopenedRight.Update(secondNote, true, "After v2");
    using (var document = JsonDocument.Parse(File.ReadAllBytes(roundTrip)))
    {
        var entries = document.RootElement;
        Check(!entries.GetProperty(first.Id).TryGetProperty("Identity", out _) &&
              entries.GetProperty(second.Id + "|" + second.Identity).GetProperty("Identity").GetString() == second.Identity &&
              reopenedRight.Scan().Single() == rebound && reopenedLeft.Scan().Single() == firstNote,
              "editing a v2-rewritten secondary binds just the matching row");
    }
    reopenedRight.Update(rebound, false, "");
    Check(reopenedRight.Scan().Single() == second && reopenedLeft.Scan().Single() == firstNote,
          "clearing the secondary after v2 save never reveals the other file's label");
    var savedByV2 = JsonSerializer.Deserialize<Dictionary<string, V2Note>>(File.ReadAllBytes(roundTrip))!;
    Check(savedByV2[second.Id + "|" + second.Identity] is { Favorite:false, Label:"" },
          "explicit blank protects only a same-stamp unbound primary");
    File.WriteAllBytes(roundTrip, JsonSerializer.SerializeToUtf8Bytes(savedByV2));
    Check(reopenedRight.Scan().Single() == second && reopenedLeft.Scan().Single() == firstNote,
          "a second v2 rewrite preserves the explicit blank");
    reopenedLeft.Update(firstNote, true, "Bound again");
    var afterRewrite = reopenedRight.Update(second, true, "New label");
    reopenedRight.Update(afterRewrite, false, "");
    using (var document = JsonDocument.Parse(File.ReadAllBytes(roundTrip)))
        Check(document.RootElement.EnumerateObject().Single().Name == first.Id,
              "clearing a secondary removes its row once the primary has an identity");
    Rejected(() => right.Update(second, true, "Too late"), "stale secondary edit rejected");
    right.Update(secondNote, false, "");
    Check(right.Scan().Single() == second && left.Scan().Single() == firstNote, "clear only the secondary note");
    using (var document = JsonDocument.Parse(File.ReadAllBytes(shared)))
        Check(document.RootElement.EnumerateObject().Single().Name == first.Id, "ordinary secondary clear removes the row");
    secondNote = right.Update(second, true, "Another edit");
    left.Update(firstNote, false, "");
    Check(left.Scan().Single() == first && right.Scan().Single() == secondNote, "clear only the primary note");
    secondNote = right.Update(secondNote, false, "Still separate");
    using (var document = JsonDocument.Parse(File.ReadAllBytes(shared)))
        Check(document.RootElement.EnumerateObject().Single().Name == second.Id + "|" + second.Identity,
              "reuse existing secondary after primary removed");
    firstNote = left.Update(first, true, "Restored");

    // Keep the old file alive so the replacement has a distinct ID even on file systems that recycle them.
    File.Move(leftPath, leftPath + ".original");
    File.WriteAllText(leftPath, new string('x', (int)first.Size));
    File.SetLastWriteTimeUtc(leftPath, first.ModifiedUtc);
    var replacement = left.Scan().Single();
    Check(replacement.Size == first.Size && replacement.ModifiedUtc == first.ModifiedUtc && replacement.Identity != first.Identity &&
          !replacement.Favorite && replacement.Label == "", "same-size, same-time replacement has no old label");
    Rejected(() => left.Validate(firstNote), "stale source cannot be reused after file replacement");
    Rejected(() => left.Update(firstNote, false, ""), "stale source cannot erase the original note");
    var replacementNote = left.Update(replacement, true, "Replacement");
    Check(left.Scan().Single() == replacementNote && right.Scan().Single() == secondNote, "third colliding file remains independent");
    File.Move(leftPath, leftPath + ".replacement");
    File.Move(leftPath + ".original", leftPath);
    Check(left.Scan().Single() == firstNote && right.Scan().Single() == secondNote, "returning original gets its own label back");

    // Open a synthetic copy with the exact four-field v2 format. Browsing and
    // unrelated saves must never bind the old note to the wrong installation.
    var legacySource = Path.Combine(common, "old-v2.json");
    var legacyCopy = Path.Combine(common, "v2-copy.json");
    var oldNote = new V2Note(first.Size, first.ModifiedUtc, true, "From v2");
    var oldBytes = JsonSerializer.SerializeToUtf8Bytes(new Dictionary<string, V2Note> { [first.Id] = oldNote });
    File.WriteAllBytes(legacySource, oldBytes);
    File.Copy(legacySource, legacyCopy);
    var leftV2 = new MediaLibrary(leftRoot, legacyCopy);
    var rightV2 = new MediaLibrary(rightRoot, legacyCopy);
    var legacyItem = leftV2.Scan().Single();
    Check(legacyItem is { Favorite:true, Label:"From v2" } && rightV2.Scan().Single().Label == "From v2" &&
          oldBytes.SequenceEqual(File.ReadAllBytes(legacyCopy)), "unbound v2 note uses its stamp and browsing writes nothing");
    File.SetLastWriteTimeUtc(rightPath, second.ModifiedUtc.AddMinutes(1));
    var different = rightV2.Scan().Single();
    Check(!different.Favorite && different.Label == "", "legacy stamp mismatch");
    rightV2.Update(different, false, "");
    Check(oldBytes.SequenceEqual(File.ReadAllBytes(legacyCopy)), "clearing a nonmatching note changes nothing");
    var differentNote = rightV2.Update(different, false, "New copy");
    using (var document = JsonDocument.Parse(File.ReadAllBytes(legacyCopy)))
        Check(!document.RootElement.GetProperty(first.Id).TryGetProperty("Identity", out _) &&
              document.RootElement.GetProperty(second.Id + "|" + second.Identity).GetProperty("Label").GetString() == "New copy",
              "preserve old stamp and unbound fields when another file needs a note");
    var bound = leftV2.Update(legacyItem, true, "Edited v2");
    rightV2.Update(differentNote, false, "");
    File.SetLastWriteTimeUtc(rightPath, second.ModifiedUtc);
    Check(leftV2.Scan().Single() == bound && rightV2.Scan().Single() == second &&
          oldBytes.SequenceEqual(File.ReadAllBytes(legacySource)), "first explicit edit binds only the matching file and leaves v2 original intact");
    Console.WriteLine("Passed file identity, same-stamp replacement, independent notes, selective clearing and v2 compatibility.");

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

sealed record V2Note(long Size, DateTime ModifiedUtc, bool Favorite, string Label);
