package com.hnp.backendofflinefirst.captcha.image;

import org.springframework.stereotype.Component;

import javax.imageio.ImageIO;
import javax.imageio.ImageWriter;
import javax.imageio.stream.MemoryCacheImageOutputStream;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.Shape;
import java.awt.geom.AffineTransform;
import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;
import java.awt.geom.PathIterator;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.concurrent.ThreadLocalRandom;
import java.util.random.RandomGenerator;

/**
 * Draws digits as a PNG with the JDK alone.
 *
 * <p><b>No font may be used here</b>: the server image has none, and asking for one fails there and
 * nowhere else. {@code CaptchaPainterTest} reads the classes of this package for it.
 */
@Component
public class CaptchaPainter {

    static final int WIDTH = 240;
    static final int HEIGHT = 84;
    private static final int LINES = 3;
    private static final int SPECKS = 70;

    /** What varies the look guards nothing by itself, so it needs no {@code SecureRandom}. */
    public byte[] paint(String digits) {
        return paint(digits, ThreadLocalRandom.current());
    }

    byte[] paint(String digits, RandomGenerator random) {
        BufferedImage image = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_BYTE_GRAY);
        Graphics2D canvas = image.createGraphics();
        try {
            canvas.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            canvas.setRenderingHint(RenderingHints.KEY_STROKE_CONTROL, RenderingHints.VALUE_STROKE_PURE);
            canvas.setColor(gray(random, 236, 250));
            canvas.fillRect(0, 0, WIDTH, HEIGHT);
            specks(canvas, random);
            Wave wave = new Wave(random);
            double slot = (WIDTH - 24.0) / digits.length();
            for (int i = 0; i < digits.length(); i++) {
                digit(canvas, random, wave, digits.charAt(i) - '0', 12 + slot * (i + 0.5));
            }
            for (int i = 0; i < LINES; i++) {
                line(canvas, random);
            }
        } finally {
            canvas.dispose();
        }
        return png(image);
    }

    private static void digit(Graphics2D canvas, RandomGenerator random, Wave wave, int digit, double centre) {
        double size = random.nextDouble(25, 31);
        AffineTransform place = new AffineTransform();
        place.translate(centre + random.nextDouble(-3, 3), HEIGHT / 2.0 + random.nextDouble(-6, 6));
        place.rotate(Math.toRadians(random.nextDouble(-17, 17)));
        place.shear(random.nextDouble(-0.18, 0.18), 0);
        place.scale(size, size);
        place.translate(-0.5, -DigitShapes.HEIGHT / 2);
        canvas.setColor(gray(random, 20, 85));
        canvas.setStroke(new BasicStroke(random.nextFloat(3.6f, 5.2f), BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        canvas.draw(wave.bend(place.createTransformedShape(DigitShapes.of(digit))));
    }

    /** Runs through the digits, thinner than they are: it joins them for a program and not for an eye. */
    private static void line(Graphics2D canvas, RandomGenerator random) {
        Path2D.Double path = new Path2D.Double();
        path.moveTo(0, random.nextDouble(12, HEIGHT - 12));
        path.curveTo(WIDTH / 3.0, random.nextDouble(0, HEIGHT), WIDTH * 2 / 3.0, random.nextDouble(0, HEIGHT),
                WIDTH, random.nextDouble(12, HEIGHT - 12));
        canvas.setColor(gray(random, 60, 130));
        canvas.setStroke(new BasicStroke(random.nextFloat(1.1f, 1.9f)));
        canvas.draw(path);
    }

    private static void specks(Graphics2D canvas, RandomGenerator random) {
        for (int i = 0; i < SPECKS; i++) {
            canvas.setColor(gray(random, 130, 205));
            double size = random.nextDouble(1, 3);
            canvas.fill(new Ellipse2D.Double(random.nextDouble(WIDTH), random.nextDouble(HEIGHT), size, size));
        }
    }

    private static Color gray(RandomGenerator random, int from, int to) {
        int level = random.nextInt(from, to);
        return new Color(level, level, level);
    }

    /** Bends the strokes themselves, so the edges stay as sharp as they were drawn. */
    private static final class Wave {

        private final double acrossSize;
        private final double acrossLength;
        private final double acrossStart;
        private final double downSize;
        private final double downLength;
        private final double downStart;

        private Wave(RandomGenerator random) {
            acrossSize = random.nextDouble(1.5, 3.2);
            acrossLength = random.nextDouble(9, 14);
            acrossStart = random.nextDouble(0, 2 * Math.PI);
            downSize = random.nextDouble(2, 4);
            downLength = random.nextDouble(18, 30);
            downStart = random.nextDouble(0, 2 * Math.PI);
        }

        private Shape bend(Shape shape) {
            Path2D.Double bent = new Path2D.Double();
            double[] at = new double[6];
            for (PathIterator points = shape.getPathIterator(null, 0.2); !points.isDone(); points.next()) {
                int kind = points.currentSegment(at);
                double x = at[0] + acrossSize * Math.sin(at[1] / acrossLength + acrossStart);
                double y = at[1] + downSize * Math.sin(at[0] / downLength + downStart);
                switch (kind) {
                    case PathIterator.SEG_MOVETO -> bent.moveTo(x, y);
                    case PathIterator.SEG_LINETO -> bent.lineTo(x, y);
                    default -> bent.closePath();
                }
            }
            return bent;
        }
    }

    /** Through memory alone; {@code ImageIO.write} would put a cache file on the server's disk. */
    private static byte[] png(BufferedImage image) {
        ImageWriter writer = ImageIO.getImageWritersByFormatName("png").next();
        ByteArrayOutputStream bytes = new ByteArrayOutputStream(8192);
        try (MemoryCacheImageOutputStream out = new MemoryCacheImageOutputStream(bytes)) {
            writer.setOutput(out);
            writer.write(image);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } finally {
            writer.dispose();
        }
        return bytes.toByteArray();
    }
}
