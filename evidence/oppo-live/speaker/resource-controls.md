# Resource controls · 2026-12-17

Studio 0.26.2, OPPO speaker output, media volume zero, USB power. The
[overnight run](overnight.md) measured resident PSS and total descriptors.
Those readings alone cannot establish a leak. At the start of this follow-up
the same audioserver process had 18,708 KiB PSS **plus 26,492 KiB SwapPss**.
The earlier resident figure had fallen, but much of the memory was in swap.
The [read-only sampler](../../../companion/test/resources.sh) now reports
both and counts socket descriptors separately. It does not inspect traffic.

## Apple Music

The same paused song, queue and position were used throughout. Playback was
44.1 kHz stereo. Four blocks of three five-second plays used an off/on/on/off
order. Each play ended with pause and position restoration. The off blocks
had no Studio service, root helper or insert. All six on plays had the
Studio insert and OReality disabled. The stock mixer effect remained enabled
in all off plays. Counts below are snapshots before each block and after its
third restoration, before the separate seek control.

| Studio | Socket descriptors | Change |
| --- | ---: | ---: |
| Off | 590 → 622 | +32 |
| On | 621 → 647 | +26 |
| On | 648 → 673 | +25 |
| Off | 673 → 699 | +26 |

One 17-second play with the same pause and restoration added ten sockets
in each condition (705 → 715 off, 719 → 729 on). Three pairs of seeks
while paused added seven off and four on. Four controller-only connections
left the count at 726. Across 120 silent player sessions with Apple Music
paused it went from 726 to 725. These counts track repeated Apple Music
playback commands even with Studio absent. The data do not distinguish
a connection pool, delayed cleanup or a leak. Socket descriptors need
not be network connections. The initial 590 sockets were in the same
Apple Music process as the overnight run, with intervening use uncontrolled.

## Android audio server

Each comparison used fresh 48 kHz silent sessions and measured PSS plus
SwapPss in KiB at block boundaries after release. Deltas are sums of
within-block changes. A positive number includes retained allocator
pages, caches and unrelated activity. The effects HAL runs separately.

| Installed companion | Sessions per condition | Off | On |
| --- | ---: | ---: | ---: |
| Stereo | 30 | −789 | +844 |
| Spatialized 7.1.4 | 30 | +968 | +1,898 |

The companion blocks used 15 sessions each in off/on/on/off order per
layout. AudioFlinger confirmed the expected insert state on all 120.
The following controls stopped the companion, leaving the combined module
and Dolby spatializer installed. A separate test client attached only the
named insert. “Stock” means Android EqualizerBundle. Each 12-session block
ran twice in mirrored order. All 144 active-state checks matched.

| Direct control | Sessions per condition | No insert | Studio insert | Stock EQ |
| --- | ---: | ---: | ---: | ---: |
| Stereo | 24 | +524 | +538 | −540 |
| Spatialized 7.1.4 | 24 | +532 | +2,344 | +1,144 |

Further [block measurements](effect-controls.csv) separate creation,
activation and release order.

* **Release order** — In 7.1.4, releasing Studio before track teardown
  added 2,718 KiB across 32 sessions versus 2,044 after. Stock EQ added
  1,032 before and 1,076 after across 16 sessions each. Early release
  gave no consistent improvement.
* **Creation only** — With no mixer dumps during playback, two 12-session
  batches creating Studio without enabling it gained 626 and 780 KiB.
  The disabled stock EQ gained 1,048 KiB over 12 sessions. Enabled Studio
  and stock gained 780 and 704 respectively. No insert gave −4 KiB.
* **Fixed session** — On one held session per layout, repeated parameter
  reads and writes to a disabled insert did not reproduce the steady
  rise. No Studio effect chain remained after teardown. The observed
  growth is associated with fresh session inserts, including stock EQ.
  Neither the exact allocation site nor a Studio-specific leak is proven.

The direct tests used temporary, session-scoped clients. The phone was
left with Studio monitoring Apple Music, the player removed, OReality
enabled and playback paused at the original position. Future endurance
runs should separate continuous streaming from play/pause stress, keep a
no-insert control and measure both resident and swapped memory.
