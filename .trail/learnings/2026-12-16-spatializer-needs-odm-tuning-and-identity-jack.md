---
title: Spatializer needs ODM tuning and identity check for profile output
author: Jack
date: 2026-12-16
branch: main
id: l-38f241fd
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/dap/README.md
  - product/effect/dap/run.sh
  - product/effect/dap/stage.py
  - product/effect/spatial/profiles/README.md
---

## Decided
- Stage the matching ODM `/odm/etc/dolby/dax-default-spatializer.xml` when reproducing the Xiaomi software spatializer off-device. The library keeps the ODM tuning when it exists and otherwise falls back to `/vendor/etc/dolby/dax-default-spatializer.xml`; the two files differ and the vendor fallback lacks the high-pass and separated virtual-bass values.
- Treat the vendor check as a real compatibility gate. `DlbGenClass2::check()` decrypts four product property/value pairs (`ro.product.model`, `ro.product.brand`, `ro.product.manufacturer`, `ro.product.device`) and passes with one match; the result reaches `Dap2Process::init()` which disables profile processing when it fails. Offline Oppo reproduction uses a process-local `property_get` shim for brand/manufacturer plus the ODM XML; device properties and library files stay untouched.

## Tried and ruled out
- Staging only the vendor XML: after the check was satisfied, output still differed from the Xiaomi captures and `hfcf`, `vbcg` and `hfon` were rejected as zero-length endpoint parameters. With the ODM XML all 24 calibration captures matched byte for byte and no parameters were rejected.
- Requiring a DMS service connection: the shimmed Oppo run reproduced the captures while `connectDolbyService` still logged failure.

## Watch out
- Do not commit Xiaomi libraries, ODM XML or captures; they stay local. The exact path is offline lab only and has not been wired into live playback.
In the code: product/effect/dap/stage.py, product/effect/dap/identity.c, product/effect/dap/run.sh, product/effect/dap/README.md
