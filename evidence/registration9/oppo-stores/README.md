# Oppo codec routes on CPH2841_17.0.1.200(EX01)

**Apple Music 7.0.3 cannot use Dolby Atmos through the tested stock decoder or direct speaker paths.** The late XML mount and KernelSU soft reboot also failed to add a declared store. This is a result for the measured configuration. It cannot exclude other firmware, vendor integration, different app versions or an external playback route.

Two ordinary ADB shell processes ran the [native client](../../../runtime/client.cpp) with `--list`. The [first inventory](traits.log) and [repeat](repeat.log) agreed after sorting. No aliases were returned.

| Provider | Audio | Video | Image |
|---|---:|---:|---:|
| default | 0 | 27 | 1 |
| software | 17 | 18 | 0 |
| __ApexCodecs__ (internal provider) | 2 | 0 | 0 |

All three Dolby entries report video/dolby-vision. In a separate process the same client with no arguments [requested interfaces by name](interface.log). It obtained c2.android.aac.decoder and failed to obtain c2.dolby.eac3.decoder. This checks the donor name independently of MIME matching. It does not rule out undocumented private implementations.

[Public playback queries](current.json) also resolved AAC and returned no 48 kHz stereo JOC decoder or direct JOC support on speaker. The queries used the ordinary shell and did not request a protected stream. Temporary probes were removed.

The existing [Codec2 store interface](https://android.googlesource.com/platform/hardware/interfaces/+/refs/heads/android17-release/media/c2/aidl/android/hardware/media/c2/IComponentStore.aidl) provides enumeration and creation with no standard method to add a factory to a running store. No documented vendor facility to do so was identified. The [late mount](../../mmrs-vintf9/README.md) and [APEX audit](../oppo-apex/README.md) cover the separate-store path. A firmware integration could add a real factory to an existing store or provide a properly declared and launched new one. Either requires verifying discovery and playback afterward.

The intended end-to-end test still requires Apple Music to expose Atmos, stream a known Atmos track with a subscription, and play through the intended output. Neither stereo fixture output nor a settings toggle establishes that result.

## Apple Music 7.0.3 and legacy aliases, December 14, 2026

On the same Oppo build I opened the installed Apple Music app and inspected visible Settings labels using UI Automator. The Audio section contained Audio Quality, Crossfade, Equalizer and Sound Check before Download Options. Audio Quality offered Lossless Audio and streaming and download quality options. No Atmos control appeared in Audio, Audio Quality or the Downloads view. I backed out to Library without changing any setting or starting playback. This checks the app UI directly. It does not measure stream selection. No account data or UI dumps were saved.

The [unfiltered format inventory](all-audio.log) from [AudioInventory.java](../../../runtime/AudioInventory.java) covers all advertised Android audio decoder entries, including aliases, without a sample rate or channel constraint. It returned 23 entries for 11 MIME types. All ten OMX names resolve to Codec2 names. No AC-3, E-AC-3, JOC or AC-4 was advertised. The temporary shell probe was removed.

[Android's vendor extension documentation](https://source.android.com/docs/core/media/updatable-media) distinguishes extractor plugins from codec services. An extractor cannot provide the missing decoder. A vendor codec APEX needs a service that loads its components. No supported app installation or late file mount was found that supplies those prerequisites on this build. This closes the documented on-device routes considered here. A different firmware or external playback route would require its own validation.
