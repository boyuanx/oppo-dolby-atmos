"""Score the held-out sections after accounting for delay and safety trim."""

import subprocess
import sys
from pathlib import Path

import numpy as np
from fit import DELAY, LAYOUTS, RATE, read
from scipy import signal


def metrics(y, z):
    def level(a):
        return 10 * np.log10(np.maximum(a, 1e-16))

    def bands(a):
        f, psd = signal.welch(a, RATE, nperseg=4096, axis=0)
        return level(
            np.array(
                [
                    psd[(f >= c / np.sqrt(2)) & (f < c * np.sqrt(2))].mean()
                    for c in (63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000)
                ]
            )
        )

    def envelope(a):
        return level(np.mean(a.reshape(-1, RATE // 4, 2) ** 2, axis=(1, 2)))

    def width(a):
        return np.corrcoef(a.T)[0, 1]

    a = np.mean(abs(envelope(y) - envelope(z)))
    b = np.mean(abs(bands(y) - bands(z)))
    c = abs(width(y) - width(z))
    r = np.corrcoef(y.ravel(), z.ravel())[0, 1]
    return a, b, c, r, np.sqrt(np.mean((y - z) ** 2))


def score(folder, exe, duration):
    print("channels profile level_MAE_dB octave_MAE_dB LR_error correlation RMSE_FS")
    passed = True
    for nc, label in LAYOUTS.items():
        x = read(folder / (label + ".in"), nc)
        start = len(x) - (duration + 1) * RATE
        for profile in range(4):
            y = read(folder / f"{label}-{profile}.raw", 2)
            out = subprocess.check_output(
                [exe, str(nc), str(profile)], input=x.tobytes()
            )
            z = np.frombuffer(out, "<f4").reshape(-1, 2)
            if not (len(z) == len(y) == len(x) and np.max(abs(z)) <= 0.100001):
                raise ValueError("Invalid render length or output ceiling")

            def segment(data, delay, start=start):
                return data[start + delay : start + delay + duration * RATE].astype(
                    float
                )

            values = metrics(segment(y, DELAY), segment(z, 1440) * 10)
            print(nc, profile, *[f"{v:.6f}" for v in values], flush=True)
            passed &= bool(values[3] > 0.98 and values[0] < 3.0)
    return passed


if __name__ == "__main__":
    first = score(Path(sys.argv[1]), sys.argv[3], 9)
    second = score(Path(sys.argv[2]), sys.argv[3], 12)
    sys.exit(0 if first and second else 1)
