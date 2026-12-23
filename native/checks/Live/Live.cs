using System.Buffers.Binary;
using System.Diagnostics;
using System.Net;
using System.Net.Sockets;
using System.Text.Json;
using TrinityNative.Core;

// Explicit, separate interoperability check. Does not use port 8791 or the main data folder.
internal static class Smoke
{
    const int Port=18791;
    const int Width=320, Height=192, Fps=12, Frames=9;
    static void Assert(bool ok,string reason){
        if(!ok)throw new InvalidOperationException(reason);
    }
    static long FreeMiB(string path)=>new DriveInfo(Path.GetPathRoot(path)!).AvailableFreeSpace>>20;
    static ProcessStartInfo Silent(string exe,string home){
        var run=new ProcessStartInfo(exe){UseShellExecute=false,CreateNoWindow=true,RedirectStandardOutput=true,
            RedirectStandardError=true,WindowStyle=ProcessWindowStyle.Hidden,WorkingDirectory=home};
        foreach(var name in new[]{"JAVA_TOOL_OPTIONS","_JAVA_OPTIONS","JDK_JAVA_OPTIONS","CLASSPATH","FFREPORT"})
            run.Environment.Remove(name);
        foreach(var name in new[]{"TEMP","TMP","USERPROFILE","HOME","APPDATA","LOCALAPPDATA"})
            run.Environment[name]=home;
        return run;
    }
    static async Task<bool> CheckMovie(string path,string bin,string temp,CancellationToken token){
        var args=Silent(Path.Combine(bin,"ffprobe.exe"),temp);
        foreach(string value in new[]{"-v","error","-show_entries","stream=codec_type,width,height,nb_frames","-of","json",path})
            args.ArgumentList.Add(value);
        using var p=Process.Start(args)!;
        try{
            var output=p.StandardOutput.ReadToEndAsync(token);
            var errors=p.StandardError.ReadToEndAsync(token);
            await p.WaitForExitAsync(token);await errors;
            Assert(p.ExitCode==0,"ffprobe did not accept the result.");
            using var json=JsonDocument.Parse(await output);
            var streams=json.RootElement.GetProperty("streams").EnumerateArray().ToArray();
            var video=streams.Single(row=>row.GetProperty("codec_type").GetString()=="video");
            Assert(video.GetProperty("width").GetInt32()==Width && video.GetProperty("height").GetInt32()==Height,"Unexpected dimensions.");
            Assert(video.GetProperty("nb_frames").GetString()==Frames.ToString(),"Unexpected video frame count.");
            return streams.Any(s=>s.GetProperty("codec_type").GetString()=="audio");
        }finally{if(!p.HasExited)p.Kill();}
    }
    const int Rate=48000, LowTone=960, HighTone=1640;
    static void WriteTestTrack(string path){
        // Two 200 ms notes. A nine-frame clip at 12 fps must repeat this pair
        // and trim the last note, so padding or dropping a short upload fails.
        const int count=Rate*2/5;
        using var wave=new BinaryWriter(new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None));
        wave.Write("RIFF"u8);wave.Write(36+count*2);wave.Write("WAVEfmt "u8);
        wave.Write(16);wave.Write((short)1);wave.Write((short)1); // PCM, mono
        wave.Write(Rate);wave.Write(Rate*2);wave.Write((short)2);wave.Write((short)16);
        wave.Write("data"u8);wave.Write(count*2);
        for(int i=0;i<count;i++){
            int hz=i<count/2?LowTone:HighTone;
            wave.Write((short)Math.Round(12000*Math.Sin(Math.Tau*hz*i/Rate)));
        }
    }
    static bool HasNote(ReadOnlySpan<byte> pcm,int startMs,int hz){
        // Project a 100 ms window onto the expected frequency. Both frequencies
        // have whole cycles in this interval, and AAC can shift the phase.
        const int n=Rate/10;
        int start=startMs*Rate/1000;
        if(pcm.Length<2*(start+n))return false;
        double sine=0,cosine=0,energy=0;
        for(int i=0;i<n;i++){
            double sample=BinaryPrimitives.ReadInt16LittleEndian(pcm.Slice(2*(start+i),2));
            double phase=Math.Tau*hz*i/Rate;
            sine+=sample*Math.Sin(phase);
            cosine+=sample*Math.Cos(phase);
            energy+=sample*sample;
        }
        return energy>n*1000d*1000 && 2*(sine*sine+cosine*cosine)>.85*n*energy;
    }
    static async Task<bool> HasTestTrack(string movie,string bin,string dir,CancellationToken ct){
        var args=Silent(Path.Combine(bin,"ffmpeg.exe"),dir);
        foreach(string value in new[]{"-nostdin","-v","error","-xerror","-protocol_whitelist","file","-f","mov","-i",movie,
            "-map","0:a:0","-t","1","-ac","1","-ar","48000","-f","s16le","pipe:1"})
            args.ArgumentList.Add(value);
        using var pcm=new MemoryStream();
        using var process=Process.Start(args)!;
        try{
            await Task.WhenAll(process.StandardOutput.BaseStream.CopyToAsync(pcm,ct),
                process.StandardError.BaseStream.CopyToAsync(Stream.Null,ct),process.WaitForExitAsync(ct));
            Assert(process.ExitCode==0,"Could not decode the MP4 soundtrack.");
        }finally{if(!process.HasExited)process.Kill();}
        // Permit AAC packet padding while rejecting an untrimmed 800 ms pair.
        var samples=pcm.ToArray();
        return Math.Abs(samples.Length/2-Rate*Frames/Fps)<=2048 &&
            HasNote(samples,50,LowTone) && HasNote(samples,250,HighTone) &&
            HasNote(samples,450,LowTone) && HasNote(samples,625,HighTone);
    }
    static async Task<Job> Complete(TrinityClient client,RenderRequest request,CancellationToken ct,string? selectedModel=null){
        EngineInfo? reviewed=null;
        if(selectedModel==null)Assert(request.Renderer=="java","Only Java rendering is permitted without --ai.");
        else{
            Assert(request.Renderer=="local" && request.Mode is "text-to-image" or "image-to-image",
                "The AI check permits only local still images.");
            reviewed=await client.HealthAsync("local",ct);
            Assert(reviewed.Online && reviewed.Route=="local" && reviewed.Model==selectedModel &&
                reviewed.Workflows.Any(w=>w.Mode==request.Mode && w.Ready && !w.Blocked),
                "The selected model is unavailable, changed or no longer set to Local only. Aborting.");
        }
        var timer=Stopwatch.StartNew();
        var job=await client.SubmitAsync(request,ct,reviewed);
        while(!job.Terminal){
            await Task.Delay(110,ct);
            job=await client.StatusAsync(job.Id,ct);
        }
        if(!job.Completed)throw new TrinityException($"{request.Mode}: {job.Status}. {job.Detail}");
        Assert(job.Renderer==request.Renderer && job.Mode==request.Mode,"Unexpected renderer or workflow.");
        if(selectedModel!=null){
            Assert(job.Model==selectedModel && job.Route=="local","Unexpected checkpoint or sharing route.");
            Assert(!job.Video && job.Width==request.Width && job.Height==request.Height && job.Seed==request.Seed,
                "The local AI recipe did not preserve the requested dimensions and seed.");
            Assert(job.PrivateSource==(request.Mode=="image-to-image"),"Source privacy flag mismatch.");
        }
        Console.WriteLine($"Passed {job.Renderer} {job.Mode} in {timer.Elapsed.TotalSeconds:F2} s.");
        return job;
    }
    static async Task ExerciseAi(TrinityClient client,string dir,string model,CancellationToken ct){
        // Decode the saved copies with the studio's verified local media tools. Comparing
        // normalized previews avoids counting a metadata-only change as an edit.
        async Task<byte[]> Picture(Job job,string name){
            string path=Path.Combine(dir,name);
            await client.SaveAsync(job.Id,path,ct);
            var size=await Upscaler.InspectAsync(path,ct);
            Assert(!size.Video && size.Width==Width && size.Height==Height,"Unexpected local AI PNG dimensions.");
            return await Upscaler.PreviewAsync(path,ct);
        }
        var basic=new RenderRequest{
            Mode="text-to-image",Renderer="local",Prompt="A red sailboat on a calm blue lake, watercolor landscape",
            Width=Width,Height=Height,Seed=84,Steps=6,Cfg=6
        };
        var first=await Complete(client,basic,ct,model);
        var original=await client.PreviewAsync(first.Id,ct);
        var before=await Picture(first,"ai-first.png");
        string source=await client.ReuseAsync(first.Id,true,ct);
        var edit=await Complete(client,basic with{
            Mode="image-to-image",InputId=source,Prompt="A red sailboat at sunset, golden clouds, watercolor landscape",
            Seed=85,Strength=.5
        },ct,model);
        var after=await Picture(edit,"ai-edit.png");
        Assert(first.Id!=edit.Id && !before.SequenceEqual(after),"The private refinement did not produce a new picture.");
        Assert((await client.PreviewAsync(first.Id,ct)).SequenceEqual(original),"The original picture changed.");
        Console.WriteLine($"Verified local SD 1.5 generation and private refinement at {Width}x{Height}, seeds 84 and 85, using the selected checkpoint.");
    }
    static async Task Exercise(TrinityClient client,string dir,string bin,CancellationToken ct){
        var health=await client.HealthAsync("java",ct);
        Assert(health.Online && health.Workflows.All(w=>w.Ready),"Missing offline renderer.");
        Assert((await client.JobsAsync(ct)).Count==0,"The test session is not empty.");
        var basic=new RenderRequest{Mode="text-to-image",Renderer="java",Prompt="Blue whale in space, violet galaxy and stars",Seed=0,
            Width=Width,Height=Height};
        var first=await Complete(client,basic,ct);
        var before=await client.PreviewAsync(first.Id,ct);
        Assert(first.Seed==0 && first.Width==Width && first.Height==Height && !first.Video && !first.PrivateSource,"First recipe mismatch.");
        Assert(BinaryPrimitives.ReadInt32BigEndian(before.AsSpan(16))==Width && BinaryPrimitives.ReadInt32BigEndian(before.AsSpan(20))==Height,"PNG size mismatch.");
        await client.SaveAsync(first.Id,Path.Combine(dir,"first.png"),ct);
        await client.SaveAsync(first.Id,Path.Combine(dir,"editable.mnem"),ct);
        var library=new MediaLibrary(dir,Path.Combine(dir,"files.json"));
        LibraryFile Find(Job job){
            var item=library.Scan(ct).Single(f=>f.Name.Contains(job.Id,StringComparison.OrdinalIgnoreCase));
            library.Validate(item);
            return item;
        }
        var original=Find(first);
        var privateId=await client.UploadAsync(original.FullPath,true,ct);
        var edit=await Complete(client,basic with{Mode="image-to-image",InputId=privateId,Prompt="Vintage monochrome",Strength=.65},ct);
        var after=await client.PreviewAsync(edit.Id,ct);
        Assert(edit.PrivateSource && !before.SequenceEqual(after) && (await client.PreviewAsync(first.Id,ct)).SequenceEqual(before),"Edit did not preserve privacy or the original.");
        await client.SaveAsync(edit.Id,Path.Combine(dir,"second.png"),ct);
        Console.WriteLine($"PNG bytes {before.Length:N0} / {after.Length:N0}. Private edit, original preservation and project export passed.");
        if(FreeMiB(dir)<1616){
            Console.WriteLine("Skipped movies for low free space.");return;
        }
        var tools=new MediaTools(Path.GetDirectoryName(bin)!);
        string enlarged=Path.Combine(library.OutputFolder,"Upscale-2x-check.png");
        await Upscaler.Render(tools,Find(edit).FullPath,enlarged,2,false,null,ct);
        var enhanced=library.Scan(ct).Single(f=>f.FullPath==enlarged);
        var size=await Upscaler.Inspect(tools,enhanced.FullPath,ct);
        Assert(size.Width==Width*2 && size.Height==Height*2,"Upscaled file has wrong size.");
        var reused=await client.UploadAsync(enhanced.FullPath,true,ct);
        var movie=await Complete(client,basic with{Mode="image-to-video",InputId=reused,Prompt="Slow zoom in",Frames=Frames,Fps=Fps,Segments=1,
            Stabilize=true,Sound="score"},ct);
        Assert(movie.Video && movie.PrivateSource,"Animation should keep the private flag.");
        var path=Path.Combine(dir,"movie.mp4");
        await client.SaveAsync(movie.Id,path,ct);
        Assert(await CheckMovie(path,bin,dir,ct),"Animation audio missing.");
        var clip=Find(movie);
        var frame=await Upscaler.Preview(tools,clip.FullPath,ct);
        Assert(frame.Length>24,"First frame preview missing.");
        var next=await client.UploadAsync(clip.FullPath,true,ct);
        var graded=await Complete(client,new RenderRequest{Mode="video-to-video",InputId=next,Renderer="java",Prompt="Matrix blue",Sound="original",AiRestyle=false,Strength=.8,Stabilize=true},ct);
        var second=Path.Combine(dir,"grade.mp4");
        await client.SaveAsync(graded.Id,second,ct);
        Assert(graded.PrivateSource && await CheckMovie(second,bin,dir,ct),"Grade privacy or audio mismatch.");
        Assert(Find(graded).Video && library.Scan(ct).Count==5 &&
            (await File.ReadAllBytesAsync(original.FullPath,ct)).SequenceEqual(before),"Saved results or original changed.");
        Console.WriteLine("Files passed: PNG to edit, 2x upscale to animation, video preview, MP4 to grade, unchanged original.");
        var jobs=await client.JobsAsync(ct);
        Assert(jobs.Count==4 && jobs.All(j=>j.Completed),"Unexpected final job count.");
        Console.WriteLine($"Verified four jobs with {Frames}-frame {Width}x{Height} animation and grade, both with audio.");

        Assert(!await HasTestTrack(path,bin,dir,ct),"The generated score matched the custom track unexpectedly.");
        string track=Path.Combine(dir,"two-notes.wav");
        WriteTestTrack(track);
        string audio=await client.UploadAsync(track,true,ct); // Must receive private_source from the service.
        string picture=await client.ReuseAsync(edit.Id,true,ct);
        var custom=await Complete(client,basic with{
            Mode="image-to-video",InputId=picture,Prompt="Slow zoom in",Frames=Frames,Fps=Fps,Segments=1,
            Stabilize=true,AudioId=audio,Sound="auto"
        },ct);
        async Task VerifyTrack(Job result,string name){
            Assert(result.Video && result.PrivateSource,"Custom soundtrack job lost its private source.");
            string file=Path.Combine(dir,name);
            await client.SaveAsync(result.Id,file,ct);
            Assert(await CheckMovie(file,bin,dir,ct),"Custom soundtrack missing.");
            Assert(await HasTestTrack(file,bin,dir,ct),"Custom notes, repetition or duration changed.");
        }
        await VerifyTrack(custom,"custom.mp4");
        string privateMovie=await client.ReuseAsync(custom.Id,true,ct);
        var kept=await Complete(client,new RenderRequest{
            Mode="video-to-video",InputId=privateMovie,Renderer="java",Prompt="Matrix blue",
            Sound="original",AiRestyle=false,Strength=.8,Stabilize=true
        },ct);
        await VerifyTrack(kept,"custom-grade.mp4");
        var allJobs=await client.JobsAsync(ct);
        Assert(allJobs.Count==6 && allJobs.All(j=>j.Completed),"Unexpected soundtrack job count.");
        Console.WriteLine("Passed private WAV upload, short track repeat and trim, private PNG and MP4 reuse, and tone preservation after grading.");
    }
    static async Task<int> Main(string[] args){
        if(args is not (["--run"] or ["--run","--ai"])){
            Console.WriteLine("Pass --run for the Java checks. Add --ai to test the selected local SD 1.5 checkpoint.");return 2;
        }
        bool ai=args.Length==2;
        using var limit=new CancellationTokenSource(TimeSpan.FromMinutes(ai?8:2));
        try{
            return await Run(ai,limit.Token);
        }catch(Exception ex){
            Console.Error.WriteLine(ex is TrinityException or InvalidOperationException?ex.Message:ex.GetType().Name);
            return 1;
        }
    }
    static async Task<int> Run(bool ai,CancellationToken token){
        var root=TrinityClient.InstallationRoot;
        string release=Path.Combine(root,"Trinity-v2.81.0");
        string java=Path.Combine(root,"java-tools","jre1.8.0_321","bin","java.exe"),jar=Path.Combine(release,"Trinity-v2.81.0.jar");
        string parent=Path.TrimEndingDirectorySeparator(Path.GetFullPath(Path.GetTempPath()));
        Assert(!parent.StartsWith('\\') && new DriveInfo(Path.GetPathRoot(parent)!).DriveType!=DriveType.Network &&
            !(parent+Path.DirectorySeparatorChar).StartsWith(Path.TrimEndingDirectorySeparator(root)+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase),
            "Use a local temporary directory outside the Trinity installation.");
        if(FreeMiB(parent)<608){Console.Error.WriteLine("Skipped. Free at least 608 MiB before the test.");return 2;}
        await TrinityClient.Verify(token);
        string? model=null;
        if(ai){
            var models=new ModelLibrary();
            var selected=models.Installed().SingleOrDefault(m=>m.Selected)
                ?? throw new TrinityException("Select an installed SD 1.5 checkpoint in Trinity before using --ai.");
            var engine=Path.Combine(root,"java-tools","trinity-ai","engine");
            Assert(Directory.Exists(engine) && !File.GetAttributes(engine).HasFlag(FileAttributes.ReparsePoint),
                "The installed Local AI engine folder is missing or linked.");
            await models.VerifyAsync(selected,null,token);
            model=selected.FileName;
            Console.WriteLine("Verified the selected local SD 1.5 checkpoint.");
        }
        using(var check=new TcpListener(IPAddress.Loopback,Port)){
            check.ExclusiveAddressUse=true;
            try{check.Start();}catch(SocketException){Console.Error.WriteLine("Test port occupied. No existing service was contacted.");return 2;}
        }
        string leaf="Trinity-v2.0.0-live-"+Guid.NewGuid().ToString("N");
        string dir=Directory.CreateDirectory(Path.Combine(parent,leaf)).FullName;
        try{
            var start=Silent(java,dir);
            foreach(string option in new[]{"-Xmx512m","-Djava.awt.headless=true","-Dfile.encoding=UTF-8","-Duser.home="+dir,
                "-Djava.io.tmpdir="+dir,"-Dtrinity.data="+Path.Combine(dir,"Trinity-v2.81.0"),"-Dtrinity.profiles="+Path.Combine(dir,"profiles"),
                "-jar",jar,"--no-browser","--port",Port.ToString()})start.ArgumentList.Add(option);
            token.ThrowIfCancellationRequested();
            using var service=Process.Start(start)??throw new TrinityException("The private test engine could not start.");
            var errors=service.StandardError.BaseStream.CopyToAsync(Stream.Null);
            try{
                var greeting=await service.StandardOutput.ReadLineAsync(token);
                var address=await service.StandardOutput.ReadLineAsync(token);
                Assert(greeting?.StartsWith("Trinity 2.81.0 | Java 1.8.0_321 | 64-bit")==true &&
                    address?.StartsWith($"Trinity is on http://127.0.0.1:{Port}/")==true && !service.HasExited,"Private engine did not start.");
                using var client=new TrinityClient(Port);
                await Exercise(client,dir,Path.Combine(release,"bin"),token);
                if(model!=null)await ExerciseAi(client,dir,model,token);
                return 0;
            }finally{
                if(!service.HasExited)service.Kill(entireProcessTree:true);
                await service.WaitForExitAsync();
                await errors;
            }
        }finally{
            var target=new DirectoryInfo(dir);
            if(String.Equals(target.Parent?.FullName,parent,StringComparison.OrdinalIgnoreCase) &&
                target.Name==leaf && !target.Attributes.HasFlag(FileAttributes.ReparsePoint))
                target.Delete(recursive:true);
        }
    }
}
