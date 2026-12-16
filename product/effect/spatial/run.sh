#!/bin/bash
# Lab only. Execute from an ordinary shell with a private per-run directory.
set -euo pipefail
stage=${1:?Private build directory}
target=${2:?Emulator serial or --oppo}
mode=${3:---offline}
case "$mode" in
    --offline|--paced) ;;
    --aaudio|--profiles) [[ "$target" != --oppo ]] || exit 2 ;;
    --vendor-profiles|--vendor-live|--model-live|--parallel|--stock-return|--limited-return|--dual-return|--endpoint-return) ;;
    --two-bursts) [[ "$target" != --oppo ]] || exit 2 ;;
    *) exit 2 ;;
esac
experiment=$mode
if [[ "$mode" == --two-bursts || "$mode" == --parallel || "$mode" == --*-return || "$mode" == --vendor-live ]]; then
    mode=--vendor-profiles
fi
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
    files=("$stage/spatial-live" "$stage/spatial-client" "$stage/spatial-service")
    if [[ "$mode" == --vendor-profiles ]]; then
        [[ -f "$stage/libswspatializeraidl.so" ]] || exit 2
        # The vendor libaudioutils predates the platform AAudio client's symbol.
        for f in "$stage"/*.so; do
            [[ "${f##*/}" == libaudioutils.so ]] || files+=("$f")
        done
        files+=("$stage/dax-default-spatializer.xml")
        if [[ "$experiment" == --*-return ]]; then
            [[ $(wc -c < "$stage/stock.f32") -eq 1155840 ]] || exit 2
            files+=("$stage/stock.f32")
            if [[ "$experiment" == --endpoint-return ]]; then
                files+=("$stage/spatial-endpoint")
            fi
            if [[ "$experiment" == --dual-return || "$experiment" == --endpoint-return ]]; then
                files+=("${STOCK:?Stock lab directory}"/{libOplusSpatializerAidl.so,liboplus_audiox.so,libMNN.so,libc++_shared.so})
            fi
        fi
    else
        files+=("$stage"/android.*-ndk.so)
    fi
elif [[ -f "$stage/libswspatializeraidl.so" ]]; then
    files+=("$stage/dax-default-spatializer.xml")
fi
if [[ "$target" == --oppo && "$experiment" == --*-live ]]; then
    files+=("$(dirname "$0")/live_idle.sh")
fi
"${adb_cmd[@]}" push "${files[@]}" "$remote/" >/dev/null
"${adb_cmd[@]}" shell "cd $remote && sh -s -- $mode $target $experiment" <<'ANDROID'
set -eu
if test "$3" = --two-bursts; then export SPATIAL_TWO_BURSTS=1; fi
if test "$3" = --parallel; then export SPATIAL_PARALLEL=1; fi
if test "$3" = --stock-return; then export SPATIAL_PARALLEL=stock; fi
if test "$3" = --limited-return; then export SPATIAL_PARALLEL=limited; fi
if test "$3" = --dual-return; then export SPATIAL_PARALLEL=dual; fi
check_live() {
    if test "$1" = --oppo; then
        # Run platform diagnostics without any libraries from the test stage.
        env -u LD_LIBRARY_PATH -u XML_CATALOG_FILES sh ./live_idle.sh || {
            echo 'Need an idle Oppo with the speaker selected at media volume zero' >&2
            exit 3
        }
    fi
}
export LD_LIBRARY_PATH=$PWD
if test "$1" != --offline; then
    chmod 755 spatial-live spatial-service
    if test "$1" = --vendor-profiles; then
        cat > catalog.xml <<XML
<catalog xmlns="urn:oasis:names:tc:entity:xmlns:xml:catalog">
<system systemId="/vendor/etc/dolby/dax-default-spatializer.xml" uri="file://$PWD/dax-default-spatializer.xml"/>
</catalog>
XML
        export XML_CATALOG_FILES=$PWD/catalog.xml
        if test "$3" = --endpoint-return; then
            chmod 755 spatial-endpoint
            for id in 0 1 2 3; do
                for testmode in paced disconnect; do
                    echo "profile=$id endpoint=$testmode"
                    timeout 15 ./spatial-endpoint "$id" "$testmode"
                done
            done
            exit 0
        fi
        modes='aaudio aaudio-disconnect'
        if test "$2" = --oppo; then
            if test "$3" = --vendor-live; then modes='aaudio-silent'; else modes='paced disconnect'; fi
        fi
        layouts='stereo multichannel'
        if test -n "${SPATIAL_PARALLEL:-}" && test "$SPATIAL_PARALLEL" != 1; then layouts=multichannel; fi
        for layout in $layouts; do
            for id in 0 1 2 3; do
                for testmode in $modes; do
                    if test "$3" = --vendor-live; then check_live "$2"; fi
                    echo "layout=$layout profile=$id mode=$testmode backend=vendor"
                    env SPATIAL_BACKEND=vendor timeout 15 ./spatial-live "$layout" "$testmode" "$id"
                done
            done
        done
        exit 0
    fi
    if test "$1" = --model-live; then
        for layout in stereo multichannel; do
            for id in 0 1 2 3; do
                check_live "$2"
                echo "layout=$layout profile=$id mode=aaudio-silent backend=reference"
                env SPATIAL_BACKEND=reference timeout 15 ./spatial-live "$layout" aaudio-silent "$id"
            done
        done
        exit 0
    fi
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
        hash=$(sha256sum mix.raw | awk '{print $1}')
        if test "$backend" = reference; then
            if test -f "$layout.reference"; then
                cmp mix.raw "$layout.reference"
            else
                cp mix.raw "$layout.reference"
            fi
        else
            case "$layout:$backend" in
                stereo:0|stereo:1) want=85db23bae59e47eda8cdcdc850cfc4786be7e4b909b6bdf191ac622fcbbf24bf ;;
                stereo:2) want=e52c9c5477426ce1591d7560ef8383fa650f2e7c3bdc021df3670da4ca570a99 ;;
                stereo:3) want=60d009e1f5f9bc5ec26d9ccf8ab1b3b6db64791eeb521a9a61506bc8d6a9e226 ;;
                multichannel:0|multichannel:1) want=314f58329af3383b0068ff26de4d1249ef79cbfd5153ac9c4851305fbf30714e ;;
                multichannel:2) want=acd8181f72d581d8136b5989c475b5a43c72423ec87feedfd704d98c09596112 ;;
                multichannel:3) want=b5d26f8f650c834c94c8b035a09aff27327243a41e8972f0c7ce9d05a5afc038 ;;
                *) exit 8 ;;
            esac
            test "$hash" = "$want"
        fi
    done
done
ANDROID
