---
title: Hot-swap studio module updates without rebooting temp-root phones
author: Jack
date: 2026-12-20
branch: main
id: l-aa6b383a
scope: repo
status: active
src: agent
touches:
  - ".github/workflows/ci.yml"
  - AGENTS.md
  - README.md
  - companion/AndroidManifest.xml
  - companion/CurveSettings.java
  - companion/Monitor.java
  - companion/Panel.java
  - companion/PresetLibrary.java
  - companion/README.md
  - companion/ResponseView.java
---

## Decided
- On temporary-root phones, hot-swap `atmos_studio_eq` updates in place instead of running `adb reboot` after `ksud module install`. Back up `/data/adb/modules/atmos_studio_eq`, roll back the live spatial mount via `spatial.sh`, replace the module files in `/data/adb/modules/atmos_studio_eq` directly, clear `spatial.failed` if rollback tripped the safety latch, and reactivate via `action.sh`.
- Because the module ships `skip_mount` and bind-mounts `libstudiolfe.so` at runtime via `spatial.sh` and `action.sh`, only the audio HAL needs to restart. Rebooting clears temporary root and blocks verification until the user manually re-enables KernelSU.

## Tried and ruled out
- Running `ksud module install` followed by `adb reboot`: KernelSU stages updates in `/data/adb/modules_update/atmos_studio_eq` waiting for reboot, which loses temporary root (`su: inaccessible or not found`) before the new `libstudiolfe.so` can be verified.

## In the code:
- `product/effect/studio_module/action.sh`
- `product/effect/studio_module/spatial.sh`
- `product/effect/studio_module/common.sh`
- `product/effect/studio_module/build_zip.py`
