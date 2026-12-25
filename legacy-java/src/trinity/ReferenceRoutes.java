package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.Headers;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import static trinity.Util.*;

/** Browser bridge. Only a public search term or a recent result ID may cross the API. */
final class ReferenceRoutes {
    private static final Semaphore calls=new Semaphore(2);
    private static final Map<String,Match> matches=new LinkedHashMap<>();
    private static final class Match {
        final long created=System.nanoTime();
        final WebReferences.Reference ref;
        Match(WebReferences.Reference ref){this.ref=ref;}
    }

    static synchronized JsonArray remember(List<WebReferences.Reference> refs) {
        JsonArray items=new JsonArray();
        for(WebReferences.Reference ref:refs) {
            String id=UUID.randomUUID().toString().replace("-","");
            matches.put(id,new Match(ref));
            if(matches.size()>128)matches.remove(matches.keySet().iterator().next());
            items.add(obj("id",id,"title",ref.title,"artist",ref.artist,"license",ref.license,
                          "source",ref.source.toASCIIString()));
        }
        return items;
    }

    static synchronized WebReferences.Reference find(String id) {
        Match match=matches.get(id);
        if(match==null || System.nanoTime()-match.created>=TimeUnit.MINUTES.toNanos(15)) {
            matches.remove(id);
            throw new Problem(404,"This reference has expired. Search again to refresh the list.");
        }
        return match.ref;
    }

    static byte[] png(BufferedImage image) throws IOException {
        ByteArrayOutputStream bytes=new ByteArrayOutputStream();
        try(MemoryCacheImageOutputStream memory=new MemoryCacheImageOutputStream(bytes)) {
            if(!ImageIO.write(image,"png",memory))throw new IOException();
        }
        return bytes.toByteArray();
    }

    static boolean handle(Request r) throws IOException {
        boolean search=r.path.equals("/api/references/search");
        if(!search && !r.path.equals("/api/references/preview"))return false;
        if(!r.method.equals("POST"))throw new Problem(405,"Use POST to look up a reference.");
        Headers h=r.exchange.getRequestHeaders();
        if(!"1".equals(h.getFirst("X-Trinity")) || h.get("X-Trinity").size()!=1)
            throw new Problem(403,"Open Web references in Trinity.");
        if(h.containsKey("Transfer-Encoding") || h.containsKey("Content-Encoding") ||
                r.exchange.getRequestURI().getRawQuery()!=null || !h.containsKey("Content-Length") ||
                h.get("Content-Length").size()!=1 || Long.parseLong(h.getFirst("Content-Length"))>2048)
            throw new Problem(400,"Send just the search terms or the selected reference ID.");
        JsonObject body=r.body();
        String key=search?"query":"id";
        JsonElement value=body.get(key);
        if(body.size()!=1 || value==null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString())
            throw new Problem(400,"Invalid reference request.");
        String input=value.getAsString();
        if(search ? !input.equals(WebReferences.validate(input)) : !input.matches("[a-f0-9]{32}"))
            throw new Problem(400,"Use the displayed search terms or select a recent result.");
        if(!calls.tryAcquire())throw new Problem(429,"A reference is still loading. Please try again shortly.");
        try {
            if(search)r.json(obj("results",remember(WebReferences.search(input))));
            else r.send(200,"image/png",png(WebReferences.preview(find(input))));
        } catch(IOException unavailable) {
            throw new Problem(502,search?"Wikimedia is unavailable. Try again or generate without a reference.":
                            "This preview is unavailable. Select another image or skip this step.");
        } finally {calls.release();}
        return true;
    }
}
