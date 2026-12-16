---
title: Rejected native worker falls back to the independent Music model
author: Jack
date: 2026-12-16
branch: main
id: l-8cfad5c9
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/spatial/README.md
  - product/effect/spatial/framework/alternate.h
  - product/effect/spatial/framework/build_adapter.sh
  - product/effect/spatial/framework/build_worker.sh
  - product/effect/spatial/service.cpp
---

## Decided
- Add a `native-fallback` RoomLab mode that keeps the unmodified vendor check and platform identity. When the vendor check reports FAIL, `SpatializerService` discards the vendor effect, swaps to `makeReference()` and retries open with its vendor flag cleared. No vendor library patch, identity shim or `execmem` permission is used.
- The adapter selects the model's 1,440-frame delay for `native-fallback` by preferring `ROOMLAB_FALLBACK` over `ROOMLAB_NATIVE` in `Alternate`.

## Tried and ruled out
- Relying on `native-compatible` (runtime check patch) for the AudioTrack path: another working agent refuses that bypass. The fallback model gives a compatible AudioTrack route without it.
- Aligning the fallback model with the native 1,216-frame delay: the worker's model output uses the 1,440-frame model delay, so the fallback mode uses that delay explicitly.

## Watch out
- Matched OS3 AudioTrack logged the vendor FAIL diagnostic and `fallback model compatibility=-1`, then 1,527 / 1,518 model hops with zero underruns over 720,000 frames. Killing the worker at 768 hops produced the 96-frame stock blend; init restarted it and the next play reattached with 1,518 hops. This is the independent Music model, not native Xiaomi accuracy; the phone route is untested.
In the code: product/effect/spatial/service.cpp, product/effect/spatial/framework/alternate.h, product/effect/spatial/framework/build_adapter.sh, product/effect/spatial/framework/build_worker.sh, PROGRESS.md, product/effect/spatial/README.md
