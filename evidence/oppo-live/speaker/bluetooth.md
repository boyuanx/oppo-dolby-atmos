# Studio Bluetooth check · 2026-12-18

Studio 0.27.0 and the matching combined KernelSU module were installed on
the Find X9 Ultra. The previous overlay rolled back at idle before activation.
The module payload, active overlay, guard and root helper verified afterward.
There was no reboot. The test started the monitor service directly without
launching the panel.

## Live Apple Music, Bluetooth A2DP

With Spatial manually off, the earlier 48 kHz stereo player used the ordinary
mixer and OplusAudioX was idle. With Spatial enabled again, the stereo player
used the spatializer. An initial Studio insert timeout recovered automatically
and the adapter then reported 252 direct blocks. The first 7.1.4 test also
showed that reading historical logs after playback could miss the counters.
A live log filter captured 254 binaural blocks on the repeat.

After tightening the output check to match the active UID and session, the
same helper followed the following starts, with pauses between them.
Each row shows the last periodic count before pause, not a complete play total.

| Input | Start | Direct stereo blocks | Studio binaural blocks |
| --- | ---: | ---: | ---: |
| 48 kHz, 0x2d63f, E-AC-3 JOC | 1 | 0 | 256 |
| 48 kHz, 0x2d63f, E-AC-3 JOC | 2 | 0 | 255 |
| 44.1 kHz, 0x3 | 1 | 256 | 0 |
| 44.1 kHz, 0x3 | 2 | 257 | 0 |

All four starts reported 10-band processing and Surround off. All four pauses
cleared the layout. No start timeout appeared in those runs. Playback was
muted throughout. Counters verify branch selection, not perceptual quality,
latency, levels, nonzero channel content or the absence of audible echo.
The listener cued the two formats separately. Gapless transitions, headsets
with their own DSP, LE Audio and automatic startup after reboot remain untested.

## Host checks

Native sanitizer tests exercised impulses on all 12 channels, stereo identity
within full scale, finite output, split processing, stale layout expiry and
immediate fallback for unexpected surround samples. Companion tests covered
the mixer type, device, effect, owner, session, competing tracks and local logs.
All 14 module tests passed.

## Studio 0.27.1 slider check

With Apple Music stereo on A2DP at zero media volume, UI automation
confirmed both sliders were enabled. Dragging Surround from 0 to 2 changed
only the Bluetooth width. While paused, dragging it to 1 changed that same
value. On resume the helper reported two-channel A2DP processing with
Surround 1. The panel still showed both sliders enabled. Moving Surround
back to 0 left speaker width and shared Bass at 0 throughout. Playback was
paused and the original media volume restored. This verified control changes
and routing, not audible width or the behavior of other output types.

## Studio 0.28.0 output and transition checks

On the Find X9 Ultra, the updated combined module passed payload and
overlay verification. The recovery guard was running. All Apple Music
tests below used A2DP at zero media volume. The panel showed Bluetooth.

- During 48 kHz 7.1.4 playback the popup remained visible and the adapter
  logged Dolby profile IDs 0, 1, 2 and 3 in order. **Use Studio** activated
  12-channel rendering. Returning to Music cleared the Studio selection
  after 164 binaural blocks. Toggling power off and on restored the Dolby
  Music control during playback.
- With 44.1 kHz stereo, moving Bass from 1 to 2 updated only Bluetooth.
  The speaker value stayed at 1. Returning Bass to 1 while paused persisted.
  Switching off Bluetooth processing left the speaker enabled. Re-enabling
  it restored direct stereo. The speaker profile stayed unset.
- A first-start timeout delayed retry about 2.6 seconds. After adding
  bounded retries, the final APK logged another timeout and selected
  direct stereo 198 ms later (193 ms to the helper's A2DP report). The
  next two starts had no timeout. The direct path counted 86, 100 and
  103 blocks before the three respective clears. Playback ended paused
  with the prior Bluetooth volume restored.

Host tests covered settings migration and isolation, renderer selection,
native transition weights and source changes. The three native suites
passed with ASan and UBSan, and all 14 module tests passed. Muted route
tests cannot establish whether a volume spike or muffled sound is gone.
No gapless skip, acoustic comparison or reboot was tested in this run.

After Bluetooth disconnected with playback paused, the system reported the
speaker media route. The open panel changed to **Speaker** and restored
the saved 7.1.4 editor with no selected Dolby profile. Speaker playback
was not started.

## Stereo level difference · 0.28.0

A quiet synthetic reference reproduced the difference on the OPPO. The
AudioFlinger SPATIALIZER output was stereo A2DP, with one active test track
and zero reported underruns. Media volume remained 40/160. The meter is
50 ms digital power history, before headphone hardware. It cannot resolve
individual sample peaks or determine acoustic SPL. No microphone or audio
recording was used.

A normal synthetic stereo track went to another mixer and was excluded.
The [probe](../../../companion/test/OutputLevelTest.java) therefore supplies
48 kHz 7.1.4 float with only front left and right populated, matching the
stereo representation at the spatializer input. The reference combines
120 and 440 Hz with 1600 Hz left and 2300 Hz right. It exercises the installed
effect and renderer directly, independent of Apple Music and UI timing.

| Stage | Settled output (dBFS) |
| --- | ---: |
| Dolby Music, flat 10-band insert, Bass and Surround zero | −22.1 |
| Direct stereo, same insert | −39.4 |
| Back to Dolby Music, same insert | −22.1 |
| Dolby Music after insert removal | −22.1 |
| Direct stereo before, during and after flat insert | −39.4 |

The first Dolby pass rose over time, so the comparison uses settled windows.
The Music headphone tuning enables volume leveling, intelligent EQ and
virtualization. No individual Dolby stage was disabled in isolation. The
measured 17.3 dB difference is specific to this quiet reference.

With direct stereo held during EQ removal, pause faded to silence.
Resuming with a simulated 180 ms delay before requesting direct output gave
−32.2, −28.0, −25.5, −29.8 and −39.4 dBFS in successive 50 ms windows.
Two new sessions replaced the common 440 Hz tone with 660 Hz at equal
input power. Releasing direct stereo between sessions and requesting it
200 ms after play produced a maximum of −22.0 dBFS around the change.
Holding the same direct selection across those sessions gave a maximum
of −39.4 dBFS. The fixed delays model a handoff. They do not measure
a particular Apple Music skip.

Build with `bash companion/test/build-level.sh`. This is an audible lab
test for an idle, connected A2DP device with headphones removed, low volume
and Dolby Music selected. Run the test jar alongside the matching installed
APK using the root lab's app_process classpath. The main class is
`local.audio.atmos.OutputLevelTest`. No arguments compares the two renderers,
`stable` checks EQ removal and resume, and `change` and `hold` compare session
handoffs. The lab releases the temporary renderer selection on exit.

## Stereo and Atmos routing separation · 0.29.0

Studio 0.29.0 (`versionCode=43`) and `build/Studio-bt3.zip`
(`libstudiolfe.so` SHA-256 `955247ec3bb2b69848d940d8fa4716f0e6b526789d5d29468122a5b963e0553a`)
were deployed on the Find X9 Ultra after backing up the previous module,
running idle-checked `spatial.sh rollback`, waiting for `.monitor-lock`,
extracting the new payload and activating via `action.sh`. Both
`spatial.sh verify` and `/vendor/lib64/soundfx/libstudiolfe.so` matched.
The Bluetooth **Use Studio** binaural option was removed; 7.1.4 always uses
Xiaomi Dolby with TX width and bass forced to zero, even with no saved
profile. A stereo status subtitle precedence bug (where `Surround=0, Bass>0`
and `!adjustable` were masked by `Surround off`) was fixed during review.

On A2DP, the adapter now skips the Xiaomi Dolby FMQ round-trip entirely on
`Path::Direct` (default on cold start / `STOP` / `RESET`), feeds zeros to
Dolby during `Path::FadeToDirect` (512-frame tail fade), immediately cuts to
`Path::Dolby` on any non-front activity (lanes 2–11), latches Dolby through
quiet or front-only passages, and preserves the latched route across
`renew(0)` (pause, EQ off, session release). The new `12` layout hint is
gated by exact adapter SHA-256 hash; legacy adapters always receive `0` for
Atmos.

### Digital level measurements (`OutputLevelTest`)

An earlier idle `audioserver` restart while A2DP was disconnected left
`AudioPolicyManager` attached to a closed speaker `SPATIALIZER` handle;
toggling `setSpatializerEnabled(false)` then `(true)` with A2DP connected
reopened a live A2DP `SPATIALIZER` thread (`AudioOut_BD`, `0x80`).

All five `OutputLevelTest` modes exited `0` with `underruns=0` across all
reported phases at A2DP volume `40/160` (50 ms digital power history,
no microphone or audio recording):

| Mode / phase | 50 ms output (dBFS) | `StudioBT` counters |
| --- | --- | --- |
| `default` / `cold-start-stereo` | −39.4 (steady) | `direct=56 dolby=0` before `source=12` |
| `default` / `dolby-music` (`source=12`) | −39.4 → −22.6 (ramping) | `dolby` rose `0 → 64` |
| `default` / `direct-stereo` (`source=2`) | −22.5 → −32.5 → −39.4 | `direct` resumed |
| `default` / `flat-insert` (10-band, `blocks=64`) | −39.4 (steady) | `direct=185 dolby=64` (0 new Dolby) |
| `default` / `after-release` & `off-again` | −39.4 (steady) | `direct=332 dolby=64` (0 new Dolby) |
| `stable` / `off`, `flat-insert`, `flat-after-fade`, `off-again`, `resume` (180 ms delay) | −39.4 (steady, **+13.9 dB spike eliminated**) | `direct=279 dolby=0` |
| `change` / `session-440` → `releaseRenderer` → `session-660` (200 ms delay) | −39.4 (brief −41.7/−41.6 dip, **+17.4 dB spike eliminated**) | `direct=151 dolby=0` |
| `hold` / `session-440` → `session-660` (200 ms delay) | −39.4 (brief −41.7/−41.6 dip) | `direct=151 dolby=0` |
| `atmos` / non-front 7.1.4 unhinted + front-only latched → `source=2` (`atmos-to-stereo`) | −21.2..−20.8 → −22.5 → −39.4 | `direct=0 dolby=89` → `direct=64 dolby=89` |

In `atmos` mode, Android's `MODE_STREAM` 3-second buffer did not start
draining until the third write, so the first two phase reads printed
`frames=0` (`standby:yes`); once started, `atmos-to-stereo` captured the
full unhinted non-front + latched front-only Dolby stretch (`direct=0 dolby=89`),
the 512-frame fade on `source=2`, and 64 subsequent direct stereo blocks.

### Live Apple Music stereo check (muted)

With A2DP media volume temporarily muted to `0/160` and the existing paused
44.1 kHz spatialized stereo track resumed twice (preserving queue and saved
settings `spatialProfile=2`, `txBass=0`, `txBluetoothWidth=0`, `enabled=true`):

- First start: `AtmosRoot` reported an initial start timeout, then
  `A2DP=true source channels=2 surround=0`; `StudioBT` logged
  `direct=4 dolby=0` → `direct=133 dolby=0` → `direct=146 dolby=0`
  (`blocks=146 folded=0`). `Atmos EQ Studio` attached alongside `Spatializer`
  on the A2DP `SPATIALIZER` thread; `OplusAudioX` remained on an idle speaker
  mixer (`activeTracks:0`).
- Second resume (after pause): `AtmosRoot` logged a start timeout, and
  `StudioBT` still ran `direct=94 dolby=0` (`blocks=94 folded=0`) before
  pause, confirming zero Xiaomi Dolby processing even before the monitor hint.
- Total `SPATIALIZER` thread counters after the full test sequence:
  `Total writes: 2073`, `Delayed writes: 2`, `Frames written: 1990080`.
- Playback returned to paused with A2DP volume restored to `40/160`.

Still unverified on 0.29.0: live Apple Music 7.1.4 track switching and
gapless Atmos-to-stereo transitions (queue was preserved), profile changes
with `spatialProfile` unset on live Apple Music, cold boot / soft reboot
with `Studio-bt3.zip`, and physical headphone listening.

## Dolby profile comparison & Studio 0.30.0 Settings menu

### Four Dolby profiles on live A2DP (`OutputLevelTest profiles`)

On the Find X9 Ultra over A2DP (`Output devices: 0x80`), a quiet 48 kHz
7.1.4 signal (`synthesize(48000, 440, true)`) stepped through Movie (1),
Music (2), Voice (3) and Dynamic (0) both mid-stream and on fresh tracks
with `underruns=0` and zero direct stereo blocks (`direct=0`):

| Profile (ID) | Mid-stream (dBFS) | Fresh start (dBFS) | Key XML headphone differences |
| --- | ---: | ---: | --- |
| Dynamic (`0`) | −33.4 | −33.4 | `vmb=32`, `dsb=96`, `dvle=0`, `ieon=0`, `deon=0` |
| Movie (`1`) | −33.4 | −33.4 | Identical to Dynamic |
| Music (`2`) | −25.0..−25.1 (ramping) | −22.7 (+10.7 dB) | `vmb=0`, `dsb=0`, `dvle=1`, `ieon=1`, `deon=0` |
| Voice (`3`) | −25.2 | −20.4..−20.5 (+13.0 dB) | `vmb=16`, `dsb=0`, `dvle=1`, `dvla=1`, `deon=1`, `ieon=0` |

`logcat` confirmed `setProfile`, `getXMLProfileParams`, and `setParam`
applied on each transition (`dolby=106 → 233 → 360 → 487 → 630`).
Dynamic and Movie share identical headphone settings in
`dax-default-spatializer.xml`. Louder mastered Apple Music Atmos tracks
trigger less volume-leveler boost (`dvle=1`) than this quiet synthetic tone.
Earlier live Apple Music Atmos checks showed `ProcessingMode=9` and
`equalizer_bluetooth.xml` had `spatialProfile=-1` (unset); ColorOS also
emits a benign `AHAL_DlbEffectContext: setParamImpl() received unknown parameter 9`
ignored by the Xiaomi library.

### Studio 0.30.0 Settings menu & **Manage system audio**

Studio 0.30.0 (`versionCode=44`, `RootEngine` protocol `0x4551000e`) adds
a header Settings gear button opening a Settings dialog with **Manage system
audio** (backed by `SystemAudioManager` inside `RootEngine`) and **Open
ColorOS sound effects**.

- Pre-deploy adversarial review caught and fixed: `RootEngine` calling
  `close()` instead of `closeEffect()` on `result < 0`, session-0
  `OplusAudioX` contention with `StereoBypass` (fixed by adopting any held
  `AudioEffect` handle before syncing), dead-handle recovery, failed
  `setSpatializerEnabled(true)` restore tracking, `Monitor` `!enabled`
  `pending`/thread-safety bugs, and `SecurityException`/accessibility handling
  in `Panel`.
- Host checks (`host.sh`, including new `SystemAudioTest`), `build-root.sh`,
  `build-level.sh`, `build.sh`, and `test_studio` (14 tests) all passed.
- On the Find X9 Ultra (A2DP disconnected at test time), UI automation
  confirmed the Settings gear button and dialog opened cleanly. Toggling
  **Manage system audio** ON → OFF → ON produced:
  - ON: `OplusAudioX` clients `1 → 2` (disabled/idle `00000 000 y n n n`),
    `manageSystemAudio=true`,
    `System audio managed (priorSpatializer=true, priorOReality=false)`.
  - OFF: `OplusAudioX` clients `2 → 1`, `manageSystemAudio=false`,
    `System audio restored (spatializer=unchanged, oreality=unchanged)`.
  - Left ON (`2` clients, `manageSystemAudio=true`), `spatial.sh verify`
    reported `verified`, Apple Music remained paused.
- `cmd package resolve-activity` showed
  `oplus.intent.action.settings.SPATIAL_AUDIO_MAIN`
  (`SoundEffectsActivity`) is gated by `com.oplus.permission.safe.SETTINGS`;
  Studio catches `SecurityException` and shows a toast rather than crashing.

Still unverified on 0.30.0: live Apple Music E-AC-3 JOC (`ProcessingMode=9`)
four-profile switching while A2DP is reconnected (headphones disconnected
before that run), soft/cold reboot with `Studio-bt3.zip` + `0.30.0`, and
greying out ColorOS Settings UI itself (which requires modifying ColorOS
Settings).

### Live Apple Music E-AC-3 JOC 4-profile check & Studio 0.30.1 Settings page

With A2DP reconnected and media volume temporarily muted (`0/160`, restored
to `40/160` afterward), resuming the existing paused Apple Music 7.1.4 track
(`ProcessingMode=9`) and stepping through Movie (`1`), Music (`2`), Voice
(`3`) and Dynamic (`0`) confirmed:

- `Movie (1)`: `setProfile(profile=1)`, `getXMLProfileParams(profile = 1)`,
  `AtmosRoot: A2DP=true source channels=12 surround=0` (`direct=66 dolby=64`
  from the initial startup stretch before latching).
- `Music (2)`: `setProfile(profile=2)`, `setParam(hvrc=[103,...], dea=0, vmb=0, dsb=0, ded=2, mdee=0, dvle=1, ieon=1)` (`dolby=102`).
- `Voice (3)`: `setProfile(profile=3)`, `setParam(hvrc=[103,...,1,1,1], dea=4, vmb=16, dvla=1, mdee=1, deon=1, ieon=0)` (`dolby=204`).
- `Dynamic (0)`: `setProfile(profile=0)`, `setParam(hvrc=[120,...,1,3,1,1], vmb=32, dsb=96, ded=0, dvla=0, dvle=0, deon=0)` (`dolby=306 → 430`, `blocks=496 folded=0`).
- `DlbSpatializerProcess` continued uninterrupted in `ProcessingMode=9`
  through call counts `0`, `500`, `1000`, and `1500`. Playback returned to
  paused with `bt_a2dp` volume restored to `40/160`.

Studio `0.30.1` (`versionCode=45`, `RootEngine` protocol `0x4551000f`)
replaces the Settings dialog with a full-screen `SettingsActivity` with
concise copy (`Manage system audio` / `Keep Spatial Audio on and OReality off`
and one-line status `Active · Bluetooth`) and launches
`oplus.intent.action.settings.SPATIAL_AUDIO_MAIN` via `RootEngine`
(`OPEN_SOUND_EFFECTS = 2`).

- On the OPPO, tapping the header gear icon opened
  `local.audio.atmos/.SettingsActivity`; tapping **Open ColorOS sound
  effects** opened
  `com.android.settings/com.oplus.settings.OplusSettingsActivity$SoundEffectsActivity`.
- `OplusAudioX` remained disabled/idle (`00000 000 y n n n`, `2 Clients`),
  `isSpatializerEnabled:true`, `manageSystemAudio=true`, and
  `spatial.sh verify` reported `verified`.
- Inspecting `SoundEffectsFragment.updateSoundEffectsMenu$lambda$4` in
  ColorOS `Settings.apk` showed `mSoundEffectsMenu.setEnabled(false)` is
  only called when `mSoundEffectValueToTitleMap.size() == 1`. There is no
  system setting or effect state hook for an external app to grey out that
  dropdown without modifying/hooking `com.android.settings`.

## USB-C headset routing (`Studio-bt4.zip` + Studio `0.30.4`)

On the connected OPPO with a USB-C headset (`0x4000000`,
`AUDIO_DEVICE_OUT_USB_HEADSET`) off-ear and `STREAM_MUSIC` muted (`0/160`,
restored to `100/160` afterward):

- **Baseline routing probe**: `AudioOut_135 (SPATIALIZER)` opened at
  `48000 Hz` (`PCM_24_BIT_PACKED`, `isSpatializerEnabled:true`), while regular
  USB `MIXER` threads opened at `96000 Hz`. Resuming Apple Music stereo
  (`FormatInfo{isSpatialized=true, channelMask=0x3, sampleRate=48000}`) routed
  to the `48000 Hz` `SPATIALIZER` thread rather than the `96000 Hz` `MIXER`,
  with `Atmos EQ Studio` processing (`bands=10 channels=2`). Before
  `Studio-bt4.zip`, `StudioBT` logged nothing (`blocks=1746 folded=0`), so
  USB-C stereo ran through Xiaomi Dolby.
- **Adapter & companion changes (`Studio-bt4.zip`, `libstudiolfe.so` SHA-256
  `9677ec88f7957bc857d6bc50b50d4845e7b2cb120f9ed5a39519276ffe8c703d`, Studio
  `0.30.4` `versionCode=48`)**:
  - `speaker_lfe.h` / `speaker_lfe.cpp` match explicit AIDL `(type, connection)`
    pairs for direct headphone routing (`bt-a2dp` `OUT_DEVICE`/`OUT_HEADPHONE`/`OUT_SPEAKER`,
    `bt-le` `OUT_HEADSET`/`OUT_SPEAKER`, `usb` `OUT_HEADSET`/`OUT_DEVICE`,
    `analog` `OUT_HEADSET`/`OUT_HEADPHONE`) and restrict speaker LFE folding to
    `OUT_SPEAKER` with an empty connection string. Unknown connection strings
    log as `other`, and `StudioBT` logs counters before resetting on device
    change.
  - `OutputSettings` shares the headphone (`_bluetooth`) bank across
    `Bluetooth`, `USB` and `Wired` while keeping distinct icons/labels;
    `Players.bluetooth(...)` matches the same headphone device set;
    `Players.inspect(...)` accepts spatialized stereo at `44100`/`48000`/
    `88200`/`96000`/`176400`/`192000` Hz (with `DedicatedEffect` still
    enforcing `48000 Hz` on the insert).
  - `SpatialProfile` pins `bt4` and retains `bt3` (`955247ec...`) for rollback.
- **Deployment note**: first `action.sh` hit `restart-failed` because
  `audioserver` took ~14.5 s to restart past the 12 s timeout and cleanly
  rolled back (`stock-restored`). Retrying `action.sh` activated cleanly
  (`spatial-active`, `verified`, `AudioOut_A5` `48000 Hz` `SPATIALIZER` on
  `AUDIO_DEVICE_OUT_USB_HEADSET`).
- **`OutputLevelTest` on live USB-C (all 6 modes exited `0`, `underruns=0`)**:
  - `StudioBT` logged `dev=1 type=137 conn=usb directRoute=1` (`OUT_HEADSET`,
    `"usb"`).
  - `default`: cold-start stereo `direct=66 dolby=0`, `dolby-music`
    `direct=66 dolby=67`, return + flat insert + release + off-again
    `direct=337 dolby=67` (`blocks=404 folded=0`).
  - `stable`: `direct=275 dolby=0`, resume `direct=80 dolby=0`.
  - `change`: `direct=162 dolby=0`; `hold`: `direct=80 dolby=0` → `direct=81 dolby=0`.
  - `atmos`: `MODE_STREAM` first two chunks stayed in standby (`frames=0`);
    `atmos-to-stereo` ran `direct=89 dolby=0` → `direct=160 dolby=0`.
  - `profiles`: mid-stream `Movie`, `Music`, `Voice` ran `direct=0 dolby=392`
    with `underruns=0`; fresh-start tracks logged `direct=129 dolby=0` until
    hint renewal because `deviceDescription` ran after the pre-play hint and
    reset `route.bluetooth=0`. (Note: ColorOS zeroes `Signal power history`
    when `streamVolume=0`, so dBFS levels were not read from the muted run.)
- **Live muted Apple Music stereo on USB-C**:
  - `AtmosRoot: A2DP=true source channels=2 surround=2` (from the shared
    headphone bank), `Processing bands=10 channels=2 blocks=5`.
  - `StudioBT: a2dp=1 source=2 direct=155 dolby=0` (`blocks=155 folded=0`).
  - Returned to paused with `STREAM_MUSIC` restored to `100/160`,
    `manageSystemAudio=true`, and `OplusAudioX` held disabled.
- **Live audible Apple Music playback on USB-C** (`STREAM_MUSIC` `50/160`,
  `AUDIO_DEVICE_OUT_USB_HEADSET`, `AudioOut_A5` `48000 Hz` `SPATIALIZER`):
  - **Stereo**: `sessionId:2510705` (`isSpatialized=true, channelMask=0x3, sampleRate=48000`),
    `Frames written` advanced `4,050,240 → 4,922,880` (`Underruns: 0`, 50 ms
    power `−60.2..−50.8 dBFS`), `Effect ID 75` (`Atmos EQ Studio`) enabled,
    `StudioBT: a2dp=1 source=2 direct=508 → 760 → 1012 → 1264 → 2022 dolby=0`,
    `OplusAudioX` disabled/idle.
  - **Dolby Atmos 7.1.4**: `sessionId:3281721`
    (`isSpatialized=true, channelMask=0x2d63f, sampleRate=48000`),
    `Effect ID 83` (`Atmos EQ Studio`) enabled, `Underruns: 0`, 50 ms power
    `−65.9..−45.5 dBFS`, `StudioBT: a2dp=1 source=12 direct=2 dolby=254 → 508 → 762`,
    `DlbSpatializerProcess` active in `ProcessingMode=9`
    (`calls 3000 → 3500 → 4000 → 4500`), `OplusAudioX` disabled/idle.
- **Still untested on USB-C**: non-muted synthetic profile comparison,
  `TYPE_USB_DEVICE` DAC routing, wired analog (`3.5mm`/dongle), `bt-le`,
  Atmos→stereo back-transition, and reboot verification with `Studio-bt4.zip`.
