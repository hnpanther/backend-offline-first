package com.hnp.backendofflinefirst.printing.word;

import com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi;
import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageReadParam;
import javax.imageio.ImageReader;
import javax.imageio.spi.IIORegistry;
import javax.imageio.stream.ImageInputStream;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.AffineTransform;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Iterator;

/**
 * A stored picture made fit for a Word file: JPEG or PNG, upright, and no larger than print needs.
 * The tablet stores WebP, which Word cannot be relied on to show, so it is redrawn here; the stored
 * file is never touched. Whatever {@link ImageIO} has no reader for is not guessed at — the caller
 * writes a note in its place.
 */
@Component
public class WordImages {

    static final int LONGEST_SIDE = 1_600;
    private static final int KEEP_AS_IS_BYTES = 1_500_000;
    private static final long MOST_PIXELS = 80_000_000L;

    static {
        // Registered by name: ImageIO's own discovery asks the class loader of whichever thread
        // touches it first, and from the packaged JAR that is not always the application's.
        IIORegistry.getDefaultInstance().registerServiceProvider(new WebPImageReaderSpi());
    }

    /** @param extension {@code png} or {@code jpeg} */
    public record Prepared(byte[] content, String extension, int width, int height) {
    }

    /** The picture, or null when this server cannot read its format or the bytes are damaged. */
    public Prepared prepare(byte[] content) {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(content))) {
            Iterator<ImageReader> readers = input == null ? null : ImageIO.getImageReaders(input);
            if (readers == null || !readers.hasNext()) {
                return null;
            }
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, false);
                return prepare(reader, content);
            } finally {
                reader.dispose();
            }
        } catch (IOException | RuntimeException | LinkageError e) {
            return null;
        }
    }

    private static Prepared prepare(ImageReader reader, byte[] content) throws IOException {
        int width = reader.getWidth(0);
        int height = reader.getHeight(0);
        if (width < 1 || height < 1 || (long) width * height > MOST_PIXELS) {
            return null;
        }
        String format = reader.getFormatName().toLowerCase(java.util.Locale.ROOT);
        boolean jpeg = format.startsWith("jp");
        boolean png = format.equals("png");
        int orientation = jpeg ? orientation(content) : 1;
        int longest = Math.max(width, height);
        if ((jpeg || png) && orientation == 1 && longest <= LONGEST_SIDE && content.length <= KEEP_AS_IS_BYTES) {
            return new Prepared(content, png ? "png" : "jpeg", width, height);
        }
        ImageReadParam reading = reader.getDefaultReadParam();
        int skip = Math.max(1, longest / (LONGEST_SIDE * 2));
        reading.setSourceSubsampling(skip, skip, 0, 0);
        BufferedImage image = upright(reader.read(0, reading), orientation);
        double scale = Math.min(1.0, (double) LONGEST_SIDE / Math.max(image.getWidth(), image.getHeight()));
        int outWidth = Math.max(1, (int) Math.round(image.getWidth() * scale));
        int outHeight = Math.max(1, (int) Math.round(image.getHeight() * scale));
        boolean transparent = image.getColorModel().hasAlpha();
        BufferedImage out = new BufferedImage(outWidth, outHeight,
                transparent ? BufferedImage.TYPE_INT_ARGB : BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = out.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            if (!transparent) {
                graphics.setColor(Color.WHITE);
                graphics.fillRect(0, 0, outWidth, outHeight);
            }
            graphics.drawImage(image, 0, 0, outWidth, outHeight, null);
        } finally {
            graphics.dispose();
        }
        String extension = transparent ? "png" : "jpeg";
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        return ImageIO.write(out, extension, bytes) ? new Prepared(bytes.toByteArray(), extension, outWidth, outHeight) : null;
    }

    private static BufferedImage upright(BufferedImage image, int orientation) {
        if (orientation < 2 || orientation > 8) {
            return image;
        }
        int w = image.getWidth();
        int h = image.getHeight();
        AffineTransform turn = switch (orientation) {
            case 2 -> new AffineTransform(-1, 0, 0, 1, w, 0);
            case 3 -> new AffineTransform(-1, 0, 0, -1, w, h);
            case 4 -> new AffineTransform(1, 0, 0, -1, 0, h);
            case 5 -> new AffineTransform(0, 1, 1, 0, 0, 0);
            case 6 -> new AffineTransform(0, 1, -1, 0, h, 0);
            case 7 -> new AffineTransform(0, -1, -1, 0, h, w);
            default -> new AffineTransform(0, -1, 1, 0, 0, w);
        };
        boolean sideways = orientation >= 5;
        BufferedImage out = new BufferedImage(sideways ? h : w, sideways ? w : h, BufferedImage.TYPE_INT_RGB);
        Graphics2D graphics = out.createGraphics();
        try {
            graphics.drawImage(image, turn, null);
        } finally {
            graphics.dispose();
        }
        return out;
    }

    /** The EXIF orientation of a JPEG, 1 when it has none: a phone stores a turned photo and a note about it. */
    static int orientation(byte[] b) {
        int at = 2;
        while (at + 4 < b.length && (b[at] & 0xFF) == 0xFF) {
            int marker = b[at + 1] & 0xFF;
            int length = (b[at + 2] & 0xFF) << 8 | (b[at + 3] & 0xFF);
            if (marker == 0xDA || length < 2) {
                return 1;
            }
            if (marker == 0xE1 && at + 18 < b.length && b[at + 4] == 'E' && b[at + 5] == 'x' && b[at + 6] == 'i' && b[at + 7] == 'f') {
                return fromTiff(b, at + 10);
            }
            at += 2 + length;
        }
        return 1;
    }

    private static int fromTiff(byte[] b, int tiff) {
        boolean little = b[tiff] == 'I';
        int directory = tiff + number(b, tiff + 4, 4, little);
        if (directory < tiff || directory + 2 > b.length) {
            return 1;
        }
        int count = number(b, directory, 2, little);
        for (int i = 0; i < count; i++) {
            int entry = directory + 2 + i * 12;
            if (entry + 12 > b.length) {
                return 1;
            }
            if (number(b, entry, 2, little) == 0x0112) {
                int value = number(b, entry + 8, 2, little);
                return value >= 1 && value <= 8 ? value : 1;
            }
        }
        return 1;
    }

    private static int number(byte[] b, int at, int bytes, boolean little) {
        if (at < 0 || at + bytes > b.length) {
            return 0;
        }
        int value = 0;
        for (int i = 0; i < bytes; i++) {
            value = value << 8 | b[little ? at + bytes - 1 - i : at + i] & 0xFF;
        }
        return value;
    }
}
