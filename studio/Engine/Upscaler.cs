using System.Buffers.Binary;
using System.Globalization;
using System.IO;
using System.Text.Json;

namespace Trinity.Engine;

public sealed record MediaInfo(int Width,int Height,bool Video,bool Alpha)
{
    internal string Audio { get;init; }="";
    internal int Track { get;init; }
    internal double Seconds { get;init; }
    internal long Frames { get;init; }
    internal bool Deep { get;init; }
}

public static class Upscaler
{
    static readonly MediaTools Installed=new(Installation.MediaRoot);
    internal static readonly SemaphoreSlim Gpu=new(1,1);
    public static bool AiAvailable=>Installed.AiInstalled;
    public static string AiHint=>AiAvailable ? "Real-ESRGAN can change textures and fine details. Check the comparison before saving."
        : "Install Local AI and the Real-ESRGAN x4plus model to use AI detail.";

    public static int MaxScale(MediaInfo media,bool useAi)
    {
        if(media.Width<1 || media.Height<1 || media.Width>16384 || media.Height>16384 ||
           (useAi && (media.Video || media.Alpha)))return 0;
        long pixels=(long)media.Width*media.Height;
        int side=Math.Max(media.Width,media.Height);
        bool Fits(int n)=>media.Video ? side*n<=8192 && pixels*n*n<=7680L*4320 :
            side*n<=16384 && pixels*n*n<=67108864;
        // Even the 2x AI option first creates a 4x image.
        return Fits(4)?4:!useAi && Fits(2)?2:0;
    }

    static string PathOnDisk(string raw)
    {
        if(!Path.IsPathFullyQualified(raw) || raw.StartsWith(@"\\",StringComparison.Ordinal) ||
            raw.StartsWith("//",StringComparison.Ordinal) || raw.AsSpan(2).Contains(':'))
            throw new TrinityException("Select a local file on this PC.");
        string path=Path.GetFullPath(raw);
        if(new DriveInfo(Path.GetPathRoot(path)!).DriveType==DriveType.Network)
            throw new TrinityException("Copy the file to a local drive first.");
        return path;
    }

    internal static bool IsVideo(string path)=>Path.GetExtension(path).ToLowerInvariant() is ".mp4" or ".mov" or ".m4v" or ".webm" or ".mkv";
    internal static bool IsPicture(string path)=>Path.GetExtension(path).ToLowerInvariant() is ".png" or ".jpg" or ".jpeg" or ".webp";

    internal static string[] Input(string path)
    {
        var format=Path.GetExtension(path).ToLowerInvariant() switch{
            ".jpg" or ".jpeg"=>"jpeg_pipe",".png"=>"png_pipe",".webp"=>"webp_pipe",
            ".mp4" or ".mov" or ".m4v"=>"mov",".webm" or ".mkv"=>"matroska",
            _=>throw new TrinityException("Choose a PNG, JPEG, WebP, MP4, MOV, MKV or WebM file.")};
        return ["-max_pixels","67108864","-protocol_whitelist","file","-f",format,"-i",path];
    }

    static string Field(JsonElement item,string name)=>item.TryGetProperty(name,out var field)?field.ToString():"";
    static int Int(JsonElement item,string name)=>int.TryParse(Field(item,name),out var n)?n:0;
    static int? Rotation(JsonElement item)
    {
        if(item.TryGetProperty("side_data_list",out var data))
            foreach(var part in data.EnumerateArray())
                if(part.TryGetProperty("rotation",out _))return Int(part,"rotation");
        return null;
    }
    static double Duration(JsonElement item)=>double.TryParse(Field(item,"duration"),NumberStyles.Float,
        CultureInfo.InvariantCulture,out var value) && double.IsFinite(value)?value:0;

    public static Task<MediaInfo> InspectAsync(string path,CancellationToken ct=default)=>
        Inspect(Installed,PathOnDisk(path),ct);

    internal static async Task<MediaInfo> Inspect(MediaTools tools,string path,CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        var source=new FileInfo(path);
        bool video=IsVideo(path);
        var input=Input(path);
        if(!source.Exists || source.Length==0 || source.Length>(video?16L<<30:512L<<20))
            throw new TrinityException("Choose a readable still up to 512 MiB or a video up to 16 GiB.");
        const string fields="stream=index,codec_type,codec_name,width,height,duration,nb_frames,color_transfer,pix_fmt:stream_disposition=attached_pic:stream_side_data=rotation:format=duration";
        string[] first=video?[]:["-read_intervals","%+#1"];
        var json=await tools.Probe(["-v","error","-of","json","-show_entries",video?fields:fields+":frame_side_data=rotation",
            ..first,..input],ct).ConfigureAwait(false);
        try{
            using var doc=JsonDocument.Parse(json);
            var data=doc.RootElement;
            var streams=data.GetProperty("streams").EnumerateArray().ToArray();
            var visual=streams.FirstOrDefault(x=>Field(x,"codec_type")=="video" &&
                (!x.TryGetProperty("disposition",out var d)||Int(d,"attached_pic")==0));
            if(visual.ValueKind!=JsonValueKind.Object)throw new TrinityException("No picture or video track was found.");
            var codec=Field(visual,"codec_name");
            if(video && codec is not ("h264" or "hevc" or "vp8" or "vp9" or "av1"))
                throw new TrinityException("This video type is not supported. Use H.264, HEVC, VP9 or AV1.");
            if(Field(visual,"color_transfer") is "smpte2084" or "arib-std-b67")
                throw new TrinityException("This version exports SDR video. Convert your HDR clip to SDR first.");
            var audio=streams.FirstOrDefault(x=>Field(x,"codec_type")=="audio");
            int w=Int(visual,"width"),h=Int(visual,"height");
            if(w<1 || h<1 || w>16384 || h>16384 || (long)w*h>67108864)
                throw new TrinityException("This file is too large for the preview. Choose a smaller source.");
            int angle=Rotation(visual)??0;
            if(!video && data.TryGetProperty("frames",out var frames) && frames.GetArrayLength()>0)
                angle=Rotation(frames[0])??angle;
            if(angle%90!=0)throw new TrinityException("Rotate the video to a right angle before enlarging it.");
            if(angle%180!=0)(w,h)=(h,w);
            var pix=Field(visual,"pix_fmt");
            var alpha=!video && (pix.StartsWith("rgba",StringComparison.Ordinal)||pix.StartsWith("ya",StringComparison.Ordinal)
                ||pix.StartsWith("gbrap",StringComparison.Ordinal)||pix=="pal8");
            double duration=Duration(visual);
            if(duration<=0 && data.TryGetProperty("format",out var format))duration=Duration(format);
            return new MediaInfo(w,h,video,alpha){
                Track=Int(visual,"index"),Audio=audio.ValueKind==JsonValueKind.Object?Field(audio,"codec_name"):"",
                Seconds=duration,Frames=Int(visual,"nb_frames"),Deep=pix.Contains("16")||pix.Contains("48")||pix.Contains("64")
            };
        }catch(Exception e) when(e is JsonException or KeyNotFoundException or InvalidOperationException){
            throw new TrinityException("Unable to read the dimensions of that file.");
        }
    }

    static string Filter(int width,int height,bool alpha,bool deep)
    {
        string scale=$"scale={width}:{height}:flags=lanczos+accurate_rnd+full_chroma_int";
        return alpha ? "format=gbrap16le,premultiply=inplace=1,"+scale+
            ",unpremultiply=inplace=1,format="+(deep?"rgba64be":"rgba") :
            scale+",format="+(deep?"rgb48be":"rgb24");
    }

    static async Task Still(MediaTools tools,string source,string dest,MediaInfo info,int w,int h,CancellationToken ct,bool preview=false)
    {
        var filter=Filter(w,h,info.Alpha,info.Deep&&!preview);
        await tools.Encode([..Input(source),"-map",$"0:{info.Track}","-map_metadata","-1","-frames:v","1",
            "-vf",filter,"-c:v","png","-compression_level","4","-threads","3","-f","image2","-update","1",dest],ct).ConfigureAwait(false);
    }

    static void Discard(string path)
    {
        try{File.Delete(path);}catch(Exception ex) when(ex is IOException or UnauthorizedAccessException){}
    }

    static string TempPath(string folder,string suffix=".png")=>
        Path.Combine(folder,"Trinity-"+Guid.NewGuid().ToString("N")+suffix);

    public static Task<byte[]> PreviewAsync(string source,CancellationToken ct=default)=>Preview(Installed,source,ct);

    internal static Task<(byte[] Png, MediaInfo Info)> PreviewWithInfo(string source,CancellationToken ct) =>
        PreviewWithInfo(Installed,source,ct);

    internal static async Task<byte[]> Preview(MediaTools tools,string source,CancellationToken ct) =>
        (await PreviewWithInfo(tools,source,ct).ConfigureAwait(false)).Png;

    static async Task<(byte[] Png, MediaInfo Info)> PreviewWithInfo(MediaTools tools,string source,CancellationToken ct)
    {
        source=PathOnDisk(source);
        var info=await Inspect(tools,source,ct).ConfigureAwait(false);
        var ratio=Math.Min(1,2048.0/Math.Max(info.Width,info.Height));
        var file=TempPath(Path.GetTempPath());
        try{
            await Still(tools,source,file,info,Math.Max(1,(int)Math.Round(info.Width*ratio)),
                Math.Max(1,(int)Math.Round(info.Height*ratio)),ct,true).ConfigureAwait(false);
            return (await File.ReadAllBytesAsync(file,ct).ConfigureAwait(false),info);
        }finally{Discard(file);}
    }

    // The companion can only supply a completed image from this session, never a file path or a tool.
    public static async Task<byte[]> UpscalePngAsync(byte[] png,int factor,CancellationToken ct,string? engineRoot=null)
    {
        if(factor is not (2 or 4) || png.Length is <32 or >4194304 ||
            !png.AsSpan(0,8).SequenceEqual(new byte[]{137,80,78,71,13,10,26,10}) ||
            !png.AsSpan(12,4).SequenceEqual("IHDR"u8) ||
            BinaryPrimitives.ReadUInt32BigEndian(png.AsSpan(16)) is 0 or >768 ||
            BinaryPrimitives.ReadUInt32BigEndian(png.AsSpan(20)) is 0 or >768)
            throw new TrinityException("Choose 2× or 4× for a completed companion picture.");
        var tools=engineRoot==null?Installed:new MediaTools(engineRoot);
        string src=TempPath(Path.GetTempPath()),dst=TempPath(Path.GetTempPath());
        try{
            await using(var stream=new FileStream(src,FileMode.CreateNew,FileAccess.Write,FileShare.None,65536,true))
                await stream.WriteAsync(png,ct).ConfigureAwait(false);
            await Render(tools,src,dst,factor,false,null,ct).ConfigureAwait(false);
            return await File.ReadAllBytesAsync(dst,ct).ConfigureAwait(false);
        }finally{Discard(src);Discard(dst);}
    }

    public static Task RunAsync(string input,string output,int scale,bool useAi,
        IProgress<(double Fraction,string Detail)>? progress,CancellationToken ct)=>
        Render(Installed,input,output,scale,useAi,progress,ct);

    internal static async Task Render(MediaTools tools,string input,string output,int scale,bool useAi,
        IProgress<(double Fraction,string Detail)>? progress,CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        input=PathOnDisk(input);
        output=PathOnDisk(output);
        if(File.Exists(output) || input.Equals(output,StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("Choose a new filename. The original will be kept.");
        progress?.Report((0.01,"Checking the original…"));
        await using var locked=new FileStream(input,FileMode.Open,FileAccess.Read,FileShare.Read,4096,true);
        var info=await Inspect(tools,input,ct).ConfigureAwait(false);
        string ext=info.Video?".mp4":".png";
        if(!Path.GetExtension(output).Equals(ext,StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("Choose a new "+ext+" file.");
        if(scale is not (2 or 4) || scale>MaxScale(info,useAi))
            throw new TrinityException("This size or method is unavailable. Try 2× Lanczos or a smaller source.");
        int w=info.Width*scale,h=info.Height*scale;
        long reserve=info.Video?Math.Max(64L<<20,locked.Length):Math.Max(32L<<20,(long)w*h*(info.Deep?10:6));
        if(new DriveInfo(Path.GetPathRoot(output)!).AvailableFreeSpace<reserve)
            throw new TrinityException("Free some disk space and try again.");
        var folder=Path.GetDirectoryName(output)!;
        var pending=TempPath(folder,ext);
        try {
            if(info.Video){
                progress?.Report((0.05,"Enlarging video…"));
                string[] sound=info.Audio switch{
                    ""=>["-an"],"aac"=>["-map","0:a:0","-c:a","copy"],
                    _=>["-map","0:a:0","-c:a","aac","-b:a","256k"]};
                await tools.Encode([..Input(input),"-map",$"0:{info.Track}",..sound,"-map_metadata","-1","-map_chapters","-1",
                    "-vf",$"scale={w}:{h}:flags=lanczos+accurate_rnd,format=yuv420p",
                    "-c:v","libx264","-preset","fast","-crf","16","-threads","6",
                    "-fps_mode","passthrough","-movflags","+faststart","-f","mp4",pending],ct,
                    seconds=>progress?.Report((.05+.88*Math.Clamp(seconds/Math.Max(info.Seconds,1),0,1),"Enlarging video…"))).ConfigureAwait(false);
            }else if(useAi){
                progress?.Report((.06,"Preparing Real-ESRGAN…"));
                string clean=TempPath(folder),large=TempPath(folder);
                await Gpu.WaitAsync(ct).ConfigureAwait(false);
                try{
                    await Still(tools,input,clean,info,info.Width,info.Height,ct,true).ConfigureAwait(false);
                    progress?.Report((.2,"Adding detail with Real-ESRGAN…"));
                    await tools.SuperResolve(clean,scale==4?pending:large,ct).ConfigureAwait(false);
                    if(scale==2){
                        progress?.Report((.8,"Finishing the 2× image…"));
                        var ai=await Inspect(tools,large,ct).ConfigureAwait(false);
                        if(ai.Width!=info.Width*4 || ai.Height!=info.Height*4)
                            throw new TrinityException("Unexpected AI output size.");
                        await Still(tools,large,pending,ai,w,h,ct).ConfigureAwait(false);
                    }
                }finally{Gpu.Release();Discard(large);Discard(clean);}
            }else{
                progress?.Report((.24,"Enlarging with Lanczos…"));
                await Still(tools,input,pending,info,w,h,ct).ConfigureAwait(false);
            }
            progress?.Report((.95,"Checking the finished copy…"));
            var result=await Inspect(tools,pending,ct).ConfigureAwait(false);
            if(result.Width!=w || result.Height!=h || (info.Alpha && !result.Alpha) ||
               (info.Audio!="" && result.Audio=="") || (info.Video && info.Frames>0 && info.Frames!=result.Frames) ||
               (info.Video && info.Seconds>0 && Math.Abs(info.Seconds-result.Seconds)>.25))
                throw new TrinityException("The copy failed verification. Your original is unchanged.");
            ct.ThrowIfCancellationRequested();
            File.Move(pending,output,false);
            progress?.Report((1,"Ready"));
        }finally{Discard(pending);}
    }
}
