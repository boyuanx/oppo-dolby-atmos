# Can default9 start after the Oppo soft reboot?

[Live Oppo manifest trial](../../evidence/mmrs-vintf9/README.md) found V1 default9 in fresh VINTF output after Magic Mount RS and soft reboot. Binder still reported it undeclared. The test module was removed and the baseline restored.

**The live Oppo is missing the declaration needed to register this V1 service.** A service that Android already knows about can start later. We demonstrated that distinction with four new disposable Android 17 ARM64 products.

## Physical Oppo after the marker experiment

The [fresh Binder and codec query](../../evidence/registration9/oppo.json) ran after the [KernelSU soft reboot](DEFAULT9.md#live-oppo-test-on-december-14-2026). It observed the same kernel and service manager as the marker check. The shell listed only default and software. Both returned live handles. The default9 declaration query and handle lookup both returned false. The AAC control succeeded and the JOC lookup returned null. The earlier marker contained no startup declarations, so this is a baseline, not an experiment with a late VINTF fragment.

The [current product capture](../../evidence/registration9/target.json) and [preflight](../../evidence/registration9/live-preflight.json) confirm the distinction between a compatibility matrix allowing the instance name and the device declaring the service. The service label exists. The expected init definition, device manifest fragment, codec include and launcher-specific media sandbox file are absent. The existing platform has its own codec policies. Their compatibility with this executable is unverified.

The [launcher](../aidl_service.cpp) checks the declaration before creating its store. Android 17 [servicemanager](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/cmds/servicemanager/ServiceManager.cpp#539) also checks declarations for VINTF-stable services. The [service manager interface](https://android.googlesource.com/platform/frameworks/native/+/refs/heads/android17-release/libs/binder/aidl/android/os/IServiceManager.aidl#70) exposes no general operation to reload a mounted vendor fragment. [libvintf](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObject.cpp#128) can refresh its cache based on [APEX metadata](https://android.googlesource.com/platform/system/libvintf/+/refs/heads/android17-release/VintfObjectUtils.h#30). Process continuity alone cannot prove the cache stayed unchanged. We found no supported mechanism in this workflow that causes both init and servicemanager to import new vendor definitions.

## Controlled startup experiments

Every image used the same pinned V1 executable, libraries, codec XML and service label. Only the listed startup inputs varied among the staged files. Lab images have separate signing material. The kernel times below are seconds since emulator boot.

| Startup configuration | Declared | Live | Result |
| --- | --- | --- | --- |
| [Init only](../../evidence/registration9/init-only/startup.log) | No | No | Launcher repeatedly exited with status 2 at the declaration check. AAC worked. JOC was absent. |
| [Manifest only](../../evidence/registration9/manifest-only/startup.log) | Yes | No | Android requested the interface but init lacked a matching service. The [codec query](../../evidence/registration9/manifest-only/query/codecs.log) timed out after 20 seconds. No codec result can be inferred. |
| [Start at boot completion](../../evidence/registration9/delayed/startup.log) | Yes | Yes | The list generator requested the service before the 11.71 s start. Both stock and Dolby services later received SIGSYS and restarted. Cause unresolved. [Playback](../../evidence/registration9/delayed/ck-full/) passed after recovery. |
| [Start on interface request](../../evidence/registration9/demand/startup.log) | Yes | Yes | Android requested default9 at 9.11 s. Init launched the service and VINTF lookup succeeded at 9.18 s. [JOC discovery](../../evidence/registration9/demand/query/codecs.log) and both [short](../../evidence/registration9/demand/ck-short/) and [75.552-second](../../evidence/registration9/demand/ck-full/) ClearKey playback passed by name and MIME. PID 966 remained the service throughout both runs. |

Both positive products had the init definition and VINTF fragment present from cold boot. On-demand startup is preferable here because it served the first codec-list request. It does not defer installation of the declarations. The service remains running after launch. The experiment did not test automatic shutdown. The delayed full playback runner changed while running, so its native checks and acceptance step were resumed using the saved app results.

## Product candidate and reproduction

Use the [OS3 source staging command](../README.md#android-17-source-launcher-for-the-os3-store) with the additional flag `--on-demand`. This adds the same two init options as the demand lab to the verified donor service definition. The validator checks both the original donor digest and the exact suffix. The candidate preserves the donor service path and identity. Goldfish uses its own service path and account. All [nine prebuilt libraries](../../evidence/registration9/source-elf.log) passed the offline Android 17 ELF checks against the Oppo snapshot. The staged source still requires a compatible OEM product build, its media sandbox, VINTF validation and hardware testing. It is not an installable KernelSU ZIP.

For lab reproduction use the [default9 build](DEFAULT9.md#reproduce-in-the-isolated-lab) with OUT set to LAB/reg9/MODE and append `--experiment MODE` to vendor.py. Use a fresh AVD for each mode. The names in table order are AtmosReginitonly, AtmosRegmanifestonly, AtmosRegdelayed and AtmosRegdemand, with ports 5602, 5604, 5600 and 5606. Run from the repo root with MODE set to init-only, manifest-only, delayed or demand.

```sh
bash runtime/build-discovery.sh "$LAB/reg9/probes"
bash product/isolated/check_registration.sh "$MODE" "$LAB" "$OUT/query"
# On the demand AVD after the query, with a fresh app installation
DEMAND_IMAGE="$LAB/reg9/demand/custom" bash product/isolated/verify.sh "$LAB" "$COMMON" "$LAB/reg9/demand/ck-full" --clearkey --full
```

Use DELAYED_IMAGE for the delayed variant. The manifest-only timeout returns 124. Keep these experiments off the phone, since a missing service can stall unrelated codec queries. Replay the archived checks with `python3 -B -m unittest discover -s product/isolated`.

## Oppo service identity and merged-manifest check

A subsequent experiment used the exact staged on-demand init and VINTF files. The [installed hashes and process](../../evidence/registration9/canoe/query/identity.log) match the [image inputs](../../evidence/registration9/canoe/files.log). The executable was installed at the donor path recognized by the Oppo. The [startup trace](../../evidence/registration9/canoe/startup.log) shows Android starting vendor-dolby-media-c2-hal on demand under UID 1046 in the mediacodec domain. The process retained PID 952 through the [short ClearKey checks](../../evidence/registration9/canoe/ck-short/) by name and MIME. The lab still [denied a Dolby management service lookup](../../evidence/registration9/canoe/dms.log). JOC stereo decoding worked without this service. The result says nothing about spatial rendering.

The image stages the [Oppo versions](../../evidence/registration9/target-libraries.log) of libion and libavservices_minijail in the launcher's private directory. This checks the installed inputs. No loaded-library trace was collected. The test retains the standard Android 17 Goldfish media sandbox, Goldfish stock V2 store, private library path and lab launcher. The actual phone's vendor policies have different paths. Policy compatibility and a native Oppo product build remain unverified.

[The fresh phone report](../../evidence/registration9/oppo-manifest.json) from Android's built-in vintf dm and vintf fm commands shows only device default V1 and framework software V2. The [emulator report](../../evidence/registration9/canoe/query/manifest.log) includes default9 V1 alongside device default V2 and framework software V2. Both agree with Binder. A stale service-manager view alone cannot account for the phone's result. That baseline preceded the live fragment trial linked above.

Run `python3 -B runtime/codec_manifest.py --serial "$SERIAL"` for a fresh read-only comparison. To reproduce the positive lab, use MODE=canoe, the verified on-demand source stage for vendor.py, and the prior default9 launcher build. Put the two pinned Oppo libraries in LAB/reg9/target/lib64. Use AtmosRegcanoe on port 5608 and CANOE_IMAGE for verify.sh with --clearkey. Only the short fixture was run on this variant.
