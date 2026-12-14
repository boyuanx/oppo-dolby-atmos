"""Live software-service evidence and rejection cases. Does not contact ADB."""
import json
from pathlib import Path
import unittest

from accept import check

RUN = Path(__file__).resolve().parents[1] / "evidence/software-service"


def read_run(group, mode):
    path = RUN / group / mode
    return [(RUN / "remote.log").read_text(),
            [json.loads(line) for line in (path / "public.jsonl").read_text().splitlines()],
            "software", (path / "codec.log").read_text(), mode,
            group.endswith("full"), group.startswith("ck-")]


class SoftwareService(unittest.TestCase):
    def test_matrix(self):
        runs = set()
        for group in ("short", "full", "ck-short", "ck-full"):
            for mode in ("name", "mime"):
                with self.subTest(group=group, mode=mode):
                    args = read_run(group, mode)
                    report = check(*args)
                    self.assertTrue(all(report.values()), report)
                    self.assertEqual(report, json.loads((RUN/group/mode/"check.json").read_text()))
                    runs.add(args[1][0]["run"])
                    self.assertEqual(args[1][4]["nominal_minus_output_frames"], 3457)
        self.assertEqual(len(runs), 8)

    def test_reject_wrong_owner_or_duplicate(self):
        args = read_run("short", "name")
        remote = args[0]
        for changed in [
            (RUN.parent/"registration9/lifecycle/ck-full/name/remote.log").read_text(),
            (RUN.parent/"integration/remote.log").read_text(),
            remote + "component=c2.dolby.eac3.decoder mime=audio/eac3-joc owner=default9\n",
            remote.replace("owner=software", "owner=default", 1),
            remote.replace("release=0", "release=1", 1),
        ]:
            args[0] = changed
            self.assertFalse(all(check(*args).values()))

    def test_reject_unverified_claims(self):
        for index, value in ((3, ""), (4, "name"), (5, True), (6, False)):
            args = read_run("ck-short", "mime")
            args[index] = value
            self.assertFalse(all(check(*args).values()))
        for field, value in (("release_error", "failed"), ("encrypted_access_units", 0),
                             ("secure_decoder_required", True), ("media_crypto", False)):
            args = read_run("ck-short", "mime")
            args[1][4][field] = value
            self.assertFalse(all(check(*args).values()))
        args = read_run("ck-short", "mime")
        args[1][4]["playback"]["final_head_frames"] -= 1
        self.assertFalse(all(check(*args).values()))

    def test_service_identity_and_rollback(self):
        for name in ("live.log", "final-live.log"):
            log = (RUN / name).read_text()
            self.assertIn("u:r:mediaswcodec:s0", log)
            self.assertIn("Enforcing", log)
            self.assertIn("Seccomp_filters:\t1", log)
            self.assertRegex(log, r"mediacodec\s+2726\s+1\s")
            self.assertIn("IComponentStore/software version=2", log)
            self.assertIn("traits=42", log)
        self.assertEqual((RUN / "restored.sha256").read_bytes(), (RUN / "stock.sha256").read_bytes())
        self.assertEqual(len((RUN / "stock.sha256").read_text().splitlines()), 97)
        for stage in ("stock", "rollback"):
            final = json.loads((RUN/stage/"public.jsonl").read_text().splitlines()[-1])
            self.assertEqual(final["aac_control"], "success")
            self.assertEqual(final["dolby_joc"], "unavailable")
