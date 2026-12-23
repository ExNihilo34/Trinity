using System.Text.Json;
using System.Text.Json.Serialization;
using TrinityNative.Core;

Console.WriteLine("TRINITY   /   Private companion   /   3.0.10");
if(args.Length!=0 && !args.SequenceEqual(new[]{"--local-test"}))return 2;
var testing=args.Length==1;
try{
    var session=await Connection.Choose(testing);
    using var studio=testing ? new TrinityClient(18793) : new TrinityClient();
    if(!testing)await studio.StartAsync();
    try{await RunSession(session,studio);}
    finally{
        if(studio.OwnsEngine && !await studio.StopAsync())
            Console.WriteLine("Trinity is still running. Check the PC for active jobs.");
    }
    return 0;
}catch(OperationCanceledException){return 0;}
catch(Exception ex){
    Console.WriteLine(ex switch {
        DeviceSetupException setup=>setup.Message,
        TrinityException=>"Check the Trinity 2.81 installation or start the renderer manually and try again.",
        _=>"Check Tailscale, your connected devices and Trinity. Make sure another companion session is not running."
    });
    if(!testing && !Console.IsInputRedirected){Console.WriteLine("Press Enter to close.");Console.ReadLine();}
    return 1;
}

// One selected peer and one job. No generic proxy, historical jobs or administrative operations.
static async Task RunSession(Connection session,TrinityClient studio){
    var builder=WebApplication.CreateSlimBuilder(new WebApplicationOptions{Args=[],ContentRootPath=AppContext.BaseDirectory});
    builder.Logging.ClearProviders();
    builder.Configuration.Sources.Clear();
    builder.WebHost.ConfigureKestrel(k=>{
        k.Listen(session.Host,session.Port);
        k.AddServerHeader=false;
        k.Limits.MaxRequestBodySize=16384;
        k.Limits.MaxConcurrentConnections=12;
        k.Limits.RequestHeadersTimeout=TimeSpan.FromSeconds(8);
    });
    await using var app=builder.Build();
    using var gate=new SemaphoreSlim(1);
    Job? current=null;
    // Scope every action to what this tab actually saw, including after a restart.
    long revision=DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
    string Revision()=>revision.ToString(System.Globalization.CultureInfo.InvariantCulture);
    DateTimeOffset validUntil=DateTimeOffset.MinValue;
    async Task<EngineInfo?> Ready(string name,string mode="text-to-image"){
        try{
            var engine=await studio.HealthAsync(name);
            return (name!="local" || engine.Route=="local") && engine.CanRender(name,mode) ? engine : null;
        }catch(TrinityException){return null;}
    }
    static string DisplayModel(EngineInfo? engine){
        string name=Path.GetFileName(engine?.Model)??"";
        return name is {Length:>0 and <=160} && name.All(c=>char.IsLetterOrDigit(c) || " ._()-+".Contains(c))
            ? name : "";
    }
    static IResult Error(int code,string error)=>Results.Json(new{error},statusCode:code);
    IResult View(Job? j)=>j==null ? Results.Json(new{status="idle",revision}) :
        Results.Json(new{status=j.Status,seed=j.Seed,revision,detail=j.Status=="failed" ? "Check the renderer and prompt on the PC." : ""});
    app.Use(async (ctx,next)=>{
        var request=ctx.Request;
        var headers=ctx.Response.Headers;
        headers.CacheControl="no-store";
        headers.ContentSecurityPolicy="default-src 'none'; img-src 'self'; connect-src 'self'; style-src 'self'; script-src 'self'; frame-ancestors 'none'; base-uri 'none'; form-action 'none'";
        headers["X-Content-Type-Options"]="nosniff";
        headers["Referrer-Policy"]="no-referrer";
        headers["Cross-Origin-Resource-Policy"]="same-origin";
        headers["X-Frame-Options"]="DENY";
        if(!session.Device.Address.Equals(ctx.Connection.RemoteIpAddress) ||
            request.Host.Value!=$"{session.Host}:{session.Port}" ||
            request.Method is not ("GET" or "POST") ||
            (request.Headers.ContainsKey("Origin") && request.Headers.Origin.ToString()!=session.Origin) ||
            (request.Method=="POST" && (request.Headers.Origin.ToString()!=session.Origin ||
             request.Headers["X-Trinity"].ToString()!="1" || !request.HasJsonContentType()))){
            ctx.Response.StatusCode=403;return;
        }
        if(!await gate.WaitAsync(3000)){ctx.Response.StatusCode=429;return;}
        try{
            if(DateTimeOffset.UtcNow>validUntil || request.Method=="POST"){
                validUntil=DateTimeOffset.MinValue;
                if(!await session.StillPaired()){ctx.Response.StatusCode=403;return;}
                validUntil=DateTimeOffset.UtcNow.AddSeconds(20);
            }
            if(request.Method=="POST" && request.Headers["X-Trinity-Revision"].ToString()!=Revision()){
                await Error(409,"The session changed. Refresh and review the current picture first.").ExecuteAsync(ctx);
                return;
            }
            await next(ctx);
        }
        catch(Exception ex) when(!ctx.Response.HasStarted){
            var problem=ex is BadHttpRequestException or JsonException or TrinityException;
            await Error(problem?400:503,problem ? "Check the selected renderer, prompt and settings. For Illustration, try mountains, a city or space." :
                "Check Trinity on your PC and refresh.").ExecuteAsync(ctx);
        }
        finally{gate.Release();}
    });
    foreach(var (file,mime) in new[]{("index.html","text/html"),("app.css","text/css"),("app.js","text/javascript")}){
        var contents=await File.ReadAllBytesAsync(Path.Combine(AppContext.BaseDirectory,"wwwroot",file));
        app.MapGet(file=="index.html"?"/":"/"+file,()=>Results.Bytes(contents,mime+"; charset=utf-8"));
    }
    app.MapGet("/api/health",async ()=>{
        var local=await Ready("local");
        return Results.Json(new{local=local!=null,java=await Ready("java")!=null,model=DisplayModel(local)});
    });
    async Task Update(){
        if(current is {Terminal:false})current=await studio.StatusAsync(current.Id);
    }
    app.MapGet("/api/current",async ()=>{await Update();return View(current);});
    app.MapGet("/api/image",async (HttpRequest request)=>{
        if(request.Query["revision"].ToString()!=Revision())return Error(409,"Refresh to view the current picture.");
        await Update();
        if(current is not {Completed:true})return Error(404,"No finished picture yet.");
        return Results.Bytes(await studio.PreviewAsync(current.Id),"image/png");
    });
    // No input file, image identifier, target path or renderer may be supplied by a device.
    // The session gate remains held through encoding and download. The original is read-only.
    app.MapPost("/api/upscale",async (HttpContext context)=>{
        var request=context.Request;
        if(request.QueryString.HasValue)return Error(400,"Send only an enlargement factor.");
        using var json=await JsonDocument.ParseAsync(request.Body,new JsonDocumentOptions{MaxDepth=2},context.RequestAborted);
        var body=json.RootElement;
        if(body.ValueKind!=JsonValueKind.Object || body.EnumerateObject().Count()!=1 ||
            !body.TryGetProperty("factor",out var choice) || choice.ValueKind!=JsonValueKind.Number ||
            !choice.TryGetInt32(out var factor) || factor is not (2 or 4))
            return Error(400,"Choose a 2× or 4× enlargement.");
        await Update();
        if(current is not {Completed:true,Video:false} picture)return Error(409,"Finish a picture before enlarging it.");
        using var timeout=CancellationTokenSource.CreateLinkedTokenSource(context.RequestAborted,app.Lifetime.ApplicationStopping);
        timeout.CancelAfter(TimeSpan.FromSeconds(120));
        try{
            byte[] source=await studio.PreviewAsync(picture.Id,timeout.Token);
            byte[] png=await Upscaler.UpscalePngAsync(source,factor,timeout.Token);
            return Results.File(png,"image/png",$"Trinity-{picture.Seed}-{factor}x.png");
        }catch(TrinityException){
            return Error(422,"Could not enlarge this picture. Save the original and check the PC’s Trinity installation.");
        }catch(OperationCanceledException) when(!context.RequestAborted.IsCancellationRequested){
            return Error(504,"Enlargement timed out. Try 2× or save the original.");
        }
    });
    app.MapPost("/api/cancel",async ()=>{
        await Update();
        if(current is {Terminal:false})current=await studio.CancelAsync(current.Id);
        return View(current);
    });
    app.MapPost("/api/create",async (Input input)=>{
        await Update();
        if(current is {Terminal:false})return Error(409,"Wait for the current job or cancel it first.");
        if(input.Renderer is not ("local" or "java") || input.Seed<0 || string.IsNullOrWhiteSpace(input.Prompt) ||
            input.Prompt.Length>2000 || (input.Width,input.Height) is not ((512,512) or (768,512) or (512,768)) ||
            (input.Source && (input.Renderer!="local" || current is not {Completed:true} || input.Strength is not (>=0.01 and <=0.85))))
            return Error(400,"Check the prompt, size, seed and source.");
        string mode=input.Source?"image-to-image":"text-to-image";
        var engine=await Ready(input.Renderer,mode);
        if(engine==null)return Error(409,"Check the renderer. Local AI requires Local only in Computers.");
        if(input.Renderer=="local" && DisplayModel(engine)!=input.Model)
            return Error(409,"The model changed on your PC. Refresh and review it before creating a picture.");
        var id=input.Source ? await studio.ReuseAsync(current!.Id,true) : "";
        current=await studio.SubmitAsync(new RenderRequest{
            Mode=mode,Prompt=input.Prompt,Renderer=input.Renderer,InputId=id,
            Width=input.Width,Height=input.Height,Seed=input.Seed,Strength=input.Source?input.Strength:null
        },reviewed:engine);
        revision++;
        return View(current);
    });
    await app.StartAsync();
    if(!session.Test){
        Console.WriteLine($"Open {session.Origin} on {session.Device.Label} while connected to Tailscale.");
        Console.WriteLine($"Keep this window open. Press Ctrl+C to stop. Access ends at {DateTime.Now.AddHours(1):t} on this PC.");
    }
    using var timer=new CancellationTokenSource(TimeSpan.FromHours(1));
    await app.WaitForShutdownAsync(timer.Token);
}

[JsonUnmappedMemberHandling(JsonUnmappedMemberHandling.Disallow)]
record Input(string Prompt,string Renderer,int Width,int Height,int? Seed=null,bool Source=false,double? Strength=null,string Model="");
