"""Fit direct and reflected sound, spectral correction and adaptive gain."""

import sys
from pathlib import Path

import numpy as np
from scipy import signal
from signals import LAYOUTS, RATE

DELAY = 1216
PROFILES = (0, 2, 3)


def read(path, nc):
    a = np.fromfile(path, "<f4").reshape(-1, nc)
    if not np.isfinite(a).all():
        raise ValueError(path)
    return a


def record(folder, nc):
    label = LAYOUTS[nc]
    x = read(folder / (label + ".in"), nc)
    ys = [read(folder / f"{label}-{p}.raw", 2) for p in range(4)]
    if any(y.shape[0] != len(x) for y in ys) or not np.array_equal(ys[0], ys[1]):
        raise ValueError(
            "Incomplete run or distinct Dynamic/Movie responses. Refit separately."
        )
    return x, np.stack([ys[p][DELAY:] for p in PROFILES], axis=2)


def rms(a, axis=0):
    return np.sqrt(np.mean(a * a, axis=axis))


mirror = [1, 0, 2, 3, 5, 4, 7, 6, 9, 8, 11, 10]


def smooth(x, k):
    return signal.lfilter([k], [1, k - 1], x, axis=0)


def basis(folder):
    # Fit a common reflection direction across measured responses
    aa = []
    for p in [0, 2, 3]:
        for nc in [2, 12]:
            y = read(folder / f"{LAYOUTS[nc]}-{p}.raw", 2)
            for i in range(nc):
                a = y[RATE + i * 24000 + DELAY : RATE + i * 24000 + DELAY + 7680].astype(
                    float
                )
                a[:245] = 0
                aa.append(a.ravel())
    a = np.array(aa)
    w = np.linalg.eigh(a @ a.T)[1][:, -1]
    h = w @ a
    h *= np.sign(h @ a[0])
    return (h.reshape(-1, 2) / np.linalg.norm(h)).astype("f")


def training(folders, n, reflection):
    for f, folder in enumerate(folders, 1):
        x, y = record(folder, n)
        start = [0, 1 + n // 2, 0, 0][f] * 100
        end = [0, start + 1500, 1800, 3600][f]
        # Drop validation before convolution or lookahead. Leave enough room for alignment.
        x = x[: end * 480]
        y = y[: end * 480]
        if len(y) != len(x) or len(y) != end * 480:
            raise ValueError("short calibration")
        a = signal.oaconvolve(x[:, :, None], reflection[:, None, :], axes=0)[: len(x)]
        r = x.reshape(-1, 480, n)
        e = np.maximum(np.mean(r * r, (1, 2)), 1e-15)
        c = np.mean(r[:, :, 0] * r[:, :, 1] if n == 2 else r[:, :, 2] ** 2 / n, 1) / e
        t = 1 - np.mean(np.diff(r, axis=1) ** 2, (1, 2)) / e / 2
        lp = signal.lfilter([0.022], [1, -0.978], x, axis=0).astype("f")
        b = np.minimum(1, np.mean(lp.reshape(-1, 480, n) ** 2, (1, 2)) / e)
        yield x, y, start, end, lp, np.stack([np.log10(e) * 0.5 + 1.75, t, c, b], 1), a


def spatial(data, n, taps):
    # Alternating least squares separates spatial response from level changes.
    k = 18 if n == 2 else 10

    rng = np.random.default_rng(667)
    rows = []
    targets = []
    weights = []
    for x, y, start, end, lp, feat, a in data:
        b = np.arange(int(start) + 3, int(end) - 5)
        t = (480 * b[:, None] + rng.integers(0, 480, (len(b), k))).ravel()
        u = x[t[:, None] + taps // 2 - np.arange(taps)]
        u = np.concatenate([u, lp[t, None, :]], 1)
        if n == 2:
            c = smooth(feat[:, 2], 0.12).clip(0, 1)
            u = np.concatenate([u, u * c[(t + taps // 2) // 480, None, None]], 1)
        v = u[:, :, mirror[:n]]
        A = np.concatenate(
            [
                np.stack([u.reshape(len(t), -1), v.reshape(len(t), -1)], 1),
                a[t].transpose(0, 2, 1),
            ],
            2,
        )
        scale = np.maximum(1e-6, rms(x[: int(end) * 480].reshape(-1, 480, n), (1, 2)))
        ynorm = rms(y[: int(end) * 480].reshape(-1, 480, 2, 3), (1, 2))
        rows.append(
            (A / scale[t // 480, None, None]).reshape(len(b), 2 * k, -1).astype("f")
        )
        targets.append((y[t] / ynorm[t // 480, None, :]).reshape(len(b), 2 * k, 3))
        weights.append(feat[b])
    A, Y = np.vstack(rows), np.vstack(targets)
    level, tilt, _, _ = np.vstack(weights).T
    weight = 0.04 + np.clip((level - 0.15) * 2, 0, 1) ** 2 * (0.1 + 0.9 * tilt)

    wt = np.sqrt(weight).astype("f")[:, None, None]
    M = (A * wt).reshape(-1, A.shape[2])
    gram = M.T @ M + np.eye(M.shape[1]) * len(M) * (0.0006 if n == 2 else 0.0015)
    W = (Y * wt).reshape(-1, 3)
    h = np.linalg.solve(gram, M.T @ W)
    for i in range(5):
        pred = A @ h
        ratio = (pred * Y).mean(1)
        ratio = signal.savgol_filter(ratio, 9, 1, axis=0).clip(0.35, 2)
        h = np.linalg.solve(gram, M.T @ ((Y * ratio[:, None, :] * wt).reshape(-1, 3)))
    # Compensate for attenuation of the room response in the stereo Music fit.
    if n == 2:
        h[-n:, 1] *= 1.2
    return h.T


def render(x, lp, a, feat, h, taps):

    n = x.shape[1]
    p = h[:-n].reshape(-1, taps + 1, n)
    z = a.transpose(0, 2, 1) @ h[-n:]
    c = smooth(feat[:, 2], 0.12).clip(0, 1).repeat(480)
    c = np.r_[c[taps // 2 :], np.zeros(taps // 2)]
    for ear in (0, 1):
        idx = list(range(n)) if ear == 0 else mirror[:n]
        for i, b in enumerate(p):
            u = (
                signal.oaconvolve(x, b[:taps, idx].astype("f"), axes=0)[
                    taps // 2 : taps // 2 + len(x)
                ].sum(1)
                + lp @ b[taps, idx]
            )
            z[:, ear] += u * (1 if not i else c)
    return z


def norm(x):
    return np.maximum(1e-12, (x * x).mean((1, 2)))


def feats(z, feat):

    l, t, c, b = feat.T
    l = l.clip(-1.1, 1.1)
    z = z.reshape(-1, 480, 2)
    lev = 10 * np.log10(norm(z))
    d = (lev - (20 * l - 35)).clip(-8, 8) / 5
    peak = np.max(abs(z), axis=(1, 2))
    crest = (20 * np.log10(peak.clip(1e-7)) - lev - 10).clip(-6, 6) / 5
    l, t, c, b, d, q = smooth(np.stack([l, t, c, b, d, crest], 1), 0.13).T
    delta = smooth(l, 0.012) - l
    past = np.maximum(0, smooth(l, 0.004) - l)
    u = l + 0.25 * d
    loud = smooth(10 ** (2 * u), 0.008)
    peakHold = (
        np.maximum.accumulate(u + np.arange(len(u)) * 0.0025)
        - np.arange(len(u)) * 0.0025
    )
    hold = peakHold - u
    recent = np.log10(loud.clip(1e-4)) / 2 - u
    return np.stack(
        [
            hold,
            hold * l,
            hold * t,
            hold * c,
            recent,
            recent * t,
            recent * l,
            recent * c,
            recent * d,
            1 + l * 0,
            l,
            t,
            c,
            l * l,
            l * t,
            l * c,
            t * c,
            t * t,
            c * c,
            delta,
            abs(delta),
            b,
            d,
            q,
            l * d,
            t * d,
            b * l,
            c * d,
            l * delta,
            np.maximum(0, l - 0.5),
            np.maximum(0, l),
            np.maximum(0, l + 0.5),
            past,
            past * t,
            past * c,
            past * d,
            b * c,
            b * t,
            delta * t,
            abs(delta) * t,
            delta * c,
            abs(delta) * c,
            delta * d,
            abs(delta) * d,
        ],
        1,
    )


win = np.sin(np.pi * (np.arange(960) + 0.5) / 960)
edges = np.array([0, 2, 4, 7, 12, 19, 32, 54, 91, 154, 260, 385, 513])


def bands(x):
    return np.add.reduceat(x, edges[:-1], axis=-1)


def spectrum(x):
    windows = np.lib.stride_tricks.sliding_window_view(x, 960, axis=0)[::480]
    b = np.fft.rfft(windows * win, n=1024, axis=-1)
    return np.stack([b[:, 0] + b[:, 1], b[:, 0] - b[:, 1]], 1) / np.sqrt(2)


def controls(data, n, taps, j, h):
    # Learn the envelope and a regularized complex correction for mid/side bands.
    X = []
    Y = []
    W = []
    gains = []
    for x, y, s, e, lp, F, a in data:
        u = render(x, lp, a, F, h, taps).astype("f")
        v = y[:, :, j]
        A = feats(u, F)
        d = spectrum(v)
        b = spectrum(u)

        pw = bands(abs(b) ** 2)
        r = pw / pw.sum((1, 2), keepdims=True).clip(1e-15)
        tilt = smooth(np.log10(r.clip(1e-6)), 0.1)
        f = np.c_[A[:-1], tilt.reshape(len(b), -1)]
        tr = slice(int(s) + 3, int(e) - 5)
        scale = np.sqrt((abs(b[tr]) ** 2).sum((1, 2)) / (abs(d[tr]) ** 2).sum((1, 2)))
        wt = 1 / (0.05 + (abs(d[tr]) ** 2).sum((1, 2)) / 480**2)
        X.append(f[tr])
        Y.append(
            bands((d[tr] * scale[:, None, None] - b[tr]) * b[tr].conj())
            * wt[:, None, None]
        )
        W.append(pw[tr] * wt[:, None, None])
        gains.append(
            10
            * np.log10(
                norm(v.reshape(-1, 480, 2)[tr]) / norm(u.reshape(-1, 480, 2)[tr])
            )
        )
    B = np.concatenate(Y)
    M = np.vstack(X)
    weight = np.concatenate(W)
    features = M[:, :44]
    reg = 64 if n == 2 and j == 1 else 4
    gain = np.linalg.solve(
        features.T @ features + np.eye(44) * reg, features.T @ np.concatenate(gains)
    )
    coef = np.empty((68, 2, 12), complex)
    for c in range(2):
        for k in range(12):
            w = weight[:, c, k]
            coef[:, c, k] = np.linalg.solve(
                (M.T * w) @ M + np.eye(68) * 2 * w.mean(), M.T @ B[:, c, k]
            )
    return gain, coef.view(float).ravel()


def emit(name, values):
    print(f"inline constexpr float {name}[{len(values)}][{values[0].size}] = {{")
    for row in values:
        print("    {")
        for i in range(0, len(row), 8):
            print("        " + ", ".join(f"{v:.8f}f" for v in row[i : i + 8]) + ",")
        print("    },")
    print("};")


def fit(folders):
    print("// Generated by profiles/fit.py from synthetic measurements only.")
    print("#pragma once\nnamespace fitted {")
    reflection = basis(folders[0])
    emit("reflection", reflection.T)
    for n in LAYOUTS:
        taps = 480 if n == 2 else 240
        h = spatial(training(folders, n, reflection), n, taps)
        emit(f"kernel{n}", h)
        gains, correction = zip(
            *(
                controls(training(folders, n, reflection), n, taps, j, row)
                for j, row in enumerate(h)
            )
        )
        emit(f"gain{n}", gains)
        emit(f"correction{n}", correction)
    print("}")


if __name__ == "__main__":
    if len(sys.argv) != 4:
        raise SystemExit("fit.py cal1 cal2 cal3")
    fit([Path(p) for p in sys.argv[1:]])
