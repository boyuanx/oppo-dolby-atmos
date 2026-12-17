# Speaker profile measurements · 2026-12-16

## Studio 0.26.1 after KernelSU soft reboot

The kernel boot ID stayed the same while Android and the audio services
restarted. Android started Studio through BootReceiver and logged
`BOOT_COMPLETED` for its foreground monitor. The new root helper stayed
running throughout the test. Android recorded zero Studio panel launches.
The existing module monitor and guard survived the soft reboot.

Apple Music stayed muted at the original volume of 0/160. On 2L’s
navigation track all five playback snapshots showed 48 kHz spatialized
7.1.4 JOC with Studio and the Dolby spatializer active. The spatializer
output wrote 384,960 frames including the tail. OReality remained enabled
on the separate standby mixer, which wrote zero frames.

With Spatial Audio temporarily off, the same sampling method described
below gave these first readings on “Left front channel” in milliseconds.

| State | Short pauses | Longer pauses | Median |
| --- | --- | --- | --- |
| OReality disabled after Play | 83, 66, 65, 38, 41 | 68, 58, 72, 59, 36 | 62 |
| Studio active after Play | 162, 153, 167, 129, 170 | 107, 162, 165, 159, 142 | 160.5 |
| OReality active after Pause | 44, 61, 115, 92, 38 | 38, 96, 58, 94, 40 | 59.5 |

All ten cycles passed. Whenever Studio was enabled in the 200 snapshots,
OReality was disabled and idle. These observations measure mixer state
only. After restoring Spatial Audio, switching directly from buffered
stereo to 7.1.4 JOC returned control to OPPO while Studio followed the
new track. The navigation track was left paused at its original 2.949 s.

## Studio 0.26.1 stereo startup

Apple Music played “Left front channel” from 2L on the phone speakers at
10/160 with Spatial Audio temporarily off. Each timestamp is relative to
dispatching Play or Pause, taken before requesting an AudioFlinger dump.
On 0.26.0 both inserts showed active at 238 ms. OReality first showed
disabled at 281 ms and idle at 314 ms in this run.

The final build removed the 150 ms callback delay and checked for the
same OplusAudioX instance to be disabled and idle before enabling Studio.
Five rapid resumes and five with longer pauses gave these first readings
in milliseconds, in trial order.

| State | Short pauses | Longer pauses | Median |
| --- | --- | --- | --- |
| OReality disabled after Play | 77, 67, 37, 38, 70 | 63, 62, 73, 42, 37 | 62.5 |
| Studio active after Play | 155, 177, 152, 154, 146 | 140, 118, 108, 100, 127 | 143 |
| OReality active after Pause | 105, 95, 66, 41, 45 | 65, 89, 45, 101, 72 | 69 |

Across 200 snapshots, every enabled Studio reading coincided with
OReality disabled and idle. Polling cannot establish sample-level timing.
OReality can process the beginning alone. This test covers a single
active track on the ordinary mixer. A host simulation of a rejected
disable request confirmed the helper raised an error and released control.

After the APK update the background service was started directly. The
panel stayed closed. With Spatial Audio restored, switching from buffered
stereo to the 48 kHz 7.1.4 JOC navigation track returned control to OPPO
and Studio followed the new stream. Playback ended paused at 1.234 s.

## Studio 0.26.0 after KernelSU soft reboot

The kernel boot ID was unchanged. Android, the audio services, Studio
and its root helper all had new processes. Android logged the Studio
boot receiver and foreground service start with reason `BOOT_COMPLETED`
before Apple Music opened. The existing module monitor and guard survived.
No Studio panel or manual module action was used.

Apple Music played the 2L navigation track at volume 10/160. All five
active samples showed spatialized 48 kHz 7.1.4 JOC, the boot-started
helper controlling the Studio insert and Dolby enabled. The spatializer
output wrote 432,000 frames including the playback tail. The ordinary
mixer stayed in standby with zero frames written and OPPO retained
control of its enabled effect. Both mixers reported zero partial and
empty underruns.

With Apple Music Spatial Audio temporarily off, the same helper attached
to “Left front channel” in 48 kHz stereo. The OPPO effect ID had changed
at reboot. Studio found the new instance, bypassed it, released it on
pause, reacquired it on resume and restored it again. Both mixer underrun
counters stayed zero. In a separate play/stop check sampled about every
100 ms, the first disabled reading was 300 ms after the first play sample.
One earlier sample showed Studio attached with OPPO still enabled. The
first restored reading was 207 ms after the first stop sample. These
are sampled state transitions, not measurements of audio latency.

After turning Spatial Audio back on, resuming the buffered stereo track
and switching directly to the navigation track returned control to OPPO
while Studio followed the live 7.1.4 JOC stream. The original track was
left paused at 1.234 s. The same boot-started helper remained active
and Android recorded zero Studio panel launches throughout the test.

## Studio 0.26.0 automatic stereo bypass

Tested on the OPPO built-in speakers with the 2L channel identification
album in Apple Music at 10/160. The playback controller did not set the
OPPO effect during the normal playback, pause, resume, stop or route tests.

| Live check | Observed result |
| --- | --- |
| “Left front channel”, Spatial Audio off | 48 kHz stereo. Studio processed 31 bands and held OplusAudioX disabled on the same mixer. |
| Pause, resume, pause | OPPO regained control with the effect enabled on both pauses. Studio bypassed it again on resume. |
| Explicit stop | Apple Music reported no playback. OPPO had control and the effect was enabled at the one-second check. |
| Stereo directly to “Voice navigation 7.1.4 immersive audio” | With Spatial Audio back on, playback changed to 48 kHz 7.1.4 JOC. Studio followed the track and returned control to OPPO. |
| Atmos alone | Studio processed 12 channels. The OPPO mixer stayed idle and its effect remained enabled. |
| Separate initially-off control | A test client disabled OplusAudioX before playback. It stayed off through the pause. The client then restored it. |

The original queue position and Spatial Audio setting were restored.
The checks cover normal transitions on this firmware. Forced helper
termination, Bluetooth and wired headphones were not tested.

## Stereo with Studio 0.25.2 and OplusAudioX

With Apple Music Spatial Audio temporarily off, “Center front channel”
from the 2L album played as 48 kHz stereo (mask `0x3`, non-spatialized).
All three passes had Studio and OplusAudioX on the active normal mixer.
The Dolby spatializer stayed in standby. Each pass started at 1.5 s.
Mean power over the same 60 successive 50 ms meter readings starting
2 s into playback, averaged in linear power and converted back to dB,
was −75.65 with OplusAudioX enabled, −76.83 bypassed and −75.65 restored.
The two enabled traces matched at the meter's displayed precision in that
window. This is a digital mixer measurement at volume 10/160.

A separate stereo AudioTrack played identical 48 kHz tones with a 2:1
left/right amplitude ratio. Studio used flat 31-band EQ and the phone's
width and bass settings (1 each). The table gives steady meter readings
in dB. All five completed passes, including the repeat of both effects,
had zero underruns. Each Studio pass processed 123 blocks by the last
check and reported active Dolby Mobile stereo processing.

| Frequency | Neither | OplusAudioX only | Studio only | Both |
| --- | ---: | ---: | ---: | ---: |
| 80 Hz | −94.4 | −93.2 | −87.9 | −86.7 |
| 250 Hz | −94.4 | −94.4 | −87.2 | −86.0 |
| 1 kHz | −94.4 | −96.3 | −87.7 | −86.5 |
| 4 kHz | −94.5 | −95.4 | −85.6 | −84.3 |
| 8 kHz | −94.5 | −94.5 | −85.4 | −84.2 |

Both stages changed stereo speaker output. The additional change from
OplusAudioX with Studio enabled was close to uniform for these tones.
This does not establish audible distortion or duplicate Atmos processing.
Apple Music Spatial Audio, the original queue position and OPPO control
were restored. Headphones and Bluetooth were outside this test.

## OplusAudioX during Apple Music Atmos playback

ColorOS showed OReality in Smart mode for the speaker. The sound effect
selector was disabled. During 2L “Voice navigation 7.1.4 immersive audio”
in Apple Music, the normal mixer hosting the enabled OplusAudioX insert
stayed in standby with no tracks and zero frames written. Across three
snapshots the separate spatializer output wrote another 157,440 frames.
It had one active Apple Music track, Studio and Dolby Laboratories’
spatializer. The decoder was E-AC-3 JOC at 48 kHz with 7.1.4 playback.

A second pass temporarily disabled the existing OplusAudioX insert for
4.5 seconds through Android AudioEffect. Before, during and after the
test the spatializer stayed at level 1 with the same output and active
track. During three disabled snapshots its frame counter advanced by
158,400. The normal mixer still wrote no frames. The original OPPO
client regained control and the enabled state was restored.

This rules out a second pass through that insert on the tested route.
It does not establish which other processing OReality controls, rule
out speaker DSP, or establish a persistent bypass. Stereo and headphones
can use different paths.

## Studio 0.25.0 switch comparison

The updated adapter starts with Xiaomi’s native behavior. The companion
picker showed **Include LFE** off after the upgrade. We used that switch
to enable the second set of passes and turned it off again afterward.
The test controller selected profiles with the saved profile unset.

On Apple Music, each pass started at 8.1 s in Morten Lindberg’s “Voice
navigation 7.1.4 immersive audio”. The interrupted solo procedure below
produced these median AudioFlinger power readings in dB at volume 10/160.
We sampled the steady portions 0.60–0.90 s and 1.60–2.00 s after opening
LFE. A dash means the meter reported no signal during either window.

| Profile | Off | On | Blocks mixed with switch on |
| --- | ---: | ---: | ---: |
| Dynamic | — | −86.0 | 313/313 |
| Movie | −76.25 | −76.25 | 0/314 |
| Music | — | −90.0 | 313/313 |
| Voice | — | −88.1 | 313/313 |

All eight passes used 48 kHz 7.1.4 JOC and had zero partial or empty
mixer underruns. With the switch off, no blocks received the extra mix.
The installed helper regained control after each solo. The separate
idle pipe test exercised both profile-only and EQ requests. The final
adapter state was Dynamic with the extra mix off.

## Checking the LFE path on Apple Music

On the Find X9 Ultra, Studio's live status reports layout and processed
blocks. The meter used below is downstream of the spatializer. It cannot
identify the point where a silent channel became silent.

* Rechecking the phone-decoded Dolby reference below, lane 3 contained
  494,430 nonzero samples out of 768,000 (−31.57 dBFS RMS). The float
  excerpt matched decoded seconds 44–60 sample for sample after scaling.
* A local 48 kHz 7.1.4 AudioTrack played 80 Hz on either front-left or
  LFE through the installed Studio insert. In Music and Dynamic, the
  output meter registered the two matching solos and went quiet when
  the other channel was selected. Repeating the test with an explicit
  stop reproduced the readings with zero reported underruns.
* “Lucky” used JOC and 7.1.4. LFE solos near 1:03 and 1:41 showed no
  measurable output in any profile. A further Dynamic check near 0:31
  also registered front-left but no LFE.
* Morten Lindberg’s “LFE (low frequency effect) channel” played as AAC
  stereo on this device. Android reported a non-spatialized 48 kHz
  track with mask `0x3`, and Studio processed two channels. This stream
  cannot test discrete LFE delivery in Atmos.
* On the same album, “Voice navigation 7.1.4 immersive audio” played
  as E-AC-3 JOC, 48 kHz, spatialized mask `0x2d63f`. Starting at 8.1 s,
  the test muted all Studio channels, opened only LFE for 950 ms, muted
  it for 450 ms, then opened only LFE again for 740 ms. The meter showed
  two distinct bursts separated by silence in all four profiles. The
  steady readings were approximately −86.0 (Dynamic), −76.3 (Movie),
  −90.0 (Music) and −88.1 (Voice) dB on the AudioFlinger power meter
  at volume 10/160. These are downstream digital readings, not acoustic
  levels. Movie used native LFE. The adapter ran on every block in
  the other profiles.

A longer preliminary solo overlapped the helper's control check and
triggered a temporary EQ update warning. The shorter interrupted-tone
passes returned control to the boot-started helper before that check.
All four showed zero mixer underruns. Playback was left paused at the
original 1.234 s. This confirms that Apple Music can deliver LFE to Studio
on this route. It cannot establish the content of the “Lucky” master.

## Speaker LFE adapter

The adapter was installed after the DAP comparison below. The same
16-second clip, 48 kHz layout, profiles and speaker XML were used. The
isolated renderer supplied the digital waveforms and [band levels](lfe-bands.csv).
The LFE test uses the one-second stereo window containing the isolated
80 Hz tone. Correlations compare each full clip to its DAP-only render.

| Profile | LFE before (dBFS) | LFE after (dBFS) | Clip RMS (dBFS) | Waveform r |
| --- | ---: | ---: | ---: | ---: |
| Dynamic | Silent | −51.27 | −21.55 | 0.999493 |
| Movie | −47.18 | −47.18 | −21.47 | 1.000000 |
| Music | Silent | −55.26 | −25.24 | 0.999517 |
| Voice | Silent | −54.57 | −24.57 | 0.999581 |

All 12 isolated inputs reached stereo for each profile. Movie's full
output, all four runs with a silent LFE input and the simulated headphone
Music run matched their respective controls byte for byte. A fresh
unselected instance matched Movie. A rejected active close followed by
an accepted queue reopen reproduced Music byte for byte. Movie minus
Music was +3.77 dB with a waveform correlation of 0.873206 and a
third-octave difference standard deviation of 1.229 dB.

On the live speaker route, each pass played 768,000 frames with zero
AudioTrack underruns. Movie used mode 15 and the other profiles used
mode 1. The speaker mix followed the parameter changes. Stop counters
can include the following selection during the previous track's tail.
These are digital results. Physical bass extension remains unmeasured.

## Xiaomi DAP speaker transfer

We repeated the reference test below with the same 16 seconds of 7.1.4
PCM. The DAP build copies only the speaker endpoint for each profile by
name, including Voice (DAP ID 8 to spatializer ID 3). The two referenced
IEQ presets match across the source files. Global controls, including
Dynamic steering, remain those of the software spatializer. This tests
the OPPO renderer. Xiaomi hardware DSP output was unavailable for comparison.

| Profile | Original RMS (dBFS) | DAP RMS (dBFS) | DAP SHA-256 prefix |
| --- | ---: | ---: | --- |
| Dynamic | −17.78 | −21.55 | f02254e8b7d99e09 |
| Movie | −23.66 | −21.47 | 6f8ac618e111d1a1 |
| Music | −23.57 | −25.24 | e7f5dbc5634229a4 |
| Voice | −19.33 | −24.55 | 1032069d0aba7ed9 |

The isolated phone renders repeated byte for byte in reverse order using
the installed ODM file directly. Movie minus Music went from −0.09 to
+3.77 dB. Their waveform correlation fell from 0.999739 to 0.872227.
The standard deviation of third-octave differences rose from 0.097 to
1.239 dB, so the change extends beyond gain.

On a separate channel test, each input received a 300 ms Hann-windowed
tone in its own second (80 Hz for LFE, 997 Hz otherwise). Movie passed all
12. Dynamic, Music and Voice disabled virtualization, reported mode 1 and
omitted LFE while retaining the other inputs. Mode 1 alone cannot diagnose
a missing XML file. The alternative with virtualization retained passed all
channels but reduced Movie minus Music to +0.95 dB.

The [pairwise results](speaker-comparison.csv) use `demo` for the original,
`dap` for the [installed transfer](dap-bands.csv) and `hyb` for the
[alternative](hyb-bands.csv). Level differences are first minus second.
Band statistics use the exported dB values rounded to four decimal places.

## Dolby Atmos reference clip

The phone decoded Dolby’s [Channel ID 5.1 Atmos, 25 fps H.264](https://ott.dolby.com/OnDelKits/DDP/Dolby_Digital_Plus_Online_Delivery_Kit_v1.4.1/Test_Signals/muxed_streams/MP4/MP4_Muxed_Streams.html)
using `c2.dolby.eac3.decoder.eac3-joc`. The source has a 5.1 core.
MediaCodec returned 12 channels at 48 kHz, mask 743676 (native mask
`0x2d63f`). The byte count and duration indicated signed 16-bit PCM.
We converted decoded seconds 44–60 to float by dividing by 32768.
All twelve channels had nonzero energy. The input SHA-256 was
`790ccf7690dc06c1280fc1ea9ab04921c1794dd98f6c4c91d0dcc33710e4bfbf`.

The phone ran the module’s software spatializer in an isolated process
with the speaker device, multichannel level and the probe's file-input
mode. Each render started fresh and produced 768,000 stereo frames.
The measurements cover the renderer output before downstream hardware.
We held gain and timing fixed and used the same spectrum method as the
synthetic test below. See [third-octave levels](demo-bands.csv).

| Profile | RMS (dBFS) | Output SHA-256 prefix |
| --- | ---: | --- |
| Dynamic | −17.78 | c38b192bee6048c7 |
| Movie | −23.66 | 8130a44938eaeb77 |
| Music | −23.57 | 53ed6260f55af841 |
| Voice | −19.33 | cc415dadea939ea6 |

| Pair | Pearson r | RMS sample error | Spectral shape difference (dB) |
| --- | ---: | ---: | ---: |
| Dynamic / Movie | 0.981979 | 0.065809 | 0.536 |
| Dynamic / Music | 0.981709 | 0.065202 | 0.572 |
| Dynamic / Voice | 0.960132 | 0.039425 | 0.761 |
| Movie / Music | 0.999739 | 0.001660 | 0.097 |
| Movie / Voice | 0.961110 | 0.048490 | 0.699 |
| Music / Voice | 0.962510 | 0.047736 | 0.679 |

All four renders repeated byte for byte in reverse order. With the test
process's XML reader returning no document for the tuning path, the
renderer returned to mode 1. All four then produced the same bytes
(`8ec4d989a9aa43ca`) and therefore identical frequency spectra.

## Apple Music on the phone

The Find X9 Ultra played 1:00–1:10 of Britney Spears’ “Lucky” on the
speaker route at volume 10/160. Studio attached automatically. Each
selection reached the Dolby parameter cache. The renderer reported
mode 15, mask `0x2d63f`, and zero partial or empty normal mixer underruns.
Android's Visualizer returned silence on mixer 0x25 while playback used
spatializer 0x5D. We discarded that meter and left the microphone off.

The [live measurements](../apple-music/profile-levels-fixed.csv) contain
AudioFlinger's digital output power in dB for 120 consecutive 50 ms bins
from each replay. Each profile was selected before playback. Take the
last 137 complete readings and discard the final 17 to skip the tail.
The timestamp is relative to the first scored bin. The meter's window
boundaries varied between runs. Compare each run to Music within its
own group, where the meter windows align. Calculate each level as
`10 * log10(mean(10 ** (dB / 10)))`.

| Group | Profile | Level (dB) | Difference from Music (dB) |
| --- | --- | ---: | ---: |
| A | Music | −81.48 | 0 |
| A | Movie | −81.48 | 0.00 |
| A | Voice | −77.02 | +4.46 |
| B | Music | −81.49 | 0 |
| B | Dynamic | −74.49 | +7.01 |

Movie and Music matched to 0.1 dB in every window. Their speaker settings
share the same maximum-volume boost and use different surround boost
values. Whether their waveforms or spectra differ on this passage remains
unknown. These readings measure neither phase nor frequency content.

## Separate synthetic renderer check

In a shell process on the phone, the module's software spatializer rendered
the [test signal](../../../product/effect/dap/fixture.h) at 48 kHz, using
the multichannel probe with OUT_SPEAKER and an empty connection. The
first second was discarded. Each output contained 288,000 stereo float
frames. Without the tuning XML, Dynamic and Voice both rendered in mode 1
with SHA-256 prefix `05d7e2e0c2ca34fe`. With tuning, all four rendered in
mode 15 with distinct output hashes.

| Profile | SHA-256 prefix |
| --- | --- |
| Dynamic | b864070ed0999f24 |
| Movie | 88bfb08d78639463 |
| Music | e881c5814cf9adde |
| Voice | 73bb587f827a4a6f |

The [spectrum table](synthetic-bands.csv) uses 8,192-frame Hann windows,
50% overlap and power averaged over windows and channels. Each band sums
one-sided FFT power within ±1/6 octave of its center in Hz, referenced to
unit mean square. The waveform comparisons use both channels at their
original gain and timing. The final column is the standard deviation of
the band differences in dB, which removes constant gain differences.

| Pair | Pearson r | RMS sample error | Spectral shape difference (dB) |
| --- | ---: | ---: | ---: |
| Dynamic / Movie | 0.996673 | 0.097751 | 0.930 |
| Dynamic / Music | 0.996553 | 0.100635 | 1.210 |
| Dynamic / Voice | 0.985463 | 0.050174 | 1.380 |
| Movie / Music | 0.999797 | 0.003385 | 0.295 |
| Movie / Voice | 0.988063 | 0.058100 | 0.916 |
| Music / Voice | 0.988287 | 0.060746 | 0.906 |
