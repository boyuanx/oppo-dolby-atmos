#!/bin/bash
set -euo pipefail
cd "$(dirname "$0")/.."
studio="${ANDROID_STUDIO_HOME:-/Applications/Android Studio.app/Contents}"
export JAVA_HOME="${JAVA_HOME:-$studio/jbr/Contents/Home}"
export PATH="$JAVA_HOME/bin:$PATH"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
layoutlib="${LAYOUTLIB_JAR:-$studio/plugins/design-tools/lib/layoutlib.jar}"
if [[ ! -f "$layoutlib" ]]; then
    echo "Set LAYOUTLIB_JAR to Android Studio's layoutlib.jar" >&2
    exit 1
fi
classes=$(mktemp -d)
trap 'rm -rf "$classes"' EXIT
javac --release 11 -classpath "$sdk/platforms/android-36/android.jar" -d "$classes" \
    *.java test/{PlayersTest,ChannelMixTest,SpatialProfileTest,StereoBypassTest,PresetTest,SystemAudioTest,ResponseViewTest,StatusNotificationTest,MonitorRecoveryTest,HelperPipeTest,ScanPolicyTest,RootProtocolTest,EditorStateTest}.java
for suite in PlayersTest ChannelMixTest SpatialProfileTest StereoBypassTest PresetTest SystemAudioTest ResponseViewTest StatusNotificationTest MonitorRecoveryTest HelperPipeTest ScanPolicyTest RootProtocolTest EditorStateTest; do
    java -cp "$classes:$layoutlib" "local.audio.atmos.$suite"
done
