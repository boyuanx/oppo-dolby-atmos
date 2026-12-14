#!/bin/bash
set -eu
cd "$(dirname "$0")"
lab=${1:?Absolute lab path after runtime/build.sh}
bin="$ANDROID_NDK_HOME/toolchains/llvm/prebuilt/darwin-x86_64/bin"
# The only type used from libutils Errors.h is status_t.
mkdir -p "$lab/parser-include/utils"
echo 'namespace android { using status_t = int32_t; }' >"$lab/parser-include/utils/Errors.h"
"$bin/aarch64-linux-android35-clang++" -std=c++17 -fno-exceptions -nostdlib++ \
    -I"$lab" -I"$lab/parser-include" -include "$lab/include/__config_site" -include cstdint \
    parser.cpp "$lab/libc++.so" "$lab/libstagefright_xmlparser.so" -o "$lab/parser"
