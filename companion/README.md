# Studio 1.5.0

Android 13+ panel for the rooted Oppo port. Build with JDK 17, Android SDK 36 and Build Tools 36.0.0.
See [DESIGN.md](DESIGN.md) for Studio UI typography, color, and layout guidelines.

```sh
bash companion/build.sh
adb install -r build/AtmosEQ.apk
```

For initial setup, open Studio after gaining temporary root. Grant KernelSU access to `local.audio.atmos`. The helper requires UID 0. Without it, settings remain editable and playback is untouched. Tap **Retry** after restoring root. The app requests neither DUMP nor network access.

Studio starts the monitor after Android sends `BOOT_COMPLETED`, or
`MY_PACKAGE_REPLACED` following an app update, if either output has
processing enabled. Turning both outputs off stops automatic
startup. With one output off, the monitor stays available to detect a route
change. Startup after an update worked on the phone. Boot behavior with
separate settings has not been tested.

If the root helper connects but its first exchange fails, Studio restarts it
after one and three seconds, then shows the EQ as unavailable and tries again
on the next playback or route change, or after 30 seconds. A helper that never
connects is not retried until you tap **Retry**, reopen Studio or change
**Manage system audio**.

## Battery settings

Open **Studio → Settings → Battery optimization** for shortcuts to both settings. If your build lacks this row, use the phone’s Settings app directly.

1. Open **Battery optimization** or **App battery usage**. Find **Studio** under **All apps**. Choose **Don’t optimize**. If you see **Allow background usage**, tap the label and select **Unrestricted**.
2. On ColorOS, long press Studio’s icon and open **App info → Battery usage**. Enable **Allow background activity**. On the test phone, the Android exemption alone was insufficient for effects to recover while Studio was closed.

Return to Studio Settings to refresh the status. **Off** confirms the Android exemption. Studio also warns if Android reports a background restriction, but it can’t verify the separate ColorOS switch. These changes apply only to Studio and may increase battery use.

<img src="../docs/images/studio-settings.png" alt="Studio Settings on the emulator with Battery optimization turned on and a shortcut to turn it off" width="300" />

## Release build

The default build uses a local debug key. For distribution, use a dedicated signing key kept outside the checkout. Use the same signing identity for every update. A differently signed APK cannot update the local build in place.

```sh
bash companion/build.sh --release /absolute/path/to/keystore alias
```

The signer prompts for passwords or reads `ATMOS_STORE_PASS` and `ATMOS_KEY_PASS` from the environment. Check the printed certificate fingerprint against the intended signer. The script verifies the signature and alignment before writing `build/release/AtmosEQ.apk`.

New adapters advertise their supported features in a versioned ELF note. Studio uses known file hashes for older adapters that predate the note. Install Studio 1.5.0 before activating bt14.

## Dolby Live EQ

With Studio 1.2.0 or later and a [live EQ adapter](../product/effect/studio_module/README.md),
select **IEQ** during 7.1.4 playback to see the renderer’s 20 gain
bands from 47 Hz to 19.7 kHz. The curve includes contributions from Volume
Leveler and Surround when active. Studio smooths each displayed band with a 65 ms
time constant. The adaptive scale follows the original gains so it can
respond to peaks immediately.
Studio 1.5.0 applies the same 65 ms smoothing to meter bars and speaker glow. Peak markers still follow unsmoothed levels. Only the channel meters use playback volume compensation. Turning IEQ off restores the manual
editor and its saved band count.

The graph shares the visible speaker meters’ polling cycle. Folding the room
requests gains only, at a lower rate. Hiding the graph or leaving Studio stops
gain requests. An unavailable or stale reading clears the trace.

## Output settings

Studio shows the media output as an icon beside the app name while
playing and paused (with the output name as its accessibility label and
tooltip). Bluetooth, USB and Wired headphones share one settings bank
(`power`, `Bass`, `Surround`, EQ modes, curves, presets, channel adjustments
and Dolby preferences); the phone speaker and other non-headphone outputs stay
separate. The first launch copies existing settings into the headphone bank,
retaining the previous Bluetooth Surround value. Subsequent changes stay on
the selected bank. Preset imports and exports stay with the output selected
when the document picker opened.

## Headphones (Bluetooth, USB-C and wired)

Leave Spatial enabled on the headphone device so Android can offer Apple Music
the multichannel path. The matching [combined module](../product/effect/studio_module/README.md)
(`Studio-bt12-CPH2841.zip`) supports
these modes during single-track Apple Music playback across Bluetooth A2DP,
BLE headsets/speakers, USB headsets/DAC devices and wired headphones/headsets.
On the native adapter, direct stereo routing matches explicit AIDL
`(type, connection)` pairs (`bt-a2dp` with `OUT_DEVICE`/`OUT_HEADPHONE`/`OUT_SPEAKER`,
`bt-le` with `OUT_HEADSET`/`OUT_SPEAKER`, `usb` with `OUT_HEADSET`/`OUT_DEVICE`,
and `analog` with `OUT_HEADSET`/`OUT_HEADPHONE`), while built-in speaker LFE
folding requires `OUT_SPEAKER` with an empty connection string.

Tap the current mode beside **STEREO** to choose headphone processing. Selecting **Dolby Atmos** reveals Surround boost and Volume leveler in the same menu. The choice applies to automatic playback and leaves the built-in speaker settings alone.

- **Off** passes the front pair through the manual EQ. It preserves the saved IEQ choice.
- **Dolby Mobile** is the default. Adjust Surround and Bass with the two sliders. With IEQ on, bt12 applies Xiaomi Intelligent EQ first, then Dolby Mobile Surround and Bass. The IEQ stage disables surround decoding and headphone virtualization. The older bt11 adapter applies IEQ last. With IEQ off, Mobile stays in the playback session.
- **Dolby Atmos** sends the front pair as two-channel PCM to the Xiaomi headphone renderer. The 5.1.2 illustration previews its upmix. Studio reports an active upmix only after the adapter confirms processing. The diagram does not measure individual channel levels.

Mobile and upmix share one **IEQ** choice. Selecting a manual stereo preset turns it off for both. Switching engines keeps the stereo curve, the Mobile slider positions and the upmix switches. Native 7.1.4 always uses its own Dolby settings and EQ bank with Mobile disabled.

Stereo IEQ and upmix require bt11 or bt12 and a confirmed 48 kHz headphone spatializer route. Ordinary mixer playback and older adapters lack that second renderer. Studio reports the feature as unavailable and keeps the existing direct route, including Mobile if chosen. The app never sends the new routing codes to an unrecognized adapter.

Starting with Studio 1.2.1, **Manage system audio** can recover a stalled headphone route. If the same stereo track stays on the ordinary mixer for at least two seconds while Mobile IEQ or Atmos upmix needs the spatializer, Studio briefly switches Spatial Audio off and back on. This can interrupt playback momentarily. If the route stays on the mixer, Studio keeps the fallback instead of repeatedly interrupting playback. A 7.1.4 track that plays outside the spatializer gets the same single refresh. Studio tries again only after it has seen a spatialized route. With **Manage system audio** off, Studio never toggles Spatial Audio, except to finish turning it back on after an interrupted refresh.

## Settings menu

Tap the gear button beside the power button to open the **Settings** page:

- **Manage system audio** (off by default, stored in `studio_settings`) keeps
  Android Spatial Audio enabled for 7.1.4 delivery and holds ColorOS
  `OplusAudioX` (OReality) disabled on session `0` via `RootEngine`,
  re-checking on each scan, at most every 2 seconds. Scans run about every
  4 seconds during steady playback and every 5 seconds while idle. Prior states are snapshotted when enabled and
  restored when turned off or when the root helper exits cleanly. It stays
  active even if the EQ power toggle is off on the current output.
- **Low power** is off by default and applies to all outputs. It skips Studio’s
  animated transitions and slows visual updates while the panel is open.
  The meters and live EQ request data every 100 ms with the map open and
  the live EQ every 200 ms with it folded. Audio processing is unchanged.
- **ColorOS sound effects** launches
  `oplus.intent.action.settings.SPATIAL_AUDIO_MAIN` through `RootEngine`
  (since ColorOS gates that activity with `com.oplus.permission.safe.SETTINGS`).
  Stock ColorOS Settings only disables its Sound effects dropdown when only
  one option is available, so greying it out requires patching/hooking
  `com.android.settings`.

On A2DP, the adapter defaults to direct FL/FR until a confirmed stereo effect request, non-front activity (lanes 2–11) or a 7.1.4 hint arrives. Any non-front activity routes the entire block
immediately to Xiaomi Dolby and latches Dolby through quiet or front-only
passages. A confirmed 7.1.4 hint blends from direct to Dolby over 512 frames;
a confirmed stereo hint after Atmos allows up to 200 ms for trailing Atmos
blocks before fading back to direct over 512 frames (feeding zeros to Dolby
during the tail fade). Clearing the hint on pause, EQ off or session release
preserves the latched route. A new device, stop or reset returns to
provisional direct stereo. Layout hints expire after eight seconds without
renewal. Legacy adapters without native routing always receive `0` for Atmos
and never receive the `12` layout hint. The companion also rechecks a
Bluetooth pause after 80 ms before releasing the insert, and requests flat EQ
and zero stereo enhancement on shutdown before releasing it.

## Modes

Basic (5 bands), Advanced (10) and Pro (31) use the same [Atmos EQ Studio session effect](../product/effect/README.md). Switching modes keeps the selected speaker, room and playback effect in place. All three modes reserve headroom for overlapping boosts plus a 1 dB margin. Without the effect, settings remain editable.

Tap the band count (such as **10 bands**) beside the presets to choose a mode. Tap a speaker or the **LFE** grille. Drag a graph point or tap a frequency and adjust its gain in 0.1 dB steps with the slider. Screen readers offer the same steps as actions on the slider and graph. Tap **Channel level** for trim. Tap the selected speaker or **LFE** grille again to return to the shared curve. The shared slider always edits a frequency. Automatic headroom and stored preamp values still apply.

Double-tap a graph point or tap its dB value to reset just that band. On a speaker, this clears the local adjustment and retains the shared gain. The circular arrow resets the whole selected channel.

The dashed line shows the shared settings and the solid line adds the channel adjustment before trim. A dot marks edits and a cross marks mute. Tap **7.1.4** to fold the map. Channel adjustments apply only to decoded spatialized 48 kHz 7.1.4 PCM. The subtitle shows the active playback format. Play a 7.1.4 track to edit individual speakers. Their settings are retained between tracks.

Pro scrolls horizontally. It limits combined shared and channel adjustments to ±15 dB per band and total attenuation to 60 dB per channel. Each mode saves its own curve.

## Spatializer profiles

Tap **Dolby** to toggle **Surround boost** and **Volume leveler**. The **IEQ** chip controls Intelligent EQ. Each combination selects one of eight tuned profiles. **Standard** leaves both popup switches off. Stereo upmix and native 7.1.4 remember separate choices. The native profile can affect other apps on the shared spatializer.

**Include LFE** is available only on the built-in speaker. When Surround boost is off it mixes the low-frequency effects channel into the front pair. With Surround boost on the speaker virtualizer already renders that channel.

The [combined module](../product/effect/studio_module/README.md) can
restore the tested effect after KernelSU startup. The companion resumes
the saved setting when monitoring starts and the effect is available.

## Stereo room

The speakers move apart as **Surround** increases. **Bass** lights the woofer center, cone and outer ring in three steps. The room reflects the controls and stays still during playback. Tap **STEREO** to fold the room visual while keeping the Surround and Bass sliders visible.

Tap or drag **Surround** and **Bass** to any of four stops. The leftmost stop disables that effect. Both at zero bypass Dolby Mobile. The shared EQ stays active. Stereo presets save both positions, including zero. They have no effect on 7.1.4.

Dolby Mobile uses the shared EQ. The stereo processor runs at 48 kHz, uses 16-bit samples internally and applies linked peak control before the shared EQ.

## Presets

Stereo and 7.1.4 each remember their own library, band mode, selected preset and unsaved edits. Existing settings are copied to both libraries once on upgrade. Playback selects the matching settings automatically. Between sessions the editor retains the last confirmed layout.

Swipe the preset row to reach saved presets across all band modes. **Flat** zeros the shared EQ. When no preset is selected, **Save** appears after a change and stores the current settings under a new name. A dot beside a preset name marks unsaved edits.

Tap **⋮** (Manage presets), then **Save as new**, to name a snapshot of the active mode, shared curve, preamp and all 12 channels including trims and mutes. Tap a name to restore it and replace the current settings for its mode. Save any edits you want to keep first.

After you edit a selected preset, **Update** and **Revert** appear below the preset row. **Update** overwrites the preset immediately. **Revert** restores its saved settings. To keep both versions, use **⋮ → Save as new**. The app remembers the last selected name per mode. Older presets leave the sliders unchanged. Select one and tap **Update** to save the current positions.

**Export all** writes the current layout’s presets to one JSON file. **Import** adds new names to that layout without overwriting existing ones or changing playback. Importing a stereo preset into 7.1.4 drops the two slider values. Each library holds 64 names of up to 40 characters each. Invalid files and imports exceeding capacity are rejected as a whole.

## Playback

Studio disables the insert on an explicit pause and holds it for
up to five seconds for the same automatically followed AudioTrack. Reuse
requires matching player, session, process, device, attributes and format.
A resume rechecks control and stream configuration and resends settings.
Direct panel sessions and spatialized stereo skip the hold. A stop,
ambiguous ownership, route change or expiry discards the held insert.
See the [phone comparison](../evidence/oppo-live/speaker/reuse.md).

Studio automatically bypasses OplusAudioX during ordinary stereo
playback when the OPPO insert and Studio share a mixer with one active
track. It leaves Atmos, spatialized stereo and an already disabled OPPO
effect alone, rechecking it from the mixer state and at least every
15 seconds. No ColorOS preferences are changed. The helper restores
an effect it disabled on pause, stop, session change or normal shutdown
while it still owns control. A forced helper termination can interrupt
cleanup. See the [speaker tests](../evidence/oppo-live/speaker/README.md).

The room crossfades when playback switches between stereo and 7.1.4. A two-channel Apple Music track selects stereo even when ColorOS routes it through the spatializer. When ColorOS supplies a 12-channel insert for stereo, Studio applies the shared stereo EQ across that insert without Atmos channel edits. Studio 0.21 and later also support Dolby Mobile on the front pair of that insert. Activity on any other channel disables Dolby Mobile until the stream resets. Earlier effects provide EQ only on this route. The subtitle adds Dolby Atmos when the 7.1.4 session has a confirmed E-AC-3 JOC decoder. Stereo shows Dolby Mobile only while surround or bass processing is active.

The foreground service starts a private helper from the installed APK through KernelSU. Only the installed APK path enters the command. The helper reads typed settings from stdin, checks the active player's UID and session in audio diagnostics, and owns the effect. It rejects session zero, ambiguous ownership and unsupported multichannel routes. Other confirmed callers must match the requested session and require manual switch-on.

Playback and device callbacks start each check. Periodic checks run every 1.5 seconds until an insert is confirmed, then every four seconds, which renews the eight-second layout hint. With nothing from Apple Music they drop to every 10 seconds while another app plays and every 30 seconds otherwise. A confirmed insert stays through two unreadable playback reports in a row and is released on the third. Switching off closes the pipe and releases the effect. A lost helper requires a new connection. Revoking a KernelSU grant may leave an existing helper alive until it exits. Switch off before revoking access.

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
