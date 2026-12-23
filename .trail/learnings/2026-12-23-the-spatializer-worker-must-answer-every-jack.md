---
title: The spatializer worker must answer every audio request until its owner joins it
author: Jack
date: 2026-12-23
branch: claude/focused-napier-683302
cost: { minutes: 51, tokens: 359810 }
id: l-1c4967ed
scope: repo
status: active
src: agent
touches:
  - companion/RootEngine.java
  - companion/StereoBypass.java
---

## Decided
- Android's effect client waits for a reply with no timeout, so a worker that exits after an error can hang the whole mixer. The worker now answers every request, invalid samples become silence, and a lost renderer switches permanently to a stereo fold until stop and start or a reopen.
- A changed audio format keeps the same status queue and forwards the queue-update signal, because Android replaces only the data queues on reopen.
- The second renderer is built on its own thread, because Android holds the effect lock during parameter calls and audio would stop for the whole build.

## Tried and ruled out
- One lock for a whole renderer build: profile and stop calls waited for all of it. Locking each vendor call was not enough either, because a plain mutex let the builder retake it. Framework calls now have priority.
- Treating every bypass error as an unreadable dump: Studio and the OPPO effect then processed together without end. Only a tail that is still draining may be tolerated.

## Watch out
- Verified on a phone on 2026-12-22, including second renderer creation during paced processing and headphone playback checked by ear.
- Rebuilding the EQ library also changes the effects folder digest (`protree` in `product/effect/trial.sh`). A stale value makes activation restore stock audio.
- Install the matching app before the bt13 module. Older apps do not recognize the new adapter digest.

In the code: product/effect/spatial/port_loop.h, renderer_fallback.h, renderer_worker.h, speaker_lfe.cpp, companion/RootEngine.java, companion/StereoBypass.java
