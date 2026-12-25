package trinity;

import java.awt.image.BufferedImage;
import java.nio.file.*;
import java.util.List;
import javax.imageio.ImageIO;

/** Optional external check with a fixed public subject, no user prompt, GUI, or generation. */
public final class WebLiveCheck {
    public static void main(String[] args) throws Exception {
        List<WebReferences.Reference> results=WebReferences.search("lighthouse");
        if(results.isEmpty())throw new AssertionError("No public lighthouse references available.");
        System.out.println("Public references found: "+results.size());
        Exception error=null;
        for(int i=0;i<Math.min(results.size(),3);i++) {
            WebReferences.Reference item=results.get(i);
            try {
                BufferedImage image=WebReferences.preview(item);
                Path png=WebReferences.save(image);
                try {
                    BufferedImage local=ImageIO.read(png.toFile());
                    if(local.getWidth()!=image.getWidth() || local.getHeight()!=image.getHeight())throw new AssertionError("Dimensions changed");
                    System.out.println("Validated "+local.getWidth()+" x "+local.getHeight()+" PNG import from "+item.preview.getHost()+".");
                    return;
                } finally {Files.deleteIfExists(png);}
            } catch(Exception failed){error=failed;}
        }
        throw new AssertionError("Could not import a public lighthouse image.",error);
    }
}
