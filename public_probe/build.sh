#!/bin/bash
set -euo pipefail

reference=${1:?Usage: bash public_probe/build.sh /absolute/path/to/ref.mp4 /absolute/path/to/output-directory}
output=${2:?Pass an absolute local output directory outside this repository}
[[ "$reference" = /* && "$output" = /* ]] || { echo 'Use absolute input and output paths' >&2; exit 1; }
umask 077
cd "$(dirname "$0")"
export JAVA_HOME="${JAVA_HOME:-/Applications/Android Studio.app/Contents/jbr/Contents/Home}"
sdk="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
export PATH="$JAVA_HOME/bin:$sdk/build-tools/36.0.0:$PATH"
jar="$sdk/platforms/android-36/android.jar"
sandbox=$(mktemp -d)
trap 'rm -rf "$sandbox"' EXIT
mkdir -p "$sandbox/assets" "$sandbox/classes" "$output"
output=$(cd "$output" && pwd -P)
repo=$(cd .. && pwd -P)
case "$output" in
    "$repo"|"$repo"/*) echo 'Keep the APK and audio outside this repository' >&2; exit 1 ;;
esac

audio_info() {
    ffprobe -v error -select_streams a:0 \
        -show_entries stream=codec_name,profile,sample_rate,channels,duration \
        -of default=nw=1 "$1"
}

verify_joc() {
    local info
    info=$(audio_info "$1")
    printf '%s\n%s\n' "$1" "$info"
    if ! grep -qx 'codec_name=eac3' <<< "$info" || \
       ! grep -qx 'profile=Dolby Digital Plus + Dolby Atmos' <<< "$info" || \
       ! grep -qx 'sample_rate=48000' <<< "$info"; then
        echo 'Expected a 48 kHz Dolby Digital Plus + Dolby Atmos first audio track' >&2
        exit 1
    fi
}

packet_hashes() {
    ffprobe -v error -select_streams a:0 -show_packets -show_entries packet=data_hash \
        -show_data_hash sha256 -of csv=p=0 "$1"
}

joc="$sandbox/assets/joc.mp4"
aac="$sandbox/assets/aac.mp4"
verify_joc "$reference"
duration=3.2
expected=100
if [[ "${3:-}" = --full ]]; then
    duration=75.552
    expected=2361
fi
ffmpeg -v error -nostdin -i "$reference" -map 0:a:0 -c:a copy \
    -map_metadata -1 -map_chapters -1 -t "$duration" -f mp4 "$joc"
verify_joc "$joc"
packet_hashes "$reference" > "$sandbox/source-packets.txt"
packet_hashes "$joc" > "$sandbox/joc-packets.txt"
packet_count=$(wc -l < "$sandbox/joc-packets.txt" | tr -d ' ')
if [[ "$packet_count" -lt 2 ]] || \
   ! head -n "$packet_count" "$sandbox/source-packets.txt" | cmp -s - "$sandbox/joc-packets.txt"; then
    echo 'JOC excerpt packet hashes did not match the start of the reference' >&2
    exit 1
fi
if [[ "$packet_count" != "$expected" ]]; then
    echo "Expected the $expected-packet reference" >&2
    exit 1
fi
printf 'Verified %s unchanged JOC packets\n' "$packet_count"

ffmpeg -v error -nostdin -f lavfi \
    -i 'aevalsrc=0.2*sin(2*PI*997*t)|0.2*sin(2*PI*660*t):sample_rate=48000:duration=2:channel_layout=stereo' \
    -c:a aac -profile:a aac_low -b:a 128k -f mp4 "$aac"
aac_info=$(audio_info "$aac")
printf '%s\n%s\n' "$aac" "$aac_info"
if ! grep -qx 'codec_name=aac' <<< "$aac_info" || ! grep -qx 'profile=LC' <<< "$aac_info" || \
   ! grep -qx 'sample_rate=48000' <<< "$aac_info" || ! grep -qx 'channels=2' <<< "$aac_info"; then
    echo 'Expected a 48 kHz stereo AAC-LC control' >&2
    exit 1
fi

echo "package local.audio.atmosprobe; final class Fixture { static final int PACKETS = $expected; }" > "$sandbox/Fixture.java"
javac --release 11 -classpath "$jar" -d "$sandbox/classes" Probe.java ClearKeySession.java ClearPlayback.java "$sandbox/Fixture.java"
d8 --lib "$jar" --min-api 29 --output "$sandbox" "$sandbox"/classes/local/audio/atmosprobe/*.class
aapt2 link -I "$jar" --manifest AndroidManifest.xml -A "$sandbox/assets" -0 mp4 -o "$sandbox/base.apk"
zip -qj "$sandbox/base.apk" "$sandbox/classes.dex"
zipalign -f 4 "$sandbox/base.apk" "$sandbox/aligned.apk"

keystore="$output/.atmos-public-probe.jks"
if [[ ! -f "$keystore" ]]; then
    keytool -genkeypair -keystore "$keystore" -storepass android -alias probe \
        -keyalg RSA -validity 3650 -dname 'CN=Atmos Public Probe'
fi
apk="$output/AtmosPublicProbe.apk"
apksigner sign --ks "$keystore" --ks-pass pass:android --v4-signing-enabled false \
    --out "$sandbox/AtmosPublicProbe.apk" "$sandbox/aligned.apk"
apksigner verify --verbose "$sandbox/AtmosPublicProbe.apk"
aapt2 dump permissions "$sandbox/AtmosPublicProbe.apk"
mv -f "$sandbox/AtmosPublicProbe.apk" "$apk"
shasum -a 256 "$reference" "$joc" "$aac" "$apk"
