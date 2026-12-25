package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.awt.Component;
import java.awt.Container;
import java.awt.image.BufferedImage;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic data only, including the loopback tests. No external requests, GUI, jobs or real files. */
public final class WebReferencesTest {
    private static void check(boolean pass,String message){if(!pass)throw new AssertionError(message);}
    private static JButton button(Container root,String text){
        for(Component part:root.getComponents()){
            if(part instanceof JButton && text.equals(((JButton)part).getText()))return (JButton)part;
            if(part instanceof Container){JButton b=button((Container)part,text);if(b!=null)return b;}
        }
        return null;
    }
    private static void rejected(byte[] bytes) throws Exception {
        try{WebReferences.decode(bytes);throw new AssertionError("Unsafe raster");}
        catch(IOException expected){}
    }
    private static int call(int port,String path,String body,boolean trusted) throws Exception {
        HttpURLConnection c=(HttpURLConnection)new URL("http://127.0.0.1:"+port+"/api/references/"+path).openConnection(Proxy.NO_PROXY);
        try {
            c.setConnectTimeout(1500);c.setReadTimeout(2500);
            if(trusted)c.setRequestProperty("X-Trinity","1");
            if(body!=null) {
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json");
                try(OutputStream out=c.getOutputStream()){out.write(body.getBytes(StandardCharsets.UTF_8));}
            }
            return c.getResponseCode();
        }finally{c.disconnect();}
    }
    private static void routes() throws Exception {
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),4);
        server.createContext("/",x -> {
            Request r=new Request(x);
            try{
                r.validate();if(!ReferenceRoutes.handle(r))r.error(404,"No route");
            }catch(Problem e){r.error(e.code,e.getMessage());}finally{x.close();}
        });
        server.start();
        try{
            int port=server.getAddress().getPort();
            check(call(port,"search",null,true)==405,"GET");
            check(call(port,"search","{}",false)==403,"Missing header");
            check(call(port,"search?url=x","{}",true)==400,"URL parameters");
            check(call(port,"search","{\"query\":\"localhost\"}",true)==400,"Private query");
            check(call(port,"search","{\"query\":\"oak\",\"url\":\"x\"}",true)==400,"Extra fields");
            check(call(port,"preview","{\"id\":\"https://example.org/\"}",true)==400,"URL as ID");
            check(call(port,"preview","{\"id\":\"00000000000000000000000000000000\"}",true)==404,"Unknown ID");
        } finally {server.stop(0);}
    }
    public static void main(String[] args) throws Exception {
        String text=String.join(" ",java.util.Collections.nCopies(48,"light"));
        check(WebReferences.query(text).length()==119,"Whole word range");
        check("夜空 café".equals(WebReferences.query("夜空,  café!")),"Unicode terms");
        for(String unsafe:new String[]{"","@","---","localhost","192.168.1.1","::1","example.net","C:\\images",
                "file:///example","phone","+1 (000) 000-0000","private key",text+" password",text+" @",text+" token",
                "confidential","api-key","abc\u202edef"})check(WebReferences.query(unsafe).isEmpty(),"Risky query");
        check("commons.wikimedia.org".equals(WebReferences.searchUri("blue whale",false).getHost()),"Commons");
        check("en.wikipedia.org".equals(WebReferences.searchUri("blue whale",true).getHost()),"Fallback");
        String host="https://upload.wikimedia.org",path="/wikipedia/commons/thumb/4/45/Example.jpg/960px-Example.jpg";
        check(URI.create(host+path).equals(WebReferences.asset(host+path+"?x=a")),"Strip query");
        for(String bad:new String[]{"http://upload.wikimedia.org"+path,host+".example.org"+path,host+"@example.org"+path,
                host+":80"+path,host+path+".svg",host+path+"#x",host+path.replace("Example","%2F"),
                host+path.replace("Example","%255c"),host+"/wiki/Example.jpg"})check(WebReferences.asset(bad)==null,"Unsafe asset");
        JsonObject info=obj("mime","image/jpeg","thumburl",host+path,"extmetadata",
            obj("Artist",obj("value","<a href='x'>Jane &amp; Co</a>"),"LicenseShortName",obj("value","CC BY 4.0")));
        JsonArray pages=new JsonArray();
        pages.add(obj("title","File:Example.jpg","imageinfo",new JsonObject[]{info}));
        pages.add(obj("title","File:Other.svg","imageinfo",new JsonObject[]{info}));
        List<WebReferences.Reference> refs=WebReferences.parseResults(obj("query",obj("pages",pages)),"sample");
        check(refs.size()==1 && refs.get(0).artist.equals("Jane & Co") && refs.get(0).license.equals("CC BY 4.0"),"Attribution");
        JsonObject row=ReferenceRoutes.remember(refs).get(0).getAsJsonObject();
        check(!row.has("preview") && ReferenceRoutes.find(row.get("id").getAsString())==refs.get(0),"Safe handles");
        check(str(row,"source","").equals("https://commons.wikimedia.org/wiki/File:Example.jpg"),"Source");
        rejected(new byte[15]);rejected(new byte[(6<<20)+1]);rejected(new byte[32]);
        rejected(ReferenceRoutes.png(new BufferedImage(16,15,BufferedImage.TYPE_INT_RGB)));
        BufferedImage photo=new BufferedImage(1664,832,BufferedImage.TYPE_INT_RGB);
        BufferedImage preview=WebReferences.decode(ReferenceRoutes.png(photo));
        check(preview.getWidth()==1280 && preview.getHeight()==640,"Bounded preview");
        ByteArrayOutputStream jpg=new ByteArrayOutputStream();
        ImageIO.write(photo,"jpeg",jpg);
        check(WebReferences.decode(jpg.toByteArray()).getHeight()==640,"JPEG");
        Path file=WebReferences.save(preview);
        try{check(ImageIO.read(file.toFile()).getWidth()==1280,"Image import");}
        finally{Files.deleteIfExists(file);}
        SwingUtilities.invokeAndWait(() -> {
            AtomicInteger skips=new AtomicInteger();
            WebReferences review=new WebReferences(f -> {throw new AssertionError("Unexpected import");},skips::incrementAndGet);
            check(!button(review.root,"Use reference").isEnabled(),"Import without preview");
            button(review.root,"Cancel").doClick(0);
            check(skips.get()==0,"Cancel submitted");
            button(review.root,"Generate without reference").doClick(0);
            check(skips.get()==1,"Skip");
            WebReferences manual=new WebReferences(f -> {},null);
            check(button(manual.root,"Generate without reference")==null,"Manual lookup");
        });
        routes();
        System.out.println("WebReferencesTest passed (privacy, media validation, attribution, review and loopback API).");
    }
}
