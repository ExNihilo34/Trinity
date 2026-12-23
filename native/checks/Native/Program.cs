using TrinityNative.Core;
using System.Security.Cryptography;

static void Check(bool condition,string label){if(!condition)throw new InvalidOperationException(label);}
static async Task Reject(Func<Task> call){
    try{await call();throw new Exception("Expected rejection.");}catch(TrinityException){}
}
var folder=Directory.CreateTempSubdirectory("Trinity-Native-v2.0.0-");
var engine=new NativeRender();
var progress=new Reporter();
using var timeout=new CancellationTokenSource(TimeSpan.FromMinutes(12));
var ct=timeout.Token;
string F(string name)=>Path.Combine(folder.FullName,name);
var tools=new MediaTools(MediaTools.Installed);
async Task<NativeResult> Render(NativePlan plan)=>await engine.Run(plan,folder.FullName,progress,ct);
var baseline=new NativePlan("text-to-image","A tiny turquoise observatory on a hill under a sky of stars, gouache illustration",
    Width:512,Height:320,Seed:84,Steps:12);
foreach(var invalid in new[]{baseline with{Prompt="-flag"},baseline with{Prompt=" "},baseline with{Width=0},
    baseline with{Steps=0},baseline with{Guidance=double.NaN},baseline with{Seed=-1},
    baseline with{Mode="image-to-image"},baseline with{Mode="other"}})
    await Reject(()=>Render(invalid));
try{await engine.Run(baseline,folder.FullName,progress,new CancellationToken(true));throw new Exception("Not cancelled");}
catch(OperationCanceledException){}
Check(!folder.EnumerateFileSystemInfos().Any(),"early work");
var recipeFile=F("recipe.trinity.json");
foreach(var sample in new[]{
    baseline with{Model="fixture.safetensors"},
    baseline with{Mode="image-to-image",Source="never-store-this",Model="fixture.safetensors"},
    new NativePlan("image-to-video",Source:"never-store-this",Treatment:"Hold",Seed:0),
    new NativePlan("video-to-video",Source:"never-store-this",Treatment:"Warm film",Seed:0)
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
Console.WriteLine("PASS offline validation, portable recipes, no-overwrite and cancellation.");
if(!args.Contains("--media")){folder.Delete();return;}
await tools.Encode(["-f","lavfi","-i","testsrc2=s=240x160:r=12:d=1","-f","lavfi","-i","sine=frequency=440:duration=1",
    "-c:v","libx264","-threads","2","-pix_fmt","yuv420p","-c:a","aac","-shortest",F("clip.mp4")],ct);
await engine.FrameAt(F("clip.mp4"),.5,F("shot.png"),ct);
await Reject(()=>engine.FrameAt(F("clip.mp4"),1,F("bad.png"),ct));
var before=SHA256.HashData(File.ReadAllBytes(F("shot.png")));
foreach(var move in NativePlan.Moves){
    var clip=await Render(new NativePlan("image-to-video",Source:F("shot.png"),Width:320,Height:192,Frames:18,Fps:12,Treatment:move,Fit:move=="Hold"));
    Check(clip.Info.Frames==18 && Math.Abs(clip.Info.Seconds-1.5)<.06 && clip.Job.PrivateSource,"motion");
    Console.WriteLine("PASS "+move);
}
foreach(var grade in NativePlan.Grades){
    bool sound=grade!="Soft fade";
    var clip=await Render(new NativePlan("video-to-video",Source:F("clip.mp4"),Treatment:grade,KeepAudio:sound));
    Check(clip.Info.Frames==12 && (clip.Info.Audio!="")==sound,"grade");
    Console.WriteLine("PASS "+grade);
}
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
    Check(second.Job.PrivateSource && second.Job.Width==360 && second.Job.Height==248 &&
        hash.SequenceEqual(SHA256.HashData(File.ReadAllBytes(first.File))),"image edit");
    Console.WriteLine("PASS native SD 1.5 and private refinement. "+first.File+" "+second.File);
}
Check(before.SequenceEqual(SHA256.HashData(File.ReadAllBytes(F("shot.png"))))&&!folder.EnumerateDirectories().Any(),"original and scratch");
Console.WriteLine("PASS native media. "+folder.FullName);
sealed class Reporter:IProgress<string>{public void Report(string text)=>Console.WriteLine(text);}
