"""Check the combined CPH2841 module after a KernelSU soft reboot. Read-only by default."""
import argparse
import subprocess
import time

from discovery import collect

BUILD_PREFIX = "CPH2841_17."
STOCK = "6e9077604ec9a09b333b937f27ef68ec9aa1408bae176eaa28dcc01286e600f6"
TRIAL = "71c363133646469677bd21dd97ef7cb05e209b06470d672b98561fe4543c8bbd"
TREE = "fa2180b7ea194e1b757bbd137b988c438e307d79e263e2877a35b672ceb00bfd"
JOC = "c2.dolby.eac3.decoder.eac3-joc"

# Revalidate in init's mount view immediately before any requested restart.
CHECK = r"""
set -e
case "$(getprop ro.build.display.id)" in CPH2841_17.*) ;; *) exit 1 ;; esac
test "$(getprop sys.boot_completed)" = 1
test "$(getenforce)" = Enforcing
test "$(getprop init.svc.media.swcodec)" = running
test "$(getprop init.svc.media)" = running
mod=/data/adb/modules/atmos_studio_eq
test -f "$mod/module.prop"
for flag in disable remove update; do test ! -e "$mod/$flag"; done
# The decoder closes the mount window after MMRS has projected the verified files.
if test -e "$mod/skip_mount"; then
    grep -qx 'versionCode=27' "$mod/module.prop"
    test -f "$mod/post-mount.sh"
fi
test ! -e /data/adb/modules_update/atmos_studio_eq
cd /proc/1/root/apex/com.android.media.swcodec
test "$(stat -c '%u %g %a %C' bin/mediaswcodec)" = '0 2000 755 u:object_r:mediaswcodec_exec:s0'
tree=$(sha256sum bin/mediaswcodec etc/media_codecs.xml lib64/*.so | LC_ALL=C sort | sha256sum)
test "${tree%% *}" = '@TREE@'
codec=$(getprop init.svc_debug_pid.media.swcodec)
media=$(getprop init.svc_debug_pid.media)
test "$codec" = "$(pidof media.swcodec)"
test -n "$codec" && test -n "$media" || exit 1
exe=$(sha256sum /proc/$codec/exe)
echo "$codec $media ${exe%% *}"
""".replace("@TREE@", TREE)


def decide(state, report):
    codec, media, exe = state
    if not report["build"].startswith(BUILD_PREFIX) or exe not in (STOCK, TRIAL):
        raise ValueError("Unexpected firmware or running service")
    for name, pid in (("media.swcodec", codec), ("mediaserver", media)):
        if report["processes"][name]["pid"] != pid:
            raise ValueError("Media process changed during discovery")
    decoders = report["decoders"]
    if (report["stores"]["software"] != {"declared": True, "live": True}
            or decoders["audio/mp4a-latm"] != "c2.android.aac.decoder"):
        raise ValueError("Software store or AAC control failed")
    joc = decoders["audio/eac3-joc"]
    if joc == JOC and exe == TRIAL:
        return "ready"
    if joc is not None:
        raise ValueError("Unexpected decoder or stale public inventory")
    return "media.swcodec" if exe == STOCK else "media"


def refresh(snapshot, discover, restart, apply=False):
    state = snapshot()
    action = decide(state, discover())
    if action == "ready" or not apply:
        return action
    for service in ("media.swcodec", "media"):
        if action != service:
            continue
        restart(service, state)
        previous = state
        state = snapshot()
        index = 0 if service == "media.swcodec" else 1
        if state[2] != TRIAL or state[index] == previous[index]:
            raise RuntimeError("Expected a fresh service. Stopping without a retry.")
        action = decide(state, discover())
    if action != "ready":
        raise RuntimeError("JOC still missing. No further restarts attempted.")
    return action


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="ADB serial of the CPH2841")
    parser.add_argument("--apply", action="store_true", help="Allow a conditional media refresh")
    args = parser.parse_args()
    adb = ["adb", "-s", args.serial, "shell"]
    build = subprocess.check_output(adb + ["getprop", "ro.build.display.id"], text=True, timeout=5)
    if not build.strip().startswith(BUILD_PREFIX):
        raise SystemExit("Unexpected device")

    def root(script):
        return subprocess.check_output(adb + ["su -c 'sh -s'"], text=True, input=script,
                                       timeout=20).strip()

    def snapshot():
        codec, media, exe = root(CHECK).split()
        return int(codec), int(media), exe

    def restart(service, state):
        codec, media, exe = state
        guard = f'''
test "$codec" = {codec}
test "$media" = {media}
test "${{exe%% *}}" = {exe}
audio=$(dumpsys media.audio_flinger)
echo "$audio" | grep -q 'Tracks of which 0 are active' || exit 2
if echo "$audio" | grep -Eq 'Tracks of which [1-9][0-9]* are active'; then exit 2; fi
setprop ctl.restart {service}
'''
        root(CHECK + guard)
        time.sleep(4)

    try:
        result = refresh(snapshot, lambda: collect(args.serial), restart, args.apply)
    except (ValueError, RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(f"Check stopped ({type(error).__name__}). Verify mounts, services and idle audio.") from None
    print("AAC and Dolby JOC ready" if result == "ready" else f"Refresh needed: {result}")


if __name__ == "__main__":
    main()
