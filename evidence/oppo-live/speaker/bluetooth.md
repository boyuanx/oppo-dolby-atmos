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
