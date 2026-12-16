#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
SRC="$HERE/../app/src/main/java/dev/campuspocket/app"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -source 8 -target 8 -d "$OUT" \
 "$SRC/PageModel.java" "$SRC/CoursePage.java" "$SRC/ReadAloudPage.java" \
 "$SRC/SpeakingCards.java" "$SRC/USpeakingReadout.java" "$SRC/USpeakingEngine.java" \
 "$SRC/USpeakingFollowPage.java" "$SRC/TrainingPage.java" "$SRC/TrainingScore.java" \
 "$SRC/TrainingMarkers.java" "$SRC/Step2OpenGate.java" "$HERE/Step2OpenGateCheck.java"
java -cp "$OUT" dev.campuspocket.app.Step2OpenGateCheck
