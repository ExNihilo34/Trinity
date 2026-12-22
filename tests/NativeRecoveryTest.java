package trinity;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import static trinity.Util.*;

public final class NativeRecoveryTest {
    private static final String PARENT="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa";
    private static final String CHILD="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
    static JsonObject job(String id,String phase){
        JsonArray outputs=new JsonArray();
        if("completed".equals(phase))outputs.add(obj("kind","image"));
        return obj("id",id,"prompt","Harbor","renderer","local","seed",0,"status",phase,
                "detail","Test render","results",outputs);
    }
    private static NativeStudioPreview preview(Container root){
        for(Component c:root.getComponents()){
            if(c instanceof NativeStudioPreview)return (NativeStudioPreview)c;
            if(c instanceof Container){
                NativeStudioPreview view=preview((Container)c);
                if(view!=null)return view;
            }
        }
        return null;
    }
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try(NativeClient client=new NativeClient("http://127.0.0.1:12345/")){
                NativeStudio studio=new NativeStudio(client);
                NativeStudioPreview view=preview(studio.root);
                BufferedImage first=new BufferedImage(320,200,BufferedImage.TYPE_INT_RGB);
                BufferedImage last=new BufferedImage(128,128,BufferedImage.TYPE_INT_RGB);
                studio.display(job(PARENT,"completed"),first);
                studio.rememberSource(CHILD);check(!studio.recoverSource("other",false));
                for(String phase:new String[]{"failed","cancelled"}){
                    studio.rememberSource(PARENT);
                    studio.display(job(CHILD,"queued"),null);
                    studio.display(job(CHILD,"running"),null);
                    check(studio.busy() && view.picture==null);
                    studio.display(job(CHILD,phase),null);
                    check(view.picture==first && !studio.busy() && !studio.recoverSource("again",false));
                }
                studio.rememberSource(PARENT);
                check(studio.recoverSource("Submission failed",true) && view.picture==first);
                studio.rememberSource(PARENT);
                studio.display(job(CHILD,"completed"),last);
                check(!studio.recoverSource("success",false) && view.picture==last);
                studio.rememberSource(CHILD);studio.close();
                check(!studio.recoverSource("closed",false));
            }
        });
        System.out.println("Submission, cancellation, failure, successful handoff and recovery cleanup passed.");
    }
}
