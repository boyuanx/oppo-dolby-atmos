"""Build a disposable stock spatializer AVD from the pinned Android 17 image."""
import shutil
import subprocess as sp
import sys
import tempfile
from pathlib import Path

base = Path(__file__).resolve().parent
avbtool, sdk, v, out = [Path(x).resolve() for x in sys.argv[1:5]]
repo = base.parents[2]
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


for path in sorted(v.glob("*.bin")):
    if not path.is_file() or path.is_symlink() or not path.stem.replace("_", "").isalnum():
        raise ValueError(path)
    put("odm/etc/spatializer/" + path.name, path)
if len(files) != 22:
    raise ValueError("Expected 22 room models")
if len(sys.argv) > 5:
    from framework_image import configure

    def read(name):
        return run("debugfs", "-R", "cat /" + name, stock)

    configure(put, read, *[Path(x).resolve() for x in sys.argv[5:]])
with tempfile.TemporaryDirectory() as d:
    (Path(d) / "label").write_bytes(b"u:object_r:vendor_configs_file:s0\0")
    cmds = ["mkdir /odm/etc/spatializer", "set_inode_field /odm/etc/spatializer mode 040755",
            "ea_set -f label /odm/etc/spatializer security.selinux"]
    if "etc/selinux/vendor_sepolicy.cil" in files:
        # Init must compile the updated vendor policy on this disposable image.
        cmds.append("rm /etc/selinux/precompiled_sepolicy")
    if "etc/dolby/dax-default-spatializer.xml" in files:
        for folder in ("etc/dolby", "odm/etc/dolby"):
            cmds.extend([f"mkdir /{folder}", f"set_inode_field /{folder} mode 040755",
                         f"ea_set -f label /{folder} security.selinux"])
    for i, (name, (data, label)) in enumerate(files.items()):
        if b"Inode:" in run("debugfs", "-R", "stat /" + name, stock):
            cmds.append("rm /" + name)
        (Path(d) / str(i)).write_bytes(data)
        (Path(d) / ("a" + str(i))).write_bytes(f"u:object_r:{label}:s0\0".encode())
        mode = "0100755" if name.startswith("bin/") else "0100644"
        if name == "build.prop":
            mode = "0100600"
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
avd = out / "avd/RoomLab.avd"
avd.mkdir(parents=True)
(avd.parent / "RoomLab.ini").write_text(
    f"avd.ini.encoding=UTF-8\npath={avd}\ntarget=android-37\n"
)
conf = (base.parent / "dap/dms/config.ini").read_text().replace("DmsLab", "RoomLab")
(avd / "config.ini").write_text(conf + f"image.sysdir.1 = {custom}/\n")
