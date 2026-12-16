package dev.campuspocket.app;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;

final class USpeakingReplay {
    public static void main(String[] args) throws Exception {
        USpeakingEngine engine = new USpeakingEngine();
        USpeakingReadout.Progress progress = new USpeakingReadout.Progress();
        try (BufferedReader input = new BufferedReader(new InputStreamReader(System.in, StandardCharsets.UTF_8))) {
            String header;
            while ((header = input.readLine()) != null) {
                String[] frame = header.split("\t");
                List<PageModel.Line> lines = new ArrayList<>();
                List<USpeakingFollowPage.MicBox> iconBoxes = new ArrayList<>();
                int count = Integer.parseInt(frame[5]);
                for (int i = 0; i < count; i++) {
                    String[] fields = input.readLine().split("\t", -1);
                    String text = PageModel.clean(new String(Base64.getDecoder().decode(fields[0]), StandardCharsets.UTF_8));
                    String description = PageModel.clean(new String(Base64.getDecoder().decode(fields[1]), StandardCharsets.UTF_8));
                    int action = Integer.parseInt(fields[2]);
                    boolean editable = fields[3].equals("1");
                    boolean checked = fields[4].equals("1");
                    boolean enabled = fields[5].equals("1");
                    boolean localControl = fields[6].equals("1");
                    int parent = Integer.parseInt(fields[7]);
                    PageModel.Bounds bounds = new PageModel.Bounds(Integer.parseInt(fields[8]),
                            Integer.parseInt(fields[9]), Integer.parseInt(fields[10]), Integer.parseInt(fields[11]));
                    if (bounds.left >= bounds.right || bounds.top >= bounds.bottom) bounds = null;
                    if (fields[12].equals("1") && bounds != null) {
                        iconBoxes.add(new USpeakingFollowPage.MicBox(parent, bounds));
                    }
                    if (editable) lines.add(new PageModel.Line(0, "", false, true, false, false, false));
                    else {
                        if (text.isEmpty()) text = description;
                        if (action > 0 && !text.equals(description) && (ReadAloudPage.recordingControl(description)
                                || ReadAloudPage.replayControl(description) || CoursePage.mediaControl(description)
                                || description.equalsIgnoreCase("end"))) {
                            lines.add(new PageModel.Line(action, description, enabled, false, false, false, false,
                                    enabled, bounds, parent, localControl));
                        }
                        if (!text.isEmpty()) lines.add(new PageModel.Line(action, text, action > 0 && enabled,
                                false, false, checked, false, enabled, bounds, parent, localControl));
                    }
                }
                CoursePage course = CoursePage.read(PageModel.read(lines, false), lines);
                USpeakingEngine.Snapshot state = engine.read(course,
                        lines, frame[4].equals("CONFIRMED"), "", progress, frame[2], Long.parseLong(frame[3]), true);
                USpeakingFollowPage follow = USpeakingFollowPage.read(course, lines);
                PageModel.Line mic = follow == null ? null : follow.microphone();
                PageModel.Bounds icon = mic == null ? null : USpeakingFollowPage.microphoneIcon(mic, iconBoxes);
                TrainingPage training = new TrainingPage(course, lines);
                if (training.kind == TrainingPage.Kind.STEP_2 || training.kind == TrainingPage.Kind.STEP_3) {
                    List<PageModel.Line> scrolledLines = new ArrayList<>();
                    for (PageModel.Line line : lines) {
                        if (!ReadAloudPage.followDirection(line.text)) scrolledLines.add(line);
                    }
                    TrainingPage scrolled = new TrainingPage(
                            CoursePage.read(PageModel.read(scrolledLines, false), scrolledLines), scrolledLines, true);
                    if (scrolled.kind != training.kind || !scrolled.identity().equals(training.identity())
                            || !scrolled.state.score.equals(training.state.score)) {
                        throw new AssertionError("Retained Step 2 confused task identity or scoring in " + frame[0] + ":" + frame[1]);
                    }
                }
                PageModel.Line trainingMic = training.microphone();
                System.out.printf("%s\t%s\t%s\t%d\t%s\t%d\t%d\t%s\t%d\t%s\t%d\t%s\t%d\t%d\t%d\t%d\t%b\t%b\t%b\t%s\t%b\t%b\t%s\t%b\t%b\t%d\t%d\t%d\t%b\t%b\t%b%n",
                        frame[0], frame[1], state.screen, state.step, state.playback, state.elapsed, state.duration,
                        state.recording, state.remaining, state.issue, state.minimumRecording, state.score, state.question,
                        state.questions, state.turns, state.turnLimit, state.completed, !state.prompt.isEmpty(), mic != null,
                        icon == null ? "" : icon.x() + "," + icon.y(), follow != null && follow.recording(),
                        follow != null && follow.positiveScore(), training.kind, !training.bank.isEmpty(),
                        trainingMic != null && (trainingMic.localControl
                            || USpeakingFollowPage.microphoneIcon(trainingMic, iconBoxes) != null),
                        training.speechLimit, training.latestReply.length(), training.clipDuration,
                        training.action("end") != null, training.stopRecording() != null, training.recordingEnded());
            }
        }
    }
}
