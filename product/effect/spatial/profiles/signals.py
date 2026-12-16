"""Deterministic 48 kHz interleaved synthetic probes and separate validation mixes."""
from pathlib import Path
import sys
import numpy as np
from scipy import signal

RATE = 48000
LAYOUTS = {2: "stereo", 12: "multichannel"}


def generate(nc):
    rng = np.random.default_rng(177 + nc)
    # 500 ms between isolated impulses, then three seconds at each level.
    impulses = np.zeros((RATE * (1 + nc // 2), nc))
    for c in range(nc):
        impulses[RATE + c * RATE // 2, c] = .25
    noise = rng.uniform(-1, 1, (3 * RATE, nc))
    center = np.zeros_like(noise)
    if nc == 2:
        center[:] = noise[:, :1]
    else:
        center[:, 2] = noise[:, 0]
    train = [impulses] + [noise * a for a in (.003, .03, .3, .03)] + [center * .06]
    # Held out. Different noise, enveloped speech-like harmonics and panned tones.
    t = np.arange(9 * RATE) / RATE
    bed = signal.lfilter([.2], [1, -.88], rng.normal(size=(len(t), nc)), axis=0)
    bed += .35 * np.sin(2*np.pi*t[:, None]*(61 + np.arange(nc)*37))
    voice = (.5 + .45*np.cos(2*np.pi*3.7*t)) * sum(
        np.sin(2*np.pi*f*t)*a for f, a in [(193, 1), (965, .45), (2702, .25)])
    if nc == 2:
        bed += voice[:, None]
    else:
        bed[:, 2] += voice
    test = bed * np.repeat([.012, .19, .045], 3*RATE)[:, None]
    return np.vstack(train + [test, np.zeros((RATE, nc))]).astype('<f4')


def colored(nc):
    rng = np.random.default_rng(720+nc)
    # Broad low-frequency emphasis at three RMS levels. Repeat with coherent dialogue.
    n = RATE*3
    t = np.arange(n)/RATE
    bed = signal.lfilter([1], [1, -.954], rng.standard_normal((n,nc)), axis=0)
    bed /= bed.std()
    focus = .45 * bed
    voice = signal.lfilter([1], [1, -.982], rng.standard_normal(n))
    voice /= voice.std()
    if nc == 2:
        focus += voice[:,None]
    else:
        focus[:,2] += voice*3
    return np.vstack([np.clip(a*x,-1,1) for x in [bed,focus] for a in [.005,.025,.12]] +
                     [np.zeros((RATE,nc))]).astype('<f4')



def changing(nc):
    rng = np.random.default_rng(331+nc)
    clips = []
    for j in range(24):
        # Last six segments are validation only, with separate spectra and pitches.
        t = np.arange(2*RATE)/RATE
        poles = [.8, .986, .45, .93, .97, .15] if j < 18 else [.74, .95, .89, .6, .97, .98]
        noise = signal.lfilter([1], [1,-poles[j%6]], rng.standard_normal((len(t),nc)), axis=0)
        x = noise/noise.std()
        k = rng.uniform(.1,1.6)
        x += k*np.sin(2*np.pi*t[:,None]*rng.uniform(38, 520, nc))
        v = rng.uniform(115,260)
        focus = np.sin(2*np.pi*v*t + 1.5*np.sin(11*t)) + .4*np.sin(2*np.pi*7*v*t)
        focus *= (.7+.55*np.sin(2*np.pi*rng.uniform(2,6)*t))*rng.uniform(.1,3.4)
        if nc == 2:
            x += focus[:,None]
        else:
            x[:,2] += focus*2.3
        level = [-44,-22,-34,-16,-49,-29][(j+j//6)%6] if j < 18 else [-32,-18,-41,-25,-48,-35][j-18]
        clips.append(np.clip(x/x.std()*10**(level/20),-1,1))
    return np.vstack(clips+[np.zeros((RATE,nc))]).astype('<f4')


if __name__ == "__main__":
    for generator, name in zip((generate, colored, changing), sys.argv[1:], strict=True):
        folder = Path(name)
        folder.mkdir(exist_ok=False)
        for channels, label in LAYOUTS.items():
            generator(channels).tofile(folder / (label + ".in"))
