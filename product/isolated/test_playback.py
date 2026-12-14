"""Replay Android 17 sibling V1/V2 captures, including the separate native controls."""
import json
from pathlib import Path
import sys
import unittest

ROOT = Path(__file__).resolve().parents[2]
sys.path.insert(0, str(ROOT / "public_probe"))
from accept import check

EVIDENCE = ROOT / "evidence/v1"
V1 = "version=1 hash=d4c3897135ef9475dee2021ac39a41ae79c7690e"
V2 = "version=2 hash=2f7448ba8211c5cd1de7bd6c17fe7c5fd034ebbe"
STORE = "android.hardware.media.c2.IComponentStore/"


def inputs(directory, mode):
    path = EVIDENCE / directory / mode
    return [(path / "remote.log").read_text(),
            [json.loads(line) for line in (path / "public.jsonl").read_text().splitlines()],
            "default1", (path / "codec.log").read_text(), mode,
            directory.endswith("full"), "ck-" in directory]


class PlaybackTests(unittest.TestCase):
    def test_real_runs(self):
        for run in ("short", "full", "ck-short", "ck-full", "ck-reboot", "v2-ck-short", "v2-ck-full"):
            with self.subTest(run=run):
                path = EVIDENCE / run
                expected = V2 if run.startswith("v2-") else V1
                self.assertEqual((path / "version.log").read_text().splitlines(),
                                 [STORE + "default " + V2, STORE + "default1 " + expected])
                device = (path / "device.log").read_text().splitlines()
                self.assertEqual(device[2:5], ["Enforcing", "aidl", "running"])
                params = (ROOT / ("evidence/isolated" if expected == V2 else "evidence/v1")
                          / "VerifiedBootParams.textproto").read_text()
                self.assertEqual(len(device[1]), 64)
                self.assertIn("androidboot.vbmeta.digest=" + device[1], params)
                for mode in ("name", "mime"):
                    args = inputs(run, mode)
                    self.assertEqual(args[0], (path / "remote.log").read_text())
                    self.assertEqual(args[1][4]["creation"], mode)
                    report = check(*args)
                    self.assertTrue(all(report.values()), report)
                    self.assertEqual("clearkey_joc" in report, "ck-" in run)

    def test_clear_input_cannot_pass_as_encrypted(self):
        args = inputs("short", "mime")
        args[-1] = True
        report = check(*args)
        self.assertFalse(report["clearkey_joc"])
        self.assertFalse(report["clearkey_aac"])

    def test_reject_partial_encryption_or_playback(self):
        for field, value in [("media_crypto", False), ("encrypted_access_units", 99),
                             ("release_error", "failed"), ("drm_release_error", "failed"),
                             ("secure_decoder_required", True), ("drm_scheme", "other")]:
            args = inputs("ck-short", "mime")
            args[1][4][field] = value
            self.assertFalse(check(*args)["clearkey_joc"], field)
        for field in ("target_frames", "written_frames", "final_head_frames", "sample_rate_hz"):
            args = inputs("ck-short", "name")
            args[1][4]["playback"][field] -= 1
            self.assertFalse(check(*args)["clearkey_joc"], field)

    def test_capability_boundary(self):
        rows = [json.loads(s) for s in (EVIDENCE / "drm.jsonl").read_text().splitlines()]
        schemes = {r["scheme"]: r["value"] for r in rows if r["kind"] == "scheme"}
        self.assertIs(schemes["Widevine"], False)
        self.assertIs(schemes["ClearKey"], True)
        joc = [r for r in rows if r["kind"] == "decoder" and r["mime"] == "audio/eac3-joc"]
        self.assertEqual(len(joc), 1)
        self.assertIs(joc[0]["secure_playback_supported"], False)


class DefaultNineTests(unittest.TestCase):
    evidence = ROOT / "evidence/default9"

    def test_live_version_and_encrypted_output(self):
        for run in ("ck-full", "repeat-short"):
            folder = self.evidence / run
            self.assertEqual((folder / "version.log").read_text().splitlines(),
                             [STORE + "default " + V2, STORE + "default9 " + V1])
            device = (folder / "device.log").read_text().splitlines()
            self.assertEqual(device[2:5], ["Enforcing", "aidl", "running"])
            self.assertIn("androidboot.vbmeta.digest=" + device[1],
                          (self.evidence / "VerifiedBootParams.textproto").read_text())
            for mode in ("mime", "name"):
                path = folder / mode
                logs = [(path / "remote.log").read_text(),
                        [json.loads(x) for x in (path / "public.jsonl").read_text().splitlines()],
                        "default9", (path / "codec.log").read_text(), mode, run == "ck-full", True, True]
                report = check(*logs)
                self.assertEqual(report, json.loads((path / "check.json").read_text()))
                self.assertTrue(all(report.values()))
                logs[2] = "default1"
                self.assertFalse(check(*logs)["public_reference"])

    def test_only_registration_inputs_differ(self):
        def files(folder):
            return {name: sha for sha, name in (line.split() for line in
                    (folder / "files.log").read_text().splitlines())}
        registered = files(self.evidence)
        control = self.evidence / "control"
        for name in ("init/android.hardware.media.c2-default-service.rc",
                     "vintf/manifest/android.hardware.media.c2-default-service.xml"):
            registered.pop("etc/" + name)
        self.assertEqual(registered, files(control))
        self.assertIn("Dolby interface=no", (control / "native.log").read_text())
        rows = [json.loads(x) for x in (control / "public.jsonl").read_text().splitlines()]
        self.assertEqual(rows[-1]["aac_control"], "success")
        self.assertEqual(rows[-1]["decoder_discovery"], "unavailable")
        self.assertEqual(rows[-1]["dolby_joc"], "unavailable")

    def test_startup_order(self):
        for name in ("first.log", "repeat.log"):
            data = (self.evidence / name).read_text()
            events = ["Parsing file /vendor/etc/init/", "starting service 'servicemanager'",
                      "getDeviceHalManifest: Successfully processed", "processing action (post-fs-data)",
                      "starting service 'atmos-goldfish'", "IComponentStore/default9 in device"]
            indexes = [data.index(event) for event in events]
            self.assertEqual(indexes, sorted(indexes))


class RegistrationControlTests(unittest.TestCase):
    evidence = ROOT / "evidence/registration9"

    def test_registration_inputs_and_results(self):
        def hashes(folder):
            return {name: sha for sha, name in (line.split() for line in
                    (folder / "files.log").read_text().splitlines())}

        positive = hashes(ROOT / "evidence/default9")
        rc = "etc/init/android.hardware.media.c2-default-service.rc"
        manifest = "etc/vintf/manifest/android.hardware.media.c2-default-service.xml"
        for mode, state in (("init-only", "0 0"), ("manifest-only", "1 0"),
                            ("delayed", "1 1"), ("demand", "1 1")):
            with self.subTest(mode=mode):
                folder = self.evidence / mode
                files = hashes(folder)
                expected = positive.copy()
                if mode == "init-only":
                    del expected[manifest]
                elif mode == "manifest-only":
                    del expected[rc]
                else:
                    self.assertNotEqual(files.pop(rc), expected.pop(rc))
                self.assertEqual(files, expected)
                query = folder / "query"
                device = (query / "device.log").read_text().splitlines()
                self.assertIn("androidboot.vbmeta.digest=" + device[1],
                              (folder / "VerifiedBootParams.textproto").read_text())
                self.assertEqual(device[2:4], ["Enforcing", "1"])
                stores = (query / "stores.log").read_text().splitlines()
                self.assertIn("store default 1 1", stores)
                self.assertIn("store default9 " + state, stores)
                self.assertEqual("declared default9" in stores, state.startswith("1"))
                codecs = (query / "codecs.log").read_text().splitlines()
                if mode == "manifest-only":
                    self.assertEqual(codecs, ["status=124"])
                else:
                    self.assertEqual(codecs[-1], "status=0")
                    self.assertIn("audio/mp4a-latm decoder=c2.android.aac.decoder", codecs)
                    expected_joc = "null" if mode == "init-only" else "c2.dolby.eac3.decoder.eac3-joc"
                    self.assertIn("audio/eac3-joc decoder=" + expected_joc, codecs)

    def test_service_lifecycles(self):
        def log(mode):
            return (self.evidence / mode / "startup.log").read_text()
        self.assertIn("exited with status 2", log("init-only"))
        self.assertIn("Could not find 'aidl/" + STORE + "default9'", log("manifest-only"))
        delayed = log("delayed")
        self.assertLess(delayed.index("sys.boot_completed=1"), delayed.index("starting service 'atmos-goldfish'"))
        self.assertIn("received SIGSYS", delayed)
        self.assertIn("started service 'atmos-goldfish'", delayed.split("received SIGSYS")[-1])
        demand = log("demand")
        self.assertIn("Processed ctl.interface_start for 'aidl/" + STORE + "default9'", demand)
        self.assertEqual(demand.count("started service 'atmos-goldfish'"), 1)
        self.assertNotIn("received SIGSYS", demand)

    def test_encrypted_runs_after_registration(self):
        for mode, run in (("canoe", "ck-short"), ("demand", "ck-short"), ("demand", "ck-full"), ("delayed", "ck-full")):
            folder = self.evidence / mode / run
            self.assertEqual((folder / "version.log").read_text().splitlines(),
                             [STORE + "default " + V2, STORE + "default9 " + V1])
            for creation in ("mime", "name"):
                folder_mode = folder / creation
                result = check((folder / "remote.log").read_text(),
                               [json.loads(row) for row in (folder_mode / "public.jsonl").read_text().splitlines()],
                               "default9", (folder_mode / "codec.log").read_text(),
                               creation, run == "ck-full", True, True)
                self.assertEqual(result, json.loads((folder_mode / "check.json").read_text()))
                self.assertTrue(all(result.values()))

    def test_canoe_round_trip(self):
        folder = self.evidence / "canoe"
        merged = json.loads((folder / "query/manifest.log").read_text())
        self.assertEqual(merged["device"]["default9"], 1)
        self.assertEqual(merged["service"], "Service " + STORE + "default9: found")
        self.assertIn("store default9 1 1", (folder / "query/stores.log").read_text())
        live = json.loads((self.evidence / "oppo-manifest.json").read_text())
        self.assertEqual(live["device"], {"default": 1})
        self.assertEqual(live["framework"], {"software": 2})
        self.assertEqual(live["service"], "Service " + STORE + "default9: not found")
        startup = (folder / "startup.log").read_text()
        self.assertNotIn("SIGSYS", startup)
        self.assertEqual(startup.count("started service 'vendor-dolby-media-c2-hal'"), 1)
        identity = (folder / "query/identity.log").read_text().splitlines()
        self.assertEqual(identity[0], "running")
        user, pid = identity[1].split()[1:3]
        self.assertEqual(user, "mediacodec")
        self.assertIn("pid=" + pid + ",uid=1046,sid=u:r:mediacodec:s0", startup)
        self.assertIn(identity[1].split()[-1], (folder / "ck-short/device.log").read_text())
        files = (folder / "files.log").read_text()
        for line in identity[2:]:
            sha, name = line.split()
            self.assertIn(sha + " " + name.split("/vendor/")[1], files)
        for line in (self.evidence / "target-libraries.log").read_text().splitlines()[:3]:
            sha, name = line.split()
            self.assertIn(sha + " lib64/atmos/" + Path(name).name, files)

    def test_late_mount_and_restart(self):
        base = self.evidence / "reload"
        digest = (base / "VerifiedBootParams.textproto").read_text().split("androidboot.vbmeta.digest=")[1].split()[0]
        real = "335e923efaedfb3069008ca8e59e0dfaa0e8fd12f4ce96ee5b7bafdcbeeaf313"
        empty = "ecb3fa014bf1ef5155fa4a60e3b8278c99fdf4767c34b2667e0137e891509861"
        for run in (base, base / "repeat", base / "control"):
            trial = run.name != "control"
            self.assertIn(digest, (run / "identity.log").read_text())
            stages = ("before", "mounted", "after") if trial else ("before", "after")
            for stage in stages:
                folder = run / stage
                state = (folder / "state.log").read_text().splitlines()
                self.assertEqual(state[1], "Enforcing")
                self.assertIn("init 1 1", state)
                manager = next(row for row in state if row.startswith("servicemanager "))
                if stage == "before":
                    boot, original = state[3], manager
                self.assertEqual(state[3], boot)
                self.assertEqual(manager != original, stage == "after")
                mounted = trial and stage != "before"
                views = (folder / "views.log").read_text()
                self.assertEqual(views.count(real if mounted else empty), 3)
                self.assertIn("/proc/" + manager.split()[1] + "/root/vendor/", views)
                self.assertEqual(json.loads((folder / "dm.json").read_text()),
                                 {"default": 2, "default9": 1} if mounted else {"default": 2})
                stores = (folder / "stores.log").read_text().splitlines()
                self.assertIn("store default 1 1", stores)
                self.assertIn("store software 1 1", stores)
                declared = trial and stage == "after"
                self.assertEqual("declared default9" in stores, declared)
                self.assertIn("store default9 1 0" if declared else "store default9 0 0", stores)
            log = (run / "startup.log").read_text()
            self.assertIn("reboot,Checkpoint commit failed", log)
            self.assertEqual("started service 'vendor-dolby-media-c2-hal'" in log, trial)
        handles = (base / "repeat/handles.log").read_text()
        self.assertIn("store default9 1 1", handles)
        self.assertIn(STORE + "default9 " + V1, handles)
        self.assertIn("version-verified", handles)
        before = (base / "control/vold-before.log").read_text().splitlines()
        after = (base / "control/vold-after.log").read_text().splitlines()
        self.assertEqual(before, [after[0], "Service vold: found"])
        self.assertEqual(after[1:], ["running", "Service vold: not found"])

    def test_vold_restart_reboots_instead_of_recovering(self):
        base = self.evidence / "reload"
        for name in ("voldone", "voldcontrol", "voldlive"):
            with self.subTest(name=name):
                run = base / name
                identity = (run / "identity.log").read_text()
                self.assertIn("androidboot.vbmeta.digest=" + identity.splitlines()[1],
                              (base / "VerifiedBootParams.textproto").read_text())
                self.assertIn("reboot_on_failure reboot,vold-failed", identity)
                before = (run / "before/state.log").read_text().splitlines()
                stable = (run / "stable/state.log").read_text().splitlines()
                self.assertNotEqual(before[3], stable[3])
                self.assertIn("Service vold: found", before)
                self.assertIn("Service vold: found", stable)
                if name != "voldcontrol":
                    self.assertEqual(json.loads((run / "mounted/dm.json").read_text())["default9"], 1)
                    self.assertIn("store default9 0 0", (run / "mounted/stores.log").read_text())
                sequence = (run / "sequence.log").read_text()
                self.assertLess(sequence.index("Service vold: not found"), sequence.index("Service vold: found"))
                if name == "voldlive":
                    live, lost = sequence.split("live-confirmed")
                    self.assertIn("store default9 1 1", live)
                    self.assertIn(STORE + "default9 " + V1, live)
                    self.assertIn("store default9 1 0", lost)
                events = (run / "events.log").read_text()
                stopped = events.index("Service vold has 'reboot_on_failure'")
                self.assertLess(events.index("Service 'servicemanager'"), stopped)
                self.assertLess(stopped, events.index("Entering shutdown mode"))
                self.assertLess(events.index("Entering shutdown mode"),
                                events.index("started service 'vold' has pid", stopped))
                self.assertIn("Restarting system with command 'vold-failed'", events)
                self.assertNotIn("Checkpoint commit failed", events)
                self.assertEqual(json.loads((run / "stable/dm.json").read_text()), {"default": 2})
                final = (run / "final.log").read_text()
                for value in (stable[3], "RUNNING_UNLOCKED", "emulated;0 mounted", "Service vold: found",
                              "store default 1 1", "store software 1 1", "store default9 0 0"):
                    self.assertIn(value, final)
