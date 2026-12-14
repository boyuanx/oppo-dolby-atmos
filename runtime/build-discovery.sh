#!/bin/bash
set -eu
cd "$(dirname "$0")"
out=${1:?Absolute path to a fresh build directory}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
ndk=${ANDROID_NDK_HOME:-$sdk/ndk/30.0.14904198}
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
jar="$sdk/platforms/android-36/android.jar"
mkdir -p "$out"
"$ndk/toolchains/llvm/prebuilt/darwin-x86_64/bin/aarch64-linux-android35-clang" \
    -Wall -Werror stores.c -ldl -lbinder_ndk -o "$out/stores"
"$JAVA_HOME/bin/javac" --release 11 -d "$out" -cp "$jar" Probe.java
"$sdk/build-tools/36.0.0/d8" --lib "$jar" --min-api 29 --output "$out/probe.jar" "$out/Probe.class"
