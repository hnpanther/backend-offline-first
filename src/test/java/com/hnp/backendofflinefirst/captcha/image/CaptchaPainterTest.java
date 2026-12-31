package com.hnp.backendofflinefirst.captcha.image;

import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Random;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;

class CaptchaPainterTest {

    private final CaptchaPainter painter = new CaptchaPainter();

    @Test
    void everyDigitIsDrawnInsideThePicture() throws IOException {
        for (char digit = '0'; digit <= '9'; digit++) {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(painter.paint(String.valueOf(digit).repeat(5), new Random(digit))));
            assertThat(image.getWidth()).isEqualTo(CaptchaPainter.WIDTH);
            assertThat(image.getHeight()).isEqualTo(CaptchaPainter.HEIGHT);
            int dark = 0;
            for (int x = 0; x < image.getWidth(); x++) {
                for (int y = 0; y < image.getHeight(); y++) {
                    if (image.getRaster().getSample(x, y, 0) < 100) {
                        dark++;
                    }
                }
            }
            assertThat(dark).as("ink of five times " + digit).isBetween(800, 6000);
        }
    }

    @Test
    void theSameDigitsNeverLookTheSameAndStaySmall() {
        byte[] one = painter.paint("40719");
        assertThat(painter.paint("40719")).isNotEqualTo(one);
        assertThat(one.length).isBetween(1_000, 20_000);
    }

    /** The server image has no font, so a font here would fail there and nowhere else. */
    @Test
    void nothingHereAsksForAFont() throws IOException {
        List<Path> classes;
        try (Stream<Path> files = Files.walk(Path.of("target/classes/com/hnp/backendofflinefirst/captcha/image"))) {
            classes = files.filter(file -> file.toString().endsWith(".class")).toList();
        }
        assertThat(classes).hasSizeGreaterThanOrEqualTo(2);
        for (Path file : classes) {
            assertThat(new String(Files.readAllBytes(file), StandardCharsets.ISO_8859_1))
                    .as(file.toString()).doesNotContain("java/awt/Font", "drawString", "TextLayout", "GlyphVector");
        }
    }

    /** Not a check: {@code -Dcaptcha.samples=<folder>} writes pictures for a person to read. */
    @Test
    void samplesForAPerson() throws IOException {
        String folder = System.getProperty("captcha.samples");
        if (folder == null) {
            return;
        }
        Random random = new Random(7);
        for (int i = 0; i < 20; i++) {
            String digits = "%05d".formatted(random.nextInt(100_000));
            Files.write(Path.of(folder, "captcha-" + i + "-" + digits + ".png"), painter.paint(digits));
        }
    }
}
