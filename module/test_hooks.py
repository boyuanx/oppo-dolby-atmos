"""Run the decoder's boot hooks against a fake phone directory."""
from pathlib import Path
import unittest

from fake_phone import Phone, lock

HOOKS = Path(__file__).parent / "hooks"
ID = "atmos_swcodec_trial"
STOCK_TREE = "6ff2c7ae69c227a6b225ce43ddb5f9955cb9338495dfce3ac3e1a47cada1a1d1"
# Firmware facts come from files so each test can change them.
FACTS = """
compatible() { [ ! -e /data/incompatible ]; }
payload() { [ ! -e /data/bad-payload ]; }
tree() { [ "$1" = "$VIEW" ] && echo %s; }
""" % STOCK_TREE
REFRESH = """
activate() { echo "activate ${1:-action}"; status ready; }
"""


class BootHooks(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        scripts = {path.name: path.read_text() for path in HOOKS.glob("*.sh")}
        scripts["common.sh"] += FACTS
        scripts["refresh.sh"] = REFRESH
        self.module = self.phone.module(ID, scripts)
        (self.module / "skip_mount").touch()
        self.uptime(20)

    def uptime(self, seconds):
        (self.phone.root / "proc/uptime").write_text(f"{seconds}.50 1.00\n")

    def status(self):
        return (self.module / "status").read_text().strip()

    def boot(self, complete=True, seconds=60):
        """Return whether the module was mounted and what the last hook did."""
        self.uptime(20)
        self.phone.run(self.module / "post-fs-data.sh")
        mounted = not (self.module / "skip_mount").exists()
        self.phone.run(self.module / "post-mount.sh")
        self.assertTrue((self.module / "skip_mount").exists())
        self.assertFalse((self.module / "window").exists())
        self.uptime(20 + seconds)
        return mounted, self.phone.run(self.module / "boot-completed.sh") if complete else None

    def test_completed_boots_mount_every_time(self):
        for _ in range(3):
            mounted, last = self.boot()
            self.assertTrue(mounted)
            self.assertEqual((last.returncode, last.stdout), (0, "activate boot\nready\n"))
            self.assertFalse((self.module / "cycle").exists())

    def test_repeated_completion_event_is_ignored(self):
        self.boot()
        again = self.phone.run(self.module / "boot-completed.sh")
        self.assertEqual((again.returncode, again.stdout), (0, ""))
        self.assertTrue(self.boot()[0])

    def test_refused_boot_does_not_look_interrupted(self):
        for fact, expected in (("incompatible", "incompatible"), ("bad-payload", "unexpected-files")):
            with self.subTest(fact=fact):
                (self.phone.root / "data" / fact).touch()
                mounted, last = self.boot()
                self.assertFalse(mounted)
                self.assertEqual((last.returncode, self.status()), (0, expected))
                (self.phone.root / "data" / fact).unlink()
                self.assertTrue(self.boot()[0])
                self.assertEqual(self.status(), "ready")

    def test_interrupting_a_refused_boot_changes_nothing(self):
        fact = self.phone.root / "data/incompatible"
        fact.touch()
        self.assertFalse(self.boot(complete=False)[0])
        fact.unlink()
        self.assertTrue(self.boot()[0])

    def test_conflicting_module(self):
        (self.phone.root / "data/adb/modules/other/system/apex").mkdir(parents=True)
        self.assertFalse(self.boot()[0])
        self.assertEqual(self.status(), "conflict")

    def test_slow_boot_is_stale(self):
        mounted, last = self.boot(seconds=180)
        self.assertTrue(mounted)
        self.assertEqual((last.returncode, self.status()), (1, "stale"))
        self.assertTrue(self.boot()[0])

    def test_interrupted_boot_stays_unmounted_until_action(self):
        self.assertTrue(self.boot(complete=False)[0])
        for _ in range(2):
            mounted, last = self.boot()
            self.assertFalse(mounted)
            self.assertEqual((last.returncode, self.status()), (0, "previous-boot-incomplete"))
        # An interruption while unmounted must not add a second refusal.
        self.assertFalse(self.boot(complete=False)[0])
        action = self.phone.run(self.module / "action.sh")
        self.assertEqual((action.returncode, action.stdout), (0, "retry-next-boot\n"))
        self.assertTrue(self.boot()[0])
        self.assertEqual(self.status(), "ready")
        self.assertEqual(self.phone.run(self.module / "action.sh").stdout, "activate action\nready\n")


class Lock(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        scripts = {name: (HOOKS / name).read_text() for name in ("action.sh", "common.sh", "refresh.sh")}
        scripts["refresh.sh"] += "\nsnapshot() { exe=$TRIAL; }\ndiscovery() { ready=yes; }\n"
        self.module = self.phone.module(ID, scripts)

    def test_held_lock_is_reported_and_released_by_the_kernel(self):
        held = lock(self.module / ".activation-lock")
        result = self.phone.run(self.module / "action.sh")
        self.assertEqual((result.returncode, result.stdout), (1, "activation-in-progress\n"))
        self.assertFalse((self.module / "status").exists())
        held.close()
        # The lock file itself remains, as it would after a kill or power loss.
        for _ in range(2):
            result = self.phone.run(self.module / "action.sh")
            self.assertEqual((result.returncode, result.stdout), (0, "ready\n"))

    def test_old_lock_directory_is_removed(self):
        (self.module / ".refresh-lock").mkdir()
        self.assertEqual(self.phone.run(self.module / "action.sh").stdout, "ready\n")
        self.assertFalse((self.module / ".refresh-lock").exists())


class Installer(unittest.TestCase):
    def install(self, *facts, failing="none"):
        phone = Phone(self)
        module = phone.module(ID, {"common.sh": (HOOKS / "common.sh").read_text() + FACTS,
                                   "customize.sh": (HOOKS / "customize.sh").read_text()})
        # The payload path contains the original APEX name below the module.
        libraries = Path(f"{module}/system{phone.root}/apex/com.android.media.swcodec/lib64")
        libraries.mkdir(parents=True)
        (libraries / "sample.so").touch()
        for fact in facts:
            (phone.root / "data" / fact).touch()
        phone.write(phone.root / "installer", f"""
            MODPATH={module}
            set_perm() {{ echo "$1 $2 $3 $4 $5" >> {phone.root}/perms; case "$1" in *{failing}*) return 1 ;; esac; }}
            abort() {{ echo "abort: $1"; exit 1; }}
            . "$MODPATH/customize.sh"
        """)
        result = phone.run(phone.root / "installer")
        perms = phone.root / "perms"
        return result, (module / "status").exists(), perms.read_text().splitlines() if perms.exists() else []

    def test_staged(self):
        result, staged, perms = self.install()
        self.assertEqual((result.returncode, result.stdout, staged), (0, "staged\n", True))
        modes = {Path(line.split()[0]).name: line.split(" ", 1)[1] for line in perms}
        self.assertEqual(modes, {
            "mediaswcodec": "0 2000 0755 u:object_r:mediaswcodec_exec:s0",
            "media_codecs.xml": "1000 1000 0644 u:object_r:system_file:s0",
            "sample.so": "1000 1000 0644 u:object_r:system_lib_file:s0", "probe.jar": "0 0 0444 "})

    def test_refusals(self):
        for facts, failing, message in ((("incompatible",), "none", "Check firmware"),
                                        (("bad-payload",), "none", "Unexpected codec files"),
                                        ((), "probe.jar", "Probe permissions failed")):
            with self.subTest(message=message):
                result, staged, _ = self.install(*facts, failing=failing)
                self.assertEqual(result.returncode, 1)
                self.assertIn("abort: " + message, result.stdout)
                self.assertFalse(staged)


if __name__ == "__main__":
    unittest.main()
