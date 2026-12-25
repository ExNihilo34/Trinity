package trinity;

import com.google.gson.*;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.Util.*;

/** Synthetic snapshots and an in-process command recorder. No network, models or real pairing. */
public final class WorkerWindowTest {
    private static WorkerWindow window;
    private static final AtomicReference<JsonObject> state=new AtomicReference<>();
    private static final BlockingQueue<String> actions=new LinkedBlockingQueue<>();
    private static final AtomicInteger updates=new AtomicInteger();
    private static void check(boolean value,String label){if(!value) throw new AssertionError(label);}
    private static JsonObject peer(String id,String state,boolean incoming) {
        return obj("name","Test computer "+id,"ip","100.68.10."+id,"id","peer"+id,"state",state,"inbound",incoming);
    }
    private static Component find(Container holder,String text) {
        for(Component c:holder.getComponents()) {
            if(c instanceof JButton && text.equals(((JButton)c).getText()))return c;
            if(c instanceof JTextField && "IP".equals(text))return c;
            if(c instanceof JLabel && text.equals(((JLabel)c).getText()))return c;
            if(c instanceof Container) {
                Component found=find((Container)c,text);
                if(found!=null)return found;
            }
        }
        return null;
    }
    private static JButton button(String name) {
        JButton b=(JButton)find(window.root,name);
        check(b!=null,"missing "+name);
        return b;
    }
    private static void layout(Container c) {
        c.doLayout();
        for(Component child:c.getComponents()) if(child instanceof Container)layout((Container)child);
    }
    private static BufferedImage draw(int w,int h) {
        window.root.setSize(w,h);
        layout(window.root);layout(window.root);
        BufferedImage image=new BufferedImage(w,h,BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics=image.createGraphics();
        try {window.root.printAll(graphics);} finally {graphics.dispose();}
        return image;
    }

    private static void fake(WorkerWindow.Command action,String arg) {
        check(!EventQueue.isDispatchThread(),"pool operations must run in background");
        JsonObject next=state.get().deepCopy();
        switch(action) {
            case MODE:next.addProperty("mode",arg);break;
            case STOP:next.addProperty("address","");break;
            case SHARE:next.addProperty("address","100.68.10.90");break;
            case APPROVE:next.getAsJsonArray("peers").get(0).getAsJsonObject().addProperty("state","allowed");break;
            case REMOVE:next.getAsJsonArray("peers").remove(0);break;
            default:break;
        }
        state.set(next);
        actions.offer(action.name()+" "+arg);
    }
    private static void click(String name,String expected) throws Exception {
        int before=updates.get();
        EventQueue.invokeAndWait(() -> button(name).doClick(0));
        check(expected.equals(actions.poll(3,TimeUnit.SECONDS)),"command "+name);
        long deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(3);
        while(System.nanoTime()<deadline) {
            AtomicBoolean ok=new AtomicBoolean();
            EventQueue.invokeAndWait(() -> ok.set(button("Refresh").isEnabled() && (updates.get()>before || "Refresh".equals(name))));
            if(ok.get())return;
            Thread.sleep(20);
        }
        throw new AssertionError("did not complete "+name);
    }

    public static void main(String[] args)throws Exception {
        for(String good:new String[]{"100.64.0.17","100.127.1.34","100.68.10.9"}) check(WorkerWindow.validIP(good),"tailnet address");
        for(String bad:new String[]{"100.63.0.1","100.128.0.1","100.64.1.264","100.64.01.1","127.0.0.1","192.168.1.14",
                "100.68.0.1:1111","100.100.100.100","https://example.invalid","host.invalid",""})check(!WorkerWindow.validIP(bad),"reject non-helper");
        check(WorkerWindow.memory(obj("freeMB",1,"totalMB",0)).equals("RAM unavailable"),"unknown RAM");
        JsonArray peers=new JsonArray();
        state.set(obj("mode","local","address","","freeMB",14336L,"totalMB",32768L,"busy",false,"minutes",51,"peers",peers));
        EventQueue.invokeAndWait(() -> {
            window=new WorkerWindow(state::get,WorkerWindowTest::fake,updates::incrementAndGet);
            draw(760,600);
            check(button("Local only").isSelected(),"default mode");
            check(find(window.root,"No computers connected")!=null,"empty");
            check(find(window.root,"14.0 of 32.0 GB free")!=null,"host RAM");
            JTextField ip=(JTextField)find(window.root,"IP");ip.setText("127.0.0.1");
            button("Request").doClick(0);
            check(actions.isEmpty(),"invalid address did not pair");
            ip.setText(" 100.68.10.9 ");
        });
        click("Request","PAIR 100.68.10.9");
        click("Start sharing","SHARE ");
        click("Balanced","MODE auto");
        JsonObject changed=state.get().deepCopy();
        JsonArray rows=changed.getAsJsonArray("peers");
        rows.add(peer("3","pending",true));
        JsonObject ready=peer("5","ready",false);
        ready.addProperty("name","Studio desktop");ready.addProperty("freeMB",44032L);
        ready.addProperty("totalMB",65536L);ready.addProperty("model","SD 1.5");
        rows.add(ready);
        JsonObject busy=ready.deepCopy();
        busy.addProperty("name","Notebook");busy.addProperty("busy",true);busy.addProperty("id","peer7");
        busy.addProperty("ip","100.68.10.7");rows.add(busy);
        rows.add(peer("8","waiting",false));rows.add(peer("9","offline",false));rows.add(peer("10","denied",false));
        state.set(changed);
        BufferedImage[] example=new BufferedImage[1];
        EventQueue.invokeAndWait(() -> {
            window.display(changed);draw(760,600);
            check(button("Approve").getWidth()>0 && button("Decline").isEnabled(),"approval buttons");
            check(button("Balanced").isSelected(),"balanced");
            check(find(window.root,"43.0 of 64.0 GB free")!=null,"helper RAM");
            check(find(window.root,"51 min left")!=null,"expiry");
            for(String name:new String[]{"Ready","Rendering","Awaiting approval","Offline","Declined"})
                check(find(window.root,name)!=null,"visible state "+name);
            example[0]=draw(905,730);
        });
        if(args.length==1)ImageIO.write(example[0],"png",new File(args[0]));
        click("Approve","APPROVE peer3");
        click("Revoke","REMOVE peer3");
        click("Helpers only","MODE remote");
        click("Stop sharing","STOP ");
        EventQueue.invokeAndWait(() -> check(button("Helpers only").isSelected(),"stopping inbound sharing leaves outbound mode unchanged"));
        click("Refresh","REFRESH ");
        click("Remove","REMOVE peer5");
        click("Local only","MODE local");
        System.out.println("Computers panel passed with synthetic host, requests and helper activity.");
    }
}
