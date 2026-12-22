package trinity;

import com.google.gson.JsonObject;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static trinity.Util.*;

/** A loopback helper stalls its status response without ever receiving a render. */
public final class WorkerCancellationTest {
    private static final class Gate {
        final CountDownLatch started=new CountDownLatch(1), release=new CountDownLatch(1);
    }
    private final AtomicInteger statuses=new AtomicInteger(), renders=new AtomicInteger();
    private volatile Gate delay;
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private void respond(HttpExchange request)throws IOException{
        try{
            String route=request.getRequestURI().getPath();
            if(route.equals("/render"))renders.incrementAndGet();
            if(route.equals("/status")){
                statuses.incrementAndGet();
                Gate gate=delay;
                if(gate!=null){
                    gate.started.countDown();
                    try{gate.release.await(10,TimeUnit.SECONDS);}
                    catch(InterruptedException e){Thread.currentThread().interrupt();}
                }
            }
            byte[] data=GSON.toJson(obj("state","allowed","freeMB",8192,"busy",false,
                    "model","example.safetensors")).getBytes(StandardCharsets.UTF_8);
            request.sendResponseHeaders(200,data.length);
            request.getResponseBody().write(data);
        }finally{request.close();}
    }
    private void stopProbe(WorkerPool client,JsonObject job,Path target,boolean render)throws Exception{
        AtomicBoolean stop=new AtomicBoolean();
        Gate gate=new Gate();
        delay=gate;
        FutureTask<Void> request=new FutureTask<>(()->{
            if(render)client.render(job,null,target,stop,note->{});
            else client.prepare(job,stop);
            return null;
        });
        Thread probe=new Thread(request,"Cancellation check");
        probe.setDaemon(true);
        probe.start();
        try{
            check(gate.started.await(3,TimeUnit.SECONDS));
            stop.set(true);
            try{request.get(2500,TimeUnit.MILLISECONDS);throw new AssertionError("Probe continued after cancellation.");}
            catch(ExecutionException failure){check(failure.getCause() instanceof Problem);}
        }finally{delay=null;gate.release.countDown();}
        check(!Files.exists(target)&&renders.get()==0);
        check("ready".equals(str(WorkerPoolTest.first(client),"state","")));
    }
    private void run()throws Exception{
        Path temp=Files.createTempDirectory("trinity-cancel-test-"), target=temp.resolve("unused.png");
        HttpServer helper=HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);
        helper.createContext("/",this::respond);
        helper.start();
        try(WorkerPool client=new WorkerPool(new WorkerPoolTest.Network("127.0.0.2"),
                new WorkerPoolTest.Render(),helper.getAddress().getPort())){
            client.mode("auto");
            JsonObject early=WorkerPoolTest.spec();
            client.pin(early);
            client.pair("127.0.0.1");
            client.prepare(early,new AtomicBoolean());
            check(statuses.get()==0); // This helper was paired after the job was submitted.
            client.mode("remote");
            JsonObject job=WorkerPoolTest.spec();
            client.pin(job);
            try{client.prepare(job,new AtomicBoolean(true));throw new AssertionError();}
            catch(Problem stopped){check(statuses.get()==0);}
            stopProbe(client,job,target,false);
            client.prepare(job,new AtomicBoolean());
            stopProbe(client,job,target,true);
            client.refresh();
            check(statuses.get()==4&&renders.get()==0);
        }finally{
            helper.stop(0);
            Files.deleteIfExists(target);
            Files.delete(temp);
        }
        System.out.println("Pinned helper scope, pre-cancellation, stalled preparation and handoff cancellation passed.");
    }
    public static void main(String[] args)throws Exception{new WorkerCancellationTest().run();}
}
