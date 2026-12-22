package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.util.*;
import javax.swing.*;
import static trinity.Util.*;

/** The image draft is independent of the main editor and of the Oracle text assistant. */
public final class NativeRefineTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static void reject(NativeRefine form){
        try{form.request();throw new AssertionError("Expected an invalid draft");}
        catch(Problem p){check(p.code==400);}
    }
    private static void layout(Container view){
        view.doLayout();
        for(Component child:view.getComponents())if(child instanceof Container)layout((Container)child);
    }
    private static void test(){
        check(NativeRefine.sizes(4096,4096)[0].equals("1536 × 1536"));
        check(NativeRefine.sizes(2160,3840)[0].equals("864 × 1536"));
        check(NativeRefine.sizes(640,416)[0].equals("640 × 416"));
        for(int[] source:new int[][]{{4096,64},{64,4096},{64,64},{512,320},{810,1270}}){
            String[] sizes=NativeRefine.sizes(source[0],source[1]);
            check(new HashSet<>(Arrays.asList(sizes)).size()==sizes.length);
            for(String size:sizes){
                String[] pair=size.split(" × ");
                check(NativeStudio.sizeFits(Integer.parseInt(pair[0]),Integer.parseInt(pair[1]),false,false,true,1));
            }
        }
        BufferedImage original=new BufferedImage(512,320,BufferedImage.TYPE_INT_RGB);
        original.setRGB(16,15,0x123456);
        NativeRefine form=new NativeRefine(original,"Island at dusk",false);
        form.root.setSize(form.root.getPreferredSize());
        layout(form.root);layout(form.root);
        check(form.amount.getWidth()>400 && form.prompt.getWidth()>250);
        for(int width:new int[]{600,644,1030}){
            form.root.setSize(width,form.root.getPreferredSize().height);
            layout(form.root);layout(form.root);
            Rectangle guide=SwingUtilities.convertRectangle(form.cfg.getParent(),form.cfg.getBounds(),form.root);
            Rectangle avoid=SwingUtilities.convertRectangle(form.avoid.getParent(),form.avoid.getBounds(),form.root);
            check(guide.width>=96 && guide.height>=16 && guide.x+guide.width<=width-20);
            check(avoid.width>=300 && avoid.x+avoid.width<guide.x);
            for(JButton button:new JButton[]{form.recover,form.revise,form.subtle,form.undoLevel}){
                Rectangle box=SwingUtilities.convertRectangle(button.getParent(),button.getBounds(),form.root);
                check(box.width>=button.getPreferredSize().width && box.x+box.width<width);
            }
        }
        check(form.amount.getMinimum()==1 && form.amount.getMaximum()==85 && form.amount.getValue()==25);
        form.root.setSize(670,495);
        for(int i=0;i<4;i++)layout(form.root);
        check(form.settings.getVerticalScrollBar().isVisible());
        Rectangle action=SwingUtilities.convertRectangle(form.apply.getParent(),form.apply.getBounds(),form.root);
        check(action.y+action.height<=495 && action.y>=form.settings.getY()+form.settings.getHeight());
        form.settings.getVerticalScrollBar().setValue(Integer.MAX_VALUE);
        check(form.settings.getViewport().getViewPosition().y>0);
        check(action.equals(SwingUtilities.convertRectangle(form.apply.getParent(),form.apply.getBounds(),form.root)));
        check(form.percentage.getText().equals("25%"));
        form.amount.setValue(32);form.recover.doClick(0);
        check(form.amount.getValue()==65 && form.guide.getText().contains("prompt"));
        check(form.prompt.getText().equals("Island at dusk") && form.request().get("strength").getAsDouble()==.65);
        form.subject.setText("  Red lighthouse  ");reject(form);
        form.putFirst.doClick(0);
        check(str(form.request(),"prompt","").equals("Red lighthouse, Island at dusk"));
        form.recover.doClick(0);form.subject.setText("red lighthouse");form.subject.postActionEvent();
        check(form.prompt.getText().equals("Red lighthouse, Island at dusk"));
        Object undo=form.prompt.getInputMap().get(KeyStroke.getKeyStroke("control Z"));
        form.prompt.getActionMap().get(undo).actionPerformed(null);
        check(form.prompt.getText().equals("Island at dusk"));
        form.recover.doClick(0);form.subject.setText(String.join("",Collections.nCopies(2000,"a")));form.putFirst.doClick(0);
        check(form.prompt.getText().equals("Island at dusk"));reject(form);
        form.subject.setText("password:");form.putFirst.doClick(0);check(form.prompt.getText().equals("Island at dusk"));
        form.subject.setText("");
        form.revise.doClick(0);check(form.amount.getValue()==45);
        form.subtle.doClick(0);check(form.amount.getValue()==25 && form.undoLevel.isEnabled());
        form.undoLevel.doClick(0);check(form.amount.getValue()==32 && !form.undoLevel.isEnabled());
        form.amount.setValue(25);
        JsonObject draft=form.request();
        String id="0123456789abcdef0123456789abcdef";
        JsonObject p=obj("id",id,"name","Studio","settings",obj("mode","text-to-image","renderer","local",
                "route",WorkerPool.instance().profileRoute(),"model","studio.safetensors"));
        JsonObject movie=p.deepCopy();movie.getAsJsonObject("settings").addProperty("mode","image-to-video");
        JsonObject catalog=obj("profiles",Arrays.asList(p,movie));
        form.installModels(catalog,null);
        check(form.saved.getItemCount()==2 && form.saved.getSelectedIndex()==0 && form.request().equals(draft));
        form.installModels(obj(),"ffffffffffffffffffffffffffffffff");
        try{form.request();throw new AssertionError("Missing model silently replaced");}
        catch(Problem expected){check(expected.code==409);}
        form.saved.setSelectedIndex(0);
        check(form.request().equals(draft) && !draft.has("model_profile_id"));
        check(str(draft,"mode","").equals("image-to-image") && str(draft,"renderer","").equals("local"));
        check(num(draft,"width",0)==512 && num(draft,"height",0)==320 && !draft.has("seed"));
        check(!draft.has("input_id") && !draft.has("checkpoint") && !draft.has("negative_prompt"));
        check(draft.get("strength").getAsDouble()==.25);
        check(num(draft,"steps",0)==20);
        form.sampling.setSelectedItem(Sampling.DETAIL.steps);
        check(num(form.request(),"steps",0)==32 && form.request().get("strength").getAsDouble()==.25);
        form.sampling.setSelectedItem(Sampling.QUICK.steps);
        check(num(form.request(),"steps",0)==10);
        check(form.sampling.getItemCount()==80);
        for(int n:new int[]{1,17,32,47,80}){
            form.sampling.setSelectedItem(n);
            JsonObject next=form.request();
            next.addProperty("input_id","0123456789abcdef0123456789abcdef");
            check(num(StudioSpec.validate(next),"steps",0)==n);
            NativeRefine again=new NativeRefine(original,"Island",false,new NativeRefine.Tuning(next),12);
            check(num(again.request(),"steps",0)==n && !again.request().has("seed"));
        }
        check(str(draft,"prompt","").equals("Island at dusk"));
        for(int n:new int[]{1,25,49,85}){
            form.amount.setValue(n);
            check(form.percentage.getText().equals(n+"%"));
            JsonObject request=form.request();
            request.addProperty("input_id","0123456789abcdef0123456789abcdef");
            check(StudioSpec.validate(request).get("strength").getAsDouble()==n/100.0);
        }
        form.prompt.setText("  Moonlit sky and rocks  ");
        form.model.setSelectedIndex(1);form.size.setSelectedItem("1536 × 960");form.seed.setText("2147483647");
        JsonObject edit=form.request();
        check(num(edit,"width",0)==1536 && num(edit,"height",0)==960);
        check(num(edit,"seed",-1)==Integer.MAX_VALUE && str(edit,"renderer","").equals("comfy"));
        check(str(edit,"prompt","").equals("Moonlit sky and rocks"));
        NativeRefine repeat=new NativeRefine(original,str(edit,"prompt",""),true);
        check(repeat.model.getSelectedIndex()==1 && repeat.amount.getValue()==25 && repeat.seed.getText().isEmpty());
        check(str(repeat.request(),"prompt","").equals("Moonlit sky and rocks"));
        JsonObject parent=obj("negative_prompt","  blur, text  ","cfg",5.5);
        NativeRefine tuned=new NativeRefine(original,"A lighthouse",false,new NativeRefine.Tuning(parent),0);
        check(tuned.reuse.isVisible() && !form.reuse.isVisible() && !tuned.request().has("seed"));
        tuned.reuse.doClick(0);
        check(num(tuned.request(),"seed",-1)==0 && tuned.request().get("cfg").getAsDouble()==5.5);
        check(str(tuned.request(),"negative_prompt","").equals("blur, text"));
        tuned.avoid.setText("");tuned.cfg.setText("0");
        check(!tuned.request().has("negative_prompt") && tuned.request().get("cfg").getAsDouble()==0);
        for(String bad:Arrays.asList("NaN","Infinity","-1","30.1","not a number")){tuned.cfg.setText(bad);reject(tuned);}
        tuned.cfg.setText("30");tuned.avoid.setText("password:");reject(tuned);
        check(str(parent,"negative_prompt","").equals("  blur, text  "));
        form.seed.setText("-1");reject(form);
        form.seed.setText("2147483648");reject(form);
        form.seed.setText("");form.prompt.setText(" ");reject(form);
        check(original.getRGB(16,15)==0xff123456 && str(draft,"prompt","").equals("Island at dusk"));
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(NativeRefineTest::test);
        System.out.println("Image refinement draft, source sizing, slider, repeat pass, renderer and seed checks passed.");
    }
}
