# Studio boot installation

This optional KernelSU module is specific to CPH2841_17.0.1.200(EX01).
The base package installs the Studio 0.21 EQ effect. The combined package
adds the tested system spatializer and its recovery monitor. Both use the
same module ID and work alongside the separate Atmos decoder module. Use
the [Studio 0.31.0 companion](../../../companion/README.md) for profile controls.

## Build

Run the following command from the repository root with the verified local
Studio kit. The builder refuses to overwrite an existing ZIP.

```sh
python3 -B product/effect/studio_module/build_zip.py \
  build/AtmosEQ-0.21-CPH2841/libatmoseqlab.so build/Studio-EQ.zip
```

For the combined lab package append `--spatial "$SRC"` and choose a fresh
output filename. The builder accepts only the eight files from the exact
[phone trial](../spatial/README.md#system-spatializer-trial), checks the
manifest digest and omits all unrelated files. The existing local library
contains the experimental compatibility change. The module makes no new
vendor changes. Keep the generated ZIP local. Never commit or distribute it.

### Optional Xiaomi speaker profiles

Append `--speaker-dap /path/to/odm/etc/dolby/dax-default.xml` alongside
`--spatial` to transfer the four speaker endpoints from the matched Xiaomi
ODM pair. The builder verifies the original kit and both XML digests, then
updates the manifest and the two package-specific installation checks.
The original spatializer file is still required as the input to each build.
Omit the flag to rebuild the previous package.

The transfer preserves the spatializer’s shared settings, headphone
profiles and speaker calibration. Only Movie keeps virtualization on.
On this OPPO the other three profiles omit isolated LFE in a 7.1.4 test.
Use `--lfe /path/to/libstudiolfe.so` to support **Include LFE** while
keeping Xiaomi’s speaker settings by default. Build this optional AIDL adapter with
the same effect headers, FMQ dependencies and cross lab as the Studio kit.

```sh
bash product/effect/spatial/build_lfe.sh "$EQ" "$COMMON" build/libstudiolfe.so \
  "$SRC/libswspatializeraidl.so"
```

The fourth argument must be the pinned spatializer from the same verified kit.
The adapter links to it so that initialization and shutdown associate each
renderer with its own visualization state. The adapter reads gains on demand
from the control thread. It does not replace the renderer's processing function.

The adapter also contains the [Studio Bluetooth renderer](../../../companion/README.md#bluetooth-headphones).
The builder and the companion's SpatialProfile check the same adapter SHA-256.
The builder accepts only explicitly pinned adapter builds. Its extra mix starts off.
With **Include LFE** enabled, for a single built-in speaker
route at 48 kHz and 7.1.4 float, it adds half the LFE signal to each front
input in Dynamic, Music and Voice, limited by available headroom. Movie
already includes LFE. The alternative `--keep-virtualizer` changes the XML
and is incompatible with `--lfe`. See the [speaker comparison](../../../evidence/oppo-live/speaker/README.md).

## Installation and status

**Update Studio before activating a new adapter.** Install Studio 0.31.0
or a compatible newer APK before activating bt10. Studio 0.31.0 also recognizes
bt7 through bt9 for channel meters and routing. Live EQ requires bt10. Older APKs that do not recognize the adapter digest disable live
meters and explicit headphone routing hints.

Install one ZIP in KernelSU. The installer stages the module and verifies
firmware, SELinux and payload hashes. It does not restart audio during
installation. Follow KernelSU's activation workflow. With temporary root,
a cold boot can leave KernelSU inactive until temporary root is restored
and the existing KernelSU soft reboot procedure is completed.

The module makes one attempt at boot completion. Audio must be idle and
fully initialized. Each newly registered layer restarts audio services.
Use **Action** when idle to retry. Verified active layers are reused.
The module writes its last result to `/data/adb/modules/atmos_studio_eq/status`.

| Status | Meaning |
| --- | --- |
| `staged` | Installed and awaiting activation |
| `ready`, `already-active` | EQ-only package verified Studio and DynamicsProcessing |
| `spatial-active` | The combined package verified the spatializer and started monitoring |
| `spatial-inactive` | Monitoring ended after rollback or removal of the trial |
| `studio-only-retry-required` | Studio is available. The optional effect needs a manual retry |
| `audio-busy`, `studio-unavailable` | Check idle state, firmware, existing overlays and the Action output |
| `check-recovery`, `reboot-required` | Inspect recovery status before retrying. Reboot when safe if audio is unhealthy |

The monitor checks a healthy route every minute and repeats failed checks
five seconds apart. It waits for confirmed idle audio before rollback.
Recovery leaves Studio in place. A failure marker prevents automatic
spatializer retry at the next boot. **Action** explicitly retries it.
See [recovery limits](../spatial/README.md#recovery-and-reboot). Status
is a snapshot. It cannot certify audible output.

## Disable or remove

Turn off Studio, disable the module in KernelSU and fully reboot when safe
to clear its temporary mounts. Then remove it from KernelSU if desired.
Disable it before changing firmware. No firmware partition is written.

## Checks

```sh
python3 -B -m unittest product.effect.studio_module.test_studio
bash product/effect/spatial/oppo_spatializer_trial_test.sh
```
