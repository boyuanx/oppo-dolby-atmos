# Project progress

## Current state · 2026-12-15

**Apple Music plays Atmos on the tested Find X9 Ultra.** The decoder feeds
48 kHz 7.1.4 audio to the stock Oplus spatializer. Atmos EQ Studio adjusts
the playback session. The independent headphone renderer and its four profile
settings remain experimental. Apple Music and Studio do not use them.

On the Oppo, the unmodified Xiaomi software spatializer now reproduces all 24
headphone-profile captures byte for byte in the offline lab when its ODM tuning
file is staged and a process-local property shim satisfies the vendor check.
The private spatializer service links that shim and its vendor profile backend
passes the profile bridge tests on the emulator. The independent model remains
a 98–99% fallback. Apple Music and Studio still do not use this route.

The Studio baseline is `c0ec48d`. This checkpoint adds the renderer,
calibration tools and Bluetooth route checker. Raw captures stay local.

## Milestones

### 2026-12-14 · Decoder and activation

- [A separate default9 service](product/isolated/DEFAULT9.md) worked in a
  cold-boot emulator image. A late manifest mount and soft reboot did not
  establish the same registration on the Oppo. The working module adds the
  decoder to the existing software Codec2 store.
- [Oppo playback](evidence/oppo-live/) confirmed the Apple Music Spatial
  Audio switch, Atmos badge and multichannel decoder output.
  [Activation checks](evidence/oppo-auto/) covered temporary KernelSU root,
  Magic Mount RS and a soft reboot. Keep the firmware checks and
  [recovery procedure](evidence/oppo-live/README.md#state-and-recovery).

### 2026-12-15 · Studio and playback

- Studio uses a dedicated session effect for 5, 10 and 31 bands with
  per-channel editing. This supersedes the system-wide DynamicsProcessing
  volume experiment.
- Verified stereo and 7.1.4 switching on the Oppo. Each layout remembers its
  preset. Stereo presets also store Dolby Mobile surround and bass.

### 2026-12-15 · Xiaomi processing and independent rendering

- [Native effect tests](product/effect/dap/README.md) found that the Xiaomi
  17 Ultra passed the software check. All eight Oppo requests failed it and
  produced identical output across profiles within each layout. Connecting
  the native service on the emulator did not resolve the check. For hardware
  offload, none of the six Xiaomi DSP mappings resolved on the tested Oppo
  configurations.
- [AIDL worker and audio bridge](product/effect/spatial/README.md) passed
  silent tests on the Oppo with the original reference renderer. Each layout
  completed 300 remote blocks. Forced disconnect after 80 blocks verified
  203,328 fallback samples per layout. No physical output stream opened.
- The [independent profile model](product/effect/spatial/profiles/README.md)
  uses 24 synthetic Xiaomi captures. Dynamic (Auto) and Movie produced
  byte-identical results on these signals and share a model. Automatic
  content classification remains unverified.

### 2026-12-15 · Exact vendor reproduction

- Reversing the [DAP profile experiment](product/effect/dap/README.md)
  identified two blockers. `DlbGenClass2::check()` decrypts four property/value
  pairs and passes with one match; the result reaches `Dap2Process::init()`,
  which disables all profile processing when it fails. The software spatializer
  also prefers `/odm/etc/dolby/dax-default-spatializer.xml`; the lab had staged
  only the `/vendor` fallback.
- `stage.py` now stages the matching ODM XML, and a lab-only process-local
  property shim (`DAP_IDENTITY_SHIM=1`) satisfies the check in the probe without
  changing device properties. With both, the Oppo reproduced all 24 `cal1`–`cal3`
  captures byte for byte: correlation 1.000000, RMSE 0 and zero rejected
  parameters. The six-second fixture matched all six Xiaomi hashes.
- The independent model remains the fallback. The exact path needs the user's
  Xiaomi vendor and ODM files; live Oppo playback remains unverified.

### 2026-12-15 · Vendor-backed private service

- The private spatializer service now links the process-local identity shim and
  stages the ODM spatializer tuning. The unmodified Xiaomi effect therefore
  passes its check inside the worker, and `stage.py` / `build.sh` carry the
  tuning and shim from user-supplied firmware files.
- On the muted Android 17 ARM64 emulator, the vendor backend matched all six
  Xiaomi fixture hashes across the two layouts and four profiles. All 16
  vendor-profile live runs (four profiles, two layouts, normal AAudio and forced
  worker disconnect) reported exact output, zero underruns and the expected
  local fallback. The reference `--profiles` suite still passed.
- The bridge accepts the vendor profile delay (1,216 frames) and full-scale
  trim; the vendor live test compares against an offline vendor session. The
  same service and bridge runs passed on the Oppo: all eight offline vendor
  profiles matched the Xiaomi fixture hashes and all 16 paced and
  forced-disconnect runs reported exact output with the expected fallback.
  Apple Music routing and stock fallback remain unverified.

## Profile checkpoint · 2026-12-15

Waveform correlation with Xiaomi headphone output, by input layout and mix.
This table scores the independent model, not the exact vendor path above. Host
and Android ARM64 emulator scores agreed to six decimal places.

| Profile | Stereo 9 s | Stereo 12 s | 7.1.4 9 s | 7.1.4 12 s |
| --- | ---: | ---: | ---: | ---: |
| Dynamic | 99.0972% | 98.4247% | 99.1053% | 99.1394% |
| Movie | 99.0972% | 98.4247% | 99.1053% | 99.1394% |
| Music | 98.6231% | 98.0652% | 98.5089% | 98.4787% |
| Voice | 98.5760% | 98.3450% | 99.1454% | 99.1391% |

All 16 comparisons exceeded 98%. Both mixes were excluded from coefficient
fitting but reused to choose designs. Fresh validation is still needed.
Correlation alone cannot establish matching loudness or perceived sound.

### Remaining model differences

Signed levels below compare model RMS with Xiaomi RMS after aligning the
model at 1,440 frames and Xiaomi at 1,216 frames and compensating for the
model's −20 dB lab trim offline. Positive values mean the model was louder.
The exact vendor path reproduces the captures without these errors.

- **Stereo Music, 12 s** — The loud passage at 2–4 s accounted for 67.24%
  of squared error despite a +0.31 dB level difference. The quiet passage
  immediately afterward measured +3.55 dB with 95.55% correlation. Across
  the clip, left/right correlation was 0.421 versus Xiaomi's 0.482.
- **Stereo Voice, 9 s** — The first quiet 3 s measured +5.16 dB, followed
  by −0.25 dB in the loud section. This mix had the highest mean absolute
  level error at 2.54 dB.
- **7.1.4 Music** — Loud passages measured −0.99 dB on the 9 s mix and
  −1.02 dB on the 12 s mix. On the shorter mix, left/right correlation
  was 0.372 versus Xiaomi's 0.427.

### Integration limits and next checks

1. The exact vendor path now runs through the private AIDL service and its
   profile bridge on the emulator and the Oppo, with the identity shim linked
   into the worker. Wire live Apple Music routing and verify latency and stock
   fallback before considering playback; the Xiaomi files are not
   redistributable.
2. For the independent model, use the existing captures to test gain recovery
   after loud passages and stereo width separately. Track level and octave
   errors alongside correlation. Reserve fresh Xiaomi material for a blind
   check when available.
3. Test a channel-changing 12-to-2 endpoint in isolation. Studio preserves
   channel count and its root helper has no PCM feed. The profiled bridge
   adds 110 ms before output latency. Eight normal and eight forced-disconnect
   runs passed on the audio-disabled emulator. Live Oppo routing, latency
   and stock fallback still need verification.
4. Check the existing playback path with connected Bluetooth earbuds using
   `python3 runtime/bluetooth_route.py "$OPPO"` during a known Atmos track.
   Bluetooth playback and Android Auto output remain unverified.
