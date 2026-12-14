# Xiaomi 17 Ultra Dolby audio on the Oppo Find X9 Ultra

This comparison covers the original Xiaomi firmware. The [working OPPO integration](../evidence/oppo-live/) uses the HyperOS 3 decoder with Android’s existing software codec service.

## What changed between the two ROMs

| Check | Xiaomi.eu OS3.0.312.0.WPACNXM | Global OS4.0.6.0.XPAMIXM |
|---|---|---|
| Android platform | 16 | 17 |
| Vendor SDK / board API | 36 / 202504 | 36 / 202504 |
| Declared decoder | c2.dolby.eac3.decoder | c2.dolby.eac3.decoder |
| JOC format | 48 kHz, up to 16 channels | 48 kHz, up to 16 channels |
| Codec2 instance | default9 | vendor0_software |
| Codec2 library | libcodec2_store_dolby.so | libcodec2_store_mi.so |
| Service files needed in model, including executable | 6 | 2 |
| Decoder files needed in model, including decoder | 8 | 8 |

The Global Android 17 package contains a vendor partition reporting OS4.0.5.1.XPAMI and SDK 36. Its advantage comes from the service changes. Both vendor builds match the Oppo's board API. Region and distribution also differ, so these findings apply to these two particular packages.

HyperOS 4 includes the JOC declaration in vendor/etc/media_codecs_mi_c2_audio.xml lines 26–45. Its vendor/etc/vintf/manifest/media_c2_mi.xml declares the instance. The Xiaomi store references libcodec2_soft_ddpdec.so. The service drops the older HIDL 1.1 and 1.2 interface and adapter libraries needed by the HyperOS 3 executable. The new decoder adds libmisight.so. Both donor DMS services depend indirectly on Xiaomi's media event interface through libxlog.so. Matching a client library does not establish that the remote service exists or is required for playback.

## Native compatibility checks

Compared ELF NEEDED entries and strong dynamic imports, including symbol versions, with exports from the Oppo CPH2841_17.0.1.200(EX01) and each donor separately. The first check used each target by itself with available Oppo libraries. The second added the same ROM's dependencies when the Oppo vendor namespace lacked them. Each row counts distinct names in that target's group. Groups overlap.

| Target | HyperOS 3 unmatched alone | HyperOS 3 unmatched with dependencies | HyperOS 4 unmatched alone | HyperOS 4 unmatched with dependencies |
|---|---:|---:|---:|---:|
| Codec2 service | 1 of 43 | 0 of 478 | 1 of 43 | 0 of 104 |
| DD+ decoder | 42 of 186 | 0 of 509 | 45 of 189 | 0 of 390 |
| Dolby DMS | 23 of 106 | 0 of 417 | 23 of 106 | 0 of 309 |

The check models vendor library search paths and the shared system library list from the phone. It treats installed platform libraries as self-contained and pools exports within each target group. It cannot prove actual linker scope, class layout compatibility, late loading, DMS availability, service registration or audio rendering. The counts are a screening test, not a working install recipe. Neither donor was executed.

## Evidence and reproduction

The HyperOS 4 archive was nezha_global-ota_full-OS4.0.6.0.XPAMIXM-user-17.0-91edc9badd.zip (9,813,919,341 bytes). The metadata identifies nezha_global and SDK 37. ZIP entry CRCs, payload SHA-256, operation hashes and reconstructed vendor and ODM SHA-256 values passed internal consistency checks. These checks do not authenticate the publisher.

See [verification output](../evidence/ota-verification.txt), [HyperOS 4 hashes](../evidence/hyperos4.sha256), [HyperOS 3 inventory](donor-analysis.md), [Oppo snapshot hashes](../evidence/oppo.sha256), [HyperOS 3 comparison](../evidence/hyperos3.txt) and [HyperOS 4 comparison](../evidence/hyperos4.txt).

Run the following with an extracted donor vendor directory, sibling odm/lib64 directory, a mirrored Oppo snapshot containing the files in evidence/oppo.sha256 and an Android NDK llvm-readelf executable.

```sh
python3 compare_codec.py "$DONOR/vendor" "$OPPO" "$LLVM_READELF"
```
