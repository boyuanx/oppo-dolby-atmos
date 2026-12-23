#!/bin/bash
# Build the read-only ABI preflight. No donor or phone inputs required.
set -euo pipefail
cd "$(dirname "$0")/.."
ndk=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}
bin="$ndk/toolchains/llvm/prebuilt/${NDK_HOST_TAG:-darwin-x86_64}/bin"
out=build/compat
mkdir -p "$out"
# The decoder service loads these factories explicitly, outside DT_NEEDED.
sed 's/^/"/;s/$/",/' evidence/software-store/factories.txt > "$out/stock_factories.inc"
"$bin/aarch64-linux-android36-clang++" -std=c++20 -Os -Wall -Wextra -Werror \
    -fno-exceptions -fno-rtti -fPIE -pie -static-libstdc++ -ffile-prefix-map="$ndk"=ndk \
    -Wl,-s,--build-id=sha1,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    -I"$out" module/compat.cpp -o "$out/compat"
