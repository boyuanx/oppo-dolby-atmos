# Changelog

This changelog starts with Studio 1.0.0. Earlier development and device tests are recorded in [PROGRESS.md](PROGRESS.md).

## 1.5.0 (2026-12-23)

- Install Studio 1.5.0 (version code 75) before activating combined module 0.28 with decoder 1.3, Studio EQ 0.26 and bt14.

- Check active codec and audio interfaces on CPH2841 ColorOS 17.x. Preserve the phone’s existing codec declarations and verify effect overlays against the files present at activation.
- Detect new adapter features through a versioned capability record. The updated app still recognizes older adapters.
- Smooth meter bars and speaker glow with the 65 ms response used by live EQ. Peak markers still respond immediately.
- Rename the default Dolby profile to **Standard**. Saved choices and audio processing are unchanged.

The [phone tests](product/effect/LAB.md#combined-module-028) verified AAC and Atmos decoding, stereo and 7.1.4 EQ, and live IEQ and meter movement in Apple Music without rebooting.

## 1.4.0 (2026-12-23)

- Build one KernelSU ZIP for Dolby decoding, Studio EQ and the bt13 spatializer. One **Action** checks the decoder first and then Studio. Each component keeps its own status and recovery checks.
- The OPPO Find X9 Ultra (CPH2841) version check now accepts ColorOS 17.x. The codec APEX and audio files must still match. Only 17.0.1.200(EX01) was tested.
- Studio now highlights the active stereo Dolby selection in copper. Tap the selected speaker or LFE again to return to the shared EQ. This frees up the space used by **All channels**.
- [Phone tests](product/effect/LAB.md#combined-module-027) passed for AAC, Atmos decoding and silent stereo and 7.1.4 EQ after a live module update. Automatic activation after reboot remains untested.
- Install Studio separately (version code 74). The [offline builder](module/README.md) produces module 0.27 with decoder 1.2 and Studio EQ 0.26.

## 1.3.0 (2026-12-22)

- Fixed a possible audio hang after an invalid sample or a stalled spatializer. Studio now folds the 7.1.4 signal to stereo and keeps playing.
- EQ changes are heard while you drag. Selecting stereo upmix or Intelligent EQ no longer waits for the second renderer to load.
- Fixed a short silence when headphones move from direct stereo to Dolby and uneven bass from the upmix limiter.
- Studio refreshes a stuck Atmos route once, only with **Manage system audio** on, instead of every 15 seconds.
- A slow first response from the root helper no longer appears as missing KernelSU access. EQ also resumes after an app update.
- Studio checks playback less often while nothing changes. Headroom stays correct while 7.1.4 playback is paused.
- Added 0.1 dB steps for screen readers, on the slider and the graph.
- Module activation recovers from an interrupted attempt, reports `stale-overlay` after an update without rollback, and shows `reboot-required` when rollback fails.
- Install the signed app (version code 73) before activating Studio module 0.26 with bt13. The app still supports bt12. The published 1.3.0 offline kit builds two module ZIPs. Keep your working decoder and follow the [1.3.0 upgrade instructions](https://github.com/boyuanx/oppo-dolby-atmos/blob/aba85d520cc43ac0e60b2498ecc216f93dc5658a/module/README.md#upgrading-studio).

## 1.2.1 (2026-12-22)

- Fixed a case where stereo playback stayed on the ordinary headphone mixer even with Spatial Audio enabled, leaving Dolby Mobile Intelligent EQ or Dolby Atmos upmix unavailable.
- With **Settings → Manage system audio** enabled, Studio waits at least two seconds for the same track to reach the spatializer. If it stays on the mixer, Studio briefly switches Spatial Audio off and back on. Playback may pause momentarily. If the route still fails, Studio keeps the fallback without repeatedly interrupting audio.
- This is an app-only update (version code 72). Install the signed APK over 1.2.0 and keep your existing decoder and Studio bt12 module.

## 1.2.0 (2026-12-21)

- Dolby Mobile now applies Intelligent EQ before Surround and Bass on supported headphone routes. The manual stereo EQ, Dolby Atmos upmix and native 7.1.4 paths retain their processing order.
- Fixed the volume drop when enabling Dolby Mobile. Bass uses its full strength with peak protection. Start at Bass 0 and raise it gradually, especially on bass-heavy tracks.
- **Settings → Battery optimization** shows Android’s optimization status, warns about background restrictions and links to battery settings and Studio app info. On ColorOS, also check **Allow background activity** manually.
- Install the signed app (version code 71) before activating Studio module 0.25 with bt12. The app still supports bt11 with the previous processing order. Keep your working decoder and follow the [1.2.0 upgrade instructions](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.2.0/module/README.md#upgrading-studio).
- With Mobile IEQ on, other stereo sounds playing at the same time may also receive Mobile processing on the shared headphone output.

## 1.1.0 (2026-12-21)

- The offline builder generates the decoder and Studio bt11 KernelSU ZIPs together from the matching Xiaomi.eu ROM and original OPPO codec XML. See the [1.1.0 installation guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.1.0/module/README.md).
- Choose Off, Dolby Mobile or Dolby Atmos for headphone stereo playback. Studio shows **Upmixed to 5.1.2** when the renderer confirms processing. Native Atmos retains its 7.1.4 controls.
- Dolby Mobile and the upmixer share stereo Intelligent EQ. Native Atmos remembers IEQ separately. Settings → Learn More explains each mode.
- Fixed delayed EQ recovery when meter reads fail before the helper exits and when stereo IEQ switches to or from a manual curve.
- Update the app (version code 70) before activating Studio module 0.22 with bt11. The decoder is unchanged. The previous bt10 adapter retains native Atmos support but lacks stereo IEQ and upmix.

## 1.0.1 (2026-12-21)

- Studio now detects when the root helper exits unexpectedly and restarts it without requiring you to reopen the app.
- During recovery, Studio tries to reuse the active EQ after checking the playback session, effect ownership and DSP activity. It retries a rejected attachment once immediately and can still create a fresh effect.
- Existing 1.0.0 installations only need the app update (version code 69). The modules are unchanged.

## 1.0.0 (2026-12-20)

Studio 1.0.0 establishes the current feature set as the baseline for future releases. The Android app uses version code 68. The decoder and Studio modules keep their own versions.

### Licensing

- Licensed the original source code under MPL 2.0. Read the license and third-party notices offline in **Settings → About → Open source licenses**.

### Listening and presets

- Studio switches between stereo and Dolby Atmos settings as tracks change. Headphones and the phone speaker keep separate settings.
- Choose a 5, 10 or 31-band EQ with automatic headroom. Save presets and share them as JSON.
- Adjust Surround and Bass for stereo, or tune individual channels in a 7.1.4 mix.
- For Atmos playback, choose Dolby Intelligent EQ (IEQ), Surround boost and Volume leveler. Include LFE is available on the built-in speakers.

### Live views

- The speaker map shows levels and held peaks for the 12 channels entering the spatializer.
- With IEQ enabled, the graph shows Dolby’s combined adjustments across 20 frequency bands. The scale adapts as the music changes. The curve fades to zero on pause and rises again on resume.

### Settings

- Low power reduces animation and refreshes the live displays less often. It is off by default and leaves audio processing unchanged.
- Learn more explains IEQ, Dolby processing and the speaker map. Diagnostics shows the decoder, spatializer, EQ, active stream and output route.

### Compatibility

Live EQ requires the [bt10 adapter](product/effect/studio_module/README.md). Update the [Studio app](companion/README.md) before activating bt10. See the [tested configuration](README.md#before-you-install) for firmware and root requirements.
