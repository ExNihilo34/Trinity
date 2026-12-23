using System.Globalization;
using System.IO;
using System.Security.Cryptography;

namespace TrinityNative.Core;

// This contract has no service URLs, helper policy, upload IDs or scripts.
internal sealed record NativePlan(
    string Mode, string Prompt="", string Negative="", string? Source=null,
    int Width=512,int Height=512,int? Seed=null,int Steps=20,double Guidance=7,
    double Strength=.25,int Frames=48,int Fps=24,string Treatment="Push in",
    bool KeepAudio=true,bool Fit=false,string Model="")
{
    // Session-only. Do not serialize file identity to recipes or service requests.
    internal MediaStamp? ExpectedSource {get;init;}
    internal bool Still => Mode is "text-to-image" or "image-to-image";
    internal bool Motion => Mode=="image-to-video";
    internal static readonly string[] Moves=["Push in","Pull back","Pan left","Pan right","Hold"];
    internal static readonly string[] Grades=["Cool shadows","Warm film","Monochrome","High contrast","Soft fade"];
    internal static void ValidateSize(int width,int height,bool motion)
    {
        int max=motion?1920:1536;
        if(width<64 || height<64 || width>max || height>max || width%8!=0 || height%8!=0)
            throw new TrinityException($"Use multiples of 8 from 64 to {max} pixels per side.");
        if(motion && width*height>2073600)
            throw new TrinityException("Choose at most 2,073,600 pixels per video frame.");
    }
    internal void Validate()
    {
        if(!Protocol.IsMode(Mode) || (Mode=="text-to-image") != (Source==null))
            throw new TrinityException("Check the workflow and source.");
        if(Still){
            if(string.IsNullOrWhiteSpace(Prompt) || Prompt.Length>2000 || Negative.Length>2000 ||
                Protocol.Sensitive(Prompt) || Protocol.Sensitive(Negative))
                throw new TrinityException("Use a description up to 2,000 characters without private credentials.");
            foreach(var text in new[]{Prompt,Negative}){
                if(text.TrimStart().StartsWith('-') || text.TrimStart().StartsWith('@') ||
                    text.IndexOfAny(['<','>','\\','\0'])>=0)
                    throw new TrinityException("Enter plain descriptive text without paths, command options or model tags.");
            }
            if(Seed<0 || Steps is <1 or >80 || !double.IsFinite(Guidance) || Guidance is <0 or >30 ||
                !double.IsFinite(Strength) || Strength is <.01 or >.85)
                throw new TrinityException("Check the seed, steps, guidance and refinement settings.");
        }
        if(Still || Motion)ValidateSize(Width,Height,Motion);
        if(Motion && (!Moves.Contains(Treatment) || Frames is <2 or >600 || Fps is <1 or >60))
            throw new TrinityException("Choose a camera move, 2–600 frames and 1–60 FPS.");
        if(Mode=="video-to-video" && !Grades.Contains(Treatment))
            throw new TrinityException("Select a grade from the list.");
    }
}

internal sealed record NativeResult(Job Job,string File,MediaInfo Info,NativePlan Plan)
{
    internal bool CleanupPending { get; init; }
}

internal sealed partial class NativeRender
{
    readonly MediaTools tools=new(MediaTools.Installed);
    internal const string CleanupWarning="Some temporary files remain. Check the .work folder inside output after closing Trinity.";
    internal InstalledModel? Selected()=>new ModelLibrary().Installed().SingleOrDefault(m=>m.Selected);
    internal bool HasMedia=>tools.HasVideoTools;
    internal bool HasAi=>tools.HasDiffusion;
    static string Decimal(double value)=>value.ToString("0.########",CultureInfo.InvariantCulture);
    static string[] Png(string path)=>["-an","-map_metadata","-1","-frames:v","1","-c:v","png",
        "-threads","3","-f","image2","-update","1",path];

    internal static FileStream LockSource(string path,MediaStamp? expected=null){
        if(!Path.IsPathFullyQualified(path) || path[1]!=':' || path.AsSpan(2).Contains(':') ||
            new DriveInfo(Path.GetPathRoot(path)!).DriveType==DriveType.Network)
            throw new TrinityException("Select a regular file on this PC.");
        for(string? item=Path.GetFullPath(path);item!=null;item=Path.GetDirectoryName(item))
            if(File.GetAttributes(item).HasFlag(FileAttributes.ReparsePoint))
                throw new TrinityException("Select a local source without file links.");
        var stream=File.Open(path,FileMode.Open,FileAccess.Read,FileShare.Read);
        try{
            if(expected is {} stamp){
                if(MediaStamp.Read(stream)!=stamp)
                    throw new TrinityException("This source changed. Choose the file again to review it.");
            }else MediaLibrary.CheckHandle(stream.SafeFileHandle);
            return stream;
        }
        catch{stream.Dispose();throw;}
    }

    // A read-only handle denies writes and replacement throughout a batch.
    // Never trust an earlier verification once the object has been disposed.
    internal sealed class BatchModel : IDisposable
    {
        readonly FileStream file;
        readonly InstalledModel model;
        BatchModel(InstalledModel selection,FileStream locked){file=locked;model=selection;}
        public void Dispose()=>file.Dispose();
        internal bool Matches(InstalledModel selection)=>file.CanRead && selection==model;
        internal static async Task<BatchModel> Open(InstalledModel selected,CancellationToken ct){
            var library=new ModelLibrary();
            var locked=LockSource(Path.Combine(library.Folder,selected.FileName));
            try{
                await library.VerifyAsync(selected,null,ct).ConfigureAwait(false);
                return new(selected,locked);
            }catch{locked.Dispose();throw;}
        }
    }

    // Output and scratch live on the same volume. Publish only after probing the finished media.
    internal async Task<NativeResult> Run(NativePlan input,string outputFolder,IProgress<string> progress,CancellationToken ct,BatchModel? batch=null)
    {
        input.Validate();
        ct.ThrowIfCancellationRequested();
        if(!HasMedia)throw new TrinityException("Restore Trinity's FFmpeg and FFprobe tools before rendering.");
        string id=Guid.NewGuid().ToString("N");
        string ext=input.Still?".png":".mp4";
        string final=Path.Combine(outputFolder,"Trinity-"+id+"-1"+ext);
        if(!Directory.Exists(outputFolder) || new DriveInfo(Path.GetPathRoot(final)!).AvailableFreeSpace<(256L<<20))
            throw new TrinityException("Choose a local output folder with 256 MiB or more free.");
        string scratch=Path.Combine(outputFolder,".work-"+id);
        string result=Path.Combine(scratch,"finished"+ext);
        var p=input with {Seed=input.Still?input.Seed??RandomNumberGenerator.GetInt32(int.MaxValue):0};
        progress.Report("Checking source and output…");
        using var locked=p.Source==null?null:LockSource(p.Source,p.ExpectedSource);
        var original=p.Source==null?null:await Upscaler.Inspect(tools,p.Source,ct);
        if(original?.Video==true && new DriveInfo(Path.GetPathRoot(final)!).AvailableFreeSpace<locked!.Length+(128L<<20))
            throw new TrinityException("Free up at least the size of your video plus 128 MiB before grading.");
        if(original!=null && original.Video!=(p.Mode=="video-to-video"))
            throw new TrinityException("Choose the correct source type for this workflow.");
        NativeResult completed;
        bool clean;
        Directory.CreateDirectory(scratch);
        try{
            if(p.Still)await Still(p,scratch,result,progress,ct,batch);
            else await Movie(p,original!,result,progress,ct);
            progress.Report("Checking the result…");
            var info=await Upscaler.Inspect(tools,result,ct);
            if(info.Video==p.Still ||
               ((p.Still || p.Motion) && (info.Width!=p.Width || info.Height!=p.Height)) ||
               (p.Motion && info.Frames!=p.Frames) ||
               (original is {Video:true} && (info.Width!=original.Width || info.Height!=original.Height ||
                (original.Frames>0 && original.Frames!=info.Frames) ||
                (original.Seconds>0 && Math.Abs(original.Seconds-info.Seconds)>.25) ||
                (p.KeepAudio && original.Audio!="" && info.Audio=="") || (!p.KeepAudio && info.Audio!=""))))
                throw new TrinityException("The render failed its final size, timing or sound check. Your original is unchanged.");
            ct.ThrowIfCancellationRequested();
            File.Move(result,final,false);
            var job=new Job(id,p.Mode,"native","completed","Saved",p.Still?p.Prompt:p.Treatment,
                info.Width,info.Height,p.Seed!.Value,p.Source!=null){Model=p.Still?p.Model:p.Treatment,Route="local"};
            completed=new(job,final,info,p);
        }finally{
            // Cleanup cannot undo publication or replace the original error or cancellation.
            clean=await ClearScratch(scratch,Path.GetFileName(result));
            if(!clean)progress.Report(CleanupWarning);
        }
        return completed with {CleanupPending=!clean};
    }

    // Windows may hold the encoder's last file handle briefly after cancellation.
    // Only retry the specific files owned by this job, even when its token is cancelled.
    static async Task<bool> ClearScratch(string scratch,string name){
        List<string> files=["source.png","result.png",name];
        for(int attempt=0;attempt<8;attempt++){
            if(attempt>0)await Task.Delay(40*attempt).ConfigureAwait(false);
            try{
                if(File.GetAttributes(scratch).HasFlag(FileAttributes.ReparsePoint))return false;
                for(int i=files.Count-1;i>=0;i--){
                    try{
                        File.Delete(Path.Combine(scratch,files[i]));
                        files.RemoveAt(i);
                    }catch(Exception ex) when(ex is IOException or UnauthorizedAccessException){}
                }
                Directory.Delete(scratch);
                return true;
            }catch(Exception ex) when(ex is DirectoryNotFoundException or FileNotFoundException){return true;}
             catch(Exception ex) when(ex is IOException or UnauthorizedAccessException){}
        }
        return false;
    }

    static string Frame(int width,int height,bool fit){
        string dim=$"{width}:{height}";
        return fit?$"scale={dim}:force_original_aspect_ratio=decrease:flags=lanczos,pad={dim}:(ow-iw)/2:(oh-ih)/2:black,setsar=1":
            $"scale={dim}:force_original_aspect_ratio=increase:flags=lanczos,crop={dim},setsar=1";
    }

    // A source preview and an edit share the exact output frame. The temporary
    // padding required by the model is removed after editing, so never preview it.
    static string StillFrame(int width,int height,bool fit)=>Frame(width,height,fit)+",format=rgb24";
    internal static string StillFilter(NativePlan plan,int modelWidth,int modelHeight){
        string filter=StillFrame(plan.Width,plan.Height,plan.Fit);
        return plan.Width==modelWidth && plan.Height==modelHeight ? filter :
            filter+$",pad={modelWidth}:{modelHeight}:(ow-iw)/2:(oh-ih)/2:black";
    }

    async Task Still(NativePlan p,string folder,string result,IProgress<string> progress,CancellationToken ct,BatchModel? batch)
    {
        progress.Report("Waiting for the graphics processor…");
        await Upscaler.Gpu.WaitAsync(ct);
        try{
            var library=new ModelLibrary();
            var model=Selected();
            if(model==null || model.FileName!=p.Model)
                throw new TrinityException("Model selection changed. Refresh Models before starting a new render.");
            string file=Path.Combine(library.Folder,model.FileName);
            if(batch!=null && !batch.Matches(model))
                throw new TrinityException("The model changed during this batch. Review Models and try again.");
            if(batch==null)progress.Report("Verifying the selected checkpoint…");
            using var own=batch==null?await BatchModel.Open(model,ct):null;
            int w=(p.Width+63)/64*64,h=(p.Height+63)/64*64;
            bool large=w*h>786432;
            bool second=large && p.Source==null;
            int First(int side)=>second?Math.Max(64,64*(int)Math.Round(12d*side/Math.Max(w,h))):side;
            List<string> args=["-m",file,"--backend",!large && w*h>=262144?"te=cpu,vae=cpu,diffusion=vulkan0":"vulkan0",
                "--mmap","--disable-image-metadata","--sampling-method","euler_a","-W",First(w).ToString(),
                "-H",First(h).ToString(),"-s",p.Seed!.Value.ToString(),"--steps",p.Steps.ToString(),
                "--cfg-scale",Decimal(p.Guidance),"-p",p.Prompt.Trim(),"-o","result.png"];
            if(large)args.AddRange(["--vae-tiling","--vae-tile-size","256","--vae-tile-overlap","0.25","--batched-cfg","off"]);
            if(second)args.AddRange(["--hires","--hires-upscaler","Lanczos","--hires-denoising-strength","0.35",
                "--hires-width",w.ToString(),"--hires-height",h.ToString(),"--hires-steps",Math.Min(24,p.Steps).ToString()]);
            if(!string.IsNullOrWhiteSpace(p.Negative))args.AddRange(["-n",p.Negative.Trim()]);
            if(p.Source!=null){
                progress.Report("Preparing the source image…");
                string filter=StillFilter(p,w,h);
                await tools.Encode([..Upscaler.Input(p.Source),"-vf",filter,..Png(Path.Combine(folder,"source.png"))],ct);
                args.AddRange(["-i","source.png","--strength",Decimal(p.Strength)]);
            }
            progress.Report($"Rendering with {model.Name}  ·  {p.Steps} steps");
            await tools.Diffuse(args.ToArray(),folder,ct);
            var raw=Path.Combine(folder,"result.png");
            var check=await Upscaler.Inspect(tools,raw,ct);
            if(check.Width!=w || check.Height!=h)throw new TrinityException("The model returned the wrong image size.");
            if(w==p.Width && h==p.Height)File.Move(raw,result);
            else await tools.Encode([..Upscaler.Input(raw),"-vf",$"crop={p.Width}:{p.Height}",..Png(result)],ct);
        }finally{Upscaler.Gpu.Release();}
    }
}
