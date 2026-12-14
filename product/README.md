# Local Codec2 product staging

Stage one Xiaomi donor into a private directory for a compatible, isolated Arm64 Android source build. The generator uses a local vendor extraction and verifies every staged file against its pinned SHA-256. The repository contains the generator, tests and hashes.

| Donor | AIDL instance | Codec libraries | Target-provided ELF dependencies |
| --- | --- | ---: | ---: |
| HyperOS 3 | `IComponentStore/default9` | 9 | 27 |
| HyperOS 4 | `IComponentStore/vendor0_software` | 15 | 23 |

## Compiled AIDL launchers

See the [cross-build report](cross/README.md) for the two new ARM64 executables and the private Binder tests. The table above describes original donor executables only.

## Stage

Use Python 3.9 or later and the Android NDK’s `llvm-readelf`. Set `OS3` and `OS4` to the corresponding extracted firmware roots. Use a unique output directory for each run.

```sh
product_stage=$(mktemp -d /tmp/atmos-product.XXXXXX)
ndk_readelf="$HOME/Library/Android/sdk/ndk/30.0.14904198/toolchains/llvm/prebuilt/darwin-x86_64/bin/llvm-readelf"
python3 -B product/stage_codec2.py --os 4 \
  --vendor-root "$OS4/vendor" \
  --readelf "$ndk_readelf" --out "$product_stage/os4"
python3 -B product/stage_codec2.py --os 3 \
  --vendor-root "$OS3/vendor" \
  --readelf "$ndk_readelf" --out "$product_stage/os3"
```

The stage preserves the service executable, original init file, VINTF fragment, codec XML and all pinned store libraries. `Android.bp` generates 64-bit vendor modules and uses the original filenames and library SONAMEs. The service module installs the full store inventory, including codecs the store loads dynamically. `product.mk` selects that service module. `inventory.json` records the pins, detected ELF alignment, each ELF’s direct dependencies and the libraries expected from the target. The pins for the shared libraries come from [the in-process store test](../evidence/store/results.log).

## Integrate with the target source build

1. Place one staged directory in the isolated Android tree, for example at `vendor/atmos_lab/os4`. Add `$(call inherit-product, vendor/atmos_lab/os4/product.mk)` to the isolated product makefile. Use a single donor per build because both stores contain the Dolby codec under the same name.
2. Add the line from `codec-include.xml` under `<MediaCodecs>` in the active vendor codec entrypoint. The included file is staged for `/vendor/etc`. If the target uses a selected vendor XML entrypoint, use that entrypoint. With `--codec-entrypoint /path/to/target/media_codecs.xml`, the staging tool writes a merged `media_codecs.entrypoint.xml` candidate for review. The target continues to own that entrypoint’s install rule.
3. Confirm that each `target_shared_libraries` entry has an ABI-compatible vendor-visible dependency on the target branch. Resolve any install path already owned by an existing module in the target’s product configuration. Build with normal ELF checks and validate the final VINTF against the target’s framework compatibility matrix. [AOSP ELF ABI checker](https://source.android.com/docs/core/architecture/vndk/prebuilt-abi-usages-checker) · [AOSP VINTF manifest fragments](https://source.android.com/docs/core/architecture/vintf/objects)

## Remaining prerequisites

- Both service binaries need `android.hardware.media.c2-V1-ndk.so`, `libcodec2_aidl.so` and private Codec2 libraries with matching symbols and vendor linker visibility. OS3 also links three legacy HIDL adapter versions and `libavservices_minijail.so`. The prior process-local test linked five Oppo libraries and skipped the donor service executable, so it did not establish either service’s complete ABI compatibility.
- Init needs the target’s normal service users, groups and `ProcessCapacityHigh` task profile. The matching Xiaomi targets label the binary `mediacodec_exec` and the AIDL name `hal_codec2_service`. Verify the target already supplies compatible enforcing policy for the chosen paths and instance. The generator leaves security policy and target platform libraries untouched.
- The local inputs include extracted vendor partitions and an emulator image. The matching Android source/product tree is required to run Soong and VINTF build validation. Init, Binder registration and public discovery passed on Goldfish with the [V2 product](isolated/README.md) and [Oppo V1 adapter](isolated/V1.md) under default1. The actual Oppo default9 candidate remains unverified. After a compatible isolated build boots, the [public probe](../public_probe/README.md) checks JOC discovery, AAC control decoding and real JOC decoding through `MediaCodec`. The staging package has no Dolby management service or calibration files. The earlier process-local PCM results do not establish Atmos rendering.

## Host checks

```sh
python3 -B -m unittest discover -s product -p 'test_*.py'
```

Both reference vendor trees staged successfully. The service and each library passed the Arm64 ELF checks and reported 16 KiB load alignment. `xmllint` parsed the donor codec and VINTF files and the generated entrypoint candidates.

## Android 17 source launcher for the OS3 store

The alternative below retains the original OS3 init file, AIDL manifest, service filename and codec declarations. It builds [aidl_service.cpp](aidl_service.cpp) in place of the older executable. Select exactly one package. The source variant requires an AIDL V1 product with the matching enforcing policy, the standard media seccomp policy and the platform C++ ABI. The launcher uses the [Android 17 AIDL adapter](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/aidl/include/codec2/aidl/ComponentStore.h#62) and [service defaults](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/services/Android.bp). It requires a declared default9 instance. No policy edits are included.

```sh
python3 -B product/stage_codec2.py --os 3 --aidl-source \
  --vendor-root "$OS3/vendor" --readelf "$ndk_readelf" \
  --out "$product_stage/source" --codec-entrypoint "$LAB/stock/media_codecs_canoe_v2.xml"
```

The new package has nine prebuilt libraries with 18 distinct external library dependencies. Its inventory covers those ELFs. The source launcher separately requires the Android 17 platform modules named in Android.bp and its defaults. It removes the original launcher's four missing Codec2 HIDL 1.1/1.2 dependencies. The OS3 libraries still include the Dolby DMS HIDL client. The launcher was cross-compiled and tested separately. A complete Soong build remains outstanding. The [direct-link test](../runtime/store_link.cpp) compiles the same store selection code, with no service registration.

### Repeating the offline build checks

- Obtain the Android 17 release [ELF checker](https://android.googlesource.com/platform/build/+/refs/tags/android-17.0.0_r1/tools/check_elf_file.py) as plain text. Run `python3 -B product/check_snapshot.py STAGE SNAPSHOT check_elf_file.py /path/to/llvm-readobj`. The snapshot layout is described in [compare_codec.py](../compare_codec.py). The checker requires each direct dependency, checks versions and SONAMEs, and reports incomplete inputs separately. An incomplete result exits nonzero.
- Use the [Android 17 Blueprint parser](https://android.googlesource.com/platform/build/blueprint/+/refs/tags/android-17.0.0_r1/parser/). In a fresh temporary directory place ast.go, modify.go, parser.go, printer.go and sort.go under parser/, and [blueprint.go](validation/blueprint.go) at the root. Run `go mod init github.com/google/blueprint` then `GOPROXY=off go run . STAGE/Android.bp`.
- Use Android 17’s [HAL manifest schema](https://android.googlesource.com/platform/system/libvintf/+/refs/tags/android-17.0.0_r1/xsd/halManifest/hal_manifest.xsd) with `xmllint --nonet --noout --schema hal_manifest.xsd STAGE/proprietary/etc/vintf/manifest/*.xml`. Complete device compatibility still requires the entire target manifest, compatibility matrix and build.

## Oppo registration preflight

On December 14 the [read-only capture](../evidence/registration/target.json) confirmed that CPH2841_17.0.1.200(EX01) selects AIDL and vendor SKU `canoe`. Its device manifest targets framework level 202504. That matrix covers the HyperOS 3 V1 instance `default9` through `default[0-9]*`. The OEM extension also lists `dolby`. Keep `default9` for OS3. The service context exists, but the [earlier declaration query](../evidence/discovery/validated.json) omitted it and the new service check found no live instance. Android looks up the exact [manifest instance](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/cmds/servicemanager/ServiceManager.cpp). Matrix coverage and a service label alone cannot register it.

The [standard binary](../evidence/registration/binary.json) is the first candidate for an isolated build because its adapter passed the [Oppo ELF check](../evidence/aidl/elf.log). Both the [source](../evidence/registration/source.json) and [audio-only](../evidence/registration/audio.json) stages have the same stock gaps. The active XML lacks the include. The donor XML, init file, manifest fragment and launcher's exact sandbox file are absent at the expected paths. Oppo's differently named vendor policies were left alone. The AOSP [sample service build rules](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/services/Android.bp) disable the example binary and define the arm64 policy independently. Its suitability on this product is untested.

### Repeat the checks

Use a private OS3 stage created with one of the three [AIDL options](cross/README.md) and `--codec-entrypoint` pointing at the original Oppo `media_codecs_canoe_v2.xml`. The stage and baseline are pinned to this firmware. All three stages reproduced byte for byte after a fresh read of the selected entrypoint.

```sh
python3 -B product/registration.py --stage "$stage"
python3 -B product/registration.py --stage "$stage" --vendor-out "$ANDROID_PRODUCT_OUT/vendor"
python3 -B -m unittest discover -s product
```

The first command compares against saved observations and exits 1 for expected stock gaps. The second command uses the same baseline for context and bases its exit status only on the supplied vendor file layout. Exit 2 indicates invalid inputs. To repeat the live metadata read separately, use `python3 -B product/registration.py --capture "$ANDROID_SERIAL" > "$private/target.json"` and pass `--target "$private/target.json"` to the offline command. The declaration result still comes from the earlier discovery file unless a replacement is specified with `--probe`.

The [layout exercise](validation/registration_layout.py) uses temporary copies of staged files and the pinned [Android 17 arm64 sample](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/services/seccomp_policy/android.hardware.media.c2-default-arm64.policy). Run `python3 -B product/validation/registration_layout.py "$stage" "$sample_policy"` with either binary stage and the plain-text sample. [Both runs](../evidence/registration/layout.log) detected missing or changed files and lost execute permission. No service runs in this exercise.

The layout check expects byte-identical staged files including the individual manifest fragment, an exact XML merge, an executable service with the other-execute bit and a nonempty policy file. A source-built service has no binary hash pin. Rewritten files require separate review. These checks do not validate the policy contents, final image permissions, SELinux transitions, merged manifests or runtime ABI. On a complete isolated product, run the full build and [check-vintf-all](https://android.googlesource.com/platform/build/+/refs/tags/android-17.0.0_r1/core/Makefile#5697), then check service ownership and [public MediaCodec decoding](../public_probe/README.md) before testing licensed playback.
