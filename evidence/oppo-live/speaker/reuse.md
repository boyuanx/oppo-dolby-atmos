# Studio insert reuse · 2026-12-17

## Replication on the OPPO

The [original sample](resource-controls.md) compared only two blocks
of 12 fresh 7.1.4 sessions for each EQ. Studio gained 2,344 KiB against
1,144 KiB for EqualizerBundle. That ratio did not persist.

We repeated the same muted 48 kHz silent player test with the companion
stopped. The direct client enabled one insert on each new session,
checked the mixer for active processing and released the effect after
the track. Four adjacent pairs alternated which effect went first.
Values are end minus start in audioserver PSS plus SwapPss, in KiB,
measured after release. Each cell covers 12 new sessions.

| Pair | First | Studio | Stock |
| --- | --- | ---: | ---: |
| 1 | Stock | 888 | 1,138 |
| 2 | Studio | 596 | 880 |
| 3 | Studio | 1,152 | 704 |
| 4 | Stock | 904 | 976 |
| Total | | 3,540 | 3,698 |

Both inserts show growth on fresh sessions. The ranges overlap and the
direction of the difference changes. Earlier disabled-insert controls
also showed growth. The data support a cost associated with attaching
to fresh sessions. They cannot locate a particular allocator or attribute
a twofold penalty to Studio DSP.

## Same-session pause and resume

On the same Apple Music stereo track at 44.1 kHz, four starts with short
pauses kept one player and session ID. Studio 0.26.2 created four distinct
effect IDs. Studio 0.26.3 used one. All four active snapshots showed the
Studio insert active and OReality idle. All four paused snapshots showed
Studio disabled and OReality enabled. The insert subsequently expired.

A separate client ran the installed 0.26.3 root engine against a muted
7.1.4 player. Each block had a fresh session with 18 starts separated by
short pauses. The control passed the explicit session ID on pause to
force release. The reuse arm followed automatic playback and included
a five-second expiry check before its final reading. All 72 starts
advanced the block counter. Pauses returned zero active channels and
blocks. No insert remained at expiry.

| Policy | Distinct inserts | Start KiB | End KiB | Change KiB |
| --- | ---: | ---: | ---: | ---: |
| Release | 18 | 71,339 | 71,902 | +563 |
| Reuse | 1 | 71,902 | 71,834 | −68 |
| Reuse | 1 | 71,834 | 71,878 | +44 |
| Release | 18 | 71,878 | 72,278 | +400 |

The small net decrease with reuse is within normal variation. These
are short controls with different final idle intervals, not long-term
leak measurements. Reuse reduces insert creation on pauses only.

In a separate replacement test, four distinct sessions (7.1.4, 7.1.4,
stereo, 7.1.4) started within the hold window with distinct effect IDs
and advancing block counts. Stopping released the last insert. The
temporary player was removed. Apple Music was left paused at the
original position, media volume zero, with Studio monitoring and OReality
enabled. The following reboot test used the same build.

## KernelSU soft reboot and live Apple Music retest

Kernel uptime continued while Android, the audio services, Studio and
its root helper acquired new processes. Android logged BootReceiver
and the foreground monitor start with reason BOOT_COMPLETED. The
recovery monitor and guard survived. Module verification passed before
and after playback. The same boot-started helper controlled both test
sessions and Android recorded zero Studio panel launches.

* “You” played as 44.1 kHz stereo. All four active snapshots showed
  one consistent Studio effect ID with OReality disabled and idle.
  All four pauses showed Studio disabled and OReality enabled.
* The 2L navigation track played as spatialized 48 kHz 7.1.4 E-AC-3
  JOC. Studio reused a different ID across its four starts. Dolby was
  active on every playing sample. OReality remained enabled on the
  separate standby mixer whose frame count stayed constant.
* Each session retained its disabled insert during short pauses and
  released it by the check after the five-second hold. Both mixers
  showed zero partial and empty underruns across all 16 snapshots.
  These samples verify processing states at volume zero. They do not
  measure audible quality or millisecond transition timing.

The temporary Play Next entry was removed. The original single-song
queue and pre-reboot position of 106.277 seconds were restored.

## Bluetooth stereo · 2026-12-18

On 0.26.3 Apple Music reported spatialized 44.1 kHz stereo. The
48 kHz A2DP spatializer was active without Studio. The companion had
rejected the source rate before inspecting the insert.

After updating to 0.26.4 and starting the monitor, the same live
session showed an active Studio insert and Dolby spatializer. Both
used 48 kHz float 7.1.4 buffers and the spatializer output was stereo.
The helper reported 31 bands, two source channels and 251 processed
blocks. Mixer frames advanced from 4,265,280 to 4,617,600 with zero
partial or empty underruns. Volume stayed at 50/160. This verifies
stereo routed through the spatializer, not native Atmos content.
