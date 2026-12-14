"""Run only on the disposable, offline ARM64 lab emulator."""
import hashlib
import re
import subprocess
import sys
from pathlib import Path

def adb(*args):
    return subprocess.check_output(["adb", "-s", "emulator-5584", *args],
                                   timeout=60, text=True).strip()

def trial(os, sample, expected):
    asset = sample if expected else "mismatch"
    result = adb("shell", f"""
        cd /data/local/tmp || exit 1
        LD_LIBRARY_PATH=$PWD/os{os}:$PWD/oppo:/apex/com.android.media.swcodec/lib64 \
            timeout 30 ./worker --store{os} {asset}.ec3 >trial.log 2>&1 &
        p=$!
        sleep 0.3
        port=$(sed -n 's/^port=//p' trial.log)
        test -n "$port" || exit 2
        am start -W -S -n local.audio.storelab/.Test --es sample {sample} --ei port "$port" || exit 3
        wait $p
        echo status=$?
        cat trial.log
        sleep 0.5
        pid=$(pidof local.audio.storelab) || exit 4
        logcat --pid="$pid" -d -v raw -s StoreLab:I '*:S'
    """)
    if not expected:
        if 'status=7\n' not in result or 'delivered=' in result or 'Failed:' not in result:
            raise RuntimeError(result)
        print("equal-length different content rejected before decode (exit 7)", flush=True)
        return
    m = re.search(rf'sample={sample} client=(\d+) worker=(\d+) sent=(\d+) received=(\d+) sha256=([a-f0-9]{{64}})', result)
    if not m or m[1] == m[2] or m[5] != expected or int(m[3]) != (lab / (sample+'.ec3')).stat().st_size:
        raise RuntimeError(result)
    for marker in ('status=0\n', 'decode=0\n', 'release=0\n', f'delivered={m[4]}\n', 'input=audio/eac3-joc\n'):
        if marker not in result:
            raise RuntimeError(result)
    print(f"os{os}", m[0], flush=True)

if __name__ == "__main__":
    lab = Path(sys.argv[1]).resolve()
    if adb("shell", "getprop ro.boot.qemu.avd_name") != "AtmosIntegration" or adb("shell", "ip route show default"):
        sys.exit("Expected isolated AtmosIntegration emulator")
    log = Path(__file__).resolve().parents[1] / "evidence/store/results.log"
    hashes = {p:h for h,p in re.findall(r"^([a-f0-9]{64})  (\S+)$", log.read_text(), re.M)}
    libs = {p:h for p,h in hashes.items() if p.endswith(".so")}
    actual = {str(f.relative_to(lab)):hashlib.sha256(f.read_bytes()).hexdigest()
              for folder in ("os3","os4","oppo") for f in (lab/folder).iterdir()}
    if actual != libs or len(actual) != 29:
        sys.exit("Unexpected library set")
    print(adb("install","--no-incremental","-r",str(lab/"consumer.apk")),flush=True)
    adb("push",*(str(lab/p) for p in ("worker","interface","os3","os4","oppo","tone.ec3","joc.ec3","surround.ec3")), "/data/local/tmp/")
    for os in (3,4):
        for sample in ("tone","joc","surround"):
            trial(os,sample,hashes[f"os{os}-{sample}.pcm"])
    adb("shell", "cd /data/local/tmp && head -c $(wc -c <tone.ec3) joc.ec3 >mismatch.ec3")
    trial(4,"tone",None)
