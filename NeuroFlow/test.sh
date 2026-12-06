#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

OUT=out
ENTRY=neuroflow.test.SelfTest

mkdir -p "$OUT"

mapfile -t SOURCES < <(find src -name '*.java')
javac --release 17 -encoding UTF-8 -Xlint:all -d "$OUT" "${SOURCES[@]}"

java -cp "$OUT" "$ENTRY"
