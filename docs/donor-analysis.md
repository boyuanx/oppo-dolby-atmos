# Xiaomi 17 Ultra Dolby audio donor assessment

The Xiaomi.eu NEZHA OS3.0.312.0.WPACNXM build contains the decoder Apple Music 7.0.3 looks for. The Oppo CPH2841 cannot currently load the Xiaomi stack as supplied. This is a static comparison with read-only checks on the phone, dated 2026-12-14.

## Compatibility

| Check | Xiaomi donor | Oppo CPH2841_17.0.1.200(EX01) |
|---|---|---|
| Android | 16, vendor SDK 36 | 17, platform SDK 37 |
| Board API | 202504 | 202504 |
| Architecture | AArch64 decoder | arm64-v8a, 4 KiB runtime pages |
| Dolby Codec2 store | AIDL IComponentStore/default9 | Only default and software registered during inspection |
| JOC decoder | c2.dolby.eac3.decoder | None from MediaCodecList at 48 kHz, two channels |

The board API match makes this a reasonable candidate. It does not establish binary compatibility. Apple Music checks for a decoder or direct playback support. The previous phone probe reported neither on the tested route. No car route was tested.

## What the ROM provides

Paths below are relative to the Xiaomi vendor partition.

- `etc/media_codecs_dolby_audio.xml:17–37` declares a software decoder for AC-3, E-AC-3 and E-AC-3 JOC. JOC allows up to 16 channels at 48000 Hz. `etc/media_codecs.xml:121` includes the file.
- `etc/init/vendor.dolby.media.c2-default-service-dax.rc` starts the separate Codec2 service. Its matching VINTF manifest declares default9. The binary contains the same instance string.
- `lib64/libcodec2_store_dolby.so` references the DD+ and AC-4 decoder filenames. The DD+ binary contains JOC mode, forced downmix, DAX state and binaural input diagnostics. It also contains an unsupported Atmos Music Profile diagnostic. Strings alone do not show which path runs for Apple Music.
- The DD+ decoder links against libdeccfg and libdmshal. These depend on Dolby parameter storage and DMS interfaces. Xiaomi also ships a DMS service, DAX tuning XML and audio effects. Whether the decoder can render the desired profile without a running DMS service remains untested.

## Oppo gaps

The Oppo's `/odm/etc/media_codecs_vendor_oplus.xml:27` includes media_codecs_dolby_audio.xml, but the file was absent from the partitions checked. The framework compatibility matrix mentions a dolby instance at lines 126 and 135, which does not register a running service. Xiaomi uses default9.

The following files were absent from the Oppo library directories surveyed under vendor, odm, system, system_ext, product and the media software codec and runtime APEX packages.

- libcodec2_soft_ddpdec.so
- libcodec2_store_dolby.so
- libdeccfg.so
- libdmshal.so
- libdapparamstorage.so
- vendor.dolby.dms-V1-ndk.so
- vendor.dolby.hardware.dms@2.0.so

Oppo exposes libcodec2_soft_common.so and libcodec2_hidl@1.1.so and @1.2.so only in the media software codec APEX among these locations. Their presence there does not demonstrate vendor-process visibility. Check symbol compatibility, library visibility, service discovery and DMS requirements before considering a device trial. Avoid replacing the existing audio HAL or applying Xiaomi speaker calibration.

## Acceptance criteria

1. Android resolves audio/eac3-joc for 48000 Hz and two channels. Confirm Apple Music exposes the Atmos setting.
2. Verify stream selection and actual decoder output with known JOC content. Check for stereo fallback or a forced downmix. An Atmos badge alone does not establish spatial rendering.
3. Test Android Auto separately with a compatible receiver and verify its reported input format.

## Donor inventory

The following hashes identify selected files from the logical vendor partition reconstructed from the supplied sparse super image chunks. This is an evidence list, not an installation package.

```
c495a53384d7fbb218653baa393dbf59fdabf650717639a4579ed65ae16ca516  etc/media_codecs_dolby_audio.xml
335e923efaedfb3069008ca8e59e0dfaa0e8fd12f4ce96ee5b7bafdcbeeaf313  etc/vintf/manifest/vendor.dolby.media.c2-default-service-dax.xml
120ace26af893448224b09490738d1a75c136d45a4f691f403d6ed4ff6498a88  etc/vintf/manifest/dms-service.xml
d2281e995ec4ea54ad5a6d2d98b4e690c78af9be5af2123259d1f1dfa2417288  etc/init/vendor.dolby.media.c2-default-service-dax.rc
bed1d28a4f5f892d9e0297cf3ae1fa6fdaa1412d562d5d0e8a99e1c25d5edc7b  bin/hw/vendor.dolby.media.c2-default-service-dax
c9a02eeb1c0920b4ae883dddc21db77d0d2cb669b688490e554def96de5d87e0  bin/hw/vendor.dolby.dms.service
6f2315ed14f2b53583baa697f4c49dc0019dbd3bcff20eae5178fcc1ad9d9300  lib64/libcodec2_store_dolby.so
a6b3d09814e10e9020d1a9c3ef5345d22851911a82dd3961fa3605f450f3f4f0  lib64/libcodec2_soft_ddpdec.so
9e39bb880aa27aec29374cf7da138df2699f3ea4fbb4c4a0d6ff0da093cfd7de  lib64/libcodec2_soft_ac4dec.so
c02b883a1281a17e7f8ccbcbe4e4b70262be3373fe43f2a22e304f16e8e41289  lib64/libcodec2_soft_common.so
c52d691f520014dd74feefbd0d54d59f55390ecddc92a43c52195c6054ef22b7  lib64/libdeccfg.so
f7ed18e66670d75599a3ba063cca69babd9386cb796e5d1bcdaa30ce980e5d00  lib64/libdmshal.so
72f21f33d173410c14e521a5f29a1b22179646f530e0668f85a79016a07dd53f  lib64/libdapparamstorage.so
42f9a1ab6982d40adeb2c69302aaa2a65ac9855855b919e2efce78a3de07fc1a  lib64/vendor.dolby.dms-V1-ndk.so
4a81762a90140e859a9831d02438d8ce521baee46a2b40273d86b617b54aed65  lib64/vendor.dolby.hardware.dms@2.0.so
90f48dbc604c5939d242efafaf0ae8c398c7be2860d9aefa4a56057ce25e360e  lib64/libdlbdsservice.so
```
