# shellcheck shell=ksh
# Shared checks for the Find X9 Ultra decoder. Use Android's tools even under BusyBox ash.
APEX=/apex/com.android.media.swcodec
VIEW=/proc/1/root$APEX
# Only module-provided executables and data have fixed release identities.
# shellcheck disable=SC2034
TRIAL=81d471bb5c96fa983e471d7f2f4123ee34b1b14e8fb675cb215001f520cd99d6
digest() {
    value=$(/system/bin/sha256sum "$1") || return 1
    echo "${value%% *}"
}
tree() (
    cd "$1" || exit 1
    hashes=$(/system/bin/sha256sum bin/mediaswcodec lib64/*.so) || exit 1
    value=$(printf '%s\n' "$hashes" | LC_ALL=C /system/bin/sort | /system/bin/sha256sum)
    echo "${value%% *}"
)
compatible() {
    case "$(getprop ro.build.display.id)" in CPH2841_17.*|PMA110_17.*) ;; *) return 1 ;; esac
    . "$MOD/platform.sh" || return 1
    [ "$(getenforce)" = Enforcing ] && active_apex && mount_config && codec_policy &&
    [ "$(digest "$MOD/compat")" = '@COMPAT@' ] &&
    "$MOD/compat" decoder "$MOD" "$VIEW"
}
stock_ready() {
    [ "$VIEW/bin/mediaswcodec" -ef "$BASE_APEX/bin/mediaswcodec" ] &&
    [ "$VIEW/etc/media_codecs.xml" -ef "$BASE_APEX/etc/media_codecs.xml" ] &&
    [ "$VIEW/lib64" -ef "$BASE_APEX/lib64" ] || return 1
    for lib in "$MOD/system$APEX"/lib64/*.so; do
        [ ! -e "$VIEW/lib64/${lib##*/}" ] || return 1
    done
}
render_xml() {
    [ "$(digest "$MOD/decoder.fragment")" = '@FRAGMENT@' ] &&
    /system/bin/awk -v fragment="$MOD/decoder.fragment" -f "$MOD/codec.awk" "$BASE_APEX/etc/media_codecs.xml"
}
# An APEX update may change unrelated codec declarations. Prepare a replacement
# outside system/ and publish it only after the complete edit succeeds.
prepare_xml() (
    xml=$MOD/system$APEX/etc/media_codecs.xml
    tmp=$(mktemp "$MOD/.codec.XXXXXX") || exit 1
    trap 'rm -f "$tmp"' EXIT
    render_xml > "$tmp" || exit 1
    if [ -f "$xml" ] && cmp -s "$tmp" "$xml"; then exit 0; fi
    [ -d "${xml%/*}" ] || mkdir -m 0755 "${xml%/*}" || exit 1
    chown 1000:1000 "$tmp" && chmod 0644 "$tmp" &&
    chcon u:object_r:system_file:s0 "$tmp" && mv -f "$tmp" "$xml"
)
mounted_payload() {
    base=$MOD/system$APEX
    payload "$base" && metadata "$VIEW" || return 1
    [ "$base/bin/mediaswcodec" -ef "$VIEW/bin/mediaswcodec" ] &&
    [ "$base/etc/media_codecs.xml" -ef "$VIEW/etc/media_codecs.xml" ] || return 1
    for lib in "$base"/lib64/*.so; do
        [ "$lib" -ef "$VIEW/lib64/${lib##*/}" ] || return 1
    done
}
metadata() {
    [ "$(/system/bin/stat -c '%u %g %a %C' "$1/bin/mediaswcodec")" = '0 2000 755 u:object_r:mediaswcodec_exec:s0' ] || return 1
    [ "$(/system/bin/stat -c '%u %g %a %C' "$1/etc/media_codecs.xml")" = '1000 1000 644 u:object_r:system_file:s0' ] || return 1
    for name in libcodec2_soft_ddpdec libcodec2_store_dolby libdapparamstorage libdeccfg libdmshal; do
        [ "$(/system/bin/stat -c '%u %g %a %C' "$1/lib64/$name.so")" = '1000 1000 644 u:object_r:system_lib_file:s0' ] || return 1
    done
}
payload() {
    [ "$(tree "$1")" = 3ff4f381e6bba8866a17fc3ab1c50c33956b9dd249d4c5616f86914a0be778a1 ] &&
    expected=$(render_xml) && [ -n "$expected" ] &&
    printf '%s\n' "$expected" | cmp -s - "$1/etc/media_codecs.xml" &&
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
