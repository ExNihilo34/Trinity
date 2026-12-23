using TrinityNative.Core;
using System.Net;
using System.Net.Sockets;
using System.Text;
using System.Text.Json;

static class ClientChecks
{
    const string Id="abcdef1234567890abcdef1234567890";
    static readonly string[] Modes=["text-to-image","image-to-image","image-to-video","video-to-video"];
    static readonly byte[] Png=Convert.FromBase64String("iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+aD0sAAAAASUVORK5CYII=");
    static readonly byte[] Movie="\0\0\0\u0018ftypisom0000isomiso2"u8.ToArray();
    static readonly byte[] Sound="RIFF0000WAVEfmt 0000000000000000"u8.ToArray();
    static readonly byte[] Project="{\"format\":\"mnemosyne-project\",\"version\":1,\"layers\":[]}"u8.ToArray();
    static string mode=Modes[0], renderer="local", state="queued", upload="image";
    static bool redirect, unconfirmed, badMedia, wrongVersion, unmarked;
    static int submitted,requests;
    static void Check(bool condition,string message="Unexpected test outcome") {
        if(!condition)throw new InvalidOperationException(message);
    }
    static async Task Reject(Func<Task> call) {
        try {await call();} catch(TrinityException){return;}
        throw new Exception("Unexpected acceptance.");
    }
    static object JobRow()=>new {id=Id,mode,renderer,status=state,detail="Testing",seed=17,prompt="A lighthouse",
        recipe=new{width=512,height=512,model="Sample",route="local"},private_source=!unmarked,results=new[]{new{kind="image",url="never-used"}}};

    static async Task Serve(TcpListener server,CancellationToken ct)
    {
        try {
            while(!ct.IsCancellationRequested) {
                using var c=await server.AcceptTcpClientAsync(ct);
                var stream=c.GetStream();
                using var header=new MemoryStream();
                while(header.Length<16384) {
                    var b=new byte[1]; await stream.ReadExactlyAsync(b,ct);header.WriteByte(b[0]);
                    if(header.GetBuffer().AsSpan(0,(int)header.Length).EndsWith("\r\n\r\n"u8))break;
                }
                var lines=Encoding.ASCII.GetString(header.ToArray()).Split("\r\n",StringSplitOptions.RemoveEmptyEntries);
                var req=lines[0].Split(' ');
                var fields=lines.Skip(1).Select(s=>s.Split(':',2)).ToDictionary(x=>x[0],x=>x[1].Trim(),StringComparer.OrdinalIgnoreCase);
                Check(fields["X-Trinity"]=="1" && !fields.ContainsKey("Cookie") && !fields.ContainsKey("Authorization"),"Headers");
                byte[] body=new byte[int.Parse(fields.GetValueOrDefault("Content-Length","0"))];
                if(req[0]=="POST")Check(body.Length>0 && !fields.ContainsKey("Transfer-Encoding"),"Requires fixed length");
                await stream.ReadExactlyAsync(body,ct);
                requests++;
                string route=req[1], mime="application/json",status="200 OK",extra="";
                byte[] data;
                if(redirect){status="302 Found";extra="Location: /must-not-follow\r\n";data="{}"u8.ToArray();}
                else if(route is "/api/java" or "/api/local" or "/api/comfy") {
                    data=JsonSerializer.SerializeToUtf8Bytes(new{version=wrongVersion?"0.1.0":"2.81.0",demo=false,
                        engine=new{online=true,detail="On demand · Sample",route="local",checkpoints=new[]{"example.safetensors"}},
                        workflows=Modes.Select(m=>new{mode=m,ready=true,ai_restyle=m=="video-to-video"})});
                } else if(route=="/api/uploads" || route==$"/api/jobs/{Id}/source"){
                    if(route=="/api/uploads"){
                        Check(fields["X-Trinity-Local-Only"]=="1","Privacy opt in");
                        Check(body.SequenceEqual(upload switch{"image"=>Png,"audio"=>Sound,_=>Movie}),"File bytes changed");
                        Check(fields["Content-Type"]==(upload switch{"image"=>"image/png","audio"=>"audio/wav",_=>"video/mp4"}),"Incorrect source type");
                    }else Check(Encoding.UTF8.GetString(body)=="{}","Incorrect reuse action");
                    status="201 Created";data=JsonSerializer.SerializeToUtf8Bytes(new{id=Id,kind=upload,private_source=!unconfirmed});
                } else if(route=="/api/jobs" && req[0]=="GET") {
                    data=JsonSerializer.SerializeToUtf8Bytes(new{jobs=new[]{JobRow()}});
                } else if(route=="/api/jobs"){
                    var spec=JsonDocument.Parse(body).RootElement;
                    Check(spec.GetProperty("mode").GetString()==mode && spec.GetProperty("renderer").GetString()==renderer);
                    Check(spec.GetProperty("seed").GetInt32()==17);
                    if(mode!="text-to-image")Check(spec.GetProperty("input_id").GetString()==Id);
                    if(mode=="image-to-image")Check(spec.GetProperty("strength").GetDouble()==.25);
                    if(mode=="image-to-video")Check(spec.GetProperty("frames").GetInt32()==33);
                    if(mode=="video-to-video")Check(spec.GetProperty("ai_restyle").GetBoolean());
                    submitted++;status="202 Accepted";data=JsonSerializer.SerializeToUtf8Bytes(JobRow());
                }else if(route==$"/api/jobs/{Id}")data=JsonSerializer.SerializeToUtf8Bytes(JobRow());
                else if(route==$"/api/jobs/{Id}/cancel"){
                    Check(req[0]=="POST" && Encoding.UTF8.GetString(body)=="{}");state="cancelled";data=JsonSerializer.SerializeToUtf8Bytes(JobRow());
                }else if(route==$"/api/results/{Id}/0"){
                    bool video=mode.EndsWith("-to-video",StringComparison.Ordinal);
                    data=video || badMedia?Movie:Png;mime=video?"video/mp4":"image/png";
                }else if(route==$"/api/projects/{Id}.mnem"){
                    mime="application/octet-stream";data=Project;
                }else throw new Exception("Unexpected local route.");
                await stream.WriteAsync(Encoding.ASCII.GetBytes($"HTTP/1.1 {status}\r\nContent-Type: {mime}\r\nContent-Length: {data.Length}\r\n{extra}Connection: close\r\n\r\n"),ct);
                await stream.WriteAsync(data,ct);
            }
        }catch(OperationCanceledException) when(ct.IsCancellationRequested){}
    }
    static async Task StartupChecks()
    {
        using var listener=new TcpListener(IPAddress.Loopback,0);
        listener.Start();
        int port=((IPEndPoint)listener.LocalEndpoint).Port;
        using var client=new TrinityClient(port);
        Check(!client.EnginePortFree);
        using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(12));
        var waiting=client.StartAsync(timeout.Token);
        using(var silent=await listener.AcceptTcpClientAsync(timeout.Token)) {
            try {await waiting;throw new Exception("Accepted an unresponsive service.");}
            catch(TrinityException ex) {Check(ex.Message.Contains(port.ToString()) && !client.OwnsEngine);}
        }
        using var cancel=CancellationTokenSource.CreateLinkedTokenSource(timeout.Token);
        var cancelled=client.StartAsync(cancel.Token);
        using(var silent=await listener.AcceptTcpClientAsync(timeout.Token)) {
            cancel.Cancel();
            try {await cancelled;throw new Exception("Ignored caller cancellation.");}
            catch(OperationCanceledException) when(!timeout.IsCancellationRequested) {}
        }
        // Use a fresh port so closing accepted sockets cannot interfere with the free-port test.
        using var reserve=new TcpListener(IPAddress.Loopback,0);
        reserve.Start();
        using var offline=new TrinityClient(((IPEndPoint)reserve.LocalEndpoint).Port);
        reserve.Stop();
        Check(offline.EnginePortFree && !offline.CanStart);
        using var fast=new CancellationTokenSource(TimeSpan.FromSeconds(1));
        try {await offline.StartAsync(fast.Token);throw new Exception("Started an uninstalled renderer.");}
        catch(TrinityException ex) {Check(ex.Message.Contains("java-tools"),"A free port was misreported as occupied.");}
        Check(offline.EnginePortFree && !offline.OwnsEngine);
    }
    static async Task Main()
    {
        await StartupChecks();
        using var server=new TcpListener(IPAddress.Loopback,0);
        server.Start();
        using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(20));
        Task fixture=Serve(server,timeout.Token);
        using var client=new TrinityClient(((IPEndPoint)server.LocalEndpoint).Port);
        string dir=Path.Combine(AppContext.BaseDirectory,"synthetic-"+Guid.NewGuid().ToString("N"));
        Directory.CreateDirectory(dir);
        string input=Path.Combine(dir,"sample.png"),movie=Path.Combine(dir,"sample.mp4");
        try{
            var candidate=Path.Combine(dir,"Programs","Oracle");
            string sibling=Path.Combine(dir,"sibling");
            Check(TrinityClient.FindInstallation(sibling,dir)==sibling,"fallback without installation");
            void Stage(string folder){
                var engine=Directory.CreateDirectory(Path.Combine(folder,"Trinity-v2.81.0"));
                File.WriteAllText(Path.Combine(engine.FullName,"Trinity-v2.81.0.jar"),"fixture");
            }
            Stage(candidate);
            Check(TrinityClient.FindInstallation(sibling,dir)==candidate,"locate installed engine");
            Stage(sibling);
            Check(TrinityClient.FindInstallation(sibling,dir)==sibling,"sibling installation takes precedence");
            Directory.Delete(sibling,true);
            Directory.Delete(Path.Combine(dir,"Programs"),true);
            Check(!client.CanStart && !client.OwnsEngine && !await client.StopAsync());
            Check(!client.EnginePortFree && await client.StartAsync(timeout.Token));
            Check(!client.OwnsEngine && !await client.StopAsync(),"Reused engine became owned.");
            wrongVersion=true;
            await Reject(()=>client.StartAsync(timeout.Token));
            Check(!client.OwnsEngine && !client.EnginePortFree);
            wrongVersion=false;
            Console.WriteLine("PASS startup: free port, unresponsive service, cancellation, reuse, wrong version, ownership.");
            foreach(var engine in new[]{"local","comfy","java"}){
                var info=await client.HealthAsync(engine);
                Check(info.Online && info.Workflows.Length==4 && info.Workflows[3].AiRestyle && info.Checkpoints.Length==1);
            }
            File.WriteAllBytes(input,Png);
            File.WriteAllBytes(movie,Movie);
            var wav=Path.Combine(dir,"track.wav");
            File.WriteAllBytes(wav,Sound);
            upload="audio";
            Check(await client.UploadAsync(wav,true)==Id,"private soundtrack acknowledged");
            unconfirmed=true;
            await Reject(()=>client.UploadAsync(wav,true));
            unconfirmed=false;
            foreach(var m in Modes){
                mode=m;state="queued";renderer=mode=="image-to-video"?"java":"local";
                upload=m=="video-to-video"?"video":"image";
                string source=mode=="text-to-image"?"":await client.UploadAsync(upload=="image"?input:movie,true);
                var job=await client.SubmitAsync(new(){Mode=mode,Renderer=renderer,Prompt="A lighthouse",InputId=source,
                    Seed=17,Frames=33,Fps=12,Strength=.25,AiRestyle=true});
                Check(!job.Terminal && job.Seed==17);
                state="running";Check((await client.StatusAsync(Id)).Status=="running");
                Check((await client.JobsAsync()).Single().Id==Id);
                Check((await client.CancelAsync(Id)).Status=="cancelled");
                state="completed";Check((await client.StatusAsync(Id)).Completed);
                string saved=Path.Combine(dir,m+(job.Video?".mp4":".png"));
                await client.SaveAsync(Id,saved);
                Check(File.ReadAllBytes(saved).SequenceEqual(job.Video?Movie:Png));
                if(!job.Video){
                    Check((await client.PreviewAsync(Id)).SequenceEqual(Png));
                    Check(await client.ReuseAsync(Id,true)==Id);
                    await client.SaveAsync(Id,Path.Combine(dir,m+".mnem"));
                    badMedia=true;
                    await Reject(()=>client.SaveAsync(Id,saved,true));
                    Check(File.ReadAllBytes(saved).SequenceEqual(Png));badMedia=false;
                }
            }
            Check(submitted==4);
            var health=await client.HealthAsync("local");
            var review=new RenderRequest{Mode=mode,Renderer="local",Prompt="A lighthouse",InputId=Id,Seed=17,AiRestyle=true};
            await Reject(()=>client.SubmitAsync(review,default,health with{Model="Different"}));
            await Reject(()=>client.SubmitAsync(review,default,health with{Route="auto"}));
            Check(submitted==4,"no submission after model or routing change");
            unmarked=true;
            Check(await client.ReuseAsync(Id,true)==Id,"unmarked video re-uploaded privately");
            unconfirmed=true;
            await Reject(()=>client.ReuseAsync(Id,true));
            unmarked=false;
            Console.WriteLine("PASS installation discovery, routing changes and private video reuse.");
            unconfirmed=true;upload="image";
            await Reject(()=>client.UploadAsync(input,true));
            int count=requests;
            await Reject(()=>client.StatusAsync("../jobs"));
            Check(requests==count);
            wrongVersion=true;
            await Reject(()=>client.UploadAsync(input,true));
            Check(requests==count+1);
            redirect=true;
            await Reject(()=>client.HealthAsync("java"));
            Check(requests==count+2);
            Check(!Directory.EnumerateFiles(dir,"*.tmp").Any());
            Console.WriteLine($"PASS {requests} local requests. Four modes, private uploads, queue, cancel, refinement, save, bad media, redirects, version, path, ownership.");
        }finally{
            timeout.Cancel();
            await fixture;
            foreach(string file in Directory.EnumerateFiles(dir))File.Delete(file);
            Directory.Delete(dir);
        }
    }
}
