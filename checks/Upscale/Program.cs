using System.Security.Cryptography;
using Trinity.Engine;

internal static class Checks
{
    static void Check(bool ok,string message) {
        if(!ok)throw new InvalidOperationException(message);
    }
    static async Task Reject(Func<Task> test){
        try{await test();}catch(TrinityException){return;}
        throw new InvalidOperationException("Unsafe request accepted");
    }

    sealed class Track(CancellationTokenSource? stop=null):IProgress<(double Fraction,string Detail)>{
        internal double Last;
        public void Report((double Fraction,string Detail) step){
            Check(step.Fraction>=0 && step.Fraction<=1 && step.Detail.Length>0,"Invalid progress");
            Last=step.Fraction;
            if(stop!=null && Last>.05 && Last<.95)stop.Cancel();
        }
    }
    static async Task Main(string[] args){
        string release=Installation.MediaRoot;
        var tools=new MediaTools(release);
        string qa=Path.Combine(Path.GetTempPath(),"Trinity-upscale-checks");
        string dir=Directory.CreateDirectory(Path.Combine(qa,"test-"+Guid.NewGuid().ToString("N"))).FullName;
        string F(string leaf)=>Path.Combine(dir,leaf);
        using var limit=new CancellationTokenSource(TimeSpan.FromMinutes(10));
        var ct=limit.Token;
        Task<MediaInfo> Inspect(string name)=>Upscaler.Inspect(tools,F(name),ct);
        async Task Make(string src,string dst,int factor,bool ai=false) {
            var tracker=new Track();
            var before=SHA256.HashData(await File.ReadAllBytesAsync(F(src),ct));
            var meta=await Inspect(src);
            await Upscaler.Render(tools,F(src),F(dst),factor,ai,tracker,ct);
            var scaled=await Inspect(dst);
            Check(tracker.Last==1 && scaled.Width==meta.Width*factor && scaled.Height==meta.Height*factor,"Dimensions");
            var after=SHA256.HashData(await File.ReadAllBytesAsync(F(src),ct));
            Check(before.SequenceEqual(after),"Input modified");
            Check((await Upscaler.Preview(tools,F(dst),ct)).Length>=100,"Missing comparison image");
            Console.WriteLine($"PASS {src} to {dst} / {scaled.Width} x {scaled.Height}, {scaled.Frames} frames, {scaled.Audio}");
        }
        Check(Upscaler.MaxScale(new(4096,4096,false,false),false)==2,"2x boundary");
        Check(Upscaler.MaxScale(new(4097,4096,false,false),false)==0,"Over limit");
        Check(Upscaler.MaxScale(new(1920,1080,true,false),false)==4,"8K");
        Check(Upscaler.MaxScale(new(3840,2160,true,false),false)==2,"4K");
        Check(Upscaler.MaxScale(new(640,360,true,false),true)==0,"AI movie denied");
        Check(Upscaler.MaxScale(new(256,256,false,true),true)==0,"AI alpha denied");
        Check(Upscaler.MaxScale(new(3000,2000,false,false),true)==0,"AI intermediate limit");
        Check(Upscaler.MaxScale(new(int.MaxValue,9,false,false),false)==0,"Extreme dimensions");
        string alpha="alpha 50%.png";
        await tools.Encode(["-f","lavfi","-i","color=red@0.5:s=32x16:d=1,format=rgba","-frames:v","1","-f","image2","-update","1",F(alpha)],ct);
        await Make(alpha,"alpha4.png",4);
        await tools.Encode(["-i",F("alpha4.png"),"-frames:v","1","-pix_fmt","rgba","-f","rawvideo",F("rgba.bin")],ct);
        var raw=await File.ReadAllBytesAsync(F("rgba.bin"),ct);
        Check(raw.Length==128*64*4 && raw[0]>248 && raw[1]<5 && raw[2]<5 && raw[3]>=125 && raw[3]<=129,"Unexpected alpha");
        await tools.Encode(["-f","lavfi","-i","testsrc=size=72x48:rate=1","-frames:v","1","-pix_fmt","yuvj444p",F("pattern.jpg")],ct);
        var bytes=await File.ReadAllBytesAsync(F("pattern.jpg"),ct);
        byte[] exif=Convert.FromHexString("FFE1002245786966000049492A0008000000010012010300010000000600000000000000");
        await File.WriteAllBytesAsync(F("portrait.jpg"),[..bytes[..2],..exif,..bytes[2..]],ct);
        Check((await Inspect("portrait.jpg")) is {Width:48,Height:72},"EXIF");
        await Make("portrait.jpg","portrait2.png",2);
        await Reject(()=>Make(alpha,alpha,2));
        await Reject(()=>Make(alpha,"alpha4.png",4));
        await Reject(()=>Make(alpha,"wrong.png",3));
        await Reject(()=>Make(alpha,"alphaAI.png",2,true));
        await File.WriteAllTextAsync(F("not.png"),"not a PNG",ct);
        await Reject(()=>Inspect("not.png"));
        await Reject(()=>Upscaler.UpscalePngAsync([0,1,2],4,ct,release));
        await tools.Encode(["-f","lavfi","-i","testsrc2=s=160x96:r=12:d=1","-f","lavfi","-i","sine=frequency=440:duration=1",
            "-c:v","libx264","-threads","2","-pix_fmt","yuv420p","-c:a","aac","-shortest",F("clip.mp4")],ct);
        await Make("clip.mp4","movie4.mp4",4);
        var video=await Inspect("movie4.mp4");
        Check(video.Video && video.Audio=="aac" && video.Frames==12 && Math.Abs(video.Seconds-1)<.05,"Audio or duration changed");
        await tools.Encode(["-display_rotation","90","-i",F("clip.mp4"),"-an","-c:v","copy",F("rotated.mp4")],ct);
        Check((await Inspect("rotated.mp4")) is {Width:96,Height:160,Audio:""},"Display rotation");
        await Make("rotated.mp4","silent2.mp4",2);
        using(var stop=new CancellationTokenSource()){
            try{
                await Upscaler.Render(tools,F("clip.mp4"),F("abort.mp4"),4,false,new Track(stop),stop.Token);
                throw new InvalidOperationException("Cancellation ignored");
            }catch(OperationCanceledException){}
            Check(!File.Exists(F("abort.mp4")) && !Directory.EnumerateFiles(dir,"Trinity-*").Any(),"Unfinished export left a file");
        }
        Console.WriteLine("PASS rejection, cancellation, original bytes, audio, rotation, alpha and size limits");
        if(args.Contains("--large")){
            await tools.Encode(["-f","lavfi","-i","testsrc2=s=1920x1080:r=4:d=0.5","-c:v","libx264","-threads","4",
                "-pix_fmt","yuv420p",F("fullhd.mp4")],ct);
            await Make("fullhd.mp4","eightk.mp4",4);
            Check((await Inspect("eightk.mp4")) is {Width:7680,Height:4320,Frames:2},"8K size");
            await tools.Encode(["-f","lavfi","-i","testsrc=s=1024x768:r=1:d=1","-frames:v","1","-pix_fmt","rgb48be",
                "-f","image2","-update","1",F("sixteen.png")],ct);
            await Make("sixteen.png","deep4.png",4);
            Check((await Inspect("deep4.png")).Deep,"16-bit PNG lost precision");
        }
        if(args.Contains("--ai")){
            await tools.Encode(["-f","lavfi","-i","mandelbrot=s=256x176:r=1","-frames:v","1","-pix_fmt","rgb24","-f","image2","-update","1",F("source.png")],ct);
            await Make("source.png","picture-ai4.png",4,true);
            await Make("source.png","picture-ai2.png",2,true);
            await Make("source.png","picture-classic4.png",4);
            var aiBytes=await File.ReadAllBytesAsync(F("picture-ai4.png"),ct);
            var classicBytes=await File.ReadAllBytesAsync(F("picture-classic4.png"),ct);
            Check(!aiBytes.SequenceEqual(classicBytes),"AI mismatch");
        }
        Directory.Delete(dir,true);
        Console.WriteLine("PASS enlargement.");
    }
}
