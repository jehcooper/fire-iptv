#!/bin/sh
set -eu
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Single-file Java source launcher runs the first class.
cat tests/PlaybackTest.java > "$tmp/PlaybackTest.java"
sed '1d' app/src/main/java/app/sideline/tv/data/PlaybackMeter.java >> "$tmp/PlaybackTest.java"
java -ea "$tmp/PlaybackTest.java"
