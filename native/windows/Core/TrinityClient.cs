using System;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Text.Json;
using System.Text.Json.Nodes;
using System.Threading;
using System.Threading.Tasks;
using static TrinityNative.Core.Protocol;

namespace TrinityNative.Core;

// The only production destination is Trinity's existing loopback gateway.
// No user-provided URL, automatic redirect, proxy, cookie, or result URL is ever followed.
public sealed partial class TrinityClient : IDisposable
{
    const int MiB=1024*1024;
    const int DefaultPort=8791;
    readonly HttpClient http;
    readonly int port;
    public TrinityClient():this(DefaultPort){}
    internal TrinityClient(int port)
    {
        if(port is <1024 or >65535) throw new ArgumentOutOfRangeException(nameof(port));
        this.port=port;
        http=new HttpClient(new SocketsHttpHandler {
            UseCookies=false, AllowAutoRedirect=false, UseProxy=false,
            ConnectTimeout=TimeSpan.FromSeconds(4), MaxResponseHeadersLength=32,
            AutomaticDecompression=DecompressionMethods.None, MaxConnectionsPerServer=6
        }){BaseAddress=new Uri($"http://127.0.0.1:{port}/"),Timeout=Timeout.InfiniteTimeSpan};
        http.DefaultRequestHeaders.Add("X-Trinity","1");
    }

    static CancellationTokenSource Deadline(CancellationToken ct,int seconds)
    {
        var timeout=CancellationTokenSource.CreateLinkedTokenSource(ct);
        timeout.CancelAfter(TimeSpan.FromSeconds(seconds));
        return timeout;
    }
    static ByteArrayContent Json(JsonObject o)
    {
        var bytes=JsonSerializer.SerializeToUtf8Bytes(o);
        if(bytes.Length>65536)throw new TrinityException("Reduce the size of the render request.");
        return new ByteArrayContent(bytes){Headers={ContentType=new MediaTypeHeaderValue("application/json")}};
    }
    async Task<HttpResponseMessage> Send(HttpRequestMessage message,CancellationToken ct)
    {
        HttpResponseMessage response;
        try { response=await http.SendAsync(message,HttpCompletionOption.ResponseHeadersRead,ct).ConfigureAwait(false); }
        catch(HttpRequestException) {throw new TrinityException("Trinity is unavailable. Start Trinity v2.81.0 on this PC and refresh.");}
        if(response.Content.Headers.ContentEncoding.Count==0 && response.StatusCode is HttpStatusCode.OK or HttpStatusCode.Created or HttpStatusCode.Accepted)
            return response;
        using(response) {
            string error="";
            if((int)response.StatusCode>=400) {
                try {error=(await ReadJson(response,65536,ct).ConfigureAwait(false)).Text("error");}
                catch(Exception e) when(e is TrinityException or JsonException or IOException) { }
            }
            throw new TrinityException(string.IsNullOrWhiteSpace(error)
                ? $"Trinity rejected the request (HTTP {(int)response.StatusCode}). Check your workflow and engine."
                : error);
        }
    }
    static async Task<JsonElement> ReadJson(HttpResponseMessage response,int max,CancellationToken ct)
    {
        if(response.Content.Headers.ContentType?.MediaType!="application/json" ||
            response.Content.Headers.ContentLength is not long n || n<2 || n>max)throw Invalid();
        var data=new byte[(int)n];
        await (await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false)).ReadExactlyAsync(data,ct).ConfigureAwait(false);
        try {
            using var doc=JsonDocument.Parse(data,new JsonDocumentOptions{MaxDepth=24});
            if(doc.RootElement.ValueKind!=JsonValueKind.Object) throw Invalid();
            return doc.RootElement.Clone();
        } catch(JsonException) { throw Invalid(); }
    }
    async Task<JsonElement> Api(string route,CancellationToken ct,HttpContent? content=null,bool restricted=false)
    {
        using var deadline=Deadline(ct,route=="uploads"?240:route=="java"?5:35);
        using var message=new HttpRequestMessage(content==null?HttpMethod.Get:HttpMethod.Post,"api/"+route){Content=content};
        if(restricted)message.Headers.Add("X-Trinity-Local-Only","1");
        try {
            using var response=await Send(message,deadline.Token).ConfigureAwait(false);
            return await ReadJson(response,2*MiB,deadline.Token).ConfigureAwait(false);
        }
        catch(OperationCanceledException) when(!ct.IsCancellationRequested) {
            if(route is "java" or "local" or "comfy")
                throw new TrinityException("The renderer took too long to respond. Wait a moment and refresh.");
            throw new TrinityException("Trinity took too long. Refresh recent jobs before trying again.");
        }
    }

    public async Task<EngineInfo> HealthAsync(string renderer,CancellationToken ct=default)
    {
        if(renderer is not ("local" or "java" or "comfy"))throw new TrinityException("Choose a Trinity renderer.");
        var data=await Api(renderer,ct).ConfigureAwait(false);
        var engine=data.Field("engine");
        var rows=data.Field("workflows");
        if(data.Text("version")!="2.81.0" || data.Field("demo").ValueKind!=JsonValueKind.False ||
            engine.Field("online").ValueKind is not (JsonValueKind.True or JsonValueKind.False) ||
            rows.ValueKind!=JsonValueKind.Array || rows.GetArrayLength()!=4)throw Invalid();
        var workflows=rows.EnumerateArray().Select(row=>new Workflow(row.Text("mode"),row.Flag("ready"),
            row.Text("detail"),row.Flag("ai_restyle"),row.Flag("blocked"))).ToArray();
        if(workflows.Any(w=>!IsMode(w.Mode)) || workflows.Select(w=>w.Mode).Distinct().Count()!=4)throw Invalid();
        string detail=engine.Text("detail"),model=engine.Text("model");
        if(renderer=="local" && engine.Text("route")=="remote" && detail.StartsWith("Helper · ",StringComparison.Ordinal))
            model=detail["Helper · ".Length..];
        else if(renderer=="local" && model.Length==0 && detail.StartsWith("On demand · ",StringComparison.Ordinal))
            model=detail["On demand · ".Length..];
        var files=engine.Field("checkpoints");
        string[] names=files.ValueKind==JsonValueKind.Array ?
            files.EnumerateArray().Where(f=>f.ValueKind==JsonValueKind.String).Select(f=>f.GetString()!)
                .Where(v=>v.Length<=200 && !Sensitive(v) && v.IndexOfAny(['/','\\',':'])<0 && !v.Contains("..",StringComparison.Ordinal))
                .Take(512).ToArray() : [];
        return new(engine.Flag("online"),detail,engine.Text("route"),model,names,workflows);
    }

    public async Task<IReadOnlyList<Job>> JobsAsync(CancellationToken ct=default)
    {
        var rows=(await Api("jobs",ct).ConfigureAwait(false)).Field("jobs");
        if(rows.ValueKind!=JsonValueKind.Array || rows.GetArrayLength()>2048) throw Invalid();
        return rows.EnumerateArray().Select(row=>ReadJob(row)).ToArray();
    }
    public async Task<Job> StatusAsync(string id,CancellationToken ct=default) =>
        ReadJob(await Api($"jobs/{Id(id)}",ct).ConfigureAwait(false),id);
    public async Task<Job> CancelAsync(string id,CancellationToken ct=default) =>
        ReadJob(await Api($"jobs/{Id(id)}/cancel",ct,Json(new JsonObject())).ConfigureAwait(false),id);
    public async Task<Job> SubmitAsync(RenderRequest request,CancellationToken ct=default,EngineInfo? reviewed=null)
    {
        var body=request.Body();
        await launchGate.WaitAsync(ct).ConfigureAwait(false);
        try {
            // Check identity again just before sending sensitive material. A port may be reused.
            var renderer=body["renderer"]!.GetValue<string>();
            var mode=body["mode"]!.GetValue<string>();
            var state=await HealthAsync(renderer,ct).ConfigureAwait(false);
            state.CheckSelection(renderer,mode,body["checkpoint"]?.GetValue<string>()??"",reviewed);
            var job=ReadJob(await Api("jobs",ct,Json(body)).ConfigureAwait(false));
            if(job.Mode!=mode || job.Renderer!=renderer)throw Invalid();
            return job;
        } finally { launchGate.Release(); }
    }
    public async Task<string> ReuseAsync(string id,bool localOnly=false,CancellationToken ct=default)
    {
        var item=await StatusAsync(id,ct).ConfigureAwait(false);
        if(!item.Completed) throw new TrinityException("Choose a completed image or video.");
        if(localOnly && !item.PrivateSource) {
            // /source inherits privacy. Re-upload an unmarked source locally when opting in.
            if(item.Video){
                // The engine's /source endpoint cannot add privacy. Buffer on a
                // delete-on-close handle instead of loading an entire clip into RAM.
                string temp=Path.Combine(Path.GetTempPath(),"Trinity-"+Guid.NewGuid().ToString("N")+".tmp");
                await using var clip=new FileStream(temp,FileMode.CreateNew,FileAccess.ReadWrite,FileShare.None,
                    65536,FileOptions.Asynchronous|FileOptions.DeleteOnClose);
                await Download(id,".mp4",clip,false,ct).ConfigureAwait(false);
                clip.Position=0;
                return await UploadStream(clip,"video/mp4",true,ct).ConfigureAwait(false);
            }
            var png=await PreviewAsync(id,ct).ConfigureAwait(false);
            using var stream=new MemoryStream(png,false);
            return await UploadStream(stream,"image/png",true,ct).ConfigureAwait(false);
        }
        var result=await Api($"jobs/{Id(id)}/source",ct,Json(new JsonObject())).ConfigureAwait(false);
        return UploadId(result,item.Video?"video":"image",localOnly || item.PrivateSource);
    }
    static string UploadId(JsonElement row,string kind,bool localOnly)
    {
        if(localOnly && !row.Flag("private_source"))throw new TrinityException("Trinity did not confirm local-only handling. The render was stopped.");
        if(row.Text("kind")!=kind)throw Invalid();
        return Id(row.Text("id"));
    }
    async Task<string> UploadStream(Stream stream,string mime,bool localOnly,CancellationToken ct)
    {
        await HealthAsync("java",ct).ConfigureAwait(false);
        using var content=new StreamContent(stream);
        content.Headers.ContentType=new MediaTypeHeaderValue(mime);
        content.Headers.ContentLength=stream.Length;
        var result=await Api("uploads",ct,content,localOnly).ConfigureAwait(false);
        return UploadId(result,mime.Split('/')[0],localOnly);
    }
    public async Task<string> UploadAsync(string path,bool localOnly=false,CancellationToken ct=default)
    {
        string file=LocalPath(path);
        string mime=Path.GetExtension(file).ToLowerInvariant() switch {
            ".png"=>"image/png",".jpg" or ".jpeg"=>"image/jpeg",".webp"=>"image/webp",
            ".mp4"=>"video/mp4",".webm"=>"video/webm",".wav"=>"audio/wav",".mp3"=>"audio/mpeg",".m4a"=>"audio/mp4",
            _=>throw new TrinityException("Choose a PNG, JPEG, WebP, MP4, WebM, WAV, MP3 or M4A file.")};
        bool video=mime.StartsWith("video/",StringComparison.Ordinal);
        if((File.GetAttributes(file)&(FileAttributes.ReparsePoint|FileAttributes.Directory))!=0)
            throw new TrinityException("Choose a regular file on this PC.");
        await using var stream=new FileStream(file,FileMode.Open,FileAccess.Read,FileShare.Read,65536,
            FileOptions.Asynchronous|FileOptions.SequentialScan);
        if(stream.Length<1 || stream.Length>(video?1024L:128L)*MiB)
            throw new TrinityException(video?"Choose a video up to 1 GiB.":"Choose a nonempty file up to 128 MiB.");
        return await UploadStream(stream,mime,localOnly,ct).ConfigureAwait(false);
    }

    public void Dispose() {
        http.Dispose();
        Cleanup();
    }
}
