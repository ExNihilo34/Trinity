using System.IO;
using System.Windows.Media;
using System.Windows.Media.Imaging;
using TrinityNative.Core;

namespace TrinityNative;

internal static class LibraryPreview
{
    internal sealed record Decoded(BitmapSource Image,int Width,int Height,MediaInfo? Movie);

    internal static async Task<BitmapSource?> LoadAsync(string path,int maxSide,CancellationToken ct) =>
        (await WithDetails(path,maxSide,ct).ConfigureAwait(false))?.Image;

    internal static Task<Decoded?> WithDetails(string path,int maxSide,CancellationToken ct) =>
        Task.Run(()=>ReadAsync(path,Math.Min(maxSide,2048),ct),ct);

    static async Task<Decoded?> ReadAsync(string path,int limit,CancellationToken ct)
    {
        try {
            if(limit<1 || !Path.IsPathFullyQualified(path) || path[1]!=':' || path.AsSpan(2).Contains(':') ||
               new DriveInfo(Path.GetPathRoot(path)!).DriveType==DriveType.Network ||
               File.GetAttributes(path).HasFlag(FileAttributes.ReparsePoint))return null;
            var ext=Path.GetExtension(path).ToLowerInvariant();
            if(ext==".mp4"){
                // Reuse Trinity's verified tools and cap the wait for a single video frame.
                using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct);
                timeout.CancelAfter(TimeSpan.FromSeconds(15));
                var (png,info)=await Upscaler.PreviewWithInfo(path,timeout.Token).ConfigureAwait(false);
                using var frame=new MemoryStream(png,false);
                return Decode(frame,false,limit,ct,info);
            }
            if(ext is not (".png" or ".jpg" or ".jpeg"))return null;
            using var file=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read);
            if(file.Length<24 || file.Length>(512L<<20))return null;
            return Decode(file,ext!=".png",limit,ct);
        } catch(Exception) {
            // A broken file or missing video tool should leave the rest of the library usable.
            ct.ThrowIfCancellationRequested();
            return null;
        }
    }

    static Decoded? Decode(Stream input,bool jpeg,int limit,CancellationToken ct,MediaInfo? movie=null)
    {
        ct.ThrowIfCancellationRequested();
        const BitmapCreateOptions options=BitmapCreateOptions.IgnoreColorProfile;
        BitmapDecoder decoder=jpeg ? new JpegBitmapDecoder(input,options,BitmapCacheOption.None)
                                   : new PngBitmapDecoder(input,options,BitmapCacheOption.None);
        var frame=decoder.Frames[0];
        int w=frame.PixelWidth,h=frame.PixelHeight;
        if(w<1 || h<1 || w>16384 || h>16384 || (long)w*h>67108864)return null;
        int orientation=jpeg && frame.Metadata is BitmapMetadata metadata &&
            metadata.GetQuery("/app1/ifd/{ushort=274}") is ushort value ? value : 1;

        // Decode to the requested size, then detach from both the file and any MP4 frame buffer.
        double ratio=Math.Min(1d,(double)limit/Math.Max(w,h));
        input.Position=0;
        var image=new BitmapImage();
        image.BeginInit();
        image.CacheOption=BitmapCacheOption.OnLoad;
        image.CreateOptions=options;
        image.StreamSource=input;
        image.DecodePixelWidth=Math.Max(1,(int)Math.Round(w*ratio));
        image.DecodePixelHeight=Math.Max(1,(int)Math.Round(h*ratio));
        image.Rotation=orientation switch {
            3 or 4=>Rotation.Rotate180, 5 or 6=>Rotation.Rotate90, 7 or 8=>Rotation.Rotate270,
            _=>Rotation.Rotate0
        };
        image.EndInit();
        ct.ThrowIfCancellationRequested();
        if(image.PixelWidth>limit || image.PixelHeight>limit)return null;
        BitmapSource thumbnail=new FormatConvertedBitmap(image,PixelFormats.Pbgra32,null,0);
        if(orientation is 2 or 4 or 5 or 7)
            thumbnail=new TransformedBitmap(thumbnail,new ScaleTransform(-1,1));
        // Keep the original display dimensions even when the decoded frame is a small tile.
        if(orientation is >=5 and <=8) (w,h)=(h,w);
        return new(Detach(thumbnail,ct),movie?.Width??w,movie?.Height??h,movie);
    }

    // Reuse a selected file's decoded preview instead of starting a second decoder for the first tile.
    internal static BitmapSource Thumbnail(BitmapSource preview,int limit,CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        if(limit<1 || !preview.IsFrozen)throw new ArgumentException("Use a frozen preview and a positive size.");
        int edge=Math.Max(preview.PixelWidth,preview.PixelHeight);
        if(edge<=limit)return preview;
        double scale=(double)limit/edge;
        return Detach(new TransformedBitmap(preview,new ScaleTransform(scale,scale)),ct);
    }

    static BitmapSource Detach(BitmapSource thumbnail,CancellationToken ct)
    {
        int stride=thumbnail.PixelWidth*4;
        byte[] pixels=new byte[stride*thumbnail.PixelHeight];
        thumbnail.CopyPixels(pixels,stride,0);
        ct.ThrowIfCancellationRequested();
        var result=BitmapSource.Create(thumbnail.PixelWidth,thumbnail.PixelHeight,96,96,
            PixelFormats.Pbgra32,null,pixels,stride);
        result.Freeze();
        return result;
    }
}
