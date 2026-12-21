#!/bin/sh
# Runs DDM's real segmented downloader (HttpDownloader.kt) + Wi-Fi/mobile booster against a local test server.
# Needs: kotlinc (2.1+), Java 17+, Python 3 (kotlinx-coroutines-core-jvm.jar ships in kotlinc/lib).
set -e
cd "$(dirname "$0")"
KLIB="$(dirname "$(command -v kotlinc)")/../lib"
mkdir -p data && head -c 41943040 /dev/urandom > data/file.bin
cp ../../app/src/main/java/com/dedseec/ddm/engine/HttpDownloader.kt src/
kotlinc src -cp "$KLIB/kotlinx-coroutines-core-jvm.jar" -include-runtime -d test.jar
python3 server.py data/file.bin 8765 & SERVER=$!
sleep 1
SHA=$(sha256sum data/file.bin | cut -d' ' -f1) OUT=data/out.part java -cp "test.jar:$KLIB/kotlinx-coroutines-core-jvm.jar" MainKt || true
kill $SERVER
