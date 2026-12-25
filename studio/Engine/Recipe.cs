using System.IO;
using System.Text.Json;
using System.Text.Json.Serialization;

namespace Trinity.Engine;

// Separate portable schema. A recipe cannot refer to an input, output, service or executable.
// A model name is a comparison hint only and never a path to load.
internal sealed record Recipe(int Format,string Workflow,string Description,string Avoid,
    int Width,int Height,int Seed,int Steps,double Guidance,double Strength,int Frames,
    int Fps,string Effect,bool Sound,bool Fit,string Model)
{
    const int Limit=65536;
    // Added in format 2. A format 1 recipe keeps the engine behavior it was saved with.
    public string Sampler {get;init;}="Euler a";
    public string Style {get;init;}=Styles.None;
    public bool Enhance {get;init;}
    public bool Seamless {get;init;}
    public string Travel {get;init;}="Standard";
    public bool Loop {get;init;}
    public double Amount {get;init;}=1;
    public bool Steady {get;init;}
    public string Audio {get;init;}="";
    // True when an area was painted. The painting itself is not saved.
    public bool Painted {get;init;}

    internal static readonly JsonSerializerOptions Options=new(){
        UnmappedMemberHandling=JsonUnmappedMemberHandling.Disallow,
        RespectRequiredConstructorParameters=true,RespectNullableAnnotations=true,
        AllowDuplicateProperties=false,WriteIndented=true,MaxDepth=4
    };
    internal static readonly JsonSerializerOptions Compact=new(Options){WriteIndented=false};

    internal static Recipe From(RenderPlan p){
        p.Validate();
        var recipe=new Recipe(2,p.Mode,p.Still?p.Prompt:"",p.Still?p.Negative:"",
            p.Width,p.Height,p.Seed??throw Invalid(),p.Steps,p.Guidance,p.Strength,
            p.Frames,p.Fps,p.Still?"":p.Treatment,p.KeepAudio,p.Fit,p.Still?p.Model:""){
            Sampler=p.Sampler,Style=p.Style,Enhance=p.Enhance,Seamless=p.Seamless,Travel=p.Travel,Loop=p.Loop,
            Amount=p.Amount,Steady=p.Steady,Audio=p.Still?"":p.EffectiveAudio.ToString(),Painted=p.Mask!=null};
        recipe.Validate();
        return recipe;
    }
    static TrinityException Invalid()=>new("Choose a complete Trinity recipe file.");
    internal void Check()=>Validate();
    /// <summary>The settings as a plan. A picture, video or music file must still be chosen on screen.</summary>
    internal RenderPlan Plan()=>new(Workflow,Description,Avoid,Workflow=="text-to-image"?null:"required",
        Width,Height,Seed,Steps,Guidance,Strength,Frames,Fps,Effect,Sound,Fit,Model){
        Sampler=Sampler,Style=Style,Enhance=Enhance,Seamless=Seamless,Travel=Travel,Loop=Loop,Amount=Amount,Steady=Steady,
        Track="required",Audio=Audio==""?Engine.Sound.Keep:Enum.TryParse<Sound>(Audio,out var sound) && Enum.IsDefined(sound)?sound:throw Invalid()};
    void Validate(){
        if(Format is not (1 or 2) || !Protocol.IsMode(Workflow) || Width is <64 or >1920 || Height is <64 or >1920 ||
            Width%8!=0 || Height%8!=0 || Steps is <1 or >80 || Guidance is <0 or >30 ||
            Strength is <.01 or >1 || Format==1 && Strength>.85 || Math.Abs(Strength*100-Math.Round(Strength*100))>1e-7 ||
            Seed<0 || Frames is <2 or >600 || Fps is <1 or >60)throw Invalid();
        var checkedPlan=Plan();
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
        using var input=Renderer.LockSource(file);
        if(input.Length is <2 or >Limit)throw Invalid();
        try{
            var item=JsonSerializer.Deserialize<Recipe>(input,Options)??throw Invalid();
            item.Validate();
            return item;
        }catch(JsonException){throw Invalid();}
    }
}
