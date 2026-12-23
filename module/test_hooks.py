"""Run the decoder's boot hooks against a fake phone directory."""
from pathlib import Path
import unittest

import package
from fake_phone import Phone, lock

STOCK = (b'<MediaCodecs><!-- audio/ac3 --><Decoders>\n'
         b'<MediaCodec type="audio/mp4a-latm"\n name="c2.android.aac.decoder" />\n'
         b'</Decoders><Encoders/></MediaCodecs>\n')

HOOKS = Path(__file__).parent / "hooks"
ID = "atmos_swcodec_trial"
CHECKER = """#!/bin/sh
[ "$1" = decoder ] && [ "$2/compat" -ef "$0" ] && [ -x "$3/bin/mediaswcodec" ] || exit 1
case "$3" in */com.android.media.swcodec) ;; *) exit 1 ;; esac
[ ! -e "$2/incompatible" ]
"""
REFRESH = """
activate() { echo "activate ${1:-action}"; status ready; }
"""


def decoder_module(phone, name, scripts, common="common.sh"):
    phone.codec_platform(STOCK)
    # The native checker has its own arm64 fixtures. Exercise the digest,
    # argument passing, mount/config/policy decisions and XML rendering here.
    scripts["compat"] = CHECKER
    scripts["decoder.fragment"] = package.decoder_fragment().decode()
    for marker, key in (("COMPAT", "compat"), ("FRAGMENT", "decoder.fragment")):
        scripts[common] = scripts[common].replace(f"@{marker}@", package.sha(scripts[key].encode()))
    scripts[common] += """
payload() { [ ! -e /data/bad-payload ] && [ -s "$1/etc/media_codecs.xml" ]; }
"""
    module = phone.module(name, scripts)
    (module / "skip_mount").touch()
    base = module / package.PREFIX
    for folder in ("bin", "lib64"):
        (base / folder).mkdir(parents=True)
    (base / "bin/mediaswcodec").write_bytes(b"trial")
    (base / "lib64/sample.so").touch()
    return module


class BootHooks(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        scripts = {name: (HOOKS / name).read_text() for name in package.HOOKS}
        scripts["refresh.sh"] = REFRESH
        self.module = decoder_module(self.phone, ID, scripts)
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
                flag = self.module / fact if fact == "incompatible" else self.phone.root / "data" / fact
                flag.touch()
                mounted, last = self.boot()
                self.assertFalse(mounted)
                self.assertEqual((last.returncode, self.status()), (0, expected))
                flag.unlink()
                self.assertTrue(self.boot()[0])
                self.assertEqual(self.status(), "ready")

    def test_interrupting_a_refused_boot_changes_nothing(self):
        fact = self.module / "incompatible"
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
    def install(self, *facts, failing="none", stock=STOCK):
        phone = Phone(self)
        module = decoder_module(phone, ID, {name: (HOOKS / name).read_text() for name in package.HOOKS})
        (phone.stock / "etc/media_codecs.xml").write_bytes(stock)
        self.xml = module / package.PREFIX / "etc/media_codecs.xml"
        self.assertFalse(self.xml.parent.exists())
        phone.stub("chown", 'echo "chown $1" >> "$ROOT/xml-perms"')
        phone.stub("chcon", 'echo "chcon $1" >> "$ROOT/xml-perms"')
        for fact in facts:
            (module / fact if fact == "incompatible" else phone.root / "data" / fact).touch()
        phone.write(phone.root / "installer", f"""
            MODPATH={module}
            set_perm() {{ echo "$1 $2 $3 $4 $5" >> {phone.root}/perms; case "$1" in *{failing}*) return 1 ;; esac; }}
            abort() {{ echo "abort: $1"; exit 1; }}
            . "$MODPATH/customize.sh"
        """)
        result = phone.run(phone.root / "installer")
        self.assertEqual((phone.stock / "etc/media_codecs.xml").read_bytes(), stock)
        self.assertFalse(list(module.glob(".codec.*")))
        self.xml_perms = phone.root / "xml-perms"
        perms = phone.root / "perms"
        return result, (module / "status").exists(), perms.read_text().splitlines() if perms.exists() else []

    def test_staged(self):
        result, staged, perms = self.install()
        self.assertEqual((result.returncode, result.stdout, staged), (0, "staged\n", True))
        modes = {Path(line.split()[0]).name: line.split(" ", 1)[1] for line in perms}
        self.assertEqual(modes, {
            "compat": "0 0 0755 ",
            "mediaswcodec": "0 2000 0755 u:object_r:mediaswcodec_exec:s0",
            "sample.so": "1000 1000 0644 u:object_r:system_lib_file:s0", "probe.jar": "0 0 0444 "})

        self.assertEqual(self.xml.stat().st_mode & 0o777, 0o644)
        self.assertEqual(self.xml_perms.read_text().splitlines(),
                         ["chown 1000:1000", "chcon u:object_r:system_file:s0"])

    def test_codec_updates(self):
        settings = b'<Settings><Setting name="future" value="true"/></Settings>'
        for stock in (STOCK, b'<?xml version="1.0" encoding="UTF-8"?>\n' +
                      STOCK.replace(b'<Decoders>', settings + b'<Decoders>')):
            result, staged, _ = self.install(stock=stock)
            self.assertTrue(staged, result.stdout)
            patched = self.xml.read_bytes()
            self.assertEqual(patched.count(package.decoder_fragment()), 1)
            self.assertEqual(patched.replace(package.decoder_fragment() + b'    ', b''), stock)
            self.assert_invalid_xml(patched)

    def assert_invalid_xml(self, stock):
        result, staged, _ = self.install(stock=stock)
        self.assertNotEqual(result.returncode, 0, result.stdout)
        self.assertIn("APEX XML", result.stdout)
        self.assertFalse(staged)
        self.assertFalse(self.xml.exists())

    def test_wrong_xml(self):
        for stock in (b"<MediaCodecs/>", STOCK[:-5], b"<Other>" + STOCK + b"</Other>",
                      STOCK.replace(b"MediaCodecs", b"Other"),
                      STOCK.replace(b'aac.decoder', b'other.decoder'),
                      STOCK.replace(b'Encoders', b'Decoders'),
                      STOCK.replace(b'Encoders', b'Decoders update="true"'),
                      STOCK.replace(b'</Decoders>', b'<MediaCodec type="audio/eac3"/></Decoders>'),
                      STOCK.replace(b'</Decoders>', b'<Alias name="OMX.dolby.ac3.decoder"/></Decoders>')):
            with self.subTest(stock=stock):
                self.assert_invalid_xml(stock)

    def test_refusals(self):
        for facts, failing, message in ((("incompatible",), "none", "Check firmware"),
                                        (("bad-payload",), "none", "Unexpected codec files"),
                                        ((), "compat", "Compatibility checker permissions failed"),
                                        ((), "probe.jar", "Probe permissions failed")):
            with self.subTest(message=message):
                result, staged, _ = self.install(*facts, failing=failing)
                self.assertEqual(result.returncode, 1)
                self.assertIn("abort: " + message, result.stdout)
                self.assertFalse(staged)


if __name__ == "__main__":
    unittest.main()
