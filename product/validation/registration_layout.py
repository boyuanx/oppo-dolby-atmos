"""Exercise the preflight on real staged files without installing or running them."""
from pathlib import Path
import shutil
import sys
import tempfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1]))
from registration import DONOR, ENTRY, POLICY, check_stage, digest, product_gaps

# frameworks/av android-17.0.0_r1 media/codec2/hal/services/seccomp_policy/
SAMPLE_SHA = "34b82fd4bb612604bbbce7e607086e756ba8532e457fe43aaf3fdb3837f47c38"


def exercise(stage, sample):
    kind, pins, merged = check_stage(stage)
    if DONOR.service not in pins or digest(sample.read_bytes()) != SAMPLE_SHA:
        raise ValueError("Expected a compiled OS3 stage and the Android 17 arm64 sample")
    print(kind, "isolated vendor file layout only")
    with tempfile.TemporaryDirectory() as tmp:
        vendor = Path(tmp) / "vendor"
        shutil.copytree(stage / "proprietary", vendor)
        binary = vendor / DONOR.service
        binary.chmod(0o755)
        def expect(*names):
            gaps = product_gaps(vendor, pins, merged)
            if gaps != sorted(names):
                raise ValueError(f"Unexpected file gaps: {gaps}")
            print("PASS expected gaps:", ", ".join(gaps) or "none")

        expect(ENTRY, POLICY)
        shutil.copyfile(stage / "media_codecs.entrypoint.xml", vendor / ENTRY)
        expect(POLICY)
        (vendor / POLICY).parent.mkdir()
        shutil.copyfile(sample, vendor / POLICY)
        expect()
        (vendor / ENTRY).write_bytes(b"<MediaCodecs/>")
        expect(ENTRY)
        (vendor / DONOR.vintf).write_bytes(b"<manifest/>")
        expect(ENTRY, DONOR.vintf)
        binary.chmod(0o644)
        expect(ENTRY, DONOR.vintf, "executable service")


if __name__ == "__main__":
    exercise(Path(sys.argv[1]), Path(sys.argv[2]))
