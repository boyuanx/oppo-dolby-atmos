"""Synthetic fixtures only. No device calibration required."""
from struct import pack
import unittest

from acdb import DAP_MODULE, DAP_TAG, mappings
from routes import compare


def chunk(name, payload):
    return pack("<4sI", name, len(payload)) + payload


def fixture(offset=0, module=DAP_MODULE, instance=9):
    lookup = pack("<IIII", 1, 7, DAP_TAG, offset)
    entries = pack("<III", 1, module, 9)
    body = chunk(b"TMLU", lookup) + chunk(b"TMDE", entries)
    groups = pack("<8I", 2, 1, module, instance, 5, 1, 37, 10)
    body += chunk(b"SGIT", pack("<4I", 1, 7, 2, len(groups)) + groups)
    return pack("<4sII", b"ACDB", 0, len(body)) + body


class CalibrationTest(unittest.TestCase):
    def test_graph_resolution(self):
        self.assertEqual(compare(fixture(), fixture())["resolved"], 1)
        result = compare(fixture(), fixture(module=42))
        self.assertEqual(result["graph_present"], 1)
        self.assertEqual(result["resolved"], 0)
        self.assertEqual(result["other_module_using_instance"], 1)

    def test_unresolved_existing_reference(self):
        with self.assertRaisesRegex(ValueError, "no matching graph"):
            compare(fixture(), fixture(instance=12))

    def test_missing_donor_module(self):
        with self.assertRaisesRegex(ValueError, "No matching donor"):
            compare(fixture(module=42), fixture())

    def test_tag_mapping(self):
        self.assertEqual(list(mappings(fixture())), [(7, DAP_TAG, DAP_MODULE, 9)])

    def test_invalid_offset(self):
        for offset in (4, 12, 100):
            with self.assertRaises(ValueError):
                list(mappings(fixture(offset)))

    def test_truncated_file(self):
        with self.assertRaises(ValueError):
            list(mappings(fixture()[:-1]))


if __name__ == "__main__":
    unittest.main()
