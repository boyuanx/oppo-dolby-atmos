# AIDL V1 default9 and the Oppo soft reboot

**The exact store name works on Android 17. The remaining problem is getting Android to read its declarations early enough.** Two cold boots of an isolated, enforcing ARM64 Goldfish product registered the Dolby store alongside the stock V2 store. We have no evidence that a late Magic Mount RS overlay followed by KernelSU soft reboot can do that on the Oppo.

## What the tests establish

The [version query](../../evidence/default9/ck-full/version.log) returned V1 for `android.hardware.media.c2.IComponentStore/default9`. The [native client](../../evidence/default9/ck-full/remote.log) found 43 traits, attributed the Dolby decoder to default9 and decoded 100 clear packets. The lab uses its own init definition, a standard Goldfish executable path and media sandbox, the OS3 manifest, private V1 dependencies and the same service label as the Oppo. No SELinux allow rules changed.

The public app created the JOC decoder [by MIME](../../evidence/default9/ck-full/mime/check.json) and [by name](../../evidence/default9/ck-full/name/check.json). Both consumed 2,361 locally encrypted access units from a 75.552-second fixture and matched the clear reference. The muted AudioTrack advanced through 3,623,039 stereo frames. The [second cold boot](../../evidence/default9/repeat-short/) passed both short runs. The [V1 limitations](V1.md) still apply, including the 3,457-frame shortfall, assumed PCM16 and lack of direct playback. ClearKey used ephemeral app-generated test keys. Widevine playback, Apple Music selection and spatial rendering remain open.

The [control](../../evidence/default9/control/files.log) omitted the init and VINTF fragments together. It retained the [positive image's](../../evidence/default9/files.log) launcher, libraries, service label and codec XML from cold boot. It used separate lab signing material. The [native client](../../evidence/default9/control/native.log) saw 41 traits and the [app](../../evidence/default9/control/public.jsonl) decoded AAC but found no JOC decoder. This isolates the combined effect of the two declarations. It does not measure either declaration independently or emulate a live mount.

## When Android reads the declarations

Seconds since kernel start from the [first](../../evidence/default9/first.log) and [repeat](../../evidence/default9/repeat.log) lab boots follow. These are Goldfish timings.

| Event | First | Repeat |
| --- | ---: | ---: |
| init parses service file | 0.834 | 0.819 |
| servicemanager starts | 1.691 | 1.678 |
| Device VINTF processed | 1.871 | 1.899 |
| post-fs-data action starts | 2.566 | 2.515 |
| Dolby service starts | 3.831 | 3.798 |
| servicemanager finds default9 in VINTF | 4.075 | 4.052 |

The late service start can be misleading. [Android init](https://android.googlesource.com/platform/system/core/+/main/init/README.md#494) had already parsed the service file and [servicemanager](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/main/cmds/servicemanager/ServiceManager.cpp#99) had processed the manifest before post-fs-data.

[KernelSU late loading](https://kernelsu.org/guide/module.html#late-load-mode) happens after startup. [Soft reboot](https://kernelsu.org/guide/module.html#soft-reboot) replays module stages including mounts while PID 1 remains alive. [KernelSU v3.3.2](https://github.com/tiann/KernelSU/blob/v3.3.2/userspace/ksud/src/soft_reboot.rs#L177-L198) uses Android stop and start. The [AOSP default list](https://android.googlesource.com/platform/system/core/+/refs/heads/main/toolbox/start.cpp#38) does not explicitly restart servicemanager or the codec HAL. OEM behavior can vary. The emulator [denied a framework restart](../../evidence/default9/restart.log) to the shell. The live Oppo test below used KernelSU directly.

## Integration decision

The [Oppo snapshot](../../evidence/default9/oppo.json) on CPH2841_17.0.1.200(EX01) shows the service and executable label mappings, stock AIDL HAL and /system/vendor link to /vendor. The expected donor init and manifest files, Dolby audio XML and launcher-specific sandbox file were absent. The [selected canoe_v2 XML](../README.md#oppo-registration-preflight) lacks the include. Manager v3.3.2 was visible. At baseline the daemon and [Magic Mount RS](https://github.com/Tools-cx-app/meta-magic_mount-rs) versions were not verified. [Two snapshots](../../evidence/default9/continuity.json) show continuity of all nine observed processes. They did not bracket a known restart.

For a supported product build, ship the init and VINTF declarations before initial parsing. Supply a correctly labeled launcher with compatible libraries and an enforcing media sandbox, and include the Dolby XML in the selected codec list before discovery. Validate the target build with Soong and VINTF checks. Reserve late mounts for files whose consumers demonstrably reload them. A shell-visible XML change alone cannot establish Binder registration.

### Live Oppo test on December 14, 2026

KernelSU daemon 3.3.2 and Magic Mount-rs v4.2.1-999 installed the script-free module. The [staged snapshot](../../evidence/default9/marker-staged.json) showed no marker in /vendor/etc. After one KernelSU soft reboot the [stable snapshot](../../evidence/default9/marker-stable.json) showed the expected marker and a running stock HAL. The kernel boot identifier and monitored codec files were unchanged.

The [comparison](../../evidence/default9/marker-result.json) shows audioserver, zygote64 and system_server restarted. Both service managers, mediaserver, media.extractor, media.hwcodec and media.swcodec retained their process start times. A privileged read through [each process root](../../evidence/default9/marker-views.log) returned the expected marker digest for all nine processes and PID 1. This establishes mount visibility only. It cannot demonstrate that a process opened the file, had permission to read it itself or reloaded configuration. The test supplied no HAL declarations or decoder. The marker remains installed.

### Read-only observation

The optional marker ZIP contains only module.prop and system/vendor/etc/atmos_mmrs_probe.txt. It has no installer scripts, service, codec or settings changes. The archive was built and checked locally. The authorized live test used this archive. Capture separate snapshots before temporary root, after mount and after the usual soft reboot if those stages are available. The commands below only create local files and query ADB.

```sh
python3 -B runtime/mount_probe.py --marker-zip NEW.zip
python3 -B runtime/mount_probe.py --serial "$SERIAL" > before.json
# At the next observation point
python3 -B runtime/mount_probe.py --serial "$SERIAL" > after.json
python3 -B runtime/mount_probe.py --compare before.json after.json
```

Compare adjacent stages. Marker visibility is specific to the shell mount namespace. Check process start times, live Binder ownership and public app discovery separately.

## Reproduce in the isolated lab

Use the [V1 prerequisites and probe builds](V1.md#repeat) with a fresh OUT. Use a new output directory and add --payload-only to vendor.py for the negative control. The [checksums](../../evidence/default9/lab.sha256) identify the retained builds. Fresh signing keys change the image hashes. The early vbmeta warning also occurred on stock Goldfish. Offline verification does not prove hardware boot trust.

```sh
mkdir "$OUT"
bash product/isolated/build_v1.sh "$LAB" "$COMMON" "$STAGE" "$SNAPSHOT" "$DONOR" --default9
bash product/isolated/build_version.sh "$LAB" "$COMMON"
python3 -B product/isolated/vendor.py "$SDK_IMAGE" "$LAB" "$STAGE" "$OUT/vendor.ext4" --v1 --default9
python3 -B product/isolated/sign_lab.py "$SDK_IMAGE" "$OUT/vendor.ext4" "$LAB/avbtool.py" "$OUT/custom"
# Complete the SDK directory and cold boot AtmosNine on emulator-5596 as in the Goldfish setup.
# Run the positive acceptance check on the registered image only.
DEFAULT9_IMAGE="$OUT/custom" bash product/isolated/verify.sh "$LAB" "$COMMON" "$OUT/ck-full" --clearkey --full
```

Replay archived results with `python3 -B -m unittest discover -s product/isolated` and the snapshot checks with `python3 -B -m unittest discover -s runtime`.
