#!/bin/bash
set -euo pipefail

output=${1:?Usage: bash companion/test/build.sh /absolute/path/to/output-directory}
[[ "$output" = /* ]] || { echo 'Use an absolute output path' >&2; exit 1; }
umask 077
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
sandbox=$(mktemp -d)
trap 'rm -rf "$sandbox"' EXIT
mkdir -p "$sandbox/classes" "$output"
output=$(cd "$output" && pwd -P)
repo=$(cd ../.. && pwd -P)
case "$output" in
    "$repo"|"$repo"/*) echo 'Keep the APK and signing key outside this repository' >&2; exit 1 ;;
esac

javac --release 11 -classpath "$jar" -d "$sandbox/classes" PanelCaller.java SilentMix.java LabEffect.java TenBand.java ../{ChannelMix,CurveSettings,DedicatedEffect}.java
d8 --lib "$jar" --min-api 29 --output "$sandbox" "$sandbox"/classes/local/audio/*/*.class
aapt2 link -I "$jar" --manifest AndroidManifest.xml -o "$sandbox/base.apk"
zip -qj "$sandbox/base.apk" "$sandbox/classes.dex"
zipalign -f 4 "$sandbox/base.apk" "$sandbox/aligned.apk"

keystore="$output/.panel-caller.jks"
if [[ ! -f "$keystore" ]]; then
    keytool -genkeypair -keystore "$keystore" -storepass android -alias caller \
        -keyalg RSA -validity 3650 -dname 'CN=Audio Panel Caller'
fi
apk="$output/PanelCaller.apk"
apksigner sign --ks "$keystore" --ks-pass pass:android --v4-signing-enabled false \
    --out "$sandbox/PanelCaller.apk" "$sandbox/aligned.apk"
apksigner verify --verbose "$sandbox/PanelCaller.apk"
aapt2 dump permissions "$sandbox/PanelCaller.apk"
mv -f "$sandbox/PanelCaller.apk" "$apk"
shasum -a 256 "$apk"
