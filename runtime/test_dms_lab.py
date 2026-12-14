"""Replay private no-DMS trials from the recorded emulator logs."""
import re
import unittest
from pathlib import Path

RUN = Path(__file__).resolve().parents[1] / "evidence/software-dms"


def read(file):
    return (RUN / file).read_text()


class DmsCompatibility(unittest.TestCase):
    def test_paired_dependency(self):
        changes = [line for line in read("difference.log").splitlines()
                   if re.match(r"^[+-][0-9a-f]{64}  ", line)]
        self.assertEqual([line.split()[1] for line in changes], ["libdmshal.so"] * 2)
        self.assertIn(changes[1][1:].split()[0], read("quiet.sha256"))
        self.assertIn('library "libbinder.so" not found', read("negative.log"))
        self.assertEqual(read("stock.log"), read("after.log"))
        self.assertIn("AAC interface=yes Dolby interface=no", read("after.log"))
        self.assertNotIn("missing ", read("dependencies.log"))
        self.assertEqual(read("trace-short.log").count("DMS lab: service unavailable"), 102)

    def test_clear_audio(self):
        refs = {name[4:-4]: digest for digest, name in
                (line.split() for line in read("original.sha256").splitlines())}
        self.assertEqual(set(refs), {"tone", "surround", "short", "joc", "end", "extended"})
        for mode in ("compare", "sandbox", "aidl", "hybrid", "paired"):
            log = read(mode + ".log")
            samples = log.split("sample=")[1:]
            self.assertCountEqual([s.splitlines()[0] for s in samples],
                                  ["short", "joc"] if mode == "paired" else list(refs))
            for section in samples:
                sample = section.splitlines()[0]
                with self.subTest(mode=mode, sample=sample):
                    self.assertIn("explicit-test count=37 aac=1 joc=1 dolby_status=0 interface=1", section)
                    self.assertIn("name-and-mime inventory = platform plus JOC", section)
                    self.assertIn("output_eos=1", section)
                    self.assertIn("stop=0 frames=", section)
                    self.assertIn(refs[sample] + "  " + sample + ".pcm", section)
                    if mode == "compare":
                        self.assertRegex(section, r"dms_unavailable_calls=[1-9]\d*")
                    else:
                        self.assertIn("mediaswcodec policy filters before=0 after=1", section)
                        self.assertIn("loaded=/apex/com.android.media.swcodec/lib64/libdmshal.so", section)
                    if mode in ("aidl", "hybrid", "paired"):
                        for codec in ("android.aac", "dolby.eac3"):
                            self.assertIn("local-aidl=2 traits=37 interface=c2." + codec + ".decoder", section)
                    if sample == "joc":
                        self.assertIn("stop=0 frames=2361 bytes=14492156", section)
        self.assertIn("dms_unavailable_calls=2363", read("compare.log"))
