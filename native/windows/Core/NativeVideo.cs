using System.Buffers.Binary;
using System.IO;

namespace TrinityNative.Core;

internal sealed partial class NativeRender
{
    static string MotionFilter(NativePlan p)
    {
        int frames=p.Frames;
        string t=$"on/{frames-1}";
        string zoom=p.Treatment switch{
            "Push in"=>"1+0.18*"+t,"Pull back"=>"1.18-0.18*"+t,"Hold"=>"1",_=>"1.18"
        };
        string x=p.Treatment switch{
            "Pan left"=>"(iw-iw/zoom)*(1-"+t+")","Pan right"=>"(iw-iw/zoom)*"+t,_=>"(iw-iw/zoom)/2"
        };
        return Frame(p.Width,p.Height,p.Fit)+",scale=iw*2:ih*2:flags=bicubic,"+
            $"zoompan=z='{zoom}':x='{x}':y='(ih-ih/zoom)/2':d={frames}:s={p.Width}x{p.Height}:fps={p.Fps},setsar=1";
    }

    internal static string Grade(string name)=>name switch{
        "Cool shadows"=>"colorbalance=rs=-0.08:bs=0.16:bm=0.06",
        "Warm film"=>"colorbalance=rm=0.10:bm=-0.08:rh=0.05,eq=saturation=1.08",
        "Monochrome"=>"hue=s=0,eq=contrast=1.07",
        "High contrast"=>"eq=contrast=1.22:saturation=1.12",
        "Soft fade"=>"eq=contrast=0.86:brightness=0.04:saturation=0.8",
        _=>throw new TrinityException("Choose a named color treatment.")
    };

    async Task Movie(NativePlan p,MediaInfo media,string result,IProgress<string> progress,CancellationToken ct)
    {
        if(media.Video && (media.Width%2!=0 || media.Height%2!=0 || (long)media.Width*media.Height>33177600))
            throw new TrinityException("Choose an even-sized SDR video up to 8K.");
        string[] sound=media.Audio!="" && p.KeepAudio
            ?["-map","0:a:0","-c:a",media.Audio=="aac"?"copy":"aac"]:["-an"];
        string[] count=p.Motion?["-frames:v",p.Frames.ToString()]:[];
        double duration=p.Motion?(double)p.Frames/p.Fps:media.Seconds;
        string stage=p.Motion?"Moving the camera":"Grading the video";
        progress.Report(stage+"…");
        await tools.Encode([..Upscaler.Input(p.Source!),"-map",$"0:{media.Track}",..sound,
            "-map_metadata","-1","-map_chapters","-1","-vf",(p.Motion?MotionFilter(p):Grade(p.Treatment))+",format=yuv420p",
            ..count,"-fps_mode","passthrough","-c:v","libx264","-preset","fast","-crf","17","-threads","5",
            "-movflags","+faststart","-f","mp4",result],ct,seconds=>{
                if(duration>0)progress.Report($"{stage}  ·  {Math.Clamp(seconds/duration,0,.99):P0}");
            });
    }

    // Framing is independent of prompts, model availability and the editing strength.
    internal async Task<byte[]> FramingPreview(string source,int width,int height,bool fit,CancellationToken ct,MediaStamp? expected=null)
    {
        ct.ThrowIfCancellationRequested();
        NativePlan.ValidateSize(width,height,false);
        if(string.IsNullOrWhiteSpace(source) || Path.GetExtension(source).ToLowerInvariant() is not (".png" or ".jpg" or ".jpeg"))
            throw new TrinityException("Choose a PNG or JPEG picture to preview the framing.");
        if(!HasMedia)throw new TrinityException("Restore Trinity’s FFmpeg and FFprobe tools to preview the framing.");
        using var limit=CancellationTokenSource.CreateLinkedTokenSource(ct);
        limit.CancelAfter(TimeSpan.FromSeconds(30));
        try{
            using var held=LockSource(source,expected);
            var media=await Upscaler.Inspect(tools,source,limit.Token).ConfigureAwait(false);
            if(media.Video)throw new TrinityException("Choose a still picture to preview the framing.");
            return await PreviewPng(source,media.Track,StillFrame(width,height,fit),limit.Token,(width,height))
                .ConfigureAwait(false);
        }catch(OperationCanceledException) when(!ct.IsCancellationRequested){
            throw new TrinityException("Framing took too long. Try a smaller source picture.");
        }catch(Exception ex) when(ex is IOException or UnauthorizedAccessException){
            ct.ThrowIfCancellationRequested();
            throw new TrinityException("Can’t preview this picture. Check the file and free disk space, then try again.");
        }
    }

    async Task<byte[]> PreviewPng(string source,int track,string filter,CancellationToken ct,
        (int Width,int Height)? expected=null)
    {
        ct.ThrowIfCancellationRequested();
        var scratch=Directory.CreateTempSubdirectory("Trinity-proof-");
        string path=Path.Combine(scratch.FullName,"frame.png");
        try{
            await tools.Encode([..Upscaler.Input(source),"-map",$"0:{track}","-vf",filter,..Png(path)],ct)
                .ConfigureAwait(false);
            using var output=LockSource(path);
            if(output.Length is <45 or >16777216)throw new TrinityException("This frame cannot be previewed.");
            byte[] png=new byte[output.Length];
            await output.ReadExactlyAsync(png,ct).ConfigureAwait(false);
            ct.ThrowIfCancellationRequested();
            if(BinaryPrimitives.ReadUInt64BigEndian(png)!=0x89504E470D0A1A0AUL ||
                !png.AsSpan(12,4).SequenceEqual("IHDR"u8) || !png.AsSpan(png.Length-8,4).SequenceEqual("IEND"u8))
                throw new TrinityException("The preview is incomplete. Try opening the source again.");
            int width=BinaryPrimitives.ReadInt32BigEndian(png.AsSpan(16));
            int height=BinaryPrimitives.ReadInt32BigEndian(png.AsSpan(20));
            if(width is <1 or >1536 || height is <1 or >1536 || expected.HasValue && expected.Value!=(width,height))
                throw new TrinityException("The preview has an unexpected size. Check your output dimensions.");
            return png;
        }finally{
            File.Delete(path);
            scratch.Delete();
        }
    }

    // Reuse the export filters at both ends of a two-frame move. Work does not depend on clip length.
    internal async Task<(byte[] Before,byte[] After)> Proof(NativePlan plan,CancellationToken ct)
    {
        plan.Validate();
        if(plan.Still)throw new TrinityException("Select a camera move or video grade first.");
        using var locked=LockSource(plan.Source!,plan.ExpectedSource);
        var media=await Upscaler.Inspect(tools,plan.Source!,ct);
        if(media.Video==plan.Motion)throw new TrinityException("Check the source type.");
        Task<byte[]> RenderFrame(bool after){
            string filter=plan.Motion?MotionFilter(plan with{Frames=2})+(after?@",select=eq(n\,1)":""):
                after?Grade(plan.Treatment):"null";
            filter+=",format=yuv420p,scale='min(1440,iw)':'min(1440,ih)':force_original_aspect_ratio=decrease:flags=lanczos";
            return PreviewPng(plan.Source!,media.Track,filter,ct);
        }
        return (await RenderFrame(false),await RenderFrame(true));
    }

    // Seek a local MP4 and stage the exact full-resolution frame before a user chooses to save it.
    internal async Task FrameAt(string source,double seconds,string output,CancellationToken ct)
    {
        using var input=LockSource(source);
        var media=await Upscaler.Inspect(tools,source,ct);
        if(!media.Video || !double.IsFinite(seconds) || seconds<0 || seconds>=media.Seconds ||
            !Path.GetExtension(output).Equals(".png",StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("Choose a time inside the video and a new PNG name.");
        string temp=Path.Combine(Path.GetDirectoryName(output)!,".frame-"+Guid.NewGuid().ToString("N")+".png");
        try{
            await tools.Encode(["-ss",Decimal(seconds),..Upscaler.Input(source),"-map",$"0:{media.Track}",..Png(temp)],ct);
            var still=await Upscaler.Inspect(tools,temp,ct);
            if(still.Width!=media.Width || still.Height!=media.Height)throw new TrinityException("The captured frame has an unexpected size.");
            ct.ThrowIfCancellationRequested();
            File.Move(temp,output,false);
        }finally{if(File.Exists(temp))File.Delete(temp);}
    }
}
