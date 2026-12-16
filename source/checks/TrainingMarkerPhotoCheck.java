package dev.campuspocket.app;

import java.io.File;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;

final class TrainingMarkerPhotoCheck {
    public static void main(String[] args) throws Exception {
        if (args.length < 3 || args.length % 2 == 0) {
            throw new IllegalArgumentException("Pass a local screenshot followed by row-y/status pairs.");
        }
        BufferedImage picture = ImageIO.read(new File(args[0]));
        for (int i = 1; i < args.length; i += 2) {
            int y = Integer.parseInt(args[i]);
            TrainingMarkers.Status expected = TrainingMarkers.Status.valueOf(args[i + 1]);
            TrainingMarkers.Status actual = TrainingMarkers.inRow(picture::getRGB, picture.getWidth(), picture.getHeight(), y);
            if (actual != expected) throw new AssertionError("Row " + y + ": expected " + expected + ", got " + actual);
        }
        System.out.println("Passed " + ((args.length - 1) / 2) + " screenshot marker checks");
    }
}
