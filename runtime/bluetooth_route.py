"""Check Apple Music's current Oppo audio path without saving device dumps."""
import re
import subprocess
import sys


def inspect_route(uid, audio, resources, flinger):
    players = audio.partition("players:\n")[2].split("ducked players piids:")[0].split("\n\n")[0]
    rows = re.findall(
        rf"AudioPlaybackConfiguration piid:.*?type:android\.media\.AudioTrack +u/pid:{uid}/(\d+) "
        r"+state:started +attr:AudioAttributes: +usage=USAGE_MEDIA .*?sessionId:(\d+)\b(.*)", players)
    if len(rows) != 1:
        return ["Need one active Apple Music track"]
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
    outputs = [t for t in re.split(r"(?m)^Output thread ", flinger)[1:]
               if "(SPATIALIZER)" in t.splitlines()[0] and re.search(track, t)]
    if len(outputs) != 1:
        return issues + ["No matching active spatializer track"]
    thread = outputs[0]
    # Session effects precede the shared output spatializer. A second
    # active track on this thread makes the output ambiguous.
    if len(re.findall(r"(?m)^[ \t]*\d+[ \t]+yes[ \t]+\d+/[ \t]*\d+[ \t]+", thread)) != 1:
        issues.append("Multiple active tracks share the spatializer output")
    device = re.search(r"Output devices: 0x[0-9a-fA-F]+ \(AUDIO_DEVICE_OUT_(\w+)\)", thread)
    if not device or device[1] not in {"BLUETOOTH_A2DP", "BLUETOOTH_A2DP_HEADPHONES", "BLE_HEADSET"}:
        issues.append("No Bluetooth headphone output on this track")
    enabled = set()
    for effect in re.split(r"(?m)^\s*Effect ID \d+:", thread)[1:]:
        state = re.search(r"Enabled Suspended:\s+(-?\d+) +\d+ +y +[yn] +y +n\b", effect)
        name = re.search(r"- name: (.+)", effect)
        if state and name:
            enabled.add((int(state[1]), name[1].strip()))
    if (-1, "Oplus Spatializer Effect") not in enabled:
        issues.append("Oplus spatializer not enabled")
    if (int(session), "Atmos EQ Studio") not in enabled:
        issues.append("Studio not enabled on this session")
    return issues


def main(serial):
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args], text=True, timeout=8)

    if shell("getprop", "ro.product.model").strip() != "CPH2841":
        return 2
    package = shell("cmd", "package", "list", "packages", "-U", "com.apple.android.music")
    uid = re.search(r"(?m)^package:com\.apple\.android\.music uid:(\d+)$", package)
    if not uid:
        return 2
    issues = inspect_route(uid[1], *(shell("dumpsys", service) for service in
                                      ("audio", "media.resource_manager", "media.audio_flinger")))
    print("\n".join(issues) if issues else "JOC / 7.1.4 / Studio / Oplus spatializer / Bluetooth")
    return int(bool(issues))


if __name__ == "__main__":
    sys.exit(main(sys.argv[1]) if len(sys.argv) == 2 else 2)
