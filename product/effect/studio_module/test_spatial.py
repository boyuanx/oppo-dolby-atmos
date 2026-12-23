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
from product.effect.studio_module.build_zip import LIB, PIN, repin, sha

SCRIPT = Path(__file__).resolve().parents[1] / "spatial/oppo_spatializer_trial.sh"
NAMES = (patch_vendor.LIBRARY, patch_vendor.TUNING, *patch_vendor.DEPENDENCIES)
STOCK_UUID = "de4d6aaf-4e9d-473d-8168-4ce92d50a637"
TRIAL_UUID = "ccd4cf09-a79d-46c2-9aae-06a1698d6c8f"
DYNAMICS = "libdynamicsprocessingaidl.so"
AIDL = "android.hardware.audio.effect-V3-ndk.so"
EQ_UUID = "779c2e01-befa-4cd6-aa01-41efab51c931"
CONFIG = f"""<audio_effects_conf version="2.0">
<!-- A firmware update may add unrelated effects. -->
<libraries>
<library name="dynamics_processing" path="{DYNAMICS}"/>
<library name="other" path="stock.so"/>
<library name="spatializersw" path="libOplusSpatializerAidl.so"/>
</libraries>
<effects>
<effect name="dynamics_processing" library="dynamics_processing" uuid="e0e6539b-1781-7261-676f-6d7573696340"/>
<effect name="spatializer" library="spatializersw" uuid="{STOCK_UUID}"/>
</effects>
</audio_effects_conf>
"""
STUBS = {
    "mount": """
        echo "mount $*" >> "$ROOT/log"
        case "$1" in
            -t) target=$6; [ ! -e "$ROOT/busy-after-mount" ] || touch "$ROOT/busy" ;;
            -o) exit 0 ;;
            --bind)
                target=$3
                if [ -L "$3" ]; then mv "$3" "$3.eq"; else mv "$3" "$3.stock"; fi
                ln -s "$2" "$3" ;;
        esac
        echo "1 2 3 / $target rw" >> "$ROOT/proc/self/mountinfo" """,
    "umount": """
        [ ! -e "$ROOT/umount-fails" ] || exit 1
        echo "umount $2" >> "$ROOT/log"
        if [ -L "$2.eq" ]; then
            rm "$2"
            mv "$2.eq" "$2"
            exit 0
        fi
        if [ -L "$2" ]; then rm "$2"; mv "$2.stock" "$2"; else mv "$2" "$ROOT/detached.$$"; mkdir "$2"; fi
        grep -v " $2 " "$ROOT/proc/self/mountinfo" > "$ROOT/mounts"
        cat "$ROOT/mounts" > "$ROOT/proc/self/mountinfo" """,
    "pidof": 'cat "$ROOT/pid" ',
    "setprop": """
        pid=$(($(cat "$ROOT/pid") + 1))
        mkdir -p "$ROOT/proc/$pid/ns"
        ln -s "mnt:[1]" "$ROOT/proc/$pid/ns/mnt"
        cat "$ROOT/proc/100/maps" > "$ROOT/proc/$pid/maps"
        for lib in libswspatializeraidl.so libatmoseqlab.so; do
            if [ -s "$ROOT/vendor/lib64/soundfx/$lib" ]; then
                echo "$ROOT/vendor/lib64/soundfx/$lib" >> "$ROOT/proc/$pid/maps"
            fi
        done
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
        for folder in ("vendor/lib64/soundfx", "odm/etc/dolby/display", "proc/self/ns",
                       "proc/1/ns", "proc/100/ns", "odm/lib64/soundfx"):
            (root / folder).mkdir(parents=True)
        for process in ("self", "1", "100"):
            (root / "proc" / process / "ns/mnt").symlink_to("mnt:[1]")
        (root / "proc/self/mountinfo").write_text("1 2 3 / / rw\n")
        self.fx = root / "vendor/lib64/soundfx"
        self.config = root / "odm/etc/audio_effects_config.xml"
        self.maps = root / "proc/100/maps"
        self.stock = root / "odm/lib64/soundfx/libOplusSpatializerAidl.so"
        self.stock.write_text("spatial")
        self.maps.write_text(f"{self.fx}/{DYNAMICS}\n{root}/vendor/lib64/{AIDL}\n{self.stock}\n")
        (self.fx / "stock.so").write_text("stock")
        (self.fx / DYNAMICS).write_text("new firmware")
        (self.fx / "metadata").write_text("unrelated")
        (root / "odm/etc/dolby/display/stock.cfg").write_text("display")
        (root / "odm/etc/dolby/dax-default-spatializer.xml").write_text("stock tuning")
        (root / "odm/etc/audio_effects_config.xml").write_text(CONFIG)
        (root / "pid").write_text("100\n")
        self.phone.prop("sys.boot_completed", "1")
        self.phone.prop("ro.build.display.id", "CPH2841_17.0.1.200(EX01)")
        for service in ("audioserver", "vendor.audio-hal-aidl"):
            self.phone.prop("init.svc." + service, "running")
        self.overlay = root / "data/adb/atmos-spatializer-trial"
        self.module = self.phone.module("atmos_studio_eq", {})
        self.phone.write(self.module / "compat", """#!/bin/sh
            { [ "$1" = eq ] || [ "$1" = effects ]; } && [ "$2/compat" = "$0" ] && [ -d "$3/soundfx" ] &&
            [ ! -e "$2/incompatible" ] &&
            { [ "$1" = eq ] || [ ! -e "$2/spatial-incompatible" ]; }
        """)
        (self.module / "skip_mount").touch()
        (self.module / LIB).write_bytes(b"test EQ")
        eq = repin((SCRIPT.parents[1] / "trial.sh").read_bytes(), PIN, sha(b"test EQ"))
        self.phone.write(self.module / "trial.sh", self.phone.rewrite(eq.decode()))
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

    def eq(self, command="module-activate"):
        result = self.phone.run(self.module / "trial.sh", command)
        return result.returncode, result.stdout.splitlines()

    def log(self):
        path = self.root / "log"
        lines = path.read_text().splitlines() if path.exists() else []
        path.write_text("")
        return lines

    def test_eq_and_spatial_layers_preserve_updated_firmware(self):
        self.assertEqual(self.eq(), (0, ["checks-passed", "running"]))
        self.assertEqual(self.eq(), (0, ["already-active"]))
        eq_xml = CONFIG.replace('<libraries>', '<libraries>\n        <library name="atmos_eq" path="libatmoseqlab.so"/>')
        eq_xml = eq_xml.replace('<effects>', '<effects>\n        <effect name="atmos_eq" library="atmos_eq" '
                                f'uuid="{EQ_UUID}" type="779c2e00-befa-4cd6-aa01-41efab51c931"/>')
        self.assertEqual(self.config.read_text(), eq_xml)
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))
        self.assertEqual(self.config.read_text(), eq_xml.replace(STOCK_UUID, TRIAL_UUID).replace(
            self.stock.name, patch_vendor.LIBRARY))
        self.assertEqual((self.fx / "metadata").read_text(), "unrelated")
        self.assertEqual((self.fx / DYNAMICS).read_text(), "new firmware")
        self.assertEqual(self.run_script("rollback"), (0, ["stock-restored"]))
        self.assertEqual(self.eq("verify"), (0, ["verified"]))
        self.assertEqual(self.eq("rollback"), (0, ["stock-restored"]))
        self.assertEqual(self.config.read_text(), CONFIG)
        self.assertFalse((self.fx / LIB).exists())

    def test_rollback_of_pre_snapshot_overlays(self):
        self.assertEqual(self.eq()[0], 0)
        eq = self.root / "data/adb/atmos-studio-trial"
        (eq / "before").unlink()
        (eq / "after").unlink()
        files = "".join(f"{sha(path.read_bytes())}  {path.name}\n" for path in sorted(self.fx.glob("*.so")))
        baseline = f"{sha(files.encode())} {sha(self.config.read_bytes())}"
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))
        (self.overlay / "before").write_text(baseline)
        (self.overlay / "after").unlink()
        self.assertEqual(self.run_script("module-verify"), (1, ["stale-overlay"]))
        self.assertEqual(self.run_script("rollback"), (0, ["stock-restored"]))
        self.assertEqual(self.eq("rollback"), (0, ["stock-restored"]))
        self.assertEqual(self.config.read_text(), CONFIG)

    def test_copy_corruption_aborts_before_bind(self):
        (self.phone.bin / "cp").unlink()
        self.phone.stub("cp", """
            /bin/cp "$@" || exit 1
            if [ "$1" = -R ] && [ -f "$3/metadata" ]; then echo damaged > "$3/metadata"; fi
        """)
        for attempt in (self.eq, lambda: self.run_script("module-activate")):
            code, output = attempt()
            self.assertNotEqual(code, 0)
            self.assertIn("stock-restored", output)
            self.assertFalse(any(line.startswith("mount --bind") for line in self.log()))
            self.assertEqual(self.config.read_text(), CONFIG)

    def test_eq_verifies_owned_overlay_and_loaded_effects(self):
        self.assertEqual(self.eq()[0], 0)
        maps = self.root / "proc/101/maps"
        info = self.root / "proc/self/mountinfo"
        for path in (self.fx / LIB, self.fx / DYNAMICS, self.fx / "metadata", self.config, maps, info):
            with self.subTest(path=path):
                saved = path.read_text()
                path.write_text("wrong")
                self.assertNotEqual(self.eq("verify")[0], 0)
                path.write_text(saved)
        for lib in (LIB, DYNAMICS):
            saved = maps.read_text()
            maps.write_text(saved.replace(lib, "missing.so"))
            self.assertNotEqual(self.eq("verify")[0], 0)
            maps.write_text(saved)
        self.config.unlink()
        self.config.write_text((self.root / "data/adb/atmos-studio-trial/config.xml").read_text())
        self.assertNotEqual(self.eq("verify")[0], 0)
        self.assertNotEqual(self.eq("rollback")[0], 0)

    def test_spatial_incompatibility_leaves_eq_running(self):
        (self.module / "spatial-incompatible").touch()
        self.assertEqual(self.eq()[0], 0)
        self.assertEqual(self.run_script("module-activate"), (1, ["incompatible-effects", "refused-before-mount"]))
        self.assertEqual(self.eq("verify")[0], 0)

    def test_refuse_incompatible_host_before_mounting(self):
        def refused():
            for attempt in (self.eq, lambda: self.run_script("module-activate")):
                self.assertNotEqual(attempt()[0], 0)
                self.assertFalse(any(line.startswith("mount") for line in self.log()))

        (self.module / "incompatible").touch()
        refused()
        (self.module / "incompatible").unlink()
        saved = self.maps.read_text()
        self.maps.write_text("")
        refused()
        self.maps.write_text(saved)
        (self.fx / "alias.so").symlink_to(self.fx / "stock.so")
        refused()

    def test_eq_refuses_ambiguous_registration_before_mounting(self):
        for xml in (CONFIG.replace("<libraries>", "<libraries>\n<libraries>"),
                    CONFIG.replace("</effects>", ""),
                    CONFIG.replace('<effects>', '<!--\n<effects>\n-->'),
                    CONFIG.replace(DYNAMICS, "wrong.so"),
                    CONFIG.replace("2.0", "3.0"),
                    CONFIG.replace("other", "atmos_eq"),
                    CONFIG.replace(STOCK_UUID, EQ_UUID.upper())):
            with self.subTest(xml=xml):
                self.config.write_text(xml)
                self.assertEqual(self.eq(), (1, ["incompatible-effects-config"]))
        self.config.write_text(CONFIG)
        (self.fx / LIB).write_text("already installed")
        self.assertNotEqual(self.eq()[0], 0)
        self.assertFalse(any(line.startswith("mount") for line in self.log()))

    def test_spatial_refuses_duplicates_and_filename_collisions(self):
        for xml in (CONFIG.replace("<libraries>", "<libraries>\n<libraries>"),
                    CONFIG.replace("other", "spatializersw"),
                    CONFIG.replace("other", TRIAL_UUID),
                    CONFIG.replace(self.stock.name, "wrong.so"),
                    CONFIG.replace('<effects>', '<!--\n<effects>\n-->')):
            with self.subTest(xml=xml):
                self.config.write_text(xml)
                self.assertEqual(self.run_script("module-activate"), (1, ["incompatible-effects", "refused-before-mount"]))
        self.config.write_text(CONFIG)
        (self.fx / patch_vendor.DEPENDENCIES[0]).write_text("system copy")
        self.assertEqual(self.run_script("module-activate"), (1, ["incompatible-effects", "refused-before-mount"]))
        self.assertFalse(any(line.startswith("mount") for line in self.log()))

    def test_spatial_checks_unrelated_files_and_restored_tuning(self):
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))
        (self.fx / "metadata").write_text("changed")
        self.assertNotEqual(self.run_script("module-verify")[0], 0)
        (self.root / "odm/etc/dolby.stock/display/stock.cfg").write_text("changed")
        self.assertEqual(self.run_script("rollback"), (1, ["stock-unverified"]))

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
        for build in ("CPH2841_16.1.0.100(EX01)", "PMA110_16.1.0.100(CN01)",
                      "PMA110_18.1.0.100(CN01)", "PMA110_170.1.0.100(CN01)",
                      "PMA111_17.1.0.100(CN01)"):
            with self.subTest(build=build):
                self.phone.prop("ro.build.display.id", build)
                self.assertNotEqual(self.eq()[0], 0)
                self.assertNotEqual(self.run_script("module-activate")[0], 0)
                self.assertFalse(self.overlay.exists())
                self.assertFalse(any(line.startswith("mount") for line in self.log()))
        self.phone.prop("ro.build.display.id", "CPH2841_17.1.0.100(EX01)")
        self.assertEqual(self.run_script("module-activate"), (0, ["running"]))

    def test_pma110_coloros_17(self):
        self.phone.prop("ro.build.display.id", "PMA110_17.1.0.100(CN01)")
        self.assertEqual(self.eq(), (0, ["checks-passed", "running"]))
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
