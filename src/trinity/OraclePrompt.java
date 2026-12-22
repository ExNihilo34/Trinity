package trinity;

import com.google.gson.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import static trinity.Util.*;

/** A desktop-only, explicit one-message request. No discovery, chat history or fallback. */
final class OraclePrompt {
    private static final String[] HELP={
        "Use a supported scene such as mountains, forest, coast, city, galaxy or a blue whale in space. Add sunset, moonlight, aurora, rain or snow as appropriate.",
        "Describe the treatment only. Use effects such as vintage, monochrome, ink sketch, neon, warm or cool.",
        "Use a slow zoom, pan left, pan right or still camera. Optional effects are rain, fireflies, sparkles or snow."
    };
    private OraclePrompt(){}
    static String refine(String prompt,int mode,boolean comfy){
        return refine(prompt,mode,comfy,18484);
    }
    static String refine(String prompt,int mode,boolean comfy,int port){
        if(mode<0 || mode>3 || mode==3 && !comfy || port<1024 || port>65535)
            throw new Problem(400,"Choose an image workflow, animation or AI restyle.");
        String original=StudioSpec.prompt(obj("prompt",prompt),"prompt");
        String instruction="Rewrite the user's idea as one concise "+StudioSpec.MODES.get(mode)+
                " prompt for a local media renderer. Keep the subject and intent. Output only the new prompt in under 60 words, without headings, quotes or commentary. "+
                (comfy?(mode>=2?"Describe motion, lighting and the camera. Keep the source composition consistent.":
                        "Describe composition, lighting and texture.") : HELP[mode]);
        try {
            JsonObject identity=request(port,"/api/ping",null);
            if(!"oracle".equals(str(identity,"app","")) || !str(identity,"version","").matches("[12]\\.[0-9]+\\.[0-9]+"))
                throw new Problem(409,"Open Oracle Java 1.x or 2.x on its default port and try again.");
            JsonArray messages = new JsonArray();
            messages.add(obj("role","system","content",instruction));
            messages.add(obj("role","user","content",original));
            JsonObject answer=request(port,"/v1/chat/completions",obj("messages",messages,"stream",false,
                    "temperature",0.45,"max_tokens",320,"chat_template_kwargs",obj("enable_thinking",false)));
            JsonObject choice=answer.getAsJsonArray("choices").get(0).getAsJsonObject();
            String suggestion=str(choice.getAsJsonObject("message"),"content","").trim();
            if("length".equals(str(choice,"finish_reason","")) || suggestion.isEmpty() || suggestion.length()>2000 ||
                    suggestion.contains("<think>") || suggestion.indexOf('\0')>=0 || NativeClient.confidential(suggestion))
                throw new Problem(502,"Oracle did not return a usable suggestion. Your prompt is unchanged.");
            return suggestion;
        }catch(Problem issue){throw issue;}
        catch(SocketTimeoutException e){throw new Problem(504,"Oracle took too long. Wait for the model to load, then try again.");}
        catch(IOException e){throw new Problem(503,"Open Oracle Java on this PC and choose a local model to refine your prompt.");}
        catch(RuntimeException e){throw new Problem(502,"Oracle did not return a usable suggestion. Your prompt is unchanged.");}
    }
    private static JsonObject request(int port,String path,JsonObject body)throws IOException{
        URL url=new URL("http","127.0.0.1",port,path);
        HttpURLConnection c=(HttpURLConnection)url.openConnection(Proxy.NO_PROXY);
        c.setUseCaches(false);c.setInstanceFollowRedirects(false);
        c.setConnectTimeout(2500);c.setReadTimeout(body==null?4000:120000);
        try{
            if(body!=null){
                byte[] payload=GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
                c.setRequestMethod("POST");c.setDoOutput(true);
                c.setRequestProperty("Content-Type","application/json; charset=utf-8");
                c.setFixedLengthStreamingMode(payload.length);
                try(OutputStream stream=c.getOutputStream()){stream.write(payload);}
            }
            if(c.getResponseCode()!=200)throw new Problem(503,"Check that Oracle Java is open with a local model available, then try again.");
            try(InputStream in=c.getInputStream()){
                return parse(new StringReader(new String(Request.bytes(in,128<<10),StandardCharsets.UTF_8)));
            }
        }finally{c.disconnect();}
    }
}
