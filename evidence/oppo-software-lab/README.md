# Oppo software codec libraries in the Android 17 emulator

**The live emulator service passed all eight public tests using the 97 libraries from the Oppo's active software codec APEX.** The phone provided read-only inputs. It did not run this service.

## What changed

The [Oppo snapshot](phone.log) is CPH2841_17.0.1.200(EX01), ARM64, SELinux enforcing. The [active module](paths.log) has version 372042380. The factory version 371018040 is inactive. All [97 library names](phone.sha256) match the [stock SDK set](../software-service/stock.sha256), and every hash differs. The main media seccomp policy hash matches the [earlier lab](../software-dms/stock.log).

The [emulator service](../../product/software/emulator_service.cpp) now compares the actual platform name and MIME pairs against the expanded inventory. The prior fixed count required 37 components. This run produced [35 platform entries and 36 expanded entries](launch.log). A fixed count of 37 would have triggered the fallback. This comparison preserves the baseline as a multiset, requires AAC, and accepts only one additional JOC component.

The service linked against the captured Oppo codec libraries and the emulator system Binder NDK. Its SDK build restriction remains in place. The emulator used the Oppo codec XML with the donor DD+ entry added, the [five no-DMS inputs](../software-dms/quiet.sha256), and the original SDK init and sandbox. [Active hashes](live.sha256) match all 102 libraries. The rebuilt [executable](image.sha256) was byte-identical. The [live process](loaded.log) mapped the DD+ decoder and replacement library. This is a mixed SDK and Oppo experiment. It does not reproduce ColorOS, a signed APEX update or Magic Mount RS.

## Registration and playback

The [baseline](baseline/public.jsonl) had AAC and no JOC. The software service changed from [PID 505](before.log) to [2223](live.log). The [native client](remote.log) verified both owners and decoded the short reference. With mediaserver still at PID 502, two fresh app attempts [by name](immediate/public.jsonl) and [by MIME](retry/public.jsonl) saw no JOC decoder. Both continued to decode AAC. After [mediaserver changed to 2417](refreshed.log), the public app discovered the decoder. PID 2223 [remained stable](final-live.log) throughout the matrix.

| Fixture | By name | By MIME |
|---|---|---|
| Short clear | [Pass](short/name/check.json) | [Pass](short/mime/check.json) |
| Full clear | [Pass](full/name/check.json) | [Pass](full/mime/check.json) |
| Short ClearKey | [Pass](ck-short/name/check.json) | [Pass](ck-short/mime/check.json) |
| Full ClearKey | [Pass](ck-full/name/check.json) | [Pass](ck-full/mime/check.json) |

All eight runs reached EOS and matched the PCM references. Both encrypted full runs consumed 2,361 encrypted units. Playback reached 3,623,039 frames [by name](ck-full/name/public.jsonl) and [by MIME](ck-full/mime/public.jsonl). The [configuration warning](ck-full/name/codec.log) persists, as does the 3,457-frame shortfall. These are local, muted 48 kHz stereo tests with ordinary non-secure decoder output. They do not verify Apple Music, Widevine, secure decoding, DMS effects, spatial rendering or car delivery.

The [97 restored hashes](restored.sha256) matched the original emulator. [Stock service recovery](restored.log) and [app rollback](rollback/public.jsonl) returned AAC success and JOC unavailable. The probe and trial files were removed and the AVD shut down.

## Phone deployment remains unverified

The phone has both /apex and /system/apex directories. The [Magic Mount RS v4.2.1 extra_mount rules](https://github.com/Tools-cx-app/meta-magic_mount-rs/blob/v4.2.1/docs/README_en.md#L102-L108) exclude that layout. The separate [custom partition collector](https://github.com/Tools-cx-app/meta-magic_mount-rs/blob/v4.2.1/src/framework/mount/collect.rs#L330-L349) accepts an existing root directory without requiring a symlink. That source check alone cannot establish file visibility under the active nested APEX mount, service startup or recovery on the phone. The next useful device test would be visibility and removal of an inert, uniquely named marker, with no executable or codec change.

Run `python3 -B -m unittest discover -s public_probe` to replay the stored evidence.
