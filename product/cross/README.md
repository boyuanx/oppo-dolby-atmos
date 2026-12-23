# ARM64 launcher and Binder RPC test

## What passed

The [service](../aidl_service.cpp) and two-process client use Android's actual Codec2 AIDL adapter and frozen V1 definitions. The launcher checks [IsSelected](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/aidl/include/codec2/aidl/ParamTypes.h#41), the declared instance, the sandbox policy, the Dolby store and the adapter status before attempting registration. It never registers on the stock emulator images.

The [test](adapter.cpp) starts its own private client and server over an inherited Unix socket pair using the platform [Binder RPC API](https://android.googlesource.com/platform/frameworks/native/+/refs/tags/android-16.0.0_r4/libs/binder/include_rpc_unstable/binder_rpc_unstable.hpp). No public listener, global service entry or persistent phone software is required. The client obtains a remote IComponentStore and a remote component, requests 48 kHz stereo, queues the clear JOC stream as linear blocks and gets PCM back through work callbacks. The RPC library is only linked into the test harness.

| Test | Android 16 | Android 17 |
| --- | --- | --- |
| Adapter under test | Oppo libcodec2_aidl.so | Xiaomi OS3 libcodec2_aidl_noisurface.so |
| AIDL V1 hash | d4c3897135ef9475dee2021ac39a41ae79c7690e | Same |
| Short input, 100 packets | [600,572 bytes](../../evidence/aidl/short.log) | [600,572 bytes](../../evidence/aidl/short17.log) |
| Full input, 2,361 packets | [14,492,156 bytes](../../evidence/aidl/full.log) | [14,492,156 bytes](../../evidence/aidl/full17.log) |
| Service result | [Exit 1](../../evidence/aidl/launcher.log), AIDL not selected | [Exit 2](../../evidence/aidl/launcher-audio17.log), default9 not declared to the launcher |

All four PCM hashes match their respective clear-stream references. Both full runs ended 3,457 stereo frames short, about 72 ms, despite EOS. See the [late marker test](../../ipc_lab/README.md). The earlier interface and lifecycle logs are development checks. The four linked decode logs identify the final binaries. The separate Android 16 control log used an earlier binary.

On Android 17 the [standard variant](../../evidence/aidl/launcher17.log) could not link against a graphics function required by the emulator system library. The audio-only variant avoids this dependency path. This is a mixed shell-process library environment. Android vendor services have a different linker namespace. Both AVDs used enforcing mode.

## Rebuild

Use macOS with SDK Build Tools 36.0.0, NDK 30.0.14904198 and Python 3.9+. Use a private work directory. The inputs below refer to the saved local Oppo snapshot and the OS3 vendor tree. Get libbinder_rpc_unstable.so from /system/lib64 on the Android 16 test AVD. The test harness needs it at build time. For the Android 17 runner, retain that AVD's matching system library as libbinder_rpc_17.so. Neither file is deployed by the test.

```sh
LAB=$(mktemp -d /tmp/codec2.XXXXXX)
SNAPSHOT=/path/to/oppo-snapshot
STORE=/path/to/hyperos3/vendor/lib64
python3 -B product/cross/fetch.py "$LAB"
bash product/cross/generate.sh "$LAB"
adb -s emulator-5586 pull /system/lib64/libbinder_rpc_unstable.so "$LAB/"
adb -s emulator-5588 pull /system/lib64/libbinder_rpc_unstable.so "$LAB/libbinder_rpc_17.so"
bash product/cross/build.sh "$LAB" "$SNAPSHOT" "$STORE"
bash product/cross/build.sh "$LAB" "$SNAPSHOT" "$STORE" --no-input-surface
repo="$PWD"
(cd "$LAB" && shasum -a 256 -c "$repo/build/arm64/SHA256SUMS")
```

The [fetcher](fetch.py) checks every AOSP file against [the committed hashes](../aosp.sha256), including files it finds in an existing work directory. Gitiles rebuilds its archives with new timestamps, so the list covers file contents. The hashes were computed from the published tags and matched the tags' Git object IDs. The [effect](../effect/README.md#source-build) and legacy builds use the same list.

The script targets vendor SDK 36, with android-16.0.0_r4 headers. The C2 AIDL ComponentStore.h and ParamTypes.h headers also matched the Android 17 r1 copies byte for byte. The AIDL compiler generates the NDK declarations locally. The compiler uses the platform libc++ namespace for this private C++ ABI. Two builds from separate directories, including one with freshly generated headers, produced identical [hashes](../../build/arm64/SHA256SUMS). The test harness uses the release-specific ToAidl and FromAidl declarations for basic linear buffers. These builds do not replace a target Soong build.

## Repeat the isolated test

Use dedicated offline, enforcing emulators. The runner checks the AVD name, serial, build fingerprint and inputs. It only accepts the following two images. It writes temporary files inside the disposable AVD.

- AtmosAidlLab on emulator-5586 uses system-images;android-36;default;arm64-v8a, build 13818094.
- AtmosAidl17 on emulator-5588 uses system-images;android-37.0;default;arm64-v8a, build 16571990.

Use the [Android 16](../../evidence/aidl/inputs.sha256) and [Android 17](../../evidence/aidl/inputs17.sha256) input lists. Copy the named os3 files from STORE, mix2 files from SNAPSHOT/vendor/lib64, and the audio file from STORE into matching subdirectories under LAB. Generate joc.ec3 and short.ec3 following the [fixture instructions](../../runtime/README.md). The app and DRM services are outside this test.

```sh
python3 -B product/cross/run.py "$LAB" "$LAB/result16"
python3 -B product/cross/run.py "$LAB" "$LAB/result17" --android17
python3 -B -m unittest discover -s product/cross
```

## Product boundary

Use [stage_codec2.py](../stage_codec2.py) with OS3 and exactly one of the following. All variants use the original service path and VINTF fragment and require a compatible isolated product. Neither launcher should be copied into a live phone.

- `--aidl-source` builds the service in a target tree using V1 defaults.
- `--aidl-binary build/arm64/aidl_service` stages the pinned V1 binary using the platform adapter. All [ten inputs](../../evidence/aidl/elf.log) passed Android 17's ELF checker on the Oppo snapshot.
- `--aidl-binary build/arm64/aidl_service_audio` stages the V1 binary expecting a vendor-provided no-input-surface adapter. The [mixed check](../../evidence/aidl/audio-mixed-elf.log) used the Xiaomi adapter in a separate copy of the Oppo snapshot. The package does not replace an existing platform library. Android 17's [stock no-input-surface module](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/aidl/Android.bp#305) uses V2. The checker rejects such a mismatch.

The CPH2841 reports AIDL and lists default and software. Its no-input-surface library exists, but ordinary ADB could not copy it, so its V1 ABI remains unverified. The stock phone lists codec2.vendor.base-arm64.policy and codec2.vendor.ext-arm64.policy. The standard AOSP policy file this launcher requires was absent. No policy or service settings were changed. The staged package requires the AOSP media policy module. A target build must supply compatible policy, labels, VINTF declarations and codec XML under the intended init context. [Blueprint and XML validation](../../evidence/aidl/product.log) covers syntax and schema only.
