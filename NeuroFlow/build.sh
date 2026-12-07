#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")"

OUT=out
JAR=NeuroFlow.jar
MAIN=neuroflow.Main
GSON=materials/gson-2.13.2.jar

rm -rf "$OUT"
mkdir -p "$OUT"

mapfile -t SOURCES < <(find src materials/simulator -name '*.java')
echo "Compiling ${#SOURCES[@]} source files ..."

javac --release 17 -encoding UTF-8 -Xlint:all,-classfile -cp "$GSON" -d "$OUT" "${SOURCES[@]}"

(cd "$OUT" && unzip -o -q "../$GSON")
rm -f "$OUT/META-INF/MANIFEST.MF" "$OUT/module-info.class" \
      "$OUT"/META-INF/*.SF "$OUT"/META-INF/*.DSA "$OUT"/META-INF/*.RSA
rm -rf "$OUT/META-INF/versions"

echo "Packing -> $JAR ..."
jar --create --file "$JAR" --main-class "$MAIN" -C "$OUT" .

echo "Done. Run: java -jar $JAR"
