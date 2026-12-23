"""Offline package and shell checks with no device or audio service access."""
import hashlib
from os import link
from pathlib import Path
import re
import subprocess
import tempfile
import unittest
from unittest.mock import patch
from zipfile import ZipFile

from module.fake_phone import SHELL
from product.effect.studio_module import build_zip


HERE = Path(__file__).resolve().parent
TRIAL = HERE.parent / "trial.sh"


class Package(unittest.TestCase):
    def test_overlay_digests_match_the_pinned_library(self):
        # trial.sh pins the stock effects folder with and without the EQ library.
        script = TRIAL.read_text()
        pins = dict(re.findall(r"^(tree|labsha|protree)=([0-9a-f]{64})$", script, re.M))
        stock = (HERE / "soundfx.sha256").read_text().splitlines()
        def tree(lines):
            ordered = sorted(lines, key=lambda line: line.split()[1])
            return hashlib.sha256("".join(line + "\n" for line in ordered).encode()).hexdigest()
        self.assertEqual(pins["labsha"], build_zip.PIN)
        self.assertEqual(tree(stock), pins["tree"])
        self.assertEqual(tree(stock + [f"{pins['labsha']}  libatmoseqlab.so"]), pins["protree"])

    def test_rejects_wrong_library(self):
        with tempfile.TemporaryDirectory() as tmp:
            library, output = Path(tmp) / "lib.so", Path(tmp) / "studio.zip"
            library.write_bytes(b"unexpected library")
            with self.assertRaisesRegex(ValueError, "pinned Atmos EQ Studio"):
                build_zip.build(library, output)
            self.assertFalse(output.exists())

    def test_deterministic_payload_and_hooks(self):
        with tempfile.TemporaryDirectory() as tmp:
            library, output, second = (Path(tmp) / name for name in ("lib.so", "studio.zip", "second.zip"))
            data = b"synthetic pinned library"
            library.write_bytes(data)
            with patch.object(build_zip, "PIN", build_zip.sha(data)):
                build_zip.build(library, output)
                build_zip.build(library, second)
                with self.assertRaises(FileExistsError):
                    build_zip.build(library, output)
            self.assertEqual(output.read_bytes(), second.read_bytes())
            with ZipFile(output) as zipfile:
                self.assertEqual(zipfile.namelist(), [
                    "action.sh", "boot-completed.sh", "common.sh", "customize.sh",
                    "libatmoseqlab.so", "module.prop", "skip_mount", "trial.sh",
                ])
                self.assertEqual(zipfile.read("libatmoseqlab.so"), data)
                self.assertEqual(zipfile.read("trial.sh"), TRIAL.read_bytes())
                self.assertIn(b"id=atmos_studio_eq\n", zipfile.read("module.prop"))
                self.assertEqual(zipfile.read("skip_mount"), b"")
                for hook in ("action.sh", "boot-completed.sh", "trial.sh"):
                    self.assertEqual(zipfile.getinfo(hook).external_attr >> 16, 0o100755)

    def test_payload_pin_is_shared(self):
        self.assertIn(build_zip.PIN, TRIAL.read_text())
        self.assertIn(build_zip.PIN, (HERE / "common.sh").read_text())


class Activation(unittest.TestCase):
    def run_module(self, scenario):
        with tempfile.TemporaryDirectory() as tmp:
            result = subprocess.run([SHELL, "-c", """
                MOD=$1
                . "$2/common.sh"
                compatible() { [ "$case_name" != firmware ]; }
                payload() { [ "$case_name" != payload ]; }
                trial() {
                    touch "$MOD/attempted"
                    case "$case_name" in
                        busy) echo audio-busy; exit 1 ;;
                        active) echo already-active ;;
                        rollback) printf 'checks-passed\nstock-restored\n'; exit 1 ;;
                        failed) printf 'checks-passed\nrollback-failed\n'; exit 1 ;;
                        closed) echo module-gate-closed; exit 1 ;;
                        new) printf 'checks-passed\nrunning\n' ;;
                        *) exit 1 ;;
                    esac
                }
                case_name=$3
                flock() { [ "$case_name" != locked ]; }
                case "$case_name" in disable|remove|update) touch "$MOD/$case_name" ;; esac
                activate
            """, "test", tmp, str(HERE), scenario], capture_output=True, text=True)
            status = Path(tmp) / "status"
            attempted = (Path(tmp) / "attempted").exists()
            self.assertFalse((Path(tmp) / "status.tmp").exists())
            return result.returncode, status.read_text().strip() if status.exists() else "", attempted

    def test_idle_fresh_and_verified_active(self):
        self.assertEqual(self.run_module("new"), (0, "ready", True))
        self.assertEqual(self.run_module("active"), (0, "already-active", True))

    def test_activation_refused(self):
        for scenario in ("disable", "remove", "update"):
            self.assertEqual(self.run_module(scenario), (1, "inactive", False))
        for scenario in ("firmware", "payload"):
            self.assertEqual(self.run_module(scenario), (1, "check-failed", False))
        self.assertEqual(self.run_module("unknown"), (1, "check-failed", True))
        self.assertEqual(self.run_module("locked"), (1, "", False))
        self.assertEqual(self.run_module("closed"), (1, "inactive", True))
        self.assertEqual(self.run_module("busy"), (1, "audio-busy", True))

    def test_rollback_status(self):
        self.assertEqual(self.run_module("rollback"), (1, "stock-restored", True))
        self.assertEqual(self.run_module("failed"), (1, "reboot-required", True))

    def test_existing_trial_requires_owned_mounts_and_both_effects(self):
        verify = TRIAL.read_text().split("pro_verify() {", 1)[1].split("\nmodule_ready() {", 1)[0]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "fx").mkdir()
            (root / "trial" / "fx").mkdir(parents=True)
            for target in ("effect", "config"):
                (root / target).touch()
            link(root / "effect", root / "fx" / "effect")
            link(root / "effect", root / "trial" / "fx" / "effect")
            link(root / "config", root / "trial" / "config.xml")
            for scenario in ("active", "unmounted", "unowned", "bad-config", "no-stock-map", "no-effect-map"):
                with self.subTest(scenario=scenario):
                    result = subprocess.run([SHELL, "-c", "pro_verify() {" + verify + """
                        pro=$1/trial
                        fx=$1/fx
                        config=$1/config
                        lab=effect stock=stock labsha=lab original=original protree=tree procfg=config
                        scenario=$2
                        mounted() { [ "$scenario" != unmounted ] || [ "$1" != "$config" ]; }
                        digest() {
                            case "$1" in
                                "$fx/$lab") echo lab ;;
                                "$fx/$stock") echo original ;;
                                "$config") if [ "$scenario" != bad-config ]; then echo config; fi ;;
                            esac
                        }
                        tree_digest() { echo tree; }
                        verify() { [ "$scenario" != "no-$1-map" ]; }
                        if [ "$scenario" = unowned ]; then config=$1/other; touch "$config"; fi
                        pro_verify
                    """, "test", tmp, scenario], capture_output=True, text=True)
                    self.assertEqual(result.returncode, 0 if scenario == "active" else 1)

    def test_workspace_only_removes_a_stale_empty_unmounted_directory(self):
        workspace = TRIAL.read_text().split("workspace_ready() {", 1)[1].split("\npro_trial() {", 1)[0]
        for scenario in ("absent", "empty", "populated", "mounted", "symlink", "legacy"):
            with self.subTest(scenario=scenario), tempfile.TemporaryDirectory() as tmp:
                root = Path(tmp)
                directory = root / "workspace"
                if scenario in ("empty", "populated", "mounted", "legacy"):
                    directory.mkdir()
                if scenario == "populated":
                    (directory / "payload").touch()
                if scenario == "symlink":
                    directory.symlink_to(root / "missing")
                result = subprocess.run([SHELL, "-c", "workspace_ready() {" + workspace + """
                    pro=$1
                    scenario=$2
                    module=module
                    if [ "$scenario" = legacy ]; then module=; fi
                    mounted() { [ "$scenario" = mounted ]; }
                    workspace_ready
                """, "test", str(directory), scenario], capture_output=True, text=True)
                success = scenario in ("absent", "empty")
                self.assertEqual(result.returncode == 0, success)
                self.assertEqual(directory.exists() or directory.is_symlink(), not success)

    def test_idle_gate_rejects_partial_or_busy_dumps(self):
        shell = TRIAL.read_text().split("idle() {", 1)[1].split("\nverify() {", 1)[0]
        for scenario in ("idle", "partial", "call", "mode", "playing", "recording", "missing", "duplicate", "malformed"):
            with self.subTest(scenario=scenario):
                result = subprocess.run([SHELL, "-c", "idle() {" + shell + """
                    timeout() {
                        case "$3" in
                            telephony.registry)
                                if [ "$scenario" = call ]; then echo mCallState=1; else echo mCallState=0; fi
                                [ "$scenario" != partial ] ;;
                            audio)
                                if [ "$scenario" != mode ]; then echo 'mAudioModeOwner: AudioModeInfo[mMode=0, mPid=0,'; fi
                                if [ "$scenario" = playing ]; then echo 'AudioPlaybackConfiguration piid:1 state:started'; fi
                                return 0 ;;
                            media.audio_flinger)
                                echo 'Output thread 1'
                                if [ "$scenario" != missing ]; then echo '  0 Tracks'; fi
                                if [ "$scenario" = duplicate ]; then echo '  0 Tracks'; echo 'Output thread 2'; fi
                                if [ "$scenario" = malformed ]; then echo '1 Tracks of which 1 are active'; fi
                                if [ "$scenario" = recording ]; then echo 'Record thread 1'; fi
                                return 0 ;;
                        esac
                    }
                    scenario=$1
                    idle
                """, "test", scenario], capture_output=True, text=True)
                self.assertEqual(result.returncode, 0 if scenario == "idle" else 1)

    def test_shell_syntax(self):
        for script in (*HERE.glob("*.sh"), TRIAL):
            subprocess.run([SHELL, "-n", str(script)], check=True)


class Combined(unittest.TestCase):
    def test_speaker_transfer(self):
        from xml.etree import ElementTree
        speaker = build_zip.speaker
        base_names = ("Dynamic", "Movie", "Music", "Voice", "long_video", "short_video", "navigation")

        def ep(kind, virt, sb, vmb, dvle, ieq, ieq_amt, deon, de_amt, de_steer):
            return (
                f'<endpoint_type id="{kind}">'
                f'<include ieq_preset="2"/>'
                f'<ieq-enable value="{ieq}"/>'
                f'<ieq-amount value="{ieq_amt}"/>'
                f'<mi-dialog-enhancer-steering-enable value="{de_steer}"/>'
                f'<dialog-enhancer-enable value="{deon}"/>'
                f'<dialog-enhancer-amount value="{de_amt}"/>'
                f'<surround-boost value="{sb}"/>'
                f'<volmax-boost value="{vmb}"/>'
                f'<volume-leveler-enable value="{dvle}"/>'
                f'<volume-leveler-amount value="0"/>'
                f'<virtualizer-enable value="{virt}"/>'
                f'</endpoint_type>'
            )

        def fixture(is_dap):
            presets = "".join(
                f'  <preset id="{i}" type="geq"><data/></preset>\n' for i in range(7)
            ) if not is_dap else ""
            profiles = []
            for i, name in enumerate(base_names):
                is_movie = (name == "Movie")
                if is_dap:
                    spk = ep("speaker", "true" if is_movie else "false",
                             "32" if is_movie else "0", "32" if is_movie else "16",
                             "true", "false" if is_movie else "true",
                             "6" if is_movie else "9",
                             "true" if is_movie else "false", "6", "false")
                else:
                    spk = ep("speaker", "true", "96", "0", "true", "false", "6", "false", "0", "false")
                hp = ep("headphone", "true",
                        "96" if is_movie else "0", "32" if is_movie else "0",
                        "false" if is_movie else "true",
                        "false" if is_movie else "true", "6",
                        "true" if name == "Voice" else "false",
                        "4" if name == "Voice" else "0",
                        "true" if name == "Voice" else "false")
                ot = ep("other", "true",
                        "96" if is_movie else "0", "32" if is_movie else "0",
                        "false" if is_movie else "true",
                        "false" if is_movie else "true", "6",
                        "true" if name == "Voice" else "false",
                        "4" if name == "Voice" else "0",
                        "true" if name == "Voice" else "false")
                cfg = "movie-cfg" if is_movie else "music-cfg"
                profiles.append(
                    f'  <profile id="{i}" name="{name}" group="spatializer">'
                    f'<data><cfg value="{cfg}"/>{spk}{hp}{ot}</data></profile>'
                )
            tuning = (
                '\n  <tuning name="headphone_spatializer" endpoint_type="headphone">'
                '<data><audio-optimizer-enable value="true"/><regulator-enable value="true"/></data>'
                '</tuning>'
            ) if not is_dap else ""
            return ("<data>\n" + presets + "\n".join(profiles) + tuning + "\n</data>").encode()

        base, dap = fixture(False), fixture(True)
        with patch.object(speaker, "BASE", build_zip.sha(base)), \
             patch.object(speaker, "DAP", build_zip.sha(dap)):
            for keep in (False, True):
                out = speaker.transfer(base, dap, keep)
                root = ElementTree.fromstring(out)
                self.assertEqual([int(e.attrib["id"]) for e in root.findall("./preset[@type='geq']")],
                                 list(range(8)))
                profiles = root.findall("./profile")
                self.assertEqual([int(p.attrib["id"]) for p in profiles], list(range(8)))
                for slot, prof in enumerate(profiles):
                    sb = bool(slot & 1)
                    lv = bool(slot & 2)
                    ieq = bool(slot & 4)
                    self.assertEqual(prof.find("./data/cfg").attrib["value"],
                                     "movie-cfg" if sb else "music-cfg")
                    spk = prof.find("./data/endpoint_type[@id='speaker']")
                    self.assertEqual(spk.find("dialog-enhancer-enable").attrib["value"], "false")
                    self.assertEqual(spk.find("dialog-enhancer-amount").attrib["value"], "0")
                    self.assertEqual(spk.find("mi-dialog-enhancer-steering-enable").attrib["value"], "false")
                    self.assertEqual(spk.find("volume-leveler-enable").attrib["value"], "true" if lv else "false")
                    self.assertEqual(spk.find("volume-leveler-amount").attrib["value"], "0")
                    self.assertEqual(spk.find("ieq-enable").attrib["value"], "true" if ieq else "false")
                    self.assertEqual(spk.find("ieq-amount").attrib["value"], "9" if ieq else "6")
                    self.assertEqual(spk.find("virtualizer-enable").attrib["value"],
                                     "true" if (sb or keep) else "false")
                    for kind in ("headphone", "other"):
                        ep_el = prof.find(f"./data/endpoint_type[@id='{kind}']")
                        self.assertEqual(ep_el.find("surround-boost").attrib["value"], "96" if sb else "0")
                        self.assertEqual(ep_el.find("volmax-boost").attrib["value"], "32" if sb else "0")
                        self.assertEqual(ep_el.find("volume-leveler-enable").attrib["value"],
                                         "true" if lv else "false")
                        self.assertEqual(ep_el.find("volume-leveler-amount").attrib["value"], "0")
                        self.assertEqual(ep_el.find("ieq-enable").attrib["value"], "true" if ieq else "false")
                        self.assertEqual(ep_el.find("dialog-enhancer-enable").attrib["value"], "false")
                hp_tuning = root.find("./tuning[@name='headphone_spatializer']/data")
                self.assertEqual(hp_tuning.find("audio-optimizer-enable").attrib["value"], "false")
                self.assertEqual(hp_tuning.find("regulator-enable").attrib["value"], "true")
            for old, new in ((base + b" ", dap), (base, dap + b" ")):
                with self.assertRaises(ValueError):
                    speaker.transfer(old, new)

    def test_speaker_options_require_inputs(self):
        for dap, keep in ((None, False), (Path("dap.xml"), True)):
            with self.assertRaisesRegex(ValueError, "--lfe requires"):
                build_zip.build(None, None, None, dap, keep, Path("lfe.so"))
        with self.assertRaisesRegex(ValueError, "requires --spatial"):
            build_zip.build(None, None, speaker_dap=Path("dap.xml"))
        with self.assertRaisesRegex(ValueError, "requires --speaker-dap"):
            build_zip.build(None, None, keep_virtualizer=True)
        with self.assertRaisesRegex(ValueError, "single original"):
            build_zip.repin(b"pin pin", "pin", "replacement")

    def test_combined_payload(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            library = root / "lib.so"
            library.write_bytes(b"studio")
            script = (HERE.parent / "spatial/oppo_spatializer_trial.sh").read_text()
            names = sorted(script.split('needed="')[1].split('"')[0].split())
            for name in names:
                (root / name).write_bytes(name.encode())
            (root / "extra.so").touch()
            manifest = "".join(f"{build_zip.sha(name.encode())}  {name}\n" for name in names).encode()
            with patch.object(build_zip, "PIN", build_zip.sha(b"studio")):
                with self.assertRaises(ValueError):
                    build_zip.build(library, root / "bad.zip", root)
                original_sha = build_zip.sha
                def fixture_sha(data):
                    return build_zip.SPATIAL_PIN if data == manifest else original_sha(data)

                with patch.object(build_zip, "sha", fixture_sha):
                    build_zip.build(library, root / "ok.zip", root)
                    adapter = root / "extra.so"
                    with patch.object(build_zip.speaker, "transfer", return_value=b"speaker"):
                        with self.assertRaisesRegex(ValueError, "Unexpected speaker LFE"):
                            build_zip.build(library, root / "bad.zip", root, library, lfe=adapter)
                        with patch.object(build_zip, "LFE_PIN", build_zip.sha(b"")):
                            build_zip.build(library, root / "lfe.zip", root, library, lfe=adapter)
                    with ZipFile(root / "lfe.zip") as archive:
                        self.assertIn("spatial/libstudiolfe.so", archive.namelist())
                        self.assertIn(b"lib=libstudiolfe.so", archive.read("spatial.sh"))
                        digest = build_zip.sha(archive.read("spatial/SHA256SUMS"))
                        self.assertIn(digest.encode(), archive.read("common.sh"))
                with ZipFile(root / "ok.zip") as archive:
                    self.assertEqual(archive.read("spatial/SHA256SUMS"), manifest)
                    self.assertNotIn("spatial/extra.so", archive.namelist())
                    self.assertIn("monitor.sh", archive.namelist())
        self.assertIn(build_zip.SPATIAL_PIN, (HERE / "common.sh").read_text())

    def test_recovery_gate(self):
        for scenario, expected in [
            ("failed", ["studio", "studio-only-retry-required"]),
            ("locked", ["recovery-in-progress"]),
            ("healthy", ["spatial-active"]),
        ]:
            with self.subTest(scenario=scenario), tempfile.TemporaryDirectory() as tmp:
                result = subprocess.run([SHELL, "-c", """
                    MOD=$1
                    scenario=$2
                    . "$3/route.sh"
                    touch "$MOD/spatial.failed"
                    getprop() { echo 1; }
                    flock() { [ "$scenario" = failed ]; }
                    spatial() { [ "$1" != module-verify ] || [ "$scenario" != healthy ] || echo verified; }
                    trial() { echo studio; }
                    status() { echo "$1"; }
                    activate_route boot
                """, "test", tmp, scenario, str(HERE)], capture_output=True, text=True)
                self.assertEqual(result.stdout.splitlines(), expected)
                self.assertEqual(result.returncode == 0, scenario == "healthy")
