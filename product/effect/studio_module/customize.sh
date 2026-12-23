# shellcheck shell=ksh
MOD=$MODPATH
. "$MOD/common.sh"
[ "$KSU" = true ] && compatible || abort "Studio requires KernelSU and a CPH2841 or PMA110 running ColorOS 17 with SELinux enforcing."
for hook in action.sh boot-completed.sh trial.sh compat; do
    set_perm "$MOD/$hook" 0 0 0755 || abort "Studio hook permissions failed."
done
set_perm "$MOD/libatmoseqlab.so" 0 0 0444 || abort "Studio library permissions failed."
payload || abort "Studio library digest mismatch."
status staged || abort "Could not record the Studio installation state."
