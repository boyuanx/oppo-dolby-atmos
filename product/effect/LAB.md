# Dedicated EQ lab

The [Oppo trial](README.md) uses the AIDL V3 build. The legacy build is emulator-only. They share a filename and have different HAL interfaces. Keep the output directories separate.

## Combined module 0.30

On 2026-12-23, after the update from `CPH2841_17.0.1.200(EX01)` to `CPH2841_17.0.2.300(EX01)`, the active software codec APEX was still `372042380`. Module 0.29 reported `spatial-active` for Studio and `incompatible` for the decoder. Android ran the stock codec and returned no decoder for AC-3, E-AC-3 or E-AC-3 JOC.

KernelSU’s BusyBox awk rejected `!length` in the Magic Mount RS configuration check. Android’s awk accepted it. The [startup hook](../../module/hooks/platform.sh) now uses `!length($0)` to skip blank lines. The same configuration passed in both shells after the change.

### Live recovery on CPH2841

The first temporary mount used `nosuid` on the service executable. SELinux denied the service transition. Restoring the stock mounts brought the service back. The retry used the stock executable mount flags and retained the read-only library mounts. The decoder and media services restarted while audio was idle. SELinux stayed enforcing throughout.

| Check | Result |
| --- | --- |
| Android codec discovery | AAC, AC-3, E-AC-3 and E-AC-3 JOC decoders available. Direct encoded playback was unavailable on this route. |
| Silent decode to memory | AAC-LC produced 385,024 PCM bytes and 100 JOC access units produced 600,572 bytes. Both reached end of stream and matched the [reference hashes](../../evidence/oppo-live/short-clear/public.jsonl). |
| Module state | Decoder `ready`, Studio `spatial-active`, spatializer verified. All 105 temporary codec mounts were read-only. |
| Apple Music 7.1.0 | Spatial Audio was available. The switch was toggled during inspection and restored to its original enabled state. Media volume stayed at 20/160. |

The phone ran module 0.29 with the startup script patched in place. The 1.5.2 builder reproduced that exact script in module 0.30. Only `platform.sh` and `module.prop` changed in the generated ZIP. The recovery used temporary mounts without rebooting. These checks covered the script and decoder directly. Boot activation of the packaged 0.30 module and playback of an Apple Music Atmos track on this firmware were not exercised.

## Combined module 0.29

On 2026-12-23, the Find X9 Ultra running `CPH2841_17.0.1.200(EX01)` received the updated module under temporary KernelSU root. The boot ID stayed the same and SELinux remained enforcing. The module combines decoder 1.4, Studio EQ 0.26 and bt14.

The [1.5.1 builder](../../module/README.md#build-the-module-zip) produced byte-identical ZIPs from the Xiaomi.eu NEZHA ROM ZIP and its extracted directory. Neither build used a phone or a stock XML file. All 62 module tests passed under both sh and mksh. Simulated device tests covered PMA110 on ColorOS 17.x and rejection of other major versions.

| CPH2841 check | Result |
| --- | --- |
| Installation | The installer hooks ran in a clean staging directory on the phone. They generated `media_codecs.xml` from the active versioned APEX. Its contents matched the working configuration byte for byte, with owner and group 1000, mode 0644 and the `system_file` SELinux label. |
| Live update | After spatializer rollback, three changed files replaced the previous hooks in place. All 40 packaged files matched the ZIP. The existing mounts retained the identical binaries and XML. |
| AAC-LC and Dolby Digital Plus JOC | Both reached end of stream and matched the [reference PCM hashes](../../evidence/oppo-live/short-clear/public.jsonl). AAC produced 385,024 bytes and JOC produced 600,572 bytes. Android reported direct encoded playback unavailable on this route. |
| Silent stereo at 48 kHz | 62 EQ edits, 5/10/31-band modes and Dolby Mobile passed. Processed blocks advanced from 0 to 11 to 103. |
| Silent 7.1.4 at 48 kHz | 372 EQ edits and 5/10/31-band modes passed with channel mask `0x2d63f`. Blocks advanced from 0 to 24 to 87. |
| Repeat activation | **Action** returned `ready` and `spatial-active`. The spatializer verified and the codec, media server and audio server kept their PIDs. |

Media volume stayed at 70/160 during the final tests. Both temporary test apps were removed.

## Combined module 0.28

On 2026-12-23, the OPPO Find X9 Ultra on CPH2841_17.0.1.200(EX01) moved from module 0.27 to 0.28 with decoder 1.3, Studio EQ 0.26 and bt14. The boot ID stayed the same. The release-signed test APK still reported 1.4.0 (74). The 1.5.0 (75) APK has identical app code and resources. Only the manifest and signing metadata changed. The release builder reproduced the tested module ZIP byte for byte.

The compatibility checker accepted the factory (371018040) and active (372042380) codec APEX snapshots. Playback used only the active package. The unchanged decoder binaries kept their mounts. The first read-only XML remount failed. After removing that mount, the retry with explicit source and destination paths succeeded. All 41 installed files matched the ZIP. A second **Action** left the codec, media, audio server and HAL PIDs unchanged. The decoder reported `ready` and Studio reported `spatial-active`.

| Phone check | Result |
| --- | --- |
| AAC-LC and Dolby Digital Plus JOC | Both reached end of stream and matched the [reference PCM hashes](../../evidence/oppo-live/short-clear/public.jsonl). AAC produced 385,024 bytes and 100 JOC access units produced 600,572 bytes. Direct encoded playback was unavailable on this route. |
| Silent stereo at 48 kHz | 62 edits, 5/10/31-band modes and Dolby Mobile passed. Processed blocks advanced from 0 to 11 to 103. |
| Silent 7.1.4 at 48 kHz | 372 edits and 5/10/31-band modes passed with channel mask `0x2d63f`. Blocks advanced from 0 to 24 to 87. |
| Isolated renderer | All eight profiles ran on simulated speaker and headphone routes. The four IEQ profiles returned valid gains on all 175 reads per run. The other four kept IEQ off. |
| Apple Music on the phone speaker | Studio showed **7.1.4** and **Dolby · Standard**. At 1/160 media volume the block counter advanced from 427 to 671. All 80 reads returned valid 20-band IEQ data, with 79 distinct curves and 80 distinct meter readings. Ten channels showed activity during this excerpt. |

Screen captures confirmed visible movement of the curve and meters. The smoothing and notification tests also passed against the installed APK. At zero media volume the block counter stopped advancing, leaving stale data. Playback was paused and media volume restored to zero after the test.

This was an in-place update under temporary KernelSU root. Fresh installation, boot activation, other firmware builds and physical headphone playback were outside this run.

## Combined module 0.27

On 2026-12-23, the OPPO Find X9 Ultra running CPH2841_17.0.1.200(EX01) and software codec APEX 372042380 switched from separate modules to the combined decoder 1.2, Studio EQ 0.26 and bt13 spatializer. The boot ID was unchanged. This was a manual hot-swap with temporary root. It did not exercise a fresh KernelSU install or the boot hooks.

The first read-only remount failed and the rollback restored both old components. On retry, KernelSU BusyBox remounted the new service read-only. The six unchanged decoder files kept their existing mounts. The running service matched the [new service hash](../../module/files.sha256). The decoder reported `ready`, Studio reported `spatial-active`, and the spatializer verified against its manifest. A second **Action** left the codec, media, audio server and audio HAL process IDs unchanged.

| Phone check | Observed result |
| --- | --- |
| AAC-LC control | 385,024 PCM bytes, end of stream |
| Dolby Digital Plus JOC | 100 access units, 600,572 PCM bytes, end of stream |
| Stereo at 48 kHz | 62 band edits, 5/10/31-band modes and Dolby Mobile passed. Block counts advanced from 0 to 12 to 104. |
| 7.1.4 at 48 kHz | 372 band edits and 5/10/31-band modes passed with mask `0x2d63f`. Block counts advanced from 0 to 24 to 88. |

Both [public probe](../../public_probe/README.md) PCM hashes matched the [earlier clear reference](../../evidence/oppo-live/short-clear/public.jsonl). Direct encoded playback was unavailable on this route. The decoder tests ran in memory.

The EQ tests used the lab caller’s own silent sessions on the speaker route. At media volume zero the effect attached but its block counter stayed at zero. Both tests passed one step above zero. Volume was restored to zero and both test apps were removed. These checks did not measure audible output, exercise Apple Music playback or test the final versioned 1.4.0 APK on the phone.

## Studio 0.26

An isolated phone test opened bt12 and bt13 in a private process with the
real renderer and no playback. It sent 10 ms blocks while selecting each
stereo effect.

| Check | bt12 | bt13 |
| --- | ---: | ---: |
| Longest selection call | 182 ms | 1.8 ms |
| Blocks over 10 ms while selecting | 54 | 0 |
| Block after an invalid sample | no reply, client timed out at 1 s | processed |

These runs used ordinary shell priority. At audio priority bt13 had no block
over 10 ms, including rapid switching. bt12 was not timed at that priority.

With bt13 active, Apple Music stereo and a generated 7.1.4 stream played
through the system spatializer on the muted speaker. The 10-second 7.1.4
stream had no underruns. The owner then checked playback by ear.

## Studio 0.25

On the OPPO, bt12 runs IEQ before Dolby Mobile. The isolated adapter test
matched the output fingerprint of a separate IEQ-then-TxDolby reference
for Surround/Bass pairs 0/0, 0/1, 0/3, 3/1 and 3/3. With a 70 Hz and
997 Hz two-tone input at 3/1, the low tone rose by 0.61 dB and the mid
tone fell by 1.21 dB relative to bt11. The settled output fingerprints
matched bt11 for all eight upmix profiles, a synthetic 7.1.4 fixture,
upmix reentry and direct stereo.

Live Apple Music stereo used Bluetooth A2DP, Surround 3 and IEQ at a
fixed media volume. Each pass replayed the same passage on the phone.
The table compares mean AudioFlinger output power over five aligned
seconds. Bass 1 averages three passes per order. Bass 0 and 3 each had
one pass per order. The mixer reported no underruns in these ten runs.

| Bass | Mobile then IEQ (0.24) | IEQ then Mobile (0.25) |
| --- | ---: | ---: |
| 0 | −27.58 dB | −27.53 dB |
| 1 | −26.93 dB | −26.80 dB |
| 3 | −25.71 dB | −25.32 dB |

These are whole-mix levels for one passage. The frequency comparison
above uses synthetic signals. IEQ off and back on restored the selected
Mobile controls, and changes to Bass kept the Mobile IEQ counter moving.

## Studio 0.24

Dolby Mobile uses the original TxDolby bass gain at all three steps.
With Bass enabled, the linked limiter allows peaks up to full scale or
eight times the recent input peak, whichever is lower. The relative limit
suppresses lingering filter output after sudden drops to silence. Bass off
retains the 0.23 surround limiter.

With Surround off, the 60/40 fixture below at 0.32 peak input gave +4.78,
+6.58 and +8.15 dB at 70 Hz for Bass 1 through 3. The 997 Hz component
stayed within 0.02 dB of bypass. At 0.80 peak, Bass 3 gave +3.81 dB at
70 Hz and −1.29 dB at 997 Hz. The OPPO reproduced the host readings
in an isolated process and passed all 16 control pairs, routed stereo and
multichannel bypass.

On the OPPO with 0.24 active, Apple Music played the same stereo passage
over Bluetooth A2DP at a fixed media volume. Each row compares 4.5 seconds
of aligned AudioFlinger output power with Bass 0 in the same configuration.
Both repeats of Bass 0 came within 0.01 dB of the initial readings. The
mixer reported zero partial and empty underruns across all ten runs.

| Bass | Surround 3 with IEQ | Surround off with flat EQ |
| --- | --- | --- |
| 1 | +2.52 dB | +0.98 dB |
| 2 | +3.40 dB | +1.91 dB |
| 3 | +4.69 dB | +3.26 dB |

These live readings cover the whole mix. They do not isolate bass or
measure acoustic loudness at the headphones.

## Studio 0.23

Dolby Mobile now restores the one bit of input headroom before peak limiting.
On the host, the 24-tone stereo fixture in `tx_stereo_test.cpp` measured
+0.57, +0.41 and −0.21 dB relative to bypass at Surround 1, 2 and 3 with
Bass off. Studio 0.22 measured −3.41, −4.02 and −5.05 dB respectively.
These are combined-channel RMS levels over the final second. Bass boosts
and the peak limiter still make output level dependent on the signal.

The bass stage now mixes its synthesized contribution at one eighth of
the seed level to reduce midrange ducking. With Surround off and a 60/40
mix of 70 Hz and 997 Hz tones at 0.32 peak input, Bass 3 changed the
997 Hz component by −0.84 dB, compared with −5.39 dB with the scaling
fix alone. The OPPO and host tests agreed at all three input levels.
At 0.04 peak, Bass 3 still reduced the midrange by 1.85 dB.

On the OPPO, the isolated AIDL test passed all 16 control pairs, routed
stereo equivalence and multichannel bypass and reset with synthetic buffers.

Live Apple Music stereo over Bluetooth A2DP used flat EQ, IEQ off and
unchanged media volume. The table compares mean signal power from 90
aligned 50 ms AudioFlinger spatializer output samples on one repeated
passage against both sliders off. The final repeat of the baseline differed
by 0.01 dB. One baseline after resuming playback failed alignment and was
excluded. These readings describe digital output on this passage only.

| Surround | Bass | Change |
| --- | --- | --- |
| 1 | 0 | +0.38 dB |
| 2 | 0 | +0.29 dB |
| 3 | 0 | −0.24 dB |
| 0 | 1 | −0.80 dB |
| 0 | 2 | −0.72 dB |
| 0 | 3 | −0.63 dB |
| 3 | 1 | −0.33 dB |
| 3 | 3 | −0.18 dB |

## Studio and companion 0.21

The muted emulator matched the final stereo block bit for bit for all 16 Surround and Bass settings with the same signal in the front pair of a 12-channel insert. A marker in any of the ten other channels bypassed the whole block and subsequent blocks until reset, including a marker received while both controls were off. Volume tracking, mute and all 372 EQ centers passed.

Host preset tests passed. In the emulator, **+** opened the naming dialog and saving selected the new preset. The idle Oppo verified the one-boot effect and launched the updated app.

## Companion 0.20

Host tests covered all 16 Surround and Bass combinations, invalid imports, legacy presets and 7.1.4 isolation. The emulator restored the updated slider positions after a restart with no audio processing. The Oppo accepted the in-place update and launched the panel.

## Companion 0.19

Apple Music on the Oppo switched between 44.1 kHz stereo and 48 kHz 7.1.4 with the media island open. Captured frames showed both room crossfades and the transition between All channels and Top front right. The effect reported processing for both channel counts.

A simulated layout switch in the emulator restored distinct 5-band stereo and 31-band spatial presets. The stereo selection survived a cold start. Host tests covered migration, independent edits, deletion and identical names across layouts.

## Companion 0.18

With 64 test presets in the Android emulator, the row scrolled to the last preset and kept it visible after changing band modes and reopening the app. On the Oppo, saved names appeared beside Flat and Custom during Apple Music 7.1.4 playback.

## Companion 0.17.1

With Studio 0.17 on the Oppo, Apple Music switched between 44.1 kHz stereo and spatialized 48 kHz 7.1.4. The effect followed the session in both directions. The rooms crossfaded and the stereo settings returned unchanged. Dolby Mobile appeared with either slider active and cleared with both at zero. Dolby Atmos appeared for 7.1.4 with a confirmed JOC decoder.

## Studio 0.17

The stereo room uses slider settings only. The insert rejects the retired meter request. Emulator and Oppo AIDL tests passed all 16 combinations, bypass and volume tracking. On the Oppo, Apple Music stereo remained active through all four speaker positions and woofer lighting levels. The room pixels matched across settled frames and after restoring the original settings.

## Studio 0.16

The stereo insert accepts a pair of four-position controls and rejects the old preset command. The internal seven-band EQ is disabled. The host sanitizer suite covered all 16 combinations, peak bounds, rapid edits, reset and exact bypass. Direct AIDL tests on the emulator and Oppo produced distinct output for all combinations, restored exact bypass at zero and rejected stereo controls on 7.1.4.

During live Apple Music stereo playback on the Oppo, moving both sliders to zero left the shared EQ active. Restoring both to position three re-enabled TxDolby on the same session. A live 7.1.4 transition was not tested on this build.

## Studio 0.14

The stereo meter reports post-EQ side energy share, bass and overall level. Its −100 dBFS floor accommodates low mixer volumes. Host tests cover quiet signals, silence, phase, filter response and block sizes. Emulator and Oppo AIDL tests passed stereo metering and rejected meter reads on 7.1.4.

On the Oppo, Apple Music stereo drove the meters with TxDolby off and on Wide. The editor switched between a selected speaker and shared stereo EQ in an emulator with simulated channel counts. A live Atmos transition remains unverified for this build.

## Studio 0.13

TxDolby operates before the shared EQ. Only two-channel streams allocate its state. Each bank buffers 32 frames in addition to the processor’s own delay. Preset changes crossfade over 20 ms. The original 38,784-byte workspace placed control data inside the 48 kHz delay ring. A staged 40,960-byte workspace separates them.

The emulator and Oppo direct AIDL tests produced distinct sustained outputs for all seven presets and exact dry output with TxDolby off. The 12-channel test rejected TxDolby commands. The Oppo silent fixture passed all seven settings on stereo and rejected the stereo control on 7.1.4. Live Apple Music stereo accepted Balanced, Wide and Off with the same session and mixer settings. The source track was 44.1 kHz and the insert ran at 48 kHz. Acoustic output and Android Auto remain unverified.

For a host test after the tx build, compile the staged C source and exercise sustained audio, arbitrary buffer sizes, switching, reset and loud-to-quiet bass transitions.

```sh
clang -O2 -fwrapv -fno-strict-aliasing -I"$TXDOLBY_ROOT/clone/tdas/src" -c "$EQ/tdas_stereo.c" -o "$EQ/host-tdas.o"
clang++ -std=c++17 -O2 product/effect/tx_stereo_test.cpp "$EQ/host-tdas.o" -o "$EQ/tx-test"
"$EQ/tx-test"
```

## Studio 0.12

Pro accepts ±15 dB per band after combining shared and channel settings. The emulator sweep with all 31 bands boosted by 15 dB measured a maximum of −2.056 dB relative to flat. Rapid mode changes and mute passed. Direct AIDL checks passed in the emulator and on the Oppo, including a 1 kHz boost with no caller-supplied headroom.

On the Oppo, silent 7.1.4 playback passed all three modes with overlapping boosts. During Apple Music E-AC-3 JOC playback at 48 kHz, setting 40 Hz to +1 dB showed −2 dB shared input and resetting restored 0 dB. The mixer remained at −25 dB throughout these checks. The emulator saved, edited and updated a named preset and retained the selection across restart.

## Studio 0.11

On CPH2841_17.0.1.200(EX01), the stock DynamicsProcessing digest matched after removing the old mixer overlay. The inventory retained all 17 stock effects and added Atmos EQ Studio.

Silent 48 kHz sessions passed 5, 10 and 31 bands, mute and invalid controls. The 7.1.4 block counter reached 88 and stereo reached 43. The mixer stayed at −40 dB before, during and after both tests.

Live Apple Music E-AC-3 JOC on the speaker route retained the 12-channel session and side-left selection through 10 → 5 → 31 → 10. The helper reported 1096, 2799 and 3459 blocks on the last three modes. Basic +2 dB at 230 Hz and Advanced +1 dB at 63 Hz were applied in the UI and reset. The mixer stayed at −40 dB. These digital checks do not measure acoustic output or verify car, USB or Bluetooth routes.

The Android 17 emulator and phone passed direct AIDL tests. Emulator PCM tests also passed rapid switching, stacked boosts and mute. In the emulator, exporting two named presets, deleting one and importing restored both without duplicating the remaining name.

## Earlier 0.10 Oppo results

On CPH2841_17.0.1.200(EX01), the temporary overlay registered Atmos EQ Lab alongside all 17 existing effects. Direct AIDL tests on the phone and Android 17 emulator passed all 372 center cuts, quarter gain, mute, silence after stop and processing after restart. The control interface rejects boosts.

Silent phone sessions accepted 372 settings on 7.1.4 and 62 on stereo. Block counts advanced from 0 to 25 to 50 and 0 to 11 to 24 respectively. The mixer stayed at −35 dB before, during and after both tests.

Apple Music played E-AC-3 JOC at 48 kHz on the phone speaker route. The companion confirmed 12-channel processing, applied and reset a −3 dB LFE adjustment at 63 Hz, and reattached after pause and resume. The mixer stayed at −40 dB. These checks do not establish acoustic output or Bluetooth, USB or Android Auto behavior.

## Earlier emulator and offline results

| Test | Result |
| --- | --- |
| Emulator audio service | All 13 original entries preserved, plus Atmos EQ Lab. The stock list returned after rollback. |
| Live silent session | Requested 7.1.4, received stereo at the effect. Shell client set 62 bands, rejected two malformed controls and counted 0, 21 and 43 blocks before, during and after channel mute. |
| Legacy HAL fixture | Direct 12-channel float input passed cut, mute, accumulate, invalid request and reset checks. |
| AIDL V3 offline | 9,720 blocks, 48 kHz, native mask 0x2d63f. All 372 center cuts passed. Quarter gain and zero applied upstream stayed intact across all channels. The lab rejected the stock UUID, session zero and restart with pending PCM. |
| Parametric core | Peak frequency and Q, monotonic shelves, channel isolation, level, mute and retuning passed. Worst center error 0.000001 dB. At Q 4.318 adjacent cuts reached 2.85 dB. |
| All 372 filters active | 200 blocks of 480 frames averaged 0.172 ms, maximum 0.279 ms on the emulator. This excludes audio service and queue overhead. |
| Oppo library with volume adapter, 80 ms | Ten bands passed. With 31 bands a requested 12 dB cut measured about 0 dB at 25 Hz and 2 dB at 50 Hz. |

The ordinary test APK could not access AudioEffect.getParameter(byte[], byte[]). The original live test used a shell client on the fixture’s own zero-filled session. The [root bridge test](../../companion/README.md#tests) subsequently verified 31-band stereo edits, a replacement session, stale-session rejection, missing-engine refusal, EOF cleanup and helper termination through emulator debug su. The offline AIDL tests use direct library calls and shared queues.

## Repeat

Build the legacy HAL and two standalone PCM tests with Android NDK 30. Use a fresh private directory. Run the test executables on a no-audio arm64 emulator.

```sh
bash product/effect/build-legacy.sh "$LEGACY"
adb -s "$AVD" push "$LEGACY/legacy_test" "$LEGACY/parametric_test" /data/local/tmp/
adb -s "$AVD" shell 'cd /data/local/tmp && ./legacy_test && ./parametric_test'
```

For the legacy service test, add libatmoseqlab.so as an extra library in the disposable emulator's soundfx directory. Add the following entries under libraries and effects respectively in its temporary audio_effects.xml. Keep all stock entries.

```xml
<library name="atmos_eq" path="libatmoseqlab.so"/>
<effect name="atmos_eq" library="atmos_eq" uuid="779c2e01-befa-4cd6-aa01-41efab51c931"/>
```

After the emulator audio HAL refresh, compare Inventory.java output with baseline. Build the [test caller](../../companion/README.md#tests) and start local.audio.panelcaller/.LabEffect with --ez surround true. On restricted builds it holds the silent session for 60 seconds. Supply only that fixture's current session to local.audio.panelcaller.LabEffect.main through app_process with the test APK on CLASSPATH. Remove the fixture and temporary mounts, refresh audio and compare inventory again.

For AIDL use the [cross lab](README.md#source-build). Under "$EQ/fmq" merge Android 17.0.0 r1 include trees from system/libfmq (include and base), system/core (libcutils/include, libutils/include and libutils/binder/include), system/libbase (include) and system/logging (liblog/include). Place the matching emulator system/lib64 copies of libfmq.so, libutils.so, libcutils.so and libbase.so there for linking.

```sh
bash product/effect/build.sh "$EQ" "$COMMON" "$SYS" offline
bash product/effect/build.sh "$EQ" "$COMMON" "$SYS" dedicated
```

In a private emulator directory containing the AIDL library, offline tools and the existing phone dependency directory, run these offline checks. The last command is the expected failed comparison on this firmware.

```sh
export LD_LIBRARY_PATH=phone
./offline/measure ./libatmoseqlab.so --dedicated
./offline/measure ./offline/libatmoseqmixer.so --matrix
./offline/measure ./offline/libatmoseqmixer.so --matrix31
```
