package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;
import static trinity.Util.*;

public final class OraclePromptTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void refuse(Runnable f){try{f.run();throw new AssertionError();}catch(Problem e){/* expected */}}
    private static void reply(HttpExchange x,int status,JsonObject data)throws IOException{
        byte[] text=GSON.toJson(data).getBytes(StandardCharsets.UTF_8);
        x.getResponseHeaders().set("Content-Type","application/json");
        x.sendResponseHeaders(status,text.length);
        try(OutputStream stream=x.getResponseBody()){stream.write(text);}
    }
    public static void main(String[] args)throws Exception{
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),8);
        final int port=server.getAddress().getPort();
        AtomicInteger calls=new AtomicInteger(),checks=new AtomicInteger(),redirects=new AtomicInteger();
        String draft="Blue whale, étoiles", edit="Moonlight with a blue whale in a violet galaxy.";
        server.createContext("/api/ping",x->{
            check("GET".equals(x.getRequestMethod()));
            int n=checks.incrementAndGet();
            if(n==1){reply(x,200,obj("app","other","version","1.0.0"));return;}
            if(n==2){reply(x,200,obj("app","oracle","version","2.fake"));return;}
            if(n==3){reply(x,200,obj("app","oracle","version","3.0.0"));return;}
            reply(x,200,obj("app","oracle","version",n==4?"1.2.0":"2.12.0"));
        });
        server.createContext("/v1/chat/completions",x->{
            check("POST".equals(x.getRequestMethod()));
            JsonObject request=Util.parse(new InputStreamReader(x.getRequestBody(),StandardCharsets.UTF_8));
            JsonArray messages=request.getAsJsonArray("messages");
            check(messages.size()==2 && request.size()==5);
            check(messages.get(0).getAsJsonObject().get("role").getAsString().equals("system"));
            JsonObject user=messages.get(1).getAsJsonObject();
            check(user.size()==2 && draft.equals(str(user,"content","")) && str(user,"role","").equals("user"));
            int n=calls.incrementAndGet();
            if(n==2){x.getResponseHeaders().set("Location","http://127.0.0.1:"+port+"/redirect");reply(x,307,obj());return;}
            if(n==3){reply(x,200,obj());return;}
            String suggestion=n==4?"<think>":edit;
            JsonArray choices=new JsonArray();
            choices.add(obj("message",obj("content",suggestion),"finish_reason",n==5?"length":"stop"));
            reply(x,200,obj("choices",choices));
        });
        server.createContext("/redirect",x->{redirects.incrementAndGet();reply(x,400,obj());});
        server.start();
        try{
            refuse(()->OraclePrompt.refine("",0,false,port));
            refuse(()->OraclePrompt.refine(draft,3,false,port));
            check(checks.get()==0);
            refuse(()->OraclePrompt.refine(draft,0,false,port));
            refuse(()->OraclePrompt.refine(draft,0,false,port));
            refuse(()->OraclePrompt.refine(draft,0,false,port));
            check(calls.get()==0);
            check(edit.equals(OraclePrompt.refine(draft,0,false,port)));
            for(int n=0;n<4;n++)refuse(()->OraclePrompt.refine(draft,2,true,port));
            check(redirects.get()==0 && calls.get()==5);
            check(edit.equals(OraclePrompt.refine(draft,3,true,port)));
        }finally{server.stop(0);}
        System.out.println("Optional Oracle prompt review, text-only requests, validation and redirects passed.");
    }
}
