# Xiaomi DAP profile experiment

The offline adapter loads the original NEZHA Dolby software spatializer, routes its tuning XML through a local libxml2 catalog and sends the Xiaomi profile parameter through the AIDL V3 spatializer vendor extension. It runs in an ordinary ADB shell process. No effect registration, system mount, phone speaker output or app change is required.

## Device comparison

The same HyperOS 3 spatializer passed the Dolby check on the Xiaomi 17 Ultra and failed it on the Oppo Find X9 Ultra. Both unprivileged probes reported that the native service connection failed. Music and Voice still changed the Xiaomi output. This establishes that a live DMS connection is unnecessary for the offline comparison. The isolated factory tests below show that it is also insufficient to make this build work on a different device.

| Six seconds of stereo output | Dynamic | Movie | Music | Voice |
| --- | --- | --- | --- | --- |
| Xiaomi, stereo input | `85db23bae59e` | `85db23bae59e` | `e52c9c547742` | `60d009e1f5f9` |
| Xiaomi, 7.1.4 input | `314f58329af3` | `314f58329af3` | `acd8181f72d5` | `b5d26f8f650c` |
| Oppo, stereo input | `58dbdcd2b2d5` | `58dbdcd2b2d5` | `58dbdcd2b2d5` | `58dbdcd2b2d5` |
| Oppo, 7.1.4 input | `05d7e2e0c2ca` | `05d7e2e0c2ca` | `05d7e2e0c2ca` | `05d7e2e0c2ca` |
| Oppo, stereo, shim and ODM tuning | `85db23bae59e` | `85db23bae59e` | `e52c9c547742` | `60d009e1f5f9` |
| Oppo, 7.1.4, shim and ODM tuning | `314f58329af3` | `314f58329af3` | `acd8181f72d5` | `b5d26f8f650c` |

Values are SHA-256 prefixes. Each phone ran all eight cases while idle. The donor library SHA-256 was `3e548b860be17116f7e7ee803e3e975c37435070d40f29fea079fd27d4103421`. The Xiaomi ran API 36 and the Oppo ran API 37. Both reported four identity comparisons per run. In the original runs, before ODM staging, the Xiaomi logged zero parameter errors and the Oppo logged three per run (the vendor fallback tuning explained below). The unshimmed comparison does not isolate every platform difference or establish the behavior of Dynamic on other content.

## Software identity check

`SpatializerEffectContext::init()` constructs `dolby::DlbGenClass2` and calls its `check()` method. `check()` calls `propIsMatched()` four times and passes when at least one property matches. `propIsMatched()` decrypts each property name and expected value with a five-byte XOR key and compares the result with the Android property. The decrypted pairs are:

| Property | Expected value |
| --- | --- |
| `ro.product.model` | `Xiaomi for arm64` |
| `ro.product.brand` | `Xiaomi` |
| `ro.product.manufacturer` | `Xiaomi` |
| `ro.product.device` | `mivendor` |

The stock Xiaomi 17 Ultra matches brand and manufacturer. The Oppo matches none. The boolean result is passed to `dolby::Dap2Process`; when it is false, `Dap2Process::init()` disables complex equalizer, surround decoder, dialogue enhancer, volume modeler, volume leveler, IEQ, regulator, GEQ, bass enhancer, virtual bass, audio optimizer, process optimizer and bass extraction. That is why the failed check produced output identical across profiles.

For process-local verification, `identity.c` implements `property_get` and reports `Xiaomi` for `ro.product.brand` and `ro.product.manufacturer`. `run.sh` builds it when `DAP_IDENTITY_SHIM=1` and loads it with `LD_PRELOAD`; the private vendor AIDL service and the native RoomLab framework worker link the same source into their executables. It changes no device property, library file or system setting. Apple Music does not yet route through that service.

## Tuning file

`SpatializerParamArray::getXmlPath()` builds `/odm/etc/dolby/dax-default-spatializer.xml` and keeps it when the path exists; otherwise it uses `/vendor/etc/dolby/dax-default-spatializer.xml`. On the Xiaomi 17 Ultra the ODM file exists and is the tuning the stock software spatializer loads. On the Oppo the ODM path is absent, so the lab's libxml2 catalog previously mapped only the vendor fallback.

The two files are different. The OS3.0.312.0 ODM file is format 3.9.1, 124,197 bytes, with seven profiles and a `headphone_spatializer` tuning. The vendor fallback is format 3.7.0, 43,059 bytes, and lacks the high-pass filter and separated virtual-bass blend entries. Its zero-length `hfcf`, `vbcg` and `hfon` endpoint values caused the three rejected parameters reported by the Oppo and the emulator. The ODM file defines those values and matches the library's `DAP MOBILE v2.7` bundle. The ODM `dax-default.xml` also differs from the vendor copy; the software spatializer path measured here only reads the spatializer XML.

`stage.py` now stages `odm/etc/dolby/dax-default-spatializer.xml` from the directory beside the vendor tree when the ODM partition was extracted, and prints a warning before using the vendor fallback otherwise. On a non-Xiaomi device the catalog maps the vendor path to that staged copy, so the library parses the ODM tuning while the debug path still reports `/vendor/etc/dolby/dax-default-spatializer.xml`.

## Exact reproduction on the Oppo

Extract the matching vendor and ODM partitions as siblings, for example `$FIRMWARE/vendor` and `$FIRMWARE/odm`, then use a new directory for the Oppo capture:

```sh
mkdir build/oppo-capture
cp "$CAPTURE"/stereo.in "$CAPTURE"/multichannel.in build/oppo-capture/
DAP_IDENTITY_SHIM=1 bash product/effect/dap/run.sh \
    "$FIRMWARE/vendor" "$EQ" "$COMMON" --oppo build/oppo-capture
for f in "$CAPTURE"/*.raw; do cmp "$f" "build/oppo-capture/$(basename "$f")"; done
```

On the Oppo Find X9 Ultra, all 24 captures from `cal1`, `cal2` and `cal3` (three input sets, two layouts and four profiles) matched the Xiaomi 17 Ultra files byte for byte. Waveform correlation was `1.000000` and RMSE was zero for every case. The six-second fixture run with the same shim and ODM tuning matched all six Xiaomi hashes above, with zero rejected parameters. The Xiaomi files, Xiaomi libraries and ODM XML remain local and are not redistributable.

## Run

Use a trusted local vendor extraction with its matching ODM directory, Android 17 arm64 (Android 16 for the Xiaomi control), ADB, Python 3, and the [effect build environment](../README.md#source-build). Place the matching platform libc++ and Binder NDK stubs in `$EQ/sys`. The runner builds a private test directory, transfers the probe and dependencies, and removes the directory on exit. The local vendor files are excluded from Git.

```sh
bash product/effect/dap/run.sh "$VENDOR" "$EQ" "$COMMON" "$EMULATOR_SERIAL"
bash product/effect/dap/run.sh "$VENDOR" "$EQ" "$COMMON" --oppo
bash product/effect/dap/run.sh "$VENDOR" "$EQ" "$COMMON" --xiaomi
DAP_IDENTITY_SHIM=1 bash product/effect/dap/run.sh "$VENDOR" "$EQ" "$COMMON" --oppo
```

Phone runs select one matching ADB transport and check for normal audio mode and idle players before staging. Use the same trusted HyperOS 3 vendor input for both phones. Each test first requests a different profile, then requests Dynamic (0), Movie (1), Music (2) or Voice (3). The diagnostic output distinguishes the accepted command, Dolby's profile cache messages and the measured output. A successful run means the test completed. Shipping a mode requires a verified audio change.

## Initial Oppo and emulator comparison

The HyperOS 3 and 4 libraries were each tested on the Android 17 emulator and the Oppo. All 32 runs confirmed the target cache selection. Every run reported a failed Dolby security check and failed Dolby Native Service connection. The later phone and factory comparisons separate these observations.

The synthetic mix alternates quiet and loud passages with correlated center content and channel-specific tones and noise. The probe supplies 48 kHz float PCM to a simulated headphone endpoint, discards one second and compares six seconds of stereo output. Output was byte-identical across profiles, builds and devices for each input layout.

| Input | SHA-256 of 2,304,000 output bytes |
| --- | --- |
| Stereo | `58dbdcd2b2d5a8f1808f5099ecbc7962491d94f0e9bba8327610fadfdbf6408e` |
| 7.1.4 | `05d7e2e0c2ca34feb85984e6f5a90269492c0b5be7be6977daa5651630e505e4` |

The PCM comparison covers the software spatializer only. Xiaomi's hardware DAP controller requires a separate DSP path. No Xiaomi speaker tuning was applied to the Oppo. Apple Music playback continues to use the existing decoder and Studio effect.

## Native service comparison

The [isolated service build](dms/) adds Xiaomi's unmodified DMS executable, AIDL manifest, tuning files and missing dependencies to a disposable Android 17 arm64 emulator. The service and offline client have separate SELinux domains. Android init launches each test in a fresh process after boot. No effect is added to the mixer.

Use the pinned API 37 revision 6 SDK image and avbtool from [sign_lab.py](../../isolated/sign_lab.py), e2fsprogs 1.47.3 on PATH and the effect build inputs above. For HyperOS 3, include the matching ODM mediaeventgatherservice V1 NDK library in the private vendor/lib64 staging directory. Use a new output path outside version control and a free emulator port.

```sh
bash product/effect/dap/dms/build.sh "$AVBTOOL" "$SDK_IMAGE" "$VENDOR" "$EQ" "$COMMON" "$OUT"
ANDROID_AVD_HOME="$OUT/avd" emulator -avd DmsLab -port "$PORT" -no-audio -no-window -no-snapshot
# In another shell after eight software tests and one controller test finish
adb -s "emulator-$PORT" root
adb -s "emulator-$PORT" wait-for-device
bash product/effect/dap/dms/check.sh "emulator-$PORT"
```

On fresh images for HyperOS 3 and 4, all 16 runs passed Binder discovery, ping, parameter callback and profile selection checks with SELinux enforcing. The service created its database and logged eight spatializer registrations per image. Every run still reported a failed Dolby security check and matched the corresponding hash above. DMS connectivity alone was insufficient. See the factory comparison for the diagnostic sequence.

The check script validates connectivity and measurement completion. It prints the security result and hashes for comparison. A zero exit status does not establish that profile processing works.

### AIDL V3 factory comparison

Prefix the image build command with `DAP_FACTORY=1` and use a new output directory. This variant runs eight direct probes and eight remote factory probes. It uses the donor reference AIDL audio core, QTI effect factory, a single-effect XML and matching audio, XML and Bluetooth libraries inside the disposable image. Goldfish otherwise pairs HIDL audio with AIDL effects and fails to initialize AudioFlinger. The lab omits USB and lacks working Bluetooth audio. It does not exercise a physical output or Apple Music.

Both HyperOS donors booted with SELinux enforcing. The remote client checked the implementation UUID, created the effect through Binder, transferred synthetic audio through synchronized queues and destroyed the effect. For each donor, all eight remote outputs matched the direct outputs byte for byte. The factory process logged four comparisons against Xiaomi-specific identity values immediately before each failed check during open. The eight-case rerun for each build reproduced that sequence. The check script prints retained totals, which can be incomplete or cumulative if the Android log buffer rolls over or tests repeat.

The donor's device check was the strongest identified blocker. Successful registration, a callback and the normal factory path did not resolve it. A compatible software effect authorized for the target device remains a prerequisite for a factory route. The offline probe now satisfies the check with the process-local shim described above; the factory image, its properties and its SELinux policy were not changed.

### Initialization diagnostics

The probe records warnings from its own process and marks the boundaries of `IEffect.open`. On both donor builds, all eight cases per build logged `DlbGenClass2` failure during open, after the independent Binder ping and before headphone selection, the DMS update callback and explicit profile commands. Open still succeeded. Each case later logged invalid arguments (-22) for `hfcf`, `vbcg` and `hfon`. These three zero-length endpoint parameters came from the vendor fallback XML, not from the security result; the ODM tuning defines them and the shimmed Oppo run logged none.

On a fresh data partition both DMS builds reported a failed database signature query and missing OEM tuning XML while loading the default tuning. Rebooting the HyperOS 4 lab with its populated database removed both messages. The eight security failures, rejected parameters and output hashes persisted. No additional denial involving the lab domains appeared in the captured kernel logs beyond init's `noatsecure` transition messages.

The client opens the software effect directly. This leaves the production audio HAL environment untested. For comparison, collect the same initialization sequence on a stock NEZHA with working Dolby playback, including whether the parameter errors also occur there.

### Stock Xiaomi 17 Ultra comparison

Read-only USB observations on OS3.0.309.0.WPACNXM (API 36), internal speaker route, SELinux enforcing. DMS was registered. The two `/vendor/etc/dolby` XML files matched the HyperOS 3 and 4 lab vendor inputs by SHA-256. ODM extraction later showed a different `/odm/etc/dolby/dax-default-spatializer.xml` (format 3.9.1, used by the software spatializer) and `dax-default.xml`; the ODM spatializer file reproduced the phone captures exactly. Shell access did not permit hashing the service or effect binaries.

| Path | Observed state | Profile namespace in XML |
| --- | --- | --- |
| Dolby `DAP_offload` (`libhwdapaidl.so`) | Enabled, unsuspended, tunneled on the session 0 mixer | 0 Dynamic, 1 Movie, 2 Music, 3 Custom, 4–7 Mobility, 8 Voice |
| Xiaomi `miSpatializer` | Present on spatializer output, disabled | Separate Xiaomi implementation |
| Dolby software spatializer (`libswspatializeraidl.so`) | Configured, no active instance observed | 0 Dynamic, 1 Movie, 2 Music, 3 Voice |

Android reported speaker profile 5 and spatializer profile 0 with no assigned spatializer device. The main XML calls 5 `Mobility_on_the_go`. No UI selection was inferred. The retained logs contained no matching security result. This speaker snapshot cannot establish whether the stock software spatializer passes the check. Identify implementations by UUID and name, since Xiaomi's spatializer type UUID also appears as the Dolby software implementation UUID.

### Hardware DAP controller and DSP mapping

The ninth emulator job opens the original session 0 hardware effect with a simulated stereo speaker. Without Qualcomm's dynamically loaded `libqtigefar.so`, the initial HyperOS 4 process aborted during open. The builder now includes GEF, its linked dependencies and the donor card and logging XML. The probe checks GEF first and waits up to two seconds for the asynchronous DMS callback before shutdown.

Both HyperOS 3 and 4 completed query, open, speaker selection, start, DMS callback, stop and close under enforcing SELinux. The controller emitted no security result. The emulator lacks the physical DSP and Qualcomm PAL service. The HyperOS 4 run logged QMI transport and audio power configuration warnings. Controller success establishes no audio processing or authorization result.

Both phones report SM8850, the canoe platform, GEF and the Qualcomm PAL service. Xiaomi's `/vendor/etc/kvh2xml.xml` identifies `DAP_MODULE_TAG` as `0x0c000033`. The local inspector follows each TMLU reference into a validated TMDE record. It reports matches for either that tag or the associated Xiaomi module ID.

```sh
python3 -B product/effect/dap/dms/test_acdb.py
python3 product/effect/dap/dms/acdb.py "$PRIVATE_CAL"/*.acdb
```

| Factory calibration | Mappings for the tag or module |
| --- | --- |
| Xiaomi ODM Mi | 6 of 1,127, all mapping to `0x100108db` |
| Oppo ODM default, ORANGE, VDF | 0 of 1,064 each |
| Oppo ODM FTM | 0 of 968 |
| Oppo vendor canoe MTP, QRD | 0 of 960 and 0 of 932 |

The tested Oppo calibrations provide no matching destination for the Xiaomi controller. A compatible DSP module and a verified route to it on the Oppo are prerequisites for an offload trial. This static check cannot establish which graph firmware loads at runtime or exclude other implementations. The Xiaomi speaker calibration was never applied to the Oppo. Keep device-specific calibration and speaker protection intact.

### Temporary root and Magic Mount RS

**No-go for a direct port on the tested Oppo build.** A late file overlay cannot supply a missing DSP implementation to the running firmware. Matching graph numbers also fail to resolve Xiaomi's route references. No device calibration, firmware or service was changed.

#### DSP inventory

The two offline Xiaomi ROMs contain the same three indicators in a single ADSP firmware segment apiece. The module ID is checked as a little-endian 32-bit value. The remaining columns count ASCII strings.

| Inventory | Files | 0x100108db | dap_cpdp | PARAM_ID_DOLBY_MODULE_WRAP_ENABLE |
| --- | ---: | ---: | ---: | ---: |
| NEZHA OS3.0.312.0 ADSP segments (match in adsp.b38) | 48 | 1 | 414 | 1 |
| NEZHA OS4.0.6.0 ADSP segments (match in adsp.b39) | 49 | 1 | 414 | 1 |
| NEZHA OS3 / OS4 standalone ADSP files | 83 / 91 | 0 | 0 | 0 |
| Oppo mounted ADSP segments | 52 | 0 | 0 | 0 |
| Oppo standalone ADSP files | 83 | 0 | 0 | 0 |

The Xiaomi evidence points to firmware-integrated DAP. The connected Xiaomi ran OS3.0.309.0, so the ROM comparison is not a binary measurement of that phone. Oppo files were scanned in memory from `/vendor/firmware_mnt/image/adsp.b*` and `/vendor/dsp/adsp/`. The one generic Dolby label in the standalone files belonged to the AAC decoder. A negative scan cannot exclude differently encoded or named implementations.

#### Active route and timing

On the Oppo, remoteproc reported ADSP running with `adsp.mdt`. The Qualcomm audio HAL held the same device and inode as `/odm/etc/acdbdata/acdb_cal.acdb` in its process root. Its open calibration delta was empty. The HAL shared init's mount namespace and saw seven existing decoder mounts. The early audio DSP RPC daemon occupied another namespace and saw none of those mounts. An ODM overlay was not tested on the phone.

A disposable enforcing Android emulator opened a synthetic file before bind-mounting a second file over it. The original descriptor read the original content, a new open read the replacement, and unmount restored the path. A reload would require the HAL to reopen its input. The [previous soft reboot test](../../isolated/DEFAULT9.md) provides no evidence of an ADSP firmware reload.

#### Offline route check

Use private copies of the ACDB files and directories containing only the corresponding extracted ADSP segments or standalone files. The tool never writes calibration data.

```sh
python3 -B product/effect/dap/dms/routes.py "$CAL/xiaomi.acdb" "$CAL"/*.acdb \
    --inventory "$SEGMENTS" --inventory "$ADSP_FILES"
```

The checker validates each existing lookup against SGIT, then resolves the six donor graph, module and instance triples against each target. The donor self-check resolved all six. Oppo default, ORANGE and VDF contained all six graph IDs. FTM, MTP and QRD contained five. No tested Oppo graph included the DAP module, and zero donor triples resolved. Four of the six instance numbers already identified other modules in the default file.

Reconsider hardware offload if an Oppo-compatible DSP implementation and matching graph definitions become available. Retain the device's own acoustic calibration, amplifier limits and speaker protection. The software effect has a separate device compatibility check.
