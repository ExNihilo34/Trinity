package trinity;

import java.awt.*;
import java.awt.image.BufferedImage;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.*;
import javax.imageio.ImageIO;
import javax.swing.*;
import static trinity.ModelLibraryTest.*;
import static trinity.ModelLibrary.*;

/** Exercise only the Swing components and an isolated directory of tiny fixtures. */
public final class ModelLibraryWindowTest {
    private static void layout(Component component) {
        if (component instanceof Container) {
            component.doLayout();
            for (Component child : ((Container)component).getComponents()) layout(child);
        }
    }
    private static void inspect(Component component, StringBuilder contents) {
        if (!component.isVisible()) return;
        if (component instanceof JLabel) contents.append(((JLabel)component).getText()).append('\n');
        if (component instanceof JButton) {
            JButton b = (JButton)component;
            if (b.getText() != null && !b.getText().isEmpty()) {
                contents.append(b.isEnabled() ? "+" : "-").append(b.getText()).append('\n');
                check(b.getWidth() >= b.getFontMetrics(b.getFont()).stringWidth(b.getText()));
            }
        }
        if (component instanceof Container)
            for (Component child : ((Container)component).getComponents()) inspect(child, contents);
    }
    private static BufferedImage paint(JPanel content, int width, int height, String... needles) {
        content.setSize(width, height);
        layout(content);
        StringBuilder contents = new StringBuilder();
        inspect(content, contents);
        for (String text : needles)
            if (contents.indexOf(text) < 0) throw new AssertionError("Missing control " + text + "\n" + contents);
        BufferedImage image = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        content.printAll(g);
        g.dispose();
        return image;
    }
    private static void test(Path base, boolean preview) throws Exception {
        Path folder = base.resolve("models");
        Inventory empty = new Inventory(folder);
        check(!empty.folderExists && !empty.engine && empty.selected == ENTRIES.get(0));
        Files.createDirectory(folder);
        Path engine = Files.createDirectory(base.resolve("engine"));
        for (String name : new String[]{"sd-cli.exe", "ggml-vulkan.dll", "stable-diffusion.dll"})
            Files.write(engine.resolve(name), ABC);
        Entry other = ENTRIES.get(1), wrong = ENTRIES.get(2);
        Files.write(folder.resolve(CHOICE), other.file.getBytes(StandardCharsets.US_ASCII));
        Files.write(new ModelLibraryTransfer.Parts(folder, other).saved, ABC);
        Files.write(folder.resolve(wrong.file), ABC);
        Inventory mixed = new Inventory(folder);
        check(mixed.selected == other && mixed.engine && mixed.folderExists);
        check(mixed.items.get(1).partial.offset == 3);
        check(mixed.items.get(2).issue != null);
        CountDownLatch callback = new CountDownLatch(1);
        ModelLibraryWindow[] ui = new ModelLibraryWindow[1];
        BufferedImage[] sample = new BufferedImage[1];
        SwingUtilities.invokeAndWait(() -> {
            NativeTheme.dialogs();
            ui[0] = new ModelLibraryWindow(folder, () -> {
                check(SwingUtilities.isEventDispatchThread());
                callback.countDown();
            });
            ui[0].draw(empty);
            paint(ui[0].content, 680, 400, "Engine missing", "Not installed", "-Folder", "+Refresh");
            ui[0].draw(mixed);
            sample[0] = paint(ui[0].content, 786, 616, "Selected   /   DreamShaper", "Engine files found",
                    "+Folder", "+Discard", "Wrong file size", "-Unavailable", "Source", "OpenRAIL-M", "Creator terms");
            String download = mixed.free >= mixed.items.get(0).partial.needed ? "+Download" : "-Low space";
            String resume = mixed.free >= mixed.items.get(1).partial.needed ? "+Resume" : "-Low space";
            paint(ui[0].content, 673, 420, download, resume);
            ui[0].scan(true);
            ui[0].scan(true);
        });
        check(callback.await(5, TimeUnit.SECONDS));
        SwingUtilities.invokeAndWait(() -> paint(ui[0].content, 786, 616, "Model list refreshed", "+Refresh"));
        if (preview) ImageIO.write(sample[0], "png", base.resolveSibling("model-library.png").toFile());
        check(Files.size(folder.resolve(wrong.file)) == 3 && new ModelLibraryTransfer.Parts(folder, other).offset == 3);
        Files.delete(new ModelLibraryTransfer.Parts(folder, other).saved);
        Files.delete(folder.resolve(wrong.file));
        Files.delete(folder.resolve(CHOICE));
        Files.delete(folder);
        for (String name : new String[]{"sd-cli.exe", "ggml-vulkan.dll", "stable-diffusion.dll"})
            Files.delete(engine.resolve(name));
        Files.delete(engine);
        Files.delete(base);
    }
    public static void main(String[] args) throws Exception {
        test(Files.createTempDirectory("trinity-library-"), args.length == 1 && "--preview".equals(args[0]));
        System.out.println("Model library scan, engine and model states, responsive refresh and compact layouts passed.");
    }
}
