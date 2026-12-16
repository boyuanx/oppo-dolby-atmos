---
title: Vendor spatializer is the primary profile renderer
author: Jack
date: 2026-12-16
branch: main
id: l-af66197d
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/dap/README.md
  - product/effect/spatial/README.md
  - product/effect/spatial/bridge.h
  - product/effect/spatial/bridge_test.cpp
  - product/effect/spatial/build.sh
  - product/effect/spatial/live.cpp
  - product/effect/spatial/profiles/README.md
  - product/effect/spatial/run.sh
  - product/effect/spatial/service.cpp
---

## Decided
- Treat the private vendor backend as the primary profile renderer; user-supplied Xiaomi vendor and ODM files are an accepted dependency. The fitted reference model stays as a fallback, not a constraint on the final renderer.
- Link `identity.c` into `spatial-service` and export `property_get` (`-Wl,--export-dynamic`) so the unmodified Xiaomi effect passes its check inside the worker. This keeps the shim process-local and needs no LD_PRELOAD for the worker.

## Tried and ruled out
- Binding the vendor check shim only to the probe: the AIDL service still failed the check on the emulator.
- Putting the vendor `libaudioutils.so` on the same LD_LIBRARY_PATH as the emulator AAudio client: `libaaudio_internal_core` then fails to resolve `audio_utils::set_thread_name`. Exclude vendor `libaudioutils.so` from the vendor live staging; the platform library works for both client and service.
- Verifying vendor live profiles against the fitted model: use an offline vendor session to produce expected output and pass the 1,216-frame delay and full-scale trim to `Bridge`.

## Watch out
- Emulator vendor-profile tests pass (16 AAudio/disconnect runs exact, zero underruns); the Oppo private-service rerun and Apple Music routing are still untested.
In the code: product/effect/spatial/build.sh, product/effect/spatial/live.cpp, product/effect/spatial/bridge.h, product/effect/spatial/run.sh
