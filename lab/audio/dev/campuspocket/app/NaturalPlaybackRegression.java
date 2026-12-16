package dev.campuspocket.app;

import android.content.Context;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.SystemClock;
import android.speech.tts.TextToSpeech;

public final class NaturalPlaybackRegression {
    public static void main(String[] args) throws Exception {
        Events events = new Events();
        TrainingAudio audio = new TrainingAudio(new Context(), new Handler(), 1f, new Store.Voice(), events);
        audio.prepare("Let's describe the key points.", true);
        TextToSpeech.instance.initialize();
        TextToSpeech.instance.finishOne();
        check(events.duration == 52000, "Audio not prepared");
        var playerField = TrainingAudio.class.getDeclaredField("player");
        playerField.setAccessible(true);
        var probe = TrainingAudio.class.getDeclaredMethod("checkPlayback");
        probe.setAccessible(true);

        var player = (MediaPlayer) playerField.get(audio);
        audio.play(false);
        for (int i = 0; i < 10; i++) {
            SystemClock.clock += 60000;
            probe.invoke(audio);
        }
        check(player.playing && events.completed == 0 && events.errors == 0, "Stalled progress probe cut playback off");
        player.position = 51000;
        probe.invoke(audio);
        player.position = 0;
        player.complete();
        player.complete();
        check(events.completed == 1 && events.errors == 0, "Actual end did not complete once");

        audio.prepare("Let's describe the key points.", true);
        check(TextToSpeech.instance.synthesis.size() == 1, "Identical audio should be reusable");
        audio.play(false);
        player.fail();
        check(events.completed == 1 && events.errors == 1, "Decode error counted as completion");
        audio.prepare("Recover the result.", true);
        TextToSpeech.instance.initialize();
        TextToSpeech.instance.finishOne();
        player = (MediaPlayer) playerField.get(audio);
        audio.play(false);
        player.position = 51990;
        player.playing = false;
        probe.invoke(audio);
        SystemClock.clock += 1300;
        probe.invoke(audio);
        check(events.completed == 2 && events.errors == 1,
                "Playback at the final position should release even without the completion callback");
        audio.prepare("Recover the result.", true);
        audio.play(false);
        player.position = 6000;
        player.playing = false;
        probe.invoke(audio);
        SystemClock.clock += 1300;
        probe.invoke(audio);
        check(events.completed == 2 && events.errors == 2, "A confirmed premature stop must enter recovery");
        System.out.println("PASS: delayed progress, duplicate or missing completion callback, confirmed early stop, decoder error");
    }

    private static final class Events implements TrainingAudio.Listener {
        int duration, completed, errors;
        public void ready(int duration) { this.duration = duration; }
        public void done() { completed++; }
        public void error(String message) { errors++; }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
