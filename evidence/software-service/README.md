# Android 17 software service with the no-DMS decoder

The [expanded executable](../../product/software/emulator_service.cpp) ran under init as media.swcodec on the disposable ARM64 SDK emulator build 16571990. The [service snapshot](live.log) shows PID 2726, UID 1046, the mediaswcodec SELinux domain, enforcing mode, one seccomp filter and V2 of both default and software. The [mapped libraries](loaded.log) include the DD+ decoder and the [replacement DMS library](../software-dms/README.md). A [remote native client](remote.log) opened AAC and Dolby through software, decoded reference audio and released both components. The client saw 42 traits compared with [41 on stock](baseline.log). No default9 instance was registered.

## Scope and design

The lab uses the stock SDK init service, its minijail setup and its declared AIDL V2 software instance. The executable builds a private list of 37 factories through GetTestComponentStore and publishes the resulting adapter to the system. This SDK-specific experiment does not implement every production service feature, including the legacy HIDL path. A fallback to the platform store can only run if startup reaches the factory initialization code.

The [build script](../../product/software/build_service.sh) consumes the prior Android 17 V2 headers, platform ABI headers, the SDK software module libraries, [factory source inputs](../software-compiled/README.md) and the pinned five-library set. The service rebuilt byte-for-byte. The lab filesystem held 97 original SDK libraries, five additions, the source-built executable and the SDK codec XML with one multi-MIME DD+ entry. [Build hashes](image.sha256) and [init-visible hashes](mount.log) identify the service, XML and DMS substitute. We mounted the lab files read-only in the emulator. This was neither a signed APEX installation nor a KernelSU test.

The first staging filesystem prevented the normal init transition and was rolled back. Matching the stock SDK read-only filesystem options allowed the normal service identity. The [first registered version](initial/live.log) passed native decode but the [public probe](initial/refreshed/public.jsonl) received incomplete output formats even after discovery. The stock AAC factory and Xiaomi decoder populate parameter descriptors on different store singletons. The [descriptor adapter](../../product/software/reflected_store.h) keeps both alive and queries the platform first, then Dolby. The revised service returned complete formats. Both media.swcodec and mediaserver were restarted in the course of testing. The experiment does not establish the minimum restart sequence.

## Acceptance

The [zero-permission app](../../public_probe/README.md) used Android MediaCodec, both by public decoder name and by MIME. The source is known JOC content. The probe explicitly configures audio/eac3-joc when the extractor reports the E-AC-3 core. The native 100-unit control was recorded once and shared across the public checks. Each public path was a separate app process. [Probe hashes](apps.sha256) identify the two APKs.

The [ClearKey fixture](../../public_probe/ClearKeySession.java) encrypts local access units with a fresh test key, configures MediaCrypto and queues encrypted input. Playback uses a muted AudioTrack. This tests encrypted input requiring no secure decoder. It does not test Widevine, a hardware-secure path, Apple Music entitlement, licensed Atmos playback or audible spatial rendering. No license information was collected.

## Verified results

| Input | By name | By MIME | JOC access units | PCM frames |
|---|---|---|---:|---:|
| Short clear | [Pass](short/name/check.json) | [Pass](short/mime/check.json) | 100 | 150,143 |
| Full clear | [Pass](full/name/check.json) | [Pass](full/mime/check.json) | 2,361 | 3,623,039 |
| Short ClearKey | [Pass](ck-short/name/check.json) | [Pass](ck-short/mime/check.json) | 100 | 150,143 |
| Full ClearKey | [Pass](ck-full/name/check.json) | [Pass](ck-full/mime/check.json) | 2,361 | 3,623,039 |

All eight runs reached end of stream for AAC and JOC. The public name was `c2.dolby.eac3.decoder.eac3-joc`. Each encrypted run used MediaCrypto and completed muted playback. The [name](ck-full/name/public.jsonl) and [MIME](ck-full/mime/public.jsonl) counters both reached 3,623,039 frames. Both matched the clear reference SHA-256 for 14,492,156 bytes. The [final service check](final-live.log) still shows PID 2726 and the same sandbox.

After rollback all [97 original library hashes](stock.sha256) matched the [restored set](restored.sha256), the [stock executable and codec XML](restored-hashes.log) were back, and the test DMS library was absent. Both the [baseline](stock/public.jsonl) and [restored app run](rollback/public.jsonl) decoded AAC and reported JOC unavailable. The probe and staging files were removed and the AVD was closed. No phone was involved.

Replay saved results using `python3 -B -m unittest discover -s public_probe`. The tests cover the eight positive cases, wrong owners, duplicated traits, wrong mode, missing log evidence, release errors, incomplete audio and an unsupported secure decoder requirement.

## Limitations

The output is 48 kHz stereo. The reference itself ends 3,457 frames early, about 72 ms. Matching it reproduces that limitation. [CCodecConfig](warning.log) reported a CORRUPTED configuration warning. The affected parameter is unresolved. Completed PCM, end-of-stream and playback counters are independent checks. Direct JOC playback remained unavailable. AAC and JOC tests do not establish that all other software codecs work.
