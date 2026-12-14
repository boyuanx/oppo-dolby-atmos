"""Run the capability-only probe on one authorized Oppo, with no installed package."""
import re
import subprocess
import sys

def adb(*args):
    return subprocess.check_output(["adb", *args], text=True, timeout=35).strip()

devices = [line.split()[0] for line in adb("devices","-l").splitlines()
           if re.search(r"\sdevice\s.*\bmodel:CPH2841\b",line)]
if len(devices) != 1:
    sys.exit("Expected exactly one connected CPH2841")

def device(*args):
    return adb("-s", devices[0], *args)

if device("shell","getprop ro.product.model") != "CPH2841":
    sys.exit("Unexpected target")
print(device("shell","getprop ro.build.display.id"), file=sys.stderr)
folder = device("shell", "mktemp -d /data/local/tmp/atmos-drm.XXXXXXXX")
if not re.fullmatch(r"/data/local/tmp/atmos-drm\.[a-zA-Z0-9]{8}", folder):
    sys.exit("No temporary directory")
path = folder+"/probe.jar"
try:
    device("push", sys.argv[1], path)
    rows = device("shell",f"chmod 444 {path} && CLASSPATH={path} timeout 20 app_process /system/bin DrmProbe")
    for line in rows.splitlines():
        if line.startswith('{"kind":'):
            print(line)
finally:
    device("shell",f"rm -f {path} && rmdir {folder} && test ! -e {folder}")
    print("Probe removed", file=sys.stderr)
