"""Locate the late 997 Hz marker in the stereo PCM control recordings."""
import array
import hashlib
import sys
from pathlib import Path

for os in (3, 4):
    for sample in ("end", "extended"):
        path = Path(sys.argv[1]) / f"{os}-{sample}.pcm"
        raw = path.read_bytes()
        pcm = array.array("h", raw)
        if sys.byteorder != "little":
            pcm.byteswap()
        left = pcm[::2]
        loud = [i for i,x in enumerate(left) if abs(x) > 500]
        print(path.name, "frames", len(left), "peak", max(map(abs,left)),
              "first/last above 500", loud[:1], loud[-1:], hashlib.sha256(raw).hexdigest())
        if sample == "end":
            short = raw
        elif not raw.startswith(short):
            raise SystemExit("PCM prefix differs")
