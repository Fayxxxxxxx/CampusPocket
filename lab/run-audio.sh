#!/usr/bin/env bash
set -euo pipefail
base="$(cd "$(dirname "$0")" && pwd)"
app="$base/../source/app/src/main/java/dev/campuspocket/app"
temp="$(mktemp -d "${TMPDIR:-/tmp}/campus-audio.XXXXXXXX")"
trap 'rm -rf "$temp"' EXIT
mkdir -p "$temp/tts"
if [[ -n ${ECJ_JAR:-} ]]; then
    compiler=(java -jar "$ECJ_JAR" -17 -nowarn -proc:none)
else
    compiler=(javac --release 17)
fi
mapfile -d '' -t sources < <(find "$base/audio" -name '*.java' -print0)
"${compiler[@]}" -encoding UTF-8 -d "$temp" "${sources[@]}" "$app/TrainingAudio.java" "$app/TrainingWave.java"
java -Djava.io.tmpdir="$temp/tts" -cp "$temp" dev.campuspocket.app.NaturalPlaybackRegression
