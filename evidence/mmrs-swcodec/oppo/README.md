# Oppo software APEX trial · December 14, 2026

The active APEX accepted an inert file through Magic Mount RS after temporary root. The same media.swcodec PID survived both KernelSU soft reboots. Delivery alone does not demonstrate that the running service loads new libraries.

| Observation | system_server | media.swcodec | Marker views | Child mounts |
|---|---:|---:|---:|---:|
| [Before](baseline.log) |19099|31356|0/3|0|
| [First soft reboot](mounted.log) |13929|31356|3/3|15|
| [Second soft reboot](restored.log) |26209|31356|0/3|0|

The only new module contained module.prop and system/apex/com.android.media.swcodec/etc/atmos_sw_marker.txt. The ZIP SHA-256 was a06acc09ffa26f4bac5e7aaab4454ff3f6f758cc504487549af08c44d74ea840. The installer reported same-file copy warnings for vendor, product and system_ext. It completed successfully and both staged files matched their expected hashes. No competing system/apex module paths, pending updates or custom MMRS Lua files were detected. The trial temporarily changed partitions from [] to ["apex"] with the original config preserved, then uninstalled the test module and restored the original before the second reboot. ADB disconnected briefly during both reboots.

Each snapshot hashes the sorted sha256sum records of all regular files under the active APEX excluding the marker filename, relative to that root. All nine digests match. Observations were made as root using /proc/self/root, /proc/1/root and the codec process root. This verifies filesystem visibility only. The marker was 36 bytes and had system_file context. The original vendor marker was preserved. The [final check](stock.log) includes a shell access denial followed by a successful privileged metadata check. No phone codec, security policy or DRM changes were made.

## Deployment limits

The [emulator label check](../labels.log) privately mounted the 104-file [previously tested lab product](../../oppo-software-lab/README.md) via the matching MMRS executable. In this test, ordinary copies under /data/adb retained adb_data_file labels through the mount. The stock executable has mediaswcodec_exec and the AAC library has system_lib_file on the phone. The emulator lacks KernelSU's installer and reported the same nonzero mount status as the earlier marker test. This experiment does not establish which labels a phone installer would assign. No attempt was made to launch the mismatched files. The init view stayed stock, cleanup succeeded and the ephemeral emulator exited.

Before considering live decoder deployment, validate installer metadata against stock on a disposable system, demonstrate init startup and recovery under enforcing policy, and test discovery after a controlled service reload. The previous public emulator playback used an SDK-only build and local ClearKey. Apple Music and spatial rendering remain unverified.
