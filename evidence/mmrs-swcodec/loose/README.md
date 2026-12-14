# Seven ordinary files on an Android 17 emulator

**MMRS projected the same seven files as the [image-based trial](../minimal/README.md) directly from emulator data storage.** The SDK-only service started under init with SELinux enforcing and the original seccomp filter. This trial did not use a separate filesystem image or change the Oppo.

## Installer boundary

Two disposable AtmosSwTest runs used the permission helpers and default permission calls extracted from the pinned [KernelSU 3.3.2 installer](https://github.com/tiann/KernelSU/blob/v3.3.2/userspace/ksud/src/installer.sh#L294-L309) and [default block](https://github.com/tiann/KernelSU/blob/v3.3.2/userspace/ksud/src/installer.sh#L421-L429). See [input digests](../minimal/source.sha256). Both used Android userdebug root and the matching standalone MMRS binary. Neither ran a KernelSU daemon, actual ZIP installation, or a phone soft reboot.

- In the [private text control](text.log), defaults gave all seven files root ownership, mode 0644 and system_file type. A separate lab step used the permission helper with metadata sampled from stock service, XML and AAC library files. All seven then preserved their expected hashes, owners, modes and labels across a directory move and MMRS projection. Init and the active codec continued to see stock files. The [repeat](flags.log) confirmed read-only mount flags and cleanup.
- In a fresh emulator the same metadata experiment used [seven SDK lab inputs](files.sha256). [Staging records](metadata.log) and [live mount sources](live.log) show ordinary files at all seven paths. The standalone MMRS invocation again returned 1 after mounting. This is a partial tool failure. The earlier marker trial traced a missing status helper, but this run did not independently trace the failing call.

## Playback and recovery

[Init registration](launch.log) retained 36 components and added one. The [native client](remote.log) identified software ownership and matched the reference. Public JOC discovery remained unavailable [after the codec restart](immediate/public.jsonl) and [on retry](retry/public.jsonl). After a separate media registry restart, short [clear](clear/public.jsonl) and [ClearKey](encrypted/public.jsonl) plus full [clear](full-clear/public.jsonl) and [ClearKey](full/public.jsonl) passed with AAC controls. The full encrypted run fed 2,361 encrypted units. The muted 48 kHz stereo playback head consumed 3,623,039 frames. The [configuration warning](full/codec.log) and 3,457-frame deficit remain. Direct JOC output was unavailable. This provides no verification of Apple Music, Widevine, secure decoding or spatial rendering.

[Recovered stock hashes](restored.log) matched the [baseline](before.log), including all 97 original libraries. No child mounts remained. [AAC worked and JOC was absent](rollback/public.jsonl). The diagnostic app was removed and the emulator shut down. Replay with `python3 -B -m unittest discover -s public_probe`.
