using System.Net;
using System.Net.Http.Headers;
using System.Runtime.InteropServices;
using System.Text.Json;
using TrinityNative.Core;

var scratch=Directory.CreateTempSubdirectory("trinity-download-");
try {
    var lib=new ModelLibrary(scratch.FullName);
    var catalog=ModelDownloads.Catalog;
    var real=new ModelDownloads(lib);
    static void Check(bool condition,string what){if(!condition)throw new Exception(what);}
    static async Task Reject(Func<Task> action){
        try{await action();throw new Exception("Unexpected acceptance");}catch(TrinityException){}
    }
    var ct=CancellationToken.None;
    foreach(var o in catalog)Check(real.SavedBytes(o)==0,"Nonempty scratch");
    await Reject(()=>real.FindAsync("http://localhost/abc/def",ct));
    await Reject(()=>real.FindAsync("https://huggingface.co/../a",ct));
    var first=catalog.First();
    await Reject(()=>real.DownloadAsync(first with {DownloadUrl="https://example.org/test"},new Notify(),ct));
    await Reject(()=>real.DownloadAsync(first with {Hash="../x"},new Notify(),ct));
    using(var stub=new HttpClient(new Redirect())){
        var blocked=new ModelDownloads(lib,stub);
        await Reject(()=>blocked.DownloadAsync(first,new Notify(),ct));
        Check(blocked.Paused().Count==0,"Unexpected partial");
    }
    Console.WriteLine("Passed source, path and redirect tests.");
    if(OperatingSystem.IsWindows()){
        var part=Path.Combine(scratch.FullName,".trinity-"+first.Hash+".part");
        var metadata=part+".json";
        var saved=JsonSerializer.SerializeToUtf8Bytes(first);
        var another=new ModelLibrary(scratch.FullName);
        var reopened=new ModelDownloads(another);
        ModelDownloads.PartialStamp Review()=>real.RecordedPartial(first)??throw new Exception("Missing partial");
        void RefuseDiscard(ModelDownloads.PartialStamp stale){
            var before=File.ReadAllBytes(part);
            var details=File.ReadAllBytes(metadata);
            try{real.Discard(first,stale);throw new Exception("Deleted a changed download");}
            catch(TrinityException){}
            Check(before.SequenceEqual(File.ReadAllBytes(part)) && details.SequenceEqual(File.ReadAllBytes(metadata)),
                "Rejected discard must preserve both files");
        }
        void ReplaceKeepingTime(string file){
            string next=file+".new";
            File.Copy(file,next);
            File.SetLastWriteTimeUtc(next,File.GetLastWriteTimeUtc(file));
            File.Move(next,file,true);
        }
        Check(real.RecordedPartial(first)==null,"absent record");
        File.WriteAllBytes(part,new byte[1024]);
        File.WriteAllBytes(metadata,saved);
        var stale=Review();
        Check(stale.Length==1024 && reopened.RecordedPartial(first)==stale,"recover exact partial across windows");
        using(another.Lock())RefuseDiscard(stale);
        using(File.OpenRead(metadata))RefuseDiscard(stale);
        if(another.FreeBytes>=first.Size+(256L<<20)){
            // Run the real resume and pause path against a tiny in-memory response, never a server.
            Console.WriteLine("Simulating a second window resuming a synthetic model download.");
            using var synthetic=new HttpClient(new SyntheticRange(first.Size));
            await Sample(new ModelDownloads(another,synthetic),first,stale.Length);
        }else{
            // The installer protects free space even when the transport is a test double.
            using var held=another.Lock();
            File.WriteAllBytes(part+".new",new byte[4096]);
            File.Move(part+".new",part,true);
        }
        RefuseDiscard(stale);
        Check(reopened.Paused().Single()==first && reopened.SavedBytes(first)==4096,"recover later progress");
        using(var blocked=new HttpClient(new NoRequest())){
            var staleWindow=new ModelDownloads(lib,blocked);
            await Reject(()=>staleWindow.DownloadAsync(first,new Notify(),ct,stale));
            await Reject(()=>staleWindow.DownloadAsync(first,new Notify(),ct,null));
            Check(Review().Length==4096,"stale resume cannot replace a newer checkpoint");
        }
        stale=Review();
        File.SetLastWriteTimeUtc(part,stale.Data.ModifiedUtc.AddMinutes(1));
        RefuseDiscard(stale);
        stale=Review();
        ReplaceKeepingTime(part);
        Check(Review().Length==stale.Length && Review().Data.ModifiedUtc==stale.Data.ModifiedUtc,"equal-size/time replacement");
        RefuseDiscard(stale);
        stale=Review();
        ReplaceKeepingTime(metadata);
        RefuseDiscard(stale);
        stale=Review();
        File.WriteAllText(metadata,"{invalid");
        RefuseDiscard(stale);
        Check(reopened.Paused().Count==0,"ignore damaged metadata");
        File.WriteAllBytes(metadata,JsonSerializer.SerializeToUtf8Bytes(catalog.Last()));
        RefuseDiscard(stale);
        File.WriteAllBytes(metadata,saved);
        foreach(string file in new[]{part,metadata}){
            stale=Review();
            string alias=file+".alias";
            if(!Links.CreateHardLink(alias,file,IntPtr.Zero)){
                int error=Marshal.GetLastWin32Error();
                if(error is not (1 or 5 or 50 or 1314))throw new System.ComponentModel.Win32Exception(error);
                Console.WriteLine($"SKIP hard-link fixture unavailable on this drive or account (Windows error {error}).");
                break;
            }
            try{
                RefuseDiscard(stale);
                Check(reopened.Paused().Count==0,"ignore linked download");
                Console.WriteLine(file==part?"Passed linked partial protection.":"Passed linked metadata protection.");
            }finally{File.Delete(alias);}
        }
        var confirmed=Review();
        reopened.Discard(first,confirmed);
        Check(!File.Exists(part) && !File.Exists(metadata) && real.RecordedPartial(first)==null,"discard reviewed record");
        File.WriteAllBytes(part,new byte[64]);
        var orphan=Review();
        File.WriteAllBytes(metadata,saved);
        RefuseDiscard(orphan);
        real.Discard(first,Review());
        Console.WriteLine("Passed paused download recovery, stale confirmations, metadata checks and exact discard.");
    }
    async Task Sample(ModelDownloads service,ModelOffer o,long start){
        using var cancel=new CancellationTokenSource();
        var p=new Notify(v=>{if(v.Stage=="Downloading" && v.Done>start)cancel.Cancel();});
        try {await service.DownloadAsync(o,p,cancel.Token); throw new Exception("Did not pause");}
        catch(OperationCanceledException)when(cancel.IsCancellationRequested){}
        var n=service.SavedBytes(o);
        Check(n>start && n<8*1024*1024 && service.Paused().Single()==o,"Recovery checkpoint");
        Console.WriteLine($"Paused {o.Name} with {n} bytes");
    }
    if(args.Contains("--live")){
        var results=await real.FindAsync("Lykon/AbsoluteReality",ct);
        Check(results.Contains(catalog[3]),"Missing absolute reality");
        Check((await real.FindAsync(catalog[4].Source,ct)).Single()==catalog[4],"File URL");
        Check((await real.FindAsync("DreamShaper",ct)).Any(),"Search");
        Console.WriteLine("Live search, repository, pinned file lookup passed.");
        foreach(var o in catalog.Skip(3)){
            await Sample(real,o,0);
            await Sample(new ModelDownloads(lib),o,real.SavedBytes(o));
            real.Discard(o,real.RecordedPartial(o)??throw new Exception("Missing reviewed partial"));
            Check(real.Paused().Count==0&&real.SavedBytes(o)==0,"Discard");
        }
    }
    if(Array.IndexOf(args,"--local") is int pos && pos>=0){
        string source=Path.GetFullPath(Path.Combine(args[pos+1],first.FileName));
        using var stub=new HttpClient(new Local(source));
        var service=new ModelDownloads(lib,stub);
        await Sample(service,first,0);
        using(var refuses=new HttpClient(new Local(source,true))) {
            var before=service.SavedBytes(first);
            await Reject(()=>new ModelDownloads(lib,refuses).DownloadAsync(first,new Notify(),ct));
            Check(service.SavedBytes(first)==before,"Damaged partial");
        }
        var installed=await service.DownloadAsync(first,new Notify(),ct);
        Check(installed.Selected && installed.Hash==first.Hash && service.Paused().Count==0,"Install");
        Console.WriteLine("Verified full local transfer, refused ranges, resume, integrity and installation.");
    }
} finally {
    foreach(var f in scratch.GetFiles())f.Delete();
    scratch.Delete();
}
sealed class Notify(Action<ModelProgress>? callback=null):IProgress<ModelProgress>{
    public void Report(ModelProgress v)=>callback?.Invoke(v);
}
static class Links{
    [DllImport("kernel32.dll",EntryPoint="CreateHardLinkW",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
    internal static extern bool CreateHardLink(string name,string existing,IntPtr reserved);
}
sealed class SyntheticRange(long size):HttpMessageHandler{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken ct){
        long start=request.Headers.Range?.Ranges.Single().From??throw new Exception("Missing resume range");
        if(start!=1024)throw new Exception("Wrong resume offset");
        var response=new HttpResponseMessage(HttpStatusCode.PartialContent){Content=new ByteArrayContent(new byte[3072])};
        response.Content.Headers.ContentLength=size-start;
        response.Content.Headers.ContentRange=new ContentRangeHeaderValue(start,size-1,size);
        return Task.FromResult(response);
    }
}
sealed class NoRequest:HttpMessageHandler{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage request,CancellationToken ct)=>
        throw new Exception("A stale confirmation must fail before requesting bytes");
}
sealed class Redirect:HttpMessageHandler{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage req,CancellationToken ct){
        var r=new HttpResponseMessage(HttpStatusCode.Redirect);
        r.Headers.Location=new Uri("https://localhost/nodownload");
        return Task.FromResult(r);
    }
}
sealed class Local(string path,bool refuse=false):HttpMessageHandler{
    protected override Task<HttpResponseMessage> SendAsync(HttpRequestMessage req,CancellationToken ct){
        var start=refuse?0:req.Headers.Range?.Ranges.Single().From??0;
        var file=File.OpenRead(path);
        file.Position=start;
        var r=new HttpResponseMessage(start==0?HttpStatusCode.OK:HttpStatusCode.PartialContent){Content=new StreamContent(file)};
        r.Content.Headers.ContentLength=file.Length-start;
        if(start!=0)r.Content.Headers.ContentRange=new ContentRangeHeaderValue(start,file.Length-1,file.Length);
        return Task.FromResult(r);
    }
}
