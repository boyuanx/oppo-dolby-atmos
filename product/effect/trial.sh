#!/system/bin/sh
# One boot only. Run from the KernelSU master mount namespace on the pinned test phone.
set -eu
export PATH=/system/bin
fx=/vendor/lib64/soundfx
stock=libdynamicsprocessingaidl.so
tree=1463c14ee6de949dfab824d15455da6ed43c53e3147a4c253c27529f1b07a6e3
original=a4f149f9086e8af7407746d2317f187ab77952465d8805ad9c9e3083ab4875a4
digest() { sha256sum "$1" | cut -d' ' -f1; }
tree_digest() { (cd "$1"; sha256sum *.so | sha256sum | cut -d' ' -f1); }
mounted() { grep -q " $1 " /proc/self/mountinfo; }
idle() {
    registry=$(timeout 5 dumpsys telephony.registry) || return 1
    calls=$(echo "$registry" | grep 'mCallState=') || return 1
    echo "$calls" | awk 'NF && $1!="mCallState=0"{bad=1} END {exit(!NR || bad)}' || return 1
    audio=$(timeout 6 dumpsys audio) || return 1
    echo "$audio" | grep -q 'mAudioModeOwner: AudioModeInfo\[mMode=0, mPid=0,' || return 1
    echo "$audio" | grep -q 'AudioPlaybackConfiguration piid:.*state:started' && return 1
    flinger=$(timeout 6 dumpsys media.audio_flinger) || return 1
    echo "$flinger" | awk '
        /^- (Output|Input) thread / {history=1}
        /^Output thread / {
            if (outputs && summaries != 1) bad=1
            history=0; outputs++; summaries=0
        }
        /^(Input|Record|Mmap|MMAP) thread / {bad=1}
        !history && /^[[:space:]]*[0-9]+[[:space:]]+Tracks/ {
            if (!outputs) bad=1
            summaries++
            if ($0 !~ /^ +0 Tracks *$/ && $0 !~ /^ +[0-9]+ Tracks of which 0 are active *$/) bad=1
        }
        END {exit(bad || !outputs || summaries != 1)}'
}
verify() {
    [ "$(getprop init.svc.audioserver)" = running ] &&
    [ "$(getprop init.svc.vendor.audio-hal-aidl)" = running ] &&
    [ "$(pidof audioserver)" != "$old" ] &&
    [ "$(pidof audiohalservice.qti)" != "$hal" ] &&
    grep -Fq "$fx/$1" "/proc/$(pidof audiohalservice.qti)/maps" &&
    flinger=$(timeout 5 dumpsys media.audio_flinger) &&
    echo "$flinger" | grep '^Output thread ' >/dev/null
}
restart() {
    old=$(pidof audioserver || true)
    hal=$(pidof audiohalservice.qti || true)
    setprop ctl.restart audioserver || return 1
    for _ in 1 2 3 4 5 6 7 8 9 10 11 12; do
        sleep 1
        if verify "$1"; then
            new=$(pidof audioserver)
            sleep 3
            verify "$1" && [ "$(pidof audioserver)" = "$new" ] && return 0
        fi
    done
    return 1
}
case "$(getprop ro.build.display.id)" in CPH2841_17.*) ;; *) exit 1 ;; esac
namespace=$(readlink /proc/self/ns/mnt)
[ -n "$namespace" ] && [ "$namespace" = "$(readlink /proc/1/ns/mnt)" ] || exit 1
[ "$(getenforce)" = Enforcing ]
pro=/data/adb/atmos-studio-trial
lab=libatmoseqlab.so
config=/odm/etc/audio_effects_config.xml
cfgsha=52118a780a5cec614e1d806d6305d7fbceb6d45d723b14971437ad755251c290
labsha=c88e5933d7f6ddf51d1e6dd892fa1b6717a4064f47866806d311d11d3f2ea42e
protree=d8d7a2bbd447e07265161a9636eeb31ace2380ceb0d43be331d1eb525b97d680
procfg=a30de80e062998d4b25db6690800be173a28c3987a8d5604971f7469d7316282
pro_rollback() {
    trap - EXIT HUP INT TERM
    if mounted "$config"; then
        [ "$config" -ef "$pro/config.xml" ] || return 1
        umount -l "$config" || return 1
    fi
    if [ -e "$fx/$lab" ]; then
        [ "$fx/$lab" -ef "$pro/fx/$lab" ] || return 1
        umount -l "$fx" || return 1
    fi
    [ "$(tree_digest "$fx")" = "$tree" ] || return 1
    [ "$(digest "$config")" = "$cfgsha" ] || return 1
    if mounted "$pro"; then umount -l "$pro" || return 1; fi
    rmdir "$pro" 2>/dev/null || true
    if [ "$changed" = 1 ]; then restart "$stock" || return 1; fi
    echo stock-restored
}
pro_verify() {
    mounted "$pro" && mounted "$fx" && mounted "$config" &&
    [ "$config" -ef "$pro/config.xml" ] &&
    [ "$fx/$lab" -ef "$pro/fx/$lab" ] &&
    [ "$(digest "$fx/$lab")" = "$labsha" ] &&
    [ "$(digest "$fx/$stock")" = "$original" ] &&
    [ "$(tree_digest "$fx")" = "$protree" ] &&
    [ "$(digest "$config")" = "$procfg" ] &&
    verify "$lab" && verify "$stock"
}
module_ready() {
    [ -z "$module" ] || {
        [ "$(getprop sys.boot_completed)" = 1 ] &&
        [ -f "$module/skip_mount" ] &&
        [ ! -e "$module/disable" ] && [ ! -e "$module/remove" ] && [ ! -e "$module/update" ]
    }
}
hal_ready() {
    audiohal=$(pidof audiohalservice.qti) &&
    [ "$namespace" = "$(readlink /proc/"$audiohal"/ns/mnt)" ] &&
    [ "$(digest /vendor/lib64/android.hardware.audio.effect-V3-ndk.so)" = f1544cb682f98cb1944379004038f891a7a27000e23bd23838d69016c9dffa8a ]
}
workspace_ready() {
    # A full reboot clears the tmpfs but can leave its empty mount directory.
    if [ -n "$module" ] && [ -d "$pro" ] && [ ! -L "$pro" ]; then
        ! mounted "$pro" && rmdir "$pro" || return 1
    fi
    [ ! -e "$pro" ] && [ ! -L "$pro" ]
}
pro_trial() {
    src=${module:-/data/local/tmp/atmos-studio-024}
    hal_ready
    [ "$(tree_digest "$fx")" = "$tree" ]
    [ "$(digest "$config")" = "$cfgsha" ]
    [ "$(digest "$src/$lab")" = "$labsha" ]
    ! mounted "$fx" || exit 1
    ! mounted "$config" || exit 1
    workspace_ready
    idle || { echo audio-busy; exit 1; }
    echo checks-passed
    [ "$1" = activate ] || return 0
    changed=0
    mkdir -m 700 "$pro"
    trap 'pro_rollback || echo rollback-failed' EXIT
    trap 'exit 1' HUP INT TERM
    mount -t tmpfs -o size=16m,mode=0700,nosuid,nodev tmpfs "$pro"
    mkdir -m 755 "$pro/fx"
    cp "$fx"/*.so "$pro/fx/"
    [ "$(tree_digest "$pro/fx")" = "$tree" ]
    cp "$src/$lab" "$pro/fx/"
    [ "$(digest "$pro/fx/$lab")" = "$labsha" ]
    sed '/<libraries>/a\
        <library name="atmos_eq" path="libatmoseqlab.so"/>
        /<effects>/a\
        <effect name="atmos_eq" library="atmos_eq" uuid="779c2e01-befa-4cd6-aa01-41efab51c931" type="779c2e00-befa-4cd6-aa01-41efab51c931"/>
    ' "$config" > "$pro/config.xml"
    [ "$(digest "$pro/config.xml")" = "$procfg" ]
    [ "$(tree_digest "$pro/fx")" = "$protree" ]
    chmod 644 "$pro/config.xml" "$pro/fx"/*.so
    chcon u:object_r:vendor_configs_file:s0 "$pro/config.xml"
    chcon u:object_r:vendor_file:s0 "$pro/fx" "$pro/fx"/*.so
    mount -o remount,ro,nosuid,nodev "$pro"
    idle || { echo audio-busy; exit 1; }
    module_ready || { echo module-gate-closed; exit 1; }
    mount --bind "$pro/fx" "$fx"
    mount --bind "$pro/config.xml" "$config"
    [ "$config" -ef "$pro/config.xml" ]
    [ "$fx/$lab" -ef "$pro/fx/$lab" ]
    changed=1
    restart "$lab"
    verify "$stock"
    trap - EXIT HUP INT TERM
    echo running
}
module=
old=''
hal=''
case "${1:-check}" in
    verify)
        pro_verify
        echo verified
        exit 0 ;;
    module-activate)
        module=${0%/*}
        module_ready || { echo module-gate-closed; exit 1; }
        [ "$(digest "$module/$lab")" = "$labsha" ]
        hal_ready
        if pro_verify; then echo already-active; exit 0; fi
        pro_trial activate
        exit 0 ;;
    check|activate) pro_trial "${1:-check}"; exit 0 ;;
    rollback)
        mounted "$pro"
        if pidof audioserver >/dev/null && pidof audiohalservice.qti >/dev/null; then
            idle || { echo audio-busy; exit 1; }
        fi
        changed=1
        pro_rollback
        exit $? ;;
    *) exit 2 ;;
esac
