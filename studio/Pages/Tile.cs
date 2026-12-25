using System.Windows.Media;
using Trinity.Engine;

namespace Trinity.Pages;

/// <summary>One file in a list. Its picture arrives when it has been read.</summary>
internal sealed class Tile : Observable
{
    ImageSource? image;
    public LibraryFile File { get; }
    public string Name { get; }
    public string Date => Text.When(File.ModifiedUtc);
    public string Badge => (File.Video ? "\uE768 " : "") + (File.AnyFavorite ? "\uE735" : "");
    public ImageSource? Image { get => image; private set => Set(ref image, value); }
    internal Tile(LibraryFile file, Studio studio, int width)
    {
        File = file;
        Name = studio.Name(file);
        _ = Load(studio.Pictures, width);
    }
    async Task Load(Pictures pictures, int width) => Image = await pictures.Thumbnail(File.FullPath, File.ModifiedUtc, width);
}
