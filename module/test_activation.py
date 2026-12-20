"""Shell control-flow checks. No device, properties or services are changed."""
from pathlib import Path
import subprocess
import tempfile
import unittest

HOOKS = Path(__file__).parent / "hooks"


class Activation(unittest.TestCase):
    def simulate(self, codec="stock", visible="no", fail="", changed="no"):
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
count=0
snapshot() {
    count=$((count+1))
    if [ "$changed" = yes ] && [ "$count" = 2 ]; then media=42; fi
    [ "$fail" != checks ]
}
idle() { [ "$fail" != busy ]; }
discovery() { ready=$visible; [ "$fail" != probe ]; }
sleep() { :; }
restart_media() {
    set -- ctl.restart "$1"
    echo "$1 $2"
    [ "$fail" != restart ] || return 1
    [ "$fail" != unchanged ] || return 0
    codec=$((codec+1))
    exe=$TRIAL
    if [ "$2" = media ]; then media=3; visible=yes; fi
}
activate
"""
            result = subprocess.run(["sh", "-c", script, "test", tmp, str(HOOKS.resolve()),
                                     codec, visible, fail, changed], capture_output=True, text=True)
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
        for fail, expected in (("busy", "busy"), ("probe", "probe-failed"), ("checks", "check-failed")):
            self.assertEqual(self.simulate(fail=fail), [expected])
        self.assertEqual(self.simulate(changed="yes"), ["changed"])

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
            result = subprocess.run(["sh", "-c", '. "$1/refresh.sh"; idle_summary',
                                     "test", str(HOOKS.resolve())],
                                    input="Output thread 1\n  " + summary + "\n", text=True)
            self.assertEqual(result.returncode == 0, idle)

    def test_shell_syntax(self):
        for script in HOOKS.glob("*.sh"):
            subprocess.run(["sh", "-n", str(script)], check=True)
