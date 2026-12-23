"""Check Apple Music's current Oppo audio path without saving device dumps."""
import argparse
import re
import subprocess
import sys

from discovery import FIND_X9_ULTRA_MODELS


BLUETOOTH = {"BLUETOOTH_A2DP", "BLUETOOTH_A2DP_HEADPHONES", "BLE_HEADSET"}
HEADPHONES = BLUETOOTH | {"WIRED_HEADPHONE", "WIRED_HEADSET", "USB_HEADSET"}


def effect_frames(studio, spatializer):
    """Require a single matching float PCM configuration on all four ports."""
    counts = set()
    for effect, output in ((studio, 0x2D63F), (spatializer, 3)):
        for direction, mask in (("Input", 0x2D63F), ("Output", output)):
            rows = re.findall(
                rf"- {direction} configuration:\s+Buffer\s+Frames\s+Smp rate\s+Channels\s+Format\s+"
                r"\S+[ \t]+(\d+)[ \t]+48000[ \t]+([0-9a-fA-F]+)[ \t]+\d+[ \t]+"
                r"\(AUDIO_FORMAT_PCM_FLOAT\)", effect)
            if len(rows) != 1 or int(rows[0][1], 16) != mask:
                return None
            counts.add(int(rows[0][0]))
    return counts.pop() if len(counts) == 1 and 0 not in counts else None


def inspect_route(uid, audio, resources, flinger):
    return analyze(uid, audio, resources, flinger, False)[0]


def analyze(uid, audio, resources, flinger, timing):
    players = audio.partition("players:\n")[2].split("ducked players piids:")[0].split("\n\n")[0]
    rows = re.findall(
        rf"AudioPlaybackConfiguration piid:.*?type:android\.media\.AudioTrack +u/pid:{uid}/(\d+) "
        r"+state:started +attr:AudioAttributes: +usage=USAGE_MEDIA .*?sessionId:(\d+)\b(.*)", players)
    if len(rows) != 1:
        return ["Need one active Apple Music track"], None
    pid, session, fmt = rows[0]
    issues = []
    if "FormatInfo{isSpatialized=true, channelMask=0x2d63f, sampleRate=48000}" not in fmt:
        issues.append("No spatialized 48 kHz 7.1.4 player")
    current = resources.partition("Events logs")[0].partition("Process Pid override:")[0]
    names = []
    for proc in re.split(r"(?m)^\s*Pid: ", current)[1:]:
        if proc.splitlines()[0].strip() == pid:
            for client in proc.split("Client:")[1:]:
                if "-audio-codec:" in client:
                    names.extend(re.findall(r"Name: (\S+)", client))
    if set(names) != {"c2.dolby.eac3.decoder.eac3-joc"}:
        issues.append("No unambiguous live JOC decoder")
    track = rf"(?m)^\s*\d+ +yes +{pid}/ *{uid} +{session} +\d+ +A +\S+ +\S+ +0002[Dd]63[Ff] +48000\b"
    # Closed threads may appear later with a "- Output thread" prefix.
    live = re.split(r"(?m)^- Output thread ", flinger, maxsplit=1)[0]
    matching = [t for t in re.split(r"(?m)^Output thread ", live)[1:] if re.search(track, t)]
    if (len(matching) == 1 and "(MIXER)" in matching[0].splitlines()[0]
            and "FormatInfo{isSpatialized=false, channelMask=0x2d63f, sampleRate=48000}" in fmt
            and set(names) == {"c2.dolby.eac3.decoder.eac3-joc"}):
        mixer = matching[0]
        devices = re.findall(r"(?m)^[ \t]*Output devices: (.*)$", mixer)
        device = re.fullmatch(r"0x[0-9a-fA-F]+ \(AUDIO_DEVICE_OUT_(\w+)\)",
                              devices[0].strip() if len(devices) == 1 else "")
        if (device and device[1] in BLUETOOTH
                and re.findall(r"(?m)^[ \t]*Channel count: (\d+)[ \t]*$", mixer) == ["2"]):
            return [f"JOC / 7.1.4 input / stereo {device[1]} mixer / spatializer inactive"], None
    outputs = [t for t in matching if "(SPATIALIZER)" in t.splitlines()[0]]
    if len(outputs) != 1:
        return issues + ["No matching active spatializer track"], None
    thread = outputs[0]
    # Session effects precede the shared output spatializer. A second
    # active track on this thread makes the output ambiguous.
    if len(re.findall(r"(?m)^[ \t]*\d+[ \t]+yes[ \t]+\d+/[ \t]*\d+[ \t]+", thread)) != 1:
        issues.append("Multiple active tracks share the spatializer output")
    devices = re.findall(r"(?m)^[ \t]*Output devices: (.*)$", thread)
    label = devices[0].strip() if len(devices) == 1 else ""
    device = re.fullmatch(r"0x[0-9a-fA-F]+ \(AUDIO_DEVICE_OUT_(\w+)\)", label)
    if not device or device[1] not in (HEADPHONES if timing else BLUETOOTH):
        issues.append("No single headphone output on this track" if timing else
                      "No Bluetooth headphone output on this track")
    enabled = {}
    for effect in re.split(r"(?m)^\s*Effect ID \d+:", thread)[1:]:
        state = re.search(r"Enabled Suspended:\s+(-?\d+) +\d+ +y +[yn] +y +n\b", effect)
        name = re.search(r"- name: (.+)", effect)
        if state and name:
            enabled.setdefault((int(state[1]), name[1].strip()), []).append(effect)
    spatializer = enabled.get((-1, "Oplus Spatializer Effect"), [])
    studio = enabled.get((int(session), "Atmos EQ Studio"), [])
    if len(spatializer) != 1:
        issues.append("Need one enabled Oplus spatializer")
    if len(studio) != 1:
        issues.append("Need one enabled Studio effect on this session")
    if issues or not timing:
        return issues, None
    frames = effect_frames(studio[0], spatializer[0])
    if frames is None:
        return ["Missing or inconsistent Studio and spatializer configurations"], None
    return [], f"{device[1]} / {frames} frames at 48 kHz / {frames / 48:.2f} ms per block"


def main(serial, timing=False):
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args], text=True, timeout=8)

    if shell("getprop", "ro.product.model").strip() not in FIND_X9_ULTRA_MODELS:
        return 2
    package = shell("cmd", "package", "list", "packages", "-U", "com.apple.android.music")
    uid = re.search(r"(?m)^package:com\.apple\.android\.music uid:(\d+)$", package)
    if not uid:
        return 2
    audio, resources, flinger = (shell("dumpsys", service) for service in
                                 ("audio", "media.resource_manager", "media.audio_flinger"))
    issues, period = analyze(uid[1], audio, resources, flinger, timing)
    print("\n".join(issues) if issues else "JOC / 7.1.4 / Studio / Oplus spatializer / " + (period or "Bluetooth"))
    return int(bool(issues))


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("serial")
    parser.add_argument("--timing", action="store_true",
                        help="check wired, USB or Bluetooth headphone effect block sizes")
    args = parser.parse_args()
    sys.exit(main(args.serial, args.timing))
