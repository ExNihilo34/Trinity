using System;
using System.Buffers.Binary;
using System.Collections.Generic;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Http;
using System.Runtime.InteropServices;
using System.Text.Json;
using System.Text.Json.Serialization;
using System.Threading;
using System.Threading.Tasks;
using Microsoft.Win32.SafeHandles;

namespace TrinityNative.Core;

public sealed partial class ModelDownloads
{
    internal sealed record FileStamp(string Identity,long Length,DateTime ModifiedUtc);
    internal sealed record PartialStamp(string Hash,FileStamp Data,FileStamp? Metadata,ModelOffer? SavedOffer)
    {
        internal long Length => Data.Length;
    }

    static readonly JsonSerializerOptions SavedOptions=new(){
        RespectRequiredConstructorParameters=true,RespectNullableAnnotations=true,
        AllowDuplicateProperties=false,UnmappedMemberHandling=JsonUnmappedMemberHandling.Disallow,MaxDepth=2
    };

    static TrinityException Changed() =>
        new("The saved download changed or is in use. Refresh Models and review it again.");

    static FileStamp Stamp(FileStream file)
    {
        var handle=file.SafeFileHandle;
        string identity=MediaLibrary.CheckedIdentity(handle);
        if(identity.Length==0)throw Changed();
        return new(identity,file.Length,File.GetLastWriteTimeUtc(handle));
    }

    static ModelOffer ReadOffer(FileStream file)
    {
        try {
            if(file.Length is >=2 and <=16384 &&
               JsonSerializer.Deserialize<ModelOffer>(file,SavedOptions) is {} offer && Valid(offer))return offer;
        } catch(JsonException) { }
        throw new TrinityException("The saved download information is damaged. Check the models folder before trying again.");
    }

    string Partial(ModelOffer offer)
    {
        if(!Valid(offer))throw new TrinityException("Invalid model details. Find the model again.");
        var path=Path.Combine(library.Folder,".trinity-"+offer.Hash+".part");
        foreach(string f in new[]{path,path+".json"})
            if(File.Exists(f) && (File.GetAttributes(f)&FileAttributes.ReparsePoint)!=0)
                throw new TrinityException("A saved download is a link. Check the models folder.");
        return path;
    }

    // On discard, request delete access up front. The handle denies replacement and writes
    // until the exact reviewed file has been marked for removal. Never delete by path.
    [DllImport("kernel32.dll",CharSet=CharSet.Unicode,ExactSpelling=true,SetLastError=true)]
    static extern SafeFileHandle CreateFileW(string path,uint access,FileShare share,IntPtr security,
                                             FileMode mode,uint flags,IntPtr template);
    [DllImport("kernel32.dll",SetLastError=true)]
    static extern bool SetFileInformationByHandle(SafeFileHandle handle,int kind,ref byte value,int size);

    static FileStream? OpenPartial(string path,bool deleting)
    {
        if(!deleting){
            try{return NativeRender.LockSource(path);}
            catch(Exception e) when(e is FileNotFoundException or DirectoryNotFoundException){return null;}
        }
        const uint ReadAndDelete=0x80000000 | 0x10000,OpenReparsePoint=0x00200000;
        var handle=CreateFileW(path,ReadAndDelete,FileShare.Read,IntPtr.Zero,FileMode.Open,OpenReparsePoint,IntPtr.Zero);
        if(handle.IsInvalid){
            int error=Marshal.GetLastWin32Error();
            handle.Dispose();
            if(error is 2 or 3)return null;
            throw Changed();
        }
        try{
            MediaLibrary.CheckHandle(handle);
            if(File.GetAttributes(handle).HasFlag(FileAttributes.ReadOnly))throw Changed();
            return new FileStream(handle,FileAccess.Read);
        }catch{handle.Dispose();throw;}
    }

    static PartialStamp? Snapshot(ModelOffer offer,FileStream? part,FileStream? metadata)
    {
        var saved=metadata==null?null:ReadOffer(metadata);
        if(saved!=null && (saved.Hash!=offer.Hash || saved.Size!=offer.Size))throw Changed();
        return part==null?null:new(offer.Hash,Stamp(part),metadata==null?null:Stamp(metadata),saved);
    }

    internal PartialStamp? RecordedPartial(ModelOffer offer)
    {
        try {
            string path=Partial(offer);
            using var part=OpenPartial(path,false);
            using var metadata=OpenPartial(path+".json",false);
            return Snapshot(offer,part,metadata);
        } catch(Exception ex) when(ex is IOException or UnauthorizedAccessException){throw Changed();}
    }

    public long SavedBytes(ModelOffer offer)
    {
        try{return RecordedPartial(offer)?.Length??0;}
        catch(TrinityException){return 0;}
    }

    public List<ModelOffer> Paused()
    {
        var result=new List<ModelOffer>();
        if(!Directory.Exists(library.Folder))return result;
        foreach(var file in new DirectoryInfo(library.Folder).EnumerateFiles(".trinity-*.part.json").Take(300)) {
            try {
                if(file.Length>16384 || (file.Attributes&FileAttributes.ReparsePoint)!=0)continue;
                using var metadata=NativeRender.LockSource(file.FullName);
                var offer=ReadOffer(metadata);
                if(Partial(offer)+".json"==file.FullName && SavedBytes(offer)>0)
                    result.Add(offer);
            } catch(Exception e) when(e is IOException or UnauthorizedAccessException or JsonException or TrinityException){ }
        }
        return result;
    }

    internal void Discard(ModelOffer offer,PartialStamp expected)
    {
        using var locked=library.Lock();
        var path=Partial(offer);
        using var part=OpenPartial(path,true);
        using var metadata=OpenPartial(path+".json",true);
        if(part==null || Snapshot(offer,part,metadata)!=expected)throw Changed();
        const int FileDispositionInfo=4;
        byte remove=1;
        if(!SetFileInformationByHandle(part.SafeFileHandle,FileDispositionInfo,ref remove,1))throw Changed();
        if(metadata!=null && !SetFileInformationByHandle(metadata.SafeFileHandle,FileDispositionInfo,ref remove,1)){
            remove=0;
            SetFileInformationByHandle(part.SafeFileHandle,FileDispositionInfo,ref remove,1);
            throw Changed();
        }
    }

    static void SaveOffer(string path,ModelOffer offer)
    {
        string tmp=path+"."+Guid.NewGuid().ToString("N")+".tmp";
        bool created=false;
        try {
            using(var s=new FileStream(tmp,FileMode.CreateNew,FileAccess.Write,FileShare.None)){
                created=true;
                JsonSerializer.Serialize(s,offer);
            }
            File.Move(tmp,path+".json",false);
            created=false;
        } finally { if(created)File.Delete(tmp); }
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

    async Task Transfer(ModelOffer o,string path,FileStamp? previous,IProgress<ModelProgress> progress,CancellationToken ct)
    {
        long offset=previous?.Length??0;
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
        bool ready=false,owned=false;
        try {
            await using var sink=new FileStream(scratch,FileMode.CreateNew,FileAccess.Write,
                FileShare.None,131072,FileOptions.Asynchronous|FileOptions.SequentialScan);
            owned=true;
            using var idle=CancellationTokenSource.CreateLinkedTokenSource(ct);
            if(offset>0) {
                progress.Report(new("Preparing to resume",0,offset));
                using var old=NativeRender.LockSource(path);
                if(Stamp(old)!=previous)throw Changed();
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
            if(owned) {
                try{
                    if(ready && new FileInfo(scratch).Length>offset){
                        if(RecordedPartial(o)?.Data!=previous)throw Changed();
                        File.Move(scratch,path,previous!=null);
                        owned=false;
                    }
                }finally{if(owned)File.Delete(scratch);}
            }
        }
    }

    public Task<InstalledModel> DownloadAsync(ModelOffer offer,IProgress<ModelProgress> progress,CancellationToken ct) =>
        DownloadCore(offer,progress,ct,false,null);

    internal Task<InstalledModel> DownloadAsync(ModelOffer offer,IProgress<ModelProgress> progress,
                                               CancellationToken ct,PartialStamp? expected) =>
        DownloadCore(offer,progress,ct,true,expected);

    async Task<InstalledModel> DownloadCore(ModelOffer offer,IProgress<ModelProgress> progress,
                                            CancellationToken ct,bool checkReview,PartialStamp? expected)
    {
        ct.ThrowIfCancellationRequested();
        using var locked=library.Lock();
        var path=Partial(offer);
        var current=RecordedPartial(offer);
        if(checkReview && expected!=current)throw Changed();
        long start=current?.Length??0;
        if(start>offer.Size)throw new TrinityException("The saved file is too large. Discard the partial file.");
        if(start<offer.Size) {
            if(library.FreeBytes<offer.Size+(256L<<20))throw new TrinityException("Make room for the complete model and 256 MiB before downloading. Resume keeps the earlier partial safe until the new file is ready.");
            bool newOffer=!File.Exists(path+".json");
            if(newOffer)SaveOffer(path,offer);
            progress.Report(new("Connecting",start,offer.Size));
            try {
                await Transfer(offer,path,current?.Data,progress,ct).ConfigureAwait(false);
            } catch(OperationCanceledException) when(!ct.IsCancellationRequested){throw new TrinityException("Hugging Face timed out. Retry or resume the download.");}
              catch(Exception e) when(e is HttpRequestException or UriFormatException or IOException){
                ct.ThrowIfCancellationRequested();
                throw new TrinityException("The download was interrupted. Check the network and disk space, then retry.");
            } finally { if(newOffer && !File.Exists(path)) File.Delete(path+".json"); }
        }
        var item=await library.PublishAsync(path,offer,progress,ct).ConfigureAwait(false);
        File.Delete(path+".json");
        return item;
    }
}
