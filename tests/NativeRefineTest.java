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
        check(form.amount.getMinimum()==1 && form.amount.getMaximum()==85 && form.amount.getValue()==25);
        check(form.percentage.getText().equals("25%"));
        JsonObject draft=form.request();
        check(str(draft,"mode","").equals("image-to-image") && str(draft,"renderer","").equals("local"));
        check(num(draft,"width",0)==512 && num(draft,"height",0)==320 && !draft.has("seed"));
        check(!draft.has("input_id") && !draft.has("checkpoint") && !draft.has("negative_prompt"));
        check(draft.get("strength").getAsDouble()==.25);
        check(num(draft,"steps",0)==20);
        form.sampling.setSelectedItem(Sampling.DETAIL);
        check(num(form.request(),"steps",0)==32 && form.request().get("strength").getAsDouble()==.25);
        form.sampling.setSelectedItem(Sampling.QUICK);
        check(num(form.request(),"steps",0)==10);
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
