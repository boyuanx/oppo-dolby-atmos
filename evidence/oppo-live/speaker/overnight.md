# Studio overnight playback · December 16–17, 2026

## Eight-hour run on 0.26.1

From 21:21:35 to 05:22:03 Pacific, the Find X9 Ultra completed 536
playback segments with 535 changes between stereo and spatial playback.
The phone stayed muted on USB power. A temporary player supplied 268
stereo and 234 spatialized 7.1.4 silent PCM segments at 48 kHz. For
34 additional segments Apple Music played 20 seconds of 2L’s navigation
track through the Dolby E-AC-3 JOC decoder. The other 2L tracks checked
also streamed in Atmos, so we did not count any as stereo.

Between segments, the test released the player, checked the idle mixer
and restored the Apple Music position. For synthetic tracks the test
selected the live session through Studio’s direct service interface.
Apple Music used Studio’s normal automatic attachment. This tests
repeated starts with brief idle gaps. It does not measure gapless
handoffs, audible quality, battery drain or continuous Apple streaming.

* All 1,574 active samples showed the expected layout and the Studio
  helper controlling an active insert. The Dolby spatializer was active
  on the 7.1.4 route. Frames advanced between active samples.
* OReality was disabled and idle on all 804 stereo samples and enabled
  on all spatial and idle samples. All 537 idle samples had Studio
  released. Both mixer counters remained at zero partial and empty
  underruns. These are mixer counters, not a sample-level dropout test.
* Across [570 resource checks](overnight.csv), the process IDs and
  start times stayed constant for Studio, its helper, the audio HAL,
  audioserver, the recovery monitor and guard, and Apple Music.
* The decoder check stopped reading after its first match. This caused
  26 diagnostic pipe warnings. All 34 JOC checks matched. The subsequent
  runner reads the full decoder listing.

## Resource observations

Memory is proportional set size in KiB. Descriptors are open file counts.

| Process | Initial PSS | Final PSS | Minimum–maximum | Initial → final descriptors |
| --- | ---: | ---: | ---: | ---: |
| Studio | 8,277 | 7,151 | 5,348–8,687 | 122 → 122 |
| Root helper | 54,427 | 53,559 | 47,841–58,379 | 67 → 67 |
| Audio HAL | 46,538 | 46,416 | 46,324–47,873 | 89 → 89 |
| Android audioserver | 26,263 | 46,220 | 26,107–46,220 | 46 → 48 |
| Apple Music | 311,984 | 329,274 | 244,722–335,643 | 630 → 867 |

Studio and helper memory repeatedly fell back near baseline. Two
other processes need follow-up.

* Audioserver grew by 19.5 MiB. Two alternating pairs of 12 short
  synthetic sessions after the run added 308 and 88 KiB without Studio,
  versus 684 and 796 KiB with Studio. Repeated idle mixer dumps and
  effect queries did not reproduce that increase. This suggests an
  attachment cost. The measurements do not identify the allocator,
  establish a leak or show whether growth eventually levels off.
* Apple Music gained a median 11 descriptors across each live segment.
  Some closed between segments. Socket counts rose from 323 during the
  run to 521 afterward, then stayed at 521 through all 48 synthetic
  controls with Apple Music paused. No connections were inspected or
  forcibly closed. These observations cannot attribute the growth to
  one component of the streaming stack.

## Silent mixer standby

An earlier run with a 550 ms delay before session discovery missed
Studio on five synthetic 7.1.4 sessions. AudioFlinger showed a silent
track and the enabled insert stuck in STARTING. Studio timed out and
recreated it roughly every 2.75 seconds. Discovering the active session
immediately and deduplicating identical current rows fixed the harness.
The eight-hour measurements above used that corrected procedure.

The late attachment case remained reproducible when deliberately
attaching after the mixer entered standby. Studio 0.26.2 checks the
active UID and session in the current output table after a start timeout.
While that mixer is in standby the helper defers recreation. Unrelated
tracks and historical rows cannot block a retry. The phone reproduced
a single timeout on the delayed 7.1.4 track, then processed blocks on
the same session when it resumed. Stereo also attached on same-session
resume with OReality bypassed. This change addresses retries during
standby. It does not resolve the broader audioserver memory observation.

A separate 196-second regression on 0.26.2 completed nine silent stereo,
seven silent 7.1.4 and two live Apple Music JOC segments. All 36 active
samples and 19 idle samples passed, with zero mixer underruns and no
monitored process restarts. The two live segments were counted by phase,
not decoder instance lines. The temporary player and phone test files
were removed. Apple Music was paused at its original 2.949 s with volume
zero, OReality enabled under OPPO control and the module verified.
