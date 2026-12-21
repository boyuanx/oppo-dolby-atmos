#!/bin/bash
set -euo pipefail
umask 077
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
out=../build
if [[ $# == 0 ]]; then
    key="$out/.atmos-eq.jks"
    signing=(--ks "$key" --ks-pass pass:android --ks-key-alias debug)
elif [[ $# == 3 && $1 == --release && $2 == /* && -f $2 && -n $3 ]]; then
    out="$out/release"
    signing=(--ks "$2" --ks-key-alias "$3")
    if [[ -n ${ATMOS_STORE_PASS:-} ]]; then
        signing+=(--ks-pass env:ATMOS_STORE_PASS)
    fi
    if [[ -n ${ATMOS_KEY_PASS:-} ]]; then
        signing+=(--key-pass env:ATMOS_KEY_PASS)
    fi
else
    echo "Usage: bash companion/build.sh [--release /absolute/path/to/keystore alias]" >&2
    exit 2
fi
mkdir -p "$out" "$tmp/classes" "$tmp/assets"
cp ../LICENSE ../NOTICE.md "$tmp/assets/"
javac --release 11 -classpath "$jar" -d "$tmp/classes" *.java
d8 --lib "$jar" --min-api 33 --output "$tmp" "$tmp"/classes/local/audio/atmos/*.class
aapt2 compile --dir res -o "$tmp/res.zip"
aapt2 link -I "$jar" --manifest AndroidManifest.xml -A "$tmp/assets" -o "$tmp/base.apk" "$tmp/res.zip"
zip -qj "$tmp/base.apk" "$tmp/classes.dex"
zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
if [[ $# == 0 && ! -f "$key" ]]; then
    keytool -genkeypair -keystore "$key" -storepass android -alias debug \
        -keyalg RSA -validity 3650 -dname 'CN=Atmos EQ Debug'
fi
apksigner sign "${signing[@]}" --v4-signing-enabled false \
    --out "$tmp/AtmosEQ.apk" "$tmp/aligned.apk"
apksigner verify --print-certs "$tmp/AtmosEQ.apk"
zipalign -c 4 "$tmp/AtmosEQ.apk"
for file in LICENSE NOTICE.md; do
    unzip -p "$tmp/AtmosEQ.apk" "assets/$file" | cmp "../$file" -
done
aapt2 dump permissions "$tmp/AtmosEQ.apk"
mv "$tmp/AtmosEQ.apk" "$out/"
