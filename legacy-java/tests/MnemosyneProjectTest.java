package trinity;

import com.google.gson.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.MemoryCacheImageInputStream;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import static java.nio.charset.StandardCharsets.*;

/** Tests the v1 project.js contract. --fixture emits a synthetic project for testing fromProject directly. */
public final class MnemosyneProjectTest {
    private static void check(boolean ok) { if (!ok) throw new AssertionError(); }
    private static byte[] png(int w, int pixel) throws IOException {
        BufferedImage image = new BufferedImage(w, 2, BufferedImage.TYPE_INT_ARGB);
        image.setRGB(0, 0, pixel);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (MemoryCacheImageOutputStream stream = new MemoryCacheImageOutputStream(data)) {
            check(ImageIO.write(image, "png", stream));
        }
        return data.toByteArray();
    }
    private static byte[] metadata(byte[] image) throws IOException {
        byte[] text = "tEXtprompt\0synthetic studio note".getBytes(US_ASCII);
        CRC32 crc = new CRC32();
        crc.update(text);
        ByteArrayOutputStream data = new ByteArrayOutputStream();
        try (DataOutputStream stream = new DataOutputStream(data)) {
            stream.write(image, 0, 33);
            stream.writeInt(text.length-4);
            stream.write(text);
            stream.writeInt((int)crc.getValue());
            stream.write(image, 33, image.length-33);
        }
        return data.toByteArray();
    }
    private static void verify(byte[] project, int count) throws IOException {
        String json = new String(project, UTF_8);
        check(json.startsWith("{\"format\":\"mnemosyne-project\",\"version\":1,"));
        check(!json.contains("source-name") && !json.contains("file-name"));
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        check(root.size()==6 && root.get("width").getAsInt()==3 && root.get("height").getAsInt()==2);
        JsonArray layers = root.getAsJsonArray("layers");
        check(layers.size()==count && root.get("active").getAsInt()==count-1);
        for (int i=0; i<count; i++) {
            JsonObject layer = layers.get(i).getAsJsonObject();
            boolean top = i==count-1;
            check(layer.size()==6 && layer.get("visible").getAsBoolean()==top);
            check(layer.get("name").getAsString().equals(top ? "Trinity result" : "Original"));
            check(layer.get("text").isJsonNull() && layer.get("opacity").getAsDouble()==1);
            check(layer.get("blend_mode").getAsString().equals("normal"));
            String url = layer.get("png").getAsString();
            check(url.startsWith("data:image/png;base64,"));
            byte[] pixels = Base64.getDecoder().decode(url.substring(url.indexOf(',')+1));
            check(!new String(pixels,ISO_8859_1).contains("synthetic studio note"));
            ImageReader reader = ImageIO.getImageReadersByFormatName("PNG").next();
            try (MemoryCacheImageInputStream stream = new MemoryCacheImageInputStream(new ByteArrayInputStream(pixels))) {
                reader.setInput(stream);
                BufferedImage picture = reader.read(0);
                check(picture.getRGB(0,0)==(top ? 0x80ef1000 : 0xff09cbf9));
                check(picture.getRGB(2,1)==0);
            } finally { reader.dispose(); }
        }
    }
    private static void rejects(Path image, Path other) {
        try { MnemosyneProject.export(image, other); throw new AssertionError("Invalid project accepted."); }
        catch (IOException expected) { }
    }
    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("oracle-mnem-test-");
        Path source = dir.resolve("source-name.png"), result = dir.resolve("file-name.png");
        try {
            Files.write(source, metadata(png(3, 0xff09cbf9)));
            Files.write(result, metadata(png(3, 0x80ef1000)));
            verify(MnemosyneProject.export(result, null), 1);
            byte[] project = MnemosyneProject.export(result, source);
            verify(project, 2);
            Files.write(source, png(4, 0));
            rejects(result, source);
            byte[] damaged = png(3, 0);
            damaged[20] ^= 1;
            Files.write(source, damaged);
            rejects(result, source);
            Files.write(source, Arrays.copyOf(damaged, 23));
            rejects(source, null);
            try (RandomAccessFile oversized = new RandomAccessFile(source.toFile(), "rw")) {
                oversized.setLength((16L << 20) + 1);
            }
            rejects(source, null);
            rejects(result, source);
            if (args.length==1 && args[0].equals("--fixture")) System.out.write(project);
            else System.out.println("Mnemosyne v1 project schema, layer pixels, privacy and size checks passed.");
        } finally {
            Files.deleteIfExists(source);
            Files.deleteIfExists(result);
            Files.deleteIfExists(dir);
        }
    }
}
