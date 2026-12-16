#!/usr/bin/env bash
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
OUT="$(mktemp -d)"
trap 'rm -rf "$OUT"' EXIT
javac -encoding UTF-8 -source 8 -target 8 -d "$OUT" \
  "$HERE/../app/src/main/java/dev/campuspocket/app/TrainingSafety.java" \
  "$HERE/TrainingSafetyCheck.java"
java -cp "$OUT" dev.campuspocket.app.TrainingSafetyCheck
