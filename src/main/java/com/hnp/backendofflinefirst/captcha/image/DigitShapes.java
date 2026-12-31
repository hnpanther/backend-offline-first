package com.hnp.backendofflinefirst.captcha.image;

import java.awt.geom.Ellipse2D;
import java.awt.geom.Path2D;

/**
 * The ten digits as strokes in a box one wide and {@link #HEIGHT} high.
 *
 * <p>Our own shapes, because the server image carries no font and a font would be another file to ship.
 * 1 has a foot and 7 has none, so the two stay apart when they are turned.
 */
final class DigitShapes {

    static final double HEIGHT = 1.6;

    private DigitShapes() {
    }

    static Path2D of(int digit) {
        Path2D.Double path = new Path2D.Double();
        switch (digit) {
            case 0 -> path.append(new Ellipse2D.Double(0.08, 0.05, 0.84, 1.5), false);
            case 1 -> {
                path.moveTo(0.18, 0.42);
                path.lineTo(0.52, 0.05);
                path.lineTo(0.52, 1.55);
                path.moveTo(0.2, 1.55);
                path.lineTo(0.84, 1.55);
            }
            case 2 -> {
                path.moveTo(0.08, 0.45);
                path.curveTo(0.08, -0.1, 0.95, -0.1, 0.92, 0.48);
                path.curveTo(0.9, 0.85, 0.3, 1.1, 0.08, 1.55);
                path.lineTo(0.95, 1.55);
            }
            case 3 -> {
                path.moveTo(0.1, 0.25);
                path.curveTo(0.3, -0.08, 0.92, -0.02, 0.88, 0.42);
                path.curveTo(0.86, 0.74, 0.5, 0.76, 0.38, 0.76);
                path.curveTo(0.6, 0.76, 0.97, 0.8, 0.95, 1.15);
                path.curveTo(0.93, 1.68, 0.25, 1.65, 0.06, 1.32);
            }
            case 4 -> {
                path.moveTo(0.7, 1.55);
                path.lineTo(0.7, 0.05);
                path.lineTo(0.05, 1.08);
                path.lineTo(0.98, 1.08);
            }
            case 5 -> {
                path.moveTo(0.88, 0.05);
                path.lineTo(0.2, 0.05);
                path.lineTo(0.13, 0.72);
                path.curveTo(0.4, 0.5, 0.95, 0.55, 0.94, 1.05);
                path.curveTo(0.93, 1.65, 0.25, 1.65, 0.06, 1.35);
            }
            case 6 -> six(path, 0, 1);
            case 7 -> {
                path.moveTo(0.06, 0.05);
                path.lineTo(0.94, 0.05);
                path.lineTo(0.36, 1.55);
            }
            case 8 -> {
                path.append(new Ellipse2D.Double(0.17, 0.05, 0.66, 0.68), false);
                path.append(new Ellipse2D.Double(0.06, 0.73, 0.88, 0.82), false);
            }
            // Six, turned half round.
            case 9 -> six(path, 1, -1);
            default -> throw new IllegalArgumentException("Not a digit: " + digit);
        }
        return path;
    }

    private static void six(Path2D path, double origin, int direction) {
        double bottom = origin * HEIGHT;
        path.moveTo(origin + direction * 0.8, bottom + direction * 0.06);
        path.curveTo(origin + direction * 0.4, bottom + direction * 0.2, origin + direction * 0.07, bottom + direction * 0.6,
                origin + direction * 0.07, bottom + direction * 1.1);
        double top = direction > 0 ? 0.7 : HEIGHT - 1.55;
        path.append(new Ellipse2D.Double(0.07, top, 0.86, 0.85), false);
    }
}
