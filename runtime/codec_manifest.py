"""Read fresh Android 17 libvintf manifests and compare them to a Binder capture."""
import argparse
import json
from pathlib import Path
import subprocess
import xml.etree.ElementTree as ET


def instances(data, kind):
    root = ET.fromstring(data)
    if root.tag != "manifest" or root.get("type") != kind:
        raise ValueError("Expected the merged " + kind + " manifest")
    result = {}
    for hal in root.findall("./hal[@format='aidl'][name='android.hardware.media.c2']"):
        names = [item.text.strip().split("/", 1)[1] for item in hal.findall("fqname")
                 if (item.text or "").strip().startswith("IComponentStore/")]
        names += [item.text.strip() for item in
                  hal.findall("./interface[name='IComponentStore']/instance")]
        version = int(hal.findtext("version", "1"))
        for name in names:
            if not name or name in result:
                raise ValueError("Invalid or duplicate instance " + name)
            result[name] = version
    return result


def capture(serial):
    def shell(*args):
        return subprocess.check_output(["adb", "-s", serial, "shell", *args],
                                       timeout=15, text=True).strip()
    if shell("id", "-u") != "2000":
        raise ValueError("Expected an ordinary ADB shell")
    result = {}
    for kind, command, control in (("device", "dm", "default"), ("framework", "fm", "software")):
        result[kind] = instances(shell("vintf", command), kind)
        if control not in result[kind]:
            raise ValueError("Missing " + control + " control")
    result["service"] = shell("service", "check", "android.hardware.media.c2.IComponentStore/default9")
    return result


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--serial", required=True)
    print(json.dumps(capture(parser.parse_args().serial), indent=2, sort_keys=True))
