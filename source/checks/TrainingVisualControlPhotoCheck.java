package dev.campuspocket.app;

import javax.imageio.ImageIO;
import java.io.File;
import java.awt.image.BufferedImage;

final class TrainingVisualControlPhotoCheck {
    public static void main(String[] args) throws Exception {
        BufferedImage card = ImageIO.read(new File(args[0])), chat = ImageIO.read(new File(args[1]));
        PageModel.Bounds next = TrainingVisualControls.taskCardNext(card::getRGB, card.getWidth(), card.getHeight());
        PageModel.Bounds hold = TrainingVisualControls.pressToTalk(chat::getRGB, chat.getWidth(), chat.getHeight());
        if (next == null || Math.abs(next.y() / (double)card.getHeight() - .782) > .022) throw new AssertionError("Task card button");
        if (hold == null || Math.abs(hold.y() / (double)chat.getHeight() - .908) > .022) throw new AssertionError("Press-and-hold button");
        if (TrainingVisualControls.pressToTalk(card::getRGB, card.getWidth(), card.getHeight()) != null
                || TrainingVisualControls.taskCardNext(chat::getRGB, chat.getWidth(), chat.getHeight()) != null)
            throw new AssertionError("Confused the two control shapes");
        System.out.println("Task card next " + next.x() + "," + next.y() + "; hold " + hold.x() + "," + hold.y());
    }
}
