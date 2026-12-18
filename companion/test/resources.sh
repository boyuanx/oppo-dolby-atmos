#!/system/bin/sh
# Read-only, single sample. Run via adb shell "su -c 'sh -s'" < companion/test/resources.sh
# Use the same process start ticks and equal idle intervals for both sides of a comparison.
set -eu
echo 'process,start_ticks,pss_kib,swap_pss_kib,pss_with_swap_kib,private_dirty_kib,fds,sockets'
sample() {
    name=$1
    pid=$2
    case "$pid" in ''|*[!0-9]*) echo "Missing or ambiguous $name" >&2; return 1;; esac
    base=/proc/$pid
    start=$(awk '{print $22}' "$base/stat")
    mem=$(awk '
        /^Pss:/ {p=$2}
        /^SwapPss:/ {s=$2}
        /^Private_Dirty:/ {d=$2}
        END {
            if (p=="" || s=="" || d=="") exit 1
            printf "%d,%d,%d,%d",p,s,p+s,d
        }' "$base/smaps_rollup")
    # Count descriptor types locally. Do not print targets or connection information.
    counts=$(ls -ln "$base/fd" | awk '
        /^l/ {n++; if ($0 ~ / -> socket:\[[0-9]+\]$/) sockets++}
        END {if (!n) exit 1; printf "%d,%d",n,sockets+0}')
    [ "$start" = "$(awk '{print $22}' "$base/stat")" ] || return 1
    echo "$name,$start,$mem,$counts"
}
sample audioserver "$(pidof audioserver)"
sample apple "$(pidof com.apple.android.music)"
# Studio can be stopped in the control arm.
studio=$(pidof local.audio.atmos || true)
if [ -n "$studio" ]; then sample studio "$studio"; fi
helper=$(ps -A -o PID,ARGS | awk '$NF=="local.audio.atmos.RootEngine" {print $1}')
if [ -n "$helper" ]; then sample helper "$helper"; fi
