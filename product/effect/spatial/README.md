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

[Bridge](bridge.h) takes 48 kHz float stereo or Android 7.1.4 from its caller. A pump thread handles the blocking FMQ transactions. Before starting AAudio, the client rounds the negotiated buffer up to 480-frame blocks and reserves one extra block for the worker. The private bridge preallocates 8–20 blocks (80–200 ms). It rejects larger requests before playback. Paced runs retain eight blocks. The concurrent stock path retains twelve and rejects sinks that require more.

The reported `steady_burst` counts frames in consecutive callbacks separated by less than 2 ms, measured after the first second. The negotiated buffer is a sizing input, not a deadline guarantee. Worker stalls can still trigger fallback. `delay_frames` includes both the bridge and the profile delay, before the AAudio sink queue.

Input is finite-checked and clamped to full scale. Stereo passes through. The local 12-channel mix sums to 0.96 per ear at full scale. A missed deadline retires the queue, preserves the delay and blends the last multichannel output into the local mix over 96 frames. The owner must reconnect off the audio thread. Stop callbacks before destroying the bridge. A stalled pump can take up to its FMQ timeout to join.

```sh
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --paced
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --aaudio
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --vendor-profiles
bash product/effect/spatial/run.sh "$OUT" --oppo --vendor-live
bash product/effect/spatial/run.sh "$OUT" --oppo --model-live
clang++ -std=c++20 -pthread -fsanitize=address,undefined product/effect/spatial/bridge_test.cpp -o "$OUT/bridge-test"
"$OUT/bridge-test"
```

The paced and AAudio modes use the independent renderer and three seconds of synthetic input per run. Paced runs use variable block lengths and discard output. The `--aaudio` runs require an emulator and open a shared stereo stream with 150 ms of initial silence. Use an audio-disabled emulator. Each layout runs once normally and once with a deliberate worker disconnect. An FMQ error is expected during disconnect. The host test covers stalled processing, late replies, invalid floats, clipping and mismatched queues.

On the muted Android 17 emulator, both paced runs completed 300 remote blocks. Normal AAudio runs completed 301 stereo and 300 multichannel blocks without fallback. All four AAudio runs reported zero underruns. After worker loss, 201,408 stereo and 205,248 multichannel output samples matched the delayed fallback within 1e-7 after the transition. These measurements cover callback output before the endpoint.

`--vendor-profiles` runs the vendor backend with `SPATIAL_BACKEND=vendor`. The bridge uses the measured 1,216-frame vendor delay and full-scale trim; each profile's expected output is produced first by a separate offline vendor session. On the muted Android 17 emulator, all 16 vendor profile runs (four profiles, two layouts, normal AAudio and forced worker disconnect) reported exact output and zero underruns. Normal runs verified 288,000 wet samples; forced disconnect fell back to the local mix and verified the remaining dry output. On the Oppo the same mode still uses paced and disconnect runs; `--vendor-live` runs the same profile set through phone AAudio. The reference model suite still passes `--profiles`.

The physical `--vendor-live` and `--model-live` diagnostics run eight
layout/profile combinations. Rebuild the test client before use. Before
each request the runner checks for idle audio, no call or recording,
and speaker media volume zero with only the speaker selected. Unknown
state stops the test. The runner never changes volume. The client checks
processed samples in a separate buffer and submits silence to AAudio
(`silent=1`) even on a route change. Verify the guard offline with
`bash product/effect/spatial/live_idle_test.sh`.

In the earlier speaker test on the idle Find X9 Ultra, all eight vendor runs logged
the vendor check PASS, matched the offline expected output (`exact=1`) and
reported `xruns=0` over 288,000 wet samples each. AAudio reported 2,886-frame
buffers, 962-frame bursts, sink queue medians of 105.48–106.77 ms and p95 of
121.22–123.10 ms across 258–260 samples. The phone used its current speaker
route with STREAM_MUSIC speaker volume at 0, so this covers processing and
AAudio queueing, not audible headphone output or Apple Music. The independent
model passed all eight runs (`exact=1`, `xruns=0`) with queue medians of
106.00–107.05 ms and p95 of 122.00–123.04 ms; it uses no vendor library or
identity shim.

## Oppo findings

On the idle Find X9 Ultra, all 12 offline renders from the reference build matched the emulator hashes. Stereo, all 12 channel impulses and worker lifecycle checks passed. The earlier vendor build, before the identity shim and ODM staging, reported a failed vendor check and no profile differences. The current shim-linked build passed the check and matched the Xiaomi fixture hashes for all eight offline vendor profile requests. `--oppo --vendor-profiles` also completed all 16 paced and forced-disconnect runs with exact output and the expected local fallback.

`run.sh "$OUT" --oppo --paced` completed 300 remote blocks per layout without fallback. Both disconnect tests switched after 80 remote blocks and verified 203,328 fallback samples each. The phone used an ordinary shell and temporary files. No physical stream opened. The runner still rejects `--oppo --aaudio`; the explicit `--vendor-live` and `--model-live` modes open a temporary phone AAudio stream, leave system audio configuration unchanged, and remove their staged files.

### Existing Bluetooth route

The Oppo spatializer output profile lists A2DP, A2DP headphones and BLE headset with 48 kHz stereo PCM. The phone can render a 7.1.4 input to two ears before Bluetooth encoding. The profile alone does not verify a connected earbud session.

With a known Atmos track playing in Apple Music and Studio enabled, run `python3 runtime/bluetooth_route.py "$OPPO"`. The check matches one playing session to its live JOC decoder, active 12-channel track, Studio effect, Oplus spatializer and Bluetooth output. It reads diagnostics without saving dumps or changing settings. A pass cannot establish acoustic quality or head tracking. On Beo Grace the live JOC player used a stereo A2DP mixer with spatialization inactive. The diagnostic reports this separately and returns failure because the spatializer was absent.

Add `--timing` to check the processing period on Bluetooth, wired or USB
headphones. The diagnostic requires matching input and output frame counts
on Studio and the Oplus spatializer at 48 kHz. It checks float PCM,
7.1.4 through Studio and stereo at the spatializer output. A block period
alone cannot establish latency or confirm a safe worker deadline.

## KernelSU and Magic Mount RS

[inspect-oppo.sh](inspect-oppo.sh) reads the tested firmware's live mount, effect and linker state. With temporary root already active, run from the repository using the selected Oppo transport.

```sh
adb -s "$OPPO" shell "su -c 'sh'" < product/effect/spatial/inspect-oppo.sh
```

On CPH2841_17.0.1.200(EX01) with Magic Mount RS v4.2.1-999, the audio HAL shared init's mount namespace and saw the current Studio registration. It had both Studio and the original Oplus spatializer loaded. The vendor default namespace listed no link for the system Binder RPC library and there was no vendor copy. The emulator and Oppo RPC library hashes differed. This library is platform-private.

The existing companion root helper manages session controls. It has no PCM feed. A KernelSU module could stage a verified private worker and client after temporary root. A soft reboot may replace the client or audio HAL, so discard old queues on disconnect and acquire a fresh worker per session. The private endpoint is inherited at launch. Starting an unattached daemon from a boot script would leave it unreachable.

Routing Apple Music into the private renderer, whether the reference or vendor backend, still needs a platform-compatible bridge at a point where multichannel PCM is available. A session EQ insert preserves channel count, while this service reduces 12 channels to two. Test a channel-changing endpoint in isolation before considering any HAL registration. Keep Binder calls and worker startup off the mixer thread, bound latency and restore the stock route on worker loss. Preserve the current Studio overlay and firmware checks. The [Studio boot module](../studio_module/README.md) uses the separate system effect.

### System spatializer trial

The single-client service is not the only connection point: Android's system
spatializer effect can temporarily be replaced in the audio effect HAL. This
is a one-boot lab trial, not a production install.

Prepare the local inputs from a staged HyperOS 3 or 4 vendor tree with its
matched ODM tuning. `patch_vendor.py` copies the Xiaomi-only dependency
libraries, sets `RUNPATH=$ORIGIN` so the audio HAL can resolve them from the
effect directory, and makes `DlbGenClass2::propIsMatched` return true in the
local library copy. It does not edit the vendor partition, ODM
partition, device properties, or any persisted file. The generated files
remain outside Git.

It also writes `SHA256SUMS`. The trial script requires that manifest, checks
the pushed files against it and checks its own copies again before mounting
them. The ADB shell can write to the push directory, so this catches damaged
or mixed files. It does not authenticate them. For a kit made before the
manifest existed, run `patch_vendor.py` again into a new directory.

```sh
python3 -B product/effect/dap/stage.py "$VENDOR" "$STAGE"
python3 -B product/effect/spatial/patch_vendor.py "$STAGE" "$SRC"
adb -s "$OPPO" shell 'rm -rf /data/local/tmp/atmos-spatializer-trial-src; mkdir /data/local/tmp/atmos-spatializer-trial-src'
adb -s "$OPPO" push "$SRC"/* /data/local/tmp/atmos-spatializer-trial-src/
adb -s "$OPPO" shell "su -c 'sh -s -- check'" < product/effect/spatial/oppo_spatializer_trial.sh
adb -s "$OPPO" shell "su -c 'sh -s -- activate'" < product/effect/spatial/oppo_spatializer_trial.sh
adb -s "$OPPO" shell "su -c 'sh -s -- verify'" < product/effect/spatial/oppo_spatializer_trial.sh
```

`activate` needs an idle audio system and a KernelSU shell in the master mount
namespace. It layers three temporary objects over the existing mounts:
`/vendor/lib64/soundfx` with the prepared Xiaomi libraries, `/odm/etc/dolby`
with the matched tuning XML, and `/odm/etc/audio_effects_config.xml` with the
stock spatializer registration replaced by the Xiaomi library and
`ccd4cf09-a79d-46c2-9aae-06a1698d6c8f`. It restarts the audio server and HAL
and requires the new spatializer UUID to appear. Roll back with
`adb -s "$OPPO" shell "su -c 'sh -s -- rollback'" < product/effect/spatial/oppo_spatializer_trial.sh`.

On CPH2841_17.0.1.200(EX01), with the existing Studio overlay preserved, the
trial registered the effect as `Spatializer` / `Dolby Laboratories` with UUID
and type `ccd4cf09-a79d-46c2-9aae-06a1698d6c8f`. A synthetic 7.1.4 AudioTrack
reported `enabled=true available=true canSpatialize=true`, routed through the
`SPATIALIZER` output thread, and reported zero underruns. Apple Music then
played an Atmos track: the JOC decoder opened (`ddpdec_open JOCD_MODE`), the
player reported `isSpatialized=true` with channel mask `0x2d63f`, the
`SPATIALIZER` output thread had one active track, and
`DlbSpatializerProcess.process()` was called more than 5,000 times with
12-channel input and `ProcessingMode=1`. Atmos EQ Studio remained attached on
the same output and processed 10 bands across 12 channels. The vendor
`SpatializerEffectImpl::createContext()` path calls `DlbGenClass2::check`;
the local `propIsMatched` patch makes that check return true. The library's
PASS diagnostic is gated by `persist.vendor.dolby.loglevel`, so the phone log
is not used as proof of that return value; the private-service test of the
same local patch did log PASS.

The trial tone ran on the current speaker route. No headphone, acoustic or
Apple Music latency measurement was made. Rollback unmounted all three layers,
restored the stock Oplus spatializer, and matched the original config and
effect-tree hashes. The system spatializer route is therefore proven for this
lab setup, but it still needs the compatibility-patched library and a temporary
KernelSU overlay; the unmodified vendor check still rejects the phone.

#### Recovery and reboot

The overlay lasts one boot. An earlier active-overlay audio HAL restart
preserved the effect. A reboot discards the temporary mounts. The next
activation can remove an empty mount point left behind by reboot. It
refuses a nonempty directory or a separate ODM tuning mount on this build.

After activation, run the optional foreground monitor in a second terminal.
Keep the connection open. Closing it stops monitoring and leaves the trial
in place. For a planned rollback, stop playback and use the rollback command
above. After rollback or reboot, run the read-only stock check with temporary
root available.

```sh
trial=product/effect/spatial/oppo_spatializer_trial.sh
adb -s "$OPPO" shell "su -c 'sh -s -- guard'" < "$trial"
adb -s "$OPPO" shell "su -c 'sh -s -- stock'" < "$trial"
```

The monitor checks the three overlay bindings and registered effect UUID
every five seconds. It reads the UUID from AudioFlinger again when either
audio service has restarted and on every tenth healthy check. Three
consecutive misses trigger a recheck. If the failure persists and the phone
is idle, it rolls back and restarts audio. While audio stays busy the wait
between retries doubles up to one minute.
Activation and rollback use the same file lock. A monitor exits when its
original trial ends. A registered effect can still produce bad audio or
silence. This monitor cannot detect either condition or switch effects
during playback.

Both automatic and manual rollback defer while a call, recording or
playback is active or the state is unknown. If AudioFlinger stays
unresponsive, reboot when safe to discard the overlays. `stock-verified`
requires the Oplus effect UUID, no trial or separate tuning mount, and
matching pre-trial config and effect-library hashes. A missing saved
baseline or a change to the underlying Studio overlay can prevent
verification. The hashes cover the config and libraries only. The baseline
is kept in `/data/adb/atmos-spatializer-trial.before`, out of reach of the
ADB shell. A baseline saved by an older script under `/data/local/tmp` is
ignored.

Run `bash product/effect/spatial/oppo_spatializer_trial_test.sh` for
synthetic recovery tests. On the Oppo, detaching the trial tuning bind triggered rollback.
Both audio service PIDs changed, the Oplus UUID and original hashes matched,
and Studio remained available. The combined package passed the same fault
test. A full reboot remains untested.

The committed trial script was rerun for the stereo control: an Apple Music
stereo track reported `isSpatialized=false` and channel mask `0x3`, the
`SPATIALIZER` output thread stayed idle (`activeTracks:0`), and playback stayed
on the normal mixer with Atmos EQ Studio and OplusAudioX. An Atmos track in the
same run reported `isSpatialized=true` and channel mask `0x2d63f`, activated the
`SPATIALIZER` output thread, and drove the Dolby effect. The trial was rolled
back again afterward.

## Parallel return and timing lab

Use the existing private vendor stage and the Android 17 SpatialLab AVD
with host audio disabled. The AVD has no Apple Music or system spatializer.
These parallel return tests use paced output on the Oppo. All sources are synthetic.

```sh
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --two-bursts
bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" --parallel
bash product/effect/spatial/run.sh "$OUT" --oppo --parallel
```

The bridge consumes a synchronized stereo return in parallel with the input.
The return must stay active and have a known delay no greater than the wet
renderer. A missed deadline retires the remote queue. After the 96-frame
fade, the delayed return supplies both ears. The parallel test uses an
inverted signal with 317 frames of delay to distinguish it from local downmix.

The control thread samples the AAudio presentation timestamp and written frame
count after the first 500 ms. Queue figures estimate when the next written
frame would play. They exclude upstream processing and physical transport.
The two-burst experiment requires the negotiated size and 100 valid samples.
Both the default and requested sizes were 4,360 frames on this AVD.
Release timing counts audio frames from a request to close the worker lease.
It does not timestamp process exit or sound at the headphones.

### Stock response

Use a private, separate stock directory with the built `spatial-stock`,
three Android NDK interface libraries from a reference build and the tested
Oppo firmware's `libOplusSpatializerAidl.so`, `liboplus_audiox.so`,
`libc++_shared.so` and `libMNN.so`. Keep these files and all output private.
The local AIDL proxy serializes calls across the effect interface. The
12-channel buffer mask alone left the active count at two. The tested stock
effect required its own active count parameter (0x100100ba). This is specific
to the tested firmware. The AVD opens the effect but lacks the Oppo room
models and stalls on the first block. Generate the response on an idle Oppo.

```sh
bash product/effect/spatial/stock.sh "$STOCK" --oppo
cp "$STOCK/stock.f32" "$OUT/"
for mode in --stock-return --limited-return; do
    bash product/effect/spatial/run.sh "$OUT" "$EMULATOR_SERIAL" "$mode" || break
    bash product/effect/spatial/run.sh "$OUT" --oppo "$mode" || break
done
```

The first mode compares exact wet samples and replays the recorded stock
response on disconnect. The second checks the peak and combined stereo energy
of each complete wet block against its aligned stock block, then checks the
returned samples after the fade. The experimental limiter uses one gain per
10 ms stereo block, immediate reduction and a maximum gain increase of 0.02
per block. These checks exclude the 2 ms fallback fade. They cannot establish
perceived loudness, hearing safety, or freedom from gain modulation.
Neither mode connects a live stock effect to the bridge.

### Concurrent stock and vendor rendering

RoomLab adds the 22 original spatializer tuning files to a separate copy
of the pinned Android 17 AVD. It keeps the SDK audio policy and uses the
existing offline lab signer. Use the [emulator tools](../../isolated/README.md)
and a new private output directory. Keep all images and inputs out of Git.

```sh
mkdir "$ROOM"
python3 -B product/effect/spatial/room_image.py "$AVBTOOL" "$IMAGE_DIR" "$MODELS" "$ROOM"
ANDROID_AVD_HOME="$ROOM/avd" emulator -avd RoomLab -no-window -no-snapshot -no-audio -port 5584
```

In another shell, use the stock directory described above with no preexisting
fixture. After boot, run the stock check and then the concurrent tests.

```sh
bash product/effect/spatial/stock.sh "$STOCK" emulator-5584
cp "$STOCK/stock.f32" "$OUT/"
STOCK="$STOCK" bash product/effect/spatial/run.sh "$OUT" emulator-5584 --dual-return
```

The stock worker receives 480-frame blocks from the source callback.
The client aligns its stereo output using the measured front-channel peak.
Only the live worker supplies the return. The saved fixture checks the
worker's samples and the transition after the Xiaomi worker exits.
The render queues are fixed in size. Only the test oracle depends on clip length.
It does not register a system spatializer, capture other apps or attach
to Apple Music. On the tested idle Oppo, use `--oppo` in place of the
emulator serial only after the emulator passes. This discards audio.

Concurrent mode uses twelve 480-frame slots. An eight-slot trial experienced
an early fallback with the callback-driven source. Twelve slots and the
1,216-frame Xiaomi response total 6,976 frames (145.33 ms) before the sink.
All other modes keep eight slots. The test clock measures frame distance from
the worker release request through the last fade frame. It cannot establish
the time at which listeners hear the transition.

### Private AIDL endpoint

The endpoint test drives Android's V3 `IEffect` proxy in the client process.
Its synchronized FMQs carry 48 kHz float 7.1.4 in and stereo out. It rejects
a 12-channel output, splits irregular input into 480-frame render blocks,
and retires all queues at STOP or RESET. Each new track needs a new instance.
The test does not publish an Android effect factory or restart audio services.

The stock worker initializes its room model with one silent block before
accepting input. Regenerate the stock fixture after changing this sequence.
The 16-slot ring retains 160 ms of PCM and reuses each input slot for its
stereo result. A missed stock deadline terminates the route. Xiaomi worker
loss leaves the stock processor running.

```sh
clang++ -std=c++20 -O2 -pthread -fsanitize=address,undefined \
    product/effect/spatial/stock_ring_test.cpp -o "$OUT/stock-ring-test"
"$OUT/stock-ring-test"
STOCK="$STOCK" bash product/effect/spatial/run.sh "$OUT" emulator-5584 --endpoint-return
```

Use a freshly built endpoint and the matching private stock fixture. Synthetic
input arrives in groups of 127, 241, 512, 960 and 80 frames. The test compares
complete wet blocks with an independently rendered and level-limited response,
the 96-frame fade with the expected blend, and subsequent samples with the
stock return. The reported maximum FMQ round trip includes polling and host
scheduling. It excludes the renderer's fixed delay and the hardware sink.

### Android framework benchmark

Use a disposable ARM64 RoomLab AVD with host audio disabled. The adapter
defaults to a stock Oplus relay. It assumes one synthetic 7.1.4 track and declines
sensor updates. Never install this test factory or policy on a phone.

With the private DMS factory stage, Oplus stock stage, 22 room models and
an Android 17 r1 hardware/interfaces checkout, run from this directory.
Put the NDK LLVM and e2fsprogs tools on PATH. Use fresh output directories.

```sh
bash framework/core_headers.sh "$INTERFACES" "$EQ" "$COMMON" "$OUT/core"
bash build_factory.sh "$OUT/core" "$EQ" "$COMMON" "$FACTORY" "$OUT/factory"
bash framework/build_adapter.sh "$EQ" "$COMMON" "$OUT/plugin"
bash framework/build.sh "$OUT/app"
mkdir "$OUT/image"
python3 -B room_image.py "$AVBTOOL" "$SDK_IMAGE" "$MODELS" "$OUT/image" \
    "$VENDOR" "$OUT/factory" "$STOCK" "$OUT/plugin/libroomlab.so"
ANDROID_AVD_HOME="$OUT/image/avd" emulator -avd RoomLab -no-window -no-snapshot -no-audio -port 5582
```

In another terminal after boot, confirm the AVD name and use only that serial.

```sh
lab() { adb -s emulator-5582 "$@"; }
lab emu avd name | grep -qx RoomLab || exit 1
lab install -r "$OUT/app/RoomLab.apk"
lab push "$OUT/app/wired.jar" /data/local/tmp/wired.jar
lab shell chmod 444 /data/local/tmp/wired.jar
jack() { lab shell CLASSPATH=/data/local/tmp/wired.jar app_process /system/bin WiredLab "$1"; }
jack connect
sleep 2
lab shell am start -W -n local.audio.roomlab/.Playback
sleep 3
lab shell dumpsys media.audio_policy | grep -A9 '^ Spatializer:'
sleep 14
jack disconnect
sleep 2
lab logcat -d -s RoomLab:I RoomLabFx:I
```

Require relay ready, input mask fff, nonzero active blocks, 720,000 frames
written, zero underruns and no factory crash. The relay counters cover the
inner stock FMQ exchange, excluding the framework queue and sink. A stock
queue error ends the relay. The stock build runs without a worker.

For the independent Music model, pass `model` as the fourth argument to
`framework/build_adapter.sh`. Use `loss` to stop its queue worker after
one silent warm-up and 600 live 10 ms requests. Rebuild the disposable
image for each variant. The fault is compiled out of ordinary builds.

The model runs in a separate thread in the emulator effect factory. Its
480-frame staging block and 1,440-frame response place the nominal front
peak at 40 ms. The benchmark delays the stock return by 1,144 frames
at 4,096 frames per block or 1,624 at 960. Both paths apply a −20 dB lab
trim. The model's peak and energy are limited to the aligned stock block.
After stock processing the alternate can wait up to 25 ms in total, with
a deadline 42.666 ms from entry for this 4,096-frame benchmark. The
earlier deadline wins. Neither interrupts a stalled stock exchange.
Both are software deadlines and may be exceeded by scheduler delays.

For a full 15-second loss run require 600 successful model hops, nonzero
changed samples, a 96-frame fade and zero mismatches across a nonempty
comparison. This checks the completed relay output against a separately
delayed and trimmed stock buffer starting after the observed failure and fade. A
successful test does not establish process isolation or phone readiness.

### Measuring the relay

Set `ROOMLAB_MEASURE=1` when building the model or worker adapter in a
disposable, muted image. Append `--ez impulse true` to the RoomLab Playback
launch. Repeat with `--ei offset 1379` to move the pulse across block
boundaries. The first two seconds contain one front-left impulse near
one second. The remaining 13 seconds exercise all twelve channels.

Require `pulse valid=1` and compare the stock, raw worker and limited
relay peak positions relative to the input pulse. At 48 kHz, divide
frame differences by 48 for milliseconds. Check worker hops, changed
samples and failures separately. A zero underrun count alone can also
mean stock handled the entire signal. After worker loss require a
96-frame fade, a positive comparison count and zero mismatches.

Setting `ROOMLAB_SMALL_BLOCKS=1` also repacks the emulator's 4,096-frame
calls into 960-frame transactions with a 10 ms deadline per transaction.
The peak counters exclude the extra 960-frame staging buffer (20 ms).
The emulator delivers these transactions in bursts. This measures relay
timing without reproducing a hardware sink paced every 20 ms.

For fixed cadence, build a separate disposable factory with
`ROOMLAB_PACED=1` on `build_factory.sh` and use a measured worker adapter.
Leave the virtual jack disconnected and do not start Playback. After a
15-second startup delay the factory opens three fresh effects two seconds
apart between trials. Each receives 750 synthetic 960-frame blocks at
absolute 20 ms intervals through the effect queues. The client uses a
4 MiB thread stack for the stock room model and discards all output.

Check `RoomPace` alongside `RoomLabFx` and `RoomLabWorker`. Completion
time includes wakeup jitter, queue polling and processing from the
scheduled start. Require zero late blocks, at least 648 active tone
blocks out of 650 (allowing for the delayed onset), and successful close
and destruction. Verify 1,500 worker hops and a valid pulse on healthy
runs. For a worker stop during the second run, verify the fade and
comparison counters above and full worker recovery on the third run.
This client does not exercise AudioFlinger routing or the hardware sink.

### Paced session comparison

Set `ROOMLAB_SESSION=1` and `ROOMLAB_PIPELINE=1` on both the paced
factory and measured stock-level adapter. Enable the route guard on
the adapter. The client selects analog headphones before each of five
960-frame trials. It includes both
Studio and spatializer queue exchanges in the same 20 ms deadline.

| Trial | Input | Expected stock prefix | Expected stock tail |
| --- | --- | --- | --- |
| 0 | Delayed stock without Studio | 1 | 1 |
| 1 | Studio on every block | 0 | 0 |
| 2 | One changed insert sample at block 300 | 0 | 1 |
| 3 | No insert callback at block 300 | 0 | 1 |
| 4 | Repeated wired description at block 300 | 0 | 1 |

The spatializer receives identical synthetic input in every run. The
client skips the startup silence and fingerprints replies 1–299.
Interrupted trials must match the uninterrupted worker prefix, and
reply 299 must differ from the stock control. The client reconstructs
the expected 96-frame transition using the last delivered stereo sample
and the stock control. It checks the remainder of reply 300 and every
subsequent sample against the stock fingerprint. Require `activePrefix=1`,
`fadeMatch=1`, 598 worker hops and zero mismatches in trials 2–4.
The stock control has no worker hops.

### Simulated A2DP channel check

Set `ROOMLAB_A2DP=1` on the buffered reference `worker` session adapter
and paced session factory. The factory sends a single `OUT_DEVICE` with
connection `bt-a2dp`. This replaces the analog description in this
test build only. Generic A2DP does not identify headphones. Never use
this selection rule on a phone.

The factory sends one impulse per Android 7.1.4 channel, 300 ms apart,
before the continuous tones. For each ear the peak must exceed ten
times the preceding block's peak and an absolute floor of 1e-9. Each
left or right source must favor its own ear. Center and LFE must have
a peak ratio below 2 in either direction. Trial 4 repeats the A2DP
description to revoke the worker. Require the same fallback checks
as in the analog trial. There is no Bluetooth encoder or headset in
this test.

### Native compatibility control

Use the same session settings with the `native-verified` adapter and
matching ODM tuning file. This variant uses the emulator's unchanged
platform identity and closes immediately on a missing or negative
compatibility result. Build the A2DP factory with `ROOMLAB_EXPECT_STOCK=1`
and `ROOMLAB_REJECT_DIRECT=1` for a confirmed rejection. Require DMS
reachability, an explicit negative result and zero worker hops. The first
open keeps the negotiated staging block. The next open must report
`stock queues after vendor rejection`, skip the worker and move the
impulse peak from frame 1,256 to 296. The adapter remembers a rejection
until the factory exits. It never switches queues midstream.

`native-fallback` is deprecated. It uses the same unmodified check and platform
identity but replaces the rejected vendor effect with the independent Music
model inside the worker. Use `native-compatible` for the active lab path.
Expect the FAIL diagnostic, `fallback model compatibility=-1` and nonzero
worker hops if reproducing the historical run.

For the missing-worker control, keep `ROOMLAB_EXPECT_STOCK=1` and omit
`ROOMLAB_REJECT_DIRECT`. Include only the same adapter library and
`with-session` marker in the plugin directory. Both opens must attempt
connection and retain the peak at frame 1,256. Compare the full payload
digests for all four runs after excluding staging silence. Prefix and tail
windows use absolute reply numbers and shift when queue depth changes.

### Late reply check

Set `ROOMLAB_LATE_REPLY=1` on both the paced factory and the buffered
reference `worker` adapter to add trial 5. The adapter delays reading
the clock until the deadline after collecting the second worker reply
for input 298. Require `exchange failed=late-reply hops=595` and a
nonpositive `marginUs`. Reply 300 must pass the same prefix, fade and
stock tail checks as trials 2–4. A successful fade alone cannot identify
the failed exchange. The measured adapter reports its failure reason
at teardown to keep logging out of the queue exchange.

### Stock layout comparison

Use `ROOMLAB_PACED=1 ROOMLAB_LAYOUTS=1` for the factory. Compare the
`stock` adapter with the buffered unity-gain session adapter on separate
muted images. Each layout opens a fresh instance and sends its active
channel count before START. Require nonempty output, distinct fingerprints
for stereo, 5.1 and 7.1, identical repeated stereo and matching fingerprints
between builds. This tests queue routing and leaves 7.1.4 to the session
suite.

### Missing worker and buffering

For a missing-worker control, compare two fresh paced images. Build the
first adapter in `stock` mode. For the second, stage only the worker
adapter's `libroomlab.so` in a new directory without a worker or tuning
files. Require `alternate active=0` for each second-image trial. Compare
its `digest` with the first image's `trimmed` fingerprint of the same
synthetic stereo samples scaled by 0.1. Both should peak at frame 296.
These 64-bit regression fingerprints cover all output samples without
saving audio. The `openToStartUs` counter includes queue setup, level
selection and START, excluding factory creation and the first block.

For the buffering experiment, set `ROOMLAB_PIPELINE=1` on the worker
adapter and, if used, the paced factory. Keep `ROOMLAB_SMALL_BLOCKS`
off. The relay buffers one negotiated block, 960 frames for paced
trials or 4,096 for framework playback. It returns silence first and prepares each
return after acknowledging the previous output. The client drains with
one extra silent input and fingerprints the 750 real returns. Require
751 on-time replies, a front peak 960 frames later than the unbuffered
control and a matching output fingerprint for the same renderer.

Set `ROOMLAB_STOCK_STALL=1` on the adapter to insert a single 24 ms
delay before stock request 171. The direct session trial uses request
56 to place the delay inside the attachment interval. In a separate buffered build use
`ROOMLAB_STOCK_ERROR=1` to simulate a failed request instead. Expect
the next request (zero-based block 171) to fail promptly, then verify
close and destruction. A lost stock processor ends the test stream.
Neither option belongs in a phone build.

For track boundaries use the ordinary RoomLab factory with the measured
buffered adapter. Append `--ez boundary true` to the Playback launch.
Two separate AudioTracks each play a front-left marker after a second
of silence. The second adds a one-second silent tail. Use `--ei leadMs 40`
to move both markers 40 ms earlier or `--ei gapMs 2200` to separate plays.
Compare immediate release with `--ei holdMs 600` after stop. Adding
`--ez retain true` keeps the first stopped track until the second ends
without delaying its start. `--ez waitForHead true` instead waits for
the playback head before stop and can produce an underrun.

For 4,096-frame native playback check for a 5,792-frame return peak
after each isolated marker. Look for `priorPeak` before the next tone
or `peakOffset` at STOP. A peak after ordinary tones does not confirm
the marker reached the input. Verify the preceding silence and the
expected marker position. These counters observe the effect return only.

For a route switch, use the same muted image and start with the
virtual jack connected. Run the following after installing the test app
and defining `lab` and `jack` above.

```sh
lab shell am start -W -n local.audio.roomlab/.Playback --ez impulse true --ez reconnect true
sleep 4
jack disconnect
sleep 3
jack connect
sleep 9
jack disconnect
sleep 2
lab logcat -d -s RoomLab:I RoomLabFx:I RoomLabWorker:I
```

The input goes silent at six seconds except for a front-left marker at
eleven seconds. Require headphone → speaker → headphone routing (types
4, 2, 4), two separate effect opens and no underruns. On the second
effect, require positive `silentInput`, zero `unexpectedOutput`, and
`peakOffset=5792`. This checks both output channels throughout the
silent prefix. Check worker hops separately since delayed stock can
produce the same peak. To isolate polling overhead use `--ez finalOnly true`
and inspect audio policy at each switch instead of polling the track.

### Shared output test

Use `ROOMLAB_ROUTE_GUARD=1` with the measured stock-level adapter on
the muted framework image. Install both test apps and connect the
virtual headphones. The second app uses a translucent activity so the
first continues playing.

```sh
lab install -r "$OUT/app/Overlap.apk"
lab shell am start -W -n local.audio.roomlab/.Playback --ez impulse true
sleep 4
lab shell am start -W -n local.audio.overlap/local.audio.roomlab.Playback --ez shortTrack true
sleep 2
lab shell dumpsys media.audio_policy | grep -A8 '^ Spatializer:'
sleep 11
jack disconnect
sleep 2
lab logcat -d -s RoomLab:I RoomLabFx:I
```

Verify two active tracks share the output. A repeated multichannel
level command during rendering revokes the worker until STOP. Check
that the final worker hop count matches the count at revocation, the
fade completes and the stock comparison is nonempty with zero errors.
The lab uses the existing failure path, so expect `failed=1` after
`route revoked`. A level change can have other causes and may arrive
late. This test cannot authorize the initial player or isolate apps.

### Session admission test

Build the muted framework image with the independent `worker` adapter.
Set `ROOMLAB_MEASURE`, `ROOMLAB_STOCK_LEVEL`, `ROOMLAB_PIPELINE`,
`ROOMLAB_ROUTE_GUARD` and `ROOMLAB_SESSION` to `1`. Install both test
apps and stage the matching wired.jar as above.

```sh
jack connect
sleep 2
lab shell am start -W -n local.audio.roomlab/.Playback --ez impulse true
sleep 3
lab shell CLASSPATH=/data/local/tmp/wired.jar app_process /system/bin local.audio.atmos.SessionLab
sleep 7
jack disconnect
sleep 2
lab logcat -d -s RoomLab:I RoomLabFx:I
```

The emulator shell helper accepts one active 48 kHz 7.1.4 track owned
by RoomLab and holds Studio for 6.5 seconds. Check for positive
`gate matched`, a 96-frame fade after release and zero stock mismatches.
Repeat with Overlap alone or both players already active. Expect the
helper to decline, zero playback hops and unchanged delayed stock.
The worker still primes with silence. Start Overlap while Studio is
enabled to check revocation as in the shared output test.

The helper uses the companion's `DedicatedEffect` controller. Append
`--edits` to switch from 5 to 10 to 31 bands and back to flat on the same
session. The 10-band pass cuts the front-left 250 Hz band by 3 dB.
The 31-band pass cuts the front-right 250 Hz band by 6 dB and trims
front left by 6 dB. Compare the five-second marker below with and
without edits. Check the gain at `marker input` before spatialization.
Repeat with continuous tones to check session continuity and fallback.

Before replying, the single-output lab compares the 12-channel mix
with the selected insert's output. Two consecutive equal blocks admit
the worker. Contention, missing callbacks or any sample difference
after admission revoke processing until restart. The temporary block
is cleared on comparison, replacement or insert teardown. This checks
sample equality only. It cannot authenticate a player or distinguish
another silent track. Keep this experiment off production routes.

For a fault trial, rebuild the independent worker adapter with
`ROOMLAB_MISSING_LEVEL=1` alongside the flags above. This suppresses
the lab's response to repeated level notifications. Start the insert
two seconds into playback, then start Overlap two seconds later while
the helper runs in the background. Repeat with a single quiet impulse
by replacing `--ez shortTrack true` on Overlap with
`--ez isolated true --ei markerMs 1000 --ei divisor 100`. Check
`different`, the hop count at revocation and the final hop count.
The latter two must match even when subsequent blocks are identical.

### Session latency and recovery

For the native session trial, use the measured `native-dms` adapter with
the session flags above and leave `ROOMLAB_MISSING_LEVEL` unset. Keep
the virtual headphones connected during each play. Launch Playback with
`--ez isolated true --ei markerMs 5000` and start SessionLab two seconds
later. Repeat with `--ei markerMs 1000` before attachment and
`--ei markerMs 11000` after release. Let each track finish before
disconnecting the virtual headphones.

Check the same playback interval for a successful worker open, positive
hop count and `pulse valid=1` with a raw peak. A marker before admission,
during warmup or during the entry fade is invalid. Both delayed stock
and the active worker can produce the same `peakOffset`. Subtract
`stockPeak` from the valid return offset and divide by 48 for the added
effect latency in milliseconds at 48 kHz.

For a direct comparison, change only `ROOMLAB_PIPELINE` to `0` and
repeat. Direct session processing requires the emulator's 4,096-frame
period. At 960 frames the unity-gain direct session adapter returns the
original stock queues for 48 kHz float 7.1.4 to stereo. The worker stays
out of that stream. Close and open again to change the layout.

To check this fallback, build the paced factory with `ROOMLAB_PACED=1`,
`ROOMLAB_SESSION=0` and `ROOMLAB_PIPELINE=0`. Use that same factory
with the stock adapter and then the direct session adapter. Expect
`stock queues frames=960` only on the latter. Compare the three output
digests with stock and check for a peak at frame 296, zero late blocks
and successful cleanup.

At 4,096 frames the relay completes stock
processing and optional worker calls before returning the current
block. Check for a peak at 1,696 frames with a valid marker, then
repeat with `ROOMLAB_STOCK_STALL=1`. Compare the longest relay call
with the 85.33 ms period. This counter excludes the outer queue
transfer and client scheduling. The 80 ms stock timeout leaves little
margin if stock stalls. Keep the buffered trial for shorter periods.

By default both session modes require a single analog headphone description
accepted by the stock effect before START. Each start attempt consumes
the selection. Any device update during playback revokes the worker,
including a repeated wired description. The emulator can send that
description just before disconnecting. A speaker notification may
never reach the old spatializer.

The buffered relay keeps one block of aligned stock alongside the
prepared return. If an update or session mismatch arrives before the
reply, the relay replaces that block and fades from the last sample
delivered to the client. Already returned audio cannot be recalled.
If a 480-frame processing window crosses the reply boundary, the
limiter checks each part against its own stock samples.

For the direct reconnect trial, use the virtual jack sequence above.
Start SessionLab in the background two seconds into playback. After
reconnecting, first leave Studio detached, then repeat the trial with
a fresh attachment before the eleven-second marker. Check the worker
hop count and `pulse valid` on each new effect. The stock control and
active renderer can both peak at frame 1,696.

For worker loss or a second player joining, require a completed fade,
positive `postFade`, zero `mismatches`, zero level `excess` and zero
player underruns. The total `compared` includes the stock prefix before
admission. Run a fresh marker trial to verify reattachment.

### Stock level comparison

The default relay keeps its −20 dB trim. For a muted synthetic trial,
set `ROOMLAB_STOCK_LEVEL=1` and `ROOMLAB_MEASURE=1` on the `native-dms`
adapter build. The candidate uses unity gain for stock. Compare the
missing-worker paced client's `digest` directly with the stock control's
`digest` after staging compensation. Check for nonempty post-fade
comparisons with zero mismatches when the worker exits.

For an active renderer, `prepared level` compares each complete 480-frame
stereo window to delayed stock before the output queue. Buffered session
trials instead report `delivered level` at the reply callback after any
substitution. They exclude the startup silence and final uncollected
block. Require positive
`windows` and zero `excess` (peak above stock or energy above stock by
more than one part per million). The last queued return can be discarded
on stop. The counters exclude partial windows and do not measure the
speaker path, perceived loudness or device volume.

To isolate the reconnect marker without a route change, use the same
muted wired route and launch Playback with `--ez isolated true`. The
front-left pulse follows three seconds of silence and precedes two
more. Use `--ei markerMs 1000` to vary its position or `--ei divisor 10`
to reduce its amplitude tenfold. For valid pulses compare the stock,
raw worker and limited peaks. The energy ratios `rawToStock` and `kept`
use corresponding intervals within the first 4,096 frames after
alignment. They measure raw versus stock and limited versus raw.

The silence counters cover uninterrupted zero input starting one second
after the aligned marker. `lateSilence` and `lateMean` give the fractions
of all prepared stock energy attributable to that interval and its mean
respectively. They include the final partial window. A persistent DC
offset can dominate this measure when a track contains a single pulse.

The 96-frame transition uses a common gain for both ears. If stock is
silent it mutes immediately. Check this case and the peak and energy
limits on the host from the repository root.

```sh
clang++ -std=c++20 -fsanitize=address,undefined product/effect/spatial/framework/level_test.cpp -o "$OUT/level-test"
"$OUT/level-test"
```

### Process isolation in RoomLab

The fourth argument of `framework/build_adapter.sh` selects a build.
Always use a fresh output directory. Keep generated binaries, tuning XML
and images local. Only the disposable image uses the worker policy.

| Mode | Renderer | Test |
| --- | --- | --- |
| `worker` | Independent Music model | Healthy separate process |
| `worker-loss` | Independent Music model | Exit the process on live request 601 |
| `native` | Xiaomi HyperOS 3 | Supply the ODM spatializer XML as argument five |
| `native-dms` | Xiaomi with management service | Same XML, require Binder ping and check the callback |
| `native-open-stall` | Xiaomi | Same XML, delay open by two seconds |
| `native-verified` | Xiaomi with platform identity | Unmodified vendor check negative control |
| `native-compatible` | Xiaomi with platform identity | Runtime lab check patch for target-compatible rendering |
| `native-fallback` | Xiaomi with platform identity | Deprecated; independent Music model after a rejected vendor check |
| `worker-stop-stall` | Independent Music model | Delay stop by two seconds |

Android init starts the worker in its own SELinux domain. The effect
factory uses a private Binder interface to configure the worker and
exchange FMQ descriptors. The worker runs without the audio group.
The model and the native builds use the same lab attenuation. A missing
worker leaves the stock effect active. A lost worker stays offline for
the current playback. The next START looks up the new service.

The native variant loads the original vendor effect with the emulator's
device identity. Its build links the process-local identity shim from
[identity.c](../dap/identity.c) into `roomworker`, so the compatibility check passes in
this disposable image while device build properties remain unchanged. It still
rejects the queues if the vendor's compatibility diagnostic is absent or
negative. The earlier socketpair experiments used a different process
configuration. The native variant requires its own positive validation,
including the expected profile response.

The `native-verified` variant keeps the platform identity and leaves the vendor
check unmodified; it is the negative control. The `native-compatible` variant
also keeps the platform identity but patches the loaded vendor library in
memory after `dlopen`. It resolves `DlbGenClass2::propIsMatched` and replaces
its first two instructions with `mov w0,#1; ret`, so the check logs PASS and
`Dap2Process` keeps profile processing enabled. The library file and device
properties are unchanged. The disposable worker policy grants `execmem` for
this in-place patch, and the worker logs `compatibility patch=1`.

On matched HyperOS 3 and HyperOS 4 images, the compatible worker reached DMS,
selected the ODM tuning XML and passed the check with `compatibility=1` on
every open. Both paced A2DP session suites completed all five trials with
`timing=1`. 15-second AudioTrack plays reached 1,518–1,527 native hops with
zero underruns; on OS4 a worker kill at 699 hops produced the 96-frame blend
and the next play reattached with 1,527 hops. This is a lab-only compatibility
workaround, not an authorized vendor implementation or a phone route.

For the native compatibility control in the previous section, use
`native-verified` for the unmodified rejection check and `native-compatible`
for the patched path. The patched path expects DMS reachability,
`compatibility=1`, and nonzero worker hops instead of the stock-only
rejection result.

The `native-fallback` variant is deprecated; the compatibility-enabled native
path is now the active lab route. Historically it kept the unmodified vendor
check and platform identity; a failed check made the worker discard the vendor
effect and open `makeReference()` with the independent Music model. The adapter
used the model's 1,440-frame delay. On the matched OS3 image, RoomLab AudioTrack
logged the FAIL diagnostic, `fallback model compatibility=-1`, 1,527 and 1,518
model hops, and zero underruns over 720,000 frames. Killing the worker at 768
hops produced the 96-frame stock blend; init restarted it and the next play
reattached with 1,518 model hops. This was a compatible AudioTrack route
without the bypass, not a native Xiaomi renderer.

With the matched HyperOS 3 image and this shim, the native-dms worker reached
DMS, selected `/odm/etc/dolby/dax-default-spatializer.xml` and passed the check.
Two healthy 15-second AudioTrack plays submitted 720,000 frames with zero
reported underruns and 1,518 and 1,527 native hops. Killing the worker during
play after 691 hops blended the 96-frame fade into the stock fallback and still
completed 720,000 frames with zero reported underruns. Init restarted the
worker and the next play reattached with 1,518 native hops. These results cover
synthetic framework playback, not Apple Music or acoustic output.

After running the framework benchmark, check the process and the logs.

```sh
lab shell getenforce
lab shell ps -AZ | grep -E 'roomworker|dapfactory|audioserver$'
lab logcat -d -s RoomLab:I RoomLabFx:I RoomLabWorker:I DlbGenClass2:I
```

Require a worker exit at request 601, a fresh registration from a new PID,
and the same post-fade checks as the in-process loss test. Repeat playback
to check the new worker attaches. The audio factory must survive. A
playback run with zero underruns alone cannot establish renderer activation.

The image builder compares staged libraries byte for byte with the supplied
vendor tree. Use a matching factory stage and ODM XML. In the DMS variant
the lab worker keeps its queues empty during the rejected-device diagnostic.
Check for DMS reachability, actual ODM file selection, callback completion
and the vendor compatibility result separately. A successful open or DMS
callback alone cannot establish processing.

Build the registered worker and adapter together. The adapter passes the
local stock effect's Binder handle to `openOwned`. A death notification
retires the old queues if the audio HAL exits. A replacement open retries
failed cleanup before requesting fresh queues. The private socket test
continues to use `open`. Mismatched registered builds stay on stock.

For the reference `worker` build only, set `ROOMLAB_RETIRE_TEST=1` with
the buffered session test. The first STOP simulates losing the owner and
skips the first close. Require `simulated close failure`, then
`retry closed=1`, an active trial with 1,500 hops and successful teardown.
This exercises cleanup without terminating the audio HAL. It does not
verify delivery of a Binder death notification.

### Binder owner lifetime

Run the zero-permission OwnerLab fixture on a disposable arm64 emulator
separately from timing trials. Each build uses a fresh signing key.

```sh
bash product/effect/spatial/framework/owner_test/build.sh "$COMMON" "$OUT"
adb -s "$EMULATOR_SERIAL" install "$OUT/OwnerLab.apk"
adb -s "$EMULATOR_SERIAL" shell am start -W -n local.audio.ownerlab/.Trial
adb -s "$EMULATOR_SERIAL" logcat -d -s OwnerLab:I
adb -s "$EMULATOR_SERIAL" uninstall local.audio.ownerlab
```

Wait for `passed` before uninstalling. The fixture unbinds three isolated
services. It defers the second death callback until a replacement owns
the slot. Require `stale=1 active=true` before the final
`callbacks=2 stale=1 active=false`. This exercises the same StreamOwner
as the worker. The test app has no audio queues and cannot establish
that the effect closes successfully after audio HAL death.

### Worker control timing

One background control thread owns remote setup and teardown. START waits
up to 75 ms for that thread, in addition to stock initialization. A late
result is discarded. The next track stays on the trimmed stock path while
the previous worker is busy. A permanently stalled control call leaves
alternate rendering unavailable for the factory lifetime. Never deploy
these test services, fault modes or policy changes on a phone.
