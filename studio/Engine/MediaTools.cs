using System.IO;
using System.Diagnostics;
using System.Globalization;
using System.Security.Cryptography;
using System.Text;

namespace Trinity.Engine;

internal sealed class MediaTools(string engineRoot)
{
    string Binary(string name) => Path.Combine(engineRoot,"bin",name+".exe");
    string AiHome => Path.GetFullPath(Path.Combine(engineRoot,"..","java-tools","trinity-ai"));
    string Model => Path.Combine(AiHome,"upscalers","RealESRGAN_x4plus.pth");
    string Engine => Path.Combine(AiHome,"engine");
    string AiTool => Path.Combine(Engine,"sd-cli.exe");
    public bool AiInstalled => File.Exists(AiTool) && File.Exists(Model) && new FileInfo(Model).Length==67040989;

    static void RequireFile(string file)
    {
        if(!File.Exists(file) || File.GetAttributes(file).HasFlag(FileAttributes.ReparsePoint))
            throw new TrinityException("A Trinity tool is missing. Open Settings to see what to restore.");
    }

    static async Task VerifyFile(string path,string expected,CancellationToken ct)
    {
        RequireFile(path);
        await using var file=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read,131072,true);
        var digest=await SHA256.HashDataAsync(file,ct).ConfigureAwait(false);
        if(!Convert.ToHexString(digest).Equals(expected,StringComparison.OrdinalIgnoreCase))
            throw new TrinityException("A local tool or model changed. Restore the original Trinity files and try again.");
    }

    async Task VerifyAi(CancellationToken ct)
    {
        if(!AiInstalled)throw new TrinityException("Install Trinity Local AI and the Real-ESRGAN x4plus upscaler first.");
        await VerifyFile(Model,"4fa0d38905f75ac06eb49a7951b426670021be3018265fd191d2125df9d682f1",ct).ConfigureAwait(false);
        await VerifyEngine(ct).ConfigureAwait(false);
    }

    internal bool HasVideoTools => File.Exists(Binary("ffprobe")) && File.Exists(Binary("ffmpeg"));
    internal bool HasDiffusion => File.Exists(AiTool);
    async Task VerifyEngine(CancellationToken ct)
    {
        RequireFile(AiTool);
        for(string? dir=Engine;dir!=null;dir=Path.GetDirectoryName(dir))
            if(File.GetAttributes(dir).HasFlag(FileAttributes.ReparsePoint))
                throw new TrinityException("Restore the original local engine folder.");
        using var hash=IncrementalHash.CreateHash(HashAlgorithmName.SHA256);
        var files=Directory.EnumerateFiles(Engine,"*.dll").Append(AiTool)
            .OrderBy(path=>Path.GetFileName(path),StringComparer.Ordinal);
        var bytes=new byte[131072];
        foreach(string path in files) {
            RequireFile(path);
            hash.AppendData(Encoding.UTF8.GetBytes(Path.GetFileName(path)+"\0"));
            await using var file=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read,131072,true);
            int count;
            while((count=await file.ReadAsync(bytes,ct).ConfigureAwait(false))>0)hash.AppendData(bytes,0,count);
        }
        if(Convert.ToHexString(hash.GetHashAndReset())!="27979FA2B5E849FE2175EFF638BB904FB0F9F4482C0B1106B01EFE0E48B003EB")
            throw new TrinityException("Local AI failed verification. Restore the Trinity 2.81 Local AI engine.");
    }

    // Keep at most two verified readers, for the installed FFmpeg tools only.
    // FileShare.Read prevents replacement until the app exits. Never trust a timestamp as a digest.
    static readonly SemaphoreSlim validation=new(1,1);
    static readonly Dictionary<string,FileStream> installedReaders=new(StringComparer.OrdinalIgnoreCase);
    async Task CheckTool(string path,string expected,CancellationToken ct){
        if(!OperatingSystem.IsWindows() || !string.Equals(engineRoot,Installation.MediaRoot,StringComparison.OrdinalIgnoreCase)){
            await VerifyFile(path,expected,ct).ConfigureAwait(false);return;
        }
        await validation.WaitAsync(ct).ConfigureAwait(false);
        try{
            if(installedReaders.ContainsKey(path))return;
            var reader=Renderer.LockSource(path);
            try{
                await VerifyFile(path,expected,ct).ConfigureAwait(false);
                installedReaders.Add(path,reader);
            }catch{reader.Dispose();throw;}
        }finally{validation.Release();}
    }
    internal async Task CheckVideo()
    {
        await CheckTool(Binary("ffprobe"),ProbeHash,default).ConfigureAwait(false);
        await CheckTool(Binary("ffmpeg"),EncodeHash,default).ConfigureAwait(false);
    }
    internal Task CheckEngine()=>VerifyEngine(default);
    const string ProbeHash="DF0199F606FAA88E9AD192732A7C3987ACFB647663534C297772E17730611A08";
    const string EncodeHash="ED8F66CB877087A96F5BBB40A2944F0E764F2AD8870D5CB647360D912E62BC07";
    public async Task<string> Probe(string[] args,CancellationToken ct)
    {
        var path=Binary("ffprobe");
        await CheckTool(path,ProbeHash,ct).ConfigureAwait(false);
        return await Run(path,args,TimeSpan.FromSeconds(30),ct,true).ConfigureAwait(false);
    }
    public async Task Encode(string[] args,CancellationToken ct,Action<double>? progress=null)
    {
        var path=Binary("ffmpeg");
        await CheckTool(path,EncodeHash,ct).ConfigureAwait(false);
        await Run(path,["-v","error","-nostdin","-n","-xerror","-filter_threads","4","-progress","pipe:1","-nostats",..args],
            TimeSpan.FromHours(6),ct,false,progress).ConfigureAwait(false);
    }
    public async Task SuperResolve(string input,string output,CancellationToken ct)
    {
        await VerifyAi(ct).ConfigureAwait(false);
        await Run(AiTool,["-M","upscale","--upscale-model",Model,"-i",input,"-o",output,
            "--upscale-tile-size","128","-t","4"],TimeSpan.FromMinutes(45),ct,false).ConfigureAwait(false);
    }

    internal async Task Diffuse(string[] args,string folder,CancellationToken ct,Action<string>? line=null)
    {
        await VerifyEngine(ct).ConfigureAwait(false);
        await Run(AiTool,args,TimeSpan.FromMinutes(30),ct,false,null,folder,line).ConfigureAwait(false);
    }

    // Only the child started here can be stopped. Never expose media metadata or paths in a log.
    static async Task<string> Run(string path,string[] args,TimeSpan timeout,CancellationToken ct,
        bool probe,Action<double>? progress=null,string? working=null,Action<string>? report=null)
    {
        ct.ThrowIfCancellationRequested();
        using var limit=CancellationTokenSource.CreateLinkedTokenSource(ct);
        limit.CancelAfter(timeout);
        var info=new ProcessStartInfo(path) {
            WorkingDirectory=working??Path.GetDirectoryName(path)!,UseShellExecute=false,CreateNoWindow=true,
            WindowStyle=ProcessWindowStyle.Hidden,RedirectStandardOutput=true,RedirectStandardError=true,
            StandardOutputEncoding=Encoding.UTF8
        };
        foreach(var key in info.Environment.Keys.ToArray()){
            if(key.ToUpperInvariant() is not ("SYSTEMROOT" or "WINDIR" or "TEMP" or "TMP" or "USERPROFILE" or
                "APPDATA" or "LOCALAPPDATA" or "PROGRAMDATA" or "PROGRAMFILES"))info.Environment.Remove(key);
        }
        info.Environment["PATH"]=Environment.SystemDirectory;
        foreach(string arg in args)info.ArgumentList.Add(arg);
        using var child=new Process{StartInfo=info};
        try {
            if(!child.Start())throw new TrinityException("The local media tool could not start.");
        }catch(System.ComponentModel.Win32Exception){
            throw new TrinityException("Check the local Trinity media tools and Windows permissions.");
        }
        var result=new StringBuilder();
        async Task DrainOutput(){
            while(await child.StandardOutput.ReadLineAsync().ConfigureAwait(false) is string line){
                report?.Invoke(line);
                if(probe) {
                    if(result.Length+line.Length>131072)throw new TrinityException("Too many streams in the selected file.");
                    result.AppendLine(line);
                } else if(progress!=null && line.StartsWith("out_time_us=",StringComparison.Ordinal)
                    && long.TryParse(line.AsSpan(12),CultureInfo.InvariantCulture,out long time))progress(time/1e6);
            }
        }
        // Wait on the tasks instead of relying on pipe reads themselves to observe
        // cancellation. The GPU worker can be silent for an entire denoising pass.
        var errors=child.StandardError.BaseStream.CopyToAsync(Stream.Null);
        var output=DrainOutput();
        try {
            await output.WaitAsync(limit.Token).ConfigureAwait(false);
            await Task.WhenAll(errors,child.WaitForExitAsync()).WaitAsync(limit.Token).ConfigureAwait(false);
            limit.Token.ThrowIfCancellationRequested();
            if(child.ExitCode!=0)throw new TrinityException(probe ?
                "Trinity can't read this file. It may be damaged or a type Trinity does not support." :
                path.EndsWith("sd-cli.exe",StringComparison.OrdinalIgnoreCase) ?
                working!=null?"Local AI could not finish. Check your graphics memory or try 512 × 512.":
                "Real-ESRGAN could not finish. Check available graphics memory or try Lanczos." :
                "Cannot process this file. Check that the media is complete and there is enough free disk space.");
            return result.ToString();
        }catch(OperationCanceledException) when(!ct.IsCancellationRequested) {
            throw new TrinityException("The media tool took too long. Try a smaller source.");
        }finally{
            if(!child.HasExited){
                try{child.Kill(entireProcessTree:false);}catch(InvalidOperationException){}
                await child.WaitForExitAsync().ConfigureAwait(false);
            }
            // Release both readers before disposing the process or removing the scratch folder.
            // A failed read while stopping must not replace the original cancellation.
            await Task.WhenAll(output,errors).ConfigureAwait(ConfigureAwaitOptions.SuppressThrowing);
        }
    }
}
