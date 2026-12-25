using System.IO;
using System.Net;
using System.Net.Http;
using System.Net.Http.Headers;
using System.Net.Http.Json;
using System.Security.Cryptography;
using System.Text;
using System.Text.Json;
using System.Windows.Media;
using Trinity;
using Trinity.Phone;

// Plays the part of the phone app: a secure connection, a typed code, then real requests. This PC only.
static partial class Program
{
    static string proofPrint = "";

    static async Task PhoneLinkChecks(bool real)
    {
        foreach (var (ip, near) in new[] { ("192.168.1.4", true), ("10.0.0.9", true), ("172.31.2.1", true), ("172.32.0.1", false), ("100.64.0.1", true), ("100.128.0.1", false), ("8.8.8.8", false), ("::ffff:192.168.0.3", true), ("2001:db8::1", false), ("127.0.0.1", true) })
            Check(PhoneLink.Nearby(IPAddress.Parse(ip)) == near, "nearby " + ip);

        Directory.CreateDirectory(Output);
        if (!real) { Sample("a-harbor.png", 768, 512, Colors.MidnightBlue, Colors.SandyBrown); Sample("b-meadow.png", 512, 768, Colors.SeaGreen, Colors.Khaki); }
        await Open(1440, 900, real ? null : Pretend);
        var link = window.Phone;
        Check(!link.Running && !window.Studio.Settings.Phone, "the phone link starts off");
        Check(!File.Exists(Path.Combine(Data, "phones.dat")), "nothing is created before it is turned on");
        window.Go("Settings");
        await window.Settings.SwitchPhone(true, true, 0); await Settle(400);
        Check(link.Running && window.Settings.PhonePanel.IsVisible, "the switch turns it on");
        Click(window.Settings.PairButton);
        string code = window.Settings.CodeText.Text.Replace("-", "");
        Check(code.Length == 12, "a code appears");
        // The documentation picture must not show this PC's real addresses.
        window.Settings.PhoneAddresses.Children.Clear();
        window.Settings.PhoneAddresses.Children.Add(Ui.Words("100.101.102.103   Tailscale, works anywhere"));
        await Shot("30-phone-pair"); Inspect("phone");

        using var http = new HttpClient(new SocketsHttpHandler
        {
            SslOptions = new() { RemoteCertificateValidationCallback = (_, cert, _, _) => { proofPrint = cert!.GetCertHashString(HashAlgorithmName.SHA256); return true; } }
        }) { BaseAddress = new($"https://127.0.0.1:{link.BoundPort}"), Timeout = TimeSpan.FromSeconds(60) };
        async Task<(int Code, JsonElement Body)> Ask(HttpMethod method, string path, object? body = null)
        {
            using var request = new HttpRequestMessage(method, path) { Content = body == null ? null : body as HttpContent ?? JsonContent.Create(body) };
            using var answer = await http.SendAsync(request);
            string text = await answer.Content.ReadAsStringAsync();
            return ((int)answer.StatusCode, JsonDocument.Parse(text == "" ? "{}" : text).RootElement);
        }
        Task<(int Code, JsonElement Body)> Get(string path) => Ask(HttpMethod.Get, path);
        Task<(int Code, JsonElement Body)> Post(string path, object body) => Ask(HttpMethod.Post, path, body);
        string Hmac(string text) => Convert.ToHexStringLower(HMACSHA256.HashData(Encoding.UTF8.GetBytes(code), Encoding.UTF8.GetBytes(text + "|" + proofPrint)));

        var hello = await Get("/v1/hello");
        Check(hello.Code == 200 && hello.Body.GetProperty("api").GetInt32() == 1 && hello.Body.EnumerateObject().Count() == 2, "hello says only what it is");
        foreach (string path in new[] { "/v1/status", "/v1/jobs", "/v1/results", "/v1/results/x/file", "/v1/other", "/" })
            Check((await Get(path)).Code == 401, "unpaired phones get nothing from " + path);
        Check((await Post("/v1/pair", new { device = "Stranger", proof = new string('0', 64) })).Code == 401, "a wrong code is refused");
        Check((await Post("/v1/pair", new { device = "Stranger", proof = "zz" })).Code == 401, "a broken proof is refused");
        var pair = await Post("/v1/pair", new { device = "Test iPhone", proof = Hmac("trinity-phone") });
        Check(pair.Code == 200 && pair.Body.GetProperty("proof").GetString() == Hmac("trinity-pc"), "the right code pairs, and the PC proves itself");
        Check((await Post("/v1/pair", new { device = "Second", proof = Hmac("trinity-phone") })).Code == 401, "a code works once");
        http.DefaultRequestHeaders.Authorization = new AuthenticationHeaderValue("Bearer", pair.Body.GetProperty("token").GetString());
        await Settle(400); Check(!window.Settings.CodeCard.IsVisible && window.Settings.PhoneList.Children.Count == 1, "the paired phone is listed and the code is gone");
        Check(!Encoding.UTF8.GetString(File.ReadAllBytes(Path.Combine(Data, "phones.dat"))).Contains("Test iPhone"), "the saved pairing is encrypted");

        var status = (await Get("/v1/status")).Body;
        Check(status.GetProperty("version").GetString() == Studio.Version && status.GetProperty("sizes").GetArrayLength() == Shapes.Still.Length && status.GetProperty("moves").GetArrayLength() == 8 && status.GetProperty("styles").GetArrayLength() == 11 && status.GetProperty("videoSizes").GetArrayLength() == 5, "status lists the choices");

        async Task<JsonElement> Finish(string id)
        {
            for (int i = 0; i < 900; i++)
            {
                var job = (await Get("/v1/jobs/" + id)).Body;
                if (job.GetProperty("state").GetString() is not ("waiting" or "running")) return job;
                if (job.GetProperty("hasPreview").GetBoolean()) { using var p = await http.GetAsync($"/v1/jobs/{id}/preview"); previews += p.IsSuccessStatusCode && (await p.Content.ReadAsByteArrayAsync())[0] == 0x89 ? 1 : 0; }
                await Task.Delay(120);
            }
            throw new TimeoutException();
        }
        string client = Guid.NewGuid().ToString();
        var ask = new { mode = "text-to-image", prompt = "a small harbor at dawn", style = "Watercolor", steps = 12, client_id = client };
        var made = await Post("/v1/jobs", ask);
        Check(made.Code == 202 && made.Body.GetProperty("jobs").GetArrayLength() == 1, "a phone can start a picture");
        string id = made.Body.GetProperty("jobs")[0].GetProperty("id").GetString()!;
        var twice = await Post("/v1/jobs", ask);
        Check(twice.Body.GetProperty("jobs")[0].GetProperty("id").GetString() == id && window.Studio.Queue.Jobs.Count == 1, "asking twice makes one job");
        var done = await Finish(id);
        Check(done.GetProperty("state").GetString() == "done" && done.GetProperty("result").GetProperty("kind").GetString() == "picture", "the picture finishes " + done);
        Check(previews > 0, "the phone sees the picture forming");
        string result = done.GetProperty("result").GetProperty("id").GetString()!;
        await Until(() => window.Files.Any(f => PhoneLink.Id(f.FullPath) == result));
        var results = (await Get("/v1/results")).Body;
        Check(results.GetProperty("results")[0].GetProperty("id").GetString() == result && results.GetProperty("results")[0].GetProperty("prompt").GetString() == "a small harbor at dawn", "the gallery lists it first");
        Check(!results.ToString().Contains(root.Replace("\\", "\\\\")) && !results.ToString().Contains("output"), "no folder is revealed");
        Check((await Get("/v1/results?offset=1&limit=1")).Body.GetProperty("results").GetArrayLength() <= 1, "results come in pages");
        string onDisk = window.Files.First(f => PhoneLink.Id(f.FullPath) == result).FullPath;
        Check((await http.GetByteArrayAsync($"/v1/results/{result}/file")).AsSpan().SequenceEqual(File.ReadAllBytes(onDisk)), "the full file arrives unchanged");
        using (var part = new HttpRequestMessage(HttpMethod.Get, $"/v1/results/{result}/file") { Headers = { Range = new(0, 9) } })
        using (var answer = await http.SendAsync(part)) Check((int)answer.StatusCode == 206 && answer.Content.Headers.ContentLength == 10, "part of a file can be asked for");
        Check((await http.GetByteArrayAsync($"/v1/results/{result}/thumb"))[1] == 'P', "a small picture arrives");
        var starred = await Post($"/v1/results/{result}/favorite", new { favorite = true });
        Check(starred.Code == 200 && starred.Body.GetProperty("favorite").GetBoolean() && window.Files.First(f => f.FullPath == onDisk).Favorite, "a favorite shows on the PC " + starred.Body);

        ByteArrayContent Picture(byte[] bytes, string type) => new(bytes) { Headers = { ContentType = new(type) } };
        var upload = await Post("/v1/uploads", Picture(File.ReadAllBytes(onDisk), "image/png"));
        Check(upload.Code == 200, "a picture can be sent " + upload.Body);
        string sent = upload.Body.GetProperty("id").GetString()!;
        var edit = await Post("/v1/jobs", new { mode = "image-to-image", prompt = "the same harbor at night", source = sent, strength = .5, steps = 8 });
        Check(edit.Code == 202, "a sent picture can be edited " + edit.Body);
        var move = await Post("/v1/jobs", new { mode = "image-to-video", source = result, move = "Drift", seconds = 1, music = true });
        Check(move.Code == 202, "a result can become a video " + move.Body);
        Check((await Finish(edit.Body.GetProperty("jobs")[0].GetProperty("id").GetString()!)).GetProperty("state").GetString() == "done", "the edit finishes");
        var film = await Finish(move.Body.GetProperty("jobs")[0].GetProperty("id").GetString()!);
        Check(film.GetProperty("state").GetString() == "done", "the video finishes " + film);
        if (real) Check(film.GetProperty("result").GetProperty("kind").GetString() == "video", "the video is a video");

        // Wrong requests explain themselves and change nothing.
        int before = window.Studio.Queue.Jobs.Count;
        foreach (var (body, why) in new (object, string)[]
        {
            (new { mode = "text-to-image" }, "no words"), (new { mode = "text-to-image", prompt = "x", width = 500, height = 500 }, "size"), (new { mode = "text-to-image", prompt = "x", steps = 500 }, "steps"),
            (new { mode = "text-to-image", prompt = "x", style = "Other" }, "style"), (new { mode = "video-to-video", prompt = "x" }, "mode"), (new { mode = "text-to-image", prompt = "x", path = "C:\\" }, "unknown field"),
            (new { mode = "text-to-image", prompt = "x", count = 9 }, "count"), (new { mode = "image-to-video", source = sent, move = "Spin" }, "move"), (new { mode = "text-to-image", prompt = "x", client_id = "1" }, "request number")
        })
        {
            var answer = await Post("/v1/jobs", body);
            Check(answer.Code == 400 && answer.Body.GetProperty("error").GetString()!.EndsWith('.'), $"refused: {why} ({answer.Code} {answer.Body})");
        }
        Check((await Post("/v1/jobs", new { mode = "image-to-image", prompt = "x", source = "../../secret" })).Code == 404, "an invented source is refused");
        Check((await Post("/v1/jobs", new StringContent("{ broken", Encoding.UTF8, "application/json"))).Code == 400, "broken text is refused");
        Check((await Post("/v1/jobs", new StringContent(new string(' ', 70000), Encoding.UTF8, "application/json"))).Code == 413, "a huge request is refused");
        Check((await Post("/v1/uploads", Picture(Encoding.UTF8.GetBytes("not a picture at all, sorry"), "image/png"))).Code == 400, "a fake picture is refused");
        Check((await Post("/v1/uploads", Picture([1], "text/html"))).Code == 400, "another file type is refused");
        Check((await Get("/v1/results/..%2F..%2Fstudio.json/file")).Code == 404, "a path is not an identifier");
        using (var web = new HttpRequestMessage(HttpMethod.Get, "/v1/status")) { web.Headers.Add("Origin", "https://example.com"); using var answer = await http.SendAsync(web); Check((int)answer.StatusCode == 403, "web pages are refused"); }
        Check(window.Studio.Queue.Jobs.Count == before, "refused requests start nothing");

        var three = await Post("/v1/jobs", new { mode = "text-to-image", prompt = "three boats", count = 3, seed = 5, steps = 30 });
        var ids = three.Body.GetProperty("jobs").EnumerateArray().Select(j => j.GetProperty("id").GetString()!).ToArray();
        foreach (string j in ids) await Ask(HttpMethod.Delete, "/v1/jobs/" + j);
        foreach (string j in ids) Check((await Finish(j)).GetProperty("state").GetString() == "cancelled", "a phone can stop its work");
        await Shot("31-phone-paired");
        Check((await Get("/v1/jobs")).Body.GetProperty("jobs").GetArrayLength() == window.Studio.Queue.Jobs.Count, "all work is listed");
        string firstInbox = link.Inbox!;

        // Pairing survives a restart of the link. Removing the phone ends it.
        await window.Settings.SwitchPhone(false);
        Check(!link.Running && !window.Studio.Settings.Phone, "the switch turns it off");
        try { await http.GetAsync("/v1/hello"); Check(false, "nothing answers when it is off"); } catch (HttpRequestException) { Check(true, "nothing answers when it is off"); }
        await window.Settings.SwitchPhone(true, true, link.BoundPort);
        var back = await Get("/v1/status");
        Check(back.Code == 200, $"the phone reconnects without pairing again ({back.Code} {back.Body.ToString()[..Math.Min(200, back.Body.ToString().Length)]})");
        Check((await Ask(HttpMethod.Delete, "/v1/pairing")).Code == 200 && (await Get("/v1/status")).Code == 401, "a phone can forget the PC");
        string last = link.Phones.NewCode().Code;
        for (int i = 0; i < 5; i++) link.Phones.Pair("x", new string('0', 64));
        code = last.Replace("-", "");
        Check((await Post("/v1/pair", new { device = "Late", proof = Hmac("trinity-phone") })).Code == 401, "five wrong tries end a code");
        string inbox = link.Inbox!;
        await window.Settings.SwitchPhone(false);
        Check(!Directory.Exists(inbox) && !Directory.Exists(firstInbox), "sent pictures are cleared");
    }
    static int previews;
}
