using System;
using System.Buffers.Binary;
using System.Collections.Concurrent;
using System.Diagnostics;
using System.IO;
using System.Net;
using System.Net.Http;
using System.Threading;
using System.Threading.Tasks;
using static TrinityNative.Core.Protocol;

namespace TrinityNative.Core;

public sealed partial class TrinityClient
{
    readonly ConcurrentBag<string> playback=new();

    static string LocalPath(string path)
    {
        if(!Path.IsPathFullyQualified(path) || path.StartsWith(@"\\",StringComparison.Ordinal) ||
           path.StartsWith("//",StringComparison.Ordinal) || path.AsSpan(2).Contains(':'))
            throw new TrinityException("Choose a file on this PC.");
        string full=Path.GetFullPath(path);
        if(new DriveInfo(Path.GetPathRoot(full)!).DriveType==DriveType.Network)
            throw new TrinityException("Choose a local drive.");
        return full;
    }

    // Never use a filename, directory or link supplied by the service.
    async Task Download(string id,string extension,Stream target,bool preview,CancellationToken ct)
    {
        var (route,mime,limit)=extension switch {
            ".mnem"=>($"projects/{Id(id)}.mnem","application/octet-stream",48),
            ".png"=>($"results/{Id(id)}/0","image/png",preview?64:256),
            ".mp4"=>($"results/{Id(id)}/0","video/mp4",1024),
            _=>throw new TrinityException("Save as PNG, MP4 or a Mnemosyne project.")};
        using var timeout=Deadline(ct,240);
        using var message=new HttpRequestMessage(HttpMethod.Get,"api/"+route);
        using var response=await Send(message,timeout.Token).ConfigureAwait(false);
        if(response.StatusCode!=HttpStatusCode.OK || response.Content.Headers.ContentType?.MediaType!=mime ||
           response.Content.Headers.ContentLength is not long size || size<24 || size>(long)limit*MiB)
            throw new TrinityException("Check the file type and size. For a large image, use Save instead of preview.");
        using var input=await response.Content.ReadAsStreamAsync(timeout.Token).ConfigureAwait(false);
        byte[] header=new byte[extension==".mnem"?42:24];
        await input.ReadExactlyAsync(header,timeout.Token).ConfigureAwait(false);
        if(extension==".png") {
            if(!header.AsSpan(0,8).SequenceEqual(new byte[]{137,80,78,71,13,10,26,10}) ||
               !header.AsSpan(12,4).SequenceEqual("IHDR"u8)) throw Invalid();
            long w=BinaryPrimitives.ReadUInt32BigEndian(header.AsSpan(16));
            long h=BinaryPrimitives.ReadUInt32BigEndian(header.AsSpan(20));
            if(w<1 || h<1 || w>16384 || h>16384 || (preview && w*h>25000000))
                throw new TrinityException("Image dimensions are too large. Try saving the result instead.");
        } else if(extension==".mp4"?!header.AsSpan(4,4).SequenceEqual("ftyp"u8)
            :!header.AsSpan().StartsWith("{\"format\":\"mnemosyne-project\",\"version\":1,"u8))throw Invalid();
        await target.WriteAsync(header,timeout.Token).ConfigureAwait(false);
        byte[] block=new byte[65536];
        for(long n=header.Length;n<size;) {
            int count=await input.ReadAsync(block.AsMemory(0,(int)Math.Min(size-n,block.Length)),timeout.Token).ConfigureAwait(false);
            if(count==0)throw new TrinityException("The file transfer was interrupted. Try saving again.");
            await target.WriteAsync(block.AsMemory(0,count),timeout.Token).ConfigureAwait(false);
            n+=count;
        }
    }
    public async Task<byte[]> PreviewAsync(string id,CancellationToken ct=default)
    {
        using var memory=new MemoryStream();
        await Download(id,".png",memory,true,ct).ConfigureAwait(false);
        return memory.ToArray();
    }
    public Task SaveAsync(string id,string path,CancellationToken ct=default)=>SaveAsync(id,path,false,ct);
    public async Task SaveAsync(string id,string path,bool replace,CancellationToken ct=default)
    {
        var destination=LocalPath(path);
        var file=Path.Combine(Path.GetDirectoryName(destination)!,".trinity-"+Guid.NewGuid().ToString("N")+".tmp");
        bool created=false;
        try {
            await using(var output=new FileStream(file,FileMode.CreateNew,FileAccess.Write,FileShare.None,65536,true)) {
                created=true;
                await Download(id,Path.GetExtension(destination).ToLowerInvariant(),output,false,ct).ConfigureAwait(false);
            }
            ct.ThrowIfCancellationRequested();
            File.Move(file,destination,replace);
            created=false;
        } finally { if(created) DeleteTemporary(file); }
    }
    public async Task PlayAsync(string id,CancellationToken ct=default)
    {
        string file=Path.Combine(Path.GetTempPath(),"Trinity-"+Guid.NewGuid().ToString("N")+".mp4");
        await SaveAsync(id,file,ct).ConfigureAwait(false);
        playback.Add(file);
        try { Process.Start(new ProcessStartInfo(file){UseShellExecute=true})?.Dispose(); }
        catch(Exception){DeleteTemporary(file);throw new TrinityException("Save the MP4 and open it in your video player.");}
    }
    static void DeleteTemporary(string path) {
        try{File.Delete(path);}catch(Exception e) when(e is IOException or UnauthorizedAccessException){}
    }
    void Cleanup()
    {
        while(playback.TryTake(out var path)) DeleteTemporary(path);
        owned?.Dispose(); // Never terminate a renderer as a result of closing a transport.
    }
}
