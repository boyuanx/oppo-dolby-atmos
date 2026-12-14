#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
lab=${1:?absolute work directory}
snapshot=${2:?Oppo library snapshot root}
store=${3:?OS3 vendor library folder}
bin=${ANDROID_NDK_HOME:-$HOME/Library/Android/sdk/ndk/30.0.14904198}/toolchains/llvm/prebuilt/darwin-x86_64/bin
v="$snapshot/vendor/lib64"
s="$snapshot/system/lib64"
sed 's/define _LIBCPP_ABI_NAMESPACE __ndk1/define _LIBCPP_ABI_NAMESPACE __1/' \
    "$bin/../sysroot/usr/include/c++/v1/__config_site" > "$lab/include/__config_site"
grep -q 'define _LIBCPP_ABI_NAMESPACE __1$' "$lab/include/__config_site"
adapter="$v/libcodec2_aidl.so"
suffix=""
if [ "${4:-}" = "--no-input-surface" ]; then
    adapter="$store/libcodec2_aidl_noisurface.so"
    suffix="_audio"
    echo "acd86b683b1b1dafa8fd259b26b78c966e30de3f9795ff23889bd87bd33b4656  $adapter" | shasum -a 256 -c -
fi
for unit in aidl_service cross/adapter; do
extra=()
if [ "$unit" = cross/adapter ]; then extra=("$lab/libbinder_rpc_unstable.so" "$v/libcodec2_vndk.so" "$s/libnativewindow.so"); fi
"$bin/aarch64-linux-android36-clang++" -std=c++20 -O2 -Wall -Werror -fno-rtti -fno-exceptions -nostdlib++ \
    -ffile-prefix-map="$lab/include"=aosp -isystem "$lab/include" -include "$lab/include/__config_site" -D__ANDROID_VENDOR__ \
    -fPIE -pie -Wl,-z,relro,-z,now,-z,noexecstack,-z,max-page-size=16384 \
    "$unit.cpp" ${extra[@]+"${extra[@]}"} "$store/libcodec2_store_dolby.so" "$adapter" \
    "$v/android.hardware.media.c2-V1-ndk.so" "$v/libavservices_minijail.so" \
    "$v/libcodec2.so" "$v/libc++.so" "$s/libbinder_ndk.so" -o "$lab/${unit##*/}$suffix"
done
