package trinity;

import java.awt.image.BufferedImage;
import java.util.Arrays;
import static trinity.Util.*;
import static trinity.MnemosyneTone.*;

/** Reference checksums over all 256 outputs from the original v1.1.0 tone.js pure functions. */
public final class MnemosyneToneTest {
    private static void expect(int[] table,int hash){
        if(table.length!=256 || Arrays.hashCode(table)!=hash) throw new AssertionError("Lookup table mismatch.");
    }
    public static void main(String[] args){
        expect(preset("linear"),58515585);
        expect(preset("contrast"),-146119872);
        expect(preset("fade"),-2136854671);
        expect(preset("lift"),707344414);
        expect(preset("darken"),-590313244);
        expect(curveLut(new int[][]{{0,0},{100,200},{101,200},{255,200}}),-1967328062);
        expect(curveLut(new int[][]{{255,255},{65,30},{21,101},{21,219},{81,201}}),607276430);
        expect(levelsLut(0,255,1,0,255),58515585);
        expect(levelsLut(50,200,1,0,255),1351968032);
        expect(levelsLut(0,255,2,0,255),1216009879);
        expect(levelsLut(18,226,.85,0,255),-375328511);
        expect(levelsLut(0,255,1,40,220),-295879139);
        BufferedImage test=new BufferedImage(1,1,BufferedImage.TYPE_INT_RGB);
        test.setRGB(0,0,0xff327dc8);
        MnemosyneTone settings=new MnemosyneTone(obj("black",50,"white",200,"curve","lift"));
        if(!settings.active() || settings.apply(test).getRGB(0,0)!=0xff00a0ff) throw new AssertionError("Composed lookups");
        System.out.println("Mnemosyne levels and curves passed all 12 reference tables and RGB composition.");
    }
}
