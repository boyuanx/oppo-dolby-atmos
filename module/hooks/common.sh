# shellcheck shell=ksh
# Shared checks for the CPH2841 trial. Use Android's tools even under BusyBox ash.
APEX=/apex/com.android.media.swcodec
VIEW=/proc/1/root$APEX
# The service digests are used by refresh.sh.
# shellcheck disable=SC2034
STOCK=6e9077604ec9a09b333b937f27ef68ec9aa1408bae176eaa28dcc01286e600f6
# shellcheck disable=SC2034
TRIAL=71c363133646469677bd21dd97ef7cb05e209b06470d672b98561fe4543c8bbd
digest() {
    value=$(/system/bin/sha256sum "$1") || return 1
    echo "${value%% *}"
}
tree() (
    cd "$1" || exit 1
    hashes=$(/system/bin/sha256sum bin/mediaswcodec etc/media_codecs.xml lib64/*.so) || exit 1
    value=$(printf '%s\n' "$hashes" | LC_ALL=C /system/bin/sort | /system/bin/sha256sum)
    echo "${value%% *}"
)
compatible() {
    case "$(getprop ro.build.display.id)" in CPH2841_17.*) ;; *) return 1 ;; esac
    [ "$(getenforce)" = Enforcing ] &&
    grep -F 'moduleName="com.android.media.swcodec"' /apex/apex-info-list.xml |
        grep -F 'versionCode="372042380"' | grep -qF 'isActive="true"' &&
    [ "$(digest /data/adb/modules/magic_mount_rs/meta-mm)" = d3efcaf6235306452e515938b24437b6f96212601e58dffd49b2116a6faa7711 ] &&
    [ "$(digest /data/adb/magic_mount/config.toml)" = 7190add45c08a9cf83be46bf04ade88a8ba28901e01fef06b04080b524e8fb97 ] &&
    [ "$(digest "$VIEW/etc/seccomp_policy/mediaswcodec.policy")" = 225ba0ffd80d701ae61447f51a54367ee4a2a5108348bd659dc327491d204633 ]
}
metadata() {
    [ "$(/system/bin/stat -c '%u %g %a %C' "$1/bin/mediaswcodec")" = '0 2000 755 u:object_r:mediaswcodec_exec:s0' ] || return 1
    [ "$(/system/bin/stat -c '%u %g %a %C' "$1/etc/media_codecs.xml")" = '1000 1000 644 u:object_r:system_file:s0' ] || return 1
    for name in libcodec2_soft_ddpdec libcodec2_store_dolby libdapparamstorage libdeccfg libdmshal; do
        [ "$(/system/bin/stat -c '%u %g %a %C' "$1/lib64/$name.so")" = '1000 1000 644 u:object_r:system_lib_file:s0' ] || return 1
    done
}
payload() {
    [ "$(tree "$1")" = 4efe485f7c8416e36cb353364436dbd670424105d03745c93b436edd74dc5d19 ] &&
    metadata "$1" && [ "$(digest "$MOD/probe.jar")" = '@PROBE@' ]
}
DECODER_STATUS=$MOD/status
status() {
    printf '%s\n' "$1" > "$DECODER_STATUS.tmp" && mv -f "$DECODER_STATUS.tmp" "$DECODER_STATUS" || return 1
    echo "$1"
}

uptime_seconds() {
    read -r up _ < /proc/uptime || return 1
    echo "${up%%.*}"
}
