"""Exercise the packaged KernelSU entry points against an isolated fake phone."""
import unittest

import build_modules
from fake_phone import Phone, lock
from test_builder import decoder_files, studio_files
from test_hooks import STOCK_TREE


class CombinedHooks(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        files = build_modules.combine(decoder_files(), studio_files(), build_modules.package.HERE)
        scripts = {name: data.decode() for name, data in files.items() if name.endswith(".sh")}
        # Keep the actual installers, state transitions, flags and locks. Only
        # replace device facts and the operations that would touch audio.
        scripts["decoder-common.sh"] += """
payload() { [ ! -e /data/bad-payload ]; }
tree() { echo %s; }
digest() {
    case "$1" in
        */meta-mm) echo d3efcaf6235306452e515938b24437b6f96212601e58dffd49b2116a6faa7711 ;;
        */config.toml) echo 7190add45c08a9cf83be46bf04ade88a8ba28901e01fef06b04080b524e8fb97 ;;
        */mediaswcodec.policy) echo 225ba0ffd80d701ae61447f51a54367ee4a2a5108348bd659dc327491d204633 ;;
    esac
}
""" % STOCK_TREE
        apex = self.phone.root / "apex"
        apex.mkdir()
        (apex / "apex-info-list.xml").write_text(
            '<apex-info moduleName="com.android.media.swcodec" versionCode="372042380" isActive="true"/>')
        scripts["refresh.sh"] += """
snapshot() { echo decoder >> /data/calls; exe=$TRIAL; [ ! -e /data/fail-decoder ]; }
discovery() { ready=yes; }
"""
        scripts["common.sh"] += """
payload() { [ ! -e /data/fail-studio ]; }
"""
        scripts["route.sh"] = """
activate_route() { echo "studio $1" >> /data/calls; status spatial-active; }
"""
        self.mod = self.phone.module("atmos_studio_eq", scripts)
        (self.mod / "skip_mount").touch()
        (self.mod / "spatial").mkdir()
        self.data = self.phone.root / "data"
        self.phone.prop("ro.build.display.id", "CPH2841_17.3.9.999(EX01)")
        (self.phone.root / "proc/uptime").write_text("20.1 1\n")

    def run_hook(self, name):
        return self.phone.run(self.mod / (name + ".sh"))

    def statuses(self):
        return tuple((self.mod / name).read_text().strip() for name in ("decoder.status", "status"))

    def test_install(self):
        installer = self.phone.root / "install"
        self.phone.write(installer, f"""
MODPATH={self.mod}
KSU=true
abort() {{ echo "$1"; exit 1; }}
set_perm() {{ echo "$1" >> {self.data}/perms; }}
. "$MODPATH/customize.sh"
""")
        result = self.phone.run(installer)
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.statuses(), ("staged", "staged"))
        perms = (self.data / "perms").read_text()
        for name in ("mediaswcodec", "probe.jar", "libatmoseqlab.so", "post-fs-data.sh", "post-mount.sh"):
            self.assertIn("/" + name + "\n", perms)
        for flag in ("bad-payload", "fail-studio"):
            (self.data / flag).touch()
            self.assertNotEqual(self.phone.run(installer).returncode, 0)
            (self.data / flag).unlink()

    def test_boot_then_action(self):
        self.assertEqual(self.run_hook("post-fs-data").returncode, 0)
        self.assertFalse((self.mod / "skip_mount").exists())
        self.assertEqual(self.run_hook("post-mount").returncode, 0)
        self.assertTrue((self.mod / "skip_mount").exists())
        for hook in ("boot-completed", "action"):
            result = self.run_hook(hook)
            self.assertEqual(result.returncode, 0, result.stdout)
            self.assertEqual(self.statuses(), ("ready", "spatial-active"))
        self.assertFalse((self.mod / "cycle").exists())
        self.assertEqual((self.data / "calls").read_text().splitlines(),
                         ["decoder", "studio boot", "decoder", "studio action"])

    def test_independent_failures(self):
        for flag, expected in (("fail-decoder", ("check-failed", "spatial-active")),
                               ("fail-studio", ("ready", "check-failed"))):
            (self.data / flag).touch()
            result = self.run_hook("action")
            self.assertEqual(result.returncode, 1, result.stdout)
            self.assertEqual(self.statuses(), expected)
            (self.data / flag).unlink()

    def test_pending_update_does_not_mount(self):
        (self.data / "adb/modules_update" / self.mod.name).mkdir(parents=True)
        self.assertNotEqual(self.run_hook("post-fs-data").returncode, 0)
        self.assertTrue((self.mod / "skip_mount").exists())

    def test_contended_boot_still_closes_mount_cycle(self):
        self.assertEqual(self.run_hook("post-fs-data").returncode, 0)
        self.assertEqual(self.run_hook("post-mount").returncode, 0)
        self.assertTrue((self.mod / "cycle").exists())
        with lock(self.mod / ".combined-lock"):
            self.assertIn("activation-in-progress", self.run_hook("boot-completed").stdout)
        self.assertFalse((self.mod / "cycle").exists())
        self.assertEqual(self.run_hook("post-fs-data").returncode, 0)

    def test_flags_and_lock(self):
        for flag in ("disable", "remove", "update"):
            (self.mod / flag).touch()
            self.assertNotEqual(self.run_hook("action").returncode, 0)
            (self.mod / flag).unlink()
        with lock(self.mod / ".combined-lock"):
            self.assertIn("activation-in-progress", self.run_hook("action").stdout)
        self.assertFalse((self.data / "calls").exists())

    def test_newer_coloros_still_requires_pinned_apex(self):
        info = self.phone.root / "apex/apex-info-list.xml"
        info.write_text(info.read_text().replace("372042380", "372042381"))
        self.assertNotEqual(self.run_hook("post-fs-data").returncode, 0)
        self.assertTrue((self.mod / "skip_mount").exists())
        self.assertEqual((self.mod / "decoder.status").read_text().strip(), "incompatible")

    def test_major_release(self):
        for build in ("CPH2841_16.0", "CPH2841_18.0", "CPH2841_170.0", "CPH9999_17.1", ""):
            self.phone.prop("ro.build.display.id", build)
            self.assertNotEqual(self.run_hook("post-fs-data").returncode, 0, build)
            self.assertEqual((self.mod / "decoder.status").read_text().strip(), "incompatible")
            self.assertTrue((self.mod / "skip_mount").exists())
            self.assertNotEqual(self.run_hook("action").returncode, 0, build)
            self.assertEqual(self.statuses()[1], "check-failed")
