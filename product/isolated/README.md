# Registered OS3 decoder on Android 17

See the [V1 follow-up](V1.md) for the Oppo V1 adapter and ClearKey playback tests. The initial V2 experiment below used clear inputs.

On December 14, 2026 an isolated ARM64 AOSP emulator registered the HyperOS 3 decoder at boot. An ordinary app with zero declared permissions found `audio/eac3-joc` through MediaCodecList at 48 kHz stereo and decoded clear JOC access units through EOS. The Oppo was untouched.

| Evidence | Observation |
| --- | --- |
| [Stock control](../../evidence/isolated/stock.public.jsonl) | Same SDK build and initial probe. AAC passed, Dolby discovery and decode unavailable. |
| [First custom boot](../../evidence/isolated/first/device.log) · [app](../../evidence/isolated/first/public.jsonl) | The new service ran in the mediacodec domain alongside Goldfish. The original probe found JOC and returned the reference PCM. |
| [Second cold boot](../../evidence/isolated/full/device.log) · [native client](../../evidence/isolated/full/remote.log) | SELinux enforcing. AIDL default1 owned the JOC component. The native client decoded 100 packets and matched all 600,572 bytes against the short reference. |
| Short public app [by name](../../evidence/isolated/short/name/public.jsonl) · [by MIME](../../evidence/isolated/short/mime/public.jsonl) | Both processed 100 access units in 3.2 seconds of source material. Both produced 600,572 bytes. |
| Full public app [by name](../../evidence/isolated/full/name/public.jsonl) · [by MIME](../../evidence/isolated/full/mime/public.jsonl) | Both processed 2,361 access units in 75.552 seconds of source material. Both produced 14,492,156 bytes. Both SHA-256 digests match the [earlier private Binder run](../../evidence/aidl/full17.log). |

Android's extractor reported six-channel E-AC-3 for the MP4. The probe explicitly configured the verified JOC packets as `audio/eac3-joc`. Android exposed `c2.dolby.eac3.decoder.eac3-joc` to the app. The [per-process CCodec log](../../evidence/isolated/full/mime/codec.log) maps it to `c2.dolby.eac3.decoder`. The native test used the short fixture in every run. The public app tested both lengths. The first full run reached EOS but the probe still expected 100 packets. The rebuilt probe pins the expected count by fixture and both lengths were rerun.

The PCM was 48 kHz stereo. Android omitted the PCM encoding field. Assuming 16-bit samples as in the reference, both clips were 3,457 frames short, about 72 ms. The [earlier tail test](../../evidence/integration/tail.txt) warrants a separate follow-up. Direct playback was unavailable on the emulator route. This test covers clear decoding only. It does not establish spatial rendering, Apple Music eligibility, protected playback, Android Auto transport or Oppo compatibility.

## Product differences

The pinned `system-images;android-37.0;default;arm64-v8a` revision 6 image uses AIDL V2. Its existing service labels cover default1. The lab uses the unused standard Codec2 executable path, the Goldfish service user and groups, and the stock arm64 media sandbox. The [vendor assembly](vendor.py) adds the nine pinned libraries, launcher, init service, VINTF fragment and codec XML, plus one include in the existing entrypoint. See [installed hashes](../../evidence/isolated/files.log). The stock default and software stores remain available. The Oppo candidate uses V1 and default9.

This is a locally assembled SDK image. No full Soong build, VTS or OEM certification was performed. [Packaging](sign_lab.py) updates both copies of vendor, preserves the system chain and signs top-level metadata with an ephemeral lab key. The [offline test](test_sign_lab.py) checks partition structures, hash tree, parity, unchanged neighboring logical partitions and the combined digest. The running emulator reported the [expected digest](../../evidence/isolated/VerifiedBootParams.textproto). Stock and custom [boot logs](../../evidence/isolated/startup.log) both report an early vbmeta partition read warning. The emulator result does not establish hardware-enforced verified boot. No SELinux policy, sandbox rules, DRM implementation or device trust settings were changed.

## Replay saved evidence

From the repo root, these commands use only text captures.

```sh
python3 -B -m unittest discover -s public_probe
for mode in name mime; do
    python3 -B public_probe/accept.py "evidence/isolated/short/$mode" default1
    python3 -B public_probe/accept.py "evidence/isolated/full/$mode" default1 --full
done
```

## Private build and repeat runs

The private donor files, audio, APKs and images stay outside the repository. [Lab hashes](../../evidence/isolated/lab.sha256) identify this build. The launcher rebuilt byte-for-byte using regenerated interfaces and cached AOSP inputs after intermittent Gitiles 503 responses. Re-signing creates a different lab key and image digest each time.

Use the [base cross lab](../cross/README.md) as COMMON, its pinned OS3 binary stage with the original canoe entrypoint as STAGE, a new private workspace as LAB, and the unpacked SDK image directory as SDK_IMAGE. Use macOS, Python 3.9+, e2fsprogs 1.47.3 on PATH, OpenSSL, SDK Build Tools 36.0.0, NDK 30.0.14904198 and the [Android 17 r1 AVB tool](https://android.googlesource.com/platform/external/avb/+/refs/tags/android-17.0.0_r1/avbtool.py) saved as plain text at LAB/avbtool.py. Copy the stock test emulator's /system/lib64/libbinder_ndk.so to LAB. The first MiB of vendor.img contains GPT metadata. Extract the vendor files to LAB/v for link inputs only. The image builder checks the original disk hash and reads the disk independently.

```sh
mkdir -p "$LAB/v/lib64" "$LAB/v/etc"
dd if="$SDK_IMAGE/vendor.img" of="$LAB/vendor.img" bs=1048576 skip=1 count=95
for f in libcodec2_aidl_V2.so android.hardware.media.c2-V2-ndk.so libavservices_minijail.so libcodec2.so libc++.so; do
    debugfs -R "dump /lib64/$f $LAB/v/lib64/$f" "$LAB/vendor.img"
done
debugfs -R "dump /etc/media_codecs.xml $LAB/v/etc/media_codecs.xml" "$LAB/vendor.img"
python3 -B product/cross/fetch.py "$LAB/v2" --goldfish-v2 "$COMMON"
bash product/cross/generate.sh "$LAB/v2" --goldfish-v2
bash product/isolated/build.sh "$LAB" "$COMMON" "$STAGE"
python3 -B product/isolated/vendor.py "$SDK_IMAGE" "$LAB" "$STAGE" "$LAB/goldfish.ext4"
python3 -B product/isolated/sign_lab.py "$SDK_IMAGE" "$LAB/goldfish.ext4" "$LAB/avbtool.py" "$LAB/custom"
LAB_SDK="$SDK_IMAGE" LAB_EXT4="$LAB/goldfish.ext4" LAB_AVBTOOL="$LAB/avbtool.py" python3 -B product/isolated/test_sign_lab.py
```

Copy the remaining unchanged SDK files to LAB/custom without overwriting the three generated files. Use a dedicated, empty AVD named AtmosGoldfish on emulator-5592 with that system directory, snapshots off and fresh user data. Keep the test AVD free of personal accounts. After boot, turn off its networking. The [runner](verify.sh) checks identity, image digest, enforcing mode, service state and routes before installing the test app.

Prepare [the native client](../../runtime/client-results.md) in LAB/native with the matching Android 17 system libraries. Place the verified short PCM there as 4-short.pcm along with control.aac extracted from the probe's AAC asset as ADTS. COMMON/short.ec3 holds the pinned 100-packet stream. Build the [public probe](../../public_probe/README.md) once into LAB/probe2 and once with --full into LAB/full. Use a fresh test app install for each command. The runner preserves per-process logs and checks the public and native results.

```sh
bash product/isolated/build_version.sh "$LAB" "$COMMON"
bash product/isolated/verify.sh "$LAB" "$COMMON" "$LAB/results-short"
# Start another clean test session or remove only the prior probe from the lab AVD.
bash product/isolated/verify.sh "$LAB" "$COMMON" "$LAB/results-full" --full
```
