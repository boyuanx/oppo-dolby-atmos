# Can the existing software store accept Xiaomi JOC?

**Adding files through Magic Mount RS and performing the usual KernelSU soft reboot is insufficient on CPH2841_17.0.1.200(EX01).** A private instance of the Oppo store implementation decoded JOC when explicitly given an expanded list of factories. The stock constructor rejected the same decoder even when the library was already loaded. No default9 service was used.

## Phone evidence

The [live Binder PID and file hashes](phone.log) tie the software service to media.swcodec (both PID 31356) and identify the active APEX libraries used in the experiment. The earlier soft reboot kept the same process and start time of 2051494 ticks [before](../mmrs-vintf9/before/snapshot.json), [after mounting](../mmrs-vintf9/mounted/snapshot.json) and [after cleanup](../mmrs-vintf9/restored/snapshot.json). That experiment mounted vendor XML only. It did not test an APEX overlay. ADB could read the libraries and init configuration. It denied access to the service executable, so the service startup analysis uses AOSP source. No phone files or settings were changed in this investigation.

## Controlled comparison

The [client](../../runtime/software_store.cpp) ran as an ordinary shell process in a disposable stock Android 17 ARM64 emulator with SELinux enforcing. The [combined inputs](combined.sha256) contain the Oppo APEX platform library, AAC decoder and common library, plus HyperOS 3 DD+ and its supporting files. Other standard factories came from the emulator. The decoder and XML were present in the private library directory before the combined process started. No system XML was replaced or claimed to have been parsed.

| Condition | Observation |
|---|---|
| [Stock constructor without donor](baseline.log) | 36 entries, AAC present, Dolby interface returned C2_NOT_FOUND |
| [Same constructor with donor present](combined.log) | Same result |
| [Fresh process with DD+ factory loaded first](load-first.log) | Same result even after resolving CreateCodec2Factory |
| [Separate test store with explicit callbacks](combined.log) | 37 entries. The complete private baseline by name and MIME plus c2.dolby.eac3.decoder for audio/eac3-joc |
| [Independent system client before](stock.log) and [after](after.log) | 41 emulator traits, AAC available, Dolby unavailable |

The private baseline includes all 35 name and MIME pairs under the [Oppo's live software owner](../registration9/oppo-stores/traits.log) plus c2.android.xheaac.encoder. Comparing traits does not test every codec. The test-only constructor received callbacks for the [36 library names](factories.txt) extracted from the Oppo library plus DD+. The subsequent platform-again result is a cached control. The load-first process separately tested a fresh constructor.

The [first attempt](first.log) lacked libcodec2_store_dolby.so, a dependency of the donor decoder. Adding it resolved the load failure without registering the donor service. The [short test](second.log), [full donor-common run](full.log), [Oppo-common run](common.log) and [combined run](combined.log) succeeded. The combined run recorded loaded paths. After another emulator boot a temporary library had zero length. All inputs were restaged and checked against the same hashes before the [repeat](repeat.log). Both [combined](after.log) and [repeat](repeat-health.log) matched the [reference PCM hash](../store/results.log) across 2,361 input frames and 14,492,156 output bytes. The 75.552-second clear input yielded stereo PCM with the previously observed 3,457-frame shortfall. No Apple Music, DRM or spatial playback was tested.

## Why the result differs

Android 17's [service registration](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/module/codecserviceregistrant/CodecServiceRegistrant.cpp#782) uses the normal platform store. Its [constructor](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/codec2/vndk/C2Store.cpp#1265) specifies library names and loads their factories dynamically. The [test API](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/codec2/vndk/C2Store.cpp#1450) constructs a separate store. It gives no control over the running Binder service. [Codec XML](https://android.googlesource.com/platform/frameworks/av/+/refs/heads/android17-release/media/codec2/sfplugin/Codec2InfoBuilder.cpp#526) describes components to the framework. Android documents [vendor codec integration](https://source.android.com/docs/core/media/updatable-media) separately from automatic extractor discovery.

A build that owns the software service could include the factory in its production list and supply compatible dependencies and codec metadata. This would avoid a second Binder instance. No supported runtime API for changing that list was identified. This experiment establishes private compatibility only. It did not replace or restart the phone's service, modify its APEX, or establish public discovery in a rebuilt service.

Replay the saved comparisons with `python3 -B -m unittest discover -s runtime`. The tests check recorded outputs and do not require a connected phone. Proprietary libraries and audio samples are excluded.
