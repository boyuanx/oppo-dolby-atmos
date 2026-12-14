import unittest
from run import ROOT, SAMPLES, validate

class TranscriptTests(unittest.TestCase):
    def test_recorded(self):
        for case in SAMPLES:
            for suffix in ("","17"):
                validate((ROOT/f"evidence/aidl/{case}{suffix}.log").read_text(),case)

    def test_incomplete_or_wrong(self):
        log = (ROOT/"evidence/aidl/full.log").read_text()
        for needle in ("server_pid=", "binder_remote=1", "eos=1", "transfer=0", "exit=0",
                       "configurable=c2.dolby", "negative_status=2", "7e6d0c5a"):
            with self.subTest(needle=needle), self.assertRaises(ValueError):
                validate(log.replace(needle,"invalid"),"full")
        with self.assertRaises(ValueError):
            validate(log,"short")
