package trinity;

import com.sun.net.httpserver.*;
import java.awt.Desktop;
import java.awt.GraphicsEnvironment;
import java.io.*;
import java.net.*;
import java.nio.channels.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import javax.swing.JOptionPane;

/** Standalone Trinity window and its local media API. No agent services or chat database. */
public final class Trinity implements AutoCloseable {
    static final String VERSION="2.80.0";
    final Path data;
    private final FileChannel lockFile;
    private final FileLock lock;
    private final Studio studio;
    private final HttpServer server;
    private final ExecutorService pool=new ThreadPoolExecutor(3,18,45,TimeUnit.SECONDS,new SynchronousQueue<Runnable>(),
        r -> {Thread t=new Thread(r,"Trinity local request");t.setDaemon(true);return t;});
    private final AtomicBoolean closing=new AtomicBoolean();
    Trinity(Path directory,int port) throws IOException {
        data=directory.toAbsolutePath().normalize();
        Files.createDirectories(data);
        lockFile=FileChannel.open(data.resolve("trinity.lock"),StandardOpenOption.CREATE,
                StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
        try {
            FileLock acquired;
            try { acquired=lockFile.tryLock(); }
            catch(OverlappingFileLockException busy){ acquired=null; }
            if(acquired==null)throw new Problem(409,"Trinity is already using this folder. Check the open window.");
            lock=acquired;
        } catch(IOException|RuntimeException failure){
            lockFile.close();
            throw failure;
        }
        try {
            server=HttpServer.create(new InetSocketAddress("127.0.0.1",port),32);
            try{
                studio=new Studio(data);
                server.createContext("/",this::handle);
                server.setExecutor(pool);
            }catch(Exception e){server.stop(0);throw e;}
        } catch(IOException|RuntimeException e){lock.release();lockFile.close();throw e;}
    }
    void start(){ server.start(); }
    boolean hasRenders(){return studio.hasRenders();}
    String url(){return "http://127.0.0.1:"+server.getAddress().getPort()+"/";}
    private void handle(HttpExchange x){
        Request r=new Request(x);
        try{
            try {
                r.validate();
                if(r.path.startsWith("/api/"))studio.handle(r);
                else staticFile(r);
            } catch(Problem e){r.error(e.code,e.getMessage());}
            catch(Exception e){r.error(500,"Could not process this request. Check the selected file and free disk space.");}
        }catch(IOException disconnected){/* a closed client cannot receive errors */}
        finally{x.close();}
    }
    private static void staticFile(Request r) throws IOException {
        if(!r.method.matches("GET|HEAD"))throw new Problem(405,"Use GET.");
        String name=r.path.equals("/")?"/index.html":r.path;
        String type;
        switch(name){
            case "/index.html":type="text/html";break;
            case "/app.js":type="application/javascript";break;
            case "/style.css":type="text/css";break;
            case "/landscape.svg":type="image/svg+xml";break;
            default:throw new Problem(404,"File not found.");
        }
        try(InputStream stream=Trinity.class.getResourceAsStream("/web"+name)){
            if(stream==null)throw new Problem(404,"File not found.");
            r.send(200,type+"; charset=utf-8",Request.bytes(stream,2<<20));
        }
    }
    public void close(){
        if(!closing.compareAndSet(false,true))return;
        server.stop(0);pool.shutdownNow();
        WorkerPool.instance().close();
        try{studio.close();}
        finally{try{lock.release();lockFile.close();}catch(IOException ignored){}}
    }
    private static int port(String value){
        if(value.matches("[0-9]{4,5}")){
            int n=Integer.parseInt(value);if(n>=1024 && n<=65535)return n;
        }
        throw new Problem(400,"Use a local port from 1024 through 65535.");
    }
    public static void main(String[] args){
        boolean gui=!GraphicsEnvironment.isHeadless() && !Arrays.asList(args).contains("--no-browser")
                && !Arrays.asList(args).contains("--doctor");
        try{
            String java=System.getProperty("java.version");
            if(!"1.8.0_321".equals(java) || !"64".equals(System.getProperty("sun.arch.data.model")))
                throw new Problem(400,"Trinity needs Java 8 Update 321, 64-bit. Use the supplied launcher.");
            System.out.println("Trinity "+VERSION+" | Java "+java+" | 64-bit");
            boolean browser=false,doctor=false;
            int port=port(System.getProperty("trinity.port","8791"));
            for(int i=0;i<args.length;i++){
                switch(args[i]){
                    case "--check-runtime":return;
                    case "--doctor":doctor=true;break;
                    case "--browser":browser=true;break;
                    case "--no-browser":break;
                    case "--port":port=port(++i<args.length?args[i]:"");break;
                    case "--comfy-port": System.setProperty("trinity.comfyPort",String.valueOf(port(++i<args.length?args[i]:"")));break;
                    default:throw new Problem(400,"Use --browser, --no-browser, --port, --comfy-port, --doctor or --check-runtime.");
                }
            }
            Path home=Paths.get(Trinity.class.getProtectionDomain().getCodeSource().getLocation().toURI()).getParent();
            for(String tool:new String[]{"ffmpeg","ffprobe"}){
                Path file=home.resolve("bin").resolve(tool+(File.separatorChar=='\\'?".exe":""));
                if(System.getProperty("trinity."+tool)==null && Files.isRegularFile(file))System.setProperty("trinity."+tool,file.toString());
            }
            Path folder=Paths.get(System.getProperty("trinity.data",home.toString()));
            if(doctor){
                if(!StudioDoctor.check(folder,System.out))System.exit(2);
                return;
            }
            if(System.getProperty("trinity.data")==null && System.getProperty("trinity.profiles")==null)
                System.setProperty("trinity.profiles",Paths.get(System.getProperty("user.home"),".trinity","profiles").toString());
            Trinity app=new Trinity(folder,port);
            Runtime.getRuntime().addShutdownHook(new Thread(app::close,"Trinity shutdown"));
            app.start();
            System.out.println("Trinity is on "+app.url()+"  |  Press Ctrl+C to stop.");
            if(gui){
                if(browser)Desktop.getDesktop().browse(URI.create(app.url()));
                else NativeDesktop.open(app);
            }
        }catch(Exception error){
            String message=error instanceof Problem?error.getMessage():error instanceof BindException?
                "This port is in use. Close any other Trinity or Oracle Media window, then try again.":
                "Unable to open Trinity. Check the release folder and its write permissions.";
            System.err.println(message);
            if(gui)JOptionPane.showMessageDialog(null,message,"Trinity "+VERSION,JOptionPane.ERROR_MESSAGE);
            System.exit(1);
        }
    }
}
