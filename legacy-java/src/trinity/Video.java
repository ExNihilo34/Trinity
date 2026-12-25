package trinity;

import com.google.gson.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import static trinity.Util.*;

/** Local media boundary. Only verified local file formats and internally built filters are used. */
final class Video {
    private static final long LIMIT = 1L << 30;
    private static final ScheduledExecutorService WATCH = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread t = new Thread(task,"Trinity codec timeout"); t.setDaemon(true); return t;
    });
    private static String binary(String name) {
        String override = System.getProperty("trinity."+name,"");
        if (!override.isEmpty()) return Paths.get(override).toAbsolutePath().toString();
        String exe = name + (System.getProperty("os.name","").startsWith("Windows") ? ".exe" : "");
        Path path = Paths.get("bin",exe);
        return Files.isRegularFile(path) ? path.toAbsolutePath().toString() : exe;
    }
    static String ffmpeg() { return binary("ffmpeg"); }
    static String ffprobe() { return binary("ffprobe"); }

    static void check(AtomicBoolean cancelled) {
        if (cancelled.get() || Thread.currentThread().isInterrupted())
            throw new Problem(409,"Video processing cancelled.");
    }
    interface Reader { void read(InputStream stream) throws Exception; }

    // The watchdog can interrupt a blocked read even when the codec is not producing output.
    static void execute(boolean probe,List<String> args,AtomicBoolean cancelled,int seconds,Reader reader) throws Exception {
        check(cancelled);
        List<String> cmd = new ArrayList<>();
        if (probe) cmd.add(ffprobe());
        else Collections.addAll(cmd,ffmpeg(),"-nostdin","-n","-hide_banner","-filter_complex_threads","2");
        Collections.addAll(cmd,"-v","error","-max_alloc","134217728");
        cmd.addAll(args);
        ProcessBuilder builder = new ProcessBuilder(cmd);
        builder.environment().remove("FFREPORT");
        builder.redirectError(ProcessBuilder.Redirect.to(new File(File.separatorChar == '\\' ? "NUL" : "/dev/null")));
        Process process;
        try { process = builder.start(); }
        catch (IOException e) { throw new Problem(503,"Trinity could not start FFmpeg or FFprobe. Check the local installation."); }
        long deadline = System.nanoTime()+TimeUnit.SECONDS.toNanos(seconds);
        Thread owner = Thread.currentThread();
        ScheduledFuture<?> guard = WATCH.scheduleAtFixedRate(() -> {
            if (cancelled.get() || owner.isInterrupted() || System.nanoTime() >= deadline) process.destroyForcibly();
        },100,100,TimeUnit.MILLISECONDS);
        try (InputStream out = new BufferedInputStream(process.getInputStream(),65536)) {
            process.getOutputStream().close();
            reader.read(out);
            int status = process.waitFor();
            check(cancelled);
            if (System.nanoTime() >= deadline) throw new Problem(408,"Video processing timed out.");
            if (status != 0) throw new Problem(415,"Cannot process this media. Check the file format, codec support and free space.");
        } catch (IOException e) {
            check(cancelled);
            throw new Problem(415,"Could not read or write the media. Check the file and available disk space.");
        } finally {
            guard.cancel(false);
            if (process.isAlive()) process.destroyForcibly().waitFor(5,TimeUnit.SECONDS);
        }
    }

    private static String capture(boolean probe,List<String> args,AtomicBoolean cancelled) throws Exception {
        ByteArrayOutputStream output = new ByteArrayOutputStream();
        execute(probe,args,cancelled,120,in -> {
            byte[] bytes = new byte[8192];
            for(int n;(n=in.read(bytes))>=0;) {
                if (output.size()+n > (2<<20)) throw new Problem(413,"The media has too much metadata.");
                output.write(bytes,0,n);
            }
        });
        return output.toString("UTF-8");
    }

    static void run(List<String> ffmpegArguments,AtomicBoolean cancelled) throws Exception {
        capture(false,ffmpegArguments,cancelled);
    }

    private static String demux(Path path) {
        String name = path.getFileName().toString().toLowerCase(Locale.ROOT);
        if (name.endsWith(".mp4") || name.endsWith(".m4a")) return "mov";
        if (name.endsWith(".webm")) return "matroska";
        for (String type : Arrays.asList("mp3","wav","flac","ogg","aac"))
            if (name.endsWith("."+type)) return type;
        throw new Problem(415,"Choose an MP4, WebM or supported soundtrack file.");
    }

    static void input(List<String> args,Path path) {
        // Permit codec padding beyond visible 1080p dimensions (e.g. 1088 coded rows).
        Collections.addAll(args,"-protocol_whitelist","file","-f",demux(path),"-threads","2","-max_pixels","4194304","-i",path.toAbsolutePath().toString());
    }

    private static double value(JsonObject o,String key) {
        try {
            String[] q = o.get(key).getAsString().split("/");
            double v = Double.parseDouble(q[0]);
            if (q.length>1) v /= Double.parseDouble(q[1]);
            return Double.isFinite(v) ? v : 0;
        } catch (RuntimeException invalid) { return 0; }
    }
    static String decimal(double n) { return String.format(Locale.ROOT,"%.9f",n); }

    static JsonObject probe(Path path,boolean audio) throws Exception {
        return probe(path,audio,new AtomicBoolean());
    }
    static JsonObject probe(Path path,boolean audio,AtomicBoolean stop) throws Exception {
        check(stop);
        JsonObject info = inspect(path,audio,stop);
        List<String> cmd = new ArrayList<>(Arrays.asList("-xerror","-abort_on","empty_output"));
        input(cmd,path);
        Collections.addAll(cmd,"-map",audio?"0:a:0":"0:v:0",audio?"-frames:a":"-frames:v","1","-f","null","-");
        run(cmd,stop);
        return info;
    }

    private static JsonObject inspect(Path path,boolean audio,AtomicBoolean cancelled) throws Exception {
        if (!Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS) || Files.size(path)<=0) throw new Problem(415,"Choose a readable media file.");
        if (Files.size(path) > (audio ? 128L<<20 : LIMIT)) throw new Problem(413,"This media file exceeds the size limit.");
        List<String> cmd = new ArrayList<>(Arrays.asList("-of","json","-count_packets","-show_entries",
                "format=duration:stream=codec_type,width,height,avg_frame_rate,r_frame_rate,start_time,duration,nb_read_packets,sample_rate,channels:stream_side_data=rotation"));
        input(cmd,path);
        JsonObject root = JsonParser.parseString(capture(true,cmd,cancelled)).getAsJsonObject();
        JsonObject video = null, sound = null;
        for (JsonElement item : root.getAsJsonArray("streams")) {
            JsonObject stream = item.getAsJsonObject();
            if (video==null && "video".equals(str(stream,"codec_type",""))) video=stream;
            if (sound==null && "audio".equals(str(stream,"codec_type",""))) sound=stream;
        }
        JsonObject stream = audio ? sound : video;
        if (stream == null) throw new Problem(415,audio ? "Choose a readable audio track." : "Choose a readable MP4 or WebM video.");
        if (sound!=null && (value(sound,"sample_rate")<=0 || value(sound,"sample_rate")>192000 || value(sound,"channels")>8))
            throw new Problem(415,"Use audio up to 192 kHz with at most eight channels.");
        double seconds = value(stream,"duration");
        if (seconds<=0) seconds = value(root.getAsJsonObject("format"),"duration");
        int frames = (int)value(stream,"nb_read_packets");
        double fps = value(stream,"avg_frame_rate");
        if (fps<=0) fps=value(stream,"r_frame_rate");
        if (seconds<=0) seconds = duration(path,audio,fps,cancelled);
        if (seconds<=0 || seconds>600.05) throw new Problem(413,"Use a file with a known duration of ten minutes or less.");
        if (audio) return obj("seconds",seconds,"audio",true);
        int w = num(video,"width",0), h = num(video,"height",0);
        if (video.has("side_data_list")) for (JsonElement item : video.getAsJsonArray("side_data_list")) {
            if (num(item.getAsJsonObject(),"rotation",0)%180!=0) { int t=w; w=h; h=t; break; }
        }
        if (!Double.isFinite(fps) || fps<=0 || fps>60.001 || Math.min(w,h)<2 || Math.max(w,h)>1920 ||
                w*h>2073600 || frames<1 || frames>36000)
            throw new Problem(413,"Choose video up to 1080p at 60 fps.");
        return obj("seconds",seconds,"frames",frames,"fps",fps,"width",w,"height",h,"audio",sound!=null,
                "offset",value(sound,"start_time")-value(video,"start_time"));
    }

    // Browser-recorded WebM files sometimes omit container duration.
    private static double duration(Path path,boolean audio,double fps,AtomicBoolean cancelled) throws Exception {
        List<String> args = new ArrayList<>(Arrays.asList("-select_streams",audio?"a:0":"v:0","-show_entries",
                "packet=pts_time,duration_time","-of","csv=p=0"));
        input(args,path);
        double first = Double.POSITIVE_INFINITY, last = 0;
        for(String line:capture(true,args,cancelled).split("\\R")) {
            String[] fields = line.split(",");
            try {
                double pts = Double.parseDouble(fields[0]);
                double length = fields.length>1 && !fields[1].equals("N/A") ? Double.parseDouble(fields[1]) : 1/Math.max(1,fps);
                first=Math.min(first,pts); last=Math.max(last,pts+length);
            } catch (NumberFormatException ignored) {}
        }
        return last-first;
    }

    // Exposure corrections are a secondary FFmpeg input. Give irregular footage a fixed
    // 60 Hz correction clock so a long-held frame cannot push corrections onto later shots.
    private static int[] exposureClock(Path path,int frames,double fps,AtomicBoolean cancelled) throws Exception {
        List<String> args=new ArrayList<>(Arrays.asList("-select_streams","v:0","-show_entries","packet=pts_time","-of","csv=p=0"));
        input(args,path);
        double[] pts=new double[frames];
        int n=0;
        for(String line:capture(true,args,cancelled).split("\\R")) {
            if(n==frames) break;
            try {
                double t=Double.parseDouble(line.split(",",2)[0]);
                if(Double.isFinite(t)) pts[n++]=t;
            } catch (NumberFormatException ignored) {}
        }
        if(n!=frames) return null;
        Arrays.sort(pts); // Packet order can differ from presentation order for B-frames.
        int[] clock=new int[n];
        boolean irregular=false;
        for(int i=1;i<n;i++) {
            double t=pts[i]-pts[0];
            if(t>600.05) throw new Problem(413,"The video timestamps exceed ten minutes.");
            clock[i]=(int)Math.round(t*60);
            if(Math.abs(t-i/fps)>.002) irregular=true;
        }
        return irregular?clock:null;
    }

    static void lastFrame(Path clip,Path dest,AtomicBoolean cancelled) throws Exception {
        if (Files.exists(dest,LinkOption.NOFOLLOW_LINKS)) throw new Problem(409,"This destination already exists.");
        JsonObject meta = inspect(clip,false,cancelled);
        Path temp = Files.createTempFile(dest.toAbsolutePath().getParent(),".trinity-anchor-",".png");
        try {
            List<String> args = new ArrayList<>();
            input(args,clip);
            Collections.addAll(args,"-map","0:v:0","-vf","select=eq(n\\,"+(num(meta,"frames",1)-1)+")",
                    "-frames:v","1","-c:v","png","-f","image2pipe","pipe:1");
            try (OutputStream stream = Files.newOutputStream(temp)) {
                execute(false,args,cancelled,300,in -> {
                    byte[] data = new byte[65536]; int length=0;
                    for(int n;(n=in.read(data))>=0;) {
                        if ((length+=n) > (16<<20)) throw new Problem(413,"Frame is too large.");
                        stream.write(data,0,n);
                    }
                    if (length<16) throw new Problem(415,"Could not read the last video frame.");
                });
            }
            check(cancelled);
            Files.move(temp,dest);
        } finally { Files.deleteIfExists(temp); }
    }

    private static boolean audible(Path source,AtomicBoolean cancelled) throws Exception {
        List<String> args = new ArrayList<>();
        input(args,source);
        Collections.addAll(args,"-map","0:a:0","-t","600","-ar","48000","-ac","2","-f","s16le","pipe:1");
        boolean[] heard = {false};
        execute(false,args,cancelled,180,in -> {
            DataInputStream pcm = new DataInputStream(in);
            try {
                while (!heard[0]) heard[0]=Math.abs((int)Short.reverseBytes(pcm.readShort()))>3;
                byte[] data = new byte[65536];
                while(in.read(data)>=0) check(cancelled);
            } catch (EOFException end) { }
        });
        return heard[0];
    }

    static JsonObject finish(List<Path> clips,Path original,Path track,Path output,JsonObject spec,
                             AtomicBoolean cancelled,Consumer<String> progress) throws Exception {
        check(cancelled);
        if (clips.isEmpty() || clips.size()>12) throw new Problem(400,"Choose one to twelve video segments.");
        if (Files.exists(output,LinkOption.NOFOLLOW_LINKS)) throw new Problem(409,"This video already exists.");
        List<JsonObject> meta = new ArrayList<>();
        double duration=0;
        int frames=0;
        for (Path clip:clips) {
            JsonObject info = inspect(clip,false,cancelled);
            int skip=meta.isEmpty()?0:1;
            if (num(info,"frames",0)<=skip) throw new Problem(415,"A video segment does not contain enough frames.");
            duration+=value(info,"seconds")-skip/value(info,"fps");
            frames+=num(info,"frames",0)-skip;
            meta.add(info);
        }
        if (!(duration>0 && duration<=600.05) || frames>36000) throw new Problem(413,"The combined video exceeds ten minutes.");
        int source = original==null ? -1 : clips.indexOf(original);
        JsonObject originalInfo = original==null ? null : source>=0 ? meta.get(source) : inspect(original,false,cancelled);
        String sound = str(spec,"sound","auto");
        if (track!=null) {
            if (value(inspect(track,true,cancelled),"seconds")<.05) throw new Problem(400,"Choose a longer soundtrack.");
            sound="soundtrack";
        } else if ("auto".equals(sound) || "original".equals(sound)) {
            boolean use=false;
            for(int i=0;i<(originalInfo!=null?1:clips.size());i++) {
                if (bool(originalInfo!=null?originalInfo:meta.get(i),"audio",false) &&
                    ("original".equals(sound) || audible(original!=null?original:clips.get(i),cancelled))) { use=true; break; }
            }
            if (!use && "original".equals(sound)) throw new Problem(400,"This video has no audio track. Choose automatic sound or a score.");
            sound=use?"original":"score";
        } else if (!sound.equals("silent") && !sound.equals("score")) throw new Problem(400,"Choose a soundtrack or another sound option.");
        double strength = spec.has("strength")?value(spec,"strength"):0;
        if (strength<0 || strength>1) throw new Problem(400,"Choose a style strength from 0 to 1.");
        if (bool(spec,"ai_restyle",false) || "image-to-video".equals(str(spec,"mode","")) || (original!=null && source<0)) strength=0;
        VideoEffects look = new VideoEffects(str(spec,"prompt",""),strength);
        int w = num(meta.get(0),"width",0)&~1, h = num(meta.get(0),"height",0)&~1;
        double fps = value(meta.get(0),"fps");
        Path scratch = Files.createTempDirectory(output.toAbsolutePath().getParent(),".trinity-video-");
        Path temp = scratch.resolve("result.mp4"), correction = scratch.resolve("light.rgb"), score = scratch.resolve("music.pcm");
        try {
            List<String> args = new ArrayList<>();
            StringBuilder graph = new StringBuilder(), labels = new StringBuilder();
            for(int i=0;i<clips.size();i++) {
                input(args,clips.get(i));
                graph.append("[").append(i).append(":v:0]").append(i==0?"":"trim=start_frame=1,")
                        .append("setpts=PTS-STARTPTS,scale=").append(w).append(':').append(h)
                        .append(",setsar=1[v").append(i).append("];");
                labels.append("[v").append(i).append(']');
            }
            int next=clips.size();
            graph.append(labels);
            if(next>1) graph.append("concat=n=").append(next).append(":v=1:a=0,");
            if (bool(spec,"stabilize",true) && frames>=3) {
                progress.accept("Checking exposure across frames…");
                int[] clock = clips.size()==1 ? exposureClock(clips.get(0),frames,fps,cancelled) : null;
                boolean adjusted = VideoEffects.corrections(clips,correction,frames,clock,cancelled);
                if (adjusted) {
                    Collections.addAll(args,"-f","rawvideo","-pixel_format","rgb24","-video_size","48x32",
                            "-framerate",decimal(clock==null?fps:60),"-i",correction.toString());
                    // A shared time base keeps framesync from shortening the final VFR frame.
                    graph.append("format=gbrp,settb=1/90000[base];[").append(next++).append(":v:0]scale=").append(w).append(':').append(h)
                         .append(":flags=bilinear,format=gbrp,settb=1/90000[light];[base][light]blend=all_mode=grainmerge:ts_sync_mode=nearest,");
                }
            }
            graph.append(look.filter).append("format=yuv420p[image]");
            if (!sound.equals("silent")) {
                String audio;
                if (sound.equals("original") && original==null && clips.size()>1) {
                    StringBuilder inputs = new StringBuilder();
                    for(int i=0;i<clips.size();i++) {
                        JsonObject info = meta.get(i);
                        double skip = i==0 ? 0 : 1/value(info,"fps");
                        graph.append(';');
                        if (bool(info,"audio",false)) graph.append('[').append(i).append(":a:0]").append(align(info,skip));
                        else graph.append("anullsrc=r=48000:cl=stereo,");
                        graph.append("atrim=end_sample=").append(Math.round(48000*(value(info,"seconds")-skip))).append("[a").append(i).append("]");
                        inputs.append("[a").append(i).append("]");
                    }
                    audio=inputs+"concat=n="+clips.size()+":v=0:a=1,";
                } else if (sound.equals("original")) {
                    if (original == null) { source=0; originalInfo=meta.get(0); }
                    if (source<0) { input(args,original); source=next; }
                    audio="["+source+":a:0]"+align(originalInfo,0);
                } else {
                    if (sound.equals("score")) {
                        progress.accept("Composing the instrumental score…");
                        VideoEffects.score(score,duration,cancelled);
                        Collections.addAll(args,"-f","s16le","-ar","48000","-ac","2","-i",score.toString());
                    } else {
                        Collections.addAll(args,"-stream_loop","-1");
                        input(args,track);
                    }
                    audio="["+next+":a:0]asetpts=PTS-STARTPTS,aresample=48000,";
                }
                graph.append(';').append(audio).append("atrim=end_sample=").append(Math.round(48000*duration)).append("[sound]");
            }
            Collections.addAll(args,"-filter_complex",graph.toString(),"-map","[image]","-fps_mode","passthrough",
                    "-enc_time_base:v","1:90000","-c:v","libx264","-preset","fast","-crf","17","-bf","0","-threads:v","4");
            int kbps=(int)Math.min(50000,(LIMIT*7.2/duration-160000)/1000);
            Collections.addAll(args,"-maxrate",kbps+"k","-bufsize",2*kbps+"k");
            if (!sound.equals("silent")) Collections.addAll(args,"-map","[sound]","-c:a","aac","-b:a","160k","-ar","48000","-ac","2");
            Collections.addAll(args,"-map_metadata","-1","-map_chapters","-1","-fs",String.valueOf(LIMIT),"-t","600.05","-progress","pipe:1",
                    "-stats_period","0.2","-movflags","+faststart","-f","mp4",temp.toString());
            progress.accept("Finishing video · 0%");
            final double length = duration;
            execute(false,args,cancelled,3600,stream -> {
                BufferedReader reader=new BufferedReader(new InputStreamReader(stream,StandardCharsets.US_ASCII));
                for(String line;(line=reader.readLine())!=null;) {
                    if (line.startsWith("out_time_us=")) try {
                        int percent=(int)Math.min(99,Math.max(0,Long.parseLong(line.substring(12))/10000.0/length));
                        progress.accept("Finishing video · "+percent+"%");
                    } catch(NumberFormatException ignored) { }
                }
            });
            JsonObject result=inspect(temp,false,cancelled);
            if (frames!=num(result,"frames",0) || Math.abs(value(result,"seconds")-duration)>.08 ||
                    bool(result,"audio",false)==sound.equals("silent")) throw new Problem(415,"The video was incomplete or its timing changed.");
            check(cancelled);
            Files.move(temp,output);
            return obj("seconds",value(result,"seconds"),"fps",fps,"frames",frames,"width",w,"height",h,
                    "audio",sound,"style",look.name);
        } finally {
            Files.deleteIfExists(temp);
            Files.deleteIfExists(correction);
            Files.deleteIfExists(score);
            Files.deleteIfExists(scratch);
        }
    }
    private static String align(JsonObject info,double skip) {
        return "asetpts=PTS-STARTPTS+("+decimal(value(info,"offset")-skip)+")/TB,aresample=48000:async=1000:first_pts=0,aformat=channel_layouts=stereo,apad,";
    }
    private Video() {}
}
