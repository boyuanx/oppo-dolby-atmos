"""Offline checks for the pinned AOSP inputs."""
import hashlib
import io
from pathlib import Path
import re
import tarfile
import tempfile
import unittest
from unittest.mock import patch

import aosp

PREFIX = "tag/project/include"
FILES = {"a.h": b"one", "sub/b.h": b"two"}


def pack(files, time=0):
    buffer = io.BytesIO()
    with tarfile.open(fileobj=buffer, mode="w:gz") as archive:
        for name, data in files.items():
            member = tarfile.TarInfo(name)
            member.size, member.mtime = len(data), time
            archive.addfile(member, io.BytesIO(data))
    return buffer.getvalue()


class Pins(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name)
        pins = self.root / "pins"
        pins.write_text("".join(f"{hashlib.sha256(data).hexdigest()}  {PREFIX}/{name}\n"
                                for name, data in FILES.items()))
        override = patch.object(aosp, "LIST", pins)
        override.start()
        self.addCleanup(override.stop)
        self.out = self.root / "out"

    def test_archive_metadata_may_change(self):
        for time in (1, 2):
            aosp.extract(PREFIX, pack(FILES, time), self.out)
        self.assertEqual({name: (self.out / name).read_bytes() for name in FILES}, FILES)
        aosp.verify(PREFIX, self.out)
        (self.out / "sub/b.h").write_bytes(b"edited cache")
        with self.assertRaisesRegex(ValueError, "does not match its pin: .*sub/b.h"):
            aosp.verify(PREFIX, self.out)

    def test_rejected_archives_write_nothing(self):
        for files in ({**FILES, "a.h": b"changed"}, {"a.h": b"one"}, {**FILES, "extra.h": b""},
                      {**FILES, "../outside.h": b""}):
            with self.subTest(files=sorted(files)), self.assertRaises(ValueError):
                aosp.extract(PREFIX, pack(files), self.out)
        self.assertFalse(self.out.exists())

    def test_filtered_files_are_ignored(self):
        aosp.extract(PREFIX, pack({**FILES, "Android.bp": b"unpinned"}), self.out, (".h",))
        self.assertFalse((self.out / "Android.bp").exists())

    def test_single_file(self):
        self.assertEqual(aosp.check(PREFIX + "/sub/b.h", b"two"), b"two")
        for name, data in ((PREFIX + "/a.h", b"two"), (PREFIX + "/missing.h", b"one")):
            with self.assertRaisesRegex(ValueError, "does not match"):
                aosp.check(name, data)
        with self.assertRaisesRegex(ValueError, "No pinned"):
            aosp.pins("tag/other")


class Committed(unittest.TestCase):
    def test_list_is_sorted_and_well_formed(self):
        lines = aosp.LIST.read_text().splitlines()
        names = [line[66:] for line in lines]
        self.assertEqual(names, sorted(set(names)))
        for line in lines:
            self.assertRegex(line, re.compile(r"^[0-9a-f]{64}  android-1[67]\.0\.0_r[14]/[\w./-]+$"))


if __name__ == "__main__":
    unittest.main()
