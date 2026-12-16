# Private spatializer service

The native client starts one `spatial-service` process per private session. A Unix socket pair carries Binder RPC setup and file descriptors. The generated [ISpatializer](local/audio/ISpatializer.aidl) controls setup, profile, level and lifecycle. Audio crosses the process boundary through synchronized Android fast message queues (FMQs). No network listener, global service entry, public effect registration or mixer restart is needed.

The service accepts 48 kHz float PCM in 480-frame blocks, stereo or Android 7.1.4, and produces stereo. Open returns the V3 status, input and output queue descriptors. The client writes one block, signals the event word, checks the consumed and produced counts, then reads the output. The worker exits when its client releases the pipe or dies. This trusted single-client harness uses an offline timeout and synthetic session and I/O identifiers. It is unsuitable for direct use in an audio callback.

## Build and test

Use the [effect build inputs](../README.md#source-build), the [cross lab](../../cross/README.md) Binder RPC header and API 37 link library, SDK Build Tools 36 and NDK 30. Place the platform Binder NDK and libc++ link libraries in `$EQ/sys`, and V3 effect, V4 audio common and V1 eraser NDK libraries in `$EQ/phone`. Use fresh private output directories. The reference build needs no Xiaomi firmware.

```sh
bash product/effect/spatial/build.sh "$EQ" "$COMMON" --reference "$OUT"
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL"
```

For a separate comparison build, replace `--reference` with the path to a trusted extracted HyperOS 3 vendor tree and its matching ODM directory. The build links the process-local identity shim from [identity.c](../dap/identity.c) into `spatial-service` and exports `property_get`; the unmodified Xiaomi software effect still runs its own check, which passes in this process on a non-Xiaomi device. [stage.py](../dap/stage.py) stages the ODM spatializer tuning. A failed vendor check never selects the reference renderer automatically. A completed transport test alone says nothing about profile differences.

The runner requires an ordinary ADB shell on an enforcing API 37 ARM64 emulator or the matching Oppo selected with `--oppo`. The latter checks audio mode and playback before staging. In default offline mode the runner stages only temporary files, renders synthetic PCM, prints hashes and removes the directory. No microphone, music session or output device is used. Run only on an idle device. The simulated headphone selection can notify a connected native Dolby service.

## Emulator findings

The stock Android 17 arm64 emulator ran the client and service under distinct PIDs. Passing the full vendor effect descriptor over Binder RPC returned BAD_TYPE for a nested parcel. The smaller service contract keeps vendor parcels local and transfers just the queue descriptors and control values.

- Stereo was sample-exact. All 12 isolated impulses reached both ears with the expected left/right balance. Disabling spatialization selects a fixed downmix. The reference renderer uses synthetic per-channel delays and filtering, with no head tracking or Dolby algorithms.
- Two runs per layout matched byte for byte. The six-second stereo and 7.1.4 reference output SHA-256 prefixes were `59905dd4791b` and `da5b8f675a5e`.
- Twelve consecutive lifecycle runs rejected bad configurations and a nonfinite block, opened fresh queues for 2/12/2 channels, and detected worker disconnection. No worker remained. A missing executable failed startup.
- With the linked identity shim and ODM tuning, the vendor backend passed the Dolby security check. All eight offline profile renders matched the [Xiaomi 17 Ultra fixture hashes](../dap/README.md) for both layouts: Dynamic and Movie were identical, and Music and Voice differed. The independent model remains available through `--profiles`.

See [Independent headphone profiles](profiles/README.md) for the optional measured models, validation results and emulator test.

## Playback bridge

[Bridge](bridge.h) takes 48 kHz float stereo or Android 7.1.4 from its caller. A pump thread handles the blocking FMQ transactions. The callback uses eight preallocated 480-frame slots and a matching local delay, adding 80 ms before endpoint latency. The initial 40 ms ring missed deadlines during emulator callback bursts. An 80 ms ring covered observed bursts up to 2,880 frames. Longer bursts or scheduler stalls can still trip fallback.

Input is finite-checked and clamped to full scale. Stereo passes through. The local 12-channel mix sums to 0.96 per ear at full scale. A missed deadline retires the queue, preserves the delay and blends the last multichannel output into the local mix over 96 frames. The owner must reconnect off the audio thread. Stop callbacks before destroying the bridge. A stalled pump can take up to its FMQ timeout to join.

```sh
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --paced
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --aaudio
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --vendor-profiles
clang++ -std=c++20 -pthread -fsanitize=address,undefined product/effect/spatial/bridge_test.cpp -o "$OUT/bridge-test"
"$OUT/bridge-test"
```

The paced and AAudio modes use the independent renderer and three seconds of synthetic input per run. Paced runs use variable block lengths and discard output. AAudio runs require an emulator and open a shared stereo stream with 150 ms of initial silence. Use an audio-disabled emulator. Each layout runs once normally and once with a deliberate worker disconnect. An FMQ error is expected during disconnect. The host test covers stalled processing, late replies, invalid floats, clipping and mismatched queues.

On the muted Android 17 emulator, both paced runs completed 300 remote blocks. Normal AAudio runs completed 301 stereo and 300 multichannel blocks without fallback. All four AAudio runs reported zero underruns. After worker loss, 201,408 stereo and 205,248 multichannel output samples matched the delayed fallback within 1e-7 after the transition. These measurements cover callback output before the endpoint.

`--vendor-profiles` runs the vendor backend with `SPATIAL_BACKEND=vendor`. The bridge uses the measured 1,216-frame vendor delay and full-scale trim; each profile's expected output is produced first by a separate offline vendor session. On the muted Android 17 emulator, all 16 vendor profile runs (four profiles, two layouts, normal AAudio and forced worker disconnect) reported exact output and zero underruns. Normal runs verified 288,000 wet samples; forced disconnect fell back to the local mix and verified the remaining dry output. On the Oppo the same mode uses paced and disconnect runs because AAudio is emulator-only. The reference model suite still passes `--profiles`.

## Oppo findings

On the idle Find X9 Ultra, all 12 offline renders from the reference build matched the emulator hashes. Stereo, all 12 channel impulses and worker lifecycle checks passed. The earlier vendor build, before the identity shim and ODM staging, reported a failed vendor check and no profile differences. The current shim-linked build passed the check and matched the Xiaomi fixture hashes for all eight offline vendor profile requests. `--oppo --vendor-profiles` also completed all 16 paced and forced-disconnect runs with exact output and the expected local fallback.

`run.sh "$OUT" --oppo --paced` completed 300 remote blocks per layout without fallback. Both disconnect tests switched after 80 remote blocks and verified 203,328 fallback samples each. The phone used an ordinary shell and temporary files. No physical stream opened. The runner rejects `--oppo --aaudio`.

### Existing Bluetooth route

The Oppo spatializer output profile lists A2DP, A2DP headphones and BLE headset with 48 kHz stereo PCM. The phone can render a 7.1.4 input to two ears before Bluetooth encoding. The profile alone does not verify a connected earbud session.

With a known Atmos track playing in Apple Music and Studio enabled, run `python3 runtime/bluetooth_route.py "$OPPO"`. The check matches one playing session to its live JOC decoder, active 12-channel track, Studio effect, Oplus spatializer and Bluetooth output. It reads diagnostics without saving dumps or changing settings. A pass cannot establish acoustic quality or head tracking. During the test the phone had only the speaker selected and Apple Music was paused.

## KernelSU and Magic Mount RS

[inspect-oppo.sh](inspect-oppo.sh) reads the tested firmware's live mount, effect and linker state. With temporary root already active, run from the repository using the selected Oppo transport.

```sh
adb -s "$OPPO" shell "su -c 'sh'" < product/effect/spatial/inspect-oppo.sh
```

On CPH2841_17.0.1.200(EX01) with Magic Mount RS v4.2.1-999, the audio HAL shared init's mount namespace and saw the current Studio registration. It had both Studio and the original Oplus spatializer loaded. The vendor default namespace listed no link for the system Binder RPC library and there was no vendor copy. The emulator and Oppo RPC library hashes differed. This library is platform-private.

The existing companion root helper manages session controls. It has no PCM feed. A KernelSU module could stage a verified private worker and client after temporary root. A soft reboot may replace the client or audio HAL, so discard old queues on disconnect and acquire a fresh worker per session. The private endpoint is inherited at launch. Starting an unattached daemon from a boot script would leave it unreachable.

Routing Apple Music into the private renderer, whether the reference or vendor backend, still needs a platform-compatible bridge at a point where multichannel PCM is available. A session EQ insert preserves channel count, while this service reduces 12 channels to two. Test a channel-changing endpoint in isolation before considering any HAL registration. Keep Binder calls and worker startup off the mixer thread, bound latency and restore the stock route on worker loss. Preserve the current Studio overlay and firmware checks. No live route, boot script or KernelSU module is included here.
