# Find X9 Ultra codec discovery after startup

**The running media codec processes predate the current Android framework by 10 minutes 43 seconds.** On CPH2841_17.0.1.200(EX01), the latest start of zygote64 and audioserver did not coincide with the start of media.hwcodec, media.swcodec or mediaserver. The manager processes date to within about two seconds of kernel startup. The earlier assumption that the user's soft reboot restarted the entire media stack is unverified. The phone's process history does not identify which operation launched each group.

## Live observations

Two stable measurements were taken about 24 seconds apart on the same kernel boot with the speaker selected. All nine tracked processes retained their PIDs and start ticks. The second measurement was a repeatability control. A [third validation](../evidence/discovery/validated.json) with the revised kernel name parser gave the same comparison. No reboot occurred between measurements.

| Measurement | All three snapshots |
|---|---|
| AIDL Codec2 declarations visible to the shell | default, software |
| Service handles returned for those names | Both |
| default9, vendor0_software and dolby | No declaration or live handle visible |
| 48 kHz two-channel AAC decoder | c2.android.aac.decoder |
| AC-3, E-AC-3, E-AC-3 JOC and AC-4 decoders | None returned |
| Direct AC-3, E-AC-3 and JOC playback on speaker | All false |

The shell's view of service declarations can be filtered by Android. These findings agree with the [manifest and service checks](../evidence/store/oppo.txt). No module installation or mount state is inferred. A missing service before any Dolby integration is expected and cannot prove that a later integration would fail.

The [Android 17 Codec2 client](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/client/client.cpp#2832) retains a service snapshot per process. A restarted app alone cannot demonstrate that other processes rebuilt their lists. Process continuity also does not prove that all cached data remained unchanged. The decisive measurements are declarations, service availability and public decoder discovery.

[Baseline](../evidence/discovery/baseline.json) · [Repeat](../evidence/discovery/repeat.json) · [Comparison](../evidence/discovery/comparison.json)

## Controlled comparison

The remaining test is a matched pair immediately before and after the user's normal soft reboot, with the same music output and unchanged firmware. The instrument does not initiate a reboot. Collect again after the phone is fully started and ADB has reconnected. A changed kernel boot identifier indicates a full reboot, so do not attribute that pair to a userspace-only restart.

From the repository root, use the active CPH2841 serial for each collection. The local macOS build uses the JDK, Android SDK and NDK versions in build-discovery.sh. The collector places two temporary probes in a unique directory under the Android shell's temporary folder and removes them at the end. It does not install an app or use root.

```sh
python3 runtime/discovery.py --serial "$SERIAL" > before.json
# After the independently initiated soft reboot and ADB reconnection
python3 runtime/discovery.py --serial "$SERIAL" > after.json
python3 runtime/discovery.py --compare before.json after.json
python3 -B -m unittest discover -s runtime -p test_discovery.py
```

Compare the process start ticks only within one kernel boot. The collector checks process identity and the observed output at both ends of each probe run. If the route is unknown, direct-playback comparisons need independent route confirmation. The apple_audio_check field combines a JOC decoder lookup and direct output support. It does not inspect Apple's enhanced audio preference, stream selection, actual rendering or the car's input format.
