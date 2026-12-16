---
title: Native framework worker needs the process-local identity shim
author: Jack
date: 2026-12-16
branch: main
id: l-a8ebe66c
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/dap/README.md
  - product/effect/spatial/README.md
  - product/effect/spatial/framework/build_worker.sh
  - product/effect/dap/identity.c
---

## Decided
- Link `product/effect/dap/identity.c` into the native RoomLab `roomworker` with `-Wl,--export-dynamic`. The `property_get` override is resolved from the worker executable for the dlopened vendor library while the disposable image's device build properties remain untouched.
- Keep the shim limited to the disposable native RoomLab build. The independent model worker uses the actual properties, and the phone route remains stock.

## Tried and ruled out
- Relying on the emulator device identity in the framework worker: DMS and ODM tuning were reachable, but the vendor check failed and the adapter kept stock playback.
- Adding LD_PRELOAD for the init-managed worker: unnecessary; exporting `property_get` from the worker executable works under the existing SELinux domain.

## Watch out
- In the matched HyperOS 3 RoomLab image, two healthy 15 s AudioTrack plays wrote 720,000 frames with zero underruns and 1,518 / 1,527 native hops. Killing the worker at 691 hops caused the 96-frame stock fade and the next play reattached with 1,518 hops. This is synthetic framework playback, not Apple Music or phone deployment.
In the code: product/effect/spatial/framework/build_worker.sh, PROGRESS.md, product/effect/spatial/README.md, product/effect/dap/README.md
