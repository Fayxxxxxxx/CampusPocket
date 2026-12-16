"""Replay local U听说 diagnostic archives through the production parser."""
import base64
import json
import subprocess
import sys
import tempfile
from pathlib import Path
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
SOURCE = HERE.parent / "app/src/main/java/dev/campuspocket/app"
JAVA = [
    "PageModel", "CoursePage", "ReadAloudPage", "SpeakingCards", "USpeakingReadout", "USpeakingEngine", "USpeakingFollowPage", "TrainingPage", "TrainingScore", "TrainingMarkers"
]


def encode(value):
    return base64.b64encode(value.encode()).decode()


def nodes_to_rows(nodes):
    targets = {}
    selection = {}
    for node in nodes:
        index, parent = node["id"], node["parent"]
        active = node["visible"] and node["enabled"] and node["clickable"]
        action = index if active else targets.get(parent, -1)
        targets[index] = action
        checked = node["checked"] or node["selected"]
        selection[index] = checked or not active and selection.get(parent, False)
        if not node["visible"]:
            continue
        icon_box = (node["enabled"] and node["class"] == "android.view.View"
                    and not node["text"] and not node["contentDescription"])
        if not icon_box and not node["text"] and not node["contentDescription"] and not node["editable"]:
            continue
        left, top, right, bottom = node["bounds"]
        local = active
        if not local and action >= 0 and right > left and bottom > top:
            x, y = (left + right) // 2, (top + bottom) // 2
            al, at, ar, ab = nodes[action]["bounds"]
            local = al <= x <= ar and at <= y <= ab and ar - al <= 4 * (right - left) and ab - at <= 5 * (bottom - top)
        values = [encode(node["text"]), encode(node["contentDescription"]), action + 1, int(node["editable"]),
                  int(selection[index]), int(node["enabled"]), int(local and node["enabled"]), parent,
                  left, top, right, bottom, int(icon_box)]
        yield "\t".join(map(str, values))


def read_archives(paths):
    frames = {}
    for bundle, path in enumerate(paths, 1):
        with ZipFile(path) as archive:
            session = json.loads(archive.read("manifest.json"))["session"]
            for name in archive.namelist():
                if not name.endswith("/state.json"):
                    continue
                frame = name.split("/")[0]
                state = json.loads(archive.read(name))
                time = state["timeEpochMs"]
                if (session, time) in frames:
                    continue
                rows = list(nodes_to_rows(json.loads(archive.read(f"{frame}/tree.json"))))
                window = f"{session}:{state['package']}:{state['windowId']}"
                header = [bundle, int(frame), window, time, state["scope"], len(rows)]
                frames[(session, time)] = ["\t".join(map(str, header)), *rows]
    return "\n".join(row for key in sorted(frames, key=lambda item: item[1]) for row in frames[key]) + "\n"


def verify(output):
    """Checks for the six 2.8.8 archives in the supplied order described in the README."""
    table = {(int(row[0]), int(row[1])): row[2:] for row in map(lambda line: line.split("\t"), output.splitlines())}
    assert len(table) == 78, len(table)

    def expect(bundle, frame, *values):
        state = table[bundle, frame]
        names = ("screen", "step", "playback", "elapsed", "duration", "recording", "remaining",
                 "issue", "minimum", "score", "question", "questions", "turns", "turnLimit", "completed", "prompt",
                 "mic", "micCenter", "recordingConfirmed", "positiveScore",
                 "trainingKind", "bank", "trainingMic", "speechLimit", "latestReplyLength", "clipDuration", "endButton",
                 "stopButton", "recordingEnded")
        for field, value in values:
            assert state[names.index(field)] == str(value), (bundle, frame, field, value, state)

    expect(1, 1, ("screen", "EXAMPLE"), ("step", 3), ("question", 1), ("questions", 3), ("prompt", "true"))
    expect(2, 2, ("step", 2), ("mic", "true"), ("micCenter", "640,1002"))
    expect(2, 3, ("step", 2), ("recording", "PREPARING"), ("score", ""), ("prompt", "true"), ("mic", "false"))
    expect(2, 4, ("step", 2), ("recording", "RECORDING"), ("score", ""), ("recordingConfirmed", "true"))
    expect(2, 5, ("step", 2), ("recording", "SCORING"), ("completed", "false"), ("score", ""), ("mic", "false"))
    expect(2, 6, ("step", 2), ("recording", "SCORED"), ("score", 0), ("completed", "false"), ("positiveScore", "false"))
    expect(2, 7, ("step", 2), ("mic", "true"), ("micCenter", "640,1316"))
    expect(2, 9, ("step", 2), ("recordingConfirmed", "true"))
    expect(2, 12, ("step", 3), ("mic", "false"), ("recordingConfirmed", "false"))
    expect(3, 3, ("step", 3), ("recording", "PREPARING"))
    expect(3, 4, ("step", 3), ("recording", "RECORDING"), ("remaining", 20))
    expect(3, 8, ("step", 3), ("remaining", 16))
    expect(3, 9, ("step", 3), ("recording", "SCORING"), ("completed", "false"))
    expect(3, 10, ("step", 3), ("recording", "SCORED"), ("score", 0))
    expect(3, 12, ("step", 3), ("question", 2))
    for frame in range(13, 30):
        expect(4, frame, ("step", 1), ("duration", 72), ("recording", "UNKNOWN"))
    expect(4, 13, ("playback", "READY"), ("elapsed", 0))
    expect(4, 15, ("playback", "PLAYING"), ("elapsed", 1))
    expect(4, 22, ("elapsed", 41))
    expect(5, 5, ("screen", "DIALOGUE"), ("turns", -1))
    expect(5, 14, ("screen", "DIALOGUE"), ("recording", "RECORDING"), ("turns", 0))
    expect(5, 18, ("screen", "DIALOGUE"), ("recording", "READY"), ("turns", 1), ("turnLimit", 10))
    expect(6, 23, ("screen", "FREE_SPEECH"), ("recording", "READY"), ("prompt", "true"))
    expect(6, 25, ("screen", "FREE_SPEECH"), ("recording", "PREPARING"))
    expect(6, 26, ("screen", "FREE_SPEECH"), ("recording", "RECORDING"), ("remaining", 110))
    expect(6, 28, ("screen", "FREE_SPEECH"), ("issue", "TOO_SHORT"), ("minimum", 10))
    expect(6, 30, ("screen", "FREE_SPEECH"), ("recording", "RECORDING"), ("issue", "NONE"))
    expect(1, 1, ("trainingKind", "STEP_3"), ("bank", "true"), ("trainingMic", "true"), ("speechLimit", 0))
    expect(2, 3, ("trainingKind", "STEP_2"), ("trainingMic", "false"))
    expect(2, 7, ("trainingKind", "STEP_2"), ("trainingMic", "true"))
    expect(3, 3, ("trainingKind", "STEP_3"), ("trainingMic", "false"))
    expect(4, 14, ("trainingKind", "STEP_1"))
    expect(5, 1, ("trainingKind", "CHAT"), ("clipDuration", 10), ("endButton", "true"))
    expect(5, 5, ("trainingKind", "CHAT_INTRO"))
    expect(5, 19, ("trainingKind", "CHAT"), ("clipDuration", 0))
    assert int(table[5, 21][-5]) > int(table[5, 18][-5]), "Capture the new AI reply as it appears"
    # The sample provides a speaking prompt but no explicit recording limit.
    expect(6, 23, ("trainingKind", "FREE"), ("speechLimit", 0), ("trainingMic", "true"))
    expect(6, 25, ("trainingKind", "FREE"), ("trainingMic", "false"))
    expect(2, 4, ("stopButton", "true"), ("recordingEnded", "false"))
    expect(2, 5, ("stopButton", "false"), ("recordingEnded", "true"))
    expect(3, 4, ("stopButton", "true"), ("recordingEnded", "false"))
    expect(3, 9, ("stopButton", "false"), ("recordingEnded", "true"))
    expect(6, 26, ("stopButton", "true"), ("recordingEnded", "false"))
    print(f"Replayed {len(table)} unique frames and verified representative transitions.")


if __name__ == "__main__":
    arguments = sys.argv[1:]
    verify_samples = "--verify-samples" in arguments
    if verify_samples:
        arguments.remove("--verify-samples")
    if not arguments:
        sys.exit("Usage: replay-uspeaking.py [--verify-samples] diagnostic.zip [more.zip ...]")
    compiler = ["java", "-m", "jdk.compiler/com.sun.tools.javac.Main"]
    with tempfile.TemporaryDirectory() as folder:
        subprocess.run([*compiler, "-encoding", "UTF-8", "-d", folder,
                        *(str(SOURCE / f"{unit}.java") for unit in JAVA), str(HERE / "USpeakingReplay.java")], check=True)
        result = subprocess.run(["java", "-cp", folder, "dev.campuspocket.app.USpeakingReplay"],
                                input=read_archives(arguments), text=True, check=True, stdout=subprocess.PIPE)
        if verify_samples:
            verify(result.stdout)
        else:
            print(result.stdout, end="")
