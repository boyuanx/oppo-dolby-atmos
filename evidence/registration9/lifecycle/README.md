# A VINTF reload in the original service manager

**Confirmed on two disposable Android 17 ARM64 emulators.** A signed rebootless APEX update after the late vendor mount caused the original service manager to reread VINTF. Both [the first log](manager.log) and [independent repeat](confirm/manager.log) explicitly report the device manifest reload. PID and process start ticks remained 277/158 and 256/171 respectively. Each run retained its original kernel, system_server, zygote64, audioserver and vold.

| Trial | Result |
|---|---|
| [Late mount alone](../reload/refresh/late/stores.log) | Fresh libvintf saw V1 default9. Binder still omitted it more than 150 seconds after mounting. This control used the prior image without the test package. |
| [Mount then update](updated/stores.log) | Binder listed default9. No live store until a client requested it. |
| [Same order on a clean AVD](confirm/updated/stores.log) | Same transition. |
| [Update then mount](reverse/manager.log) | The manager reloaded before the fragment appeared. [Fresh VINTF](reverse/mounted/dm.json) saw default9 afterward, but [Binder](reverse/final/stores.log) did not. |

## Declaration, service availability and playback

The [first client](first-client.log) could not discover JOC immediately after the reload. A [bounded on-demand request](../../../product/isolated/request_store.c) obtained a live [AIDL V1 handle](request.log). The [native client](native.log) verified Dolby ownership and matched reference PCM. MediaCodec still returned null in a fresh probe process. After restarting only the separate [mediaserver process](media.log), public JOC discovery succeeded.

In the repeat, [public discovery](confirm/first-client.log) was also initially negative. We omitted the explicit on-demand request and restarted only mediaserver. The [codec list generator](confirm/manager.log) requested the new store and the [short ClearKey fixture](confirm/ck-short/) passed by name and MIME. This identifies one working path. It does not establish that restarting mediaserver is the only way to refresh public discovery.

The [full-length run](ck-full/) passed by name and MIME. Each consumed 2,361 locally encrypted access units from the 75.552-second fixture, matching the clear PCM reference. [Final health checks](health.log) and [process state](final/state.log) confirmed a live V1 handle and responsive storage more than four minutes after the update. Direct JOC playback remained unavailable. The [earlier fixture limitations](../../../product/isolated/V1.md) still apply, including stereo output and a 3,457-frame shortfall.

## Scope and controls

The [image builder](../../../product/isolated/vendor.py) uses the prior reload design. The executable, on-demand init service, labels, sandbox and codec XML were present at boot. The verified V1 fragment was mounted after boot over a valid empty placeholder. This models late file visibility. KernelSU and Magic Mount RS were absent from the emulators.

The [package builder](../../../product/isolated/lifecycle_apex.py) created a dedicated preinstalled APEX and a second version using temporary matching lab signing identities. The package contained only metadata, no executable code, services, permissions or VINTF declaration. [Package digests](packages.sha256) identify these specific builds. Both versions declared rebootless update support. Android accepted a normal non-staged package update. No OEM package was changed, no APEX metadata was manually edited and no system security setting was disabled.

Android documents [rebootless updates](https://source.android.com/docs/core/ota/apex#install-an-apex). In Android 17, [libvintf](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObject.cpp#128) uses APEX metadata when checking manifest freshness. The [real Oppo trial](../../mmrs-vintf9/README.md) mounted only the XML. The phone lacks this lab package and the preinstalled service. These results do not establish an available Oppo update path, licensed playback or spatial output.

An initial AVD process exited during startup. An earlier package build failed the platform's sector alignment check. The recorded positive and reverse runs used new AVDs with the same corrected, aligned image. Replay the captured evidence with `python3 -B -m unittest discover -s product/isolated`. No phone is required.
