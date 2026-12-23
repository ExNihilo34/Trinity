using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace TrinityNative.Core;

// Separate portable schema. A recipe cannot refer to an input, output, service or executable.
// A model name is a comparison hint only and never a path to load.
internal sealed record Recipe(int Format,string Workflow,string Description,string Avoid,
    int Width,int Height,int Seed,int Steps,double Guidance,double Strength,int Frames,
    int Fps,string Effect,bool Sound,bool Fit,string Model)
{
    const int Limit=65536;
    static readonly JsonSerializerOptions Options=new(){
        UnmappedMemberHandling=JsonUnmappedMemberHandling.Disallow,
        RespectRequiredConstructorParameters=true,RespectNullableAnnotations=true,
        AllowDuplicateProperties=false,WriteIndented=true,MaxDepth=3
    };

    internal static Recipe From(NativePlan p){
        p.Validate();
        var recipe=new Recipe(1,p.Mode,p.Still?p.Prompt:"",p.Still?p.Negative:"",
            p.Width,p.Height,p.Seed??throw Invalid(),p.Steps,p.Guidance,p.Strength,
            p.Frames,p.Fps,p.Still?"":p.Treatment,p.KeepAudio,p.Fit,p.Still?p.Model:"");
        recipe.Validate();
        return recipe;
    }
    static TrinityException Invalid()=>new("Choose a complete Trinity recipe saved by this version.");
    void Validate(){
        if(Format!=1 || !Protocol.IsMode(Workflow) || Width is <64 or >1920 || Height is <64 or >1920 ||
            Width%8!=0 || Height%8!=0 || Steps is <1 or >80 || Guidance is <0 or >30 ||
            Strength is <.01 or >.85 || Math.Abs(Strength*100-Math.Round(Strength*100))>1e-7 ||
            Seed<0 || Frames is <2 or >600 || Fps is <1 or >60)throw Invalid();
        var checkedPlan=new NativePlan(Workflow,Description,Avoid,Workflow=="text-to-image"?null:"required",
            Width,Height,Seed,Steps,Guidance,Strength,Frames,Fps,Effect,Sound,Fit,Model);
        checkedPlan.Validate();
        if(checkedPlan.Still){
            if(Effect!="" || Model.Length is <1 or >128 || Model.Any(c=>!char.IsAsciiLetterOrDigit(c) && c is not ('-' or '.' or '_')) ||
                !Model.EndsWith(".safetensors",StringComparison.Ordinal) || Protocol.Sensitive(Model))throw Invalid();
        }else if(Description!="" || Avoid!="" || Model!="" || Seed!=0)throw Invalid();
    }
    static void CheckName(string file){
        if(!Path.IsPathFullyQualified(file) || file[1]!=':' || file.AsSpan(2).Contains(':') ||
            !file.EndsWith(".trinity.json",StringComparison.OrdinalIgnoreCase) ||
            new DriveInfo(Path.GetPathRoot(file)!).DriveType==DriveType.Network || Protocol.Sensitive(Path.GetFileName(file)))
            throw new TrinityException("Choose a local file ending in .trinity.json.");
        for(string? dir=Path.GetDirectoryName(Path.GetFullPath(file));dir!=null;dir=Path.GetDirectoryName(dir))
            if(File.GetAttributes(dir).HasFlag(FileAttributes.ReparsePoint))throw Invalid();
    }
    internal void Save(string file){
        Validate();CheckName(file);
        if(File.Exists(file))throw new TrinityException("Choose a new recipe name to keep both copies.");
        string temp=Path.Combine(Path.GetDirectoryName(file)!,".recipe-"+Guid.NewGuid().ToString("N")+".tmp");
        bool created=false;
        try{
            using(var stream=new FileStream(temp,FileMode.CreateNew,FileAccess.Write,FileShare.None)){
                created=true;
                JsonSerializer.Serialize(stream,this,Options);
                if(stream.Length>Limit)throw Invalid();
            }
            File.Move(temp,file,false);
            created=false;
        }finally{if(created)File.Delete(temp);}
    }
    internal static Recipe Read(string file){
        CheckName(file);
        using var input=NativeRender.LockSource(file);
        if(input.Length is <2 or >Limit)throw Invalid();
        try{
            var item=JsonSerializer.Deserialize<Recipe>(input,Options)??throw Invalid();
            item.Validate();
            return item;
        }catch(JsonException){throw Invalid();}
    }
}
