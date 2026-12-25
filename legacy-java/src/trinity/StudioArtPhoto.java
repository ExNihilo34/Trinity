package trinity;

import java.awt.image.BufferedImage;
import static java.lang.Math.*;
import static trinity.StudioArt.*;

/** Color grades, soft highlight bloom, and a luma-edge drawing effect. All passes are O(pixels). */
final class StudioArtPhoto {
    private enum Grade { CINEMA, MONO, INK, NEON, SEPIA, VINTAGE, WARM, COOL, PASTEL, VIVID }

    private static Grade grade(StudioArt a) {
        if (a.has("sketch", "draw", "drawing", "pencil", "charcoal", "etching", "ink", "line art")) return Grade.INK;
        if (a.has("monochrome", "monochromatic", "grayscale", "greyscale", "noir", "mono", "black and white", "black white", "b w", "bw")) return Grade.MONO;
        if (a.has("neon", "synthwave", "cyberpunk", "vaporwave", "electric")) return Grade.NEON;
        if (a.has("sepia")) return Grade.SEPIA;
        if (a.has("vintage", "retro", "film", "aged", "faded", "analog", "nostalgia", "nostalgic")) return Grade.VINTAGE;
        if (a.has("pastel", "soft", "dream", "dreamy", "dreamlike", "watercolor", "muted")) return Grade.PASTEL;
        if (a.has("warm", "warmer", "golden", "gold", "sunset", "orange", "summer", "amber")) return Grade.WARM;
        if (a.has("cool", "cooler", "winter", "cold", "blue", "icy", "ice", "moonlit")) return Grade.COOL;
        if (a.has("vivid", "rich", "saturated", "saturation", "punchy", "vibrant", "colorful", "colourful")) return Grade.VIVID;
        if (a.mode.equals("image-to-video") && !a.has("cinematic", "cinema", "movie")) return null;
        return Grade.CINEMA;
    }

    static void apply(StudioArt a, BufferedImage frame) {
        Grade grade = grade(a);
        if (grade == null || a.strength <= 0) return;
        int[] raw = pixels(frame);
        int w = a.width, h = a.height;
        int[] light = new int[raw.length];
        for (int i = 0; i < raw.length; i++) {
            int p = raw[i];
            light[i] = (54 * (p >> 16 & 255) + 183 * (p >> 8 & 255) + 19 * (p & 255)) >> 8;
        }
        int[] nearby = null;
        boolean drawing = grade == Grade.INK;
        if (drawing || grade == Grade.NEON || grade == Grade.PASTEL) {
            int radius = max(2, (int)(min(w, h) * (drawing ? .012 : .018)));
            nearby = blur(light, w, h, radius);
        }
        // Lookup table for an S-curve around neutral gray. Keep detail in the shadows.
        int[] curve = new int[256], duo = new int[256];
        double amount = .04 + a.contrast * .029;
        double edgeAmount = 1.3 + min(70, a.detail) * .027;
        for (int i = 0; i < 256; i++) {
            double l = i / 255.;
            curve[i] = clamp((int)(i + 255 * amount * l * (1 - l) * (4 * l - 2) + .5));
            duo[i] = i < 82 ? mix(0x090622, 0x5832ae, i / 82.)
                    : i < 157 ? mix(0x5832ae, 0xf240a8, (i - 82) / 75.)
                    : i < 201 ? mix(0xf240a8, 0x35e7ff, (i - 157) / 44.)
                    : mix(0x35e7ff, 0xfffcfb, (i - 201) / 54.);
        }
        for (int i = 0; i < raw.length; i++) {
            int p = raw[i], l = light[i], m = curve[l];
            int r = (p >> 16 & 255) - l, g = (p >> 8 & 255) - l, b = (p & 255) - l;
            int color;
            switch (grade) {
                case MONO:
                    color = m * 0x10101;
                    break;
                case INK: {
                    int left = i % w == 0 ? i : i - 1, right = i % w == w - 1 ? i : i + 1;
                    int above = i < w ? 0 : -w, below = i >= raw.length - w ? 0 : w;
                    int gx = light[right + above] + 2 * light[right] + light[right + below]
                           - light[left + above] - 2 * light[left] - light[left + below];
                    int gy = light[left + below] + 2 * light[i + below] + light[right + below]
                           - light[left + above] - 2 * light[i + above] - light[right + above];
                    int edge = (int)(hypot(gx, gy) * edgeAmount / 5);
                    int shade = max(0, nearby[i] - l) * 3;
                    int graphite = clamp(250 - edge - shade - (255 - m) / 7 + ((hash(i ^ a.seed) & 15) - 7));
                    color = rgb(graphite + 3, graphite, graphite - 6);
                    break;
                }
                case VINTAGE: {
                    int grain = ((hash(i ^ a.seed) & 15) - 7);
                    int base = 18 + (m * 83) / 100 + grain;
                    color = rgb(base + r * 4 / 5 + m / 10, base + g * 4 / 5 + 7, base + b * 2 / 3 + 19 - m / 6);
                    break;
                }
                case SEPIA:
                    color = rgb(m * 92 / 100 + 25, m * 83 / 100 + 16, m * 73 / 100 + 7);
                    break;
                case NEON: {
                    int glow = max(0, nearby[i] - 116) / 3;
                    int q = duo[m];
                    color = rgb((q >> 16) + glow + r / 3, (q >> 8 & 255) + glow + g / 3, (q & 255) + glow + b / 3);
                    break;
                }
                case PASTEL: {
                    int base = 54 + (m * 67 + nearby[i] * 8) / 100;
                    color = rgb(base + r * 3 / 4 + 12, base + g * 3 / 4 + 2, base + b * 3 / 4 + 17 - m / 16);
                    break;
                }
                case WARM:
                    color = rgb(m + r + 10 + m / 12, m + g + 4, m + b - 8 - m / 13);
                    break;
                case COOL:
                    color = rgb(m + r - 8 - m / 13, m + g + 6, m + b + 15 + m / 16);
                    break;
                case VIVID:
                    color = rgb(m + r * 3 / 2, m + g * 3 / 2, m + b * 3 / 2);
                    break;
                default: {
                    int warm = m * 35 / 255;
                    color = rgb(m + r - 17 + warm, m + g + 10 - warm / 4, m + b + 19 - warm);
                }
            }
            raw[i] = mix(p, color, a.strength);
        }
    }

    /** Separable sliding window with clamped borders. */
    private static int[] blur(int[] luma, int w, int h, int radius) {
        int[] mid = new int[luma.length], out = new int[luma.length];
        int d = 2 * radius + 1;
        for (int y = 0; y < h; y++) {
            int base = y * w, sum = 0;
            for (int k = -radius; k <= radius; k++) sum += luma[base + max(0,min(w - 1,k))];
            for (int x = 0; x < w; x++) {
                mid[base + x] = sum / d;
                sum += luma[base + min(w - 1, x + radius + 1)] - luma[base + max(0, x - radius)];
            }
        }
        for (int x = 0; x < w; x++) {
            int sum = 0;
            for (int k = -radius; k <= radius; k++) sum += mid[max(0,min(h - 1,k)) * w + x];
            for (int y = 0; y < h; y++) {
                out[y * w + x] = sum / d;
                sum += mid[min(h - 1, y + radius + 1) * w + x] - mid[max(0, y - radius) * w + x];
            }
        }
        return out;
    }
}
