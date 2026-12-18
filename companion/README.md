# Atmos EQ

Android 13+ panel for the rooted Oppo port. Build with JDK 17, Android SDK 36 and Build Tools 36.0.0.

```sh
bash companion/build.sh
adb install -r build/AtmosEQ.apk
```

For initial setup, open Atmos EQ after gaining temporary root. Grant KernelSU access to `local.audio.atmos`. The helper requires UID 0. Without it, settings remain editable and playback is untouched. Tap **Retry** after restoring root. The app requests neither DUMP nor network access.

Studio resumes playback monitoring after Android sends
`BOOT_COMPLETED` if the EQ switch is on. It starts the foreground service
without opening the panel or reusing a previous audio session. Switching
the EQ off also disables automatic startup. This was verified with the
EQ enabled during a KernelSU soft reboot on the Find X9 Ultra.

## Release build

The default build uses a local debug key. For distribution, use a dedicated signing key kept outside the checkout. Use the same signing identity for every update. A differently signed APK cannot update the local build in place.

```sh
bash companion/build.sh --release /absolute/path/to/keystore alias
```

The signer prompts for passwords or reads `ATMOS_STORE_PASS` and `ATMOS_KEY_PASS` from the environment. Check the printed certificate fingerprint against the intended signer. The script verifies the signature and alignment before writing `build/release/AtmosEQ.apk`.

## Bluetooth headphones

With Studio 0.27.1 and the matching [combined module](../product/effect/studio_module/README.md),
leave Spatial enabled for the A2DP device so Android can offer Apple Music the
multichannel path. Studio follows a single active Apple Music track automatically.

- Stereo keeps EQ and Bass. Surround defaults to off for Bluetooth and has
  its own slider value while playing or paused. While paused the panel follows
  Android’s selected media output. Bass remains shared. Selecting a saved
  stereo preset applies its Surround value to the selected output.
  If Android routes
  stereo through the spatializer, Studio passes the front pair directly.
- 7.1.4 uses a fixed headphone renderer with short interaural delays, head
  shadow and simple elevation filters. It includes LFE and adds no room reverb.
  Dolby profiles and the speaker LFE switch do not tune this renderer.
- Studio does not change the system Spatial preference. The renderer has no
  head tracking or personalized calibration. It assumes headphones even if
  the A2DP destination is a Bluetooth speaker.

The adapter still runs Dolby in parallel for fallback. A 512-frame transition
blends in Studio after detection. There can be a brief period of Dolby processing
at startup. A route change, stop or eight seconds without a refreshed layout
clears or expires the selection. Unexpected non-front samples in direct mode
send the entire block to Dolby and suppress direct mode until the selection
changes or expires. No playback audio is recorded.

## Modes

Basic (5 bands), Advanced (10) and Pro (31) use the same [Atmos EQ Studio session effect](../product/effect/README.md). Switching modes keeps the selected speaker, room and playback effect in place. All three modes reserve headroom for overlapping boosts plus a 1 dB margin. Without the effect, settings remain editable.

Choose a mode beside **Presets**. Tap a speaker or the **LFE** grille. Drag a graph point or tap a frequency and adjust its gain in 0.1 dB steps with the slider. Tap **Channel level** for trim or **All channels** for the shared curve. The shared slider always edits a frequency. Automatic headroom and stored preamp values still apply.

Double-tap a graph point or tap its dB value to reset just that band. On a speaker, this clears the local adjustment and retains the shared gain. The circular arrow resets the whole selected channel.

The dashed line shows the shared settings and the solid line adds the channel adjustment before trim. A dot marks edits and a cross marks mute. Tap **7.1.4** to fold the map. Channel adjustments apply only to decoded spatialized 48 kHz 7.1.4 PCM. The subtitle shows the active playback format. Play a 7.1.4 track to edit individual speakers. Their settings are retained between tracks.

Pro scrolls horizontally. It limits combined shared and channel adjustments to ±15 dB per band and total attenuation to 60 dB per channel. Each mode saves its own curve.

## Spatializer profiles

Tap **Dolby profile** in the channel bar to show **Dynamic**, **Movie**,
**Music** and **Voice**. The popup stays open as you switch profiles,
change Include LFE or clear the selection. Tap outside it or press Back
to close it. The channel bar shows the selected name. The profile can affect
other apps that use the same Dolby spatializer. Audio that bypasses it is
unaffected. EQ presets and band modes
have their own settings. The profile control is available in the main app.

**Include LFE** starts off. With the matching Studio 0.25 adapter, leaving
it off keeps Xiaomi’s speaker behavior. Movie renders the low-frequency
effects channel itself. Dynamic, Music and Voice omit that channel from
the stereo downmix. Switch it on to mix LFE into the front channels for
those three profiles on the built-in speakers. Movie and headphones are
unchanged. The switch is saved separately from the selected profile and
applies while the EQ is running. Update both the module and the app.

Tap **Clear** to remove the saved selection and keep the current
setting on the effect. You can save a profile with the EQ off. Atmos EQ
sends the command only while the EQ is on and a matching Dolby output is
available.

The highlight shows the saved choice. The effect provides no reliable
profile readback. The popup reports when the profile cannot be applied. The helper checks
the effect type, implementation UUID, name, implementor and output. Stock
Oplus receives no profile command. The [speaker tests](../evidence/oppo-live/speaker/README.md)
show how the tuning file affects output and how closely Movie and Music can match.

The [combined module](../product/effect/studio_module/README.md) can
restore the tested effect after KernelSU startup. The companion resumes
the saved setting when monitoring starts and the effect is available.

## Stereo room

The speakers move apart as **Surround** increases. **Bass** lights the woofer center, cone and outer ring in three steps. The room reflects the controls and stays still during playback. Tap **Stereo room** to fold the view.

Tap or drag **Surround** and **Bass** to any of four stops. The leftmost stop disables that effect. Both at zero bypass Dolby Mobile. The shared EQ stays active. Stereo presets save both positions, including zero. They have no effect on 7.1.4.

Dolby Mobile uses the shared EQ. The stereo processor runs at 48 kHz, uses 16-bit samples internally and applies linked peak control before the shared EQ.

## Presets

Stereo and 7.1.4 each remember their own library, band mode, selected preset and unsaved edits. Existing settings are copied to both libraries once on upgrade. Playback selects the matching settings automatically. Between sessions the editor retains the last confirmed layout.

Swipe the bottom row to reach saved presets across all band modes. **Flat** zeros the shared EQ. Tap **+** to name and select a copy of the current settings. A dot beside a preset name marks unsaved edits.

Open **Presets → Save as new** to name a snapshot of the active mode, shared curve, preamp and all 12 channels including trims and mutes. Tap a name to restore it and replace the current settings for its mode. Save any edits you want to keep first.

After editing a saved or loaded preset, choose **Presets → Update · [name]** and confirm. Use **Save as new** to keep both versions. The app remembers the last selected name per mode. Older presets leave the sliders unchanged. Select one and choose **Update** to save the current positions.

**Export all** writes the current layout’s presets to one JSON file. **Import** adds new names to that layout without overwriting existing ones or changing playback. Importing a stereo preset into 7.1.4 drops the two slider values. Each library holds 64 names of up to 40 characters each. Invalid files and imports exceeding capacity are rejected as a whole.

## Playback

Studio 0.26.3 disables the insert on an explicit pause and holds it for
up to five seconds for the same automatically followed AudioTrack. Reuse
requires matching player, session, process, device, attributes and format.
A resume rechecks control and stream configuration and resends settings.
Direct panel sessions and spatialized stereo skip the hold. A stop,
ambiguous ownership, route change or expiry discards the held insert.
See the [phone comparison](../evidence/oppo-live/speaker/reuse.md).

Studio automatically bypasses OplusAudioX during ordinary stereo
playback when the OPPO insert and Studio share a mixer with one active
track. It leaves Atmos, spatialized stereo and an already disabled OPPO
effect alone. No ColorOS preferences are changed. The helper restores
an effect it disabled on pause, stop, session change or normal shutdown
while it still owns control. A forced helper termination can interrupt
cleanup. See the [speaker tests](../evidence/oppo-live/speaker/README.md).

The room crossfades when playback switches between stereo and 7.1.4. A two-channel Apple Music track selects stereo even when ColorOS routes it through the spatializer. When ColorOS supplies a 12-channel insert for stereo, Studio applies the shared stereo EQ across that insert without Atmos channel edits. Studio 0.21 also supports Dolby Mobile on the front pair of that insert. Activity on any other channel disables Dolby Mobile until the stream resets. Earlier effects provide EQ only on this route. The subtitle adds Dolby Atmos when the 7.1.4 session has a confirmed E-AC-3 JOC decoder. Stereo shows Dolby Mobile only while surround or bass processing is active.

The foreground service starts a private helper from the installed APK through KernelSU. Only the installed APK path enters the command. The helper reads typed settings from stdin, checks the active player's UID and session in audio diagnostics, and owns the effect. It rejects session zero, ambiguous ownership and unsupported multichannel routes. Other confirmed callers must match the requested session and require manual switch-on.

Playback callbacks and periodic checks follow active playback. Switching off closes the pipe and releases the effect. A lost helper requires a new connection. Revoking a KernelSU grant may leave an existing helper alive until it exits. Switch off before revoking access.

## Tests

The host tests use Android Studio’s `layoutlib.jar` for Android JSON support. Set `LAYOUTLIB_JAR` if installed outside the default macOS location.

```sh
bash companion/test/host.sh
bash companion/test/build.sh "$PRIVATE_OUT"
bash companion/test/build-root.sh
```

For the root test use a disposable Android 17 arm64 emulator with audio disabled, the dedicated legacy effect registered, both APKs installed and ADB running as shell. RootTest uses AOSP debug su syntax to launch the same helper command. It expects the dedicated effect and no ten-band mixer. The fixture loops zeros.

```sh
adb -s "$AVD" push build/RootTest.jar /data/local/tmp/
adb -s "$AVD" shell 'am start -S -n local.audio.panelcaller/.LabEffect
sleep 1
apk=$(pm path local.audio.atmos | cut -d: -f2)
uid=$(pm list packages -U local.audio.panelcaller | cut -d: -f3)
CLASSPATH=/data/local/tmp/RootTest.jar:$apk app_process /system/bin local.audio.atmos.RootTest "$apk" "$uid"'
```

For replacement testing append `rotate` after the UID and restart the silent fixture three seconds after starting the client. Remove both test packages and restore the emulator audio configuration afterward.

The stock emulator rejects app-initiated root. The UI denial state and shell-to-root processing tests run separately. See the [phone results](../product/effect/LAB.md) for live playback checks.
