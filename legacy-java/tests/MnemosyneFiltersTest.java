package trinity;

import java.awt.image.BufferedImage;
import java.util.Arrays;

/** Compare the RGB port to Mnemosyne 1.1.0's renderer/filters.js on generated frames. */
public final class MnemosyneFiltersTest {
    private static final String[] FILTERS = {
        "sharpen", "blur", "motion", "grain", "pixelate", "edges", "emboss", "posterize", "threshold"
    };

    private static void verify(boolean ok, String label) {
        if (!ok) throw new AssertionError(label);
    }

    private static BufferedImage sample(int w, int h) {
        BufferedImage image = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) {
            int r = (x * 11 + y * 19 + 3) & 255;
            int g = (x * 7 + y * 5 + 67) & 255;
            int b = (x * 5 + y * 3 + x * y * 29 + 149) & 255;
            image.setRGB(x, y, r << 16 | g << 8 | b);
        }
        return image;
    }

    private static int[] pixels(BufferedImage image) {
        return image.getRGB(0, 0, image.getWidth(), image.getHeight(), null, 0, image.getWidth());
    }

    private static int[] render(int w, int h, String name, int amount, int seed) {
        BufferedImage frame = sample(w, h);
        MnemosyneFilters.apply(frame, name, amount, seed);
        return pixels(frame);
    }

    private static void fixture(int w, int h, int... hashes) {
        int[] original = pixels(sample(w, h));
        verify(Arrays.equals(original, render(w, h, "none", 100, 1234)), "none");
        for (int i = 0; i < FILTERS.length; i++) {
            String name = FILTERS[i], label = name + " " + w + "x" + h;
            int[] full = render(w, h, name, 100, 1234);
            verify(Arrays.hashCode(full) == hashes[i], label + " differs from Mnemosyne");
            verify(Arrays.equals(original, render(w, h, name, 0, 1234)), label + " zero");
            int[] half = render(w, h, name, 50, 1234);
            for (int p = 0; p < half.length; p++) {
                for (int shift = 0; shift <= 16; shift += 8) {
                    int a = original[p] >>> shift & 255, b = full[p] >>> shift & 255;
                    if ((half[p] >>> shift & 255) != Math.rint((a + b) * .5))
                        throw new AssertionError(label + " blend pixel " + p);
                }
            }
        }
    }

    public static void main(String[] args) {
        // Hashes of opaque ARGB pixels from the original JS, in FILTERS order.
        // unsharpMask(), gaussianBlur(3), motionBlur(), addNoise(10,true) with
        // Java Random(1234) replacing Math.random, pixelate(8), findEdges(),
        // emboss(), posterize(5), threshold(). Single rows/columns test edge clamps.
        fixture(13, 9, -1337463407, 2015106866, -431156401, 1129723501, 1030737768,
                285467693, -1910357147, 1377713540, -1647093919);
        fixture(1, 1, -16563276, -16563276, -16563276, -16102725, -16563276,
                30, -8355681, -16760673, -16777185);
        fixture(1, 6, 1937258892, -185868442, 1756712490, -482897345, 1532483009,
                208187745, -247456383, -1594723551, -723109055);
        fixture(7, 1, -891449085, 1972355971, 765601601, -2002928122, 510744579,
                -882730690, -711705249, -1799301857, -958321441);
        fixture(31, 23, -1245312499, 348981932, -1060220920, -1886925666, -283471338,
                -803649851, -68948294, -1116326192, -946448038);
        int[] grain = render(13, 9, "grain", 100, 1234);
        verify(Arrays.equals(grain, render(13, 9, "grain", 100, 1234)), "stable video grain");
        verify(!Arrays.equals(grain, render(13, 9, "grain", 100, 1235)), "new grain seed");
        BufferedImage parent = sample(5, 5);
        int corner = parent.getRGB(0, 0);
        MnemosyneFilters.apply(parent.getSubimage(1, 1, 3, 3), "threshold", 100, 0);
        verify(corner == parent.getRGB(0, 0) && parent.getRGB(1, 1) == 0xff000000, "cropped view");
        System.out.println("MnemosyneFilters tests passed (45 matching JavaScript fixtures).");
    }
}
