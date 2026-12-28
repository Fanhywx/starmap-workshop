#!/usr/bin/env bash
set -e
cd "$(dirname "$0")"
mkdir -p build/classes release/lib
rm -rf build/classes/*
javac --release 8 -encoding UTF-8 -cp lib/json.jar -d build/classes $(find src -name '*.java')
cp lib/json.jar release/lib/json.jar
jar cfm release/MapMaker.jar manifest.txt -C build/classes .
echo "built: release/MapMaker.jar"
