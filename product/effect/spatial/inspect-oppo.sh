#!/system/bin/sh
# Read-only integration inventory. Run in a KernelSU shell on the tested firmware.
set -eu
test "$(id -u)" = 0
test "$(getprop ro.build.display.id)" = 'CPH2841_17.0.1.200(EX01)'
test "$(getenforce)" = Enforcing
hal=$(pidof audiohalservice.qti)
case "$hal" in ''|*[!0-9]*) exit 2;; esac
grep '^version=' /data/adb/modules/magic_mount_rs/module.prop
if test "$(readlink /proc/1/ns/mnt)" = "$(readlink "/proc/$hal/ns/mnt")"; then
    echo 'HAL shares init mount namespace'
else
    echo 'Separate HAL mount namespace'
fi
config=/odm/etc/audio_effects_config.xml
cmp "$config" "/proc/$hal/root$config"
sha256sum "$config" /system/lib64/libbinder_rpc_unstable.so
grep -E '<(effect|library) name="(spatializer|spatializersw|atmos_eq)"' "$config"
awk '/libOplusSpatializerAidl\.so|libatmoseqlab\.so|libaudioeffecthal\.qti\.so/ {print $NF}' \
    "/proc/$hal/maps" | sort -u
awk '/^\[/ {vendor=($0=="[vendor]")}
     vendor && /^namespace\.default\.link\..*shared_libs/ && /libbinder_rpc_unstable\.so/ {seen++}
     END {print "Vendor default RPC library links:",seen+0}' /linkerconfig/ld.config.txt
test "$(pidof audiohalservice.qti)" = "$hal"
