"""Replay the live device transitions without issuing ADB commands."""
import hashlib
from pathlib import Path
import unittest
from unittest.mock import Mock

from oppo_refresh import BUILD, JOC, TREE, decide, refresh

LAB = Path(__file__).resolve().parents[1] / "evidence/oppo-live"


def state(phase):
    lines = (LAB / (phase + ".log")).read_text().splitlines()
    return int(lines[6].split()[1]), int(lines[5].split()[1]), lines[7].split()[0]


def report(snapshot, joc=None):
    return {"build": BUILD, "stores": {"software": {"declared": True, "live": True}},
            "processes": {"media.swcodec": {"pid": snapshot[0]}, "mediaserver": {"pid": snapshot[1]}},
            "decoders": {"audio/mp4a-latm": "c2.android.aac.decoder", "audio/eac3-joc": joc}}


class RefreshTests(unittest.TestCase):
    def test_digest(self):
        for phase in ("mounted", "live", "refreshed", "final"):
            lines = (LAB / (phase + ".log")).read_bytes().splitlines(True)
            content = sorted(line for line in lines if line[64:68] in (b"  bi", b"  et", b"  li"))
            self.assertEqual(len(content), 104)
            self.assertEqual(hashlib.sha256(b"".join(content)).hexdigest(), TREE)

    def test_replay(self):
        a, b, c = map(state, ("mounted", "live", "refreshed"))
        restart = Mock()
        result = refresh(Mock(side_effect=[a, b, c]),
                         Mock(side_effect=[report(a), report(b), report(c, JOC)]), restart, True)
        self.assertEqual(result, "ready")
        self.assertEqual([call.args[0] for call in restart.call_args_list], ["media.swcodec", "media"])

    def test_ready_and_dry_run(self):
        restart = Mock()
        for phase, joc, apply, expected in (("final", JOC, True, "ready"),
                                             ("mounted", None, False, "media.swcodec"),
                                             ("live", None, False, "media")):
            a = state(phase)
            self.assertEqual(refresh(lambda: a, lambda: report(a, joc), restart, apply), expected)
        restart.assert_not_called()

    def test_mismatch(self):
        a = state("mounted")
        for bad in ((a[0]+1, *a[1:]), (*a[:2], "unknown")):
            with self.assertRaises(ValueError):
                decide(bad, report(a))
        with self.assertRaises(ValueError):
            decide(a, report(a, JOC))
        with self.assertRaises(ValueError):
            decide(a, dict(report(a), build="changed"))

    def test_unconfirmed_restart_stops(self):
        a = state("live")
        restart = Mock()
        with self.assertRaises(RuntimeError):
            refresh(lambda: a, lambda: report(a), restart, True)
        restart.assert_called_once_with("media", a)
