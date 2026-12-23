#!/bin/bash
set -eu
cd "$(dirname "$0")"

# The output holds a signing key, so never default to a shared fixed path.
out=${1:-$(mktemp -d "${TMPDIR:-/tmp}/atmos-drm.XXXXXX")}
sdk=${ANDROID_HOME:-$HOME/Library/Android/sdk}
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
jar="$sdk/platforms/android-36/android.jar"
build_tools="$sdk/build-tools/36.0.0"

mkdir -p "$out"
stage=$(mktemp -d "$out/drm-build.XXXXXX")
trap 'rm -rf "$stage"' EXIT
classes="$stage/local/audio/atmosdrm"
"$JAVA_HOME/bin/javac" --release 11 -Xlint:all -Werror -classpath "$jar" -d "$stage" DrmProbe.java DrmCapabilities.java
"$build_tools/d8" --lib "$jar" --min-api 31 --output "$stage/drm-probe.jar" "$stage/DrmProbe.class" "$classes"/*.class
mv -f "$stage/drm-probe.jar" "$out/drm-probe.jar"

if [[ ${2:-} == --app ]]; then
    "$JAVA_HOME/bin/javac" --release 11 -Xlint:all -Werror -classpath "$jar:$stage" -d "$stage" ProbeActivity.java ProbeInstrumentation.java
    "$build_tools/d8" --lib "$jar" --min-api 31 --output "$stage" "$classes"/*.class
    "$build_tools/aapt2" link -I "$jar" --manifest AndroidManifest.xml -o "$stage/base.apk"
    zip -qj "$stage/base.apk" "$stage/classes.dex"
    "$build_tools/zipalign" -f 4 "$stage/base.apk" "$stage/aligned.apk"

    keystore="$out/.drm-capability-probe.jks"
    if [[ ! -f "$keystore" ]]; then
        (
            umask 077
            "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$keystore" -storepass android \
                -alias drm-capability -keyalg RSA -validity 3650 -dname 'CN=DRM Capability Probe'
        )
    fi
    apk="$stage/DrmCapabilityProbe.apk"
    "$build_tools/apksigner" sign --ks "$keystore" --ks-pass pass:android --v4-signing-enabled false \
        --out "$apk" "$stage/aligned.apk"
    "$build_tools/apksigner" verify --verbose "$apk"
    "$build_tools/aapt2" dump permissions "$apk"
    mv -f "$apk" "$out/DrmCapabilityProbe.apk"
fi
echo "Output: $out"
