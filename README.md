<div align="center">

<img src="docs/images/studio-icon.png" alt="Studio app icon" width="88" />

# Dolby Atmos & Studio for OPPO Find X9 Ultra

Bring native **Dolby Atmos (7.1.4)** playback to Apple Music on the OPPO Find X9 Ultra, paired with **Studio** — a dark-console parametric EQ, spatializer controller, and live 12-channel meter companion app.

</div>

<p align="center">
  <img src="docs/images/studio-stereo.png" alt="Studio Stereo view with Dolby Mobile and inline Save" width="260" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/images/studio-settings.png" alt="Studio Settings and expanded Diagnostics readout" width="260" />
</p>

<p align="center">
  <sub><strong>Stereo &amp; Dolby Mobile</strong> (left) &nbsp;·&nbsp; <strong>Settings &amp; Diagnostics</strong> (right)</sub>
</p>

## What it does

- **Native Apple Music Dolby Atmos** — adds a Dolby Digital Plus JOC decoder (`c2.dolby.eac3.decoder.eac3-joc`) to Android’s software codec service so Apple Music unlocks the Spatial Audio toggle and plays 48 kHz 7.1.4 Atmos tracks.
- **Clean Atmos vs. Stereo separation** — routes 7.1.4 Atmos tracks through the Dolby Spatializer (with **Surround**, **Leveler**, and **Intelligent EQ** controls), while keeping Stereo tracks out of the spatializer with optional **Dolby Mobile** Surround and Bass.
- **Studio companion app**
  - **5, 10, or 31-band parametric EQ** with animated curve morphing, automatic headroom protection, and inline **Save** / **Update** / **Revert** preset controls.
  - **Named presets** with JSON import/export; 7.1.4 presets bundle Dolby toggle states.
  - **Per-channel 7.1.4 editor & live meters** — volume-independent 12-channel RMS and peak-hold bars integrated into the speaker room map.
  - **Smart output banks** — Bluetooth, USB-C, and wired headphones share one bank; the built-in speaker stays separate.
  - **System audio management & status** — optionally keep Android Spatial Audio on and ColorOS OReality bypassed, plus an optional readout-only notification showing the active mode, output, and preset.

## How it works

<p align="center">
  <img src="docs/images/signal-flow.png" alt="Audio signal routing diagram for Dolby Atmos 7.1.4 and Stereo 2.0" width="880" />
</p>

On the tested phone, Apple Music used the JOC decoder and routed 48 kHz multichannel audio to the system spatializer ([playback log](evidence/oppo-live/apple-music/live.log)). When Bluetooth connects while an idle spatializer output has gone stale, Studio automatically bounces Android’s spatializer once to recover 7.1.4 routing.

## Compatibility & requirements

| Component | Tested setup |
| --- | --- |
| Device & OS | OPPO Find X9 Ultra (`CPH2841`), Android 17, `CPH2841_17.0.1.200(EX01)` |
| Player | Apple Music 7.0.3 |
| Root stack | KernelSU 3.3.2 (temporary root) with Magic Mount RS 4.2.1 |
| Outputs | Built-in speaker, Bluetooth, USB-C, and wired headphones |

**Android Auto** output has not been tested. Donor firmware binaries and finished module ZIPs are excluded from this repository — you build them locally from your own ROM.

## Quick start

1. **Build & install the decoder module** — Follow the [module builder guide](module/README.md) with your own Xiaomi.eu 17 Ultra HyperOS 3 ROM and original OPPO codec XML ([build the kit from source](module/BUILD.md)). After temporary root and a KernelSU soft reboot, the module verifies the decoder and refreshes stale media services when idle. Use **Action** in KernelSU to retry ([test results](evidence/oppo-auto/)).
2. **Add the optional Studio effect & spatializer** — Install the [Studio KernelSU module](product/effect/studio_module/README.md) for boot activation (or the [one-boot trial](product/effect/README.md) for manual testing).
3. **Install the Studio app** — Build and install the [Studio companion app](companion/README.md), then grant it KernelSU access on first launch.

> [!WARNING]
> **Disable the decoder module before updating firmware or the software codec APEX.** The service verifies the exact firmware build and exits on a mismatch. If you already have the trial installed, check the [post-reboot check](runtime/README.md#cph2841-post-reboot-check) and [recovery instructions](evidence/oppo-live/README.md#state-and-recovery).

## Verify offline

Run the recorded playback and recovery tests with Python 3.9+ (no phone required):

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
python3 -B -m unittest discover -s module
```

## Guides & evidence

- [Studio companion guide](companion/README.md) · [Studio design guidelines](companion/DESIGN.md)
- [Progress log](PROGRESS.md) · [Phone tests](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)
