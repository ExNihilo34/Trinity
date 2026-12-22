package trinity;

import com.google.gson.*;
import com.sun.net.httpserver.HttpServer;
import java.awt.*;
import java.io.InputStreamReader;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.util.concurrent.atomic.*;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic loopback profile order tests. No files, models or render calls. */
public final class NativeProfileOrderTest {
    private static final String ID="22222222222222222222222222222222";
    private static final JsonObject A=row("11111111111111111111111111111111","Azure");
    private static final JsonObject B=row(ID,"Copper");
    private static final JsonObject C=row("33333333333333333333333333333333","Gold");
    private static JsonObject row(String id,String name){
        return obj("id",id,"name",name,"training","subject","trained",true,"examples",3,
                "settings",obj("mode","text-to-image","renderer","java","model","java","route","java",
                "width",768,"height",512,"steps",20,"cfg",7,"seed",5));
    }
    private static JsonObject rows(int revision,JsonObject... profiles){
        return obj("revision",revision,"profiles",profiles);
    }
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void shortcut(NativeProfiles ui){
        Object binding=ui.list.getInputMap(JComponent.WHEN_FOCUSED).get(KeyStroke.getKeyStroke("control HOME"));
        ui.list.getActionMap().get(binding).actionPerformed(null);
    }
    private static void layout(Container c){
        c.doLayout();
        for(Component child:c.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void size(NativeProfiles ui,int width,int height){
        ui.root.setSize(width,height);
        for(int i=0;i<4;i++)layout(ui.root);
        JButton b=ui.moveTop;
        Rectangle bounds=SwingUtilities.convertRectangle(b.getParent(),b.getBounds(),ui.root);
        check(ui.root.getBounds().contains(bounds)&&bounds.width>=b.getPreferredSize().width,"Clipped move action");
        check(ui.filter.getWidth()>=135,"Clipped profile search: "+ui.filter.getWidth());
        check("Move to top".equals(b.getAccessibleContext().getAccessibleName()),"Missing accessible label");
        check(b.getIcon()!=null && (width<900 || "Move to top".equals(b.getText())),"Missing action");
    }
    private static void await(NativeProfiles ui)throws Exception{
        long until=System.nanoTime()+8000000000L;
        AtomicBoolean ready=new AtomicBoolean();
        while(System.nanoTime()<until){
            SwingUtilities.invokeAndWait(()->ready.set(ui.list.isEnabled()));
            if(ready.get())return;
            Thread.sleep(10);
        }
        throw new AssertionError("List never ready");
    }
    private static void preserved(NativeProfiles ui){
        check("Copper".equals(ui.filter.getText()) && B.equals(ui.list.getSelectedValue()),"Selection changed");
        check("Draft name".equals(ui.name.getText()) && ui.training.getSelectedIndex()==1,"Draft changed");
        check(ui.samples.size()==2 && ui.files.getSelectedIndex()==1
                && Paths.get("second.png").equals(ui.samples.get(1)),"Example draft changed");
    }
    public static void main(String[] args)throws Exception{
        AtomicInteger posts=new AtomicInteger();
        AtomicReference<Throwable> error=new AtomicReference<>();
        HttpServer server=HttpServer.create(new InetSocketAddress("127.0.0.1",0),0);
        server.createContext("/",e->{
            int status=200;
            JsonObject reply=rows(4,A,B,C);
            try{
                check("1".equals(e.getRequestHeaders().getFirst("X-Trinity")),"Local header");
                String path=e.getRequestURI().toString();
                if("GET".equals(e.getRequestMethod()))check("/api/profiles".equals(path),"Unexpected GET");
                else{
                    check("POST".equals(e.getRequestMethod()) && ("/api/profiles/"+ID+"/first").equals(path),"Wrong route");
                    check(obj("revision",4).equals(parse(new InputStreamReader(e.getRequestBody(),StandardCharsets.UTF_8))),"Unexpected payload");
                    switch(posts.incrementAndGet()){
                        case 1:status=409;reply=obj("error","Refresh required");break;
                        case 2:reply=rows(5,B,C,A);break;
                        case 3:reply=rows(4,B,A,C);break;
                        case 4:reply=rows(5,B,A,C);reply.addProperty("revision",5.5);break;
                        case 5:
                            JsonObject changed=B.deepCopy();
                            changed.getAsJsonObject("settings").addProperty("seed",99);
                            reply=rows(5,changed,A,C);break;
                        case 6:reply=rows(5,B,A,C);break;
                        default:throw new AssertionError("Repeated POST");
                    }
                }
            }catch(Throwable problem){error.set(problem);status=500;}
            byte[] bytes=reply.toString().getBytes(StandardCharsets.UTF_8);
            e.sendResponseHeaders(status,bytes.length);e.getResponseBody().write(bytes);e.close();
        });
        server.start();
        try(NativeClient client=new NativeClient("http://127.0.0.1:"+server.getAddress().getPort()+"/")){
            AtomicReference<NativeProfiles> ref=new AtomicReference<>();
            SwingUtilities.invokeAndWait(()->{
                JsonObject draft=B.getAsJsonObject("settings").deepCopy();
                draft.addProperty("source_profile",ID);
                NativeProfiles ui=new NativeProfiles(client,draft,p->{throw new AssertionError("Automatic activation");},
                        (t,s)->{throw new AssertionError("Unexpected confirmation");});
                ref.set(ui);
                ui.editActive(B,100,p->{throw new AssertionError("Settings changed");});
                JsonObject changed=B.deepCopy();
                changed.getAsJsonObject("settings").addProperty("seed",42);
                ui.install(rows(4,A,changed,C),ID,null);
                check(!ui.moveTop.isEnabled(),"Stale active settings");
                ui.install(rows(4,A,B,C),ID,null);
                ui.name.setText("Draft name");ui.training.setSelectedIndex(1);
                ui.samples.addElement(Paths.get("first.png"));ui.samples.addElement(Paths.get("second.png"));
                ui.files.setSelectedIndex(1);ui.filter.setText("Copper");
                size(ui,648,440);size(ui,1024,700);
                check(ui.list.getSelectedIndex()==0 && ui.moveTop.isEnabled(),"Filtered first is not first overall");
                ui.rename.doClick(0);check(!ui.moveTop.isEnabled(),"Renaming");shortcut(ui);ui.cancelRename.doClick(0);
            });
            NativeProfiles ui=ref.get();
            for(int i=1;i<=6;i++){
                final int step=i;
                SwingUtilities.invokeAndWait(()->{
                    preserved(ui);check(ui.moveTop.isEnabled(),"Action unavailable");
                    if(step==2)ui.moveTop.doClick(0);else shortcut(ui);
                    check(!ui.moveTop.isEnabled(),"Busy controls");shortcut(ui);
                });
                await(ui);
                if(error.get()!=null)throw new AssertionError(error.get());
                check(posts.get()==i,"Duplicate action");
                SwingUtilities.invokeAndWait(()->{
                    preserved(ui);check(!ui.moveTop.isEnabled(),"Unverified or already first");shortcut(ui);
                    if(step<6)ui.refresh();
                });
                await(ui);
            }
            SwingUtilities.invokeAndWait(()->{
                ui.clearFilter.doClick(0);
                check(ui.list.getSelectedIndex()==0 && B.equals(ui.list.getSelectedValue()),"Moved selection");
                check(A.equals(ui.list.getModel().getElementAt(1)) && C.equals(ui.list.getModel().getElementAt(2)),"Remaining order");
                ui.list.setSelectedIndex(1);check(ui.moveTop.isEnabled(),"Second profile");
            });
        }finally{server.stop(0);}
        System.out.println("Move to top, compact and wide layouts, keyboard, filtered order and stale guards passed.");
    }
}
