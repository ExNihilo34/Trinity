package trinity;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.jcodec.api.awt.AWTFrameGrab;
import org.jcodec.common.Codec;
import org.jcodec.common.DemuxerTrackMeta;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.Size;
import org.jcodec.containers.mp4.demuxer.MP4Demuxer;

/** Short silent previews. Never send user uploads or third-party renders through this decoder. */
final class NativeClip {
    private static final Semaphore decoder=new Semaphore(1);
    private final BufferedImage[] frames;
    private final long duration;
    private long start,elapsed;
    private boolean playing;

    private NativeClip(BufferedImage[] frames,double seconds){
        this.frames=frames;
        duration=Math.round(seconds*1e9);
    }
    static NativeClip load(NativeClient client,String renderer,String id,AtomicBoolean cancelled) throws Exception{
        if(!"java".equals(renderer) || !id.matches("[0-9a-f]{32}"))throw new IOException();
        if(!decoder.tryAcquire(5,TimeUnit.SECONDS))throw new IOException();
        try{
            check(cancelled);
            Path file=Files.createTempFile("Trinity-preview-",".mp4");
            try{
                client.save(id,0,true,file,true);
                check(cancelled);
                if(Files.size(file)>(64L<<20))throw new IOException();
                return decode(file,cancelled);
            }finally{Files.deleteIfExists(file);}
        }finally{decoder.release();}
    }
    private static void check(AtomicBoolean cancelled) throws IOException {
        if(cancelled.get() || Thread.currentThread().isInterrupted())throw new IOException();
    }
    private static long freeHeap(){
        Runtime runtime=Runtime.getRuntime();
        return runtime.maxMemory()-(runtime.totalMemory()-runtime.freeMemory());
    }
    static NativeClip decode(Path file,AtomicBoolean cancelled) throws Exception{
        if(freeHeap()<(64L<<20))throw new IOException();
        int count,w,h;
        double seconds;
        try(SeekableByteChannel channel=NIOUtils.readableChannel(file.toFile())){
            MP4Demuxer demux=MP4Demuxer.createMP4Demuxer(channel);
            if(demux.getTracks().size()!=1 || demux.getVideoTracks().size()!=1)throw new IOException();
            DemuxerTrackMeta meta=demux.getVideoTrack().getMeta();
            if(meta.getCodec()!=Codec.H264 || meta.getVideoCodecMeta()==null)throw new IOException();
            Size size=meta.getVideoCodecMeta().getSize();
            w=size.getWidth();h=size.getHeight();count=meta.getTotalFrames();seconds=meta.getTotalDuration();
            if(w<64 || h<64 || w>StudioSpec.MOTION_EDGE || h>StudioSpec.MOTION_EDGE ||
                    (long)w*h>StudioSpec.MOTION_PIXELS || count<1 || count>81 || !Double.isFinite(seconds)
                    || seconds<count/60.0-0.0001 || seconds>count+0.0001)throw new IOException();
        }
        if((long)w*h>921600 && freeHeap()<(160L<<20))throw new IOException();
        // Keep at most 24 MiB of RGB frames. Let longer clips reduce resolution, not playback speed.
        long budget=Math.min(24L<<20,Math.min(Runtime.getRuntime().maxMemory()/10,freeHeap()/5));
        double scale=Math.min(1,Math.min(640.0/Math.max(w,h),Math.sqrt(budget/(4.0*w*h*count))));
        int width=(int)(w*scale),height=(int)(h*scale);
        if(width<1 || height<1)throw new IOException();
        BufferedImage[] frames=new BufferedImage[count];
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos((long)w*h*count>32000000?60:20);
        try(SeekableByteChannel channel=NIOUtils.readableChannel(file.toFile())){
            AWTFrameGrab reader=AWTFrameGrab.createAWTFrameGrab(channel);
            for(int i=0;i<count;i++){
                check(cancelled);
                if(System.nanoTime()-deadline>0 || freeHeap()<(24L<<20))throw new IOException();
                BufferedImage frame=reader.getFrameWithOrientation();
                if(frame==null || frame.getWidth()!=w || frame.getHeight()!=h)throw new IOException();
                BufferedImage image=new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                Graphics2D g=image.createGraphics();
                try{
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    g.drawImage(frame,0,0,width,height,null);
                }finally{g.dispose();frame.flush();}
                frames[i]=image;
            }
        }
        check(cancelled);
        return new NativeClip(frames,seconds);
    }

    // The EDT uses elapsed time instead of counting timer ticks, avoiding drift when painting is slow.
    void play(long now){
        if(playing)return;
        if(ended())elapsed=0;
        start=now-elapsed;playing=true;
    }
    void pause(long now){advance(now);playing=false;}
    void advance(long now){
        if(!playing)return;
        elapsed=Math.max(0,Math.min(now-start,duration));
        if(ended())playing=false;
    }
    boolean playing(){return playing;}
    boolean ended(){return elapsed==duration;}
    double progress(){return elapsed/(double)duration;}
    double seconds(){return duration/1e9;}
    int count(){return frames.length;}
    int index(){return (int)Math.min(count()-1,elapsed*count()/duration);}
    BufferedImage frame(){return frames[index()];}
    void seek(double fraction){
        if(!Double.isFinite(fraction))return;
        playing=false;
        elapsed=Math.round(Math.max(0,Math.min(1,fraction))*duration);
    }
    void step(int delta){
        int next=(int)Math.max(0,Math.min(count()-1,(long)index()+delta));
        playing=false;
        // Round up to the first whole nanosecond actually inside the requested frame.
        elapsed=(next*duration+count()-1)/count();
    }
    void release(){playing=false;for(BufferedImage image:frames)image.flush();}
}
