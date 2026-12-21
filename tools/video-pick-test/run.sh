#!/bin/sh
# Tests engine/VideoPick.kt (advert vs real video, MP4 header reading, DASH parsing) with real files made by FFmpeg.
# Needs: Java 17+, Python 3, FFmpeg, and kotlinc or a Gradle 8.x install (see ../mega-test/run.sh).
set -e
cd "$(dirname "$0")"
M="$(pwd)/media"; mkdir -p "$M/dash" build
F="ffmpeg -loglevel error -y"
[ -f "$M/main_fast.mp4" ] || $F -f lavfi -i testsrc2=size=1280x720:rate=10 -f lavfi -i sine=f=220 -t 95 -c:v libx264 -preset ultrafast -crf 45 -pix_fmt yuv420p -c:a aac -movflags +faststart "$M/main_fast.mp4"
[ -f "$M/main_end.mp4" ] || $F -f lavfi -i testsrc2=size=854x480:rate=10 -f lavfi -i sine=f=220 -t 95 -c:v libx264 -preset ultrafast -crf 45 -pix_fmt yuv420p -c:a aac "$M/main_end.mp4"
[ -f "$M/ad.mp4" ] || $F -f lavfi -i testsrc=size=640x360:rate=25 -f lavfi -i sine=f=440 -t 8 -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -movflags +faststart "$M/ad.mp4"
[ -f "$M/vertical.mp4" ] || $F -f lavfi -i testsrc=size=1080x1920:rate=10 -t 20 -c:v libx264 -preset ultrafast -crf 45 -pix_fmt yuv420p "$M/vertical.mp4"
[ -f "$M/clip.mov" ] || $F -f lavfi -i testsrc=size=320x240:rate=10 -t 12 -c:v libx264 -preset ultrafast -pix_fmt yuv420p "$M/clip.mov"
[ -f "$M/clip.webm" ] || $F -f lavfi -i testsrc=size=320x240:rate=10 -t 5 -c:v libvpx-vp9 -deadline realtime "$M/clip.webm"
echo "just some text, not a video at all" > "$M/notes.txt"
[ -f "$M/dash/manifest.mpd" ] || $F -f lavfi -i testsrc2=size=1280x720:rate=10 -f lavfi -i sine=f=300 -t 30 \
  -map 0:v -map 0:v -map 1:a -c:v libx264 -preset ultrafast -pix_fmt yuv420p -b:v:0 1500k -s:v:1 640x360 -b:v:1 400k -c:a aac -b:a 96k \
  -f dash "$M/dash/manifest.mpd"

ENGINE=../../app/src/main/java/com/dedseec/ddm/engine
SHIM=../mega-test/src
SRC="src $ENGINE/VideoPick.kt $ENGINE/HttpDownloader.kt $SHIM/okhttp3 $SHIM/stub"
if command -v kotlinc >/dev/null 2>&1; then
  KLIB="$(dirname "$(command -v kotlinc)")/../lib"
  CP="$KLIB/kotlinx-coroutines-core-jvm.jar"
  kotlinc $SRC -cp "$CP" -include-runtime -d build/test.jar; CP="build/test.jar:$CP"
else
  GLIB="${GRADLE_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v gradle)")")")}/lib"
  j() { ls "$GLIB"/$1 | head -1; }
  CP="$(j 'kotlinx-coroutines-core-jvm-*.jar'):$(j 'kotlin-stdlib-[0-9]*.jar')"
  KC="$(j 'kotlin-compiler-embeddable-*.jar'):$(j 'kotlin-stdlib-[0-9]*.jar'):$(j 'kotlin-script-runtime-*.jar'):$(j 'kotlin-reflect-*.jar'):$(j 'kotlin-daemon-embeddable-*.jar'):$(j 'trove4j-*.jar'):$(j 'annotations-[0-9]*.jar'):$(j 'kotlinx-coroutines-core-jvm-*.jar')"
  java -cp "$KC" org.jetbrains.kotlin.cli.jvm.K2JVMCompiler -no-stdlib -no-reflect -jvm-target 17 -cp "$CP" -d build/classes $SRC
  CP="build/classes:$CP"
fi
python3 server.py 8782 "$M" & SERVER=$!
trap 'kill $SERVER 2>/dev/null' EXIT
sleep 1
MEDIA="$M" java -cp "$CP" MainKt
