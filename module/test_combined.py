"""Exercise the packaged KernelSU entry points against an isolated fake phone."""
import shutil
import unittest

import build_modules
import package
from fake_phone import Phone, lock
from test_builder import decoder_files, studio_files
from test_hooks import CHECKER, decoder_module


class CombinedHooks(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        decoder = decoder_files()
        decoder["compat"] = CHECKER.encode()
        files = build_modules.combine(decoder, studio_files(), build_modules.package.HERE)
        scripts = {name: data.decode() for name, data in files.items() if name.endswith((".sh", ".awk"))}
        # Keep the actual installers, state transitions, flags and locks. Only
        # replace device facts and the operations that would touch audio.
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
        self.mod = decoder_module(self.phone, "atmos_studio_eq", scripts, "decoder-common.sh")
        (self.mod / "spatial").mkdir()
        self.data = self.phone.root / "data"
        (self.phone.root / "proc/uptime").write_text("20.1 1\n")

    def run_hook(self, name):
        return self.phone.run(self.mod / (name + ".sh"))

    def statuses(self):
        return tuple((self.mod / name).read_text().strip() for name in ("decoder.status", "status"))

    def install(self):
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
        return installer

    def test_install(self):
        installer = self.install()
        perms = (self.data / "perms").read_text()
        for name in ("mediaswcodec", "compat", "probe.jar", "libatmoseqlab.so", "post-fs-data.sh", "post-mount.sh"):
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

    def assert_refusal(self, expected="incompatible"):
        result = self.run_hook("post-fs-data")
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertTrue((self.mod / "skip_mount").exists())
        self.assertEqual((self.mod / "decoder.status").read_text().strip(), expected)

    def test_changed_apex_keeps_its_own_stock_definitions(self):
        self.install()
        info = self.phone.info
        updated = self.phone.stock.with_name("com.android.media.swcodec@372042381")
        self.phone.stock.rename(updated)
        self.phone.view.unlink()
        self.phone.view.symlink_to(updated)
        info.write_text(info.read_text().replace("372042380", "372042381"))
        stock = updated / "etc/media_codecs.xml"
        new = stock.read_bytes().replace(b"<Decoders>", b"<Decoders><!-- updated -->")
        stock.write_bytes(new)
        self.phone.config.write_text("# Magic Mount RS\n" + self.phone.config.read_text())
        result = self.run_hook("post-fs-data")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertFalse((self.mod / "skip_mount").exists())
        generated = (self.mod / package.PREFIX / "etc/media_codecs.xml").read_bytes()
        self.assertEqual(generated, new.replace(b"</Decoders>", package.decoder_fragment() + b"    </Decoders>"))
        self.assertEqual(stock.read_bytes(), new)

    def test_missing_ambiguous_or_mismatched_active_mount(self):
        original = self.phone.info.read_text()
        for info in (original.replace("372042380", "372042381"), original * 2,
                     original.replace("true", "false"), original.replace("372042380", "invalid")):
            with self.subTest(info=info):
                self.phone.info.write_text(info)
                self.assert_refusal()
        self.phone.info.write_text(original)
        self.phone.view.unlink()
        self.phone.view.mkdir()
        self.assert_refusal()

    @unittest.skipUnless(shutil.which("busybox"), "BusyBox awk required")
    def test_busybox_mount_config(self):
        # KernelSU can use BusyBox awk even when Android's awk is on PATH.
        check = self.phone.root / "check-config"
        self.phone.write(check, f"""
awk() {{ "{shutil.which('busybox')}" awk "$@"; }}
. "{self.mod}/platform.sh"
mount_config
""")
        config = self.phone.config.read_text()
        self.phone.config.write_text("# Magic Mount RS\n   \n" + config)
        result = self.phone.run(check)
        self.assertEqual(result.returncode, 0, result.stdout)
        self.phone.config.write_text(config.replace('["apex"]', '[]'))
        self.assertNotEqual(self.phone.run(check).returncode, 0)

    def test_mount_config_and_flags(self):
        config = self.phone.config.read_text()
        for invalid in (config.replace("KSU", "other"), config.replace("false", "true"),
                        config.replace('"apex"', '"apex", "vendor"'), config + "umount=false\n",
                        config.replace("[]", '["extra"]'), config + "unknown=true\n"):
            with self.subTest(config=invalid):
                self.phone.config.write_text(invalid)
                self.assert_refusal()
        self.phone.config.write_text(config)
        for flag in ("disable", "remove", "update"):
            (self.phone.mount / flag).touch()
            self.assert_refusal()
            (self.phone.mount / flag).unlink()
        (self.phone.mount / "meta-mm").chmod(0o644)
        self.assert_refusal()

    def test_policy_requires_worker_calls_and_wx_restrictions(self):
        policy = self.phone.policy.read_text()
        for invalid in (policy.replace("clone: 1", "# clone: 1"), policy + "openat: 1\n",
                        policy.replace("futex: 1", "futex: 0"), policy.replace("~PROT_EXEC", "PROT_EXEC"),
                        policy.replace("mprotect: arg2 in ~PROT_EXEC || arg2 in ~PROT_WRITE", "mprotect: 1")):
            self.phone.policy.write_text(invalid)
            self.assert_refusal()

    def test_checker_payload_and_stock_collisions(self):
        collision = self.phone.stock / "lib64/sample.so"
        collision.touch()
        self.assert_refusal("unexpected-files")
        collision.unlink()
        self.install()
        xml = self.mod / package.PREFIX / "etc/media_codecs.xml"
        original = xml.read_bytes()
        (self.phone.stock / "etc/media_codecs.xml").write_bytes(original)
        self.assert_refusal("unexpected-files")
        self.assertEqual(xml.read_bytes(), original)
        self.assertFalse(list(self.mod.glob(".codec.*")))
        (self.mod / "compat").write_text("#!/bin/sh\nexit 0\n")
        self.assert_refusal()

    def test_pma110_coloros_17(self):
        self.phone.prop("ro.build.display.id", "PMA110_17.1.0.100(CN01)")
        result = self.run_hook("post-fs-data")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertFalse((self.mod / "skip_mount").exists())
        self.assertEqual(self.run_hook("post-mount").returncode, 0)
        result = self.run_hook("action")
        self.assertEqual(result.returncode, 0, result.stdout)
        self.assertEqual(self.statuses(), ("ready", "spatial-active"))

    def test_major_release(self):
        for build in ("CPH2841_16.0", "CPH2841_18.0", "CPH2841_170.0",
                      "PMA110_16.0", "PMA110_18.0", "PMA110_170.0",
                      "CPH9999_17.1", "PMA111_17.1", ""):
            with self.subTest(build=build):
                self.phone.prop("ro.build.display.id", build)
                self.assert_refusal()
                self.assertNotEqual(self.run_hook("action").returncode, 0)
                self.assertEqual(self.statuses()[1], "check-failed")
