# Independent headphone profiles

The private reference service accepts `setProfile(0..3)` after opening and enabling the stream, before starting. IDs map to Dynamic (Auto), Movie, Music and Voice. Reopen to return to the original reference path. The default stays unchanged. The profile bridge must use the corresponding delayed, attenuated fallback. Profile and level changes are rejected during profiled playback.

The model approximates the Xiaomi 17 Ultra HyperOS 3 **software headphone** response to 48 kHz stereo and Android 7.1.4 float PCM. It predicts two ear signals. It does not implement Xiaomi speaker DSP, head tracking, Dolby metadata processing or an automatic content classifier. It is experimental and confined to the private renderer. Neither the companion nor Apple Music uses these profiles.

The 24 captures were recorded while the Xiaomi 17 Ultra loaded its ODM tuning file `/odm/etc/dolby/dax-default-spatializer.xml`. The unmodified Xiaomi effect now reproduces all 24 files byte for byte on the Oppo with the matching ODM tuning staged and the process-local identity shim described in the [DAP profile experiment](../../dap/README.md); that is the exact reference path. The fitted model below remains an independent approximation, currently 98–99%, for use without Xiaomi files.

## Measurements

An unprivileged idle Xiaomi ran three synthetic sequences for each of four selections and both layouts. All 24 runs reported a successful vendor check. Dynamic and Movie gave identical float samples throughout each pair. They share one model until a measurement distinguishes them. Music and Voice differed from each other and from Dynamic for both layouts.

The dominant front impulse arrived at frame 1,216. At the end of consecutive quiet and medium broadband steps (approximately −55 and −35 dBFS RMS), stereo output gain changed from 8.1 to 10.2 dB for Dynamic, 15.4 to 7.2 dB for Music and 19.4 to 11.1 dB for Voice. Those gains depend on signal history. They are unsuitable as fixed EQ gains.

The direct path uses 480 taps per stereo input and 240 per 7.1.4 input. The fit alternates between estimating the channel filters and the changing level. Stereo uses a second filter bank for shared content. A common 160 ms reflection response is estimated across the calibration impulses, with a separate send per channel. Partitioned FFT convolution runs alongside the direct path. A 12-band mid/side correction uses overlapping 20 ms windows.

The gain model measures level, spectral tilt, low-frequency and center energy, crest factor and level history every 10 ms. A linked limiter uses 1 ms peak measurements. Wet and fallback paths both apply a fixed **−20 dB lab trim**, with a wet sample ceiling of 0.1 full scale. This is a digital ceiling only. The renderer adds 1,440 frames (30 ms) to the bridge's 3,840 frames, totaling 110 ms before output latency. The earlier fit used 81 ms. The renderer must be constructed outside the callback.

## Validation

Each cell lists the nine-second mix first and the twelve-second mix second. The first follows five three-second calibration steps. The second follows eighteen two-second steps. Zeroing both evaluation inputs and their aligned outputs produced byte-identical coefficients. Both mixes informed model selection, so these are development results. Generalization to new audio remains unverified.

The score compares complete interleaved stereo waveforms at fixed offsets of 1,216 frames for Xiaomi and 1,440 for the model. It compensates for the −20 dB trim in analysis only, with no per-clip gain or lag search. RMSE is the root mean squared sample error in full-scale units. Level error averages absolute differences over 250 ms RMS windows. Octave error uses nine bands from 63 Hz through 16 kHz. L/R error compares inter-ear correlations.

| Layout | Mode | Level MAE, dB | Octave MAE, dB | L/R error | Correlation | RMSE |
| --- | --- | ---: | ---: | ---: | ---: | ---: |
| Stereo | Dynamic / Movie | 0.3096 / 0.5768 | 0.4468 / 0.3658 | 0.0095 / 0.0176 | 0.9910 / 0.9842 | 0.0236 / 0.0268 |
| Stereo | Music | 1.6893 / 1.3556 | 0.8451 / 0.8144 | 0.0060 / 0.0615 | 0.9862 / 0.9807 | 0.0317 / 0.0321 |
| Stereo | Voice | 2.5434 / 1.3277 | 0.3942 / 0.3965 | 0.0305 / 0.0104 | 0.9858 / 0.9835 | 0.0303 / 0.0287 |
| 7.1.4 | Dynamic / Movie | 0.7645 / 0.5686 | 1.1505 / 0.4215 | 0.0048 / 0.0093 | 0.9911 / 0.9914 | 0.0321 / 0.0232 |
| 7.1.4 | Music | 0.8545 / 0.8594 | 1.2684 / 0.5345 | 0.0555 / 0.0194 | 0.9851 / 0.9848 | 0.0362 / 0.0294 |
| 7.1.4 | Voice | 1.4731 / 0.7550 | 0.5258 / 0.4203 | 0.0162 / 0.0091 | 0.9915 / 0.9914 | 0.0259 / 0.0229 |

Music improved from 0.946 / 0.944 to 0.9862 / 0.9807 in stereo and from 0.936 / 0.951 to 0.9851 / 0.9848 in 7.1.4. The weakest result clears 0.98 by only 0.000652. Correlation ignores constant gain differences. Stereo Voice level error on the first mix increased from 2.26 to 2.54 dB, and 7.1.4 Dynamic octave error increased from 0.73 to 1.15 dB. The score script requires every correlation above 0.98, level MAE below 3 dB and the trimmed peak ceiling.

## Reproduction

Run from the repository root with Python 3.13, NumPy 2.5.5 and SciPy 1.18.1. Use the [private lab inputs](../../dap/README.md) and a connected, idle Xiaomi. The simulated headphone selection may notify the native Dolby service. Keep the inputs, PCM and logs under ignored build directories.

```sh
p=product/effect/spatial/profiles
python3 "$p/signals.py" build/cal1 build/cal2 build/cal3
for dir in build/cal1 build/cal2 build/cal3; do
    bash product/effect/dap/run.sh "$VENDOR" "$EQ" "$COMMON" --xiaomi "$dir" || exit 1
done
python3 "$p/fit.py" build/cal1 build/cal2 build/cal3 > build/fitted.h
cmp build/fitted.h "$p/fitted.h"
clang++ -std=c++20 -O3 -Wall -Werror "$p/render_test.cpp" -o build/render-test
build/render-test
clang++ -std=c++20 -O3 -Wall -Werror "$p/reflections_test.cpp" -o build/reflections-test
build/reflections-test
python3 "$p/score.py" build/cal1 build/cal3 build/render-test
```

The comparison checks reproducibility with the original captures. New recordings or different numeric libraries can change the fit. Review differences before replacing coefficients. Build the [reference service](../README.md) and run on an audio-disabled emulator.

```sh
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --profiles
```

The profile test checks all eight offline responses, invalid controls, playback and deliberate worker disconnection. It compares rendered samples after the model delay to a local model computed before the stream opens. After disconnection it checks the aligned local mix following a 96-frame transition. An FMQ error is expected on worker loss.

Host and Android ARM64 scoring agreed to six decimal places for all 16 correlation results. On the muted Android 17 ARM64 emulator all eight normal and eight disconnect runs reported zero AAudio underruns. Each normal run matched 288,000 samples within 1e-7, with zero fallback blocks. Each forced disconnect matched at least 211,968 fallback samples. The four original unprofiled playback tests passed, and the default offline output hashes remained unchanged. Host checks under AddressSanitizer and UndefinedBehaviorSanitizer covered silence, overload, direct left/right balance, reflection alignment, every input channel and fresh state.
