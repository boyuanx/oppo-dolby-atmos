# Xiaomi service startup and Android client discovery

The isolated decoder and store worked in the [previous experiment](store-results.md). The original service executables did not make the decoder available to a separate Android process. Apple Music Atmos remains unavailable on the tested stock Oppo route. The phone was queried only for version information and Codec2 selection.

## What was tested

The phone reports platform SDK 37, vendor SDK 36, board API 202504 and AIDL Codec2. Two disposable ARM64 AOSP emulators cover the individual platform and vendor versions. Neither reproduces the phone's combination. Both used ordinary shell processes without modifying system images, service declarations or security settings.

The [native client](client.cpp) uses the system's libcodec2_client.so. It enumerates store names, lists component traits and requests interfaces for a known AAC decoder and the Xiaomi E-AC-3 decoder. The same test executable ran in a fresh process for each trial. This matters because the Android 17 client caches [declared store names](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/client/client.cpp#2752) and [component traits](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/client/client.cpp#3050). The internal __ApexCodecs__ entry on SDK 37 is a platform codec provider, not an additional Xiaomi service.

| Test | Observation |
|---|---|
| [Stock Android 17](../evidence/client/stock.txt) | 41 traits. AAC interface created. Dolby absent. |
| [Android 17 mixed libraries](../evidence/client/experiment.txt) | Both processes failed during dynamic linking. Resolving dependency filenames was insufficient to satisfy the required function signatures. |
| [Further Android 17 trials](../evidence/client/mixed.txt) | Different sets of platform and vendor dependencies failed on graphics or metadata symbols. [The platform Codec2 variant](../evidence/client/bridge.txt) lacked the older block pool constructor signature. |
| [Android 16 with SDK 36 libraries](../evidence/client/sdk36.txt) | Both executables reached service registration. The client reported 38 traits before and during each attempt. AAC succeeded and Dolby was absent in all three runs. |

HyperOS 3 chose HIDL on the Android 16 emulator and reported that default9 was absent from its VINTF manifest. HyperOS 4 selected AIDL and Android rejected registration of vendor0_software from the shell process. Both processes remained alive until the four-second timeout. Exit 124 is that timeout. Registration errors were recorded independently in Android logs. Neither made a successful remote Dolby call. The HIDL result does not predict the HyperOS 3 AIDL path on ColorOS.

## Repeating the client check

Use the [lab's C2 headers and NDK](README.md) and the system's libcodec2_client.so and libc++.so in the input directory. Run `bash runtime/build-client.sh "$LAB"` from the repository. The small declaration subset follows the [Android 17 platform header](https://android.googlesource.com/platform/frameworks/av/+/refs/tags/android-17.0.0_r1/media/codec2/hal/client/include/codec2/hidl/client.h#241). This is a version-specific private platform ABI. Run the client without the donor library path in the disposable environment. Its exit status indicates that the AAC control worked. Read the Dolby result separately.

The SDK 36 evidence identifies the service binaries, their companion libraries and hashes. The trial used the [same two donor store sets](../evidence/store/results.log), followed by the matching service directory, Oppo dependencies, system libraries and software codec APEX libraries. Store enumeration in a separate process must succeed before testing Android MediaCodecList visibility and playback.

## Decision

A temporary shell launch is not a demonstrated installation method. The next informative test needs an authorized engineering build with vendor SDK 36, Android 17 AIDL, a declared and system-started codec service, and matching codec XML. Acceptance requires a fresh client to list the JOC trait and create its interface, then Android MediaCodecList to report the decoder and decode a known sample. Apple Music and Android Auto still require their own playback tests.
