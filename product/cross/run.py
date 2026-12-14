"""Replay pinned clear fixtures only on the dedicated offline lab AVDs."""
from hashlib import sha256
from pathlib import Path
import argparse
import re
import subprocess

ROOT = Path(__file__).resolve().parents[2]
PINS = ROOT / "evidence/aidl"
SAMPLES = {
    "short": ("short.ec3", 100, 600572, "f21ea12631252735125d207010e796d2fd1e5d5e9d3d6619c2b94506b2f11b0c"),
    "full": ("joc.ec3", 2361, 14492156, "7e6d0c5a48ae7979e0eac2e6645deb8952a04cb7e8d8c1e92747d5bd405c5cea"),
}
AVD16 = "Android/sdk_phone64_arm64/emu64a:16/BE2A.250530.026.D1/13818094:userdebug/test-keys"
AVD17 = "Android/sdk_phone64_arm64/emu64a:17/CE2A.260420.051.A3/16571990:userdebug/test-keys"
LIBS = 'LD_LIBRARY_PATH=$PWD/os3:$PWD/mix2:/system/lib64:/apex/com.android.media.swcodec/lib64'


def validate(log, sample):
    filename, count, size, digest = SAMPLES[sample]
    lines = log.splitlines()
    pid = re.findall(r"^(client|server)_pid=(\d+)$",log,re.M)
    if len(pid) != 2 or len(dict(pid)) != 2 or pid[0][1] == pid[1][1]:
        raise ValueError("Expected two distinct processes")
    pins = (PINS/("inputs17.sha256" if lines[0] == AVD17 else "inputs.sha256")).read_text().splitlines()
    if lines[0] not in (AVD16,AVD17):
        raise ValueError("Unexpected build")
    digests = {name:h for h,name in (line.split() for line in pins)}
    suffix = "_audio" if lines[0] == AVD17 else ""
    for item in [
        "Enforcing", digests[filename]+"  fixture.ec3",
        *(digests[exe+suffix]+"  "+exe+suffix for exe in ("adapter","aidl_service")),
        "adapter_status=0", "binder_remote=1 version=1 hash=d4c3897135ef9475dee2021ac39a41ae79c7690e",
        "component=c2.dolby.eac3.decoder media=audio/eac3-joc rank=8",
        "configurable=c2.dolby.eac3.decoder", "negative_status=2 empty=1",
        "config=0 failures=0", "start=No error remote=1",
        f"packets={count} callbacks={count} eos=1 bytes={size}",
        "transfer=0", "stop=No error release=No error", "exit=0", digest+"  returned.pcm",
    ]:
        if lines.count(item) != 1:
            raise ValueError(f"{filename}: missing or repeated {item}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("lab", type=Path)
    parser.add_argument("out", type=Path)
    parser.add_argument("--android17",action="store_true",help="test the V1 no-input-surface adapter")
    args = parser.parse_args()
    newer = args.android17
    avd, fingerprint, serial = (("AtmosAidl17",AVD17,"emulator-5588") if newer else
                                ("AtmosAidlLab",AVD16,"emulator-5586"))
    manifest = PINS / ("inputs17.sha256" if newer else "inputs.sha256")
    suffix = "_audio" if newer else ""
    rpc = "libbinder_rpc_17.so" if newer else "libbinder_rpc_unstable.so"
    libs = LIBS.replace("$PWD/os3:", "$PWD/audio:$PWD/os3:") if newer else LIBS

    def adb(*args):
        return subprocess.check_output(["adb","-s",serial,*args],text=True,timeout=65).strip()

    if (adb("shell", "getprop ro.boot.qemu.avd_name") != avd or
            adb("shell", "getprop ro.build.fingerprint") != fingerprint or
            adb("shell", "getenforce") != "Enforcing" or adb("shell", "ip route show default")):
        raise SystemExit("Unexpected emulator, build, security mode or network state")
    pins = {}
    for line in manifest.read_text().splitlines():
        digest, name = line.split()
        if sha256((args.lab/name).read_bytes()).hexdigest() != digest:
            raise ValueError(f"Input mismatch: {name}")
        pins[name] = digest
    args.out.mkdir()
    folder = adb("shell", "mktemp -d /data/local/tmp/aidl-test.XXXXXXXX")
    if not re.fullmatch(r"/data/local/tmp/aidl-test\.[a-zA-Z0-9]{8}", folder):
        raise ValueError("Unknown lab directory")
    def shell(command):
        return adb("shell", f"cd {folder} || exit 1; "+command)
    shell("mkdir os3 mix2 audio")
    for name in pins:
        if not name.endswith(".ec3") and name != rpc:
            adb("push", str(args.lab/name), folder+"/"+name)
    if adb("shell","sha256sum /system/lib64/libbinder_rpc_unstable.so").split()[0] != pins[rpc]:
        raise ValueError("Unexpected system Binder RPC library")
    identity = fingerprint+"\nEnforcing\n"+shell(f"sha256sum adapter{suffix} aidl_service{suffix}")+"\n"
    startup = shell(f"{libs} timeout 10 ./aidl_service{suffix} 2>&1; echo exit=$?")
    (args.out/"launcher.log").write_text(identity+startup+"\n")
    if startup != ("exit=2" if newer else "exit=1"):
        raise ValueError("Unexpected launcher result on stock image")
    for sample, (filename, _, _, _) in SAMPLES.items():
        adb("push",str(args.lab/filename),folder+"/fixture.ec3")
        if shell("sha256sum fixture.ec3").split()[0] != pins[filename]:
            raise ValueError("Unexpected input")
        data = shell(f"{libs} timeout 45 ./adapter{suffix} --pair; echo exit=$?; sha256sum returned.pcm")
        log = identity+pins[filename]+"  fixture.ec3\n"+data+"\n"
        (args.out/(sample+".log")).write_text(log)
        validate(log,sample)
        print(sample, "passed", flush=True)

if __name__ == "__main__":
    main()
