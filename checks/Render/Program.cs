using Trinity.Engine;
using System.Security.Cryptography;

static void Check(bool condition,string label){if(!condition)throw new InvalidOperationException(label);}
static async Task Reject(Func<Task> call){
    try{await call();throw new Exception("Expected rejection.");}catch(TrinityException){}
}
var folder=Directory.CreateTempSubdirectory("Trinity-render-checks-");
var engine=new Renderer();
var progress=new Reporter();
using var timeout=new CancellationTokenSource(TimeSpan.FromMinutes(12));
var ct=timeout.Token;
string F(string name)=>Path.Combine(folder.FullName,name);
var tools=new MediaTools(Installation.MediaRoot);
async Task<RenderResult> Render(RenderPlan plan)=>await engine.Run(plan,folder.FullName,progress,ct);
var baseline=new RenderPlan("text-to-image","A tiny turquoise observatory on a hill under a sky of stars, gouache illustration",
    Width:512,Height:320,Seed:84,Steps:12);
foreach(var invalid in new[]{baseline with{Prompt="-flag"},baseline with{Prompt=" "},baseline with{Width=0},
    baseline with{Steps=0},baseline with{Guidance=double.NaN},baseline with{Seed=-1},
    baseline with{Mode="image-to-image"},baseline with{Mode="other"},baseline with{Mask=[1]},
    baseline with{Style="Unknown"},baseline with{Sampler="Unknown"},baseline with{Prompt="has <tag>"},
    new RenderPlan("image-to-video",Source:"x",Treatment:"Push in",Frames:600,Width:1920,Height:1080){Loop=true},
    new RenderPlan("video-to-video",Source:"x",Treatment:"Noir"){Amount=0},
    new RenderPlan("image-to-video",Source:"x"){Audio=Sound.Track}})
    await Reject(()=>Render(invalid));
try{await engine.Run(baseline,folder.FullName,progress,new CancellationToken(true));throw new Exception("Not cancelled");}
catch(OperationCanceledException){}
RenderPlan.ValidateSize(1536,64,false);
RenderPlan.ValidateSize(1920,1080,true);
await Reject(()=>{RenderPlan.ValidateSize(1920,1088,true);return Task.CompletedTask;});
await Reject(()=>{RenderPlan.ValidateSize(1920,1080,false);return Task.CompletedTask;});
try{await engine.FramingPreview(F("missing.png"),912,576,true,new CancellationToken(true));throw new Exception("Preview ignored cancellation.");}
catch(OperationCanceledException){}
Check(!folder.EnumerateFileSystemInfos().Any(),"early work");
var recipeFile=F("recipe.trinity.json");
foreach(var sample in new[]{
    baseline with{Model="fixture.safetensors"},
    baseline with{Model="fixture.safetensors",Style="Watercolor",Enhance=true,Seamless=true,Sampler="Heun"},
    baseline with{Mode="image-to-image",Source="never-store-this",Model="fixture.safetensors"},
    new RenderPlan("image-to-video",Source:"never-store-this",Treatment:"Hold",Seed:0),
    new RenderPlan("video-to-video",Source:"never-store-this",Treatment:"Warm film",Seed:0)
}){
    var recipe=Recipe.From(sample);
    recipe.Save(recipeFile);
    Check(!File.ReadAllText(recipeFile).Contains("never-store-this") && Recipe.Read(recipeFile)==recipe,"round trip");
    await Reject(()=>{recipe.Save(recipeFile);return Task.CompletedTask;});
    File.Delete(recipeFile);
}
var valid=Recipe.From(baseline with{Model="fixture.safetensors"});
valid.Save(recipeFile);
string body=File.ReadAllText(recipeFile);
foreach(string broken in new[]{body.Replace("{","{\"Source\":\"invalid\","),body.Replace("{","{\"Seed\":4,"),
    body.Replace("fixture.safetensors","../bad.safetensors"),body.Replace("fixture.safetensors",""),"null","{}",new string(' ',70000)}){
    File.WriteAllText(recipeFile,broken);
    await Reject(()=>Task.FromResult(Recipe.Read(recipeFile)));
}
File.Delete(recipeFile);
if(args is ["--samples",var into]){await Samples(into);return;}
Console.WriteLine("PASS offline validation, portable recipes, no-overwrite and cancellation.");
if(!args.Contains("--media")){folder.Delete();return;}
foreach(var ext in new[]{"wav","mp3","m4a","flac"}){
    string file=F("sample."+ext);
    await tools.Encode(["-f","lavfi","-i","sine=f=522:duration=1",file],ct);
    Check(await Soundtrack.Check(tools,file,ct) is >.9 and <1.2,"audio duration "+ext);
}
Console.WriteLine("PASS WAV, MP3, M4A and FLAC soundtracks.");
// The child can spend seconds between progress writes. Cancellation must not have to
// wait for the next line, and a cancelled producer must not be reported as a tool failure.
using(var stop=new CancellationTokenSource()){
    var started=new TaskCompletionSource(TaskCreationOptions.RunContinuationsAsynchronously);
    var encoding=tools.Encode(["-stats_period","0.2","-re","-f","lavfi","-i","color=s=64x64:r=10:d=8",
        "-f","null","-"],stop.Token,_=>started.TrySetResult());
    await started.Task.WaitAsync(TimeSpan.FromSeconds(5));
    var timer=System.Diagnostics.Stopwatch.StartNew();
    stop.Cancel();
    try{await encoding;throw new Exception("Cancellation did not stop the encoder.");}
    catch(OperationCanceledException) when(stop.IsCancellationRequested){}
    Check(timer.Elapsed<TimeSpan.FromSeconds(3),"prompt process cancellation");
    Console.WriteLine($"PASS live encoder cancellation in {timer.ElapsedMilliseconds} ms.");
}
// Fit retains all four red edges. Fill crops only the edges outside the requested frame.
foreach(var (width,height) in new[]{(320,272),(272,320),(272,272),(320,320)})
foreach(bool fit in new[]{true,false}){
    var edit=baseline with{Mode="image-to-image",Width=width,Height=height,Fit=fit};
    var filter=Renderer.StillFilter(edit,320,320)+$",crop={width}:{height}";
    var path=F("framing.rgb");
    await tools.Encode(["-f","lavfi","-i","color=white:s=272x272,drawbox=color=red:t=8",
        "-vf",filter,"-frames:v","1","-pix_fmt","rgb24","-f","rawvideo",path],ct);
    var rgb=File.ReadAllBytes(path);
    File.Delete(path);
    Check(rgb.Length==width*height*3,"requested output size");
    bool Red(int x,int y){
        int i=(y*width+x)*3;
        return rgb[i]>200 && rgb[i+1]<50 && rgb[i+2]<50;
    }
    int cx=width/2,cy=height/2;
    int dx=(fit?Math.Min(cx,cy):cx)-4,dy=(fit?Math.Min(cx,cy):cy)-4;
    bool sides=fit || width>=height,ends=fit || height>=width;
    Check(Red(cx-dx,cy)==sides && Red(cx+dx,cy)==sides,"left and right edges");
    Check(Red(cx,cy-dy)==ends && Red(cx,cy+dy)==ends,"top and bottom edges");
    Check(rgb[3*(cy*width+cx)+1]>200 && (fit && width!=height?rgb[0]<10:Red(0,0)),"center and margins");
}
Console.WriteLine("PASS Fit and Fill on landscape, portrait, square and unpadded model frames.");
await tools.Encode(["-f","lavfi","-i","testsrc2=s=240x160:r=12:d=1","-f","lavfi","-i","sine=frequency=440:duration=1",
    "-c:v","libx264","-threads","2","-pix_fmt","yuv420p","-c:a","aac","-shortest",F("clip.mp4")],ct);
{
    var prior=Directory.GetDirectories(Path.GetTempPath(),"Trinity-proof-*");
    var source=F("square.png");
    await tools.Encode(["-f","lavfi","-i","color=white:s=288x288,drawbox=color=red:t=12",
        "-frames:v","1","-c:v","png",source],ct);
    // A valid synthetic PNG tEXt comment, including its length and CRC, inserted after IHDR.
    byte[] picture=File.ReadAllBytes(source);
    byte[] original=[..picture[..33],0,0,0,26,.."tEXtComment\0Fixture annotation"u8,0x30,0xB3,0xE0,0x31,..picture[33..]];
    File.WriteAllBytes(source,original);
    async Task<byte[]> Rgb(string path,string filter){
        var raw=F("proof.rgb");
        await tools.Encode([..Upscaler.Input(path),"-vf",filter,"-frames:v","1","-pix_fmt","rgb24","-f","rawvideo",raw],ct);
        var pixels=File.ReadAllBytes(raw);
        File.Delete(raw);
        return pixels;
    }
    foreach(bool fit in new[]{true,false}){
        const int width=912,height=576;
        byte[] png=await engine.FramingPreview(source,width,height,fit,ct);
        Check(png.AsSpan().IndexOf("Fixture annotation"u8)<0,"framing strips PNG metadata");
        var preview=F("framed.png");
        File.WriteAllBytes(preview,png);
        var info=await Upscaler.Inspect(tools,preview,ct);
        Check(info is {Width:width, Height:height, Video:false},"exact requested framing size");
        var rgb=await Rgb(preview,"null");
        File.Delete(preview);
        var edit=baseline with{Mode="image-to-image",Source=source,Width=width,Height=height,Fit=fit};
        var rendered=await Rgb(source,Renderer.StillFilter(edit,960,576)+",crop=912:576");
        Check(rgb.Length==width*height*3 && rgb.SequenceEqual(rendered),"framing matches padded edit after center crop");
        bool Red(int x,int y){
            int i=3*(y*width+x);
            return rgb[i]>200 && rgb[i+1]<50 && rgb[i+2]<50;
        }
        if(fit){
            Check(rgb[0]<10 && rgb[3*(width-1)]<10 && Red(172,288) && Red(740,288) &&
                Red(456,4) && Red(456,572),"fit keeps all four edges between black bars");
        }else{
            Check(Red(4,288) && Red(908,288) && !Red(456,4) && !Red(456,572),"fill crops top and bottom without bars");
        }
    }
    foreach(var (width,height) in new[]{(56,512),(512,0),(913,576),(512,1544),(int.MaxValue,512)})
        await Reject(()=>engine.FramingPreview(source,width,height,true,ct));
    File.WriteAllText(F("damaged.png"),"Incomplete");
    foreach(var name in new[]{"damaged.png","missing.png","clip.mp4","unsupported.gif"})
        await Reject(()=>engine.FramingPreview(F(name),912,576,false,ct));
    File.Delete(F("damaged.png"));
    using(var cancel=new CancellationTokenSource()){
        var preview=engine.FramingPreview(source,912,576,false,cancel.Token);
        cancel.Cancel();
        try{await preview;throw new Exception("Framing did not stop.");}
        catch(OperationCanceledException) when(cancel.IsCancellationRequested){}
        using var unlocked=File.Open(source,FileMode.Open,FileAccess.Read,FileShare.None);
    }
    var camera=await engine.Proof(new RenderPlan("image-to-video",Source:source,Width:512,Height:320,
        Treatment:"Pan right",Fit:true),ct);
    Check(!camera.Before.SequenceEqual(camera.After),"moving camera has distinct endpoints");
    var grade=await engine.Proof(new RenderPlan("video-to-video",Source:F("clip.mp4"),Treatment:"Monochrome"),ct);
    Check(!grade.Before.SequenceEqual(grade.After),"grade changes the first frame");
    Check(original.SequenceEqual(File.ReadAllBytes(source)),"framing preserves source and metadata");
    File.Delete(source);
    Check(!Directory.GetDirectories(Path.GetTempPath(),"Trinity-proof-*").Except(prior).Any(),"proof cleanup");
    Console.WriteLine("PASS exact 912 × 576 Fit and Fill proofs, metadata, invalid files, cancellation, camera and grading.");
}
// Every accepted container opens, matches its own name and leaves its bytes alone.
await tools.Encode(["-f","lavfi","-i","color=red:s=1920x1080:d=1","-frames:v","1","-c:v","libwebp",F("still.webp")],ct);
await tools.Encode(["-f","lavfi","-i","testsrc2=s=160x240:r=4:d=1","-c:v","libvpx","-threads","2",F("sample.webm")],ct);
await tools.Encode(["-i",F("clip.mp4"),"-c","copy",F("sample.mov")],ct);
await tools.Encode(["-i",F("clip.mp4"),"-c","copy",F("sample.mkv")],ct);
foreach(var (name,w,h,video) in new[]{("still.webp",1920,1080,false),("sample.webm",160,240,true),("sample.mov",240,160,true),("sample.mkv",240,160,true)}){
    var original=File.ReadAllBytes(F(name));
    var info=await Upscaler.Inspect(tools,F(name),ct);
    Check(info.Width==w && info.Height==h && info.Video==video,"input "+name);
    if(video)Check((await engine.FramePreview(F(name),.5,ct)).Length>100,"frame preview "+name);
    Check(original.SequenceEqual(File.ReadAllBytes(F(name))),"unchanged source "+name);
}
Console.WriteLine("PASS WebP, WebM, MOV and MKV inputs.");
await engine.FrameAt(F("clip.mp4"),.5,F("shot.png"),ct);
await Reject(()=>engine.FrameAt(F("clip.mp4"),1,F("bad.png"),ct));
var before=SHA256.HashData(File.ReadAllBytes(F("shot.png")));
// A file another program holds open delays scratch removal. That must never change the outcome of the render.
foreach(string outcome in new[]{"success","cancel","failure"}){
    using var cancel=CancellationTokenSource.CreateLinkedTokenSource(ct);
    string? extra=null;FileStream? held=null;
    var observer=new Reporter(line=>{
        if(line!="Checking the result")return;
        extra=Path.Combine(folder.EnumerateDirectories(".work-*").Single().FullName,"held.txt");
        held=new FileStream(extra,FileMode.CreateNew,FileAccess.ReadWrite,FileShare.None);
        if(outcome=="cancel")cancel.Cancel();
        if(outcome=="failure")throw new IOException("test interruption");
    });
    var plan=new RenderPlan("image-to-video",Source:F("shot.png"),Width:240,Height:160,Frames:2);
    int count=folder.GetFiles("Trinity-*.mp4").Length;
    try{
        var result=await engine.Run(plan,folder.FullName,observer,cancel.Token);
        Check(outcome=="success" && result.CleanupPending && File.Exists(result.File),"completed render kept");
    }catch(OperationCanceledException) when(outcome=="cancel" && cancel.IsCancellationRequested){}
     catch(IOException ex) when(outcome=="failure" && ex.Message=="test interruption"){}
    Check(folder.GetFiles("Trinity-*.mp4").Length==count+(outcome=="success"?1:0),"only success publishes");
    Check(extra!=null && File.Exists(extra),"a held file survives");
    held!.Dispose();
    File.Delete(extra!);
    Directory.Delete(Path.GetDirectoryName(extra!)!);
}
Console.WriteLine("PASS incomplete cleanup preserves success, cancellation and failure.");
await tools.Encode(["-i",F("clip.mp4"),"-an","-c","copy","-f","mp4",F("disguised.m4a")],ct);
await Reject(()=>Soundtrack.Check(tools,F("disguised.m4a"),ct));
Console.WriteLine("PASS refused a silent movie renamed as audio.");
await Parallel.ForEachAsync(RenderPlan.Moves,new ParallelOptions{MaxDegreeOfParallelism=4},async(move,_)=>{
    bool loop=move is "Drift" or "Push in";
    var clip=await Render(new RenderPlan("image-to-video",Source:F("shot.png"),Width:320,Height:192,Frames:18,Fps:12,Treatment:move,Fit:move=="Hold"){
        Loop=loop,Travel=move=="Tilt up"?"Bold":"Gentle",Audio=move=="Pan left"?Sound.Score:move=="Pan right"?Sound.Track:Sound.Mute,Track=F("sample.mp3")});
    int frames=loop?34:18;
    Check(clip.Info.Frames==frames && Math.Abs(clip.Info.Seconds-frames/12d)<.09,"motion "+move);
    Check((clip.Info.Audio!="")==move.StartsWith("Pan"),"motion sound "+move);
    Console.WriteLine("PASS "+move);
});
await Parallel.ForEachAsync(RenderPlan.Grades.SelectMany(g=>new[]{(g,1.0,false),(g,.6,true)}),new ParallelOptions{MaxDegreeOfParallelism=4},async(t,_)=>{
    var (grade,amount,steady)=t;
    var sound=grade=="Soft fade"?Sound.Mute:grade=="Noir"?Sound.Track:Sound.Keep;
    var clip=await Render(new RenderPlan("video-to-video",Source:F("clip.mp4"),Treatment:grade){Amount=amount,Steady=steady,Audio=sound,Track=F("sample.wav")});
    Check(clip.Info.Frames==12 && (clip.Info.Audio!="")==(sound!=Sound.Mute),"grade "+grade);
    Console.WriteLine($"PASS {grade} {amount:P0}");
});
if(args.Contains("--ai")){
    var model=engine.Selected()??throw new Exception("No installed model selected");
    await Reject(()=>Render(baseline with{Model="missing"}));
    if(args.Contains("--large")){
        var high=await Render(baseline with{Model=model.FileName,Width=1024,Height=832,Steps=6,Negative="blur, noise"});
        Check(high.Info is {Width:1024,Height:832},"large pass");
        Console.WriteLine("PASS large two-stage render");
    }
    var first=await Render(baseline with{Model=model.FileName});
    var hash=SHA256.HashData(File.ReadAllBytes(first.File));
    var second=await Render(first.Plan with {Mode="image-to-image",Source=first.File,Seed=85,Width=360,Height=248,Steps=10,Strength=.45,Fit=true});
    Check(second.Info is {Width:360,Height:248} &&
        hash.SequenceEqual(SHA256.HashData(File.ReadAllBytes(first.File))),"image edit");
    Console.WriteLine("PASS SD 1.5 picture and edit.");
}
Renderer.ReleaseModel();
Check(before.SequenceEqual(SHA256.HashData(File.ReadAllBytes(F("shot.png"))))&&!folder.EnumerateDirectories().Any(),"original and scratch");
folder.Delete(true);
Console.WriteLine("PASS media.");
// Draws the small pictures in the Style, Color look and Camera move menus with Trinity itself.
async Task Samples(string into){
    Directory.CreateDirectory(into);
    string model=engine.Selected()?.FileName??"";
    async Task Small(string from,string filter,string name){
        using var run=System.Diagnostics.Process.Start(new System.Diagnostics.ProcessStartInfo(Path.Combine(Installation.MediaRoot,"bin","ffmpeg.exe"),
            ["-v","error","-y","-i",from,"-vf",filter+"scale=192:192:flags=lanczos","-frames:v","1","-update","1","-q:v","4",Path.Combine(into,name+".jpg")]){CreateNoWindow=true})!;
        await run.WaitForExitAsync(ct);
        Check(run.ExitCode==0,name);
    }
    string plain=Path.Combine(into,Styles.None+".jpg");
    foreach(string style in Styles.Names.Where(n=>!File.Exists(Path.Combine(into,n+".jpg")))){
        var made=await Render(new("text-to-image","a cottage beside a calm lake, mountains behind, evening light",Width:512,Height:512,Seed:21,Steps:20){Model=model,Style=style,Enhance=style!=Styles.None});
        await Small(made.File,"",style);
    }
    foreach(string look in RenderPlan.Grades)await Small(plain,Renderer.Grade(look)+",",look);
    folder.Delete(true);
    Console.WriteLine("Samples saved.");
}
sealed class Reporter(Action<string>? observe=null):IProgress<RenderProgress>{
    public void Report(RenderProgress step){observe?.Invoke(step.Stage);}
}
