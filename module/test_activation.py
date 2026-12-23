"""Shell control-flow checks. No device, properties or services are changed."""
from pathlib import Path
import subprocess
import tempfile
import unittest

from fake_phone import SHELL

HOOKS = Path(__file__).parent / "hooks"


class Activation(unittest.TestCase):
    def simulate(self, codec="stock", visible="no", fail="", changed="no", busy=0, mode="action"):
        with tempfile.TemporaryDirectory() as tmp:
            script = """
MOD=$1
. "$2/common.sh"
. "$2/refresh.sh"
codec=1
media=2
exe=$STOCK
if [ "$3" = trial ]; then exe=$TRIAL; fi
visible=$4
fail=$5
changed=$6
busy=$7
count=0
snapshot() {
    count=$((count+1))
    if [ "$changed" = yes ] && [ "$count" = 2 ]; then media=42; fi
    [ "$fail" != checks ]
}
flock() { :; }
idle() {
    [ "$busy" = 0 ] && return
    busy=$((busy-1))
    return 1
}
discovery() { ready=$visible; [ "$fail" != probe ]; }
sleep() { [ "$1" != 5 ] || echo wait; }
restart_media() {
    set -- ctl.restart "$1"
    echo "$1 $2"
    [ "$fail" != restart ] || return 1
    [ "$fail" != unchanged ] || return 0
    codec=$((codec+1))
    exe=$TRIAL
    if [ "$2" = media ]; then media=3; visible=yes; fi
}
activate "$8"
"""
            result = subprocess.run([SHELL, "-c", script, "test", tmp, str(HOOKS.resolve()),
                                     codec, visible, fail, changed, str(busy), mode], capture_output=True, text=True)
            self.assertFalse((Path(tmp) / ".refresh-lock").exists())
            self.assertEqual(result.stderr, "")
            self.assertEqual(result.returncode == 0, result.stdout.endswith("ready\n"))
            return result.stdout.splitlines()

    def test_already_loaded(self):
        self.assertEqual(self.simulate("trial", "yes"), ["ready"])

    def test_stale(self):
        self.assertEqual(self.simulate(), ["ctl.restart media.swcodec", "ctl.restart media", "ready"])
        self.assertEqual(self.simulate("trial"), ["ctl.restart media", "ready"])

    def test_refusals(self):
        self.assertEqual(self.simulate(busy=1), ["busy"])
        for fail, expected in (("probe", "probe-failed"), ("checks", "check-failed")):
            self.assertEqual(self.simulate(fail=fail), [expected])
        self.assertEqual(self.simulate(changed="yes"), ["changed"])

    def test_boot_waits_for_studio(self):
        restarts = ["ctl.restart media.swcodec", "ctl.restart media", "ready"]
        self.assertEqual(self.simulate(busy=8, mode="boot"), ["wait"] * 8 + restarts)
        self.assertEqual(self.simulate(busy=9, mode="boot"), ["wait"] * 8 + ["busy"])

    def test_bounded_failure(self):
        for fail, expected in (("restart", "restart-failed"), ("unchanged", "service-failed")):
            self.assertEqual(self.simulate(fail=fail), ["ctl.restart media.swcodec", expected])

    def test_activity(self):
        for summary, idle in (("0 Tracks", True),
                              ("0 Tracks\nOutput thread 2\n  0 Tracks", True),
                              ("0 Tracks\n  0 Tracks\nOutput thread 2", False),
                              ("\nOutput thread 2\n  0 Tracks\n  0 Tracks", False),
                              ("0 Tracks\n\t1 Tracks of which 1 are active", False),
                              ("1 Tracks of which 0 are active", True),
                              ("0 Tracks\n- Input thread 2\n  0 Tracks", True),
                              ("1 Tracks", False), ("1 Tracks of which 1 are active", False),
                              ("0 Tracks\nRecord thread 1", False), ("", False)):
            result = subprocess.run([SHELL, "-c", '. "$1/refresh.sh"; idle_summary',
                                     "test", str(HOOKS.resolve())],
                                    input="Output thread 1\n  " + summary + "\n", text=True)
            self.assertEqual(result.returncode == 0, idle)

    def test_shell_syntax(self):
        for script in HOOKS.glob("*.sh"):
            subprocess.run([SHELL, "-n", str(script)], check=True)
