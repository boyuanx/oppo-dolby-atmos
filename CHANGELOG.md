# Changelog

[Earlier development and device tests](docs/PROGRESS.md)

## 1.5.2 (2026-12-23)

- Fixed a BusyBox parsing error that could leave the Dolby decoder unmounted at startup while Studio reported `spatial-active`.
- Rebuild and install combined module 0.30 with the [1.5.2 builder](module/README.md#build-the-module-zip). It includes decoder 1.5, Studio EQ 0.26 and bt14. Keep the existing signed Studio 1.5.0 APK.

[ColorOS 17.0.2 recovery tests](product/effect/LAB.md#combined-module-030) confirmed Android decoder discovery, reference AAC and Atmos decoding, and the Spatial Audio setting in Apple Music 7.1.0.

## 1.5.1 (2026-12-23)

- Build combined module 0.29 with `python3 build_modules.py /path/to/rom.zip`. The [offline builder](module/README.md#build-the-module-zip) needs only the donor ROM. The installer generates the codec XML from the phone’s active software codec APEX.
- Decoder 1.4 and Studio now accept CPH2841 and PMA110 on ColorOS 17.x. Both models use the same interface and recovery checks.
- The signed Studio 1.5.0 APK (version code 75), Studio EQ 0.26 and bt14 are unchanged. If you already have Studio 1.5.0, update only the module.

[CPH2841 phone tests](product/effect/LAB.md#combined-module-029) confirmed AAC and Atmos decoding, stereo and 7.1.4 EQ, and repeat activation without a reboot.

## 1.5.0 (2026-12-23)

- Install Studio 1.5.0 (version code 75) before activating combined module 0.28 with decoder 1.3, Studio EQ 0.26 and bt14.
- On CPH2841 running ColorOS 17.x, the module checks codec and audio interfaces across APEX versions. It preserves existing codec declarations and verifies effect overlays against the files present at activation.
- Studio reads feature flags from new adapters and recognizes older adapters by their file hashes.
- Meter bars and speaker glow use the same 65 ms smoothing as live EQ. Peak markers respond immediately.
- The default Dolby profile is now called **Standard**.

[Phone tests](product/effect/LAB.md#combined-module-028) confirmed AAC and Atmos decoding, stereo and 7.1.4 EQ, and live IEQ and meter updates in Apple Music.

## 1.4.0 (2026-12-23)

- Build one KernelSU ZIP for Dolby decoding, Studio EQ and the bt13 spatializer. One **Action** checks the decoder first and then Studio. Each component keeps its own status and recovery checks.
- Module 0.27 accepts ColorOS 17.x on the OPPO Find X9 Ultra (CPH2841) and requires software codec APEX `372042380` and matching audio files.
- Studio now highlights the active stereo Dolby selection in copper. Tap the selected speaker or LFE again to return to the shared EQ.
- [Phone tests](product/effect/LAB.md#combined-module-027) confirmed AAC and Atmos decoding and stereo and 7.1.4 EQ after a live module update.
- Install Studio separately (version code 74). The [1.4.0 offline builder](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.4.0/module/README.md) produces module 0.27 with decoder 1.2 and Studio EQ 0.26.

## 1.3.0 (2026-12-22)

- Fixed a possible audio hang after an invalid sample or a stalled spatializer. Studio now folds the 7.1.4 signal to stereo and keeps playing.
- EQ changes are heard while you drag. Selecting stereo upmix or Intelligent EQ no longer waits for the second renderer to load.
- Fixed a short silence when headphones move from direct stereo to Dolby and uneven bass from the upmix limiter.
- With **Manage system audio** enabled, Studio refreshes a stuck Atmos route once.
- A slow first response from the root helper no longer appears as missing KernelSU access. EQ also resumes after an app update.
- Studio checks playback less often while nothing changes. Headroom stays correct while 7.1.4 playback is paused.
- Added 0.1 dB steps for screen readers, on the slider and the graph.
- Module activation recovers from an interrupted attempt, reports `stale-overlay` after an update without rollback, and shows `reboot-required` when rollback fails.
- Install the signed app (version code 73) before activating Studio module 0.26 with bt13. Studio supports bt12. The 1.3.0 offline kit builds two module ZIPs. Keep your working decoder and follow the [1.3.0 upgrade instructions](https://github.com/boyuanx/oppo-dolby-atmos/blob/aba85d520cc43ac0e60b2498ecc216f93dc5658a/module/README.md#upgrading-studio).

## 1.2.1 (2026-12-22)

- Fixed a case where stereo playback stayed on the ordinary headphone mixer even with Spatial Audio enabled, leaving Dolby Mobile Intelligent EQ or Dolby Atmos upmix unavailable.
- With **Settings → Manage system audio** enabled, Studio waits at least two seconds for the same track to reach the spatializer. If it stays on the mixer, Studio briefly switches Spatial Audio off and back on. Playback may pause momentarily. If the route still fails, Studio keeps the fallback without repeatedly interrupting audio.
- This is an app-only update (version code 72). Install the signed APK over 1.2.0 and keep your existing decoder and Studio bt12 module.

## 1.2.0 (2026-12-21)

- Dolby Mobile now applies Intelligent EQ before Surround and Bass on supported headphone routes. The manual stereo EQ, Dolby Atmos upmix and native 7.1.4 paths retain their processing order.
- Fixed the volume drop when enabling Dolby Mobile. Bass uses its full strength with peak protection. Start at Bass 0 and raise it gradually, especially on bass-heavy tracks.
- **Settings → Battery optimization** shows Android’s optimization status, warns about background restrictions and links to battery settings and Studio app info. On ColorOS, also check **Allow background activity** manually.
- Install the signed app (version code 71) before activating Studio module 0.25 with bt12. Studio supports bt11 with its original processing order. Keep your working decoder and follow the [1.2.0 upgrade instructions](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.2.0/module/README.md#upgrading-studio).
- Mobile IEQ can also process other stereo sounds sharing the headphone output.

## 1.1.0 (2026-12-21)

- The offline builder generates the decoder and Studio bt11 KernelSU ZIPs together from the matching Xiaomi.eu ROM and original OPPO codec XML. See the [1.1.0 installation guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.1.0/module/README.md).
- Choose Off, Dolby Mobile or Dolby Atmos for headphone stereo playback. Studio shows **Upmixed to 5.1.2** when the renderer confirms processing. Native Atmos retains its 7.1.4 controls.
- Dolby Mobile and the upmixer share stereo Intelligent EQ. Native Atmos remembers IEQ separately. Settings → Learn More explains each mode.
- Fixed delayed EQ recovery when meter reads fail before the helper exits and when stereo IEQ switches to or from a manual curve.
- Update the app (version code 70) before activating Studio module 0.22 with bt11. The decoder is unchanged. Use bt11 for stereo IEQ and upmix. The bt10 adapter supports native Atmos.

## 1.0.1 (2026-12-21)

- Studio now detects when the root helper exits unexpectedly and restarts it without requiring you to reopen the app.
- During recovery, Studio tries to reuse the active EQ after checking the playback session, effect ownership and DSP activity. Studio retries a rejected attachment once immediately and creates a new effect if needed.
- Existing 1.0.0 installations only need the app update (version code 69). The modules are unchanged.

## 1.0.0 (2026-12-20)

Studio 1.0.0 uses Android version code 68. The decoder and Studio modules have separate version numbers.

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

Live EQ requires the [bt10 adapter](product/effect/studio_module/README.md). Update the [Studio app](companion/README.md) before activating bt10. Check the [1.0.0 firmware and root requirements](https://github.com/boyuanx/oppo-dolby-atmos/tree/v1.0.0#before-you-install).
