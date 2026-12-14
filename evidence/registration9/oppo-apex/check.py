"""Offline audit. Run with the generated Android 17 apex_manifest_pb2 on PYTHONPATH."""
from pathlib import Path
import tarfile
import xml.etree.ElementTree as ET
import zipfile

from apex_manifest_pb2 import ApexManifest


def inventory(archive):
    manifests = {}
    with tarfile.open(archive) as files:
        for item in files:
            name, filename = item.name.split("/")
            if "@" in name:
                continue
            if not item.isfile() or filename != "apex_manifest.pb" or name in manifests:
                raise ValueError(item.name)
            manifests[name] = ApexManifest.FromString(files.extractfile(item).read())
    return manifests


def audit():
    active = [node for node in ET.parse("oppo-apex-info.xml").getroot()
              if node.get("isActive") == "true"]
    phone = inventory("oppo-active.tar")
    mounted = len(phone)
    for node in active:
        name = node.attrib["moduleName"]
        if name not in phone:
            package = Path(node.attrib["modulePath"])
            if node.get("isFactory") != "true" or package.parent != Path("/vendor/apex"):
                raise ValueError(name)
            if str(package) != node.get("preinstalledModulePath") or package.suffix != ".apex":
                raise ValueError(name)
            phone[name] = ApexManifest.FromString(Path(f"oppo-vendor/{package.stem}.pb").read_bytes())
        if (phone[name].name, phone[name].version) != (name, int(node.attrib["versionCode"])):
            raise ValueError(f"Identity mismatch for {name}")
    if len(phone) != len(active) or len({n.attrib["moduleName"] for n in active}) != len(active):
        raise ValueError("Incomplete or duplicate inventory")
    print("Active modules matched by name and version", len(active))
    print("Mounted manifests", mounted, "Factory package manifests", len(active) - mounted)
    for version in (1, 2):
        with zipfile.ZipFile(f"../lifecycle/v{version}.apex") as package:
            lab = ApexManifest.FromString(package.read("apex_manifest.pb"))
        if lab.version != version or not lab.supportsRebootlessUpdate:
            raise ValueError("Positive control failed")
        print("Lab", lab.name, lab.version, "opted in, present on phone", lab.name in phone)
    for label, modules in [("SDK", inventory("../reload/refresh-manifests.tar")), ("Oppo", phone)]:
        enabled = sorted(k for k, m in modules.items() if m.supportsRebootlessUpdate)
        print(label, len(modules), "rebootless flags", len(enabled), enabled)
    for name in ("com.android.media", "com.android.media.swcodec"):
        print(name, phone[name].version, "rebootless", phone[name].supportsRebootlessUpdate)


if __name__ == "__main__":
    audit()
