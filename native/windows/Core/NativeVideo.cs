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

    // Reuse the export filters at both ends of a two-frame move. Work does not depend on clip length.
    internal async Task<(byte[] Before,byte[] After)> Proof(NativePlan plan,CancellationToken ct)
    {
        plan.Validate();
        if(plan.Still)throw new TrinityException("Select a camera move or video grade first.");
        using var locked=LockSource(plan.Source!);
        var media=await Upscaler.Inspect(tools,plan.Source!,ct);
        if(media.Video==plan.Motion)throw new TrinityException("Check the source type.");
        string id=Guid.NewGuid().ToString("N");
        async Task<byte[]> RenderFrame(bool after){
            var path=Path.Combine(Path.GetTempPath(),$"Trinity-proof-{id}-{after}.png");
            try{
                string filter=plan.Motion?MotionFilter(plan with{Frames=2})+(after?@",select=eq(n\,1)":""):
                    after?Grade(plan.Treatment):"null";
                filter+=",format=yuv420p,scale='min(1440,iw)':'min(1440,ih)':force_original_aspect_ratio=decrease:flags=lanczos";
                await tools.Encode([..Upscaler.Input(plan.Source!),"-map",$"0:{media.Track}","-vf",filter,..Png(path)],ct);
                var size=new FileInfo(path);
                if(!size.Exists || size.Length is <16 or >16777216)
                    throw new TrinityException("This frame cannot be previewed.");
                return await File.ReadAllBytesAsync(path,ct);
            }finally{if(File.Exists(path))File.Delete(path);}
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
