"""Run the whole spatializer script in module mode against a fake phone.

Links stand in for bind mounts, so ownership checks and rollback run as written.
"""
from pathlib import Path
import shutil
import subprocess
import unittest
from unittest.mock import patch

from module.fake_phone import Phone, lock, wait
from product.effect.spatial import patch_vendor
from product.effect.studio_module.build_zip import repin, sha

SCRIPT = Path(__file__).resolve().parents[1] / "spatial/oppo_spatializer_trial.sh"
NAMES = (patch_vendor.LIBRARY, patch_vendor.TUNING, *patch_vendor.DEPENDENCIES)
STOCK_UUID = "de4d6aaf-4e9d-473d-8168-4ce92d50a637"
TRIAL_UUID = "ccd4cf09-a79d-46c2-9aae-06a1698d6c8f"
CONFIG = f"""<libraries>
<library name="spatializersw" path="libOplusSpatializerAidl.so"/>
<effect name="spatializer" library="spatializersw" uuid="{STOCK_UUID}"/>
"""
STUBS = {
    "mount": """
        echo "mount $*" >> "$ROOT/log"
        case "$1" in
            -t) target=$6; [ ! -e "$ROOT/busy-after-mount" ] || touch "$ROOT/busy" ;;
            --bind) target=$3; mv "$3" "$3.stock"; ln -s "$2" "$3" ;;
        esac
        echo "1 2 3 / $target rw" >> "$ROOT/proc/self/mountinfo" """,
    "umount": """
        [ ! -e "$ROOT/umount-fails" ] || exit 1
        echo "umount $2" >> "$ROOT/log"
        if [ -L "$2" ]; then rm "$2"; mv "$2.stock" "$2"; else mv "$2" "$ROOT/detached.$$"; mkdir "$2"; fi
        grep -v " $2 " "$ROOT/proc/self/mountinfo" > "$ROOT/mounts"
        cat "$ROOT/mounts" > "$ROOT/proc/self/mountinfo" """,
    "pidof": 'cat "$ROOT/pid" ',
    "setprop": """
        pid=$(($(cat "$ROOT/pid") + 1))
        mkdir -p "$ROOT/proc/$pid"
        echo "$ROOT/vendor/lib64/soundfx/libswspatializeraidl.so" > "$ROOT/proc/$pid/maps"
        echo "$ROOT/odm/lib64/soundfx/libOplusSpatializerAidl.so" >> "$ROOT/proc/$pid/maps"
        echo "$pid" > "$ROOT/pid" """,
    "dumpsys": """
        echo "dumpsys $1" >> "$ROOT/log"
        case "$1" in
            telephony.registry) echo mCallState=0 ;;
            audio)
                echo 'mAudioModeOwner: AudioModeInfo[mMode=0, mPid=0, mUid=0]'
                [ ! -e "$ROOT/busy" ] || echo 'AudioPlaybackConfiguration piid:1 state:started' ;;
            media.audio_flinger)
                echo 'Output thread 1'
                echo '  0 Tracks'
                sed -n 's/.*uuid="\\(.*\\)".*/- UUID: \\1/p' "$ROOT/odm/etc/audio_effects_config.xml" ;;
        esac """,
}


class Trial(unittest.TestCase):
    def setUp(self):
        self.phone = Phone(self)
        root = self.root = self.phone.root
        for name, body in STUBS.items():
            self.phone.stub(name, body)
        for folder in ("vendor/lib64/soundfx", "odm/etc/dolby/display", "proc/self/ns", "proc/1/ns"):
            (root / folder).mkdir(parents=True)
        for process in ("self", "1"):
            (root / "proc" / process / "ns/mnt").symlink_to("mnt:[1]")
        (root / "proc/self/mountinfo").write_text("1 2 3 / / rw\n")
        (root / "vendor/lib64/soundfx/stock.so").write_text("stock")
        (root / "odm/etc/dolby/dax-default-spatializer.xml").write_text("stock tuning")
        (root / "odm/etc/audio_effects_config.xml").write_text(CONFIG)
        (root / "pid").write_text("100\n")
        self.phone.prop("sys.boot_completed", "1")
        self.phone.prop("ro.build.display.id", "CPH2841_17.0.1.200(EX01)")
        for service in ("audioserver", "vendor.audio-hal-aidl"):
            self.phone.prop("init.svc." + service, "running")
        self.overlay = root / "data/adb/atmos-spatializer-trial"
        self.module = self.phone.module("atmos_studio_eq", {})
        self.install("first")

    def install(self, version):
        """Replace the module files in place, as an update does."""
        payload = self.module / "spatial"
        shutil.rmtree(payload, ignore_errors=True)
        payload.mkdir()
        for name in NAMES:
            (payload / name).write_text(f"{version} {name}")
        (payload / "SHA256SUMS").write_text(
            "".join(f"{sha((payload / name).read_bytes())}  {name}\n" for name in sorted(NAMES)))
        script = repin(SCRIPT.read_bytes(), patch_vendor.KNOWN_TUNING,
                       sha((payload / patch_vendor.TUNING).read_bytes()))
        self.phone.write(self.module / "spatial.sh", self.phone.rewrite(script.decode()))

    def run_script(self, command):
        result = self.phone.run(self.module / "spatial.sh", command)
        return result.returncode, result.stdout.splitlines()

    def log(self):
        path = self.root / "log"
        lines = path.read_text().splitlines() if path.exists() else []
        path.write_text("")
        return lines

    def test_activate_verify_and_roll_back(self):
        self.assertEqual(self.run_script("module-verify"), (1, []))
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))
        self.assertEqual(self.run_script("module-verify"), (0, ["verified"]))
        self.assertEqual(self.run_script("verify"), (0, ["verified"]))
        self.assertEqual(self.run_script("stock"), (1, ["stock-unverified"]))
        self.assertEqual(self.run_script("rollback"), (0, ["stock-restored"]))
        self.assertFalse(self.overlay.exists())
        self.assertEqual((self.root / "odm/etc/audio_effects_config.xml").read_text(), CONFIG)
        self.assertEqual(self.run_script("stock"), (0, ["stock-verified"]))
        # The baseline must stay out of reach of the ADB shell.
        self.assertTrue((self.root / "data/adb/atmos-spatializer-trial.before").is_file())
        self.assertFalse((self.root / "data/local").exists())

    def test_coloros_major(self):
        self.phone.prop("ro.build.display.id", "CPH2841_16.1.0.100(EX01)")
        self.assertNotEqual(self.run_script("module-activate")[0], 0)
        self.assertFalse(self.overlay.exists())
        self.phone.prop("ro.build.display.id", "CPH2841_17.1.0.100(EX01)")
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))

    def test_updated_module_reports_the_old_overlay(self):
        self.run_script("module-activate")
        self.install("second")
        self.assertEqual(self.run_script("module-verify"), (1, ["stale-overlay"]))
        # The new files never replace it, and that is not a harmless refusal.
        self.assertEqual(self.run_script("module-activate"), (1, ["overlay-present"]))
        (self.root / "busy").touch()
        self.assertEqual(self.run_script("module-activate"), (1, ["audio-busy", "overlay-present"]))
        (self.root / "busy").unlink()
        self.assertEqual(self.run_script("rollback"), (0, ["stock-restored"]))
        self.assertEqual(self.run_script("module-verify"), (1, []))
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))
        self.assertEqual(self.run_script("module-verify"), (0, ["verified"]))

    def test_refusals_before_mount(self):
        def refused(*reason):
            self.log()
            self.assertEqual(self.run_script("module-activate"), (1, [*reason, "refused-before-mount"]))
            self.assertFalse(any(line.startswith("mount") for line in self.log()))
            self.assertFalse(self.overlay.exists())

        (self.root / "busy").touch()
        refused("audio-busy")
        (self.root / "busy").unlink()
        with lock(self.root / "data/adb/atmos-spatializer-trial.lock"):
            refused("trial-busy")
        self.phone.prop("sys.boot_completed", "")
        refused("too-early")
        self.phone.prop("sys.boot_completed", "1")
        library = self.module / "spatial" / patch_vendor.DEPENDENCIES[0]
        library.write_text("damaged")
        refused("source-not-ready")
        library.unlink()
        self.assertEqual(self.run_script("module-activate")[1][-2:], ["source-not-ready", "refused-before-mount"])

    def test_refusals_after_mount_are_distinct(self):
        (self.root / "busy-after-mount").touch()
        self.assertEqual(self.run_script("module-activate"), (1, ["audio-busy", "stock-restored"]))
        self.assertFalse(self.overlay.exists())
        (self.root / "busy").unlink()
        (self.root / "umount-fails").touch()
        self.assertEqual(self.run_script("module-activate"), (1, ["audio-busy", "rollback-failed"]))

    def test_guard_skips_dumps_while_services_are_unchanged(self):
        self.run_script("module-activate")
        self.log()
        (self.root / "sleeps").write_text("")
        guard = subprocess.Popen([str(self.phone.bin / "sh"), str(self.module / "spatial.sh"), "module-guard"],
                                 stdout=subprocess.PIPE, text=True)
        self.addCleanup(guard.stdout.close)
        self.addCleanup(guard.wait)
        self.addCleanup(guard.kill)
        sleeps = lambda: (self.root / "sleeps").read_text().split()
        wait(lambda: len(sleeps()) >= 5, 20)
        self.assertEqual(self.log(), ["dumpsys media.audio_flinger"])
        # A periodic check follows although nothing restarted.
        wait(lambda: len(sleeps()) >= 12, 20)
        self.assertEqual(self.log(), ["dumpsys media.audio_flinger"])
        # A restart is checked at the next pass.
        self.phone.run(self.phone.bin / "setprop")
        seen = len(sleeps())
        wait(lambda: len(sleeps()) >= seen + 2, 20)
        self.assertEqual(self.log(), ["dumpsys media.audio_flinger"])
        self.assertEqual(set(sleeps()), {"60"})
        # Losing a binding still leads to rollback after three misses.
        dolby = self.root / "odm/etc/dolby"
        dolby.unlink()
        (self.root / "odm/etc/dolby.stock").rename(dolby)
        info = self.root / "proc/self/mountinfo"
        info.write_text("".join(line for line in info.read_text().splitlines(True) if f" {dolby} " not in line))
        self.assertEqual(guard.wait(timeout=30), 0)
        self.assertEqual(guard.stdout.read(), "stock-restored\n")


class Kit(unittest.TestCase):
    def test_prepared_files_carry_the_manifest_the_script_checks(self):
        phone = Phone(self)
        stage, out = phone.root / "stage", phone.root / "out"
        stage.mkdir()
        for name in NAMES:
            (stage / name).write_text(name)
        with patch.object(patch_vendor, "KNOWN_LIBRARIES", {sha(patch_vendor.LIBRARY.encode()): "sample"}), \
                patch.object(patch_vendor, "KNOWN_TUNING", sha(patch_vendor.TUNING.encode())), \
                patch.object(patch_vendor.shutil, "which", return_value="patchelf"), \
                patch.object(patch_vendor.subprocess, "run"), \
                patch.object(patch_vendor, "patch_compatibility", lambda path: path.write_text("patched")):
            patch_vendor.prepare(stage, out)
        # Same names, order and layout as the manifest build_zip.py pins.
        needed = SCRIPT.read_text().split('needed="', 1)[1].split('"', 1)[0].split()
        self.assertEqual((out / patch_vendor.MANIFEST).read_text(),
                         "".join(f"{sha((out / name).read_bytes())}  {name}\n" for name in sorted(needed)))


if __name__ == "__main__":
    unittest.main()
