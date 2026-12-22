<div align="center">

<img src="docs/images/studio-icon.png" alt="Studio app icon" width="88" />

# Dolby Atmos & Studio for OPPO Find X9 Ultra

Play Dolby Atmos tracks in Apple Music on your rooted OPPO Find X9 Ultra. Use the optional Studio app to tune stereo and Atmos separately.

</div>

<p align="center">
  <img src="docs/images/studio-stereo.png" alt="Studio stereo view with Dolby Mobile controls and a 10-band EQ" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-upmix.png" alt="Stereo upmixed to 5.1.2 with Dolby Atmos and live Intelligent EQ" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-714.png" alt="Native Dolby Atmos with a 7.1.4 speaker map and live Intelligent EQ" width="260" />
</p>

<p align="center">
  <sub><strong>Dolby Mobile</strong> &nbsp;·&nbsp; <strong>Atmos upmix (5.1.2)</strong> &nbsp;·&nbsp; <strong>Native Atmos (7.1.4)</strong></sub>
</p>

[Studio 1.2.1 changelog](CHANGELOG.md) · [Studio Settings](docs/images/studio-settings.png)

Emulator previews use simulated playback, sample meter levels and replayed Dolby EQ readings.

## Tune your music with Studio

Studio switches presets as you listen. When an Atmos song ends and a stereo track comes on, your stereo EQ kicks back in. You can also give your headphones a little more bass without changing how the phone speaker sounds.

- **Stereo** — Choose Off, Dolby Mobile or Dolby Atmos on headphones. Dolby Mobile and the 5.1.2 upmixer share your Intelligent EQ setting.
- **Dolby Atmos** — Tune individual channels or turn on Intelligent EQ. With the bt12 adapter, you can watch all 12 meters and see Dolby’s adjustments on the live EQ graph.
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

Already running Studio 1.2.0 with bt12? Install just the [signed APK](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.2.1/Studio-1.2.1.apk).

1. Download the [signed Studio 1.2.1 APK](https://github.com/boyuanx/oppo-dolby-atmos/releases/tag/v1.2.1) and the [offline builder from 1.2.0](https://github.com/boyuanx/oppo-dolby-atmos/releases/tag/v1.2.0). Install the APK, grant Studio KernelSU access and [set up background activity](companion/README.md#battery-settings).
2. [Follow the installation guide](module/README.md) to save your stock codec XML. Extract the builder on macOS or Linux and run the following command with the Xiaomi.eu NEZHA OS3.0.312.0.WPACNXM ROM.

```sh
python3 build_modules.py /path/to/rom.zip stock.xml modules
```

3. Install the two generated ZIPs in KernelSU. Keep them private because they contain donor files. If your current decoder already works, keep it and update just the app and Studio module.
4. Check for `ready` and `spatial-active`, then enable Spatial Audio in Apple Music. The app labels native Atmos **7.1.4** and stereo upmix **Upmixed to 5.1.2**.

<details>
<summary>Developer guides and offline tests</summary>

Run these checks from the repository root with Python 3.9 or later. No phone is required.

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
python3 -B -m unittest discover -s module
```

[Build the kit](module/BUILD.md) · [Build the APK](companion/README.md) · [Studio design](companion/DESIGN.md) · [Phone logs](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)

</details>

## License

Copyright © 2026 boyuanx. The original source code is licensed under the [Mozilla Public License 2.0](LICENSE). See [NOTICE.md](NOTICE.md) for third-party components and trademarks. The license does not grant permission to redistribute vendor libraries or firmware.
