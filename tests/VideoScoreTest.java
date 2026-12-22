package trinity;

import java.io.RandomAccessFile;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** The original 48 kHz score, sampled around block, note, chord, overlap and fade boundaries. */
public final class VideoScoreTest {
    // Zero-based stereo sample number followed by signed left and right PCM values.
    private static final int[][] SAMPLES={
        {0,0,0}, {971,75,100}, {2047,-261,-329}, {2048,-293,-363}, {2049,-328,-398},
        {5759,-3637,-4637}, {5760,-3682,-4683}, {36033,3396,1950}, {72020,3335,3245},
        {108098,3,2633}, {143999,3253,-307}, {144000,3279,-309}, {144001,3307,-307},
        {175644,5283,1716}, {182399,48,1201}, {182400,170,1341}, {242345,1442,4051},
        {287999,-1892,-2322}, {288000,-1922,-2377}, {432000,-2207,-2413},
        {510557,-3253,-3434}, {575999,-2255,-212}, {576000,-2343,-283}, {576001,-2430,-355},
        {1766399,-1529,116}, {1766400,-1424,66}, {1766401,-1335,-1}, {2630400,-2710,-993},
        {2869440,47,-2052}, {2877032,1089,1169}, {2879999,0,0}
    };

    private static void verify(Path score) throws Exception {
        try(RandomAccessFile pcm=new RandomAccessFile(score.toFile(),"r")){
            if(pcm.length()!=60L*48000*4)throw new AssertionError("Unexpected stereo sample count");
            for(int[] sample:SAMPLES){
                pcm.seek(4L*sample[0]);
                for(int side=1;side<=2;side++){
                    int actual=Short.reverseBytes(pcm.readShort());
                    // Allow one rounding step on a different CPU or JVM.
                    if(Math.abs(actual-sample[side])>1)
                        throw new AssertionError("Score changed at sample "+sample[0]+", channel "+side);
                }
            }
        }
    }

    public static void main(String[] args) throws Exception {
        Path dir=Files.createTempDirectory("trinity-score-");
        Path score=dir.resolve("score.pcm"),shortClip=dir.resolve("partial.pcm");
        AtomicBoolean stop=new AtomicBoolean();
        try{
            VideoEffects.score(score,60,stop);
            try{
                VideoEffects.score(score,.01,stop);
                throw new AssertionError("Overwrote a score");
            }catch(FileAlreadyExistsException expected){ }
            verify(score);
            stop.set(true);
            try{
                VideoEffects.score(shortClip,.1,stop);
                throw new AssertionError("Ignored cancellation");
            }catch(Problem expected){
                if(expected.code!=409 || Files.exists(shortClip))throw new AssertionError("Cancelled output");
            }
            stop.set(false);
            double seconds=1001.0/30000;
            VideoEffects.score(shortClip,seconds,stop);
            if(Files.size(shortClip)!=4*Math.round(48000*seconds))throw new AssertionError("Partial block length");
            System.out.println("Stereo score, envelope boundaries, fractional duration and cancellation passed.");
        }finally{
            Files.deleteIfExists(score);
            Files.deleteIfExists(shortClip);
            Files.deleteIfExists(dir);
        }
    }
}
