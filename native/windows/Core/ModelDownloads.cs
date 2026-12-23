using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;

namespace TrinityNative.Core;

/// Public Hugging Face metadata and streamed single-file downloads. No account or prompt data.
public sealed partial class ModelDownloads
{
    const string Host="https://huggingface.co/";
    const string TermsUrl=Host+"spaces/CompVis/stable-diffusion-license";
    const string Creator="https://civitai.com/models/4384/dreamshaper";
    const string Comfy="Comfy-Org/stable-diffusion-1.5";
    const string Dream="Lykon/DreamShaper", DreamRevision="228d79cb20811466f5c5710aa91f05dabd0b8a14";
    const int MaxMetadata=4*1024*1024;
    static readonly HttpClient Shared = new(new SocketsHttpHandler {
        AllowAutoRedirect=false, UseCookies=false, ConnectTimeout=TimeSpan.FromSeconds(20),
        PooledConnectionLifetime=TimeSpan.FromMinutes(4)
    }) {Timeout=Timeout.InfiniteTimeSpan};
    readonly ModelLibrary library;
    readonly HttpClient http;
    public ModelDownloads(ModelLibrary library) : this(library,Shared) {}
    internal ModelDownloads(ModelLibrary library, HttpClient client) {this.library=library; http=client;}

    static ModelOffer Offer(string name,string description,string repo,string rev,string path,
        long size,string hash,string terms,bool legacy=false)
    {
        var url=Host+repo+"/blob/"+rev+"/"+string.Join("/",path.Split('/').Select(Uri.EscapeDataString));
        return new(name,description,legacy?path:"trinity-"+hash+".safetensors",hash,size,url,
            terms,url.Replace("/blob/","/resolve/",StringComparison.Ordinal));
    }

    public static IReadOnlyList<ModelOffer> Catalog {get;}=Array.AsReadOnly(new[] {
        Offer("Stable Diffusion 1.5","General images • Standard checkpoint",Comfy,
            "88ab1c3fe1ac966875589a4539aecafcdd3ede59","v1-5-pruned-emaonly-fp16.safetensors",
            2132696762L,"e9476a13728cd75d8279f6ec8bad753a66a1957ca375a1464dc63b37db6e3916",TermsUrl,true),
        Offer("DreamShaper 8","Illustrations, fantasy and concept art",Dream,DreamRevision,
            "DreamShaper_8_pruned.safetensors",2132625894L,
            "879db523c30d3b9017143d56705015e15a2cb5628762c11d086fed9538abd7fd",Creator,true),
        Offer("Interior Design SuperM v2","Room layouts and furnishings",Comfy,
            "9cfd069101959ca3828bf9c04a4419870832b74f","interiordesignsuperm_v2.safetensors",
            2132625644L,"febd4483167b22ba467689dcc6289e63a6ebf484425be2c0a6e1b1f6ebbd7adf",TermsUrl,true),
        Offer("AbsoluteReality 1.8.1","Photographic scenes • Lykon","Lykon/AbsoluteReality",
            "df7c3efce8f54d02cf73a21fcecd908a0fde2898","AbsoluteReality_1.8.1_pruned.safetensors",
            2132625432L,"463d6a9fe8a4b56a4d69ef3692074c0617428dfd8e8f12f9efe3b1e9a71717ce",Host+"Lykon/AbsoluteReality"),
        Offer("DreamShaper 6.31","An earlier DreamShaper with a built-in VAE",Dream,DreamRevision,
            "DreamShaper_6.31_BakedVae_pruned.safetensors",2132625894L,
            "853e7e85c46be9ad4815666cd335545df32dab5e0d22afe5ccc6ad9bda834b52",Creator)
    });

    static bool Repo(string? text)=>text!=null && Regex.IsMatch(text,@"\A[a-zA-Z0-9_][a-zA-Z0-9._-]{0,95}/[a-zA-Z0-9_][a-zA-Z0-9._-]{0,95}\z")
        && !text.Contains("..");
    static bool Sha(string? text,int n=64)=>text?.Length==n && text.All(c=>c is >= '0' and <= '9' or >= 'a' and <= 'f');
    static bool SafePath(string path)=>path.Length is >0 and <=350 &&
        path.Split('/').All(s=>s.Length>0 && s!="." && s!=".." && !s.Any(c=>char.IsControl(c)||c is '\\' or ':' or '?' or '#'))
        && path.EndsWith(".safetensors",StringComparison.OrdinalIgnoreCase);
    static bool HostAllowed(Uri address) => address.Scheme=="https" && address.IsDefaultPort &&
        address.UserInfo=="" && address.Fragment=="" && (address.IdnHost=="huggingface.co"
        || address.IdnHost.EndsWith(".huggingface.co",StringComparison.OrdinalIgnoreCase)
        || address.IdnHost.EndsWith(".hf.co",StringComparison.OrdinalIgnoreCase));
    static bool Valid(ModelOffer o)
    {
        if(!Sha(o.Hash)||o.Size is <1500000000L or >5500000000L || string.IsNullOrWhiteSpace(o.Name)
           || o.Name.Length>360 || o.Name.Any(char.IsControl) || Protocol.Sensitive(o.Name) ||
           o.Description==null || o.Description.Length>600 || Protocol.Sensitive(o.Description)
           || o.Description.Any(char.IsControl) || o.Source==null || o.Terms==null || o.DownloadUrl==null
           || !o.Source.StartsWith(Host,StringComparison.Ordinal) || !Uri.TryCreate(o.Source,UriKind.Absolute,out var u)
           || !HostAllowed(u)||u.Query!="" || o.DownloadUrl!=o.Source.Replace("/blob/","/resolve/",StringComparison.Ordinal))return false;
        var p=o.Source[Host.Length..].Split('/',5);
        if(p.Length!=5 || p[2]!="blob" || !Sha(p[3],40) || !SafePath(Uri.UnescapeDataString(p[4])))return false;
        string repo=p[0]+"/"+p[1];
        if(!Repo(repo) || !(o.Terms==Host+repo || o.Terms==TermsUrl || o.Terms==Creator))return false;
        var pin=Catalog.FirstOrDefault(m=>m.Hash==o.Hash);
        return pin!=null ? o==pin : o.FileName=="trinity-"+o.Hash+".safetensors";
    }
    async Task<HttpResponseMessage> GetAsync(Uri uri,long? offset,CancellationToken ct)
    {
        for(int i=0;i<6;i++) {
            if(!HostAllowed(uri))throw new TrinityException("Hugging Face redirected outside its download hosts.");
            using var req=new HttpRequestMessage(HttpMethod.Get,uri);
            req.Headers.UserAgent.ParseAdd("TrinityStudio/1.0");
            if(offset>0)req.Headers.Range=new RangeHeaderValue(offset,null);
            using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct);
            timeout.CancelAfter(TimeSpan.FromSeconds(45));
            var r=await http.SendAsync(req,HttpCompletionOption.ResponseHeadersRead,timeout.Token).ConfigureAwait(false);
            if(r.StatusCode is HttpStatusCode.OK or HttpStatusCode.PartialContent)return r;
            using(r) {
                if((int)r.StatusCode is 301 or 302 or 303 or 307 or 308 && r.Headers.Location is Uri next) {
                    uri=new Uri(uri,next);
                    continue;
                }
                throw new TrinityException((int)r.StatusCode switch {
                    401 or 403 => "This model requires access or is unavailable. Choose a public model or import a local file.",
                    404 => "Model or file not found. Check the repository and revision.",
                    416 => "Resume was refused. Discard the partial file and try again.",
                    429 => "Hugging Face is busy. Wait a little before trying again.",
                    _=>"Hugging Face returned HTTP "+(int)r.StatusCode+". Try again later."
                });
            }
        }
        throw new TrinityException("Too many download redirects.");
    }
    async Task<JsonDocument> Metadata(string path,CancellationToken ct)
    {
        using var r=await GetAsync(new Uri(Host+"api/models"+path),null,ct).ConfigureAwait(false);
        if(r.StatusCode!=HttpStatusCode.OK || r.Content.Headers.ContentLength>MaxMetadata)
            throw new TrinityException("That repository is too large to inspect. Try an individual model repository.");
        await r.Content.LoadIntoBufferAsync(MaxMetadata,ct).ConfigureAwait(false);
        return JsonDocument.Parse(await r.Content.ReadAsByteArrayAsync(ct).ConfigureAwait(false));
    }
    static string Value(JsonElement e,string key)=>e.ValueKind==JsonValueKind.Object &&
        e.TryGetProperty(key,out var v) && v.ValueKind==JsonValueKind.String ? v.GetString()??"" : "";
    async Task<List<ModelOffer>> Inspect(string repo,string revision,string selected,CancellationToken ct)
    {
        using var data=await Metadata("/"+repo+(revision=="main"?"":"/revision/"+revision)+"?blobs=true",ct).ConfigureAwait(false);
        var obj=data.RootElement;
        var rev=Value(obj,"sha");
        var canonical=Value(obj,"id");
        if(!Repo(canonical)||!Sha(rev,40) || (revision!="main" && rev!=revision) ||
           !obj.TryGetProperty("siblings",out var list)||list.ValueKind!=JsonValueKind.Array)
           throw new TrinityException("Hugging Face did not return a usable file list.");
        var offers=new List<ModelOffer>();
        foreach(var file in list.EnumerateArray()) {
            string path=Value(file,"rfilename");
            if(!SafePath(path) || selected!="" && selected!=path ||
                Regex.IsMatch(path,@"(?i)(^|/)(vae|unet|text_encoder|controlnet|transformer|lora|safety_checker)/|inpaint|\.lora\.|[-_]lcm[._-]|[-_]xl[._-]") ||
                !file.TryGetProperty("lfs",out var lfs) || !Sha(Value(lfs,"sha256")) ||
                !file.TryGetProperty("size",out var bytes)|| bytes.ValueKind!=JsonValueKind.Number ||
                !bytes.TryGetInt64(out var size)||size is <1500000000L or >5500000000L)continue;
            var hash=Value(lfs,"sha256");
            var o=Catalog.FirstOrDefault(x=>x.Hash==hash)??Offer(Path.GetFileName(path),
                canonical+" • SD 1.5 compatibility checked during install",canonical,rev,path,size,hash,Host+canonical);
            if(Valid(o))offers.Add(o);
            if(offers.Count>=100)break;
        }
        return offers;
    }

    public async Task<List<ModelOffer>> FindAsync(string repo,CancellationToken ct)
    {
        using var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(60));
        try {
            string query=repo.Trim().TrimEnd('/'), rev="main", path="";
            if(Protocol.Sensitive(query) || Regex.IsMatch(query,@"(?i)\b(?:hf_|sk-)[A-Za-z0-9_-]{16,}"))
                throw new TrinityException("Use a public model name or page without credentials.");
            if(query.StartsWith(Host,StringComparison.OrdinalIgnoreCase)) {
                var parts=query[Host.Length..].Split('?',2)[0].Split('/',5);
                if(parts.Length<2)throw new TrinityException("Paste a public Hugging Face model page.");
                query=parts[0]+"/"+parts[1];
                if(parts.Length>2) {
                    if(parts.Length<4 || !(parts[2] is "blob" or "resolve" or "tree") ||
                       (parts[3]!="main"&&!Sha(parts[3],40)))throw new TrinityException("Use the main branch or a full commit link.");
                    rev=parts[3];
                    if(parts[2]!="tree") {
                        if(parts.Length<5||!SafePath(path=Uri.UnescapeDataString(parts[4])))
                            throw new TrinityException("Choose a full SD 1.5 .safetensors file.");
                    }
                }
                if(!Repo(query))throw new TrinityException("Expected a link to a public model repository.");
            }
            if(Repo(query))return (await Inspect(query,rev,path,timeout.Token).ConfigureAwait(false)).DistinctBy(o=>o.Hash).ToList();
            if(query.Length is <2 or >100||query.Any(c=>!char.IsLetterOrDigit(c)&&!" ._-".Contains(c)))
                throw new TrinityException("Enter a name, an owner/repo pair or a public huggingface.co model link.");
            using var list=await Metadata("?search="+Uri.EscapeDataString(query)+"&limit=10&sort=downloads&direction=-1",timeout.Token).ConfigureAwait(false);
            if(list.RootElement.ValueKind!=JsonValueKind.Array)throw new TrinityException("No model list was returned.");
            var repos=list.RootElement.EnumerateArray().Select(e=>Value(e,"id")).Where(Repo).Distinct().Take(10).ToList();
            using var gate=new SemaphoreSlim(3);
            int failed=0;
            var tasks=repos.Select(async id=>{
                await gate.WaitAsync(timeout.Token).ConfigureAwait(false);
                try { return await Inspect(id,"main","",timeout.Token).ConfigureAwait(false); }
                catch(Exception e) when(e is TrinityException or JsonException or HttpRequestException){
                    Interlocked.Increment(ref failed);return new List<ModelOffer>();
                } finally{gate.Release();}
            });
            var groups=await Task.WhenAll(tasks).ConfigureAwait(false);
            if(failed>0&&failed==repos.Count)throw new TrinityException("No public repository could be read. Try the owner and model name directly.");
            return groups.SelectMany(x=>x).DistinctBy(o=>o.Hash).Take(100).ToList();
        } catch(OperationCanceledException) when(!ct.IsCancellationRequested){throw new TrinityException("Hugging Face search timed out. Try again.");}
          catch(Exception e) when(e is HttpRequestException or JsonException or UriFormatException){
            throw new TrinityException("Could not read Hugging Face. Check your connection and the model name.");
        }
    }
}
