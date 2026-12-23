# Standalone Studio lab modules

These KernelSU lab packages install the Studio 0.26 EQ effect. The spatializer package adds the system spatializer and recovery monitor. Both use the `atmos_studio_eq` module ID, which is also used by the [combined Dolby Atmos module](../../../module/README.md). Earlier lab packages were tested on CPH2841_17.0.1.200(EX01). Use the [matching Studio companion](../../../companion/README.md) for profile controls.

## Build

For the standard decoder and Studio bt14 package, use the [offline builder](../../../module/README.md). The steps below build a standalone Studio lab ZIP from local artifacts.

Run these commands from the repository root with the verified local Studio kit
and Android NDK 30.0.14904198. The standalone builder looks for the arm64
`compat` checker beside `libatmoseqlab.so`, including builds with `--lfe`.
It verifies both files and refuses to overwrite an existing ZIP.

```sh
bash module/build_compat.sh
cp build/compat/compat build/AtmosEQ-0.26-CPH2841/compat
python3 -B product/effect/studio_module/build_zip.py \
  build/AtmosEQ-0.26-CPH2841/libatmoseqlab.so build/Studio-EQ.zip
```

For the spatializer lab package append `--spatial "$SRC"` and choose a fresh
output filename. The builder accepts only the eight files from the exact
[phone trial](../spatial/README.md#system-spatializer-trial), checks the
manifest digest and omits all unrelated files. The existing local library
contains the experimental compatibility change. The module makes no new
vendor changes. Keep the generated ZIP local. Never commit or distribute it.

### Optional Xiaomi speaker profiles

Append `--speaker-dap /path/to/odm/etc/dolby/dax-default.xml` alongside
`--spatial` to generate the eight processing combinations from the matched Xiaomi
ODM pair. The builder verifies the original kit and both XML digests, then
updates the manifest and the two package-specific installation checks.
The original spatializer file is still required as the input to each build.
Omit the flag to rebuild the previous package.

The generator combines Surround boost, Volume leveler and Intelligent EQ.
Headphone profiles start from the Music endpoint with the fixed optimizer
curve disabled. Speaker profiles use the Movie endpoint with Surround boost
and Music otherwise. Use `--lfe /path/to/libstudiolfe.so` to support
**Include LFE** and the headphone stereo selector. Build the tx target first to supply `$EQ/libtdas.a`. Build this optional AIDL adapter with
the same effect headers, FMQ dependencies and cross lab as the Studio kit.

```sh
bash product/effect/spatial/build_lfe.sh "$EQ" "$COMMON" build/libstudiolfe.so \
  "$SRC/libswspatializeraidl.so"
```

The fourth argument must be the pinned spatializer from the same verified kit.
The adapter links to it so that initialization and shutdown associate each
renderer with its own visualization state. The adapter reads gains on demand
from the control thread. It does not replace the renderer's processing function.

The bt14 adapter declares its interface version and supported controls in a
Studio ELF note. The companion reads this note from the mounted library and
uses SHA-256 to recognize older adapters without a note. The ZIP builder
still verifies the adapter digest before packaging it.

For bt11 through bt14 the
[headphone selector](../../../companion/README.md#headphones-bluetooth-usb-c-and-wired)
uses a separate two-channel effect. The playback helper sends a short-lived
layout hint of `0x100..0x107` for stereo upmix or `0x108` for Mobile IEQ.
The latter selects profile 4 and disables the decoder and virtualizer after
START. These are adapter hints. Xiaomi accepts only profile IDs 0 through 7.
The control thread checks the active hint via `0x53545550` before reporting
an active stereo effect. On bt13 and bt14, `0` means the renderer is still starting
and `-1` means none is available. A plain stereo hint of 2 or a native Atmos hint
of 12 releases the second instance.

On bt12 through bt14, the helper disables the session Mobile processor and sends
`0x110 | (surround << 2) | bass` for Mobile with IEQ. The adapter runs
profile 4 with decoding and virtualization off, then applies TxDolby to
the stereo result. Slider changes reuse the same IEQ instance. If that
instance fails, the adapter still runs Mobile on the direct front pair.
The adapter sees the shared stereo output, so concurrent sounds may also
receive Mobile while this route is active. Upmix and native Atmos never
select the downstream Mobile processor.

For the offline test, compile [upmix_probe.cpp](../spatial/upmix_probe.cpp)
with the compiler and link arguments for the [DAP probe](../dap/run.sh).
Run it from a private, audio-disabled Android 17 ARM64 emulator directory
containing the spatializer ZIP's spatial files and the lab's AIDL and libxml2
dependencies with `LD_LIBRARY_PATH` set to that directory. It opens the
adapter locally and never registers an effect. At 48 kHz with 480-frame
blocks, the left-only fixture gave a right peak of 0.00491 on upmix with
IEQ and 1.56e-10 on Mobile IEQ. Direct stereo matched the original samples
after returning from both renderers. This checks the spatializer stage,
without the upstream TxDolby insert or a physical output.

## Installation and status

**Update Studio before activating bt14.** Studio 1.5.0 reads the adapter’s
ELF note. Studio 1.4.0 recognizes bt13 by digest and
cannot enable explicit headphone routing hints on bt14. The updated app
also recognizes bt10 for native Atmos Live EQ and bt7 through bt9 for
channel meters.

Before replacing a standalone lab package, turn off Studio and stop playback, calls and recording. Roll back the active spatializer, then the EQ, with the corresponding installed scripts from the KernelSU master mount namespace. Wait for `stock-restored` after each layer and wait for the old monitor to exit before replacing the files. Skip the spatializer rollback for an EQ-only package.

```sh
adb shell 'su -mm -c "sh /data/adb/modules/atmos_studio_eq/spatial.sh rollback"'
adb shell 'su -mm -c "sh /data/adb/modules/atmos_studio_eq/trial.sh rollback"'
```

Install one Studio lab ZIP in KernelSU. The installer requires CPH2841 or PMA110 with
ColorOS 17 and enforcing SELinux. It verifies the checker and payload hashes
and stages the module without restarting audio. On a temporary-root phone,
wait until the old monitor exits, update the files in
`/data/adb/modules/atmos_studio_eq` in place and run **Action**. A cold boot can leave KernelSU inactive.

Before mounting, the module checks the running audio HAL, its mount namespace,
the effect libraries’ required symbols and the active registrations in the
v2 effects XML. Missing or ambiguous entries, conflicting filenames and
unsupported XML layouts stop activation. Unrelated firmware changes can pass.
Each layer snapshots the phone’s current files, checks its staged copy and
verifies the restored files during rollback. Passing these checks does not
establish playback quality on an untested firmware build.

Each boot makes one attempt at boot completion. Audio must be idle and
fully initialized. Each newly registered layer restarts audio services.
Use **Action** when idle to retry. Verified active layers are reused.
The module writes its last result to `/data/adb/modules/atmos_studio_eq/status`.

| Status | Meaning |
| --- | --- |
| `staged` | Installed and awaiting activation |
| `check-failed` | Check the platform, installed files and Action output for a compatibility failure |
| `ready`, `already-active` | EQ-only package verified Studio and DynamicsProcessing |
| `spatial-active` | The module verified the spatializer and started monitoring |
| `spatial-inactive` | Monitoring ended after rollback or removal of the trial |
| `studio-only-retry-required` | Studio is available. The optional effect needs a manual retry |
| `stale-overlay` | The mounted spatializer came from other module files. Roll it back, then use Action |
| `audio-busy`, `stock-restored`, `studio-unavailable` | Studio did not start. Check idle state, firmware, existing overlays and the Action output |
| `check-recovery`, `reboot-required` | Inspect recovery status before retrying. Reboot when safe if audio is unhealthy |

The monitor checks a healthy route every minute and repeats failed checks
five seconds apart. It reads the full AudioFlinger dump after an audio
service restarts and on every tenth healthy check. It waits for confirmed
idle audio before rollback. While audio stays busy the wait doubles up to
one minute. An old monitor writes nothing into a replaced module directory. Monitors
from the bt12 release and earlier lack that check. After rollback, wait until no
`atmos_studio_eq/monitor.sh` process remains (up to a minute) before
replacing files.

Recovery leaves Studio in place. A failure marker prevents automatic
spatializer retry at the next boot. **Action** explicitly retries it. The
marker is set before each attempt. A refusal before the first mount, such as
busy audio, clears it again unless an earlier failure had already set it.

After replacing module files without a full reboot, the old overlay can stay
mounted. A spatializer with a different payload or no saved overlay snapshot
reports `stale-overlay`. Activation leaves the existing layer in place. Stop playback, calls and
recording, run the matching command and use **Action** again.

```sh
adb shell 'su -mm -c "sh /data/adb/modules/atmos_studio_eq/spatial.sh rollback"'
```

See [recovery limits](../spatial/README.md#recovery-and-reboot). Status
is a snapshot. It cannot certify audible output.

## Disable or remove

Turn off Studio, disable the module in KernelSU and fully reboot when safe
to clear its temporary mounts. Then remove it from KernelSU if desired.
Disable it before changing firmware. No firmware partition is written.

## Checks

```sh
python3 -B -m unittest discover -s product/effect/studio_module
bash product/effect/spatial/oppo_spatializer_trial_test.sh
```

The hook tests run the installed scripts in a temporary directory with stub
device commands. Set `HOOK_SHELL=mksh` to repeat them with the shell Android
uses.
