#!/bin/bash
set -euo pipefail
umask 077
out=${1:?Private output directory}
mkdir -p "$out"
out=$(cd "$out" && pwd)
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT
javac --release 11 -classpath "$jar" -d "$tmp" Playback.java SessionLab.java ../WiredLab.java \
    ../../../../companion/DedicatedEffect.java
d8 --lib "$jar" --min-api 35 --output "$out/wired.jar" "$tmp/WiredLab.class" "$tmp"/local/audio/atmos/*.class
d8 --lib "$jar" --min-api 35 --output "$tmp" "$tmp"/local/audio/roomlab/*.class
if [[ ! -f "$out/lab.jks" ]]; then
    keytool -genkeypair -keystore "$out/lab.jks" -storepass android -alias lab \
        -keyalg RSA -validity 365 -dname 'CN=Disposable RoomLab'
fi
package_app() {
    aapt2 link -I "$jar" --manifest "$1" -o "$tmp/base.apk"
    zip -qj "$tmp/base.apk" "$tmp/classes.dex"
    zipalign -f 4 "$tmp/base.apk" "$tmp/aligned.apk"
    apksigner sign --ks "$out/lab.jks" --ks-pass pass:android --v4-signing-enabled false \
        --out "$out/$2.apk" "$tmp/aligned.apk"
    apksigner verify "$out/$2.apk"
}
package_app AndroidManifest.xml RoomLab
package_app Overlap.xml Overlap
