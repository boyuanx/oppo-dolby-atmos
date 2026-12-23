#!/system/bin/sh
# One boot only. Run from the KernelSU master mount namespace on a compatible test phone.
set -eu
export PATH=/system/bin
fx=/vendor/lib64/soundfx
stock=libdynamicsprocessingaidl.so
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
    hashes=$(find . -type f ! -path "./${2:-.}" -exec sha256sum {} +) || exit 1
    sorted=$(printf '%s\n' "$hashes" | sort) || exit 1
    printf '%s\n' "$sorted" | digest -
)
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
case "$(getprop ro.build.display.id)" in CPH2841_17.*|PMA110_17.*) ;; *) exit 1 ;; esac
namespace=$(readlink /proc/self/ns/mnt)
[ -n "$namespace" ] && [ "$namespace" = "$(readlink /proc/1/ns/mnt)" ] || exit 1
[ "$(getenforce)" = Enforcing ]
pro=/data/adb/atmos-studio-trial
lab=libatmoseqlab.so
config=/odm/etc/audio_effects_config.xml
labsha=c88e5933d7f6ddf51d1e6dd892fa1b6717a4064f47866806d311d11d3f2ea42e
snapshot() {
    tree=$(tree_digest "$1") && xml=$(digest "$2") && echo "$tree $xml"
}
# Edit only the two section headers of the supported, line-oriented v2 XML.
# Keep comments out of the match and reject ambiguous registrations.
patched_config() {
    awk '
        {
            print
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
            if (tolower(line) ~ /"atmos_eq"|libatmoseqlab[.]so|779c2e0[01]-befa-4cd6-aa01-41efab51c931/) exit 1
            if (line ~ /^<audio_effects_conf /) {
                if (line !~ / version="2[.]0"/ || root++) exit 1
            }
            if (line == "</audio_effects_conf>" && (section || endroot++)) exit 1
            if (line == "<libraries>") {
                if (!root || endroot || section || comment) exit 1
                section="libraries"
                libs++
                print "        <library name=\"atmos_eq\" path=\"libatmoseqlab.so\"/>"
            } else if (line == "<effects>") {
                if (!root || endroot || section || comment) exit 1
                section="effects"
                effects++
                print "        <effect name=\"atmos_eq\" library=\"atmos_eq\" uuid=\"779c2e01-befa-4cd6-aa01-41efab51c931\" type=\"779c2e00-befa-4cd6-aa01-41efab51c931\"/>"
            } else if (line == "</libraries>" || line == "</effects>") {
                if (line != "</" section ">") exit 1
                section=""
            } else if (line ~ /<\/?(libraries|effects)[[:space:]>]/) exit 1
            if (line ~ / name="dynamics_processing"/) {
                if (line ~ /<.*</ || line !~ /\/>$/) exit 1
                if (section == "libraries" && line ~ /^<library / && line ~ / path="libdynamicsprocessingaidl[.]so"/) dpLib++
                else if (section == "effects" && line ~ /^<effect / && line ~ / library="dynamics_processing"/) dpEffect++
                else exit 1
            }
        }
        END {if (comment || section || root!=1 || endroot!=1 || libs!=1 || effects!=1 || dpLib!=1 || dpEffect!=1) exit 1}
    ' "$config"
}
pro_rollback() {
    trap - EXIT HUP INT TERM
    if [ -z "${baseline:-}" ]; then
        if [ -f "$pro/before" ]; then
            baseline=$(cat "$pro/before") || return 1
        elif [ ! -e "$pro/after" ]; then
            # Pre-snapshot releases copied stock verbatim and inserted two lines.
            tree=$(tree_digest "$pro/fx" "$lab") || return 1
            xml=$(sed '/<library name="atmos_eq"/d; /<effect name="atmos_eq"/d' "$pro/config.xml" | digest -) || return 1
            baseline="$tree $xml"
        else
            return 1
        fi
    fi
    if mounted "$config"; then
        [ "$config" -ef "$pro/config.xml" ] || return 1
        umount -l "$config" || return 1
    fi
    if [ -e "$fx/$lab" ]; then
        [ "$fx/$lab" -ef "$pro/fx/$lab" ] || return 1
        umount -l "$fx" || return 1
    fi
    [ -n "$baseline" ] && [ "$(snapshot "$fx" "$config")" = "$baseline" ] || return 1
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
    [ "$fx" -ef "$pro/fx" ] &&
    [ -s "$pro/before" ] && expected=$(cat "$pro/after") && [ -n "$expected" ] &&
    [ "$(snapshot "$fx" "$config")" = "$expected" ] &&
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
    [ -s "$fx/$stock" ] &&
    awk -v dp="$fx/$stock" -v aidl=/vendor/lib64/android.hardware.audio.effect-V3-ndk.so '
        $NF == dp { stock=1 }
        $NF == aidl { api=1 }
        END { exit (!stock || !api) }' "/proc/$audiohal/maps" &&
    { [ -z "$module" ] || "$module/compat" eq "$module" /vendor/lib64; }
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
    [ ! -e "$fx/$lab" ] && [ ! -L "$fx/$lab" ] || exit 1
    baseline=$(snapshot "$fx" "$config")
    edited=$(patched_config) || { echo incompatible-effects-config; exit 1; }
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
    echo "$baseline" > "$pro/before"
    mkdir -m 755 "$pro/fx"
    cp -R "$fx"/. "$pro/fx/"
    [ "$(snapshot "$pro/fx" "$config")" = "$baseline" ]
    cp "$src/$lab" "$pro/fx/"
    [ "$(digest "$pro/fx/$lab")" = "$labsha" ]
    printf '%s\n' "$edited" > "$pro/config.xml"
    config_sha=$(printf '%s\n' "$edited" | digest -)
    [ "$(digest "$pro/config.xml")" = "$config_sha" ]
    snapshot "$pro/fx" "$pro/config.xml" > "$pro/after"
    chmod 644 "$pro/config.xml"
    find "$pro/fx" -type d -exec chmod 755 {} +
    find "$pro/fx" -type f -exec chmod 644 {} +
    chcon u:object_r:vendor_configs_file:s0 "$pro/config.xml"
    chcon -R u:object_r:vendor_file:s0 "$pro/fx"
    mount -o remount,ro,nosuid,nodev "$pro"
    idle || { echo audio-busy; exit 1; }
    module_ready || { echo module-gate-closed; exit 1; }
    [ "$(snapshot "$fx" "$config")" = "$baseline" ]
    mount --bind "$pro/fx" "$fx"
    mount --bind "$pro/config.xml" "$config"
    [ "$config" -ef "$pro/config.xml" ]
    [ "$fx/$lab" -ef "$pro/fx/$lab" ]
    changed=1
    restart "$lab"
    pro_verify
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
    check|activate) hal_ready; pro_trial "${1:-check}"; exit 0 ;;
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
