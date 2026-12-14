import json
from pathlib import Path
import unittest
from report import summarize

def read(name):
    folder = Path(__file__).resolve().parents[1]/"evidence/drm"
    return [json.loads(line) for line in (folder/name).read_text().splitlines()]

class DrmTests(unittest.TestCase):
    def test_unsupported_is_indeterminate(self):
        result = summarize(read("app.jsonl"))
        self.assertEqual(result["Widevine"]["audio/eac3-joc"]["secure_decoder_default"],"indeterminate")
        self.assertEqual(result["decoder_counts"]["audio/eac3-joc"],0)
        self.assertEqual(result["decoder_counts"]["audio/mp4a-latm"],3)
        self.assertIs(result["Widevine"]["audio/mp4"]["secure_decoder_default"],False)
        self.assertIs(result["Widevine"]["video/mp4"]["secure_decoder_default"],True)

    def test_shell_error_is_not_support(self):
        self.assertEqual(summarize(read("shell.jsonl"))["Widevine"]["audio/mp4"]["secure_decoder_default"],"indeterminate")

    def test_mixed_runs_fail(self):
        with self.assertRaises(ValueError):
            summarize(read("app.jsonl")*2)
