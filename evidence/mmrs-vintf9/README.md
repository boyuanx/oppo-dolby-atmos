# Live Oppo VINTF fragment trial, December 14, 2026

**Magic Mount RS delivered the correct XML and Android parsed it. The running Binder service manager still reported default9 as undeclared.** Tested on CPH2841_17.0.1.200(EX01), SKU canoe, KernelSU daemon 3.3.2, Magic Mount-rs v4.2.1-999, enforcing throughout.

The [offline builder](../../runtime/vintf9_trial.py) verified the exact 280-byte OS3 V1 manifest used in the [isolated control](../registration9/manifest-only/files.log) and packaged only it and module.prop. No executable, scripts, init definitions, codec list or policy changes were part of the test. [Installation log](install.log) and [ZIP digest](zip.sha256).

| Observation (UTC) | Fragment in all three views | Fresh device manifest | Binder declared / live |
|---|---|---|---|
| [18:36:14 baseline](before/views.log) | Absent | [default](before/merged.json) | [No / no](before/stores.log) |
| [18:36:51 after soft reboot](mounted/views.log) | Exact hash | [default, default9](mounted/merged.json) | [No / no](mounted/stores.log) |
| [18:37:00 repeat](repeat/views.log) | Exact hash | [default, default9](repeat/merged.json) | [No / no](repeat/stores.log) |
| [18:37:31 after removal and soft reboot](restored/views.log) | Absent | [default](restored/merged.json) | [No / no](restored/stores.log) |

The fresh [libvintf query](../../runtime/codec_manifest.py) ran Android's vintf dm and fm commands. The [native client](../../runtime/stores.c) independently enumerated declared instances, queried isDeclared and checked service handles without waiting. In stores.log, the two integers are declaration and live handle respectively. Both controls (default and software) passed each time. Framework software remained V2. The device stores reported V1.

[Process comparison](change.json) and [recovery](recovery.json) show zygote64, system_server and audioserver restarting on the same kernel. Service manager PID 1222 and its start time remained unchanged. A privileged observer hashed the file through the shell, PID 1 and service manager root paths. This establishes visibility, not that the processes themselves opened the XML. The [mounted label](removal.log) was vendor_file. The observed difference is consistent with retained manifest state. It does not isolate caching from access checks or caller filtering. The trial never attempted to register a decoder. No service handle was expected with only a manifest.

The [manifest-only emulator](../registration9/manifest-only/query/codecs.log) stalled a codec query. We therefore avoided MediaCodec enumeration while the fragment was present. After removal we verified the trial directory and pending update were absent, the Downloads copy was gone and the three XML views were clear. The original inert marker remained. [Post-test discovery](restored/discovery.json) and [baseline comparison](post-check.json) confirmed unchanged public codec results, including AAC availability and absent JOC.

Replay with `python3 -B -m unittest discover -s runtime`. This checks the recorded evidence without contacting the phone.

## Service manager refresh investigation

The [Oppo manager check](refresh/manager.log) still showed the same PID and the [restored manifest](refresh/current.json). Both help requests returned transaction errors. This establishes no accessible refresh command through those requests. The installed init definition marks the service critical and ties its restart to audio, gatekeeper, main, HAL and early HAL services. A forced restart would introduce a device-wide failure risk. No restart was attempted.

Android 17 [ServiceManager](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/cmds/servicemanager/ServiceManager.cpp#80) queries a process-local [VintfObject](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObject.cpp#108). The [device manifest getter](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObject.cpp#128) supplies APEX lifecycle metadata to the [cache helper](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObjectUtils.h#30). The [Binder interface](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/libs/binder/aidl/android/os/IServiceManager.aidl#70) offers no general manifest reload method. The [phone's merged metadata](refresh/apex-association.log) associates only the framework software store with an updatable package. This does not establish a vendor store update route.

The [host replay](../../runtime/replay_manifest_cache.py) compiled the unmodified Android 17 cache helper against substitute logging and type definitions, using the four observed device instance lists as the fetch results. With unchanged cache input the retained object fetched once. A new object saw default9 during the two mounted phases. The [output](refresh/cache.log) matches Binder's observed device instances. This tests a possible explanation. It does not measure the Oppo's internal cache, OEM modifications, or the actual lifecycle metadata during the trial.

[Caller filtering](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/cmds/servicemanager/ServiceManager.cpp#708) is another consideration. All three [Codec2 name labels](refresh/labels.log) matched and both stock stores were visible to the same caller. No relevant manager messages were retained in the accessible log buffers. There is no conclusive record of the daemon reading or rejecting this fragment.

To replay, download the four linked Android 17 files as plain text into one folder, verify [the hashes](refresh/android17.sha256), then run `python3 -B runtime/replay_manifest_cache.py SOURCE_FOLDER`. The replay does not connect to a device.
