"""Check the generated 997 Hz control and channel ID output as signed 16-bit LE stereo."""
import hashlib
import math
import sys
from array import array
from pathlib import Path

folder = Path(sys.argv[1])
for source, expected in [('tone', 32), ('joc', 2361)]:
    data = (folder / f'os4-{source}.pcm').read_bytes()
    if data != (folder / f'os3-{source}.pcm').read_bytes():
        raise ValueError(f'{source}: different PCM between ROMs')
    if not data or len(data) % 4:
        raise ValueError('empty or unaligned stereo PCM')
    pcm = array('h', data)
    if sys.byteorder == 'big':
        pcm.byteswap()
    frames = len(pcm) // 2
    print(source, 'matching SHA256', hashlib.sha256(data).hexdigest())
    print('stereo frames', frames, 'duration', round(frames / 48000, 5),
          'seconds, shorter by', expected * 1536 - frames, 'frames')
    for channel in range(2):
        samples = pcm[channel::2]
        rms = math.sqrt(sum(x*x for x in samples) / frames)
        print('channel', channel, 'RMS', round(rms, 2), 'peak', max(map(abs, samples)))
        if rms < 1:
            raise ValueError('silent channel')
        if source == 'tone':
            segment = samples[4800:-4800]
            edges = [n for n in range(1, len(segment)) if segment[n-1] <= 0 < segment[n]]
            hz = (len(edges)-1) * 48000 / (edges[-1] - edges[0])
            print('tone frequency', round(hz, 3), 'Hz')
            if abs(hz - 997) > 1:
                raise ValueError('unexpected tone')
    print('distinct left and right', pcm[::2] != pcm[1::2])
