# shellcheck shell=ksh
MOD=$MODPATH
. "$MOD/common.sh"
set_perm "$MOD/compat" 0 0 0755 || abort "Compatibility checker permissions failed"
compatible || abort "Check firmware, software codec APEX and Magic Mount RS settings."
base=$MOD/system$APEX
set_perm "$base/bin/mediaswcodec" 0 2000 0755 u:object_r:mediaswcodec_exec:s0 || abort "Service metadata failed"
for lib in "$base"/lib64/*.so; do
    set_perm "$lib" 1000 1000 0644 u:object_r:system_lib_file:s0 || abort "Library metadata failed"
done
set_perm "$MOD/probe.jar" 0 0 0444 || abort "Probe permissions failed"
prepare_xml || abort "Could not add Dolby to the active software codec APEX XML. Check stock AAC and conflicting Dolby entries."
payload "$base" || abort "Unexpected codec files"
status staged
