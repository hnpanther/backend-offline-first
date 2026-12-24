package com.hnp.backendofflinefirst.printing;

import com.hnp.backendofflinefirst.printing.word.WordImages;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.imageio.ImageIO;
import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The tablet stores photographs as WebP and a Word file carries them as JPEG or PNG.
 *
 * <p>The three samples were encoded by Chromium's canvas, the encoder the app itself uses: portrait,
 * 80×120, six blocks of known colour — red, green / blue, yellow / grey, white — with the sRGB profile
 * the browser adds. Colours are compared because a WebP decoder that mixes up its chroma planes still
 * produces a sharp, upright and entirely wrong picture.
 */
class WordTabletPhotoTest {

    private static final String PROFILE = "SUNDUMgBAAAAAAHIAAAAAAQwAABtbnRyUkdCIFhZWiAH4AABAAEAAAAAAABhY3NwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQAA9tYAAQAAAADTLQAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAlkZXNjAAAA8AAAACRyWFlaAAABFAAAABRnWFlaAAABKAAAABRiWFlaAAABPAAAABR3dHB0AAABUAAAABRyVFJDAAABZAAAAChnVFJDAAABZAAAAChiVFJDAAABZAAAAChjcHJ0AAABjAAAADxtbHVjAAAAAAAAAAEAAAAMZW5VUwAAAAgAAAAcAHMAUgBHAEJYWVogAAAAAAAAb6IAADj1AAADkFhZWiAAAAAAAABimQAAt4UAABjaWFlaIAAAAAAAACSgAAAPhAAAts9YWVogAAAAAAAA9tYAAQAAAADTLXBhcmEAAAAAAAQAAAACZmYAAPKnAAANWQAAE9AAAApbAAAAAAAAAABtbHVjAAAAAAAAAAEAAAAMZW5VUwAAACAAAAAcAEcAbwBvAGcAbABlACAASQBuAGMALgAgADIAMAAxADZ";
    private static final String PHOTO = "UklGRoYCAABXRUJQVlA4WAoAAAAgAAAATwAAdwAA" + PROFILE
            + "WUDggmAAAADAIAJ0BKlAAeAA+bTCURqQjIiEtm0gAgA2JYwDUiQA/CvTO/iB+wH+AAKDc/xfaVmkr9FQ1AEC8T5L2LHCPVxMVImKAAFmhTYwAAP7vmsV9q0+6gHgaUnhnc2f0Y27y/+Us2nEwIKxGYZx1Y70D+ZB2CB6suHTHq3P6nQPPhmDOPiTiKef34Ogqf9tfUoTqF+GeZdgAAAAA";
    private static final String ALPHA = "UklGRq4CAABXRUJQVlA4WAoAAAAwAAAATwAAdwAA" + PROFILE
            + "BTFBIGQAAAAEPMP8REUJN2wZM+ZOeCKo+Ef2fAH4kegUAVlA4IJ4AAABQCACdASpQAHgAPm0wlEakIyIhLZtIAIANiWMH7yTlOAfhXpnfxA/YD/AAFBuf4vtKzSV+ioagCBeJ8l7FjhHq4hC4mKAAFmhTYwAA/u+axX2rT7qAeBpSeGdzZ/RqPeX/ylm04mBBenyW44/cZH+ZB2CB6suHTHrM/18euvI0cYRZJANXqNaiIUFijme3wj4G///HGbIlG1JAAAAAAA==";
    private static final String LOSSLESS = "UklGRlgCAABXRUJQVlA4WAoAAAAwAAAATwAAdwAA" + PROFILE
            + "WUDhMaQAAAC9PwB0QL0AQQBJaKKONMNJYAgEyJUWSBATZNkMb0pCOdKT5D4B+yFebCRBkmFwhhRRSSCF/qraI/kfbtm3btm3b2rZt27Zt2/YvSJIkSZIkSdK2bdu2bdu2/UKSJEmSJEmSAAAAAADcAgA=";

    private static final Color[] BLOCKS = {new Color(0xd02020), new Color(0x20a040), new Color(0x2040d0),
            new Color(0xf0d020), new Color(0x808080)};

    private final WordImages images = new WordImages();

    @Test
    void aTabletPhotoKeepsItsColoursAndItsShape() throws IOException {
        WordImages.Prepared ready = images.prepare(Base64.getDecoder().decode(PHOTO));

        assertThat(ready.extension()).isEqualTo("jpeg");
        assertThat(ready.width()).isEqualTo(80);
        assertThat(ready.height()).as("a portrait photo stays portrait").isEqualTo(120);
        BufferedImage picture = read(ready);
        assertBlocks(picture);
        assertClose(picture, 60, 100, Color.WHITE);
    }

    @ParameterizedTest
    @ValueSource(strings = {ALPHA, LOSSLESS})
    void aPictureWithTransparencyStaysTransparent(String sample) throws IOException {
        WordImages.Prepared ready = images.prepare(Base64.getDecoder().decode(sample));

        assertThat(ready.extension()).as("JPEG would paint the empty corner black").isEqualTo("png");
        BufferedImage picture = read(ready);
        assertBlocks(picture);
        assertThat(picture.getRGB(60, 100) >>> 24).as("the empty block").isZero();
    }

    @Test
    void aDamagedPhotoIsRefusedAndNeverHalfDrawnAsAnError() {
        byte[] content = Base64.getDecoder().decode(PHOTO);
        byte[] cut = java.util.Arrays.copyOf(content, 60);
        assertThat(images.prepare(cut)).isNull();
        assertThat(images.prepare("RIFF    WEBPnonsense".getBytes(java.nio.charset.StandardCharsets.US_ASCII))).isNull();
    }

    private static void assertBlocks(BufferedImage picture) {
        for (int i = 0; i < BLOCKS.length; i++) {
            assertClose(picture, 20 + i % 2 * 40, 20 + i / 2 * 40, BLOCKS[i]);
        }
    }

    private static void assertClose(BufferedImage picture, int x, int y, Color expected) {
        Color actual = new Color(picture.getRGB(x, y));
        assertThat(Math.max(Math.abs(actual.getRed() - expected.getRed()),
                Math.max(Math.abs(actual.getGreen() - expected.getGreen()), Math.abs(actual.getBlue() - expected.getBlue()))))
                .as("%s at %d,%d should be %s", actual, x, y, expected).isLessThanOrEqualTo(10);
    }

    private static BufferedImage read(WordImages.Prepared ready) throws IOException {
        return ImageIO.read(new ByteArrayInputStream(ready.content()));
    }
}
