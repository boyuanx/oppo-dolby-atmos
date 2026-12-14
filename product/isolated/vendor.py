"""Assemble a private, disposable Goldfish vendor filesystem from SDK build 16571990."""
from pathlib import Path
import subprocess
import argparse
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from registration import DONOR, check_stage, digest
from stage_codec2 import merge_codec_entrypoint, DEMAND_OPTIONS

SERVICE = "android.hardware.media.c2-default-service"
VENDOR = "d30fac9a8b318d2bde2e8a10a98d2e8eaf94ded84baa60cadd6b08de69d2480e"
LAUNCHER = "28d6b09ba461ff8f19d576a36260a962e113571b8fdba72ba3e7c91bf0fc59e1"
ENTRY = "etc/media_codecs.xml"


V1_LAUNCHER = "dfbbada0b3bf94bbbbabd8eae4c8535662efc69bde6ef12397f6a33a1f6652ef"


V1_DEFAULT9 = "58cd19a25da803191771dee5e19391629dbfc1031aad6a02c8a78bf495da7b3b"
CONTEXTS = "etc/selinux/vendor_service_contexts"


def make_files(lab, stage, v1=False, default9=False, payload_only=False, experiment=None):
    if (payload_only or experiment) and not default9:
        raise ValueError("Registration controls require the default9 lab image")
    if default9 and not v1:
        raise ValueError("default9 requires the V1 donor manifest")
    kind, pins, _ = check_stage(stage)
    if experiment in ("canoe", "reload", "lifecycle") and kind != "aidl_source_demand":
        raise ValueError("Canoe requires the verified on-demand source stage")
    path, expected = ("v1/launcher", V1_LAUNCHER) if v1 else ("aidl_goldfish", LAUNCHER)
    if default9:
        path, expected = "v1/launcher9", V1_DEFAULT9
    exe = (lab / path).read_bytes()
    if digest(exe) != expected:
        raise ValueError("Unexpected lab launcher")
    files = {p: (stage / "proprietary" / p).read_bytes()
             for p in pins if p.startswith("lib64/") or p == DONOR.codecs}
    if v1:
        for line in Path(__file__).with_name("v1.sha256").read_text().splitlines():
            expected, name = line.split()
            data = (lab / "v1/libs" / name).read_bytes()
            if digest(data) != expected:
                raise ValueError("Unexpected private library " + name)
            files["lib64/atmos/" + name] = data
    files["bin/hw/" + SERVICE] = exe
    entry = lab / "v" / ENTRY
    if digest(entry.read_bytes()) != "603503cacc1e8d0de7867a4fb83320bcdddc7722eaba88f6d0db20899f56cf9c":
        raise ValueError("Unexpected Goldfish entrypoint")
    files[ENTRY] = merge_codec_entrypoint(entry, Path(DONOR.codecs).name)
    files["etc/init/" + SERVICE + ".rc"] = f"""service atmos-goldfish /vendor/bin/hw/{SERVICE}
    class hal
    user media
    group mediadrm drmrpc
    ioprio rt 4
    task_profiles ProcessCapacityHigh
""".encode()
    files["etc/vintf/manifest/" + SERVICE + ".xml"] = f"""<manifest version="9.0" type="device">
    <hal format="aidl">
        <name>android.hardware.media.c2</name>
        <version>{1 if v1 else 2}</version>
        <fqname>IComponentStore/default1</fqname>
    </hal>
</manifest>
""".encode()
    if default9:
        # Match the Oppo's exact existing service type, without changing any allow rules.
        contexts = (lab / "v" / CONTEXTS).read_bytes()
        if digest(contexts) != "a132b8acb737afefc1d1e086a6d133d7f4a1108a988c372d0431eb7e6aac50c3":
            raise ValueError("Unknown stock Goldfish service labels")
        files[CONTEXTS] = contexts + (
            b"android.hardware.media.c2.IComponentStore/default9    u:object_r:hal_codec2_service:s0\n")
        files["etc/vintf/manifest/" + SERVICE + ".xml"] = (stage / "proprietary" / DONOR.vintf).read_bytes()
    if payload_only or experiment == "manifest-only":
        del files["etc/init/" + SERVICE + ".rc"]
    if payload_only or experiment == "init-only":
        del files["etc/vintf/manifest/" + SERVICE + ".xml"]
    if experiment == "delayed":
        files["etc/init/" + SERVICE + ".rc"] += (
            b"    disabled\n\non property:sys.boot_completed=1\n    start atmos-goldfish\n")
    if experiment == "demand":
        files["etc/init/" + SERVICE + ".rc"] += DEMAND_OPTIONS
    if experiment in ("canoe", "reload", "lifecycle"):
        # Keep the emulator's platform libraries intact. Only the V1 launcher uses these.
        for name, expected in (
            ("libion.so", "18e651875ceb301684518d36ac9ccd6caf77d6350566d6a9d96adf75ac4b3a52"),
            ("libavservices_minijail.so", "361930f5d0be5d4ee2e662e324150426329e55d2a75ae640fcb48e8081b92724"),
        ):
            data = (lab / "reg9/target/lib64" / name).read_bytes()
            if digest(data) != expected:
                raise ValueError("Unexpected Oppo library " + name)
            files["lib64/atmos/" + name] = data
        files[DONOR.service] = files.pop("bin/hw/" + SERVICE)
        files[DONOR.vintf] = files.pop("etc/vintf/manifest/" + SERVICE + ".xml")
        del files["etc/init/" + SERVICE + ".rc"]
        files[DONOR.init] = (stage / "proprietary" / DONOR.init).read_bytes()
        if experiment in ("reload", "lifecycle"):
            # Disposable AVD only. Keep the real fragment outside VINTF until the test.
            files["etc/atmos-test-fragment.xml"] = files[DONOR.vintf]
            files[DONOR.vintf] = b'<manifest version="9.0" type="device"/>\n'
        if experiment == "lifecycle":
            files["apex/local.audio.lifecycle.apex"] = (lab / "reg9/lifecycle/v1.apex").read_bytes()
    return files


def build(image, lab, stage, output, v1=False, default9=False, payload_only=False, experiment=None):
    files = make_files(lab, stage, v1, default9, payload_only, experiment)
    raw = (image / "vendor.img").read_bytes()
    if digest(raw) != VENDOR:
        raise ValueError("Unexpected SDK vendor image")
    with output.open("xb") as f:
        f.write(raw[1048576:96*1048576])
        f.truncate(160*1048576)
    def run(*args, allowed=(0,), **kw):
        result = subprocess.run(args, capture_output=True, **kw)
        if result.returncode not in allowed:
            raise RuntimeError((args, result.stdout[-500:], result.stderr[-500:]))
        return result.stdout

    run("e2fsck", "-fy", output, allowed=(0, 1))
    run("resize2fs", output, "160M")
    run("e2fsck", "-fy", "-E", "unshare_blocks", output, allowed=(0, 1))
    with tempfile.TemporaryDirectory() as tmp:
        commands = []
        if v1:
            (Path(tmp) / "dirlabel").write_bytes(b"u:object_r:vendor_file:s0\0")
            commands += ["mkdir /lib64/atmos", "set_inode_field /lib64/atmos mode 040755",
                         "ea_set -f dirlabel /lib64/atmos security.selinux"]
        for i, (name, data) in enumerate(files.items()):
            if name in (ENTRY, CONTEXTS):
                commands.append("rm /" + name)
            host = Path(tmp) / str(i)
            host.write_bytes(data)
            executable = name.startswith("bin/")
            context = ("mediacodec_exec" if executable else
                       "vendor_apex_file" if name == "apex/local.audio.lifecycle.apex" else
                       "vendor_service_contexts_file" if name == CONTEXTS else
                       "vendor_configs_file" if name.startswith("etc/") else "vendor_file")
            attr = Path(tmp) / f"attr{i}"
            attr.write_bytes(f"u:object_r:{context}:s0\0".encode())
            commands.extend([f"write {i} /{name}",
                             f"set_inode_field /{name} mode {'0100755' if executable else '0100644'}",
                             f"set_inode_field /{name} uid 0",
                             f"set_inode_field /{name} gid {2000 if executable else 0}",
                             f"ea_set -f attr{i} /{name} security.selinux"])
        run("debugfs", "-w", "-f", "-", output, input=("\n".join(commands)+"\n").encode(), cwd=tmp)
        for i, (name, data) in enumerate(files.items()):
            if run("debugfs", "-R", "cat /" + name, output) != data:
                raise ValueError(f"Incorrect installed contents: {name}")
            run("debugfs", "-R", f"ea_get -f got{i} /{name} security.selinux", output, cwd=tmp)
            if (Path(tmp) / f"got{i}").read_bytes() != (Path(tmp) / f"attr{i}").read_bytes():
                raise ValueError(f"Incorrect context: {name}")
            print(digest(data), name)
    run("e2fsck", "-fn", output)


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    for name in ("image", "lab", "stage", "output"):
        parser.add_argument(name, type=lambda s: Path(s).resolve())
    parser.add_argument("--v1", action="store_true")
    parser.add_argument("--default9", action="store_true")
    controls = parser.add_mutually_exclusive_group()
    controls.add_argument("--payload-only", action="store_true")
    controls.add_argument("--experiment", choices=("init-only", "manifest-only", "delayed", "demand", "canoe", "reload", "lifecycle"))
    build(**vars(parser.parse_args()))
