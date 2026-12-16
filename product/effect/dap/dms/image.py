"""Build a disposable DMS test AVD from the pinned Android 17 image."""
import shutil
import subprocess as sp
import sys
import tempfile
import xml.etree.ElementTree as ET
from pathlib import Path

base = Path(__file__).resolve().parent
avbtool, sdk, v, out = [Path(x).resolve() for x in sys.argv[1:]]
repo = base.parents[3]
sys.path.insert(0, str(repo / "product/isolated"))
import sign_lab  # noqa: E402

sign_lab.check_input(sdk / "vendor.img", sign_lab.SDK["vendor.img"])
img = out / "vendor.ext4"


def run(*args, ok=(0,), **kw):
    r = sp.run(args, capture_output=True, **kw)
    if r.returncode not in ok:
        raise RuntimeError((args, r.stderr[-500:], r.stdout[-500:]))
    return r.stdout


stock = out / "base.ext4"
with stock.open("xb") as dst:
    dst.write((sdk / "vendor.img").read_bytes()[1048576 : 96 * 1048576])
    dst.truncate(160 * 1048576)
run("e2fsck", "-fy", stock, ok=(0, 1))
run("resize2fs", stock, "160M")
run("e2fsck", "-fy", "-E", "unshare_blocks", stock, ok=(0, 1))
shutil.copyfile(stock, img)
files = {}


def put(name, data, label="vendor_configs_file"):
    files[name] = (data if isinstance(data, bytes) else data.read_bytes(), label)


def read(name):
    return run("debugfs", "-R", "cat /" + name, stock)


pol = "etc/selinux/vendor_sepolicy.cil"
fc = "etc/selinux/vendor_file_contexts"
sc = "etc/selinux/vendor_service_contexts"
cil = read(pol).decode() + "\n"
labels = read(fc).decode() + "\n"
for name, exe, folder in [
    ("hal_lab_dms", r"vendor\.dolby\.dms\.service", "dolby"),
    ("hal_lab_probe", "daptest", "daptest"),
]:
    labels += f"/vendor/bin/hw/{exe} u:object_r:{name}_exec:s0\n/data/vendor/{folder}(/.*)? u:object_r:{name}_data:s0\n"
    for t, attrs in [
        (name, ["domain"]),
        (name + "_exec", ["file_type", "exec_type", "vendor_file_type"]),
        (name + "_data", ["file_type", "data_file_type"]),
    ]:
        cil += f"(type {t})\n(roletype object_r {t})\n"
        for attr in attrs:
            cil += f"(typeattributeset {attr} ({t}))\n"
    cil += f"""(allow init_202604 {name}_exec (file (read getattr map execute open)))
(allow init_202604 {name} (process (transition siginh rlimitinh)))
(allow {name} {name}_exec (file (read getattr map execute open entrypoint)))
(typetransition init_202604 {name}_exec process {name})
(allow {name} servicemanager_202604 (binder (call transfer)))
(allow servicemanager_202604 {name} (binder (call transfer)))
(allow {name} {name}_data (dir (search read write open getattr add_name remove_name)))
(allow {name} {name}_data (file (read write create getattr setattr lock append map unlink rename open ioctl)))
"""
cil += (base / "policy.cil").read_text()
factory = (out / "dapfactory").is_file()
replacements = {"lib64/libtinyxml2.so", "lib64/libaudioutils.so", "lib64/libbluetooth_audio_session_aidl.so", "lib64/android.hardware.bluetooth.audio-impl.so"} if factory else set()
if factory:
    labels += "/vendor/bin/hw/dapfactory u:object_r:hal_audio_default_exec:s0\n"
    cil += (base / "factory.cil").read_text()
    put("bin/hw/dapfactory", out / "dapfactory", "hal_audio_default_exec")
    for name in sorted(replacements):
        put(name, v / name, "vendor_file")
    for manifest in ("manifest_audiocorehal_default.xml", "audioeffectservice_qti.xml"):
        xml = ET.parse(v / "etc/vintf/manifest" / manifest).getroot()
        # Goldfish has no USB module in its policy. AudioFlinger waits for all declared modules.
        for hal in xml.findall("hal"):
            if hal.findtext("fqname") == "IModule/usb":
                xml.remove(hal)
        put("etc/vintf/manifest/" + manifest, ET.tostring(xml))
    put("etc/audio_effects_config.xml", base / "effects.xml")
    put("lib64/libaudioeffecthal.qti.so", v / "lib64/hw/libaudioeffecthal.qti.so", "vendor_file")
    put("lib64/soundfx/libswspatializeraidl.so", v / "lib64/soundfx/libswspatializeraidl.so", "vendor_file")
put(pol, cil.encode())
put(fc, labels.encode())
put(
    sc,
    read(sc) + b"\nvendor.dolby.dms.IDms/default u:object_r:hal_lab_dms_service:s0\n",
    "vendor_service_contexts_file",
)
rc = (base / "service.rc").read_text()
actions = []
layouts = ["stereo", "multichannel"]
if factory:
    rc += (base / "factory.rc").read_text() + "\n"
    layouts.extend(["factory-stereo", "factory-multichannel"])
else:
    layouts.append("hardware")
for layout in layouts:
    for profile in ([0] if layout == "hardware" else range(4)):
        name = f"vendor.daptest-{profile}-{layout}"
        rc += f"""service {name} /vendor/bin/hw/daptest {profile} {layout}
    class late_start
    user media
    group audio media
    disabled
    oneshot
    timeout_period 20

"""
        actions.append("    exec_start " + name)
rc += "on property:sys.boot_completed=1\n" + "\n".join(actions) + "\n"
put("etc/init/vendor.dms.rc", rc.encode())
put(
    "bin/hw/vendor.dolby.dms.service",
    v / "bin/hw/vendor.dolby.dms.service",
    "hal_lab_dms_exec",
)
put("bin/hw/daptest", out / "daptest", "hal_lab_probe_exec")
for path in [
    "etc/vintf/manifest/dms-service.xml",
    "etc/card-defs.xml",
    "etc/mem_logger_config.xml",
    "etc/dolby/dax-default.xml",
    "etc/dolby/dax-default-spatializer.xml",
]:
    put(path, v / path)
for lib in (out / "stage").glob("*.so"):
    if b"Inode:" not in run("debugfs", "-R", "stat /lib64/" + lib.name, stock):
        put("lib64/" + lib.name, lib, "vendor_file")
with tempfile.TemporaryDirectory() as d:
    cmds = ["rm /etc/selinux/precompiled_sepolicy"]
    for name, label in [("etc/dolby", "vendor_configs_file")]:
        cmds.extend(
            [
                "mkdir /" + name,
                "set_inode_field /" + name + " mode 040755",
                "ea_set /" + name + " security.selinux u:object_r:" + label + ":s0",
            ]
        )
    for i, (name, (data, label)) in enumerate(files.items()):
        if name in (pol, fc, sc) or name in replacements:
            cmds.append("rm /" + name)
        (Path(d) / str(i)).write_bytes(data)
        (Path(d) / ("a" + str(i))).write_bytes(f"u:object_r:{label}:s0\0".encode())
        mode = "0100755" if name.startswith("bin/") else "0100644"
        cmds.extend(
            [
                f"write {i} /{name}",
                f"set_inode_field /{name} mode {mode}",
                f"ea_set -f a{i} /{name} security.selinux",
            ]
        )
    run("debugfs", "-w", "-f", "-", img, input=("\n".join(cmds) + "\n").encode(), cwd=d)
    for name, (data, label) in files.items():
        if run("debugfs", "-R", "cat /" + name, img) != data:
            raise ValueError(name)
run("e2fsck", "-fn", img)
custom = out / "custom"
sign_lab.package(sdk, img, avbtool, custom)
for f in sdk.iterdir():
    if not (custom / f.name).exists():
        if f.is_dir():
            shutil.copytree(f, custom / f.name)
        else:
            shutil.copyfile(f, custom / f.name)
avd = out / "avd/DmsLab.avd"
avd.mkdir(parents=True)
(avd.parent / "DmsLab.ini").write_text(
    f"avd.ini.encoding=UTF-8\npath={avd}\ntarget=android-37\n"
)
conf = (base / "config.ini").read_text()
(avd / "config.ini").write_text(conf + f"image.sysdir.1 = {custom}/\n")
