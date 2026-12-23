using System.Diagnostics;
using System.Net;
using System.Text.Json;

record Peer(string Label,IPAddress Address,string Id);
sealed class DeviceSetupException(string message) : Exception(message);
record Connection(IPAddress Host,Peer Device,bool Test)
{
    public int Port=>Test ? 18792 : 8792;
    public string Origin=>$"http://{Host}:{Port}";
    public static async Task<Connection> Choose(bool test){
        if(test)return new(IPAddress.Loopback,new("Local QA",IPAddress.Loopback,"test"),true);
        var (host,list)=await Devices();
        if(list.Length==0)throw new DeviceSetupException("No online iPhone or Mac was found. Open Tailscale on both devices and check that you are using the same account.");
        Console.WriteLine("Choose one online device to create and view its own current image for one hour.");
        for(int i=0;i<list.Length;i++)Console.WriteLine($"  {i+1}. {list[i].Label}  {list[i].Address}");
        while(true){
            Console.Write("Device number, or Enter to exit   ");
            string? choice=Console.ReadLine();
            if(string.IsNullOrWhiteSpace(choice))throw new OperationCanceledException();
            if(int.TryParse(choice,out var n) && n>=1 && n<=list.Length)return new(host,list[n-1],false);
            Console.WriteLine("Choose a number shown in the list.");
        }
    }
    public async Task<bool> StillPaired(){
        if(Test)return true;
        var (host,list)=await Devices();
        return host.Equals(Host) && list.Any(x=>x.Id==Device.Id && x.Address.Equals(Device.Address));
    }
    static async Task<(IPAddress,Peer[])> Devices(){
        var file=Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFiles),"Tailscale","tailscale.exe");
        if(!File.Exists(file))throw new DeviceSetupException("Install Tailscale on this PC and sign in before opening Trinity Companion.");
        var info=new ProcessStartInfo(file,"status --json"){
            UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,RedirectStandardError=true};
        using var p=Process.Start(info) ?? throw new IOException();
        using var timeout=new CancellationTokenSource(TimeSpan.FromSeconds(6));
        JsonDocument data;
        try{
            var discard=p.StandardError.BaseStream.CopyToAsync(Stream.Null,timeout.Token);
            data=await JsonDocument.ParseAsync(p.StandardOutput.BaseStream,cancellationToken:timeout.Token);
            await Task.WhenAll(discard,p.WaitForExitAsync(timeout.Token));
        }catch(OperationCanceledException){
            throw new DeviceSetupException("Tailscale did not respond. Check that it is running and try again.");
        }finally{
            if(!p.HasExited){
                try{p.Kill();}catch(InvalidOperationException){}
            }
        }
        using var document=data;
        var root=data.RootElement;
        if(p.ExitCode!=0 || root.GetProperty("BackendState").GetString()!="Running")
            throw new DeviceSetupException("Connect this PC to Tailscale, then open Trinity Companion again.");
        static IPAddress? V4(JsonElement node){
            foreach(var entry in node.GetProperty("TailscaleIPs").EnumerateArray()){
                if(IPAddress.TryParse(entry.GetString(),out var ip) && ip.GetAddressBytes() is [100, >=64 and <=127, _, _])return ip;
            }
            return null;
        }
        var self=root.GetProperty("Self");
        var host=V4(self) ?? throw new IOException();
        var user=self.GetProperty("UserID").GetInt64();
        if(user<=0)throw new IOException();
        List<Peer> list=[];
        foreach(var field in root.GetProperty("Peer").EnumerateObject()){
            var device=field.Value;
            var os=device.GetProperty("OS").GetString();
            if(os is not ("macOS" or "iOS") || !device.GetProperty("Online").GetBoolean() ||
                device.GetProperty("UserID").GetInt64()!=user || V4(device) is not IPAddress address ||
                device.GetProperty("ID").GetString() is not {Length:>0} id)continue;
            string label=new((device.GetProperty("HostName").GetString()??"").Where(c=>char.IsLetterOrDigit(c)||c==' '||c=='-').Take(52).ToArray());
            list.Add(new($"{os} · {label}",address,id));
        }
        return (host,list.OrderBy(p=>p.Label).ToArray());
    }
}
