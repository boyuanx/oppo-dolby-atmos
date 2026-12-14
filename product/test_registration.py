import json
from pathlib import Path
import tempfile
import unittest

from registration import (DONOR, ENTRY, HAL, POLICY, REPO, compare, digest,
                          patterns, product_gaps)


class RegistrationTests(unittest.TestCase):
    def test_live_post_reboot_preflight(self):
        base = REPO / "evidence/registration9"
        target, probe, report = [json.loads((base / name).read_bytes())
                                 for name in ("target.json", "oppo.json", "live-preflight.json")]
        self.assertEqual(compare(target, probe), report["stock"])
        self.assertEqual(probe["declared_instances"], ["default", "software"])
        self.assertFalse(probe["stores"]["default9"]["live"])
        self.assertIsNone(probe["decoders"]["audio/eac3-joc"])
        self.assertTrue(probe["decoders"]["audio/mp4a-latm"])
        self.assertEqual(report["launcher"], "aidl_source_demand")
        marker = json.loads((REPO / "evidence/default9/marker-stable.json").read_bytes())
        self.assertEqual(marker["boot_hash"], probe["boot_hash"])
        for name in ("servicemanager", "media.hwcodec", "media.swcodec"):
            self.assertEqual(probe["processes"][name]["start_ticks"],
                             marker["processes"][name]["start_ticks"])

    def setUp(self):
        self.target = json.loads((REPO / "evidence/registration/target.json").read_bytes())
        self.probe = json.loads((REPO / "evidence/discovery/validated.json").read_bytes())

    def test_oppo(self):
        checks = compare(self.target, self.probe)
        self.assertEqual({k for k, v in checks.items() if v},
                         {"aidl_selected", "matrix_covers_v1", "service_label"})

    def test_literal_and_exact_match(self):
        self.target["base"] = ["default", "default90"]
        self.assertFalse(compare(self.target, self.probe)["matrix_covers_v1"])
        self.target["extension"].append("default9")
        self.assertTrue(compare(self.target, self.probe)["matrix_covers_v1"])

    def test_matrix_filter(self):
        def block(fmt, version, name):
            return f"""<hal format="{fmt}"><name>{HAL}</name>{version}
                <interface><name>IComponentStore</name><instance>{name}</instance>
                <regex-instance>vendor[0-9]*_software</regex-instance></interface></hal>"""
        matrix = ('<compatibility-matrix type="framework" level="202504">'
                  + block("hidl", "", "skip_hidl") + block("aidl", "<version>2</version>", "skip_v2")
                  + block("aidl", "<version>1-2</version>", "dolby")
                  + block("aidl", "", "default9") + "</compatibility-matrix>")
        self.assertEqual(patterns(matrix, "202504"), ["default9", "dolby", "vendor[0-9]*_software"])
        with self.assertRaises(ValueError):
            patterns(matrix, "202604")

    def test_inconsistent_evidence(self):
        self.probe["declared_instances"].append("default9")
        with self.assertRaises(ValueError):
            compare(self.target, self.probe)
        self.probe["stores"]["default9"]["declared"] = True
        self.target["entry_sha256"] = "wrong"
        with self.assertRaises(ValueError):
            compare(self.target, self.probe)

    def test_layout_detects_stale_xml_and_missing_policy(self):
        with tempfile.TemporaryDirectory() as tmp:
            vendor = Path(tmp)
            for name in (DONOR.service, ENTRY, POLICY):
                file = vendor / name
                file.parent.mkdir(parents=True, exist_ok=True)
                file.write_bytes(b"fixture")
            binary = vendor / DONOR.service
            binary.chmod(0o755)
            pins = {DONOR.service: digest(b"fixture")}
            self.assertEqual(product_gaps(vendor, pins, digest(b"fixture")), [])
            binary.chmod(0o644)
            (vendor / POLICY).write_bytes(b"")
            self.assertEqual(product_gaps(vendor, pins, digest(b"changed")),
                             sorted([ENTRY, POLICY, "executable service"]))
