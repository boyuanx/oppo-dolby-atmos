# MMRS service startup and recovery on Android 17

**Android init launched the expanded software service through the MMRS mounts. Public JOC discovery followed a separate media registry restart.** This run used a disposable ARM64 userdebug AtmosSwTest emulator. The Oppo was untouched.

## Input and scope

The [earlier loose-file trial](../labels.log) left the service with an adb_data_file label. Here the source was the previously tested, read-only ext4 lab product mounted at the emulator module's software APEX subtree. Its SHA-256 was 77f2264f18792e1a2fabd8dfe3e226aaa89c2c2d446f16745ad19ea83ad822e8. The image already contained the stock file types and permissions. MMRS projected that source into the active APEX. No SELinux policy or seccomp changes were made. This is a controlled test of label preservation. An ordinary KernelSU ZIP installation was not exercised.

The [MMRS invocation](mount.log) returned 1 with a missing-file error after recording 105 mount paths. The emulator lacks a root manager. The [prior trace](../ns.log) showed a missing status helper for the marker experiment. This run did not trace the failing call. Independent observations establish mount and service behavior despite that error.

## Lifecycle

| Stage | Codec PID | Media PID | Public JOC |
|---|---:|---:|---|
| [Stock](before.log) | 519 | 517 | [Absent](baseline/public.jsonl) |
| [MMRS active](mounted.log) | 519 | 517 | [Absent](mounted/public.jsonl) |
| [Codec restarted](live.log) | 2331 | 517 | [Absent](immediate/public.jsonl) and [absent on retry](retry/public.jsonl) |
| [Media restarted](refreshed.log) | 2331 | 2551 | [Available](clear/public.jsonl) |
| [After playback](afterfull.log) | 2331 | 2551 | [Available](full/public.jsonl) |
| [Recovered](restored.log) | 3226 | 3234 | [Absent](rollback/public.jsonl) |

Before restart, the running executable was still stock even though init and the codec process saw the new file at the original path. The [new process](launch.log) registered the expanded store with all 35 baseline entries and one additional component. The [native client](remote.log) confirmed software ownership and matched the short reference before the public registry refreshed. An initial request using the process name mediaserver failed. The emulator's init service name was media.

## Playback and recovery

Short [clear](clear/public.jsonl) and [ClearKey](encrypted/public.jsonl) controls passed. The first full attempt after updating the APK reported clear decoding by name despite requested encryption. It is recorded as [clear only](full-clear/public.jsonl). After stopping the app, the [full MIME run](full/public.jsonl) reported ClearKey on all 2,361 JOC units. The muted 48 kHz stereo playback head advanced 3,623,039 frames. Both full outputs matched the reference. The 3,457-frame deficit and [CORRUPTED configuration warning](full/codec.log) remain. Direct JOC playback was unavailable. This does not test spatial rendering, Apple Music, Widevine or secure decoding.

[Cleanup](cleanup.log) removed the recorded mounts. After restarting both services, all captured stock file hashes matched, including the 97 libraries. The [native decoder](restored-native.log) was absent and the public AAC control passed. The app was uninstalled and the ephemeral AVD exited. Run the offline checks with `python3 -B -m unittest discover -s public_probe`.

The remaining phone-specific questions are whether the actual installer preserves the required metadata, whether an Oppo-compatible build can start in the stock domain, and whether the registry can be refreshed and recovered safely. The lab executable remains SDK-only.
