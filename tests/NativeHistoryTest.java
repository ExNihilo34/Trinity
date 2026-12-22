package trinity;

import java.awt.*;
import javax.swing.*;
import com.google.gson.JsonObject;
import static trinity.Util.*;

public final class NativeHistoryTest {
    private static void check(boolean ok){if(!ok)throw new AssertionError();}
    private static Component find(Container p,String name){
        for(Component child:p.getComponents()){
            if(child instanceof JComponent && name.equals(child.getAccessibleContext().getAccessibleName()))return child;
            if(child instanceof Container){
                Component match=find((Container)child,name);
                if(match!=null)return match;
            }
        }
        return null;
    }
    public static void main(String[] args)throws Exception{
        SwingUtilities.invokeAndWait(()->{
            try(NativeClient client=new NativeClient("http://127.0.0.1:12345/")){
                NativeStudio studio=new NativeStudio(client);
                JsonObject job=obj("mode","image-to-image","renderer","local","prompt","Moonlit forest","seed",0);
                check(studio.root.getInputMap(JComponent.WHEN_IN_FOCUSED_WINDOW).get(KeyStroke.getKeyStroke("control H"))!=null);
                check(studio.reuseDraft(job));
                JTextField seed=(JTextField)find(studio.root,"Optional seed");
                JTextArea prompt=(JTextArea)find(studio.root,"Describe a scene, lighting and style…");
                check("0".equals(seed.getText()) && "Moonlit forest".equals(prompt.getText()) && !studio.busy());
                job.addProperty("renderer","grade");
                check(!studio.reuseDraft(job));
                job.addProperty("renderer","java");job.addProperty("prompt","password=");
                check(!studio.reuseDraft(job));
                job.addProperty("prompt","A new image");job.addProperty("seed",-1);
                check(!studio.reuseDraft(job) && prompt.getText().equals("Moonlit forest"));
                job.addProperty("seed",Integer.MAX_VALUE);
                ((JButton)find(studio.root,"Video to video")).doClick(0);
                check(!studio.reuseDraft(job));
                ((JButton)find(studio.root,"Text to image")).doClick(0);
                check("0".equals(seed.getText()) && prompt.getText().equals("Moonlit forest"));
                seed.setText("");prompt.setText("");
                check(studio.reuseDraft(job) && "2147483647".equals(seed.getText()) && !studio.busy());
                studio.close();
            }
        });
        System.out.println("Recent prompt and seed reuse, limits, hidden inputs and draft isolation passed.");
    }
}
