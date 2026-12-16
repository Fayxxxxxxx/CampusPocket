#!/usr/bin/env bash
set -euo pipefail
base="$(cd "$(dirname "$0")" && pwd)"
app="$base/../source/app/src/main/java/dev/campuspocket/app"
temp="$(mktemp -d "${TMPDIR:-/tmp}/campus-flow.XXXXXXXX")"
trap 'rm -rf "$temp"' EXIT
if [[ -n ${ECJ_JAR:-} ]]; then
    compiler=(java -jar "$ECJ_JAR" -17 -nowarn -proc:none)
else
    compiler=(javac --release 17)
fi
mapfile -d '' -t sources < <(find "$base/flow/src" -name '*.java' -print0)
for unit in USpeakingTraining TrainingHold TrainingPage DialogueProgress ChatRecordingGate   TrainingSafety TrainingStallGuard TrainingWave Step2OpenGate Step2RetryGuard Step2Result Step2Sweep Step2Traversal Step2Checkpoint Step2Scroll TrainingScore TrainingMarkers   PageModel CoursePage ReadAloudPage SpeakingCards USpeakingReadout USpeakingEngine; do
    sources+=("$app/$unit.java")
done
"${compiler[@]}" -encoding UTF-8 -d "$temp" "${sources[@]}"
java -cp "$temp" dev.campuspocket.app.DialogueFlowCheck

java -cp "$temp" dev.campuspocket.app.Step2FlowCheck
java -cp "$temp" dev.campuspocket.app.Step2EdgeCheck
