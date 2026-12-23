using System;
using System.Diagnostics;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Security.Cryptography;
using System.Threading;
using System.Threading.Tasks;

namespace TrinityNative.Core;

public sealed partial class TrinityClient
{
    const string Release="Trinity-v2.81.0";
    const string JavaFolder=@"java-tools\jre1.8.0_321\bin";
    static readonly (string Relative,string Digest)[] Files = {
        (JavaFolder+@"\java.exe","FAA5C6546D441AFD71EC9026B8AE1BB54578792340864F8E92B04960C6228DC2"),
        (JavaFolder+@"\server\jvm.dll","1E9425A3DF96EF39645483774063A7A1C3744F304B03095D482CFE6A00A4B7F6"),
        (Release+@"\Trinity-v2.81.0.jar","799A8A45023FB2B69989E1F06452D29A35E9921414999048D106223DFE64EF7E"),
        (Release+@"\lib\gson-2.11.0.jar","57928D6E5A6EDEB2ABD3770A8F95BA44DCE45F3B23B7A9DC2B309C581552A78B"),
        (Release+@"\lib\jcodec-0.2.5.jar","890329DAD124E8B739C1D6602A59A53C8A474DADDFF265C2561E21C498496C81"),
        (Release+@"\lib\jcodec-javase-0.2.5.jar","8A72FF7560BCE1C89C1D815816D1304383BB4048AFEEB91F200B7A1E213AB6AE"),
        (Release+@"\bin\ffmpeg.exe","ED8F66CB877087A96F5BBB40A2944F0E764F2AD8870D5CB647360D912E62BC07"),
        (Release+@"\bin\ffprobe.exe","DF0199F606FAA88E9AD192732A7C3987ACFB647663534C297772E17730611A08")
    };
    readonly SemaphoreSlim launchGate=new(1);
    Process? owned;
    // Resolve one location for the entire session. Never mix a renderer from one
    // installation with another installation's models, output or media tools.
    internal static string FindInstallation(string sibling,params string[] localDirectories)
    {
        string parent=Path.GetFullPath(sibling);
        static bool InstalledHere(string path)=>File.Exists(Path.Combine(path,Release,Release+".jar")) ||
            File.Exists(Path.Combine(path,Release,"bin","ffmpeg.exe")) && File.Exists(Path.Combine(path,Release,"bin","ffprobe.exe"));
        if(InstalledHere(parent))return parent;
        foreach(string local in localDirectories){
            if(!Path.IsPathFullyQualified(local) || local.StartsWith(@"\\") || local.StartsWith("//"))continue;
            var installed=Path.GetFullPath(Path.Combine(local,"Programs","Oracle"));
            if(InstalledHere(installed))return installed;
        }
        return parent;
    }
    internal static string InstallationRoot {get;}=FindInstallation(
        Path.Combine(AppContext.BaseDirectory,".."),
        Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
        Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),"AppData","Local"));
    static string Root=>InstallationRoot;
    public bool CanStart=>port==DefaultPort && Files.All(f=>File.Exists(Path.Combine(Root,f.Relative)));
    public bool OwnsEngine=>owned is {HasExited:false};
    internal static async Task Verify(CancellationToken ct)
    {
        foreach(var (relative,hash) in Files) {
            var path=LocalPath(Path.Combine(Root,relative));
            for(string? item=path;item!=null;item=Path.GetDirectoryName(item)) {
                if((File.GetAttributes(item)&FileAttributes.ReparsePoint)!=0)
                    throw new TrinityException("Use an unmodified local Trinity installation.");
            }
            using var input=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read,65536,true);
            if(!Convert.ToHexString(await SHA256.HashDataAsync(input,ct).ConfigureAwait(false)).Equals(hash,StringComparison.Ordinal))
                throw new TrinityException("Trinity or its runtime changed. Open your trusted installation manually.");
        }
    }
    // A refused loopback connection can take longer than the HTTP connect timeout
    // on Windows. Only a successful exclusive bind tells us the port is free.
    SocketError CheckBinding()
    {
        try {
            using var probe=new Socket(AddressFamily.InterNetwork,SocketType.Stream,ProtocolType.Tcp) {
                ExclusiveAddressUse=true
            };
            probe.Bind(new IPEndPoint(IPAddress.Loopback,port));
            return SocketError.Success;
        } catch(SocketException ex) {return ex.SocketErrorCode;}
    }
    internal bool EnginePortFree=>CheckBinding()==SocketError.Success;

    async Task<bool> ConnectIfRunning(CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        if(EnginePortFree)return false;
        try {
            await HealthAsync("java",ct).ConfigureAwait(false);
            return true;
        } catch(Exception ex) when(ex is TrinityException or IOException) {
            ct.ThrowIfCancellationRequested();
            // A process may have exited while we waited for the health response.
            var status=CheckBinding();
            if(status==SocketError.Success)return false;
            if(status is SocketError.AddressAlreadyInUse or SocketError.AccessDenied)
                throw new TrinityException($"Port {port} is in use or reserved. Trinity 2.81 did not answer as expected. Wait a moment and refresh.");
            throw new TrinityException($"Could not check local port {port} ({status}). Start Trinity manually and refresh.");
        }
    }

    public async Task<bool> StartAsync(CancellationToken ct=default)
    {
        await launchGate.WaitAsync(ct).ConfigureAwait(false);
        try {
            if(await ConnectIfRunning(ct).ConfigureAwait(false))return true;
            if(!CanStart)throw new TrinityException("Restore Trinity 2.81 and java-tools in the Oracle installation folder, or start Trinity manually.");
            if(!OwnsEngine) {
                await Verify(ct).ConfigureAwait(false);
                // The companion or another window may have started it during verification.
                if(await ConnectIfRunning(ct).ConfigureAwait(false))return true;
                var start=new ProcessStartInfo(Path.Combine(Root,JavaFolder,"java.exe")) {
                    WorkingDirectory=Path.Combine(Root,Release),
                    UseShellExecute=false,CreateNoWindow=true,WindowStyle=ProcessWindowStyle.Hidden
                };
                foreach(var key in new[]{"JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS","CLASSPATH"})
                    start.Environment.Remove(key);
                foreach(string arg in new[]{"-Xmx1024m","-Dfile.encoding=UTF-8","-Djava.awt.headless=true",
                    "-jar",Path.Combine(Root,Release,Release+".jar"),"--no-browser"})start.ArgumentList.Add(arg);
                ct.ThrowIfCancellationRequested();
                owned?.Dispose();
                owned=Process.Start(start);
            }
            var watch=Stopwatch.StartNew();
            while(OwnsEngine && watch.Elapsed<TimeSpan.FromSeconds(15)) {
                await Task.Delay(250,ct).ConfigureAwait(false);
                try{await HealthAsync("java",ct).ConfigureAwait(false);return true;}
                catch(TrinityException){ }
            }
            if(!OwnsEngine && await ConnectIfRunning(ct).ConfigureAwait(false))return true;
            throw new TrinityException("Trinity 2.81 did not finish starting. Wait a moment and refresh, or open Trinity 2.81 manually.");
        } finally {launchGate.Release();}
    }

    // This legacy server has no shutdown route. Never terminate by port, PID lookup or name.
    // Idle is checked twice. Missing status or an active job leaves the process running.
    public async Task<bool> StopAsync(CancellationToken ct=default)
    {
        await launchGate.WaitAsync(ct).ConfigureAwait(false);
        try {
            if(owned is not {HasExited:false} child)return false;
            using var timeout=Deadline(ct,4);
            for(int i=0;i<2;i++) {
                if(i!=0)await Task.Delay(220,timeout.Token).ConfigureAwait(false);
                if((await JobsAsync(timeout.Token).ConfigureAwait(false)).Any(job=>!job.Terminal))return false;
            }
            if(!child.HasExited)child.Kill(entireProcessTree:false);
            await child.WaitForExitAsync(timeout.Token).ConfigureAwait(false);
            return true;
        } catch(Exception e) when(e is TrinityException or IOException or InvalidOperationException ||
                                  e is OperationCanceledException && !ct.IsCancellationRequested) {
            return false;
        } finally {launchGate.Release();}
    }
}
