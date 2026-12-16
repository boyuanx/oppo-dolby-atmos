#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
mkdir -p ../../build "$tmp/classes"
javac --release 11 -classpath "$jar" -d "$tmp/classes" ../*.java RootTest.java ProfilePipeTest.java
d8 --lib "$jar" --min-api 33 --output ../../build/RootTest.jar "$tmp/classes/local/audio/atmos/RootTest.class" "$tmp/classes/local/audio/atmos/ProfilePipeTest.class"
