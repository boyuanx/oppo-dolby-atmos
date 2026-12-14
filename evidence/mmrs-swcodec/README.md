# MMRS software APEX marker trial

Android 17 AtmosSwTest, ephemeral ARM64 userdebug emulator, SELinux enforcing. No phone writes. The [v4.2.1 arm64 release](https://github.com/Tools-cx-app/meta-magic_mount-rs/releases/tag/v4.2.1) ZIP matched SHA-256 4419ccade9d380f7cb0c7461e7acf816045405b7eeb488ec03f99288f2e55f62. Its executable matched the installed Oppo meta-mm SHA-256 d3efcaf6235306452e515938b24437b6f96212601e58dffd49b2116a6faa7711.

The emulator used the release executable, module.prop, one text-only module at system/apex/com.android.media.swcodec/etc/atmos_mmrs_lab.txt, and partitions = ["apex"]. No KernelSU, APatch, module hooks, or actual reboot. The MMRS emulated-soft-reboot subcommand performs cleanup only.

- private.log shows the marker in an isolated mount namespace only. A trace of that run in ns.log shows ENOENT updating override.description via apd. The emulator lacks the root manager. MMRS returned 1 despite live mounts. Always check actual paths and cleanup records even on failure.
- shared.log shows the marker through /proc/1/root and /proc/496/root in the shared mount namespace. This measures filesystem visibility from a privileged observer. It does not establish access under the service's SELinux domain or actual loading.
- Each snapshot includes a hash of subordinate mount records and a hash of sorted SHA-256 records for all original regular files under etc. MMRS created a read-only tmpfs parent and mirrored sibling files. The file digest and sampled labels stayed constant. Cleanup restored the empty subordinate mount set and removed the marker. post.log confirms the service was still running with PID 496 and enforcement on. The ephemeral emulator was then shut down.

Oppo CPH2841_17.0.1.200(EX01) read-only comparison found the privileged shell, init and media.swcodec shared mount namespace 4026532881 and software APEX mount 271. MMRS had empty partitions and extra_mount lists, umount false, and no matching installed or pending system/apex paths in the shell check. The phone configuration was left intact. The setting affects all modules and a parent directory containing XML and seccomp policies. Phone lifecycle, codec loading and Apple Music remain untested by this experiment.

## Subsequent phone trial

[Oppo marker test and rollback](oppo/README.md) succeeded after two KernelSU soft reboots. The separate emulator label test identified a remaining deployment risk.

[Integrated emulator service and rollback](service/README.md) verified public clear and ClearKey JOC using a pre-labeled read-only module source.

[Seven-file emulator trial](minimal/README.md) preserved all 97 original libraries and passed playback and rollback.

[Ordinary-file emulator trial](loose/README.md) passed playback and recovery without a separate image. It exercised the installer permission helpers in isolation.
