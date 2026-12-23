"""Check the combined Find X9 Ultra module after a KernelSU soft reboot. Read-only by default."""
import argparse
import subprocess
import time

from discovery import FIND_X9_ULTRA_MODELS, collect

JOC = "c2.dolby.eac3.decoder.eac3-joc"
SERVICES = ("media.swcodec", "media")

# The installed decoder hooks own firmware and payload compatibility checks.
HOOKS = """
set -e
MOD=/data/adb/modules/atmos_studio_eq
test -f "$MOD/module.prop"
. "$MOD/decoder-common.sh"
. "$MOD/refresh.sh"
command -v mounted_payload >/dev/null
read_state() {
    [ ! -e "/data/adb/modules_update/${MOD##*/}" ] && snapshot || return 1
    case "$codec" in ''|0|*[!0-9]*) return 1;; esac
    case "$media" in ''|0|*[!0-9]*) return 1;; esac
    if [ "$exe" = "$TRIAL" ]; then
        origin=module
    else
        [ "/proc/$codec/exe" -ef "$BASE_APEX/bin/mediaswcodec" ] || return 1
        origin=stock
    fi
}
"""
CHECK = HOOKS + r"""
read_state
printf '%s %s %s\n' "$codec" "$media" "$origin"
"""


def parse_snapshot(output):
    codec, media, origin = output.split()
    codec, media = int(codec), int(media)
    if codec <= 0 or media <= 0 or origin not in ("stock", "module"):
        raise ValueError("Unexpected service snapshot")
    return codec, media, origin


def restart_script(service, state):
    codec, media, origin = state
    if service not in SERVICES or origin not in ("stock", "module"):
        raise ValueError("Unexpected service or executable")
    return HOOKS + f'''
exec 9>>"$MOD/.activation-lock"
flock -n 0 <&9
read_state
test "$codec" = {codec:d}
test "$media" = {media:d}
test "$origin" = {origin}
idle
restart_media {service}
'''


def decide(state, report):
    codec, media, origin = state
    if origin not in ("stock", "module"):
        raise ValueError("Unexpected running service")
    for name, pid in (("media.swcodec", codec), ("mediaserver", media)):
        if report["processes"][name]["pid"] != pid:
            raise ValueError("Media process changed during discovery")
    decoders = report["decoders"]
    if (report["stores"]["software"] != {"declared": True, "live": True}
            or decoders["audio/mp4a-latm"] != "c2.android.aac.decoder"):
        raise ValueError("Software store or AAC control failed")
    joc = decoders["audio/eac3-joc"]
    if joc == JOC and origin == "module":
        return "ready"
    if joc is not None:
        raise ValueError("Unexpected decoder or stale public inventory")
    return "media.swcodec" if origin == "stock" else "media"


def refresh(snapshot, discover, restart, apply=False):
    state = snapshot()
    action = decide(state, discover())
    if action == "ready" or not apply:
        return action
    for index, service in enumerate(SERVICES):
        if action != service:
            continue
        restart(service, state)
        previous = state
        state = snapshot()
        if state[2] != "module" or state[index] == previous[index]:
            raise RuntimeError("Expected a fresh service. Stopping without a retry.")
        action = decide(state, discover())
    if action != "ready":
        raise RuntimeError("JOC still missing. No further restarts attempted.")
    return action


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial", help="ADB serial of the Find X9 Ultra")
    parser.add_argument("--apply", action="store_true", help="Allow a conditional media refresh")
    args = parser.parse_args()
    adb = ["adb", "-s", args.serial, "shell"]

    def root(script):
        return subprocess.check_output(adb + ["su -c 'sh -s'"], text=True, input=script,
                                       timeout=20).strip()

    def snapshot():
        return parse_snapshot(root(CHECK))

    def restart(service, state):
        root(restart_script(service, state))
        time.sleep(4)

    try:
        model = subprocess.check_output(adb + ["getprop", "ro.product.model"], text=True, timeout=5)
        if model.strip() not in FIND_X9_ULTRA_MODELS:
            raise SystemExit("Unexpected device")
        result = refresh(snapshot, lambda: collect(args.serial), restart, args.apply)
    except (ValueError, RuntimeError, subprocess.SubprocessError) as error:
        raise SystemExit(f"Check stopped ({type(error).__name__}). Verify the installed decoder hooks, mounts, "
                         "services and idle audio.") from None
    print("AAC and Dolby JOC ready" if result == "ready" else f"Refresh needed: {result}")


if __name__ == "__main__":
    main()
