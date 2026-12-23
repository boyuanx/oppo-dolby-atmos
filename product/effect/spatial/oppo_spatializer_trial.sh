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
stock=/odm/lib64/soundfx/libOplusSpatializerAidl.so
# The ADB shell cannot write here, so it cannot redirect this root write.
before=/data/adb/atmos-spatializer-trial.before
needed="libswspatializeraidl.so libdapparamstorage.so libspatializerparamstorage.so libdlbpreg.so libdmshal.so vendor.dolby.dms-V1-ndk.so vendor.dolby.hardware.dms@2.0.so dax-default-spatializer.xml"
digest() {
    sum=$(sha256sum "$1") || return 1
    sum=${sum%% *}
    [ "${#sum}" = 64 ] && echo "$sum"
}
# Include unrelated files in the snapshot and copy. Never follow links or
# special files while building the root-owned overlay.
tree_digest() (
    cd "$1" || exit 1
    unsafe=$(find . ! -type d ! -type f) || exit 1
    [ -z "$unsafe" ] || exit 1
    hashes=$(find . -type f -exec sha256sum {} +) || exit 1
    sorted=$(printf '%s\n' "$hashes" | sort) || exit 1
    printf '%s\n' "$sorted" | digest -
)
mountinfo=/proc/self/mountinfo
mounted() { grep -q " $1 " "$mountinfo"; }
lock_trial() {
    exec 9>>"$pro.lock"
    # Android mksh closes the saved descriptor across exec.
    flock -n 0 <&9 || { echo trial-busy; return 1; }
}
# Every caller runs before the first mount. The module relies on this marker to
# tell a harmless refusal from an attempt that needs recovery.
refuse() {
    if [ -n "${1:-}" ]; then echo "$1"; fi
    # An overlay from an earlier attempt still needs rollback or a reboot.
    if mounted "$pro"; then echo overlay-present; else echo refused-before-mount; fi
    exit 1
}
platform() {
    case "$(getprop ro.build.display.id)" in CPH2841_17.*|PMA110_17.*) ;; *) return 1 ;; esac
    namespace=$(readlink /proc/self/ns/mnt) && [ -n "$namespace" ] &&
    [ "$namespace" = "$(readlink /proc/1/ns/mnt)" ] &&
    [ "$(getenforce)" = Enforcing ]
}
snapshot() {
    tree=$(tree_digest "${1:-$fx}") && xml=$(digest "${2:-$config}") &&
    tuning=$(tree_digest "${3:-$dolby}") && echo "$tree $xml $tuning"
}
# Replace just the active stock registration. Refuse duplicates, competing
# names/UUIDs and XML layouts we cannot edit unambiguously.
patched_config() {
    awk -v lib="$lib" '
        BEGIN {
            old="de4d6aaf-4e9d-473d-8168-4ce92d50a637"
            new="ccd4cf09-a79d-46c2-9aae-06a1698d6c8f"
        }
        {
            line=$0
            while (comment || index(line,"<!--")) {
                if (comment) {
                    end=index(line,"-->")
                    if (!end) { line=""; break }
                    line=substr(line,end+3)
                    comment=0
                } else {
                    start=index(line,"<!--")
                    rest=substr(line,start+4)
                    end=index(rest,"-->")
                    line=substr(line,1,start-1)
                    if (!end) { comment=1; break }
                    line=line substr(rest,end+3)
                }
            }
            if (line ~ /<!/) exit 1
            gsub(/[[:space:]]+/, " ", line)
            gsub(/^[[:space:]]+|[[:space:]]+$/, "", line)
            gsub(/[[:space:]]*=[[:space:]]*/, "=", line)
            gsub(/\047/, "\"", line)
            if (index(tolower(line),new) || index(line,lib)) exit 1
            if (line ~ /^<audio_effects_conf /) {
                if (line !~ / version="2[.]0"/ || root++) exit 1
            }
            if (line == "</audio_effects_conf>" && (section || endroot++)) exit 1
            if (line == "<libraries>" || line == "<effects>") {
                if (!root || endroot || section || seen[line]++) exit 1
                section=line
            } else if (line == "</libraries>" || line == "</effects>") {
                if (line != "</" substr(section,2)) exit 1
                section=""
            } else if (line ~ /<\/?(libraries|effects)[[:space:]>]/) exit 1
            if (line ~ /"spatializersw"|"spatializer"|libOplusSpatializerAidl[.]so/ || index(tolower(line),old)) {
                if ($0 ~ /<!--|-->/ || line ~ /<.*</ || line !~ /\/>$/) exit 1
                if (section == "<libraries>" && line ~ /^<library / && line ~ / name="spatializersw"/ &&
                        line ~ / path="libOplusSpatializerAidl[.]so"/) {
                    if (++libs != 1 || sub(/libOplusSpatializerAidl[.]so/,lib) != 1) exit 1
                } else if (section == "<effects>" && line ~ /^<effect / && line ~ / name="spatializer"/ &&
                        line ~ / library="spatializersw"/ && index(line," uuid=\"" old "\"")) {
                    if (++effects != 1 || sub(old,new) != 1) exit 1
                } else exit 1
            }
            print
        }
        END {if (comment || section || root!=1 || endroot!=1 || libs!=1 || effects!=1) exit 1}
    ' "$config"
}
host_ready() {
    audiohal=$(pidof audiohalservice.qti) &&
    [ "$namespace" = "$(readlink /proc/"$audiohal"/ns/mnt)" ] &&
    [ -s "$stock" ] &&
    awk -v lib="$stock" '$NF == lib { found=1 } END { exit !found }' "/proc/$audiohal/maps" || return 1
    for name in $needed; do
        case "$name" in
            *.so) [ ! -e "$fx/$name" ] && [ ! -L "$fx/$name" ] || return 1 ;;
        esac
    done
    edited=$(patched_config) || return 1
    [ -z "${module:-}" ] || "$module/compat" effects "$module" /vendor/lib64
}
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
        !history && /^ +[0-9]+ Tracks/ {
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
    grep -Fq "$1" "/proc/$(pidof audiohalservice.qti)/maps" &&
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
effect_loaded() {
    dump=$(timeout 5 dumpsys media.audio_flinger) || return 1
    echo "$dump" | grep -Fq -- "- UUID: $1"
}
baseline_matches() (
    [ -n "$1" ] || exit 1
    if [ "${#1}" = 129 ]; then
        # A still-mounted trial from the previous release recorded two sums.
        cd "$fx" || exit 1
        files=$(sha256sum *.so) || exit 1
        tree=$(printf '%s\n' "$files" | digest -) && xml=$(digest "$config") &&
        [ "$tree $xml" = "$1" ]
    else
        [ "$(snapshot)" = "$1" ]
    fi
)
stock_ready() {
    # The tested firmware has no separate ODM tuning mount.
    awk -v pro="$pro" -v tuning="$dolby" '
        $5 == pro || $5 == tuning { bad=1 }
        END { exit (!NR || bad) }' "$mountinfo" &&
    baseline_matches "$1" &&
    effect_loaded de4d6aaf-4e9d-473d-8168-4ce92d50a637
}
tuning_permissions() {
    # The audio HAL must traverse the overlay, including the stock display subtree.
    chmod 755 "$pro/dolby" &&
    for entry in "$pro/dolby"/*; do
        if [ -d "$entry" ]; then chmod 755 "$entry" || return 1; fi
    done &&
    find "$pro/dolby" -type f -exec chmod 644 {} +
}
bindings_ready() {
    [ "$config" -ef "$pro/config.xml" ] &&
    [ "$fx" -ef "$pro/fx" ] &&
    [ "$dolby" -ef "$pro/dolby" ] &&
    [ "$fx/$lib" -ef "$pro/fx/$lib" ] &&
    [ "$dolby/dax-default-spatializer.xml" -ef "$pro/dolby/dax-default-spatializer.xml" ] &&
    [ "$(stat -c %a "$dolby")" = 755 ] &&
    [ "$(stat -c %a "$dolby/dax-default-spatializer.xml")" = 644 ]
}
trial_ready() {
    bindings_ready && [ -s "$pro/after" ] && expected=$(cat "$pro/after") && [ -n "$expected" ] &&
    [ "$(snapshot)" = "$expected" ] && effect_loaded ccd4cf09-a79d-46c2-9aae-06a1698d6c8f
}
load_manifest() { manifest=$(cat "$src/SHA256SUMS") && [ -n "$manifest" ]; }
listed() {
    # Compare file $1 with the entry for $2 in the loaded manifest.
    sum=$(digest "$1") && printf '%s\n' "$manifest" | grep -Fxq "$sum  $2"
}
overlay_current() {
    for name in $needed; do
        case "$name" in
            *.so) listed "$pro/fx/$name" "$name" || return 1 ;;
            *) listed "$pro/dolby/$name" "$name" || return 1 ;;
        esac
    done
}
pro_rollback() {
    trap - EXIT HUP INT TERM
    baseline=$(cat "$pro/before" 2>/dev/null || cat "$before" 2>/dev/null || true)
    if mounted "$dolby" && [ "$dolby" -ef "$pro/dolby" ]; then umount -l "$dolby" || return 1; fi
    if mounted "$config" && [ "$config" -ef "$pro/config.xml" ]; then umount -l "$config" || return 1; fi
    if mounted "$fx" && [ "$fx" -ef "$pro/fx" ]; then umount -l "$fx" || return 1; fi
    if mounted "$pro"; then umount -l "$pro" || return 1; fi
    rmdir "$pro" 2>/dev/null || true
    if [ "${changed:-0}" = 1 ]; then restart "$stock" || return 1; fi
    stock_ready "$baseline" || { echo stock-unverified; return 1; }
    echo stock-restored
}
source_ready() {
    load_manifest || return 1
    for name in $needed; do
        [ -f "$src/$name" ] && listed "$src/$name" "$name" || return 1
    done
    [ "$(digest "$src/dax-default-spatializer.xml")" = 0120f9815b86b764628b7d0f90d60e9bf95464c76bb55e7a37c6b4f26e6164b2 ]
}
activate() {
    platform || refuse unexpected-platform
    lock_trial || refuse
    source_ready || refuse source-not-ready
    [ -f "$config" ] && [ -d "$fx" ] && [ -d "$dolby" ] || refuse missing-stock-files
    idle || refuse audio-busy
    # A reboot drops tmpfs but may leave its empty mount point.
    if [ -d "$pro" ] && [ ! -L "$pro" ] && ! mounted "$pro"; then
        rmdir "$pro" || exit 1
    fi
    # An existing overlay is not a clean refusal. It needs rollback or a reboot.
    [ ! -e "$pro" ] && [ ! -L "$pro" ] || { echo overlay-present; exit 1; }
    baseline=$(snapshot) || refuse stock-unverified
    host_ready || refuse incompatible-effects
    stock_ready "$baseline" || refuse stock-unverified
    echo "$baseline" > "$before"
    changed=0
    mkdir -m 700 "$pro"
    trap 'pro_rollback || echo rollback-failed' EXIT
    trap 'exit 1' HUP INT TERM
    mount -t tmpfs -o size=32m,mode=0700,nosuid,nodev tmpfs "$pro"
    echo "$baseline" > "$pro/before"
    mkdir -m 755 "$pro/fx" "$pro/dolby"
    cp -R "$fx"/. "$pro/fx/"
    cp -R "$dolby"/. "$pro/dolby/"
    [ "$(snapshot "$pro/fx" "$config" "$pro/dolby")" = "$baseline" ]
    for name in $needed; do
        case "$name" in *.so) cp "$src/$name" "$pro/fx/" ;; esac
    done
    cp "$src/dax-default-spatializer.xml" "$pro/dolby/"
    printf '%s\n' "$edited" > "$pro/config.xml"
    config_sha=$(printf '%s\n' "$edited" | digest -)
    [ "$(digest "$pro/config.xml")" = "$config_sha" ]
    # Check the root-owned copies because the manual source stays shell-writable.
    overlay_current || { echo copy-mismatch; exit 1; }
    snapshot "$pro/fx" "$pro/config.xml" "$pro/dolby" > "$pro/after"
    chmod 644 "$pro/config.xml"
    find "$pro/fx" -type d -exec chmod 755 {} +
    find "$pro/fx" -type f -exec chmod 644 {} +
    tuning_permissions
    chcon -R u:object_r:vendor_configs_file:s0 "$pro/config.xml" "$pro/dolby"
    chcon -R u:object_r:vendor_file:s0 "$pro/fx"
    mount -o remount,ro,nosuid,nodev "$pro"
    [ "$(snapshot)" = "$baseline" ]
    idle || { echo audio-busy; exit 1; }
    if [ "${1:-}" = module ]; then
        [ ! -e "$module/disable" ] && [ ! -e "$module/remove" ] &&
        [ ! -e "$module/update" ] || exit 1
    fi
    mount --bind "$pro/fx" "$fx"
    mount --bind "$pro/config.xml" "$config"
    mount --bind "$pro/dolby" "$dolby"
    [ "$fx" -ef "$pro/fx" ] && [ "$config" -ef "$pro/config.xml" ] && [ "$dolby" -ef "$pro/dolby" ] || exit 1
    changed=1
    restart "$fx/$lib" || { echo restart-failed; exit 1; }
    if ! trial_ready; then
        echo spatializer-not-registered
        flinger=$(timeout 5 dumpsys media.audio_flinger) &&
        echo "$flinger" | grep -E 'Effect ID|UUID:|TYPE:|name:' | head -40
        exit 1
    fi
    trap - EXIT HUP INT TERM
    echo running
}
services() {
    server=$(pidof audioserver 2>/dev/null) && halservice=$(pidof audiohalservice.qti 2>/dev/null) &&
    [ -n "$server" ] && [ -n "$halservice" ] && echo "$server $halservice"
}
healthy() {
    # Effects load when the services start, so skip the AudioFlinger dump while
    # both processes are the ones last checked. Every tenth pass is a full check.
    current=$(services) || current=
    if [ -n "$current" ] && [ "$current" = "$checked" ] && [ "$skipped" -lt 9 ]; then
        skipped=$((skipped + 1))
        bindings_ready
        return
    fi
    checked=
    trial_ready || return 1
    checked=$current
    skipped=0
}
guard() {
    platform && mounted "$pro" || { echo no-trial; exit 1; }
    # Pin this tmpfs so an old monitor cannot follow a later activation.
    cd "$pro"
    [ -f ./before ] || { echo missing-baseline; exit 1; }
    failures=0
    checked=
    skipped=0
    delay=5
    while [ . -ef "$pro" ] && mounted "$pro"; do
        if healthy; then
            failures=0
            delay=5
        else
            checked=
            failures=$((failures + 1))
            if [ "$failures" -ge 3 ]; then
                if trial_ready; then
                    failures=0
                elif idle; then
                    lock_trial || exit 1
                    platform && mounted "$pro" && [ . -ef "$pro" ] || exit 1
                    changed=1
                    pro_rollback
                    return
                else
                    echo recovery-deferred-audio-busy-or-unknown
                    sleep "$delay"
                    # Each retry runs several dumps. Settle at one a minute.
                    delay=$((delay * 2))
                    if [ "$delay" -gt 60 ]; then delay=60; fi
                    continue
                fi
            fi
        fi
        if [ "$failures" = 0 ] && [ "${1:-}" = module ]; then sleep 60; else sleep 5; fi
    done
    echo trial-ended
}
module=
case "${1:-check}" in
    module-activate)
        module=${0%/*}
        src=$module/spatial
        [ "$(getprop sys.boot_completed)" = 1 ] || refuse too-early
        activate module ;;
    module-guard) guard module ;;
    guard) guard ;;
    stock)
        platform && stock_ready "$(cat "$before")" && echo stock-verified || {
            echo stock-unverified
            exit 1
        } ;;
    module-verify)
        module=${0%/*}
        src=$module/spatial
        load_manifest || exit 1
        if mounted "$pro" && { [ ! -s "$pro/after" ] || ! overlay_current; }; then
            echo stale-overlay
            exit 1
        fi
        trial_ready && echo verified || exit 1 ;;
    verify)
        trial_ready && echo verified || exit 1 ;;
    check|activate)
        if [ "${1:-check}" = check ]; then
            platform || exit 1
            source_ready || { echo source-not-ready; exit 1; }
            host_ready && stock_ready "$(snapshot)" || { echo incompatible-effects; exit 1; }
            idle || { echo audio-busy; exit 1; }
            echo checks-passed
        else
            activate
        fi ;;
    rollback)
        platform || exit 1
        lock_trial || exit 1
        mounted "$pro" || { echo no-trial; exit 1; }
        idle || { echo audio-busy-or-unknown; exit 1; }
        changed=1
        pro_rollback ;;
    *) exit 2 ;;
esac
