#!/bin/bash
# Lab only. Execute from an ordinary shell with a private per-run directory.
set -euo pipefail
stage=${1:?Private build directory}
target=${2:?Emulator serial or --oppo}
mode=${3:---offline}
case "$mode" in
    --offline|--paced) ;;
    --aaudio|--profiles) [[ "$target" != --oppo ]] || exit 2 ;;
    *) exit 2 ;;
esac
if [[ "$target" == --oppo ]]; then
    serial=$(adb devices -l | awk '$2=="device" && /device:OP627CL1( |$)/ {print $1}')
    [[ -n "$serial" && "$serial" != *$'\n'* ]] || exit 2
    adb_cmd=(adb -s "$serial")
    [[ $("${adb_cmd[@]}" shell getprop ro.product.model) == CPH2841 ]] || exit 2
    audio=$("${adb_cmd[@]}" shell dumpsys audio)
    if [[ "$audio" != *"Actual mode = MODE_NORMAL"* || "$audio" == *"state:started"* ]]; then
        echo 'Audio busy or unknown' >&2
        exit 3
    fi
else
    [[ "$target" =~ ^emulator-[0-9]+$ ]] || exit 2
    adb_cmd=(adb -s "$target")
    [[ $("${adb_cmd[@]}" shell getprop ro.kernel.qemu) == 1 ]] || exit 2
fi
[[ $("${adb_cmd[@]}" shell getprop ro.build.version.sdk) == 37 ]] || exit 2
[[ $("${adb_cmd[@]}" shell id -u) == 2000 ]] || exit 2
[[ $("${adb_cmd[@]}" shell getenforce) == Enforcing ]] || exit 2
remote=$("${adb_cmd[@]}" shell mktemp -d /data/local/tmp/spatial.XXXXXX)
[[ "$remote" =~ ^/data/local/tmp/spatial[.][a-zA-Z0-9]+$ ]] || exit 2
cleanup() {
    "${adb_cmd[@]}" shell "rm -rf '$remote' && test ! -e '$remote'"
}
trap cleanup EXIT
files=("$stage/spatial-client" "$stage/spatial-service" "$stage"/*.so)
if [[ "$mode" != --offline ]]; then
    files=("$stage/spatial-live" "$stage/spatial-client" "$stage/spatial-service" "$stage"/android.*-ndk.so)
elif [[ -f "$stage/libswspatializeraidl.so" ]]; then
    files+=("$stage/dax-default-spatializer.xml")
fi
"${adb_cmd[@]}" push "${files[@]}" "$remote/" >/dev/null
"${adb_cmd[@]}" shell "cd $remote && sh -s -- $mode" <<'ANDROID'
set -eu
export LD_LIBRARY_PATH=$PWD
if test "$1" != --offline; then
    chmod 755 spatial-live spatial-service
    if test "$1" = --profiles; then
        chmod 755 spatial-client
        timeout 45 ./spatial-client profiles
        for nc in 2 12; do
            cmp "profile-$nc-0.raw" "profile-$nc-1.raw"
            for id in 0 1 2 3; do
                test "$(stat -c %s "profile-$nc-$id.raw")" = 2304000
            done
            for pair in '0 2' '0 3' '2 3'; do
                set -- $pair
                if cmp -s "profile-$nc-$1.raw" "profile-$nc-$2.raw"; then exit 8; fi
            done
        done
        sha256sum profile-*.raw
        for layout in stereo multichannel; do
            for id in 0 1 2 3; do
                for mode in aaudio aaudio-disconnect; do
                    echo "layout=$layout profile=$id mode=$mode"
                    timeout 12 ./spatial-live "$layout" "$mode" "$id"
                done
            done
        done
        exit 0
    fi
    modes='paced disconnect'
    if test "$1" = --aaudio; then modes='aaudio aaudio-disconnect'; fi
    for layout in stereo multichannel; do
        for testmode in $modes; do
            echo "layout=$layout mode=$testmode"
            timeout 12 ./spatial-live "$layout" "$testmode"
        done
    done
    exit 0
fi
chmod 755 spatial-client spatial-service
backends='reference reference'
if test -f libswspatializeraidl.so; then
    backends="$backends 0 1 2 3"
cat > catalog.xml <<XML
<catalog xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
<system systemId="/vendor/etc/dolby/dax-default-spatializer.xml" uri="file://$PWD/dax-default-spatializer.xml"/>
</catalog>
XML
    export XML_CATALOG_FILES=$PWD/catalog.xml
fi
timeout 12 ./spatial-client lifecycle
for layout in stereo multichannel; do
    for backend in $backends; do
        echo "layout=$layout request=$backend"
        timeout 12 ./spatial-client "$backend" "$layout" > result.txt || { cat result.txt; exit 1; }
        cat result.txt
        grep -qx complete result.txt
        server=$(sed -n 's/^service_pid=\([0-9]*\) .*/\1/p' result.txt)
        client=$(sed -n 's/^client_pid=\([0-9]*\) remote=1 .*/\1/p' result.txt)
        test -n "$server" && test -n "$client" && test "$server" != "$client" || exit 7
        test "$(stat -c %s mix.raw)" = 2304000
        sha256sum mix.raw
        if test "$backend" = reference; then
            if test -f "$layout.reference"; then
                cmp mix.raw "$layout.reference"
            else
                cp mix.raw "$layout.reference"
            fi
        fi
    done
done
ANDROID
