package trinity;
import com.google.gson.*;
import javax.swing.*;
import java.awt.*;
import static trinity.Util.*;

public final class NativeRecentJobsTest {
    private static void check(boolean ok,String reason){if(!ok)throw new AssertionError(reason);}
    private static void layout(Container parent){
        parent.doLayout();
        for(Component item:parent.getComponents())if(item instanceof Container)layout((Container)item);
    }
    private static void visible(NativeRecentJobs jobs,int width,int height){
        jobs.root.setSize(width,height);layout(jobs.root);
        for(JComponent c:new JComponent[]{jobs.open,jobs.reuse,jobs.settings,jobs.close,jobs.filter,jobs.clear}){
            Rectangle pos=SwingUtilities.convertRectangle(c.getParent(),c.getBounds(),jobs.root);
            check(pos.width>22 && pos.height>=20 && jobs.root.getBounds().contains(pos),"Control clipped at "+width+" "+pos);
        }
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            JsonArray all=new JsonArray();
            JsonObject first=obj("mode","text-to-image","renderer","java","status","completed","seed",0,
                    "prompt","Café at the coast","recipe",obj("width",640,"height",320,"model","java"));
            JsonObject privateJob=obj("mode","text-to-image","renderer","java","status","completed","seed",20,"prompt","",
                    "profile_id","00000000000000000000000000000001","training","subject","private_source",true,
                    "recipe",obj("width",768,"height",512,"model","java"));
            JsonObject third=obj("mode","image-to-image","renderer","local","status","completed","prompt","Moon over water","seed",418,
                    "recipe",obj("model","dreamshaper_8.safetensors","width",1024,"height",512));
            all.add(first);all.add(privateJob);all.add(third);
            all.add(obj("mode","image-to-video","renderer","local","status","failed","prompt","Slow zoom","seed",17));
            String original=all.toString();
            NativeRecentJobs jobs=new NativeRecentJobs(all,true);
            check(jobs.selected()==first && jobs.reuse.isEnabled() && jobs.settings.isEnabled(),"Seed zero");
            jobs.list.setSelectedIndex(2);
            jobs.filter.setText("cafe 640x320");
            check(jobs.selected()==first && jobs.description.getText().contains("Café"),"Accent insensitive and original spelling");
            jobs.clear.doClick(0);
            check(jobs.selected()==third,"Preserve original selection");
            jobs.filter.setText("dreamshaper 418 image");
            check(jobs.selected()==third && jobs.list.getSelectedIndex()==0,"Query by file, seed and mode");
            check(jobs.description.getText().contains("dreamshaper_8.safetensors") ||
                    jobs.description.getText().contains("DreamShaper"),"Show matching model");
            jobs.filter.setText("dreamshaper8 1024 × 512");
            check(jobs.selected()==third,"Ignore filename punctuation and size formatting");
            jobs.filter.setText("512x1024 dreamshaper8");
            check(jobs.selected()==null && !jobs.open.isEnabled(),"Do not confuse portrait and landscape");
            jobs.filter.setText("java subject private");
            check(jobs.selected()==privateJob && !jobs.reuse.isEnabled() && jobs.settings.isEnabled() &&
                  jobs.description.getText().contains("Subject variation"),"Subject title without prompt");
            jobs.filter.setText("FAILED zoom");
            check(jobs.open.isEnabled() && !jobs.settings.isEnabled(),"Inspect failed job");
            jobs.filter.setText("silk");
            check(jobs.selected()==null && !jobs.open.isEnabled() && !jobs.settings.isEnabled() && !jobs.reuse.isEnabled(),"No match");
            jobs.clear.doClick(0);
            check(!new NativeRecentJobs(all,false).reuse.isEnabled(),"Video workflow");
            visible(jobs,610,396);visible(jobs,730,560);visible(jobs,1300,700);
            check(original.equals(all.toString()),"Read-only snapshot");
            check(jobs.filter.getInputMap().get(KeyStroke.getKeyStroke("DOWN"))!=null,"Keyboard navigation");
        });
        System.out.println("Local recent job search, selection, private subjects, non-destructive review and keyboard passed.");
    }
}
