namespace Trinity;

/// <summary>The sizes offered on the screen and to a phone.</summary>
internal static class Shapes
{
    internal static readonly (int W, int H, string Name)[] Still =
        [(512, 512, "Square"), (768, 512, "Landscape"), (512, 768, "Portrait"), (640, 480, "Classic"), (896, 512, "Wide"), (512, 896, "Tall"), (1152, 512, "Ultrawide"), (1024, 1024, "Large")];
    internal static readonly (int W, int H, string Name)[] Motion =
        [(1280, 720, "Wide"), (720, 1280, "Tall"), (1080, 1080, "Square"), (1920, 1080, "Full HD"), (1920, 824, "Cinema")];
}
