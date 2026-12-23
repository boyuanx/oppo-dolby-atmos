# shellcheck shell=ksh
# Source in the installer shell so abort and set_perm keep their KernelSU semantics.
. "$MODPATH/decoder-customize.sh" || abort "Decoder installation failed."
. "$MODPATH/studio-customize.sh" || abort "Studio installation failed."
for hook in post-fs-data.sh post-mount.sh; do
    set_perm "$MODPATH/$hook" 0 0 0755 || abort "Decoder hook permissions failed."
done
