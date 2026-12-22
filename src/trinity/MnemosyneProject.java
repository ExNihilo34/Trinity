package trinity;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.file.*;
import java.util.Base64;
import java.util.zip.CRC32;
import static java.nio.charset.StandardCharsets.US_ASCII;

/**
 * Java port of Mnemosyne 1.1.0 src/renderer/project.js (toProject) and
 * document.js (sizeProblem and layer order). MIT license.
 * Copyright (c) 2026 ExNihilo34 and Mnemosyne contributors.
 */
final class MnemosyneProject {
    private static final int MAX_PNG = 16 << 20;
    private static final long PNG_SIGNATURE = 0x89504e470d0a1a0aL;
    private MnemosyneProject() { }

    static byte[] export(Path result, Path original) throws IOException {
        Picture edited = new Picture(result);
        Picture source = original == null ? null : new Picture(original);
        if (source != null && (edited.width != source.width || edited.height != source.height))
            throw new IOException("The original and edited pictures must be the same size.");
        ByteArrayOutputStream json = new ByteArrayOutputStream();
        // Mnemosyne detects the exact prefix when saving. Layers run from bottom to top.
        json.write(("{\"format\":\"mnemosyne-project\",\"version\":1,\"width\":" + edited.width
                + ",\"height\":" + edited.height + ",\"active\":" + (source == null ? 0 : 1)
                + ",\"layers\":[").getBytes(US_ASCII));
        if (source != null) {
            source.layer(json, false);
            json.write(',');
        }
        edited.layer(json, true);
        json.write(']');
        json.write('}');
        return json.toByteArray();
    }

    /** Keep PNG pixel data and transparency without copying text, workflow, EXIF or path metadata. */
    private static final class Picture {
        final byte[] bytes;
        final int width, height;
        int kept;
        Picture(Path file) throws IOException {
            if (file == null || !Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw invalid();
            long size = Files.size(file);
            if (size > MAX_PNG) throw new IOException("Each project layer must be 16 MiB or smaller.");
            if (size < 57) throw invalid();
            bytes = new byte[(int)size];
            try (DataInputStream stream = new DataInputStream(Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS))) {
                stream.readFully(bytes);
                if (stream.read() != -1) throw invalid();
            }
            ByteBuffer data = ByteBuffer.wrap(bytes);
            if (data.getLong() != PNG_SIGNATURE || data.getInt(8) != 13 || data.getInt(12) != 0x49484452) throw invalid();
            width = data.getInt(16);
            height = data.getInt(20);
            if (width < 1 || height < 1 || width > 16000 || height > 16000 || (long)width * height > 100000000L)
                throw new IOException("Image dimensions exceed the Mnemosyne project limits.");
            // Compact in place to avoid decoding large bitmaps or changing colour and alpha samples.
            kept = 8;
            CRC32 crc = new CRC32();
            boolean pixels = false;
            while (data.remaining() >= 12) {
                int start = data.position(), length = data.getInt();
                if (length < 0 || length > data.remaining() - 8) throw invalid();
                int type = data.getInt();
                data.position(data.position() + length);
                crc.reset();
                crc.update(bytes, start + 4, length + 4);
                if ((int)crc.getValue() != data.getInt()) throw invalid();
                switch (type) {
                    case 0x49484452: if (start != 8) throw invalid(); break; // IHDR
                    case 0x504c5445: case 0x74524e53: if (pixels) throw invalid(); break; // PLTE, tRNS
                    case 0x49444154: pixels |= length > 0; break; // IDAT
                    case 0x49454e44: if (!pixels || length != 0 || data.hasRemaining()) throw invalid(); break; // IEND
                    default:
                        if ((type & 0x20000000) == 0) throw invalid(); // Unknown critical chunk.
                        continue;
                }
                System.arraycopy(bytes, start, bytes, kept, length + 12);
                kept += length + 12;
                if (type == 0x49454e44) return;
            }
            throw invalid();
        }
        private static IOException invalid() { return new IOException("Use an intact PNG image for each layer."); }
        void layer(ByteArrayOutputStream json, boolean visible) throws IOException {
            String name = visible ? "Trinity result" : "Original";
            json.write(("{\"name\":\"" + name + "\",\"visible\":" + visible
                    + ",\"opacity\":1,\"blend_mode\":\"normal\",\"text\":null,\"png\":\"data:image/png;base64,").getBytes(US_ASCII));
            // Closing the encoder writes padding. ByteArrayOutputStream remains reusable.
            try (OutputStream encoded = Base64.getEncoder().wrap(json)) { encoded.write(bytes, 0, kept); }
            json.write('"');
            json.write('}');
        }
    }
}
