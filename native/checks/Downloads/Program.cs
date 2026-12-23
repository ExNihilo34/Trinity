using System.Net;
using System.Net.Http.Headers;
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
            real.Discard(o);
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
