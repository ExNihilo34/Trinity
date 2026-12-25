using System.IO;
using System.Net;
using System.Net.NetworkInformation;
using System.Net.Sockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Windows.Media.Imaging;
using Microsoft.AspNetCore.Builder;
using Microsoft.AspNetCore.Connections;
using Microsoft.AspNetCore.Hosting;
using Microsoft.AspNetCore.Http;
using Microsoft.AspNetCore.Http.Features;
using Microsoft.AspNetCore.Server.Kestrel.Core;
using Microsoft.Extensions.Logging;
using Trinity.Engine;

namespace Trinity.Phone;

/// <summary>
/// Lets a paired phone ask for pictures and videos over the home network or Tailscale.
/// It is off until someone turns it on. docs/PHONE.md describes every request.
/// </summary>
internal sealed class PhoneLink(MainWindow window) : IAsyncDisposable
{
    internal const int Port = 8793;
    const int MaximumUpload = 30 << 20, MaximumBody = 64 << 10, KeptUploads = 12;
    static readonly JsonSerializerOptions Answer = new(JsonSerializerDefaults.Web);
    static readonly JsonSerializerOptions Request = new(JsonSerializerDefaults.Web) { UnmappedMemberHandling = JsonUnmappedMemberHandling.Disallow, MaxDepth = 4 };
    readonly Studio studio = window.Studio;
    readonly SemaphoreSlim starting = new(1, 1);
    readonly List<(string Id, string File)> uploads = [];
    readonly Dictionary<string, string[]> requests = [];
    WebApplication? app;
    PairedPhones? phones;
    DirectoryInfo? inbox;

    internal string? Inbox => inbox?.FullName;
    internal bool Running => app != null;
    internal PairedPhones Phones => phones ??= new(studio.DataFolder);
    internal int BoundPort { get; private set; }

    sealed record PairBody(string Device, string Proof);
    sealed record FavoriteBody(bool Favorite);
    internal sealed record JobBody(string Mode, string? Prompt = null, string? Avoid = null, string? Style = null, int? Width = null, int? Height = null,
        int? Steps = null, int? Seed = null, int? Count = null, bool? Enhance = null, string? Source = null, double? Strength = null,
        string? Move = null, double? Seconds = null, bool? Loop = null, bool? Music = null, [property: JsonPropertyName("client_id")] string? ClientId = null);
    sealed class Refusal(int code, string text) : Exception(text) { internal int Code => code; }

    /// <summary>Home networks and Tailscale only. Anything arriving from the internet is dropped before it is read.</summary>
    internal static bool Nearby(IPAddress? address)
    {
        if (address == null) return false;
        if (address.IsIPv4MappedToIPv6) address = address.MapToIPv4();
        if (IPAddress.IsLoopback(address)) return true;
        return address.AddressFamily == AddressFamily.InterNetwork && address.GetAddressBytes() is
            [10, ..] or [192, 168, ..] or [172, >= 16 and <= 31, ..] or [100, >= 64 and <= 127, ..];
    }

    /// <summary>Addresses to type on the phone, Tailscale first because it also works away from home.</summary>
    internal static (string Address, bool Tailscale)[] Addresses()
    {
        try
        {
            return [.. NetworkInterface.GetAllNetworkInterfaces()
                .Where(n => n.OperationalStatus == OperationalStatus.Up && n.NetworkInterfaceType != NetworkInterfaceType.Loopback)
                .Select(n => n.GetIPProperties())
                .SelectMany(p => p.UnicastAddresses.Where(u => u.Address.AddressFamily == AddressFamily.InterNetwork && Nearby(u.Address))
                    .Select(u => (u.Address, Tailscale: u.Address.GetAddressBytes()[0] == 100, Routed: p.GatewayAddresses.Any(g => g.Address.AddressFamily == AddressFamily.InterNetwork))))
                .Where(a => a.Tailscale || a.Routed)
                .OrderByDescending(a => a.Tailscale)
                .Select(a => (a.Address.ToString(), a.Tailscale)).Distinct()];
        }
        catch (NetworkInformationException) { return []; }
    }

    internal async Task Start(bool thisPcOnly = false, int port = Port)
    {
        await starting.WaitAsync();
        try
        {
            if (app != null) return;
            _ = Phones;
            inbox = Directory.CreateTempSubdirectory("Trinity-phone-");
            var builder = WebApplication.CreateSlimBuilder(new WebApplicationOptions { Args = [], ContentRootPath = AppContext.BaseDirectory });
            builder.Configuration.Sources.Clear();
            builder.Logging.ClearProviders();
            builder.WebHost.UseKestrelHttpsConfiguration();
            builder.WebHost.ConfigureKestrel(k =>
            {
                k.AddServerHeader = false;
                k.Limits.MaxRequestBodySize = MaximumBody;
                k.Limits.MaxConcurrentConnections = 24;
                k.Limits.RequestHeadersTimeout = TimeSpan.FromSeconds(8);
                k.Limits.KeepAliveTimeout = TimeSpan.FromSeconds(60);
                k.Listen(thisPcOnly ? IPAddress.Loopback : IPAddress.Any, port, o =>
                {
                    o.Use(next => c => Nearby((c.RemoteEndPoint as IPEndPoint)?.Address) ? next(c) : Drop(c));
                    o.Protocols = HttpProtocols.Http1AndHttp2;
                    o.UseHttps(Phones.Certificate, h => { h.SslProtocols = SslProtocols.Tls12 | SslProtocols.Tls13; h.HandshakeTimeout = TimeSpan.FromSeconds(8); });
                });
            });
            var made = builder.Build();
            Route(made);
            try { await made.StartAsync(); }
            catch (Exception ex) when (ex is IOException or SocketException)
            {
                await made.DisposeAsync();
                throw new TrinityException($"Another program is using port {port}. Close it, then turn the phone link on again.");
            }
            BoundPort = new Uri(made.Urls.First().Replace("0.0.0.0", "127.0.0.1")).Port;
            app = made;
        }
        finally
        {
            if (app == null) ClearInbox();
            starting.Release();
        }
    }

    static Task Drop(ConnectionContext connection) { connection.Abort(); return Task.CompletedTask; }

    internal async Task Stop()
    {
        await starting.WaitAsync();
        try
        {
            phones?.DropCode();
            if (app is not { } old) return;
            app = null;
            using var limit = new CancellationTokenSource(TimeSpan.FromSeconds(2));
            try { await old.StopAsync(limit.Token); } catch (OperationCanceledException) { }
            await old.DisposeAsync();
            ClearInbox();
        }
        finally { starting.Release(); }
    }

    public async ValueTask DisposeAsync() { await Stop(); phones?.Dispose(); }

    // Only files this link created are ever removed. A picture still used by a render stays until Windows lets go of it.
    void ClearInbox()
    {
        foreach (var (_, file) in uploads) TryDelete(file);
        uploads.Clear();
        requests.Clear();
        try { inbox?.Delete(); } catch (IOException) { }
        inbox = null;
    }
    static void TryDelete(string file) { try { File.Delete(file); } catch (Exception ex) when (ex is IOException or UnauthorizedAccessException) { } }

    // Drafts, the queue and the gallery belong to the screen's thread.
    Task<T> OnScreen<T>(Func<T> work) => window.Dispatcher.InvokeAsync(work).Task;

    void Route(WebApplication web)
    {
        web.Use(async (context, next) =>
        {
            context.Response.Headers.CacheControl = "no-store";
            context.Response.Headers.XContentTypeOptions = "nosniff";
            try
            {
                // The phone app never sends an Origin. A web page always does, and no web page may use this link.
                if (context.Request.Headers.Origin.Count > 0) throw new Refusal(403, "Web pages can't use this connection.");
                string path = context.Request.Path.Value ?? "";
                if (path is not ("/v1/hello" or "/v1/pair"))
                {
                    string header = context.Request.Headers.Authorization.ToString();
                    var phone = header.StartsWith("Bearer ", StringComparison.Ordinal) ? Phones.Find(header[7..]) : null;
                    if (phone == null) { await Task.Delay(250, context.RequestAborted); throw new Refusal(401, "Pair this phone in Trinity first."); }
                    context.Items["phone"] = phone;
                }
                await next(context);
                if (context.Response is { HasStarted: false, StatusCode: 404 or 405, ContentLength: null }) await Problem(context, context.Response.StatusCode, "Trinity doesn't know that request.");
            }
            catch (OperationCanceledException) when (context.RequestAborted.IsCancellationRequested) { }
            catch (Exception ex) when (!context.Response.HasStarted)
            {
                var (code, text) = ex switch
                {
                    Refusal r => (r.Code, r.Message),
                    TrinityException t => (400, t.Message),
                    Microsoft.AspNetCore.Http.BadHttpRequestException b => (b.StatusCode, b.StatusCode == 413 ? "That file is too large." : "Trinity couldn't read that request."),
                    JsonException => (400, "Trinity couldn't read that request."),
                    IOException or UnauthorizedAccessException => (409, "The PC couldn't read or save that file."),
                    _ => (500, "Something went wrong on the PC.")
                };
                await Problem(context, code, text);
            }
        });

        web.MapGet("/v1/hello", () => Reply(new { app = "Trinity", api = 1 }));
        web.MapPost("/v1/pair", async (HttpContext context) =>
        {
            var body = await Read<PairBody>(context);
            if (Phones.Pair(body.Device ?? "", body.Proof ?? "") is not { } pair)
            {
                await Task.Delay(700, context.RequestAborted);
                throw new Refusal(401, "That code is wrong or has expired. Ask Trinity for a new one.");
            }
            return Reply(new { token = pair.Token, proof = pair.Proof });
        });
        web.MapDelete("/v1/pairing", (HttpContext context) => { Phones.Remove(((PairedPhone)context.Items["phone"]!).Id); return Reply(new { ok = true }); });

        web.MapGet("/v1/status", () => OnScreen(() => Reply(new
        {
            version = Studio.Version, model = studio.Renderer.Selected()?.Name ?? "", modes = new[] { "text-to-image", "image-to-image", "image-to-video" },
            styles = Styles.Names, moves = RenderPlan.Moves, sizes = Sizes(Shapes.Still), videoSizes = Sizes(Shapes.Motion), jobs = Jobs()
        })));

        web.MapGet("/v1/jobs", () => OnScreen(() => Reply(new { jobs = Jobs() })));
        web.MapGet("/v1/jobs/{id}", (string id) => OnScreen(() => Reply(View(Job(id)))));
        web.MapDelete("/v1/jobs/{id}", (string id) => OnScreen(() => { var job = Job(id); studio.Queue.Cancel(job); return Reply(View(job)); }));
        web.MapGet("/v1/jobs/{id}/preview", async (string id) =>
            await OnScreen(() => Job(id).PreviewPng) is { } png ? Results.Bytes(png, "image/png") : throw new Refusal(404, "No preview yet."));
        web.MapPost("/v1/jobs", async (HttpContext context) =>
        {
            var body = await Read<JobBody>(context);
            string phone = ((PairedPhone)context.Items["phone"]!).Id;
            return await OnScreen(() => Reply(new { jobs = Submit(body, phone).Select(View) }, 202));
        });

        web.MapPost("/v1/uploads", async (HttpContext context) =>
        {
            // The explicit return matters. Without it ASP.NET picks an overload that throws the answer away.
            return Reply(new { id = await Receive(context) });
        });

        web.MapGet("/v1/results", (int? offset, int? limit) => OnScreen(() =>
        {
            int from = Math.Max(0, offset ?? 0), take = Math.Clamp(limit ?? 60, 1, 200);
            return Reply(new { total = window.Files.Count, results = window.Files.Skip(from).Take(take).Select(View).ToArray() });
        }));
        web.MapGet("/v1/results/{id}/thumb", async (string id) =>
        {
            var image = await await OnScreen(() => { var file = Result(id); return studio.Pictures.Thumbnail(file.FullPath, file.ModifiedUtc, 480); });
            return image == null ? throw new Refusal(404, "This file can't be shown.") : Results.Bytes(Png(image), "image/png");
        });
        web.MapGet("/v1/results/{id}/file", async (string id) =>
        {
            var file = await OnScreen(() => Result(id));
            studio.Library.Validate(file);
            string type = Path.GetExtension(file.Name).ToLowerInvariant() switch { ".mp4" => "video/mp4", ".jpg" or ".jpeg" => "image/jpeg", _ => "image/png" };
            return Results.File(file.FullPath, type, enableRangeProcessing: true);
        });
        web.MapPost("/v1/results/{id}/favorite", async (string id, HttpContext context) =>
        {
            var body = await Read<FavoriteBody>(context);
            var file = await OnScreen(() => Result(id));
            var changed = await Task.Run(() => studio.Library.Update(file, body.Favorite, file.Label));
            await await OnScreen(window.RefreshFiles);
            return Reply(await OnScreen(() => View(changed)));
        });
    }

    static IResult Reply(object value, int code = 200) => Results.Json(value, Answer, statusCode: code);
    static Task Problem(HttpContext context, int code, string text) => Reply(new { error = text }, code).ExecuteAsync(context);
    static async Task<T> Read<T>(HttpContext context) =>
        await JsonSerializer.DeserializeAsync<T>(context.Request.Body, Request, context.RequestAborted) ?? throw new JsonException();
    static object[] Sizes((int W, int H, string Name)[] shapes) => [.. shapes.Select(s => new { name = s.Name, width = s.W, height = s.H })];
    internal static byte[] Png(BitmapSource image)
    {
        var encoder = new PngBitmapEncoder();
        encoder.Frames.Add(BitmapFrame.Create(image));
        using var stream = new MemoryStream();
        encoder.Save(stream);
        return stream.ToArray();
    }

    // Jobs
    object[] Jobs() => [.. studio.Queue.Jobs.Reverse().Take(60).Select(View)];
    RenderJob Job(string id) => studio.Queue.Jobs.FirstOrDefault(j => j.Id == id) ?? throw new Refusal(404, "That work is no longer listed.");
    object View(RenderJob job) => new
    {
        id = job.Id, mode = job.Plan.Mode, title = job.Title, state = job.State.ToString().ToLowerInvariant(), stage = job.State == JobState.Failed ? "" : job.Stage,
        fraction = Math.Round(job.Fraction, 3), secondsLeft = job.State == JobState.Running ? job.SecondsLeft : null, hasPreview = job.PreviewPng != null,
        result = job.Result is { } r && File.Exists(r.File) ? Finished(r) : null, error = job.State == JobState.Failed ? job.Stage : null
    };

    // The gallery may still be reading the folder when a job ends.
    object Finished(RenderResult r) => window.Files.FirstOrDefault(f => f.FullPath == r.File) is { } known ? View(known)
        : new { id = Id(r.File), name = r.Plan.Still ? r.Plan.Prompt : r.Plan.Treatment, kind = r.Video ? "video" : "picture", created = r.FinishedUtc, size = new FileInfo(r.File).Length, favorite = false, prompt = r.Plan.Still ? r.Plan.Prompt : null };

    RenderJob[] Submit(JobBody body, string phone)
    {
        string? key = null;
        if (body.ClientId != null)
        {
            if (!Guid.TryParse(body.ClientId, out var guid)) throw new Refusal(400, "The request number must be a UUID.");
            key = phone + guid.ToString("N");
            if (requests.TryGetValue(key, out var earlier)) return [.. studio.Queue.Jobs.Where(j => earlier.Contains(j.Id))];
        }
        var plans = Plans(body);
        if (studio.Queue.Active + plans.Length > RenderQueue.Limit) throw new Refusal(409, "The queue is full. Wait for a few renders to finish.");
        var jobs = plans.Select(studio.Queue.Add).ToArray();
        if (key != null) requests[key] = [.. jobs.Select(j => j.Id)];
        return jobs;
    }

    RenderPlan[] Plans(JobBody b)
    {
        if (b.Mode is not ("text-to-image" or "image-to-image" or "image-to-video")) throw new Refusal(400, "Choose a kind of work Trinity lists.");
        bool motion = b.Mode == "image-to-video";
        var draft = Draft.Default(b.Mode);
        var shapes = motion ? Shapes.Motion : Shapes.Still;
        int width = b.Width ?? draft.Width, height = b.Height ?? draft.Height;
        if (!shapes.Any(s => (s.W, s.H) == (width, height))) throw new Refusal(400, "Choose a size Trinity lists.");
        if (b.Steps is < 4 or > 50 || b.Strength is < .05 or > 1 || b.Seconds is < 1 or > 20 || b.Count is < 1 or > 4 || b.Seed < 0) throw new Refusal(400, "One of the settings is out of range.");
        if (b.Avoid?.Length > 1000) throw new Refusal(400, "Keep the things to avoid under 1,000 characters.");
        (draft.Prompt, draft.Avoid, draft.Style) = (b.Prompt ?? "", b.Avoid ?? "", b.Style ?? Styles.None);
        (draft.Width, draft.Height, draft.Steps) = (width, height, b.Steps ?? 20);
        draft.Enhance = b.Enhance ?? true;
        draft.Strength = b.Strength ?? .45;
        draft.Move = b.Move ?? RenderPlan.Moves[0];
        draft.Length = b.Seconds ?? 4;
        draft.Loop = b.Loop ?? false;
        if (motion) draft.Audio = b.Music == true ? "Score" : "Mute";
        if (b.Seed is { } seed) draft.Seed = seed; else draft.NewSeed();
        if (b.Mode != "text-to-image") (draft.Source, draft.Stamp) = Source(b.Source);
        string model = motion ? "" : studio.Renderer.Selected()?.FileName ?? throw new Refusal(409, "Choose a model on the PC first.");
        var plans = Enumerable.Range(0, motion ? 1 : b.Count ?? 1).Select(i => draft.Plan(model, null, i)).ToArray();
        foreach (var plan in plans) plan.Validate();
        return plans;
    }

    // Files. A phone only ever sees an identifier, never a folder or a path.
    (string File, MediaStamp? Stamp) Source(string? id)
    {
        if (uploads.FirstOrDefault(u => u.Id == id).File is { } sent) return (sent, null);
        if (window.Files.FirstOrDefault(f => Id(f.FullPath) == id) is { Video: false } file) return (file.FullPath, MediaStamp.From(file));
        throw new Refusal(404, "Choose the picture again.");
    }
    internal static string Id(string path) => Convert.ToHexStringLower(SHA256.HashData(Encoding.UTF8.GetBytes(path.ToUpperInvariant())).AsSpan(0, 12));
    LibraryFile Result(string id) => window.Files.FirstOrDefault(f => Id(f.FullPath) == id) ?? throw new Refusal(404, "That file is no longer in the gallery.");
    object View(LibraryFile file) => new
    {
        id = Id(file.FullPath), name = studio.Name(file), kind = file.Video ? "video" : "picture", created = file.ModifiedUtc, size = file.Size, favorite = file.Favorite,
        prompt = studio.History.Find(file.Name)?.Recipe is { Description.Length: > 0 } recipe ? recipe.Description : null
    };

    async Task<string> Receive(HttpContext context)
    {
        string ext = context.Request.ContentType?.Split(';')[0].Trim().ToLowerInvariant() switch
        {
            "image/jpeg" => ".jpg", "image/png" => ".png", _ => throw new Refusal(400, "Send a JPEG or PNG picture.")
        };
        if (context.Features.Get<IHttpMaxRequestBodySizeFeature>() is { IsReadOnly: false } limit) limit.MaxRequestBodySize = MaximumUpload;
        if (context.Request.ContentLength > MaximumUpload) throw new Refusal(413, "Send a picture up to 30 MB.");
        if (inbox is not { } folder) throw new Refusal(409, "The phone link is turning off.");
        string id = Convert.ToHexStringLower(RandomNumberGenerator.GetBytes(12)), file = Path.Combine(folder.FullName, id + ext);
        bool kept = false;
        try
        {
            await using (var output = new FileStream(file, FileMode.CreateNew)) await context.Request.Body.CopyToAsync(output, context.RequestAborted);
            var info = await Upscaler.InspectAsync(file, context.RequestAborted);
            if (info.Video) throw new Refusal(400, "Send a still picture.");
            await OnScreen(() =>
            {
                uploads.Add((id, file));
                // Forget the oldest pictures that no waiting work needs.
                foreach (var old in uploads.SkipLast(KeptUploads).Where(u => !studio.Queue.Jobs.Any(j => j.Active && j.Plan.Source == u.File)).ToArray())
                {
                    TryDelete(old.File);
                    uploads.Remove(old);
                }
                return true;
            });
            kept = true;
            return id;
        }
        finally { if (!kept) TryDelete(file); }
    }
}
