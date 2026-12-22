package trinity;

import java.awt.image.BufferedImage;
import java.util.Random;

/**
 * Port of Mnemosyne 1.1.0, src/renderer/filters.js (MIT).
 * Studio renders opaque RGB frames, so alpha premultiplication cancels out.
 * Each preset is applied at its full settings before blending with the original.
 */
final class MnemosyneFilters {
    private MnemosyneFilters() {}

    static void apply(BufferedImage frame, String filter, int amount, int seed) {
        if (amount <= 0 || filter == null || "none".equals(filter)) return;
        if (frame.getType() != BufferedImage.TYPE_INT_RGB)
            throw new IllegalArgumentException("Filters need an opaque RGB frame.");
        int w = frame.getWidth(), h = frame.getHeight();
        // Use raster coordinates so cropped subimages retain their original stride.
        int[] src = (int[])frame.getRaster().getDataElements(0, 0, w, h, null);
        int[] dst = new int[src.length];
        switch (filter) {
            case "sharpen":
            case "blur":
            case "motion":
                smooth(src, dst, w, h, filter);
                break;
            case "grain":
                // Same distribution as monochrome addNoise(10), reset for each video frame.
                Random random = new Random(seed);
                for (int i = 0; i < src.length; i++) {
                    double noise = (random.nextDouble() * 2 - 1) * 25.5;
                    for (int shift = 0; shift <= 16; shift += 8)
                        dst[i] |= channel((src[i] >>> shift & 255) + noise) << shift;
                }
                break;
            case "pixelate":
                mosaic(src, dst, w, h, 8);
                break;
            case "edges":
            case "emboss":
                convolve(src, dst, w, h, "emboss".equals(filter));
                break;
            case "posterize":
                int[] shades = new int[256];
                for (int i = 0; i < 256; i++) shades[i] = channel(Math.round(i / 255.0 * 4) * (255.0 / 4));
                for (int i = 0; i < src.length; i++)
                    dst[i] = shades[src[i] >>> 16 & 255] << 16 | shades[src[i] >>> 8 & 255] << 8 | shades[src[i] & 255];
                break;
            case "threshold":
                for (int i = 0; i < src.length; i++) dst[i] = luma(src[i]) >= 128 ? 0xffffff : 0;
                break;
            default:
                throw new IllegalArgumentException("Unknown Mnemosyne filter.");
        }
        if (amount < 100) {
            for (int i = 0; i < src.length; i++) {
                int mixed = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int a = src[i] >>> shift & 255, b = dst[i] >>> shift & 255;
                    mixed |= channel((a * (100 - amount) + b * amount) / 100.0) << shift;
                }
                dst[i] = mixed;
            }
        }
        frame.getRaster().setDataElements(0, 0, w, h, dst);
    }

    // Uint8ClampedArray rounds ties to the nearest even integer.
    private static int channel(double value) {
        return value <= 0 ? 0 : value >= 255 ? 255 : (int)Math.rint(value);
    }

    private static double luma(int rgb) {
        return .299 * (rgb >>> 16 & 255) + .587 * (rgb >>> 8 & 255) + .114 * (rgb & 255);
    }

    private static void smooth(int[] src, int[] dst, int w, int h, String filter) {
        boolean sharpen = "sharpen".equals(filter), motion = "motion".equals(filter);
        // boxSizes(1) yields [0,0,1], boxSizes(3) yields [2,2,3].
        int[] radii = sharpen ? new int[]{1} : new int[]{2, 2, 3};
        // One channel at a time keeps scratch memory down on large frames.
        float[] a = new float[src.length], b = new float[src.length];
        for (int shift = 0; shift <= 16; shift += 8) {
            for (int i = 0; i < src.length; i++) a[i] = src[i] >>> shift & 255;
            if (motion) {
                // Horizontal motionBlur(0,10) rounds sample offsets -4.5..4.5 to -4..5.
                boxPass(a, b, w, h, 4, 5, true);
            } else {
                for (int radius : radii) {
                    boxPass(a, b, w, h, radius, radius, true);
                    boxPass(b, a, w, h, radius, radius, false);
                }
            }
            for (int i = 0; i < src.length; i++) {
                int value = channel(motion ? b[i] : a[i]);
                // Unsharp mask at 100% with threshold zero uses the rounded blurred pixel.
                if (sharpen) value = channel(2 * (src[i] >>> shift & 255) - value);
                dst[i] |= value << shift;
            }
        }
    }

    private static void boxPass(float[] src, float[] dst, int w, int h, int before, int after, boolean horizontal) {
        int length = horizontal ? w : h, lines = horizontal ? h : w;
        int step = horizontal ? 1 : w, divisor = before + after + 1;
        for (int line = 0; line < lines; line++) {
            int base = horizontal ? line * w : line;
            double sum = 0;
            for (int k = -before; k <= after; k++)
                sum += src[base + Math.max(0, Math.min(length - 1, k)) * step];
            for (int i = 0; i < length; i++) {
                dst[base + i * step] = (float)(sum / divisor);
                int next = base + Math.min(length - 1, i + after + 1) * step;
                int prev = base + Math.max(0, i - before) * step;
                sum += (double)src[next] - src[prev];
            }
        }
    }

    private static void mosaic(int[] src, int[] dst, int w, int h, int size) {
        for (int top = 0; top < h; top += size) {
            int bottom = Math.min(h, top + size);
            for (int left = 0; left < w; left += size) {
                int right = Math.min(w, left + size);
                int r = 0, g = 0, b = 0;
                for (int y = top; y < bottom; y++) {
                    for (int x = left; x < right; x++) {
                        int pixel = src[y * w + x];
                        r += pixel >>> 16 & 255;
                        g += pixel >>> 8 & 255;
                        b += pixel & 255;
                    }
                }
                double count = (right - left) * (bottom - top);
                int color = channel(r / count) << 16 | channel(g / count) << 8 | channel(b / count);
                for (int y = top; y < bottom; y++)
                    java.util.Arrays.fill(dst, y * w + left, y * w + right, color);
            }
        }
    }

    private static void convolve(int[] src, int[] dst, int w, int h, boolean emboss) {
        for (int y = 0; y < h; y++) {
            int top = Math.max(0, y - 1) * w, middle = y * w, bottom = Math.min(h - 1, y + 1) * w;
            for (int x = 0; x < w; x++) {
                int left = Math.max(0, x - 1), right = Math.min(w - 1, x + 1);
                int color = 0;
                for (int shift = 0; shift <= 16; shift += 8) {
                    int a = src[top + left] >>> shift & 255, b = src[top + x] >>> shift & 255;
                    int d = src[middle + left] >>> shift & 255, f = src[middle + right] >>> shift & 255;
                    int j = src[bottom + x] >>> shift & 255, k = src[bottom + right] >>> shift & 255;
                    if (emboss) {
                        color |= channel(128 - a - b - d + f + j + k) << shift;
                    } else {
                        int c = src[top + right] >>> shift & 255, g = src[bottom + left] >>> shift & 255;
                        int gx = -a - 2*d - g + c + 2*f + k, gy = -a - 2*b - c + g + 2*j + k;
                        color |= channel(255 - Math.sqrt(gx*gx + gy*gy)) << shift;
                    }
                }
                dst[middle + x] = emboss ? channel(luma(color)) * 0x10101 : color;
            }
        }
    }
}
