package trinity;

import com.sun.net.httpserver.HttpServer;
import java.awt.Color;
import java.awt.event.MouseEvent;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import org.jcodec.api.awt.AWTSequenceEncoder;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.Rational;

/** Only synthetic frames and the same fixed loopback result route used by the desktop. */
public final class NativeClipTest {
    private static final String ID="0123456789abcdef0123456789abcdef";
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void movie(Path path,int count,int width)throws Exception{
        try(SeekableByteChannel out=NIOUtils.writableChannel(path.toFile())){
            AWTSequenceEncoder encoder=new AWTSequenceEncoder(out,Rational.R(12,1));
            BufferedImage frame=new BufferedImage(width,96,BufferedImage.TYPE_INT_RGB);
            Graphics2D g=frame.createGraphics();
            try{
                for(int i=0;i<count;i++){
                    g.setColor(i<count/2?Color.BLUE:Color.RED);
                    g.fillRect(0,0,width,96);
                    encoder.encodeImage(frame);
                }
                encoder.finish();
            }finally{g.dispose();}
        }
    }
    private static void reject(NativeClient client,String renderer,boolean stopped)throws Exception{
        try{
            NativeClip.load(client,renderer,ID,new AtomicBoolean(stopped));
            throw new AssertionError("Unsupported clip accepted");
        }catch(IOException expected){}
    }
    public static void main(String[] args)throws Exception{
        Path path=Files.createTempFile("Trinity-native-test-",".mp4");
        AtomicInteger requests=new AtomicInteger();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/api/results/"+ID+"/0",x -> {
            try{
                requests.incrementAndGet();
                byte[] bytes=Files.readAllBytes(path);
                x.getResponseHeaders().set("Content-Type","video/mp4");
                x.sendResponseHeaders(200,bytes.length);
                x.getResponseBody().write(bytes);
            }finally{x.close();}
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            reject(client,"comfy",false);
            reject(client,"java",true);
            check(requests.get()==0);
            movie(path,12,768);
            NativeClip clip=NativeClip.load(client,"java",ID,new AtomicBoolean());
            check(clip.count()==12 && Math.abs(clip.seconds()-1)<0.0001 && clip.frame().getWidth()<=640);
            check(!clip.playing() && !clip.ended() && clip.progress()==0);
            int first=clip.frame().getRGB(12,12);
            clip.play(0);clip.advance(250000000L);clip.pause(500000000L);
            check(!clip.playing() && clip.progress()==0.5);
            clip.advance(1100000000L);
            check(clip.progress()==0.5);
            clip.play(2000000000L);clip.advance(2600000000L);
            check(!clip.playing() && clip.ended() && clip.frame().getRGB(12,12)!=first);
            clip.play(3000000000L);check(clip.playing() && clip.progress()==0);
            clip.seek(.5);check(!clip.playing() && clip.index()==6);
            clip.seek(Double.NaN);check(clip.index()==6);
            clip.seek(-1);check(clip.progress()==0);
            for(int i=1;i<12;i++){clip.step(1);check(clip.index()==i);}
            clip.seek(4);check(clip.ended() && clip.index()==11);
            for(int i=10;i>=0;i--){clip.step(-1);check(clip.index()==i);}
            clip.step(-1);check(clip.index()==0);
            javax.swing.SwingUtilities.invokeAndWait(()->{
                NativeStudioPreview pane=new NativeStudioPreview();
                pane.setSize(436,224);pane.picture=new BufferedImage(12,12,BufferedImage.TYPE_INT_RGB);
                final double[] sought={-1};
                pane.seekAction=position->sought[0]=position;
                pane.position=0;
                pane.dispatchEvent(new MouseEvent(pane,MouseEvent.MOUSE_PRESSED,0,0,218,207,1,false,1));
                check(sought[0]==.5);
                pane.dispatchEvent(new MouseEvent(pane,MouseEvent.MOUSE_DRAGGED,0,0,435,207,0,false,0));
                check(sought[0]==1);
                pane.dispatchEvent(new MouseEvent(pane,MouseEvent.MOUSE_RELEASED,0,0,435,207,1,false,1));
                pane.dispatchEvent(new MouseEvent(pane,MouseEvent.MOUSE_DRAGGED,0,0,218,207,0,false,0));
                check(sought[0]==1);
            });
            clip.release();
            movie(path,81,96);
            clip=NativeClip.load(client,"java",ID,new AtomicBoolean());
            check(clip.count()==81);clip.release();
            movie(path,82,96);
            reject(client,"java",false);
        }finally{server.stop(0);Files.deleteIfExists(path);}
        System.out.println("Native clip tests passed");
    }
}
