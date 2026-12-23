#!/system/bin/sh
export PATH=/system/bin
cd "${0%/*}" || exit 1
# Keep boot and Action from interleaving the two service restarts. Close this
# descriptor in children so the long-lived Studio monitor cannot inherit it.
exec 7>>.combined-lock || exit 1
flock -n 0 <&7 || { echo activation-in-progress; exit 1; }
if [ -e disable ] || [ -e remove ] || [ -e update ]; then echo inactive; exit 1; fi
result=0
/system/bin/sh "$PWD/decoder-action.sh" "$@" 7>&- || result=1
echo "Decoder: $(cat decoder.status)"
/system/bin/sh "$PWD/studio-action.sh" "${1:-action}" 7>&- || result=1
echo "Studio: $(cat status)"
exit "$result"
