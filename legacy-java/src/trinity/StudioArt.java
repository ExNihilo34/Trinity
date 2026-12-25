package trinity;

import com.google.gson.JsonObject;
import java.awt.*;
import java.awt.geom.*;
import java.awt.image.*;
import java.util.Locale;
import java.util.Random;
import static java.lang.Math.*;
import static trinity.Util.*;

/**
 * Local procedural illustration and photo processing. The description chooses
 * from a small vocabulary of scenes and effects. There is no diffusion model,
 * external rendering service, disk cache, or retained reference to a photo.
 */
final class StudioArt {
    final int width, height, seed, detail;
    final String mode, words, exclude;
    final double contrast, strength, t, phase;
    final boolean video, generated;

    static BufferedImage draw(JsonObject spec, BufferedImage source, int index) {
        StudioArt art = new StudioArt(spec, index);
        if (!art.generated && source == null) throw new IllegalArgumentException("Choose a source image or video.");
        BufferedImage frame;
        if (art.generated) {
            frame = new StudioArtScene(art).render();
            art.finish(frame);
        } else {
            frame = art.compose(source);
            if (!art.has("original", "unchanged", "natural colors", "no filter", "no filters"))
                StudioArtPhoto.apply(art, frame);
        }
        art.weather(frame);
        return frame;
    }

    static String normalize(String text) {
        return " " + text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim() + " ";
    }
    boolean has(String... choices) {return matches(words,exclude,choices);}
    static boolean matches(String words,String exclude,String... choices) {
        for (String choice : choices) {
            String needle = " " + choice + " ";
            if (words.contains(needle) && !exclude.contains(needle)
                    && !words.contains(" no" + needle) && !words.contains(" without" + needle)) return true;
        }
        return false;
    }
    private static double bounded(JsonObject spec, String name, double fallback, double lo, double hi) {
        if (!spec.has(name) || !spec.get(name).isJsonPrimitive() || !spec.getAsJsonPrimitive(name).isNumber()) return fallback;
        double v = spec.get(name).getAsDouble();
        return Double.isFinite(v) ? min(hi, max(lo, v)) : fallback;
    }
    private StudioArt(JsonObject spec, int index) {
        mode = str(spec, "mode", "text-to-image");
        generated = mode.equals("text-to-image");
        video = mode.endsWith("-video");
        words = normalize(str(spec, "style", "") + " " + str(spec, "prompt", ""));
        exclude = normalize(str(spec, "negative_prompt", ""));
        width = num(spec, "width", 768);
        height = num(spec, "height", 512);
        int limit = video ? StudioSpec.MOTION_EDGE : StudioSpec.JAVA_EDGE;
        if (width < 1 || height < 1 || width > limit || height > limit ||
                video && (long)width * height > StudioSpec.MOTION_PIXELS)
            throw new IllegalArgumentException("Invalid Java render dimensions.");
        seed = num(spec, "seed", 0);
        detail = (int) bounded(spec, "steps", 24, 1, 100);
        contrast = bounded(spec, "cfg", 7, 0, 30);
        strength = bounded(spec, "strength", 1, 0, 1);
        index += num(spec,"startFrame",0);
        int count = max(2, num(spec,"totalFrames",num(spec, "frames", 48)));
        double u = video ? min(1, max(0, index / (count - 1.0))) : 0;
        // Ease the camera into and out of the shot without stopping particles.
        phase = u * u * (3 - 2 * u);
        t = video ? max(0, index) / bounded(spec, "fps", 12, 1, 120) : 0;
    }
    static int[] pixels(BufferedImage frame) {
        return ((DataBufferInt)frame.getRaster().getDataBuffer()).getData();
    }
    static int clamp(int n) { return n < 0 ? 0 : min(255, n); }
    static int rgb(int r, int g, int b) { return clamp(r) << 16 | clamp(g) << 8 | clamp(b); }
    static int mix(int c, int d, double amount) {
        int a = (int)(256 * min(1, max(0, amount))), b = 256 - a;
        return ((((c & 0xff00ff) * b + (d & 0xff00ff) * a) >>> 8) & 0xff00ff)
             | ((((c & 0x00ff00) * b + (d & 0x00ff00) * a) >>> 8) & 0x00ff00);
    }
    static Color alpha(int color, int opacity) { return new Color((color & 0xffffff) | (clamp(opacity) << 24), true); }
    static int hash(int n) {
        n ^= n >>> 16;
        n *= 0x7feb352d;
        n ^= n >>> 15;
        n *= 0x846ca68b;
        return n ^ (n >>> 16);
    }
    static void quality(Graphics2D g) {
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
        g.setRenderingHint(RenderingHints.KEY_RENDERING, RenderingHints.VALUE_RENDER_QUALITY);
    }

    /** Fit to cover. An animated pan always reserves enough overscan for the full path. */
    private BufferedImage compose(BufferedImage source) {
        int sw = source.getWidth(), sh = source.getHeight();
        boolean left = has("left", "west"), right = has("right", "east");
        boolean up = has("up", "upwards","rise","rising"), down = has("down", "downwards", "descend");
        boolean pan = has("pan", "panning", "slide", "track", "dolly", "drift");
        boolean pull = has("zoom out", "pull back", "pull out", "widen");
        boolean move = video && (mode.equals("image-to-video") || pan || pull || has("zoom", "push in"))
                && !has("still", "static", "fixed", "locked", "stationary", "no motion");
        double zoom = 1, shiftX = 0, shiftY = 0;
        if (move) {
            double amount = has("subtle", "slight", "gentle", "slow") ? .065 : has("fast", "dramatic") ? .24 : .135;
            boolean onlyPan = pan && !has("zoom", "push", "pull");
            zoom = 1 + (pan ? amount : .018) + (onlyPan ? 0 : amount * (pull ? 1 - phase : phase));
            int dx = left ? -1 : right ? 1 : (up || down) ? 0 : (seed & 1) == 0 ? 1 : -1;
            int dy = up ? -1 : down ? 1 : 0;
            shiftX = -dx * (phase - .5) * (pan ? .96 : .46);
            shiftY = -dy * (phase - .5) * (pan ? .96 : .46);
        }
        double scale = max(width / (double)sw, height / (double)sh) * zoom;
        double extraX = sw * scale - width, extraY = sh * scale - height;
        double x = -.5 * extraX + shiftX * min(extraX, width * .40);
        double y = -.5 * extraY + shiftY * min(extraY, height * .40);
        BufferedImage frame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = frame.createGraphics();
        try {
            if (source.getColorModel().hasAlpha()) {
                g.setColor(new Color(0xf3f2ef));
                g.fillRect(0, 0, width, height);
            }
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, video
                    ? RenderingHints.VALUE_INTERPOLATION_BILINEAR : RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            // Halve large photos before bicubic resampling to avoid fine line aliasing.
            BufferedImage input = source;
            while (!video && sw * scale < input.getWidth() * .45
                    && input.getHeight() > 1) {
                BufferedImage reduced = new BufferedImage(max(1, input.getWidth() / 2), input.getHeight() / 2,
                        input.getColorModel().hasAlpha() ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
                Graphics2D pass = reduced.createGraphics();
                try {
                    pass.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    pass.drawImage(input, 0, 0, reduced.getWidth(), reduced.getHeight(), null);
                } finally { pass.dispose(); }
                input = reduced;
            }
            g.drawImage(input, new AffineTransform(sw * scale / input.getWidth(), 0, 0,
                    sh * scale / input.getHeight(), x, y), null);
        } finally { g.dispose(); }
        return frame;
    }

    /** Small-scale paper grain, print contrast and subtle edge falloff. */
    private void finish(BufferedImage frame) {
        int[] data = pixels(frame);
        double k = min(1.22, .92 + .0115 * contrast);
        for (int y = 0, i = 0; y < height; y++) {
            double v = 2 * (y + .5) / height - 1;
            for (int x = 0; x < width; x++, i++) {
                double u = 2 * (x + .5) / width - 1;
                double d = .5 * (u * u + v * v);
                int tone = hash(i + seed);
                double grain = ((tone & 255) + ((tone >>> 8) & 255) - 255) * .025;
                double scale = k * (1 - .21 * d * d);
                double add = 83 * (1 - k) + grain;
                int p = data[i];
                data[i] = rgb((int)((p >> 16 & 255) * scale + add), (int)((p >> 8 & 255) * scale + add),
                        (int)((p & 255) * scale + add));
            }
        }
    }

    private static double wrap(double v) { return v - floor(v); }
    private void weather(BufferedImage frame) {
        boolean snow = has("snow", "snowfall", "snowing", "snowflakes", "blizzard");
        boolean rain = has("rain", "rainy", "raining", "storm", "downpour", "drizzle");
        boolean glow = has("firefly", "fireflies", "embers", "sparks", "gold dust");
        boolean sparkle = has("sparkle", "sparkles", "sparkling", "glitter", "twinkle", "twinkling", "stardust");
        if (!generated && has("stars", "starry")) sparkle = true;
        if (!(snow || rain || glow || sparkle)) return;
        Graphics2D g = frame.createGraphics();
        quality(g);
        double scale = sqrt((double)width * height) / 720;
        int count = (int)((rain ? 450 : snow ? 220 : 70) * (.75 + min(60, detail) / 85.));
        int shade = glow ? 0xffc053 : sparkle ? 0xfff5d5 : 0xe6f6ff;
        Random random = new Random(seed ^ 0x7f62bc8aL);
        try {
            for (int i = 0; i < count; i++) {
                double z = random.nextDouble(), size = .6 + 2.1 * z * z, angle = random.nextDouble() * 2 * PI;
                double u = random.nextDouble(), v = random.nextDouble(), speed = .5 + z;
                double pulse = .5 + .5 * sin(angle + t * speed * 2.7);
                if (rain) { u -= t * .17 * speed; v += t * 1.06 * speed; }
                else if (snow) { v += .085 * t * speed; u += .028 * t + .024 * sin(angle + t * speed * 1.5); }
                else if (glow) { u += .027 * sin(angle + t); v -= t * .052 * speed; }
                else { u -= .026 * phase; v -= .018 * t * speed; }
                double x = (width + 40) * wrap(u) - 20, y = (height + 40) * wrap(v) - 20;
                double opacity = (generated ? 1 : strength) * (.38 + .62 * z);
                if (rain) {
                    double d = size * scale;
                    g.setColor(alpha(shade, (int)(112 * opacity)));
                    g.setStroke(new BasicStroke((float)max(.5, d * .5)));
                    g.draw(new Line2D.Double(x, y, x - 2.4 * d, y + 15 * d));
                    continue;
                }
                double r = max(.45, size * scale * (snow ? 1 : .22 + 1.25 * pulse));
                if (!snow) {
                    opacity *= .18 + .82 * pulse;
                    for (int j = 4; j > 0; j--) {
                        double h = r * j * 2.0;
                        g.setColor(alpha(shade, (int)(opacity * (5 - j) * 7)));
                        g.fill(new Ellipse2D.Double(x - h, y - h, h * 2, h * 2));
                    }
                }
                g.setColor(alpha(snow ? shade : 0xfffdec, (int)(opacity * 253)));
                g.fill(new Ellipse2D.Double(x - r, y - r, r * 2, r * 2));
                if (sparkle && pulse > .6) {
                    double d = 8 * r * (pulse - .6);
                    g.setStroke(new BasicStroke((float)max(.55, r * .6)));
                    g.draw(new Line2D.Double(x - d, y, x + d, y));
                    g.draw(new Line2D.Double(x, y - d * 1.4, x, y + d * 1.4));
                }
            }
        } finally { g.dispose(); }
    }
}
