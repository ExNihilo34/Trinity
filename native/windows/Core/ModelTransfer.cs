using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Text.Json;
using System.Threading;
using System.Threading.Tasks;

namespace TrinityNative.Core;

public sealed partial class ModelDownloads
{
    string Partial(ModelOffer offer)
    {
        if(!Valid(offer))throw new TrinityException("Invalid model details. Find the model again.");
        var path=Path.Combine(library.Folder,".trinity-"+offer.Hash+".part");
        foreach(string f in new[]{path,path+".json"})
            if(File.Exists(f) && (File.GetAttributes(f)&FileAttributes.ReparsePoint)!=0)
                throw new TrinityException("A saved download is a link. Check the models folder.");
        return path;
    }

    public long SavedBytes(ModelOffer offer)
    {
        try {
            var info=new FileInfo(Partial(offer));
            return info.Exists?info.Length:0;
        } catch(Exception ex) when(ex is IOException or TrinityException or UnauthorizedAccessException){return 0;}
    }

    public List<ModelOffer> Paused()
    {
        var result=new List<ModelOffer>();
        if(!Directory.Exists(library.Folder))return result;
        foreach(var file in new DirectoryInfo(library.Folder).EnumerateFiles(".trinity-*.part.json").Take(300)) {
            try {
                if(file.Length>16384 || (file.Attributes&FileAttributes.ReparsePoint)!=0)continue;
                var offer=JsonSerializer.Deserialize<ModelOffer>(File.ReadAllBytes(file.FullName));
                if(offer!=null && Valid(offer) && Partial(offer)+".json"==file.FullName && SavedBytes(offer)>0)
                    result.Add(offer);
            } catch(Exception e) when(e is IOException or UnauthorizedAccessException or JsonException or TrinityException){ }
        }
        return result;
    }

    public void Discard(ModelOffer offer)
    {
        using var locked=library.Lock();
        var path=Partial(offer);
        File.Delete(path);
        File.Delete(path+".json");
    }

    static void SaveOffer(string path,ModelOffer offer)
    {
        string tmp=path+"."+Guid.NewGuid().ToString("N")+".tmp";
        try {
            using(var s=new FileStream(tmp,FileMode.CreateNew,FileAccess.Write,FileShare.None))
                JsonSerializer.Serialize(s,offer);
            File.Move(tmp,path+".json",true);
        } finally { File.Delete(tmp); }
    }

    // Read only the header of a new file before committing to a multi-gigabyte transfer.
    static async Task CheckFirstBlock(Stream input,long size,Stream output,CancellationToken ct)
    {
        var len=new byte[8];
        await input.ReadExactlyAsync(len,ct).ConfigureAwait(false);
        var n=BinaryPrimitives.ReadInt64LittleEndian(len);
        if(n is <2 or >8388608)throw new TrinityException("This is not a complete SD 1.5 Safetensors file.");
        var header=new byte[(int)n];
        await input.ReadExactlyAsync(header,ct).ConfigureAwait(false);
        ModelLibrary.ValidateHeader(header,size);
        await output.WriteAsync(len,ct).ConfigureAwait(false);
        await output.WriteAsync(header,ct).ConfigureAwait(false);
    }

    async Task Transfer(ModelOffer o,string path,long offset,IProgress<ModelProgress> progress,CancellationToken ct)
    {
        using var response=await GetAsync(new Uri(o.DownloadUrl),offset,ct).ConfigureAwait(false);
        var range=response.Content.Headers.ContentRange;
        if(offset>0 && (response.StatusCode!=HttpStatusCode.PartialContent || range?.Unit!="bytes" ||
                        range.From!=offset || range.To!=o.Size-1 || range.Length!=o.Size))
            throw new TrinityException("The host could not resume this file. Discard the partial download and retry.");
        if((offset==0 && response.StatusCode!=HttpStatusCode.OK) ||
            response.Content.Headers.ContentLength is long bytes && bytes!=o.Size-offset ||
            response.Content.Headers.ContentEncoding.Count!=0)
            throw new TrinityException("The download size changed. Refresh the source and try again.");
        await using var source=await response.Content.ReadAsStreamAsync(ct).ConfigureAwait(false);
        string scratch=path+"."+Guid.NewGuid().ToString("N")+".tmp";
        bool ready=false;
        try {
            await using var sink=new FileStream(scratch,FileMode.CreateNew,FileAccess.Write,
                FileShare.None,131072,FileOptions.Asynchronous|FileOptions.SequentialScan);
            using var idle=CancellationTokenSource.CreateLinkedTokenSource(ct);
            if(offset>0) {
                progress.Report(new("Preparing to resume",0,offset));
                await using var old=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read,131072,
                        FileOptions.Asynchronous|FileOptions.SequentialScan);
                if(old.Length!=offset)throw new TrinityException("The saved download changed. Refresh the library.");
                await old.CopyToAsync(sink,1048576,ct).ConfigureAwait(false);
            } else {
                idle.CancelAfter(TimeSpan.FromSeconds(60));
                await CheckFirstBlock(source,o.Size,sink,idle.Token).ConfigureAwait(false);
            }
            ready=true;
            var buffer=new byte[512*1024];
            long next=0;
            while(sink.Position<o.Size) {
                idle.CancelAfter(TimeSpan.FromSeconds(60));
                int n=await source.ReadAsync(buffer.AsMemory(0,(int)Math.Min(buffer.Length,o.Size-sink.Position)),idle.Token).ConfigureAwait(false);
                if(n==0)throw new TrinityException("The connection ended early. Resume from the library.");
                await sink.WriteAsync(buffer.AsMemory(0,n),ct).ConfigureAwait(false);
                if(sink.Position>=next||sink.Position==o.Size) {
                    progress.Report(new("Downloading",sink.Position,o.Size));
                    next=sink.Position+4*1024*1024;
                }
            }
            await sink.FlushAsync(ct).ConfigureAwait(false);
        } finally {
            // Preserve a longer partial only. Existing files are never opened for append.
            if(File.Exists(scratch)) {
                if(ready && new FileInfo(scratch).Length>offset)File.Move(scratch,path,true);
                else File.Delete(scratch);
            }
        }
    }

    public async Task<InstalledModel> DownloadAsync(ModelOffer offer,IProgress<ModelProgress> progress,CancellationToken ct)
    {
        ct.ThrowIfCancellationRequested();
        using var locked=library.Lock();
        var path=Partial(offer);
        long start=SavedBytes(offer);
        if(start>offer.Size)throw new TrinityException("The saved file is too large. Discard the partial file.");
        if(start<offer.Size) {
            if(library.FreeBytes<offer.Size+(256L<<20))throw new TrinityException("Make room for the complete model and 256 MiB before downloading. Resume keeps the earlier partial safe until the new file is ready.");
            SaveOffer(path,offer);
            progress.Report(new("Connecting",start,offer.Size));
            try {
                await Transfer(offer,path,start,progress,ct).ConfigureAwait(false);
            } catch(OperationCanceledException) when(!ct.IsCancellationRequested){throw new TrinityException("Hugging Face timed out. Retry or resume the download.");}
              catch(Exception e) when(e is HttpRequestException or UriFormatException or IOException){
                ct.ThrowIfCancellationRequested();
                throw new TrinityException("The download was interrupted. Check the network and disk space, then retry.");
            } finally { if(!File.Exists(path)) File.Delete(path+".json"); }
        }
        var item=await library.PublishAsync(path,offer,progress,ct).ConfigureAwait(false);
        File.Delete(path+".json");
        return item;
    }
}
