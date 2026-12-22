<div align="center">

<img src="docs/images/studio-icon.png" alt="Studio app icon" width="88" />

# Dolby Atmos & Studio for OPPO Find X9 Ultra

Play Dolby Atmos tracks in Apple Music on your rooted OPPO Find X9 Ultra. Use the optional Studio app to tune stereo and Atmos separately.

</div>

<p align="center">
  <img src="docs/images/studio-stereo.png" alt="Studio stereo view with Dolby Mobile controls and a 10-band EQ" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-714.png" alt="Studio 7.1.4 speaker map and 20-band live EQ curve" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-settings.png" alt="Studio 1.0.0 Settings with Low power, Learn more and Diagnostics" width="260" />
</p>

<p align="center">
  <sub><strong>Stereo &amp; Dolby Mobile</strong> &nbsp;·&nbsp; <strong>7.1.4 &amp; Dolby Atmos</strong> &nbsp;·&nbsp; <strong>Settings &amp; Diagnostics</strong></sub>
</p>

[Studio 1.0.1 changelog](CHANGELOG.md) · Emulator previews use sample meter levels and replayed Dolby EQ readings.

## Tune your music with Studio

Studio switches presets as you listen. When an Atmos song ends and a stereo track comes on, your stereo EQ kicks back in. You can also give your headphones a little more bass without changing how the phone speaker sounds.

- **Stereo** — Adjust surround and bass with Dolby Mobile.
- **Dolby Atmos** — Tune individual channels or turn on Intelligent EQ. With the bt10 adapter, you can watch all 12 meters and see Dolby’s adjustments on the live EQ graph.
- **EQ and presets** — Choose 5, 10 or 31 bands. Studio adjusts headroom automatically. Save your presets or share them as JSON.

The 12 meters show the 7.1.4 mix going **into** Android’s spatializer. The [recorded Apple Music session](evidence/oppo-live/apple-music/live.log) had stereo output.

## Before you install

This port targets the **OPPO Find X9 Ultra (CPH2841)** running Android 17. Check your firmware and software codec APEX against the versions below. The decoder module stops if the build doesn’t match.

| Component | Tested version |
| --- | --- |
| Firmware | `CPH2841_17.0.1.200(EX01)` |
| Software codec APEX | `372042380` |
| Root | KernelSU 3.3.2 (temporary root) with Magic Mount RS 4.2.1-999 |
| Apple Music | 7.0.3 |

The built-in speaker, Bluetooth A2DP and a USB-C headset have been [tested on the phone](PROGRESS.md). Wired analog headphones, Bluetooth LE Audio, generic USB DACs and Android Auto are still unverified.

> [!WARNING]
> **Disable the decoder module before updating your firmware or software codec APEX.** See the [post-reboot check](runtime/README.md#cph2841-post-reboot-check) and [recovery guide](evidence/oppo-live/README.md#state-and-recovery).

## Get started

### Enable Dolby Atmos in Apple Music

You’ll need the original codec XML from your OPPO and the matching Xiaomi.eu 17 Ultra HyperOS 3 ROM. The module ZIP contains donor libraries, so build it locally and keep it private.

1. [Save the stock codec XML](module/README.md#build-a-local-zip) before installing anything.
2. [Build the decoder kit](module/BUILD.md), then [package and install the module](module/README.md) in KernelSU.
3. After the KernelSU soft reboot, check the module’s `status` file. When it says `ready`, Android can find the decoder. If needed, tap **Action** in KernelSU while audio is idle.
4. Open Apple Music, turn on **Spatial Audio** and play a Dolby Atmos track. Look for the **Dolby Atmos** badge during playback.

### Add Studio (optional)

1. [Build and install Studio 1.0.1](companion/README.md), then open it and grant KernelSU access.
2. [Install the Studio module](product/effect/studio_module/README.md). Choose the base package for EQ or the combined package with the bt10 adapter for the Dolby spatializer, live meters and live EQ. You can also [try the EQ for one boot](product/effect/README.md).
3. Play a song and save your first preset. Bluetooth, USB-C and wired headphones share the same presets.

<details>
<summary>Developer guides and offline tests</summary>

Run these checks from the repository root with Python 3.9 or later. No phone is required.

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
python3 -B -m unittest discover -s module
```

[Studio design](companion/DESIGN.md) · [Phone logs](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)

</details>

## License

Copyright © 2026 boyuanx. The original source code is licensed under the [Mozilla Public License 2.0](LICENSE). See [NOTICE.md](NOTICE.md) for third-party components and trademarks. The license does not grant permission to redistribute vendor libraries or firmware.
