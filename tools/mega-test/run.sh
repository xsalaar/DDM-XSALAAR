#!/bin/sh
# Runs DDM's real MEGA code (engine/Mega.kt + engine/MegaDownloader.kt) against a local MEGA stand-in
# (server.py) that encrypts files exactly like MEGA. No internet or MEGA account needed.
# Needs: Java 17+, Python 3 with the "cryptography" package, and a Kotlin compiler:
#   either kotlinc (2.0+) on PATH, or a Gradle 8.x install (its lib/ folder ships the compiler).
set -e
cd "$(dirname "$0")"
WORK="$(pwd)/data"; mkdir -p "$WORK" build; rm -f "$WORK/links.json"
ENGINE=../../app/src/main/java/com/dedseec/ddm/engine
SRC="src $ENGINE/Mega.kt $ENGINE/MegaDownloader.kt $ENGINE/HttpDownloader.kt"

if command -v kotlinc >/dev/null 2>&1; then
  KLIB="$(dirname "$(command -v kotlinc)")/../lib"
  CP="$KLIB/kotlinx-coroutines-core-jvm.jar:$(ls "$KLIB"/kotlinx-serialization-json*.jar 2>/dev/null | head -1):$(ls "$KLIB"/kotlinx-serialization-core*.jar 2>/dev/null | head -1)"
  kotlinc $SRC -cp "$CP" -include-runtime -d build/test.jar
else
  GLIB="${GRADLE_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v gradle)")")")}/lib"
  j() { ls "$GLIB"/$1 | head -1; }
  CP="$(j 'kotlinx-coroutines-core-jvm-*.jar'):$(j 'kotlinx-serialization-json-jvm-*.jar'):$(j 'kotlinx-serialization-core-jvm-*.jar'):$(j 'kotlin-stdlib-[0-9]*.jar')"
  KC="$(j 'kotlin-compiler-embeddable-*.jar'):$(j 'kotlin-stdlib-[0-9]*.jar'):$(j 'kotlin-script-runtime-*.jar'):$(j 'kotlin-reflect-*.jar'):$(j 'kotlin-daemon-embeddable-*.jar'):$(j 'trove4j-*.jar'):$(j 'annotations-[0-9]*.jar'):$(j 'kotlinx-coroutines-core-jvm-*.jar')"
  java -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -cp "$CP" -d build/classes $SRC
  CP="build/classes:$CP"
fi
[ -f build/test.jar ] && CP="build/test.jar:$CP"

python3 server.py 8766 "$WORK" > build/server.log 2>&1 & SERVER=$!
trap 'kill $SERVER 2>/dev/null' EXIT
for i in 1 2 3 4 5 6 7 8 9 10; do [ -f "$WORK/links.json" ] && grep -q ready build/server.log && break; sleep 0.5; done
PORT=8766 WORK="$WORK" java -cp "$CP" MainKt
