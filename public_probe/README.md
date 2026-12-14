# Atmos Codec Probe

This app runs four checks on Android 10 or later. It uses public APIs and declares zero permissions.

- `decoder_discovery` calls `MediaCodecList.findDecoderForFormat` with `audio/eac3-joc`, 48 kHz and two channels.
- `direct_playback` queries `AudioTrack.isDirectPlaybackSupported` for the same format and the current media playback route.
- `aac_control` decodes a generated 48 kHz stereo AAC-LC tone to PCM as a positive control.
- `dolby_joc` sends original Dolby JOC access units through `MediaCodec` with `audio/eac3-joc` explicitly configured. The app tries the decoder found for the source format, with the stereo discovery result as a fallback if the source format returns no match.

The app reports decoder selection, extractor format, PCM bytes, output format and end of stream. A successful decode requires PCM and end of stream. The AAC control also requires nonzero output. Direct playback is a capability query. The PCM test decodes to a buffer and leaves the device’s audio route alone.

## Local encrypted playback

In the dedicated AVD, `--ez clearkey true` enables a local ClearKey fixture. [ClearKeySession.java](ClearKeySession.java) creates fresh in-memory test material and uses public MediaDrm and MediaCrypto APIs. Each complete compressed sample is encrypted after extraction and queued via queueSecureInputBuffer. The source MP4 stays clear. [ClearPlayback.java](ClearPlayback.java) buffers decoded PCM and submits it to a muted AudioTrack after EOS. The default mode does not start playback. Neither option accesses commercial streams, accounts or licenses.

Use the [V1 lab instructions](../product/isolated/V1.md) for replay. The acceptance check requires the reference hash and a complete playback head count for the encrypted AAC control and JOC fixture. It rejects a clear-only run when --clearkey is requested.

## Build on macOS

Use the Android 36 platform, build tools 36.0.0, an installed JDK, and FFmpeg with JOC profile detection. `JAVA_HOME` defaults to Android Studio's JDK and `ANDROID_HOME` defaults to the standard macOS SDK location. Use a local copy of the Dolby channel ID Atmos reference MP4 described in [the decoder lab instructions](../runtime/README.md).

```sh
bash public_probe/build.sh /tmp/atmos-integration/ref.mp4 /tmp/atmos-integration
```

Pass `--full` as the third build argument for the 2,361-packet, 75.552-second fixture. The default requires 100 packets. Launch with `--ez by_type true` to call `createDecoderByType` after discovery. The default uses `createByCodecName`.

The build checks that the reference and the 3.2-second audio-only excerpt report the Atmos profile at 48 kHz. It verifies that the excerpt’s compressed audio packets match the start of the reference byte for byte. The build stores the media in the local APK outside the repository and prints SHA-256 checksums.

## Run on a test device

```sh
adb install -r /tmp/atmos-integration/AtmosPublicProbe.apk
adb shell am start -W -S -n local.audio.atmosprobe/.Probe
adb logcat -v raw -s AtmosPublicProbe:I '*:S'
```

Use `adb -s DEVICE_SERIAL` if multiple targets are connected. The launcher runs the checks immediately and offers a **Run again** button. Each log line is a JSON object. The `run` field groups the events and `event: completed` marks the end of that run. A check reports `unavailable` when the API yields no decoder or no direct playback support. Exceptions have `status: error`, a `stage` and an `error` message.

## Paired remote and public acceptance

This test targets the offline, enforcing ARM64 Android 17 AVD AtmosIntegration on emulator-5584. Use the [native lab setup](../runtime/README.md) and copy the matching emulator's /system/lib64/libcodec2_client.so and libbinder_ndk.so into the same private lab directory. The paired test uses the AAC-LC control inside the public probe and the first 100 Dolby reference packets. The native sample uses the Android 17 [Codec2Client listener ABI](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/client/include/codec2/hidl/client.h#376). It assumes this specific ABI and the supplied packet formats.

Generate 4-short.pcm once with the isolated OS4 store using short.ec3 from the native setup and verify the digest in [drain.log](../evidence/integration/drain.log). Copy this PCM reference into the lab. No ROM libraries need to be installed for the paired test.

```sh
bash runtime/build-client.sh "$LAB"
bash public_probe/build.sh "$LAB/ref.mp4" "$LAB"
bash public_probe/accept.sh "$LAB" "$LAB/new-results" default9
```

Use vendor0_software for the OS4 candidate. The native client still supports discovery with no arguments. In decode mode it expects control.aac, short.ec3, the target instance, and the verified stereo reference file. Status 2 means the remote AAC control failed, 3 means Dolby failed after AAC passed. The log checker separately evaluates AAC, Dolby store ownership, public discovery, and actual PCM. Direct playback is recorded independently.

```sh
python3 -B public_probe/accept.py evidence/integration default9
python3 -B -m unittest discover -s public_probe
```

Stock evidence intentionally returns exit 1 from the checker. The default9 tests use a synthetic positive example. The [Goldfish V2 results](../product/isolated/README.md) cover real positive default1 runs by name and MIME type. Equivalence requires the private decoder’s exact stereo output, including its measured tail deficit. A different valid output format, delay handling, or rendering needs separate analysis. A pass alone does not demonstrate spatial rendering.
