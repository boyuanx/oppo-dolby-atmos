# A no-DMS fallback for the HyperOS 3 decoder

**The five-library test set loaded under the software APEX path in a private Android 17 emulator process.** Replacing only libdmshal.so changed [the original loader error](negative.log) to [successful short and full JOC decoding](paired.log). The [file comparison](difference.log) shows the single changed library. The live system store was unchanged.

## What the library provides

Among the OS3 decoder dependencies examined, only libdeccfg.so imported a symbol from libdmshal.so, dolby::DmsHal::create(). The ARM64 call site in DecDynamicConfig::connectService uses an indirect two-word result, reference counting and an empty-result branch. That supports an inferred std::shared_ptr return type. No vendor header was available to confirm the ABI. The [source](../../product/software/dms_unavailable.cpp) returns an empty handle so the decoder follows its existing service-unavailable path. It provides no DMS client, device settings, DAX processing or effects. Use only with the pinned private lab inputs. Never replace a device-wide DMS library with this partial implementation.

The [diagnostic build](inputs.sha256) emitted [102 markers in the 100-frame run](trace-short.log) and [2,363 calls in the 2,361-frame run](compare.log). The repeated attempts could have performance implications. The quiet build omits that output. Both rebuilt byte-for-byte with the [build script](../../product/software/build_dms_lab.sh) using NDK 30.0.14904198 on macOS. From the repository root, pass a new directory to `bash product/software/build_dms_lab.sh`. It creates separate quiet and trace libraries. The build does not install anything.

The [quiet set](quiet.sha256) contains the new library and four unmodified Xiaomi inputs, libcodec2_soft_ddpdec.so, libcodec2_store_dolby.so, libdapparamstorage.so and libdeccfg.so. The module supplies its own libcodec2_soft_common.so. A [dependency name check](dependencies.log) against saved SDK and Oppo library inventories and namespace imports found no missing names for these five files. This does not validate every symbol on the phone, module signing or a Soong build. The [HyperOS 4 failure](../software-compiled/private4.log) remains separate.

## Emulator results

The harness used the [earlier compiled 37-entry list](../software-compiled/README.md) with GetTestComponentStore. The SDK AVD ran enforcing. Only the test process saw the temporary module layout. The unchanged stock media seccomp policy was applied with SetUpMinijail, following [Android 17 startup](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/services/mediacodec/main_swcodecservice.cpp). The process verified that the filter count increased from zero to one. Its identity, permissions and lifecycle differ from the init-launched service.

| Check | Result |
|---|---|
| [Quiet library with media policy](sandbox.log) | Six byte comparisons passed against the [original donor outputs](original.sha256) |
| [Local AIDL V2 adapter](aidl.log) | 37 matching name and MIME pairs. AAC and Dolby interfaces opened |
| [Mixed SDK and Oppo run](hybrid.log) | Same results with the [Oppo platform store, AAC and common libraries](hybrid.sha256) |
| [Before](stock.log) and [after](after.log) | System service PID 509, same policy hash and 41 system traits. AAC available and Dolby absent |

The [harness](../../runtime/software_store.cpp) exercised a local AIDL proxy for the inventory and interface checks. It then used the private C++ component directly for decoding. No remote Binder audio, signed APEX, public MediaCodec registration, Magic Mount RS, protected stream, speaker output or Apple Music was tested. No phone access was required.

All [six clear inputs](fixtures.sha256) matched the original donor in an ordinary application-independent process on the same emulator. They cover a stereo tone, conventional 5.1 E-AC-3, short and full JOC and two end-of-stream probes. The full sample produced 14,492,156 bytes of 48 kHz stereo PCM. Matching the donor reproduces its [tail loss](tail.txt). A tone from input frames 47,000 to 48,500 was silent in a 49,152-frame input but present with four extra silent access units. The output ended 3,457 frames early, about 72 ms. The result establishes clear decoding only.

The next integration test requires an emulator product that actually registers the expanded software store, exposes the codec XML and verifies public decoding. The five-library set is an input to that experiment. Run `python3 -B -m unittest discover -s runtime` to replay the evidence without device access.
