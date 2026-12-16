---
title: Use the compatibility-enabled native route and deprecate native-fallback
author: Jack
date: 2026-12-16
branch: main
id: l-08691de0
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
  - README.md
---

## Decided
- The user confirmed the compatibility-check bypass is acceptable for this lab. Keep the bypass-enabled native routes (`native-compatible`, and the temporary system spatializer effect) as the active paths. Mark the `native-fallback` bypass-free mode and any bypass-free system-renderer work as deprecated; the user does not need a bypass-free version unless explicitly requested.
- A bypass-free native Xiaomi build would require an authorized implementation; the independent model is only a 98–99% fallback and not a substitute for native accuracy.

## Watch out
- The committed system trial was rerun for both Apple Music tracks: Lucky (Atmos) reported isSpatialized=true, channelMask 0x2d63f, active spatializer thread; Go Easy (stereo) reported isSpatialized=false, channelMask 0x3, spatializer thread idle and stayed on the normal mixer with Studio/OplusAudioX. Rollback restored stock Oplus and matching config/effect-tree hashes.
In the code: product/effect/spatial/framework/build_adapter.sh, build_worker.sh, alternate.h, service.cpp, README.md, PROGRESS.md
