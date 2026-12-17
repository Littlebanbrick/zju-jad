#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

OUT=out
ENTRY=neuroflow.test.SelfTest
GSON=materials/gson-2.13.2.jar

mkdir -p "$OUT"

mapfile -t SOURCES < <(find src materials/simulator -name '*.java')
javac --release 17 -encoding UTF-8 -Xlint:all,-classfile -cp "$GSON" -d "$OUT" "${SOURCES[@]}"

java -cp "$OUT:$GSON" "$ENTRY"
