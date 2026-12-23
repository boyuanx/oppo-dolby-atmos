# Project progress

## 2026-12-23 · Combined module 0.30

[Live recovery on ColorOS 17.0.2.300](../product/effect/LAB.md#combined-module-030) isolated a BusyBox awk failure in the Magic Mount RS check. The 1.5.2 kit includes the corrected startup hook and retains the existing decoder and Studio binaries.

## 2026-12-23 · Combined module 0.29

The [1.5.1 builder](../module/README.md#build-the-module-zip) takes only the donor ROM. The phone generates its codec XML during installation. [CPH2841 tests](../product/effect/LAB.md#combined-module-029) covered a live update, decoding, EQ and repeat activation. Simulated tests covered the PMA110 model check.

## 2026-12-23 · Combined module 0.27

The combined module replaced the two active modules without a reboot. [Phone results](../product/effect/LAB.md#combined-module-027) cover decoding, silent EQ and repeat activation. A fresh boot remains untested. See the [current installation guide](../module/README.md).

## 2026-12-18 · Studio 0.30.4 & Studio-bt4.zip USB-C support

**Studio 0.30.4 (`versionCode=48`) and `build/Studio-bt4.zip` (`libstudiolfe.so`
SHA-256 `9677ec88f7957bc857d6bc50b50d4845e7b2cb120f9ed5a39519276ffe8c703d`) are
installed and verified live on the OPPO with `AUDIO_DEVICE_OUT_USB_HEADSET`
(`spatial-active`, `verified`). `build/Studio-bt3.zip` and `build/libstudiobt3.so`
are kept for rollback.**

- **Cross-layer headphone routing (`Studio-bt4.zip` + `0.30.4`)**:
  - Fixed `ladder-verifier`'s device-matching blocker: `speaker_lfe.h`/`.cpp`
    match explicit AIDL `(type, connection)` pairs for direct stereo routing
    (`bt-a2dp` `OUT_DEVICE`/`OUT_HEADPHONE`/`OUT_SPEAKER`, `bt-le`
    `OUT_HEADSET`/`OUT_SPEAKER`, `usb` `OUT_HEADSET`/`OUT_DEVICE`, `analog`
    `OUT_HEADSET`/`OUT_HEADPHONE`), keep speaker LFE folding strictly on
    `OUT_SPEAKER` with empty connection, sanitize logged connection strings,
    and log `StudioBT` counters before resetting on device change.
  - `OutputSettings` shares the headphone (`_bluetooth`) bank across
    Bluetooth, USB, and Wired (keeping distinct icons/labels and hiding
    `Include LFE`). `Players.bluetooth(...)` matches the same headphone device
    set; `Players.inspect(...)` accepts spatialized stereo at standard PCM
    rates (`44.1..192 kHz`, with `DedicatedEffect` still enforcing `48 kHz`).
  - `SpatialProfile` pins `bt4` and retains `bt3` (`955247ec...`).
- **Live USB-C digital verification (off-ear, muted `0/160` → restored `100/160`)**:
  - `StudioBT` logged `dev=1 type=137 conn=usb directRoute=1`.
  - All 6 `OutputLevelTest` modes exited `0` with `underruns=0` (`default`:
    cold-start `direct=66 dolby=0`, `dolby-music` `direct=66 dolby=67`,
    return/flat/release/off `direct=337 dolby=67`; `profiles`: mid-stream
    Movie/Music/Voice `direct=0 dolby=392`).
  - Live muted Apple Music stereo routed to the 48 kHz `SPATIALIZER` thread
    (not the 96 kHz `MIXER`): `AtmosRoot: A2DP=true source channels=2 surround=2`,
    `StudioBT: a2dp=1 source=2 direct=155 dolby=0`, `blocks=155 folded=0`.
  - Live audible Apple Music playback on USB-C (`50/160`, `AudioOut_A5`
    `48000 Hz` `SPATIALIZER`, `OplusAudioX` disabled/idle): stereo
    (`sessionId:2510705`, `0x3`) ran `direct=508 → 2022 dolby=0` with
    `Effect ID 75` enabled, `Underruns: 0`, and 50 ms power
    `−60.2..−50.8 dBFS`; Atmos 7.1.4 (`sessionId:3281721`, `0x2d63f`) ran
    `source=12 direct=2 dolby=254 → 762` with `DlbSpatializerProcess` in
    `ProcessingMode=9` (`calls 3000 → 4500`), `Effect ID 83` enabled,
    `Underruns: 0`, and 50 ms power `−65.9..−45.5 dBFS`.
  - Note: first `action.sh` hit `restart-failed` (~14.5 s `audioserver` restart
    vs 12 s timeout) and cleanly rolled back; retry succeeded.
- **Still untested**: non-muted synthetic profile comparison on USB-C,
  `TYPE_USB_DEVICE` / wired / `bt-le`, Atmos→stereo back-transitions, and
  reboot with `Studio-bt4.zip`.

## Prior baseline · 2026-12-18 · Studio 0.30.3 UI polish

**Studio 0.30.3 (`versionCode=47`) and `build/Studio-bt3.zip` polish the
panel header and stereo fold behavior while keeping Dolby wire IDs `1=Movie`,
`2=Music`, `3=Voice` intact and leaving the module XML unchanged.**

- **UI polish (`0.30.3`)**: removed duplicate `7.1.4` / `Stereo` suffixes from
  the header status line, replaced the header output text label (`Speaker`,
  `Bluetooth`, `Wired`, `USB`, `Other output`) with copper vector icons
  (preserving the label as accessibility text and tooltip), and moved the
  room illustrations into `visualClip` so folding **STEREO** collapses only
  the visual while keeping the **Surround** and **Bass** sliders visible.

## Prior baseline · 2026-12-18 · Studio 0.30.2 removes Dynamic profile

**Studio 0.30.2 (`versionCode=46`) and `build/Studio-bt3.zip` remove the
redundant Dynamic (`0`) Dolby profile from the companion UI and valid profile
IDs while keeping Dolby wire IDs `1=Movie`, `2=Music`, `3=Voice` intact and
leaving the module XML unchanged.**

- **Dynamic removed (`0.30.2`)**: `SpatialProfile` now exposes only
  `IDS={1,2,3}` (`Movie`, `Music`, `Voice`) with `indexOf()` / `name()`
  mapping; any previously stored `0` degrades cleanly to `UNSET (-1)`.
  `Panel`, `SpatialProfileTest`, `ProfilePipeTest`, `OutputLevelTest`, and
  `companion/README.md` are updated to match.

## Prior baseline · 2026-12-18 · Studio 0.30.1 Settings page & live Atmos 4-profile check

**Studio 0.30.1 (`versionCode=45`) and `build/Studio-bt3.zip` are installed
and verified on the OPPO (`spatial-active`, `verified`).**

- **Live Apple Music E-AC-3 JOC 4-profile check (`ProcessingMode=9`)**:
  resumed the paused 7.1.4 track (muted `0/160`, restored `40/160`) and
  stepped through Movie (`1`), Music (`2`), Voice (`3`), and Dynamic (`0`).
  All four delivered their exact XML headphone params via `setProfile` /
  `getXMLProfileParams` / `setParam`, with uninterrupted processing through
  1,500+ calls (`blocks=496 folded=0`). Dynamic and Movie remain identical
  in Xiaomi's headphone XML; Music and Voice differed by +10.7 dB and
  +13.0 dB on the quiet synthetic 7.1.4 check (`OutputLevelTest profiles`).
- **Settings page & Manage system audio (`0.30.1`)**: replaced the dialog
  with a full-screen `SettingsActivity` with concise copy and live status,
  and moved **Open ColorOS sound effects** launch into `RootEngine`
  (`OPEN_SOUND_EFFECTS = 2`, protocol `0x4551000f`) so it bypasses the
  `com.oplus.permission.safe.SETTINGS` restriction. Verified live on the
  OPPO: gear button opens `SettingsActivity`, **Open ColorOS sound effects**
  opens `SoundEffectsActivity`, `Manage system audio` stays ON
  (`OplusAudioX` 2 clients disabled/idle, `isSpatializerEnabled:true`).
- **Why the ColorOS "Sound effects" dropdown is not greyed out**:
  `SoundEffectsFragment.updateSoundEffectsMenu$lambda$4` in ColorOS
  `Settings.apk` only calls `setEnabled(false)` when
  `mSoundEffectValueToTitleMap.size() == 1`. There is no setting or effect
  state hook for Studio to disable that UI without modifying/hooking
  `com.android.settings`.
- **Still unverified**: gapless Atmos→stereo transitions on live Apple
  Music, soft/cold reboot with `Studio-bt3.zip` + `0.30.1`, and physical
  headphone listening.

## Prior baseline · 2026-12-18 · Studio 0.30.0 Settings menu and 4-profile A2DP check

**Studio 0.30.0 (`versionCode=44`) and `build/Studio-bt3.zip` are installed
and verified on the OPPO (`spatial-active`, `verified`).**

- **4-profile digital comparison (`OutputLevelTest profiles`)**: over live
  A2DP with `underruns=0` and zero direct blocks, Dynamic (`0`) and Movie
  (`1`) are identical (−33.4 dBFS both mid-stream and fresh-start; identical
  headphone XML tuning). Music (`2`) measured −25.0..−25.1 dBFS mid-stream /
  −22.7 dBFS fresh (+10.7 dB); Voice (`3`) measured −25.2 dBFS mid-stream /
  −20.4..−20.5 dBFS fresh (+13.0 dB). `logcat` confirmed `setProfile`,
  `getXMLProfileParams`, and `setParam` applied. Note that the user's saved
  `spatialProfile` was `-1` (unset) and louder mastered Apple Music Atmos
  tracks (`ProcessingMode=9`) trigger less leveler gain than quiet tones.
- **Settings menu & Manage system audio (`0.30.0`)**: added header gear
  icon, `Settings` dialog, `SystemAudioManager` (`RootEngine` protocol
  `0x4551000e`), and `SystemAudioTest`. Fixed all blocking review findings
  (retry `closeEffect()`, `StereoBypass` handle adoption, dead-handle
  recovery, `spatializerChangedByUs`, `Monitor` `!enabled` `pending`/thread
  safety, and `SecurityException` handling). Live OPPO UI test verified
  ON → OFF → ON (`OplusAudioX` clients `1 → 2 → 1 → 2`, disabled/idle,
  clean snapshot/restore) and left **Manage system audio** ON as requested.
  `SPATIAL_AUDIO_MAIN` is permission-gated by
  `com.oplus.permission.safe.SETTINGS`.
- **Still unverified**: live Apple Music E-AC-3 JOC (`ProcessingMode=9`)
  four-profile switching while A2DP is connected, gapless Atmos→stereo
  transitions, soft/cold reboot with `Studio-bt3.zip` + `0.30.0`, and
  greying out ColorOS Settings UI itself.

## Prior baseline · 2026-12-18 · Studio 0.29.0 routing separation verified digitally

**Stereo/Atmos routing separation and volume spike fixes are implemented,
deployed, and digitally verified on the OPPO.**

- Studio 0.29.0 (`versionCode=43`) and `build/Studio-bt3.zip`
  (`libstudiolfe.so` SHA-256 `955247ec3bb2b69848d940d8fa4716f0e6b526789d5d29468122a5b963e0553a`)
  are installed and active (`spatial-active`, `verified`). `build/Studio-bt2.zip`
  and `build/libstudiobt.so` remain untouched for rollback.
- On A2DP, stereo now defaults to direct FL/FR and skips Xiaomi Dolby
  completely (`direct` path, zero FMQ calls) independently of EQ power,
  pauses, resumes and song changes. Atmos / 7.1.4 always routes to Xiaomi
  Dolby with TX width and bass forced to zero, even with no saved profile.
  The Bluetooth **Use Studio** binaural option is removed; Dynamic, Movie,
  Music and Voice stay available on 7.1.4 only.
- Fixed a stereo status subtitle precedence bug in `Panel.java` flagged by
  adversarial diff review (`Surround=0, Bass>0` and `!adjustable` were masked
  by `Surround off`).
- All three native tests (`bluetooth_route_test`, `speaker_lfe_test`,
  `bluetooth_render_test`) passed with clang++ C++20 `-Wall -Wextra -Werror -fsanitize=address,undefined`;
  `companion/test/host.sh`, `build-root.sh`, `build-level.sh`, `build.sh`, and
  `product.effect.studio_module.test_studio` (14 tests) all passed.
- See [the 0.29.0 digital measurements and Apple Music check](../evidence/oppo-live/speaker/bluetooth.md#stereo-and-atmos-routing-separation--0290).
  `OutputLevelTest` passed all 5 modes (`default`, `stable`, `change`, `hold`,
  `atmos`) with `underruns=0`: stereo stayed at −39.4 dBFS with **zero**
  pause/resume (+13.9 dB) or session-change (+17.4 dB) spikes and zero Dolby
  blocks; unhinted non-front 7.1.4 latched to Xiaomi Dolby (`direct=0 dolby=89`)
  and faded cleanly back to direct stereo on `source=2` (`direct=64 dolby=89`).
  Two muted live Apple Music 44.1 kHz stereo starts ran `direct=146 dolby=0`
  and `direct=94 dolby=0` (even across initial start timeouts).
- **Note on module reload**: restarting `audioserver` while A2DP is
  disconnected can leave `AudioPolicyManager` attached to a closed speaker
  `SPATIALIZER` handle when A2DP reconnects; toggling
  `setSpatializerEnabled(false)` then `(true)` reopened a live A2DP thread.
- **Still unverified on 0.29.0**: live Apple Music 7.1.4 track switching and
  gapless Atmos-to-stereo transitions (user queue was preserved), live Apple
  Music Atmos with `spatialProfile` unset, soft/cold reboot with
  `Studio-bt3.zip`, and physical headphone listening.

## Prior handoff · 2026-12-18 · stereo and Atmos routing

**Next task is implementation.** The user's latest audio requirement supersedes
the optional Studio binaural renderer described below.

- Stereo must bypass Xiaomi Dolby. TxDolby / Dolby Mobile is the only
  requested stereo enhancement. Bass and Surround both at zero should give
  transparent stereo. Preserve the user's adjustable EQ and per-output settings.
- Atmos / 7.1.4 must use Xiaomi Dolby, with **no TxDolby**, even with
  no saved Dolby profile. Keep Dynamic, Movie, Music and Voice available
  on 7.1.4 only. Remove the Bluetooth **Use Studio** binaural option.
- Address the volume jump on pause, resume, song changes and EQ toggles.
  Keep stereo direct independently of EQ power. Do not boost by a fixed gain.
  The user wants digital measurement without a microphone.
- The user requested a handoff before implementation. No routing fix has
  been made or deployed since the measurements. Last implementation
  `ee1ef2a`, last digital test commit `c39864a`. Local commits only.

### Verified baseline

The rooted OPPO has Studio 0.28.0 and the combined KernelSU module from
`build/Studio-bt2.zip`. Module payload, active overlay and recovery guard
verified. No reboot test on this build. Last observation was paused Apple
Music, A2DP, Spatial on, volume 40/160, 44.1 kHz spatialized stereo, flat
10-band Bluetooth EQ, Bass and Surround zero, saved Dolby Music profile.
Recheck before acting. Do not assume headphones are still off. Avoid
interrupting active playback. Preserve queue, settings and volume.

Read [the actual digital measurements](../evidence/oppo-live/speaker/bluetooth.md#stereo-level-difference--0280).
A synthetic front-pair signal on the live 12-channel spatializer measured
−39.4 dBFS direct and −22.1 dBFS through Xiaomi Music. Inserting or
removing flat EQ made no difference on a fixed renderer. The 17.3 dB gap
is signal-specific. The particular Dolby algorithm causing gain is unknown.
The 50 ms meter showed a fade on pause, a +13.9 dB excursion on delayed
resume, and +17.4 dB on a simulated session change. Holding direct stereo
across the same change eliminated that rise. These are controlled digital
tests, not measurements of a specific Apple Music song or headphone SPL.

### Implementation map and risks

1. Read `companion/RootEngine.java`, `SpatialProfile.java`, `DedicatedEffect.java`,
   `Monitor.java`, `Panel.java` and `product/effect/spatial/{speaker_lfe.cpp,speaker_lfe.h,bluetooth_route.h}`.
   Currently layout 2 means direct stereo, 12 means custom Studio binaural,
   0 releases to Xiaomi. `SpatialProfile.rendererLayout` returns 12 when
   no profile is selected. Fix this and the UI together. On legacy builds
   always send 0 for Atmos. Gate any changed native protocol by the exact
   adapter hash. Verify TX width AND bass are zero on Atmos. DedicatedEffect
   already checks the source channel count before enabling TX.
2. EQ off closes the root pipe and releases the renderer. A pause also
   clears selection. Native release holds up to 80 ms then fades over 512
   frames, STOP/RESET clears state. This loses direct stereo on resume.
   The adapter currently processes Dolby first and replaces its output.
   Prefer a native direct path independent of the EQ insert, with no stereo
   signal fed to Xiaomi. Preserve all channels and existing speaker LFE logic.
   Check the ordinary mixer separately. OReality bypass is in `StereoBypass`.
3. Both stereo and Atmos can arrive as 48 kHz 12-channel float, mask
   0x2d63f. The player mask in `Players.inspect` identifies the source
   later. The HAL does not reliably expose original source metadata.
   A possible startup policy is provisional direct FL/FR only while all
   other lanes are silent, immediately routing the entire first block with
   ANY non-front activity to Xiaomi. Latch Dolby through quiet passages
   and respect a confirmed 7.1.4 hint even with only front activity.
   This cannot prove stereo at startup. A front-only Atmos intro and
   gapless Atmos-to-stereo switch need explicit testing. Scope carefully
   because the spatializer is shared. Preserve device resets, stale hint
   handling, mixed-track safety and fail-safe routing. Do not switch off
   Android Spatial globally, which can prevent 7.1.4 delivery.
4. Keep `OutputSettings` isolation, profile popup behavior and hidden
   stereo profile. The proposed ColorOS Settings management/greying out
   was never implemented and is separate from this task.

### Local build and verification

Run `bash companion/test/host.sh`, `bash companion/test/build-root.sh`,
`bash companion/test/build-level.sh`, `bash companion/build.sh` and
`python3 -B -m unittest product.effect.studio_module.test_studio`.
Compile and run the affected native tests with clang++ C++20, warnings
as errors and address/undefined sanitizers. Cover cold start, long pause,
power, session replacement, stale commands, all non-front lanes, silent
Atmos passages, and speaker LFE. Update old expectations in
`companion/test/PresetTest.java` and native tests.

The ignored local kit uses `build/studio021` (dependencies symlinked into
temporary storage). The cross lab is the directory matching
`/private/tmp/atmos-aidl-product.*/lab` with `include/android/binder_interface_utils.h`.
Use `product/effect/spatial/build_lfe.sh` as documented in the
[module guide](../product/effect/studio_module/README.md). After validation,
pin the new hash in both `build_zip.py` and `SpatialProfile.java` and
rebuild the APK. Keep previous kit and rollback available. Example inputs:

```sh
python3 -B product/effect/studio_module/build_zip.py \
  build/studio021/libatmoseqlab.so build/Studio-bt3.zip \
  --spatial build/profile-control/base4/spatial \
  --speaker-dap build/spatial/odm104/out/dax-default.xml \
  --lfe build/libstudiobt.so
```

Use the existing firmware, payload, idle, recovery and rollback checks.
The live module is `/data/adb/modules/atmos_studio_eq`. Verify with
`sh "$MOD/spatial.sh" verify`, check status and monitor processes.
The previous upgrade backed up the old payload, used idle-checked
`spatial.sh rollback`, waited for the previous monitor lock to release,
then activated via `action.sh`. Never replace a mapped library in place.
Keep firmware, media, captures, identifiers and signing material out of Git.

For the audible lab test, reconfirm an idle route and safe headphone
conditions. The probe is `companion/test/OutputLevelTest.java`. Push only
`build/OutputLevelTest.jar` to a temporary phone directory and run as root
with `CLASSPATH="$dir/OutputLevelTest.jar:$apk" app_process /system/bin local.audio.atmos.OutputLevelTest`,
where `apk` is the installed base APK path from `pm path local.audio.atmos`.
Compare no argument, `stable`, `change`, and `hold`. Adapt the probe if
the command protocol changes. Inspect the final A2DP SPATIALIZER 50 ms
power history and underruns. Earlier raw local logs are under ignored
`build/levels`. Then verify real Apple Music stereo and Atmos attachment
and transitions. Muted block counters alone cannot prove level continuity.

## Current state · 2026-12-18

Studio 0.28.0 and the updated combined module are installed. The panel
shows the selected output. Bluetooth and speakers now have independent
settings. Bluetooth 7.1.4 defaults to Dolby Music with Studio binaural
available from the profile popup. See the [muted playback checks](../evidence/oppo-live/speaker/bluetooth.md#studio-0280-output-and-transition-checks).
Audible tone and transition levels, gapless song changes and startup
after reboot remain unverified on this build.

Studio 0.27.1 was tested with the previous Bluetooth module. The Surround slider
now follows the selected Bluetooth media output during pauses. A muted
[slider test](../evidence/oppo-live/speaker/bluetooth.md#studio-0271-slider-check)
confirmed that the paused change took effect on resume without changing
speaker Surround.

Studio 0.27.0 and the combined module with Studio Bluetooth rendering are
the baseline for the [muted A2DP check](../evidence/oppo-live/speaker/bluetooth.md), which
confirmed two Apple Music 7.1.4 starts using the Studio binaural renderer
and two 44.1 kHz stereo starts using direct stereo with Surround off.
Keep Spatial enabled on the Bluetooth device for multichannel routing.
Listening quality and a reboot with this version remain unverified.

**KernelSU promoted the combined Studio module on the Find X9 Ultra.**
After a KernelSU soft reboot, Android registered both the Studio 0.21
insert and lab Dolby spatializer. The recovery guard started automatically
when absent. Studio 0.22.1 also started its playback monitor and root
helper automatically with the EQ enabled. The same helper followed live
Apple Music playback across stereo and 7.1.4 without a panel launch.
Studio 0.24.0 now puts the Dolby selector in the channel bar. A KernelSU
soft reboot verified fresh automatic startup of the companion, audio
effects, LFE adapter and recovery guard with this version installed.
The tuning directory permissions are fixed on the phone and in
the installer. Xiaomi DAP speaker settings and the LFE adapter are installed. All four profiles
produce distinct digital outputs on the Dolby reference clip. The boot-started
helper also attached to “Lucky” in Apple Music with all four profiles.
“Lucky” yielded no measurable LFE-only signal in the tested excerpts.
The 2L Atmos navigation track confirmed Apple Music delivers LFE to Studio.
Studio 0.26.1 was tested with the existing module. On ten Apple Music
stereo starts the median first OReality disabled reading was 62.5 ms.
Studio waited for idle on the shared single-track mixer and OReality
returned on all ten pauses. See the [speaker tests](../evidence/oppo-live/speaker/README.md).
A KernelSU soft reboot verified 0.26.1 automatic startup without a panel
launch. The same helper followed 7.1.4 JOC and stereo. Ten more stereo
cycles gave median bypass and restoration readings of 62 and 59.5 ms. **Include LFE** is
off by default and was left off after testing.

### Overnight verification and remaining work

Studio 0.26.1 completed [eight hours of muted speaker testing](../evidence/oppo-live/speaker/overnight.md).
All 536 segments passed, including 34 live Apple Music Atmos visits.
The remaining segments used silent stereo and 7.1.4 PCM. No monitored
process restarted and both mixer underrun counters stayed at zero.
Studio and its helper had bounded memory and constant descriptor counts.

Studio 0.26.2 was tested. It defers effect recreation when a timed-out
session remains in mixer standby. Both stereo and 7.1.4 resumed on the
same session in targeted tests. The overnight and soft reboot results
precede this update.

[Matched resource controls](../evidence/oppo-live/speaker/resource-controls.md)
on 0.26.2 reproduced socket growth with Studio stopped. Fresh 7.1.4
session inserts increased audioserver memory with both Studio and stock
EQ, even when disabled. The exact allocation site remains unresolved.
Use `companion/test/resources.sh` to include swapped memory and separate
socket counts from other descriptors.

Studio 0.26.3 was tested. A [balanced replication and reuse test](../evidence/oppo-live/speaker/reuse.md)
did not reproduce the twofold memory gap. The companion now holds one
disabled insert across short pauses of the same automatically followed
track. Apple Music reused one insert across four starts. Fresh sessions
still incur creation costs. A KernelSU soft reboot confirmed automatic
0.26.3 startup with zero Studio panel launches. Four live Apple Music
starts per route reused one insert per session, restored OReality on
stereo pause and released each insert after the hold. The overnight
run still applies to 0.26.1.

1. Compare long uninterrupted streams with short sessions and investigate
   retained platform allocations before changing session lifetime.
2. Exercise clean installation and rollback on a disposable test image.
   Keep physical cold boot separate because root is temporary.

**Baseline on 0.26.1** — Six muted 2L navigation play/pause cycles wrote
2,340,480 spatializer frames with zero partial or empty underruns. Both
effects were active in all 12 playing snapshots. Studio and helper PIDs
stayed stable. Open file counts held at 122 and 67 after cycle one.
From cycles one to six Studio PSS rose from 6,529 to 7,389 KiB and helper
PSS from 47,951 to 50,990 KiB. The helper began at 56,806 KiB before
playback. This short run cannot establish a leak. The track returned
to 2.949 s after each cycle. Companion, LFE, preflight, recovery and
14 module tests passed. The signed local debug APK matched the phone.

**Still unverified** — cold boot, automatic creation of both overlays
from bare stock at boot, listening through physical headphones, Apple
Music latency and audible profile differences. The phone has temporary root. Rebooting
can require restoring root. The local effect uses the earlier compatibility
change and remains experimental.

On the Oppo, the unmodified Xiaomi software spatializer now reproduces all 24
headphone-profile captures byte for byte in the offline lab when its ODM tuning
file is staged and a process-local property shim satisfies the vendor check.
The private spatializer service links that shim and its vendor profile backend
passes the profile bridge tests on the emulator. The independent model remains
a 98–99% fallback. The private vendor service also completed live synthetic
AAudio playback on the phone for all eight layout/profile combinations. Apple
Music and Studio do not use the private service route. The earlier Apple Music test used the
system output and verified 48 kHz 7.1.4 JOC playback.

### Background · native phone route

The unmodified vendor check rejects the emulator's platform identity with both
HyperOS 3 and HyperOS 4. The new `native-compatible` RoomLab worker keeps the
platform identity and applies a lab-only in-place patch to
`DlbGenClass2::propIsMatched` after loading the vendor library. The check then
logs PASS and profile processing stays enabled; the vendor library file and
device properties are unchanged. The disposable worker policy grants `execmem`
for this patch. This is a compatibility workaround, not an authorized vendor
implementation.

Both matched emulator images now pass the check with DMS reachable and render
native blocks. The OS3 and OS4 paced A2DP session suites completed all five
trials with `timing=1`, and 15-second AudioTrack plays reached 1,518–1,527
native hops with zero underruns. A worker kill on OS4 fell back after 699 hops
with a 96-frame fade; the next play reattached with 1,527 hops. The earlier
private lab identity-shim build also passes; the platform-identity control now
uses the patched worker.

The bypass-free `native-fallback` RoomLab mode is deprecated. It kept the
unmodified vendor check and platform identity; on a failed check, the worker
replaced the vendor effect with the independent Music model and retried open.
In the matched OS3 image, RoomLab AudioTrack recorded the FAIL diagnostic,
`fallback model compatibility=-1`, 1,518–1,527 model hops and zero underruns.
Killing the worker at 768 hops produced the 96-frame stock blend and the next
play reattached with 1,518 hops. This supplied the independent Music model,
not native Xiaomi accuracy; the active lab route is now the
compatibility-enabled system spatializer.

The private vendor service also completed live synthetic AAudio playback on the
physical Oppo: all eight vendor layout/profile runs matched their offline
expected output with zero AAudio underruns. The sink queue measured about
106 ms median and 122–123 ms p95 over 2,886-frame buffers. The phone's current
speaker route and zero music volume were unchanged; this verifies processing
and AAudio queueing, not headphone acoustic output or Apple Music. The
independent reference model also passed all eight live profile runs on the
phone.

## Milestones

### 2026-12-16 · Studio 0.26.0 soft reboot

After a KernelSU soft reboot, Android started the companion from its
boot receiver. The same helper passed [live stereo and Atmos tests](../evidence/oppo-live/speaker/README.md)
without a Studio panel launch. Automatic OPPO bypass and restoration
worked across pause, resume, stop and a direct stereo-to-Atmos switch.
The existing recovery guard survived the reboot.

### 2026-12-16 · Automatic stereo bypass

Studio 0.26.0 bypasses the shared OPPO effect for ordinary stereo on a
confirmed single-track mixer. [Live Apple Music tests](../evidence/oppo-live/speaker/README.md)
verified pause, resume, stop, preservation of an initially disabled effect,
Atmos playback and a direct switch from stereo to Atmos.

### 2026-12-16 · Studio 0.25.2 and OPPO speaker routing

The Dolby popup stays open across choices. The selected highlight slides
without moving the controls. Verified the animation across four profiles
on the phone and restored the original unset preference. During Apple Music
Atmos playback the [OplusAudioX mixer](../evidence/oppo-live/speaker/README.md)
stayed idle. A temporary bypass left Dolby playback running. OPPO control
was restored afterward.

### 2026-12-16 · Optional speaker LFE mix

Updated the live module after idle checks and verified its recovery guard.
The Studio picker now saves Include LFE separately from the Dolby profile.
The [eight 2L passes](../evidence/oppo-live/speaker/README.md) confirmed that
Movie retains its native LFE with either setting. Dynamic, Music and Voice
include the isolated tone only when enabled. The companion host tests,
adapter tests, 14 module tests and installed profile pipe test passed.
The updated pair was activated without rebooting the phone.

### 2026-12-16 · Apple Music after the Studio 0.24.0 soft reboot

Only Apple Music was opened. A temporary controller replayed “Lucky” by
Britney Spears from 1:00 for ten seconds per profile at volume 10/160.
All four passes showed the Dolby E-AC-3 JOC decoder, a 48 kHz 7.1.4
insert controlled by the boot-started helper, ten-band processing and
zero partial or empty mixer underruns. The adapter ran on 508/508 blocks
in Dynamic and 509/509 each in Music and Voice. Movie used native LFE
with no additional fold on its 508 blocks. These counts measure routing,
regardless of whether any LFE samples are nonzero.

Separate passes temporarily controlled the existing insert to solo LFE
near 1:03 and 1:41. The spatializer output meter showed no detectable
signal during the LFE windows. At the second passage it registered the
front-left solo and the restored mix in each profile. This does not
locate the silence upstream or establish what is in the original master.
See the [isolated speaker tests](../evidence/oppo-live/speaker/README.md)
for a known nonzero LFE input. No microphone or stream recording was used.

### 2026-12-16 · Studio 0.24.0 and LFE soft reboot

The selector opens below the channel bar and folds away on selection or
Clear. Before reboot, a phone check confirmed that selecting Music sent
profile 2, the selected name appeared in the bar and Clear restored the
unset preference. The companion host tests and APK build passed.

After closing the panel and checking idle audio, stopped only the previous
recovery pair and timer and verified the lock was free. KernelSU soft
reboot preserved the kernel boot ID and restarted Android and the audio HAL.
Android recorded a BootReceiver launch and a foreground Monitor start with
reason BOOT_COMPLETED. The app owned a new RootEngine. The new module
monitor held the lock, wrote spatial-active and started a polling guard.
No manual module Action or Studio activity launch followed reboot.

Android registered one Studio and one Dolby spatializer. The HAL loaded
both libraries and the pinned LFE adapter. The installed profile setter
selected Movie, Music, Voice and Dynamic in that order for four 16-second
passes of the same 48 kHz Dolby reference excerpt. All reached 768,000
frames on the phone speaker with zero AudioTrack underruns. Movie used
mode 15 and no adapter mix. The others used mode 1 with the mix enabled.
The module, guard and helper remained healthy after playback. System
volume remained 10/160 and the saved profile remained unset. Apple Music
had no active session after reboot. The clip player used AudioTrack, so
this run did not retest Apple Music session attachment.

### 2026-12-16 · Speaker LFE preservation

The installed adapter folds the LFE channel into the fronts before the
nonvirtualized 7.1.4 speaker downmix. The DAP XML is unchanged. Movie
continues to use its own virtualizer. All 12 test inputs now reach stereo
in all four profiles. The same 16-second Dolby clip completed four live
passes with no underruns. See the [speaker checks](../evidence/oppo-live/speaker/README.md).
The active overlay and persistent module were updated and verified after
an idle audio restart. The subsequent soft reboot is recorded above.

### 2026-12-16 · Xiaomi DAP speaker profiles

Transferred the four matched ODM speaker endpoints into the OPPO software
spatializer and installed the selected build in the active overlay and
persistent module. The original Xiaomi hardware DSP remains unmeasured.
The [comparison](../evidence/oppo-live/speaker/README.md) includes the exact
speaker settings and a separate variant retaining virtualization. The
initial transfer omitted isolated LFE in Dynamic, Music and Voice.

All four live AudioTrack runs of the same Dolby clip reached 768,000 frames
on the built-in speaker with zero underruns. Movie used mode 15. Music,
Voice and Dynamic used mode 1. Module verification passed, the monitor
and recovery guard were running, and Apple Music remained paused at
98,702 ms with volume 10/160. This test reloaded audio without rebooting.

### 2026-12-16 · Restored speaker tuning

The overlay installer assigned mode 0644 to the Dolby directory. The
non-root audio service could not traverse it to load the tuning XML.
The old check verified mount identity and effect registration but missed
the permissions. The corrected script sets directories to 0755, files to
0644 and labels the copied subtree. Readiness now checks both modes.

Updated the active overlay and installed module script, restarted audio
after the idle checks and verified Studio, the guard and the spatializer.
Apple Music playback changed from processing mode 1 to 15 and all four
commands reached the parameter cache. The separate phone renderer test
used the same module library and the same 16 seconds of a Dolby Atmos
reference clip for all four profiles. See the [measurements](../evidence/oppo-live/speaker/README.md).
The updated installer has passed host checks. Boot activation with the
new script still needs a separate test.

### 2026-12-16 · Matched speaker levels and Studio 0.23.0

On the Find X9 Ultra, Apple Music replayed 1:00–1:10 of Britney Spears’
“Lucky” at volume 10/160. A command-line harness used Studio 0.22.1’s
profile setter with the panel closed. Each profile had three runs set
before playback and a fourth switched about 1.2 seconds into playback.
All 16 runs showed the expected HAL profile ID, an active Studio insert
and Dolby processing with mask `0x2d63f` and mode 1.

AudioFlinger reported signal power on the SPATIALIZER output thread every
50 ms to 0.1 dB. To align each trace to a separate Dynamic pilot, maximize
Pearson correlation over zero-based bins 8–33 within ±6 bins. Observed
shifts were zero or one bin. The [level data](../evidence/oppo-live/apple-music/profile-levels.csv)
start at aligned bin 35 and end at 164, excluding the alignment interval
and profile switches. Offsets are relative to the first scored bin.

All 16 traces matched across all 130 windows. Each profile averaged
−80.39 dB using `10 * log10(mean(10 ** (dB / 10)))`. All six pairs had
0.0 dB RMS and maximum absolute differences at the meter’s precision.
Dynamic at volume 8 averaged −83.28 dB, a 2.89 dB drop. Equal power leaves
waveform, tonal, spatial and acoustic differences unresolved. This test
covered only the phone speaker route.

After installing Studio 0.23.0, tapping Movie, Voice, Music and Dynamic
sent HAL IDs 1, 3, 2 and 0. Clear restored the unset preference without
another command. The foreground monitor remained active after closing
the panel. The spatializer passed verification and Apple Music was paused
at its original 98,702 ms with volume restored to 10.

### 2026-12-16 · Apple Music after automatic Studio startup

On the Oppo speaker route, the boot-started helper attached to “Go Easy”
and reported 31 bands, two channels and 125 blocks. “Lucky” by Britney
Spears opened the JOC decoder. Apple Music reported spatialized 48 kHz
audio with mask `0x2d63f`. AudioFlinger showed an active spatializer track
and an enabled, unsuspended Studio insert on the same session. Its
controlling client was the original helper.

A temporary command-line harness called the installed APK's
`SpatialProfile.apply` without launching the Studio panel or creating
another EQ insert. The following counts were logged after each matching
HAL `setProfile` event on a continuous playback session.

| Profile | HAL ID | Cumulative Dolby process calls |
| --- | ---: | ---: |
| Movie | 1 | 10,500 |
| Music | 2 | 11,000–11,500 |
| Voice | 3 | 12,000 |
| Dynamic | 0 | 12,500–13,000 |

Each processing report showed `ProcessingMode=1` and the 12-channel mask.
The mixer reported zero partial and empty underruns. Pausing released
Studio. On resume the same helper reported 10 bands, 12 channels and two
blocks at first confirmation. Dolby reached 14,500 calls. Playback was
paused again. The saved profile stayed at **Leave unchanged** and the
last command was Dynamic. The test verifies delivery and ongoing DSP
activity. It does not measure acoustic differences between profiles.

### 2026-12-16 · Companion startup after KernelSU soft reboot

Updated the installed companion from 0.22.0 to 0.22.1 in place. Before
reboot the EQ preference was enabled and the service was absent. Android
registered the new receiver and granted `RECEIVE_BOOT_COMPLETED`.

After the soft reboot, Android recorded a process start for `BootReceiver`
and a foreground service start for `.Monitor` with reason `BOOT_COMPLETED`.
The companion owned a running RootEngine helper. Neither the panel nor a
module Action was launched. The existing recovery guard retained its lock
and continued polling. Android listed exactly one Studio and one Dolby
implementation. The decoder reported `ready`. No playback was active, so
the test did not measure live EQ processing. Cold boot remains untested.

### 2026-12-16 · Two live KernelSU soft reboots with Studio 0.22.0

The kernel boot ID stayed the same across both runs. Android reported
boot completion, the user was unlocked and SELinux remained enforcing.
The Studio and spatializer mount IDs survived. Both fresh audio HALs
mapped the two libraries. No module Action or manual boot hook was used.

- First reboot promoted the staged update. The original recovery monitor
  and guard survived and continued polling. The old status timestamp
  alone could not demonstrate a fresh monitor start.
- Before the second reboot, stopped only the original monitor pair and
  confirmed its lock was free. KernelSU logged execution of the promoted
  module's boot hook. A new monitor and guard started after audioserver,
  acquired the lock and wrote a fresh `spatial-active` status. Android's
  effect registry reported exactly one Atmos EQ Studio implementation
  and one Dolby Laboratories Spatializer. Decoder status was `ready`.
- The companion was running before the first reboot. It remained enabled
  but had no running foreground service after either reboot. Android
  reported no boot receiver for the installed app. Effect registration
  does not establish attachment to an Apple Music session.

### 2026-12-16 · Phone recovery, boot installation and Studio profiles

- **Live recovery.** Detached the temporary ODM tuning bind while audio was
  idle. The first run restored stock but failed verification because the
  stock library maps from ODM. With that path corrected the guard detected
  the loss, removed the remaining overlays and restarted both audio
  services. Both PIDs changed. The Oplus UUID, original Studio effect-tree
  and config hashes matched. Studio verification passed. The packaged
  monitors also recovered from tuning loss. The final monitor reported
  `stock-restored`, `spatial-inactive` and set the retry marker.
- **[KernelSU installation](../product/effect/studio_module/README.md).**
  Verified that a blocked boot retains Studio and leaves Oplus selected.
  Explicit retry started one monitor. A repeat Action reused it. KernelSU
  installed the combined ZIP in its update directory. The scripts, Studio
  library and eight spatializer input hashes matched. After removing the
  one-boot Studio overlay, running the staged boot hook loaded both layers
  from stock. The monitor reported `spatial-active`. The module update was pending
  at that point. The subsequent soft reboot results are recorded above.
- **[Studio 0.22](../companion/README.md#spatializer-profiles).** The installed
  helper returned unavailable for all four profiles on Oplus. With the
  Dolby system effect active, the phone logged `setProfile` for IDs 2, 1,
  3 and 0. Selecting Music in the UI also produced ID 2. Android's getter
  returned an invalid-parameter error, so Studio reports a sent command
  without claiming readback. The final build passed the session and
  profile-only pipe checks. No volume or route setting was changed.
- **Scope.** The [guard](../product/effect/spatial/README.md#recovery-and-reboot)
  waits for confirmed idle audio. A hung AudioFlinger, silent DSP output,
  a killed monitor or a mid-playback fault can still require manual
  recovery. Host fixtures cover calls, active tracks, recording, incomplete
  dumps, hash changes, transient errors, stale workspaces and module gates.

### 2026-12-16 · Apple Music through the system spatializer on the Oppo

- Added [patch_vendor.py](../product/effect/spatial/patch_vendor.py) and
  [oppo_spatializer_trial.sh](../product/effect/spatial/oppo_spatializer_trial.sh).
  The one-boot trial stages a locally patched Xiaomi spatializer and its six
  non-platform dependencies, the ODM tuning XML, and an edited
  `audio_effects_config.xml` in temporary overlays. It requires temporary
  KernelSU root and an idle audio system; rollback unmounts the three layers
  and restarts the stock effect.
- The registered effect was `Spatializer` / `Dolby Laboratories` with UUID and
  type `ccd4cf09-a79d-46c2-9aae-06a1698d6c8f`. A synthetic 7.1.4 AudioTrack
  reported `canSpatialize=true`, routed through the `SPATIALIZER` output thread
  and reported zero underruns. Apple Music then played an Atmos track: the JOC
  decoder opened (`ddpdec_open JOCD_MODE`), the player reported
  `isSpatialized=true` and channel mask `0x2d63f`, the spatializer output
  thread had one active track, and `DlbSpatializerProcess` processed more than
  5,000 blocks with `ProcessingMode=1`. Atmos EQ Studio stayed attached and
  processed 10 bands across 12 channels.
- `SpatializerEffectImpl::createContext()` calls `DlbGenClass2::check()`. The
  local library's `propIsMatched` returns true, making the check pass. The
  library's PASS log is gated by `persist.vendor.dolby.loglevel` and was not
  emitted on the phone; the same local library logged PASS in the private
  service.
- Rollback restored the stock Oplus spatializer and matched the original
  config and effect-tree hashes. The trial used the current speaker route; it
  did not establish headphone acoustic output, Apple Music latency or a
  production route. The local compatibility patch is a lab-only workaround.
- No automatic fallback was added for a failed spatializer effect, and the
  tmpfs overlay is one-boot only. The effect survived an active-overlay audio
  HAL reload, while explicit rollback restored stock; reboot would discard
  the temporary mounts.
- The committed trial script was rerun to revalidate both cases. Apple Music's
  Atmos track (`Lucky`) reported `isSpatialized=true`, channel mask `0x2d63f`,
  an active `SPATIALIZER` output track, and continuing
  `DlbSpatializerProcess` calls. The stereo control (`Go Easy`) reported
  `isSpatialized=false` and channel mask `0x3`, left the spatializer output
  thread idle (`activeTracks:0`), and played through the normal mixer with
  Atmos EQ Studio and OplusAudioX. The overlay was rolled back after both
  runs.

### 2026-12-16 · AAudio burst sizing

The custom emulator repeated the 8,640-frame burst after the first
second. The old 3,840-frame bridge fell back before processing a block.
The reference client now sizes the queue from the negotiated output
buffer before starting playback. Both muted Android 17 images passed
eight normal and eight forced-disconnect runs each. Normal runs checked
288,000 wet samples per trial. All 32 runs reported zero underruns.

| Emulator | Sink buffer | Bridge delay | Worker release to local mix |
| --- | ---: | ---: | ---: |
| RoomLab | 8,196 frames | 190 ms | 42–122 ms |
| SpatialLab | 4,360 frames | 110 ms | 92–112 ms |

The reference profile adds another 30 ms before the sink queue. Host
tests with address and undefined behavior sanitizers passed, including
the 80 ms sizing result for the earlier Oppo buffer of 2,886 frames.
The concurrent stock path retains a separate 120 ms queue. The phone
was not tested here. The local mix does not establish system spatializer
fallback or native Xiaomi processing of Apple Music.

### 2026-12-16 · Silent AAudio timing and worker loss

The phone timing diagnostic checks idle audio and zero speaker volume
before each trial. It measures synthetic processing in a separate buffer
and writes silence to AAudio. The Oppo passed the read-only check. No
phone playback or route change was made in this test.

The reference-only build omits the identity shim. On the muted stock
Android 17 emulator all eight silent trials verified 288,000 processed
samples each with no fallback or underruns. The separate eight normal
and eight forced-disconnect profile runs passed. All disconnects reached
the local mix 3,936 frames (82 ms) after the release request, including
the 96-frame fade. This tests the private bridge, not system fallback.

On the custom RoomLab image the first stereo trial saw an 8,640-frame
callback burst. It failed with zero processed blocks despite no reported
underruns. The 3,840-frame bridge delay cannot cover that burst. No
Apple Music or Bluetooth timing is established by these measurements.

### 2026-12-16 · Live vendor playback through Oppo AAudio

- Added `--vendor-live` and `--model-live` to the private spatial runner. Both
  open a temporary shell-owned AAudio stream on the phone, play three seconds
  of synthetic 48 kHz input per request, and compare live output against an
  offline reference. The runner leaves system audio configuration unchanged.
- On the idle Find X9 Ultra, all eight vendor layout/profile requests (stereo
  and 7.1.4, profiles 0–3) logged `check Dolby Security Check is PASS`, matched
  the offline expected output (`exact=1`) and reported `xruns=0`. Each run
  verified 288,000 wet samples. AAudio reported 2,886-frame buffers,
  962-frame bursts, and sink queue medians of 105.48–106.77 ms with p95 of
  121.22–123.10 ms across 258–260 samples.
- The independent reference model also passed all eight live profile runs
  with `exact=1`, `xruns=0` and queue medians of 106.00–107.05 ms (p95
  122.00–123.04 ms). These runs use no vendor library or identity shim.
- The Oppo played through its current speaker route with STREAM_MUSIC speaker
  volume at 0. This validates the live processing and AAudio queue but not
  audible headphone output, Apple Music routing or stock fallback during
  system playback.

### 2026-12-16 · AudioTrack fallback and track endings

The muted Android 17 emulator ran the HyperOS 4 `native-verified`
control from `48b0f99` with the original worker policy, virtual wired
headphones and 4,096-frame buffers. DMS responded, the vendor rejected
the platform and no Xiaomi blocks ran. Studio attached during two
15-second 7.1.4 AudioTrack plays. Each submitted 720,000 frames with
zero reported underruns. The first used the stock relay. Reconnecting
the virtual headphones opened the original stock queues directly.

In a separate pair of tracks the first marker, 40 ms before the end,
never reached the buffered relay when the player released immediately.
Neither track reported an underrun. Holding each stopped track for
600 ms preserved both markers. Both peaked after 4,872 frames (101.5 ms)
with buffering and 776 frames (16.17 ms) with the direct relay. The
buffered control also exceeded the 75 ms worker startup budget on the
held run. Both runs stayed on stock. These counters measure the effect
return, excluding Bluetooth and the physical output. The app controls
track lifetime. Apple Music's release timing remains unverified.

### 2026-12-16 · Platform-compatible native worker

- Added the `native-compatible` RoomLab mode. It keeps the emulator's platform
  identity and patches `DlbGenClass2::propIsMatched` in the loaded vendor
  library at runtime. The vendor library file and device properties are not
  modified. The disposable worker policy grants `execmem` for the in-place
  patch, and the worker logs `compatibility patch=1`.
- With matched HyperOS 3 and HyperOS 4 images, DMS was reachable, the ODM tuning
  was selected, the check reported PASS and `compatibility=1` on every open.
  Both paced A2DP session suites passed all five trials (`timing=1`).
  15-second AudioTrack plays reached 1,518–1,527 native hops with zero
  underruns; on OS4 a worker kill at 699 hops produced the 96-frame blend and
  the next play reattached with 1,527 hops.
- `native-verified` remains the unmodified-check negative control. This
  addresses the emulator platform-compatibility blocker; the physical phone
  route and Apple Music integration remain untested.

### 2026-12-16 · Independent model fallback for a rejected vendor worker (deprecated)

- Added the `native-fallback` RoomLab mode. It loads the unmodified vendor
  effect with the platform identity; when the vendor check fails, the worker
  replaces that effect with `makeReference()` and retries open. The vendor
  library, check and device properties are unchanged, and no `execmem` or
  runtime patch is used.
- On the matched OS3 image, AudioTrack logged the FAIL diagnostic and
  `fallback model compatibility=-1`, then completed 1,518–1,527 model hops
  with zero reported underruns over 720,000 frames. Killing the worker at 768
  hops produced the 96-frame stock blend; init restarted it and the next play
  reattached with 1,518 model hops.
- This bypass-free mode is deprecated; use `native-compatible` for the active
  lab path. It supplied the
  independent Music model, not native Xiaomi accuracy; the physical phone
  route remains untested.

### 2026-12-16 · HyperOS 4 headphone route

The OS4.0.6.0.XPAMIXM OTA payload and ODM partition matched the
[recorded checksums](../evidence/ota-verification.txt). The packaged AVD
image contained the matching software spatializer, DMS and ODM tuning.
The two HyperOS versions have different service and renderer binaries
but identical spatializer tuning. Both tests used the same verified
worker and adapter.

On the muted enforcing emulator with simulated A2DP, DMS was reachable
and the effect opened but rejected the platform. No Xiaomi blocks ran.
Stock output matched the HyperOS 3 control across 750 payload blocks
per trial. The next session with Studio went directly to stock and the
impulse peak moved from frame 1,256 to 296. Open to start took 38.508
and 6.251 ms. All deadlines were met, with a worst completion time of
15.988 ms. These are synthetic queue measurements before encoding.

### 2026-12-16 · Direct stock queues after native rejection

On the muted A2DP emulator the verified worker reached DMS and received
an explicit vendor rejection. It exported no rendering queues. The first
open retained its 960-frame staging block. The next open with Studio used
the original Oplus queues directly. The impulse peak moved from frame
1,256 to 296, removing 20 ms at 48 kHz. Both 750-block payloads had the
same digest. Open to start took 34.900 and 3.429 ms respectively, and
the slowest reply finished in 7.526 ms with no missed deadlines.
With the worker absent, both opens retried the connection and retained
the peak at frame 1,256. All four payloads matched and all deadlines
were met. These measurements exclude Bluetooth encoding and earbud latency.

### 2026-12-16 · Studio 0.21

The Oppo verified the temporary Studio effect and launched companion
0.21.0. The [silent tests](../product/effect/LAB.md) cover Dolby Mobile on
stereo carried in the front pair of a 12-channel insert. The phone was
paused at verification. Live Beo Grace slider response remains unverified.
This change leaves the Oplus spatializer in place.

### 2026-12-15 · Stereo through the ColorOS spatializer

On Beo Grace, ColorOS marked the two-channel Apple Music player as
spatialized and gave Studio a 12-channel session insert. Studio 0.20.1
now selects the stereo preset from the player mask and applies the
shared curve to every verified insert channel. The updated Oppo app
reported 31 bands and two source channels. AudioFlinger confirmed the
same session with Studio enabled, unsuspended and processing 960-frame
12-channel float buffers at 48 kHz. Dolby Mobile requires a two-channel
insert and stays off on this route.

### 2026-12-15 · Native A2DP compatibility control

The emulator's native-verified worker reached DMS twice with the
platform identity unchanged. The vendor returned a negative compatibility
result both times. The worker exposed no processing queues. Both
751-block runs matched the separate worker-absent image in output
fingerprint and peak frame 1,256, including a 960-frame staging delay.
The first worker-absent control missed two deadlines after a 38.133 ms
client wake delay. The repeat met all deadlines. The reference worker
also passed the five synthetic trials after forwarding the A2DP device
description through to the renderer. Native Bluetooth rendering remains
unverified.

### 2026-12-15 · Simulated A2DP channel responses

The muted emulator used the Oppo's 960-frame period and a synthetic
A2DP device description. The Oplus stock control and the independent
reference worker both returned all twelve isolated inputs to both ears.
Two runs produced identical reported peaks. Oplus favored the expected
ear by 9.7–14.1 dB for the four height impulses. Its center peaks
differed by 0.7 dB and LFE peaks were equal. Peak balance alone cannot
establish perceived elevation or distinguish front from rear.

In the repeat all 3,755 replies met the 20 ms target. The slowest
completion took 9.993 ms. A changed sample, missing insert and repeated
A2DP selection each triggered a 96-frame fade with zero mismatches
over 865,920 post-fade samples per trial. This checks the queues before
encoding. It does not measure Bluetooth latency, the physical earbuds
or native Xiaomi rendering. The A2DP switch is emulator-only.

### 2026-12-15 · Beo Grace after enabling spatial audio

After the user enabled spatial audio, two read-only checks matched a
live Apple Music JOC decoder and one 48 kHz 7.1.4 track to the Beo Grace
A2DP route. Studio used 12-channel float input and output. Oplus Spatializer
received 12 channels and returned stereo. Both effects used 960 frames
(20 ms) and were enabled and unsuspended. The ordinary A2DP mixer was
in standby. No OplusAudioX effect appeared on the active output.

Audio policy reported MULTICHANNEL with head tracking disabled. The
headphone spatial audio setting read 1. The visible A2DP inventory still
showed userEnabled false, so that field alone cannot predict activation.
ColorOS has separate speaker and headphone controls. Studio's Dolby
Mobile stage only runs with two input channels.

This verifies the stock headphone route. It does not establish individual
speaker contributions, internal Oplus or earbud processing, acoustic delay
or Xiaomi rendering. The experimental worker still accepts only analog
headphones. No phone audio setting was changed by the diagnostic.

### 2026-12-15 · Beo Grace spatialization eligibility

The [route probe](../runtime/spatial_probe/) reported multichannel support,
availability true and enabled false before and after the Oppo check.
At 48 kHz, Android accepted 5.1, 7.1 and 7.1.4 for both music and movie
attributes in PCM16 and float. Stereo returned false. The head tracker
was unavailable. The probe was removed after testing on the muted
emulator and the Oppo.

Audio policy listed an A2DP spatializer profile but reported level NONE
and zero active spatializer tracks. All visible A2DP inventory entries
were enabled. Redacted addresses prevented a unique device match.
The mechanism disabling the active route remains unresolved. A positive
format query does not demonstrate actual processing or latency.

### 2026-12-15 · Beo Grace over Bluetooth

With Beo Grace connected and Apple Music playing, the JOC decoder fed
48 kHz 7.1.4 to a regular mixer. Its A2DP output had two channels and
a normal frame count of 960. Android reported spatialization disabled
for this route, level zero and no spatializer output. OplusAudioX was
present. Studio and the Oplus spatializer were absent from the active
chain. Studio requires a spatialized player for its 12-channel path.
The user found no spatial audio switch for the earbuds.

The 20 ms mixer period does not measure the spatializer or Bluetooth
latency. This route bypasses the proposed spatializer adapter. No
playback, settings or effects were changed on the phone.

### 2026-12-15 · Other player layouts

On the muted emulator, direct factory calls to the unwrapped Oplus
effect crashed during descriptor access. The stock control therefore
used the existing Binder wrapper. Without the active channel count,
stereo, 5.1 and 7.1 gave identical fingerprints. With explicit counts
the fingerprints differed across layouts. The guarded adapter returned
the original queues and matched the stock control for stereo, 5.1,
7.1 and stereo again on fresh instances.

### 2026-12-15 · Binder death and replacement

Four OwnerLab runs in one emulator app process each accepted two real
Binder deaths and ignored a third notification held until a replacement
was active. The fixture shares the worker's ownership code. It does
not run the audio effect or restart the HAL.

The concurrent stock trial missed two deadlines with a 37.869 ms client
wake delay. After uninstalling the fixture and restarting the muted
emulator, the reference worker passed all five trials. All 3,755 replies
met the 20 ms target and all three fallback fades matched stock controls.
These runs do not establish what caused the scheduling delay.

### 2026-12-15 · Late worker replies

The adapter now checks the deadline again after reading the worker
output. In the muted reference emulator, the sixth trial delayed the
consumer past the deadline by 1.033 ms. The adapter rejected the
reply after 595 successful hops. The client verified the active prefix,
96-frame transition and stock tail. All 4,506 client deadlines across
six trials were met. All 9,000 delivered windows stayed within the
stock peak and energy limits. The wired update trial passed at 598
hops. Earlier runs did not record the exchange failure reason, so the
previous early fallback remains unexplained.

### 2026-12-15 · Worker queue ownership

The registered worker now watches the audio HAL's Binder handle. The
reference worker passed five muted emulator trials with 3,755 timely
replies. On a second image, simulated owner loss and a failed close
left the old queues pending. The next open retried cleanup and the
new session completed 1,500 hops with the uninterrupted control digest.

The final wired update trial on that image failed its transition check.
Processing had already fallen back after 115 hops instead of 598.
The slowest relay call took 11.994 ms against a 10 ms worker allowance
after stock. The exact cause is unconfirmed. All 1,328,448 post-fade
samples matched stock and all client deadlines were met. Actual Binder
death delivery and native worker recovery from HAL loss remain untested.

### 2026-12-15 · Direct adapter at 960 frames

The unity-gain direct session adapter now hands a 960-frame request
to stock on open. In the muted emulator, three synthetic runs matched
the three stock controls in output digest and impulse peak (frame 296
at 48 kHz). All 2,250 fallback blocks met the 20 ms deadline. The
slowest completion was 9.189 ms from schedule. All six effects closed
and were destroyed. This tests stock queue selection before playback.
The buffered adapter is still required for worker processing at 960
frames. Physical headphone timing remains unknown.

### 2026-12-15 · Buffered route changes

The buffered session relay now checks the device and insert before
returning queued audio. On revocation it replaces the queued worker
block with aligned stock and fades from the last delivered stereo
sample over 96 frames. A repeated wired description, one changed
insert sample and one missed callback each stopped the native worker
at 598 hops in the 960-frame emulator trial. The client verified the
uninterrupted prefix, transition samples and remaining stock output.

An initial 4,096-frame reconnect trial exceeded a stock limit in one
prepared window. The limiter now handles both parts of a 480-frame
window independently when it crosses a reply boundary. Three muted
reconnect runs then reported zero excesses across 3,547 complete
delivered windows. All three returned the reconnected marker at frame
5,792 with zero player underruns. These are virtual wired routes.

In the five-trial paced suite the client woke up to 65.827 ms late
during uninterrupted playback and missed three 20 ms deadlines.
The longest relay call in that trial was 5.272 ms. All three interruption
trials met their deadlines. The cause of the wake delay is unresolved.
An isolated repeat without ADB polling met all 3,755 deadlines. The
slowest completion was 11.101 ms. All 7,500 delivered windows stayed
within stock peak and energy limits.

### 2026-12-15 · Direct wired disconnect and reconnect

On unplug, the emulator repeated the wired headphone description.
The direct session adapter now revokes processing on every device
update and requires a fresh accepted wired selection for each start.

Two muted 7.1.4 trials stopped submissions at 282 hops, 130 ms before
the old effect received STOP. Each completed a 96-frame fade and
matched delayed stock across 15,744 post-fade samples. The player
reported wired → speaker → wired with zero underruns. These observations
do not timestamp the physical output switch or establish speaker gain.

After reconnect, leaving Studio detached gave zero playback hops.
Reattaching Studio produced 487 hops and a valid marker at frame 1,696.
Neither trial returned unexpected audio during the new route's silent
prefix. This guard covers the direct analog emulator experiment only.

### 2026-12-15 · Live Studio edits with the native worker

The muted 4,096-frame emulator used the companion's controller to switch
5 → 10 → 31 → 5 bands on one synthetic playback session. During the
31-band pass a −6 dB front-left trim changed the marker at the
spatializer input from 0.000023645773 to 0.000011850960 (−6.00 dB).
Both returns peaked at frame 1,696. The limited output peak changed
by −5.11 dB. This measures one impulse and does not establish the
frequency response or perceived loudness.

Continuous tones completed 640 native hops before Studio release.
Worker loss during a separate edit sequence produced a 96-frame fade
and 990,464 matching post-fade stock samples. The next flat trial
reattached and restored the original input peak. No trial reported
underruns, mismatched session blocks or excess level windows.
These trials used the controller without the app UI or Apple Music.

### 2026-12-15 · Headphone period diagnostic

`python3 runtime/bluetooth_route.py "$OPPO" --timing` now checks the
effect configurations on the current Apple Music route without storing
dumps. The frame parser read 4,096 frames (85.33 ms) across all four
ports of Studio and the RoomLab endpoint on a muted virtual wired route.
The full Apple Music and Oplus checks have only fixture coverage for this
option. No matching physical headphone observation was available.

### 2026-12-15 · Session fallback at a 20 ms cadence

The muted emulator's [paced session test](../product/effect/spatial/README.md#paced-session-comparison)
sent 960-frame blocks through Studio and the buffered native relay.
All 3,004 spatializer replies met the 20 ms deadline across four trials.
The slowest client completion was 8.665 ms from the scheduled start.
The active marker returned at frame 2,656, adding 49.17 ms over the
296-frame unbuffered stock peak. This includes one block of staging.

| Trial | Worker hops | Final 449 blocks matched delayed stock |
| --- | ---: | --- |
| Stock control | 0 | Reference |
| Continuous Studio | 1,500 | No |
| One changed sample | 598 | Yes |
| One missed callback | 598 | Yes |

Both interruptions at block 300 latched fallback through the end of
playback. Each 96-frame fade was followed by 864,768 matching samples
inside the relay. The client independently verified the final output
fingerprint against the stock control. No complete level window exceeded
stock. This synthetic queue test excludes AudioFlinger, real headphones
and Apple Music. It does not establish the Oppo's audio period.

### 2026-12-15 · Direct native session on the muted emulator

The [direct trial](../product/effect/spatial/README.md#session-latency-and-recovery)
removed one 4,096-frame buffer while keeping session comparison and
delayed stock fallback. At 48 kHz the synthetic marker peaked at frame
1,696 (35.33 ms), against stock at 776 (16.17 ms). Added effect latency
fell from 104.50 to **19.17 ms**. The pre-attachment control peaked at
the same offset with no raw worker response and was correctly rejected.

In a second build, the relay injected a 24 ms delay before stock
request 56. The longest measured relay call was 26.714 ms. Worker loss
and a second player joining both completed 96-frame fades. All 982,336
and 1,072,576 respective post-fade samples matched delayed stock.
The fresh marker after worker restart completed 504 hops and retained
the 1,696-frame peak. No player reported underruns and no complete
measurement window exceeded the stock level limits.

This path is limited to the emulator's 85.33 ms period. It puts the
stock queue wait back on the reply path. Its 80 ms timeout leaves little
margin for scheduling delays. Neither the Oppo's negotiated period nor
physical headphone latency has been measured for this route.

### 2026-12-15 · Native session timing and recovery

The [session trial](../product/effect/spatial/README.md#session-latency-and-recovery)
used synthetic 48 kHz 7.1.4 AudioTracks and the existing Xiaomi lab worker.
The muted emulator negotiated 4,096 frames. After attachment the stock
peak was at frame 776 and the raw and limited worker peaks were at 1,696.
The framework returned the peak at 5,792 frames (120.67 ms), adding
104.50 ms over stock. Markers before attachment and after release
produced the same return offset with no raw peak. The marker check now
rejects both controls.

| Event | Hops before fallback | Post-fade samples matching delayed stock |
| --- | ---: | ---: |
| Worker terminated during playback | 264 | 990,976 |
| Second app joined with one quiet impulse | 179 | 1,072,576 |
| Studio released before the marker | 632 | 449,728 |

All three runs completed a 96-frame fade with zero mismatches, measured
level excesses or reported underruns. The worker restarted without
replacing the audio server. A fresh track completed 504 worker hops.
The second app trial saw a route notification and one differing block,
so it does not isolate the cause of fallback.

These measurements cover the effect return only. Fallback keeps the
buffering delay. Physical headphone latency, Apple Music session
selection and protected playback through this route remain unverified.

### 2026-12-15 · Mixed audio detection without a route notification

The muted emulator now compares the synthetic Studio insert output
against the shared 7.1.4 input before sending playback to the independent
worker. With the lab's level notification response suppressed, a second
app adding one quiet sample changed exactly one block. Processing stopped
at 299 hops and stayed off when the inputs matched again.

| Trial | Different blocks | Worker hops | Delayed stock samples checked |
| --- | ---: | ---: | ---: |
| Selected player, then insert release | 0 | 631 | 843,328 |
| Second player with continuous tones | 50 | 205 | 1,269,312 |
| Second player with one impulse | 1 | 299 | 1,178,560 |

All three runs completed a 96-frame fade, with zero comparison errors,
underruns or measured peak and energy excesses. These are synthetic
sample checks. They cannot prove app identity, detect silent players
or guarantee matching buffers on the Oppo. The native Xiaomi worker and
Apple Music have yet to run with this check.

### 2026-12-15 · Session admission on the muted emulator

The [session test](../product/effect/spatial/README.md#session-admission-test)
used synthetic 48 kHz 7.1.4 tracks and the independent AIDL renderer.
The insert and spatializer shared an output handle. Two consecutive
insert blocks enabled processing. Losing the insert or receiving a route
change stopped submissions until the next start.

| Trial | Worker hops | Samples checked against delayed stock |
| --- | ---: | ---: |
| Unrelated app alone | 0 | 491,520 |
| Attach with two players active | 0 | 1,466,368 |
| Attach then release Studio | 632 | 859,264 |
| Another app joins during processing | 179 | 1,293,760 |

All comparisons matched. Playback reported zero underruns and no measured
window exceeded stock peak or energy. Both active trials faded back over
96 frames. A fresh single-player run after rejection repeated the 632 hops.

The shared output can contain another app before a route event arrives.
The insert proves the selected session contributed to the mix, leaving
exclusive ownership unproven. The next test needs a per-session boundary
before mixing. Native Xiaomi processing with this gate, Apple Music and
physical headphones remain untested.

### 2026-12-15 · Shared spatializer output

Two synthetic 7.1.4 players with different Android UIDs shared one
framework output. The active count changed from one to two and back
without a new effect open. The effect saw session −1 and no source
metadata despite requesting it. A repeated multichannel level command
coincided with each change.

The opt-in [shared output test](../product/effect/spatial/README.md#shared-output-test)
stopped worker submissions at 401 hops. After the 96-frame fade, all
1,063,872 samples checked matched delayed stock. Both players reported
zero underruns. A fresh single-track run completed 1,518 native hops.

The second app alone also reached the worker for 520 hops. The level
command cannot identify Apple Music or guarantee notification before
mixing. An independent session check is still required. The read-only
Bluetooth diagnostic now rejects a second active track on the same
spatializer thread. A diagnostic snapshot cannot enforce routing.

### 2026-12-15 · Reconnect marker levels

The low whole-segment energy ratio also occurred without a route change.
At the default marker amplitude, stock and limited peaks both measured
0.000016093254 with and without reconnect. After reconnect the raw
worker peak was 0.000027777924. The limiter retained 37.05% of raw
energy in the aligned marker interval. Playback completed with zero
reported underruns and the expected 5,792-frame output peak.

After one second of silence, the delayed stock signal had identical
mean, RMS and peak (0.0000017881393) across 148,520 frames. This DC
offset alone accounted for 76.10% of all prepared stock energy.
The worker RMS over that interval was about 1e−19. The isolated
control also showed the offset. At one tenth amplitude the late
offset disappeared and the limiter retained 98.95% of raw marker
energy. The renderer responses differ even before limiting.

The 0.0268% whole-segment ratio in this trial cannot establish an
audible volume drop. No gain compensation was applied. Actual music
levels and physical headphone behavior remain unverified.

### 2026-12-15 · Stock level and fallback

The opt-in [stock level experiment](../product/effect/spatial/README.md#stock-level-comparison)
removes the lab trim from the stock reference and fallback. Three
missing-worker trials matched the unattenuated stock fingerprint after
staging compensation. The transition now limits the held sample against
the next 96 frames of stock. Silent stock immediately mutes that sample.

In the final paced trial set, all 2,253 requests met their deadlines.
All 4,506 complete prepared windows stayed within the peak and energy
limits. Healthy runs matched the stock pulse peak and produced 87.35%
of stock energy over the test signal. After worker loss, 830,208 samples
matched delayed stock after the transition. The worker reattached.

The muted wired route test hit a 75.110 ms connection timeout on first
open, stayed on stock and attached on reconnect. Continuous tones with
the worker active measured 68.68% and 73.62% of stock energy across the
two headphone segments. Two post-reconnect trials with only an isolated
marker measured 0.0271% of stock energy despite the expected peak timing.
The cause is unresolved. Separate raw worker levels from limiter gain
before changing output levels. No speaker or phone gain was measured.
The default build retains the lab trim.

### 2026-12-15 · Wired route changes during playback

On the muted RoomLab image a single synthetic AudioTrack switched
from virtual wired headphones to the speaker and back. Audio policy
released the spatializer on speaker and opened a fresh output on
reconnect. The first effect had queued audio at disconnect. The new
effect returned silence on both channels for all 131,808 leading silent
frames, then returned the marker at offset 5,792. Both headphone
segments used the native worker. The player wrote 720,000 frames with
zero reported underruns.

Stopping the worker before disconnect triggered the 96-frame fade.
The first combined trial reported one underrun while Android recreated
the track during a position query. Two repeats with only final track
telemetry reported zero. Timing varied, so the cause remains uncertain.
All three comparisons against delayed stock passed (211,968, 277,568
and 285,760 samples). The replacement worker attached on reconnect in
the same play. Each new effect returned silence before the marker.

The synthetic player continues writing on speaker. These tests do not
establish Apple Music pause behavior, speaker gain, Bluetooth routing
or audible continuity. The headphone lab's −20 dB trim ends when Android
releases the effect. Keep the lab route off physical devices.

### 2026-12-15 · Buffered framework track boundaries

RoomLab played two synthetic 7.1.4 AudioTracks on the virtual wired
route. Each placed a front-left marker after a second of silence. The
second added a second of silence after the marker. Immediate release
after stop lost the first marker upstream of the effect even with
zero reported underruns. Moving it 40 ms earlier also failed. Waiting
for the playback head before stop restored that earlier marker but
reported one underrun per track.

Holding the stopped track for 600 ms preserved the final-frame marker
with zero reported underruns. Retaining the first stopped track while
starting the next immediately also returned both markers. The first
peak preceded the next tone. The second appeared before effect stop.
Both peaks arrived 5,792 frames after input (120.67 ms), including
the emulator's 4,096-frame buffer. This is 104.50 ms over the stock
control. The paced 960-frame result does not apply to this sink.

Stopping the worker before the switch preserved both marker peaks
through delayed stock. All 744,832 samples checked after the fade
matched. The next 15-second play reattached for 1,518 native hops,
with zero reported underruns despite a 30.620 ms maximum internal call.
The short track pairs ended before the injected delay at block 171.

The client controls track release in this experiment. The relay cannot
recover input discarded by a player. Apple Music's track lifecycle,
acoustic continuity and the physical headphone route remain unverified.

### 2026-12-15 · Buffered stock delay test

The opt-in paced relay returned the previous 960-frame block and
prepared the next one after replying. Each trial injected a single
24 ms pause before stock processing. All 2,253 client requests met
the 20 ms deadline, including one drain request per trial.

| Trial | Slowest internal call | Worst client completion | Result |
| --- | ---: | ---: | --- |
| Native | 27.025 ms | 12.562 ms | Matched unbuffered native fingerprint |
| Worker terminated | 28.932 ms | 10.969 ms | 96-frame fade, zero mismatches in 855,168 internal sample comparisons |
| Restarted worker | 28.706 ms | 9.377 ms | Matched unbuffered native fingerprint |

The client peak moved from frame 1,696 to 2,656. This adds 20 ms,
bringing the delay relative to unbuffered stock to 49.17 ms. The
fingerprints exclude the initial silent block and include the drained
tail. A separate simulated stock failure returned an error on the next
request in 0.473–0.673 ms across three trials. All effects closed and
were destroyed. The failure ends the stream because stock is unavailable.

This experiment covers isolated stalls with fixed-size effect queues.
It cannot absorb sustained overload. Framework playback with this
buffer, track boundaries without an explicit drain, phone gain and
headphone latency remain unverified.

### 2026-12-15 · Startup without a renderer

Three paced stock controls produced identical stereo output fingerprints.
With the worker absent, the relay stayed on stock from the first block.
All three runs matched the control fingerprint after applying the lab's
−20 dB trim to the control. The front peak stayed at frame 296. The
midstream failure path keeps the active delay to avoid skipping audio.
These controls confirm the intentional attenuation, leaving normal
phone volume unverified.

Three deadlines were missed in one missing-worker trial during a
concurrent host build. The client woke up to 39.497 ms late and finished
up to 59.305 ms after the scheduled start. The longest internal relay
transaction was 3.231 ms. The output fingerprint still matched.
An isolated repeat matched the same control in all three trials with
zero missed deadlines across 2,250 blocks.

| Effect open through START (ms) | First | Second | Third |
| --- | ---: | ---: | ---: |
| Stock control | 12.684 | 6.070 | 5.969 |
| Missing worker, isolated repeat | 12.191 | 10.719 | 4.816 |
| Native worker | 84.455 | 13.217 | 12.163 |

These are separate emulator boots. The first native connection took
68.899 ms within the 75 ms control budget. The first two native runs
each completed 1,500 hops with identical fingerprints and no late blocks.
In the third run one block finished at 26.859 ms. The longest stock
queue exchange took 23.922 ms of a 23.932 ms relay call, already beyond
the 20 ms period. The relay fell back after 340 hops with zero mismatches
across 1,112,448 samples after the fade. The synchronous stock call can
exhaust the period before the optional renderer runs. Test a bounded
stock queue stall before considering a live trial. No acoustic or
Apple Music latency is measured here.

### 2026-12-15 · Paced headphone effect test

The [RoomLab client](../product/effect/spatial/framework/paced.cpp) opened
the effect directly at 48 kHz and delivered 960 frames every 20 ms.
The first test thread overflowed its default stack during Oplus room
model initialization. A fresh emulator using a 4 MiB client stack
completed all three trials. Each effect closed and was destroyed.

| Trial | Native hops | Worst completion from scheduled start | Late blocks |
| --- | ---: | ---: | ---: |
| First open | 1,500 | 5.141 ms | 0/750 |
| Worker stopped after six seconds | 604 | 10.494 ms | 0/750 |
| Reopened with restarted worker | 1,500 | 6.277 ms | 0/750 |

After the 96-frame fade, 859,008 samples matched delayed stock at the
lab trim with zero mismatches. Each run measured stock and native peaks
at 296 and 1,696 frames respectively, consistent with 29.17 ms added
delay without repacking. The trial covers effect queues, scheduling
and recovery. It excludes stream startup, AudioFlinger and any device
sink. The earlier cold-start deadline miss remains a risk.

### 2026-12-15 · Native relay timing and recovery

Muted RoomLab playback at 48 kHz used a synthetic 7.1.4 track and a
virtual wired headset. The stock front-left peak moved by 480 frames
between transaction sizes. Aligning the limiter to each stock peak
moved the 4,096-frame relay peak from frame 2,387 to 1,696. Both pulse
positions (offsets 0 and 1,379) then gave the same raw and limited peak.

| Frames per transaction | Stock peak | Native peak | Added delay | Healthy mean / max ms | Samples matched after loss |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 4,096 | 776 | 1,696 | 19.17 ms | 2.183 / 8.432 | 793,664 |
| 960 | 296 | 1,696 | 29.17 ms | 0.532 / 2.819 | 801,408 |

Stopping the worker about seven seconds in triggered a 96-frame fade.
All samples checked after the fade matched separately delayed stock at
the lab's −20 dB trim. The next plays completed 1,527 and 1,526 native
hops respectively. Each run wrote 720,000 frames with zero reported
underruns. One cold 960-frame run missed its 10 ms deadline after 38
hops and stayed on stock. The repeat passed. The timing probe now
requires a raw worker peak to exclude this case. Stopping the worker
before the pulse confirmed the probe rejected delayed stock despite
its peak at 1,696. All 1,423,488 samples checked after the fade matched.
The next play passed with 1,518 native hops and a valid pulse.

The [960-frame benchmark](../product/effect/spatial/README.md#measuring-the-relay)
uses a 4,096-frame emulator sink. The table excludes 20 ms of test
staging and downstream latency. The Oppo's idle speaker configuration
showed 960 frames. Headphone configuration, sustained timing, playback
volume and Apple Music through the new worker remain unverified.

### 2026-12-14 · Decoder and activation

- [A separate default9 service](../product/isolated/DEFAULT9.md) worked in a
  cold-boot emulator image. A late manifest mount and soft reboot did not
  establish the same registration on the Oppo. The working module adds the
  decoder to the existing software Codec2 store.
- [Oppo playback](../evidence/oppo-live/) confirmed the Apple Music Spatial
  Audio switch, Atmos badge and multichannel decoder output.
  [Activation checks](../evidence/oppo-auto/) covered temporary KernelSU root,
  Magic Mount RS and a soft reboot. Keep the firmware checks and
  [recovery procedure](../evidence/oppo-live/README.md#state-and-recovery).

### 2026-12-15 · Studio and playback

- Studio uses a dedicated session effect for 5, 10 and 31 bands with
  per-channel editing. This supersedes the system-wide DynamicsProcessing
  volume experiment.
- Verified stereo and 7.1.4 switching on the Oppo. Each layout remembers its
  preset. Stereo presets also store Dolby Mobile surround and bass.

### 2026-12-15 · Xiaomi processing and independent rendering

- [Native effect tests](../product/effect/dap/README.md) found that the Xiaomi
  17 Ultra passed the software check. All eight Oppo requests failed it and
  produced identical output across profiles within each layout. Connecting
  the native service on the emulator did not resolve the check. For hardware
  offload, none of the six Xiaomi DSP mappings resolved on the tested Oppo
  configurations.
- [AIDL worker and audio bridge](../product/effect/spatial/README.md) passed
  silent tests on the Oppo with the original reference renderer. Each layout
  completed 300 remote blocks. Forced disconnect after 80 blocks verified
  203,328 fallback samples per layout. No physical output stream opened.
- The [independent profile model](../product/effect/spatial/profiles/README.md)
  uses 24 synthetic Xiaomi captures. Dynamic (Auto) and Movie produced
  byte-identical results on these signals and share a model. Automatic
  content classification remains unverified.

### 2026-12-15 · Exact vendor reproduction

- Reversing the [DAP profile experiment](../product/effect/dap/README.md)
  identified two blockers. `DlbGenClass2::check()` decrypts four property/value
  pairs and passes with one match; the result reaches `Dap2Process::init()`,
  which disables all profile processing when it fails. The software spatializer
  also prefers `/odm/etc/dolby/dax-default-spatializer.xml`; the lab had staged
  only the `/vendor` fallback.
- `stage.py` now stages the matching ODM XML, and a lab-only process-local
  property shim (`DAP_IDENTITY_SHIM=1`) satisfies the check in the probe without
  changing device properties. With both, the Oppo reproduced all 24 `cal1`–`cal3`
  captures byte for byte: correlation 1.000000, RMSE 0 and zero rejected
  parameters. The six-second fixture matched all six Xiaomi hashes.
- The independent model remains the fallback. The exact path needs the user's
  Xiaomi vendor and ODM files; live Oppo playback remains unverified.

### 2026-12-15 · Vendor-backed private service

- The private spatializer service now links the process-local identity shim and
  stages the ODM spatializer tuning. The unmodified Xiaomi effect therefore
  passes its check inside the worker, and `stage.py` / `build.sh` carry the
  tuning and shim from user-supplied firmware files.
- On the muted Android 17 ARM64 emulator, the vendor backend matched all six
  Xiaomi fixture hashes across the two layouts and four profiles. All 16
  vendor-profile live runs (four profiles, two layouts, normal AAudio and forced
  worker disconnect) reported exact output, zero underruns and the expected
  local fallback. The reference `--profiles` suite still passed.
- The bridge accepts the vendor profile delay (1,216 frames) and full-scale
  trim; the vendor live test compares against an offline vendor session. The
  same service and bridge runs passed on the Oppo: all eight offline vendor
  profiles matched the Xiaomi fixture hashes and all 16 paced and
  forced-disconnect runs reported exact output with the expected fallback.
  Apple Music routing and stock fallback remain unverified.

### 2026-12-15 · Native framework worker with identity shim

- The native RoomLab worker build now links the same process-local identity
  shim as the private vendor service. Device build properties, the factory
  policy and the phone route were not changed.
- In the matched HyperOS 3 emulator image, the worker reached DMS, selected
  `/odm/etc/dolby/dax-default-spatializer.xml`, passed the vendor check and
  exposed its queues. Two healthy 15-second AudioTrack plays wrote 720,000
  frames with zero reported underruns and 1,518 and 1,527 native hops.
- Killing the worker during play limited the run to 691 native hops, blended
  96 fade frames into the stock fallback and still completed 720,000 frames
  with zero reported underruns. Init restarted the worker and the next play
  reattached with 1,518 native hops and zero mismatches.
- These are synthetic framework results, not Apple Music or acoustic
  verification. The physical phone and its route remain unchanged.

## Profile checkpoint · 2026-12-15

Waveform correlation with Xiaomi headphone output, by input layout and mix.
This table scores the independent model, not the exact vendor path above. Host
and Android ARM64 emulator scores agreed to six decimal places.

| Profile | Stereo 9 s | Stereo 12 s | 7.1.4 9 s | 7.1.4 12 s |
| --- | ---: | ---: | ---: | ---: |
| Dynamic | 99.0972% | 98.4247% | 99.1053% | 99.1394% |
| Movie | 99.0972% | 98.4247% | 99.1053% | 99.1394% |
| Music | 98.6231% | 98.0652% | 98.5089% | 98.4787% |
| Voice | 98.5760% | 98.3450% | 99.1454% | 99.1391% |

All 16 comparisons exceeded 98%. Both mixes were excluded from coefficient
fitting but reused to choose designs. Fresh validation is still needed.
Correlation alone cannot establish matching loudness or perceived sound.

### Remaining model differences

Signed levels below compare model RMS with Xiaomi RMS after aligning the
model at 1,440 frames and Xiaomi at 1,216 frames and compensating for the
model's −20 dB lab trim offline. Positive values mean the model was louder.
The exact vendor path reproduces the captures without these errors.

- **Stereo Music, 12 s** — The loud passage at 2–4 s accounted for 67.24%
  of squared error despite a +0.31 dB level difference. The quiet passage
  immediately afterward measured +3.55 dB with 95.55% correlation. Across
  the clip, left/right correlation was 0.421 versus Xiaomi's 0.482.
- **Stereo Voice, 9 s** — The first quiet 3 s measured +5.16 dB, followed
  by −0.25 dB in the loud section. This mix had the highest mean absolute
  level error at 2.54 dB.
- **7.1.4 Music** — Loud passages measured −0.99 dB on the 9 s mix and
  −1.02 dB on the 12 s mix. On the shorter mix, left/right correlation
  was 0.372 versus Xiaomi's 0.427.

### Integration limits and next checks

1. The exact vendor path now runs through the private AIDL service and its
   profile bridge on the emulator and the Oppo, with the identity shim linked
   into the worker. Wire live Apple Music routing and verify latency and stock
   fallback before considering playback; the Xiaomi files are not
   redistributable.
2. For the independent model, use the existing captures to test gain recovery
   after loud passages and stereo width separately. Track level and octave
   errors alongside correlation. Reserve fresh Xiaomi material for a blind
   check when available.
3. The separate native worker now passes with the lab runtime compatibility
   patch or falls back to the independent Music model when the unmodified check
   rejects the platform, and recovers after a mid-play kill in the framework
   emulator. Measure route changes, live Apple Music latency and fallback
   before a phone trial. Studio preserves channel count and its root helper
   has no PCM feed.
4. Check the existing playback path with connected Bluetooth earbuds using
   `python3 runtime/bluetooth_route.py "$OPPO"` during a known Atmos track.
   Bluetooth playback and Android Auto output remain unverified.

### 2026-12-15 · Latency and parallel fallback

The [timing lab](../product/effect/spatial/README.md#parallel-return-and-timing-lab)
now compares synthetic 7.1.4 processing against an isolated Oplus headphone
render. Apple Music still uses the original phone route.

- **Muted Android 17 emulator** — The vendor bridge and direct response
  account for 5,056 frames (105.33 ms). Across 16 runs the median of AAudio
  queue medians was 151.88 ms. A two-burst request negotiated the same
  4,360 frames as the default buffer. This estimate does not measure phone
  latency or acoustic output.
- **Isolated Oppo effect** — All 12 channel impulses produced a response
  once the active count was set to 12. The front peak arrived at frame 296.
  The bridge aligns it with Xiaomi's frame 1,216 using 920 additional frames.
  The emulator lacks the stock room models, so both platforms replayed the
  same synthetic stereo return generated on the phone.
- **Forced worker exits** — Both platforms passed 16 parallel-signal tests,
  eight stock replay tests and eight limited replay tests. The emulator used
  muted AAudio and reported zero underruns. The phone discarded all output.
  In the limited runs, full return began 3,936 frames (82 ms) after the
  release request, including the 96-frame fade.
- **Level comparison** — Relative to stock on this one synthetic mix,
  Dynamic and Movie measured +6.686 dB, Music +14.489 dB and Voice +17.142 dB.
  After limiting, the normal runs measured −0.967, −0.967, −0.474 and
  −0.469 dB respectively. These are signal measurements, not volume settings.

Next, supply a continuous live stereo return from the real stock processor,
check the fade and gain changes under variable input, and validate a
channel-changing endpoint in the emulator. No service restart, physical
output or system route change was performed on the Oppo.

### 2026-12-15 · Concurrent stock fallback

RoomLab boots a disposable copy of Android 17 with the 22 Oppo room files.
The emulator and phone produced byte-identical stock responses. The
[dual-renderer test](../product/effect/spatial/README.md#concurrent-stock-and-vendor-rendering)
feeds both effects from the source callback and uses the saved return only
to check results.

The original 80 ms queue failed the source-driven Voice test twice, once
with an output mismatch and once with an early fallback. The exact cause
of the first mismatch is unknown. The concurrent test now uses 120 ms of
buffering, bringing the nominal total to 145.33 ms before sink latency.
Other modes retain the original delay.

- Two muted RoomLab runs passed all 16 cases with zero AAudio underruns.
- The idle Oppo passed all eight paced cases with no physical endpoint.
- All 24 cases matched 144,480 stock frames each. No late return frames,
  wet block limit violations or incorrect post-fade samples were reported.
- Full stock return took 2–122 ms of audio frames after the worker release
  request in the emulator and 122 ms in all four phone fault cases.

This verifies a finite synthetic stream. The test's private stock instance
does not control Android's active output graph. RoomLab uses a legacy effects
HAL and the Oppo uses AIDL V3. The next milestone is a framework-facing
endpoint with continuous bounded queues, track isolation and route teardown.
Phone system playback, DRM and volume remain unchanged.

### 2026-12-15 · Private Android effect endpoint

The [V3 endpoint](../product/effect/spatial/README.md#private-aidl-endpoint)
now accepts 48 kHz 7.1.4 float input through Android effect queues and
returns stereo. The stock path uses a 16-slot ring. A six-minute host
simulation covered 2,250 wraps and rejected a stalled worker's stale slot.
The client still supplies synthetic blocks. No AudioFlinger registration or
Apple Music playback through the endpoint has been demonstrated.

Initial emulator tests exposed three problems. The comparison read past
a partial final window, cold stock initialization took 121 ms in one trace,
and the worker encountered a likely stack overflow. The comparison now uses
complete limiter windows, the worker primes the room model with silence,
and it uses a 4 MiB stack with the large buffers on the heap.

With those fixes, the emulator and phone produced identical warmed stock
fixtures. Two RoomLab runs passed 16 endpoint cases. The idle Oppo passed
eight cases with no physical output. Each normal test verified 289,920
processed samples against a separate render. Each forced exit verified
76,800 processed samples, all 192 fade samples and 213,808 stock samples.
The transition took 5,856 frames (122 ms) from the release request.

The longest observed individual queue exchange was 24.189 ms on RoomLab
and 5.293 ms on the Oppo. These are round trips in a paced test. They
exclude the 145.33 ms bridge and renderer delay and physical output latency.
Real-time deadlines remain unproven. STOP retires the instance and the
current harness requires a new one for a new stream. The next integration
step is a disposable Android effect factory and a framework playback test.

### 2026-12-15 · Android framework headphone routing

The disposable Android 17 RoomLab AVD now runs the
[framework benchmark](../product/effect/spatial/README.md#android-framework-benchmark).
The public AudioTrack source supplies synthetic 48 kHz 7.1.4. Android selects
the binaural spatializer on a simulated wired connection. The fixed-position
adapter declines sensor updates after the unwrapped effect crashed on one.
The emulator's virtual ALSA output rejected float PCM and the first paced
test reported 607 underruns. Using PCM16 at the sink fixed that error.
The effect still exchanges 49,152 float inputs and 8,192 float outputs per
4,096-frame block. This single-source lab sets the stock track count to 12.
The mixer's 12-channel mask alone left the stock processor configured for two.

Three 15-second plays each submitted 720,000 frames with zero reported
underruns. The first relay processed 179 blocks, 176 with nonzero stereo
output. All twelve inputs carried signal. The stock exchange averaged
1.694 ms and peaked at 3.923 ms. The 85.33 ms block duration, framework
buffering and sink delay are outside that measurement. These counters do
not measure the relay's incremental overhead or acoustic latency.

The next two plays reused an effect through STOP and RESET. Unplugging
during the third play moved the track to the virtual speaker. Reconnecting
created a new relay. The old and new relays processed 250 and 57 blocks,
respectively. A feeder sample ran 214 ms late on reconnect. No physical
output or audible continuity was tested.

This benchmark runs only the stock Oplus processor. A stock queue timeout
still terminates the relay. The isolated Xiaomi worker loss test has not
yet been repeated inside AudioFlinger. No Apple Music or phone route changed.

### 2026-12-15 · Framework fallback with the independent Music model

RoomLab ran the independent model on a second AIDL queue worker inside
the disposable factory. The first cold start timed out before a single
successful model block. After adding a silent warm-up, the following
Android AudioTrack runs completed with zero reported underruns.

| Case | Successful 10 ms hops | Fade frames | Stock samples compared | Mismatches |
| --- | ---: | ---: | ---: | ---: |
| Cold start, worker loss | 600 | 96 | 881,024 | 0 |
| Repeat, worker loss | 600 | 96 | 881,024 | 0 |
| Worker loss before unplug | 600 | 96 | 12,672 | 0 |
| Reconnect, short segment | 486 | 0 | — | — |
| Healthy 15 s run | 1,518 | 0 | — | — |

The loss build left the 601st live request unanswered. The relay used
a 25 ms processing budget and blended into the continuously running stock
return over 2 ms of samples. The longest observed transaction was 25.195 ms.
A separate buffer checked the completed output after the fade against
the stock output delayed by 1,624 frames and attenuated by 20 dB.
The healthy build averaged 7.955 ms and peaked at 15.113 ms per 4,096
frames. The model's nominal 40 ms delay includes one staging block.
These measurements exclude physical output. The host bridge and stock ring
tests passed with address and undefined behavior sanitizers.

A separate native HyperOS 3 probe on the same AVD with its unchanged
device identity failed all eight vendor checks. The native service was
unavailable in this image. All four profiles produced identical output
within each layout. Earlier connected-service tests also failed the check.
The successful model test covers a queue worker exiting, not a Xiaomi
service process dying. No live Apple Music or Oppo change was made.

### 2026-12-15 · Separate Android renderer process

RoomLab now uses an init-managed Binder worker in a private SELinux
domain with enforcing mode retained. Stock processing remained in the
effect factory. An unavailable worker and a refused Binder connection
each left a 15-second synthetic playback running on the trimmed stock path.

Three actual worker exits reached live request 601 with the independent
Music model. In each case the factory survived, the worker registered
again under a new PID and the next START acquired the replacement.
All three plays submitted 720,000 frames with zero reported underruns.
After each 96-frame blend, a separate comparison found zero mismatches
across 881,024, 881,024 and 12,672 samples respectively. Headphone removal
shortened the last comparison. The peak relay transaction was 25.909 ms.
This excludes the device sink and is not an acoustic latency measurement.

Correction after comparing the packaged binaries with the donor: the
early framework images mixed a different staged audio core and effect
with the HyperOS 3 vendor tree. Their numbers below describe the lab
relay only. Use the matched build results below for native compatibility.
The separate native build used the ODM tuning without changing identity. All four opens succeeded
but reported a failed Dolby compatibility check. The worker rejected the
queues and the adapter kept the stock processor. Three 15-second plays
completed with zero reported underruns, including a disconnect and
reconnect. The Xiaomi effect processed no live samples in those runs.
No Oppo service, Apple Music session, DRM setting or volume changed.

One later healthy cold start reported zero model hops despite zero
underruns. The stock processor's first exchange took 45 ms. The relay
now primes it with silence on the control thread, retains the lab trim
when the worker is absent, and refuses to expose untrimmed stock queues
on failed setup or reopen. Fresh images gave these results.

| Separate worker | Model hops | Relay mean / max | Result |
| --- | ---: | ---: | --- |
| Healthy Music | 1,518 | 7.571 / 13.457 ms | No fallback |
| Process exit | 600 | 4.467 / 25.349 ms | 96 fade frames, 889,216 compared, zero mismatches |

Both 15-second runs reported zero underruns. Timing excludes priming and
device output. This is a synthetic fixed-format benchmark. A stuck Binder
control call, loss of the stock queue, adapter death and actual Apple
Music transitions still need separate verification. The emulator's worker
policy is part of the test image only. It does not establish that a late
mount on a running phone can register this service.

The final native rerun again returned a negative compatibility diagnostic
at open. The stock relay averaged 1.723 ms and peaked at 2.945 ms with
zero underruns. This timing does not describe Xiaomi rendering. The
offline reference build and shell syntax checks passed.

### 2026-12-15 · Matched HyperOS 3 framework and control tests

The earlier factory stage did not match the HyperOS 3 vendor tree.
The builder now rejects mismatched libraries. The negative test rejected
the old stage. The replacement passed byte comparisons for all 89 shared
libraries. SHA-256 checks of the assembled image confirmed the original
spatializer, audio core, management service and ODM tuning. The earlier
mixed-image results are exploratory only.

Android init launched the original Dolby management service (DMS) and
the private renderer separately with SELinux enforcing. A second Binder
thread allowed the DMS callback to complete while open was in progress.
The following order was observed on the first matched run.

1. DMS responded to the worker's Binder ping.
2. The native effect reported a failed compatibility check while opening.
3. The effect selected the ODM tuning XML. Open returned successfully.
4. With empty queues, the worker selected headphones, enabled multichannel
   processing and received the DMS parameter callback. The check stayed
   negative. The worker closed the effect without exposing its queues.

All four attempts, including a virtual headphone reconnect, reported
the same failure and used stock processing. The logs confirmed callback
completion on three attempts and callback entry on the fourth. All three
15-second synthetic plays submitted 720,000 frames with zero reported
underruns. The first stock relay averaged 1.582 ms and peaked at 3.445 ms.
These values cannot establish native Xiaomi or acoustic latency.

The matched independent Music worker exited on request 601. Init restarted
it. All 881,024 samples compared after the 96-frame blend matched the
delayed, trimmed stock return. The peak relay time was 25.091 ms, including
2.051 ms in stock processing. Playback reported zero underruns.

The optional Binder client now runs on a separate control thread. A
two-second open delay on the earlier test image timed out after 75.078 ms.
A late response cannot attach to another track. A permanent stall would
leave the alternate unavailable. A failed stock prime retires the relay.
Under concurrent emulator and build load a model transaction exceeded the
25 ms budget, leading to early fallback despite zero reported underruns.
The idle repeat passed. Leave this route off on physical devices.

A matched cold start later fell back after four model hops. Stock used
18.012 ms of the old 25 ms combined budget. The revised relay allows
up to 25 ms after stock, bounded by half a 4,096-frame period from
callback entry. Final matched tests all reported zero underruns.

| 15-second synthetic run | Mean / peak relay ms | Outcome |
| --- | ---: | --- |
| Independent Music with delayed stop | 7.526 / 12.163 | 1,518 hops, no fallback, RESET arrived 77 ms into a 2 s stop delay |
| Independent Music process loss | 4.275 / 27.514 | Exit on request 601, worker restarted, zero mismatches across 881,024 samples after fade |
| Native with DMS | 1.754 / 2.612 | Stock only, native check failed before tuning selection |

On the final native run the client timed out at 75.372 ms. The service
had already reported the negative check. The DMS callback returned
later with the rejection unchanged. No Xiaomi PCM was submitted. The
earlier matched run received its callback inside the startup budget and
also failed. The unmodified check therefore cannot qualify the platform-identity
path for an Oppo trial. The identity-shimmed and native-compatible lab builds
pass the check and render native blocks; the native-compatible worker keeps the
platform identity and patches the loaded check at runtime. Deploying a
production route on the phone remains untested.
