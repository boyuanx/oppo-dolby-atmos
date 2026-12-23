# Standalone Dolby decoder test, December 14, 2026

**Both Xiaomi decoders produced audio from a real Dolby Digital Plus Atmos stream on Android 17.** Android's normal codec discovery still returned no JOC decoder after the test. The Xiaomi libraries were only loaded inside the test process. Apple Music cannot use that private instance.

## Results

The test ran on a disposable AOSP ARM64 emulator, API 37, 4 KiB pages. The [system fingerprint](../evidence/runtime/repeat.log) identifies the build. The two [donor sets](../evidence/runtime/inputs.sha256) each supplied eight libraries. Android supplied the rest. No Dolby management or Xiaomi Codec2 system service was installed or started.

| Test | HyperOS 3 | HyperOS 4 |
|---|---|---|
| Factory, interface, component, start and stop | Pass | Pass |
| Advertised input | audio/eac3-joc | audio/eac3-joc |
| Configured output | 48 kHz stereo | 48 kHz stereo |
| 997 Hz E-AC-3 tone | 997.005 Hz | 997.005 Hz |
| Dolby JOC sample | 2,361 frames submitted, 14,492,156 output bytes | Same |
| Ordinary 5.1 control, 640 kb/s | Pass | Pass |

The [final six runs](../evidence/runtime/final.log) produced identical output hashes between ROMs for each test input. The [waveform checks](../evidence/runtime/pcm.txt) confirmed nonzero signal on both channels. Signed 16-bit little-endian interpretation recovered the expected tone. The explicit PCM encoding query returned 6 (C2_BAD_INDEX), so the encoding was inferred from the waveform. Rate and channel queries succeeded. Both the tone and Atmos output were 3,457 sample frames shorter than the nominal input, about 72 ms. Logs identify 1,921 frames of latency compensation. A separate empty end-of-stream work item did not recover the difference on the HyperOS 4 tone. The remaining one-frame discrepancy is unresolved.

In the [processor logs](../evidence/runtime/processor.txt), the first 100 frames of the JOC stream yielded a Dolby processor input mask of 0x2D63F (12 set bits) and stereo output mask 0x3. The HyperOS 4 non-JOC comparison used the same sample rate, 5.1 core layout, bitrate and frame count. Its input mask was 0x3F (6 set bits). These are different recordings. This supports expanded internal processing but does not establish object placement, correct headphone virtualization or a 12-channel output. Both controls also logged JOCD_MODE buffer allocation, so that message alone is inconclusive.

The decoder repeatedly failed to connect to DMS. This did not prevent stereo decoding on the emulator. Device-specific profiles, resource usage and long-session stability remain unverified. Android 15 failed earlier at load time on both donors due to the missing AIBinder_Class_setTransactionCodeToFunctionNameMap function. The emulator's native AAC factory worked as a control.

## Limits of the standalone test

[Android discovery](../evidence/runtime/discovery.log) found AAC but no E-AC-3 JOC decoder or direct route. [Only the default and software stores](../evidence/runtime/repeat.log) were running. A device build must expose a functioning component through Android's media framework before Apple Music can select it. The next test is a supported integration on a disposable device build, followed by MediaCodec discovery, actual Apple Music stream selection and separate car-side format verification.

## Mixed-library retest

After approval, a fresh emulator with the same build fingerprint ran both Xiaomi donors with five libraries from the Oppo CPH2841. The phone was unchanged. The [runtime log](../evidence/mixed/results.log) records hashes and actual loaded paths for each run. The original four-library set required one more Oppo dependency, android.hardware.media.c2-V1-ndk.so. The emulator had V2. The other four were libcodec2.so, libcodec2_vndk.so, libcodec2_hal_common.so and libstagefright_foundation.so.

All six output hashes matched the original AOSP-based tests. The [waveform check](../evidence/mixed/pcm.txt) reproduced the same 3,457-frame shortfall. [Processor and discovery results](../evidence/mixed/processor.log) reproduced both masks on both donors, repeated DMS connection failures and no public JOC decoder. This establishes compatibility for the five loaded libraries in this process. ColorOS service startup, discovery, Apple Music and car playback remain untested.

To reproduce the mixed run, verify the five files against the [Oppo snapshot](../evidence/oppo.sha256). With these files in the lab's oppo directory, add `$PWD/oppo` between the donor directory and the emulator media directory in step 4. Confirm all five loaded paths in every run.

## Reproducing the lab checks

Use an isolated ARM64 API 37 emulator with no personal data, the Android NDK 30.0.14904198 on macOS and a local lab directory. No donor binaries or sample audio are included in this repository.

1. From the [Android 16 r4 Codec2 source](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-16.0.0_r4/media/codec2/), place the core/include headers listed in the input hashes, core/include/android-C2Buffer.h and vndk/include/C2ComponentFactory.h under the lab's include directory. The harness uses an opaque native handle declaration for the audio-only interface. Graphics calls are outside its scope.
2. Place the matching emulator's /system/lib64/libc++.so and /apex/com.android.media.swcodec/lib64/{libcodec2,libcodec2_vndk}.so at the lab root. Set ANDROID_NDK_HOME and run `bash runtime/build.sh "$LAB"` from the repository. The build uses the platform libc++ namespace for the private Codec2 interface. The platform ABI is version-sensitive.
3. Use the [Dolby reference page](https://ott.dolby.com/OnDelKits/DDP/Dolby_Digital_Plus_Online_Delivery_Kit_v1.4.1/Test_Signals/muxed_streams/MP4/MP4_Muxed_Streams.html) channel ID Atmos 25 fps H.264 example as ref.mp4. Prepare the following files in the lab.

```sh
ffmpeg -i ref.mp4 -map 0:a -c copy -f eac3 joc.ec3
ffmpeg -f lavfi -i 'sine=frequency=997:sample_rate=48000:duration=1.024' -ac 2 -c:a eac3 -b:a 192k -f eac3 tone.ec3
ffmpeg -f lavfi -i 'aevalsrc=0.1*sin(2*PI*440*t)|0.1*sin(2*PI*660*t)|0.1*sin(2*PI*880*t)|0|0.1*sin(2*PI*330*t)|0.1*sin(2*PI*550*t):s=48000:d=3.2:c=5.1(side)' -c:a eac3 -b:a 640k -f eac3 surround.ec3
head -c 256000 joc.ec3 > short.ec3
```

4. In the disposable lab's working directory, with the matching authorized inputs already present, use the following process-local experiment. The parser targets these six-block E-AC-3 syncframes only. A timeout bounds each run.

```sh
for d in os3 os4; do
  for sample in tone surround joc; do
    LD_LIBRARY_PATH="$PWD/$d:/apex/com.android.media.swcodec/lib64" \
      timeout 25 ./interface libcodec2_soft_ddpdec.so "$sample.ec3" "$d-$sample.pcm"
  done
done
```

5. Run `python3 runtime/check_pcm.py "$LAB"` on the collected output files. For discovery, [Probe.java](Probe.java) uses the same public MediaCodecList and AudioTrack checks as the phone test. The [factory-only C test](factory.c) can independently check loading without using any C++ interface.

## Find X9 Ultra post-reboot check

The [host helper](oppo_refresh.py) is for the combined module on CPH2841 or PMA110 running ColorOS 17.x. After temporary root and the KernelSU soft reboot, wait for Android to finish startup. Use the [discovery build prerequisites](build-discovery.sh) and an authorized ADB connection. From the repository root run `python3 -B runtime/oppo_refresh.py SERIAL` with the Oppo's ADB serial.

The helper requires the combined module’s `mounted_payload` hook. It uses the installed decoder checks to validate the active APEX, library interfaces, mounted files and running service. It uses the existing short-lived discovery probe and removes its temporary files. It reports public AAC and JOC readiness or the next stale service. It does not test Apple Music playback.

The optional `--apply` flag allows a single conditional recovery pass while idle. Save work and stop playback, recording and calls first. A restart can interrupt media clients. If the verified module is mounted but the original service remains loaded, the helper requests a codec restart, checks again, then requests a registry restart only if JOC is still missing. ColorOS may restart the codec again with the registry. The helper takes the decoder activation lock and repeats the service and compatibility checks. It uses the same idle check as Action, so active playback, recording threads or an ambiguous report stop the restart. The check cannot exclude audio starting between sampling and restart.

The earlier standalone decoder was checked live. The combined module’s restart decisions were tested with recorded snapshots adjusted for the rebuilt service. An actual future soft reboot with this helper remains untested. It does not gain temporary root, install modules, initiate reboots, change policy or install a persistent hook.

> [!WARNING]
> **Disable the module before system updates.** After updating, [check compatibility](../module/README.md#check-compatibility), re-enable the module and verify that the decoder and spatializer are active.
