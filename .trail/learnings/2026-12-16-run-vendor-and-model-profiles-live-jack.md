---
title: Run vendor and model profiles live through Oppo AAudio
author: Jack
date: 2026-12-16
branch: main
id: l-af91e7b8
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/spatial/README.md
  - product/effect/spatial/run.sh
---

## Decided
- Add `--vendor-live` and `--model-live` to `product/effect/spatial/run.sh`. They push the private stage, start `spatial-service` from a shell-owned temp directory and run `spatial-live` with the phone AAudio sink. The runner still rejects `--oppo --aaudio`.
- Keep `--vendor-profiles` on Oppo on paced/disconnect so prior measurements are unchanged; use `--vendor-live` only for the new phone AAudio checks.

## Tried and ruled out
- Waiting for a system audio route to test the vendor renderer: private AAudio already exercises the vendor effect and FMQ bridge on the target phone without changing system audio configuration.

## Watch out
- All eight vendor layout/profile runs on the idle Find X9 Ultra logged the vendor check PASS and returned `exact=1` with `xruns=0` over 288,000 wet samples. AAudio reported 2,886-frame buffers, 962-frame bursts, queue p50 105.48–106.77 ms and p95 121.22–123.10 ms. The independent model also passed all eight (`exact=1`, `xruns=0`).
- The phone used the current speaker route, STREAM_MUSIC speaker volume stayed 0, and no system audio configuration changed. This proves live processing and AAudio queueing, not audible headphone output, Apple Music routing or stock fallback in system playback.
In the code: product/effect/spatial/run.sh, product/effect/spatial/README.md, PROGRESS.md
