#!/bin/sh
set -eu
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
# Single-file Java source launcher runs the first class.
cat tests/GuideTest.java > "$tmp/GuideTest.java"
sed '1d' app/src/main/java/app/sideline/tv/data/GuideRequests.java >> "$tmp/GuideTest.java"
java -ea "$tmp/GuideTest.java"
