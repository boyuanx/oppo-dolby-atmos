#!/system/bin/sh
# One-boot lab trial. Run from the KernelSU master mount namespace.
#
# Prepare /data/local/tmp/atmos-spatializer-trial-src with patch_vendor.py.
# The script temporarily layers a soundfx directory, ODM dolby tuning and an
# edited audio_effects_config over the current mounts. It does not edit the
# read-only vendor or ODM images.
set -eu
export PATH=/system/bin
fx=/vendor/lib64/soundfx
config=/odm/etc/audio_effects_config.xml
dolby=/odm/etc/dolby
src=/data/local/tmp/atmos-spatializer-trial-src
pro=/data/adb/atmos-spatializer-trial
lib=libswspatializeraidl.so
stock=libdynamicsprocessingaidl.so
needed="libswspatializeraidl.so libdapparamstorage.so libspatializerparamstorage.so libdlbpreg.so libdmshal.so vendor.dolby.dms-V1-ndk.so vendor.dolby.hardware.dms@2.0.so dax-default-spatializer.xml"
digest() { sha256sum "$1" | cut -d' ' -f1; }
tree_digest() { (cd "$1"; sha256sum *.so | sha256sum | cut -d' ' -f1); }
mounted() { grep -q " $1 " /proc/self/mountinfo; }
idle() {
    calls=$(timeout 5 dumpsys telephony.registry | grep 'mCallState=') || return 1
    echo "$calls" | awk 'NF && $1!="mCallState=0"{bad=1} END {exit(!NR || bad)}' || return 1
    audio=$(timeout 6 dumpsys audio) || return 1
    echo "$audio" | grep -q 'mAudioModeOwner: AudioModeInfo\[mMode=0, mPid=0,' || return 1
    echo "$audio" | grep -q 'AudioPlaybackConfiguration piid:.*state:started' && return 1
    flinger=$(timeout 6 dumpsys media.audio_flinger) || return 1
    echo "$flinger" | awk '
        /^- (Output|Input) thread / {history=1}
        /^Output thread / {history=0; outputs++}
        /^(Input|Record|Mmap|MMAP) thread / {bad=1}
        !history && /^ +[0-9]+ Tracks/ {
            summaries++
            if ($0 !~ /^ +0 Tracks *$/ && $0 !~ /^ +[0-9]+ Tracks of which 0 are active *$/) bad=1
        }
        END {exit(bad || !outputs || summaries != outputs)}'
}
verify() {
    [ "$(getprop init.svc.audioserver)" = running ] &&
    [ "$(getprop init.svc.vendor.audio-hal-aidl)" = running ] &&
    [ "$(pidof audioserver)" != "$old" ] &&
    [ "$(pidof audiohalservice.qti)" != "$hal" ] &&
    grep -Fq "$fx/$1" "/proc/$(pidof audiohalservice.qti)/maps" &&
    timeout 5 dumpsys media.audio_flinger | grep '^Output thread ' >/dev/null
}
restart() {
    old=$(pidof audioserver || true)
    hal=$(pidof audiohalservice.qti || true)
    setprop ctl.restart audioserver || return 1
    for i in 1 2 3 4 5 6 7 8 9 10 11 12; do
        sleep 1
        if verify "$1"; then
            new=$(pidof audioserver)
            sleep 3
            verify "$1" && [ "$(pidof audioserver)" = "$new" ] && return 0
        fi
    done
    return 1
}
effect_loaded() {
    timeout 5 dumpsys media.audio_flinger |
        grep -Fq -- '- UUID: ccd4cf09-a79d-46c2-9aae-06a1698d6c8f'
}
pro_rollback() {
    trap - EXIT HUP INT TERM
    if mounted "$dolby" && [ "$dolby" -ef "$pro/dolby" ]; then umount -l "$dolby" || return 1; fi
    if mounted "$config" && [ "$config" -ef "$pro/config.xml" ]; then umount -l "$config" || return 1; fi
    if mounted "$fx" && [ "$fx" -ef "$pro/fx" ]; then umount -l "$fx" || return 1; fi
    if mounted "$pro"; then umount -l "$pro" || return 1; fi
    rmdir "$pro" 2>/dev/null || true
    if [ "${changed:-0}" = 1 ]; then restart "$stock" || return 1; fi
    echo stock-restored
}
source_ready() {
    for name in $needed; do [ -f "$src/$name" ] || return 1; done
    [ "$(digest "$src/dax-default-spatializer.xml")" = 0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2 ]
}
activate() {
    [ "$(getprop ro.build.display.id)" = 'CPH2841_17.0.1.200(EX01)' ]
    [ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ]
    [ "$(getenforce)" = Enforcing ]
    source_ready || { echo source-not-ready; exit 1; }
    [ -f "$config" ] && [ -d "$fx" ] && [ -d "$dolby" ]
    idle || { echo audio-busy; exit 1; }
    [ ! -e "$pro" ] && [ ! -L "$pro" ] || exit 1
    cat > /data/local/tmp/atmos-spatializer-trial.before <<EOF
$(tree_digest "$fx") $(digest "$config")
EOF
    changed=0
    mkdir -m 700 "$pro"
    trap 'pro_rollback || echo rollback-failed' EXIT
    trap 'exit 1' HUP INT TERM
    mount -t tmpfs -o size=32m,mode=0700,nosuid,nodev tmpfs "$pro"
    mkdir -m 755 "$pro/fx" "$pro/dolby"
    cp "$fx"/*.so "$pro/fx/"
    cp "$src"/*.so "$pro/fx/"
    cp -R "$dolby"/. "$pro/dolby/"
    cp "$src/dax-default-spatializer.xml" "$pro/dolby/"
    sed -e 's#<library name="spatializersw" path="libOplusSpatializerAidl.so"/>#<library name="spatializersw" path="libswspatializeraidl.so"/>#' \
        -e 's#<effect name="spatializer" library="spatializersw" uuid="de4d6aaf-4e9d-473d-8168-4ce92d50a637"/>#<effect name="spatializer" library="spatializersw" uuid="ccd4cf09-a79d-46c2-9aae-06a1698d6c8f"/>#' \
        "$config" > "$pro/config.xml"
    grep -q 'libswspatializeraidl.so' "$pro/config.xml"
    grep -q 'ccd4cf09-a79d-46c2-9aae-06a1698d6c8f' "$pro/config.xml"
    if grep -q 'de4d6aaf-4e9d-473d-8168-4ce92d50a637' "$pro/config.xml"; then
        echo stock-spatializer-present
        exit 1
    fi
    chmod 644 "$pro/config.xml" "$pro/fx"/*.so "$pro/dolby" "$pro/dolby"/*
    chcon u:object_r:vendor_configs_file:s0 "$pro/config.xml" "$pro/dolby" "$pro/dolby"/*
    chcon u:object_r:vendor_file:s0 "$pro/fx" "$pro/fx"/*.so
    idle || { echo audio-busy; exit 1; }
    mount --bind "$pro/fx" "$fx"
    mount --bind "$pro/config.xml" "$config"
    mount --bind "$pro/dolby" "$dolby"
    [ "$fx" -ef "$pro/fx" ] && [ "$config" -ef "$pro/config.xml" ] && [ "$dolby" -ef "$pro/dolby" ]
    changed=1
    restart "$lib" || { echo restart-failed; exit 1; }
    if ! effect_loaded; then
        echo spatializer-not-registered
        timeout 5 dumpsys media.audio_flinger | grep -E 'Effect ID|UUID:|TYPE:|name:' | head -40
        exit 1
    fi
    trap - EXIT HUP INT TERM
    echo running
}
case "${1:-check}" in
    verify)
        [ "$config" -ef "$pro/config.xml" ] &&
        [ "$fx/$lib" -ef "$pro/fx/$lib" ] &&
        [ "$dolby/dax-default-spatializer.xml" -ef "$pro/dolby/dax-default-spatializer.xml" ] &&
        effect_loaded &&
        echo verified || exit 1 ;;
    check|activate)
        if [ "${1:-check}" = check ]; then
            [ "$(getprop ro.build.display.id)" = 'CPH2841_17.0.1.200(EX01)' ]
            [ "$(readlink /proc/self/ns/mnt)" = "$(readlink /proc/1/ns/mnt)" ]
            [ "$(getenforce)" = Enforcing ]
            source_ready || { echo source-not-ready; exit 1; }
            idle || { echo audio-busy; exit 1; }
            echo checks-passed
        else
            activate
        fi ;;
    rollback)
        mounted "$pro" || { echo no-trial; exit 1; }
        changed=1
        pro_rollback ;;
    *) exit 2 ;;
esac
