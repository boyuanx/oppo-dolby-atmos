---
title: System spatializer effect connects Apple Music to the Dolby renderer on Oppo
author: Jack
date: 2026-12-16
branch: main
id: l-1f268835
scope: repo
status: active
src: agent
touches:
  - PROGRESS.md
  - product/effect/spatial/README.md
---

## Decided
- Use the standard system spatializer effect slot on the Oppo for one-boot tests. The audio HAL reads `/odm/etc/audio/audio_module_config_primary.xml` (the active primary configuration), loads effects from `/odm/etc/audio_effects_config.xml`, and resolves a soundfx library from `/vendor/lib64/soundfx`.
- The working overlay copies the current soundfx directory, adds the Xiaomi library plus its six missing dependency libraries with `RUNPATH=$ORIGIN`, adds the ODM `dax-default-spatializer.xml` under a copied `/odm/etc/dolby`, and replaces the `spatializersw` library path and `spatializer` UUID in a copied config. Bind-mount all three and restart `audioserver`.
- Account for the library's check diagnostic being gated by `persist.vendor.dolby.loglevel`; the audio HAL still runs `DlbGenClass2::check()` inside `SpatializerEffectImpl::createContext()`. The local patched `propIsMatched` returns true.

## Tried and ruled out
- Routing Apple Music into the private spatializer service directly: a session effect insert preserves channel count, so the 12-to-2 downmix still needs the system spatializer output path.
- Testing only wired/A2DP: once the effect advertises speaker spatialization masks, a synthetic 12-channel AudioTrack routes to the SPATIALIZER output thread on the current speaker route. Apple Music's Atmos track uses the same path.
- Changing current app/system settings to test: the active config is re-read when the audio HAL restarts; no persistent setting change is needed.

## Watch out
- On the tested Oppo, the effect registered as UUID `ccd4cf09-a79d-46c2-9aae-06a1698d6c8f` with type equal to UUID and implementor Dolby Laboratories. Apple Music's JOC decoder logged `ddpdec_open JOCD_MODE`, the player reported channel mask `0x2d63f` and `isSpatialized=true`; the spatializer output thread was active with one track. `DlbSpatializerProcess` processed more than 5,000 blocks with ProcessingMode=1, while Studio remained attached at 10 bands across 12 channels.
- The phone was restored: unmount the overlays and restart audioserver; verify the config and soundfx tree hashes and the stock Oplus spatializer UUID. The local library compatibility patch and temporary overlay are lab-only; unmodified platform identity still fails the vendor check.
In the code: product/effect/spatial/patch_vendor.py, product/effect/spatial/oppo_spatializer_trial.sh, product/effect/spatial/README.md, PROGRESS.md
