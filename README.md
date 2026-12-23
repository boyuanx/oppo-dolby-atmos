<div align="center">

<img src="docs/images/studio-icon.png" alt="Studio app icon" width="88" />

# Dolby Atmos & Studio for OPPO Find X9 Ultra

Play Dolby Atmos tracks in Apple Music on your rooted OPPO Find X9 Ultra. Use the optional Studio app to tune stereo and Atmos separately.

</div>

<p align="center">
  <img src="docs/images/studio-stereo.png" alt="Studio stereo view with Dolby Mobile controls and a 10-band EQ" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-714.png" alt="Dolby Standard with 7.1.4 channel meters and the 20-band live Intelligent EQ curve" width="260" />
  &nbsp;&nbsp;
  <img src="docs/images/studio-settings.png" alt="Studio 1.5.0 settings with battery optimization, Learn More and Diagnostics" width="260" />
</p>

<p align="center">
  <sub><strong>Dolby Mobile</strong> &nbsp;·&nbsp; <strong>Native Atmos (7.1.4) with live IEQ</strong> &nbsp;·&nbsp; <strong>Settings</strong></sub>
</p>

[Release 1.5.2 changelog](CHANGELOG.md)

## Tune your music with Studio

Studio switches presets as you listen. When an Atmos song ends and a stereo track comes on, your stereo EQ kicks back in. You can also give your headphones a little more bass without changing how the phone speaker sounds.

- **Stereo** — Choose Off, Dolby Mobile or Dolby Atmos on headphones. Dolby Mobile and the 5.1.2 upmixer share your Intelligent EQ setting.
- **Dolby Atmos** — Tune individual channels or turn on Intelligent EQ to see Dolby’s adjustments on the live graph. The 12 meters show the 7.1.4 mix entering Android’s spatializer.
- **EQ and presets** — Choose 5, 10 or 31 bands. Studio adjusts headroom automatically. Save your presets or share them as JSON.

## Before you install

Use the same builder for the **OPPO Find X9 Ultra** global (**CPH2841**) and China (**PMA110**) models running **ColorOS 17.x**. The module [checks the phone’s codec and audio interfaces](module/README.md#check-compatibility), so the software codec APEX version can differ from the one below.

| Component | Tested version |
| --- | --- |
| Firmware | `CPH2841_17.0.1.200(EX01)`, `CPH2841_17.0.2.300(EX01)` |
| Software codec APEX | `372042380` |
| Root | KernelSU 3.3.2 (temporary root) with Magic Mount RS 4.2.1-999 |
| Apple Music | 7.0.3 (playback), 7.1.0 (Spatial Audio setting) |

[Recovery and uninstall](module/README.md#recovery) · [ColorOS 17.0.2 recovery](product/effect/LAB.md#combined-module-030) · [Apple Music tests with module 0.28](product/effect/LAB.md#combined-module-028)

> [!WARNING]
> **Disable the module before system updates.** After updating, [check compatibility](module/README.md#check-compatibility), re-enable the module and verify that the decoder and spatializer are active.

## Get started

1. Extract the [1.5.2 builder kit](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.2/AtmosBuilder-Find-X9-Ultra-1.5.2.zip) on macOS or Linux. [Install the build tools](module/README.md#build-the-module-zip) and run the command below with the Xiaomi.eu NEZHA OS3.0.312.0.WPACNXM ROM. The module reads your phone’s codec XML during installation.

```sh
python3 build_modules.py /path/to/rom.zip
```

2. Follow the [activation guide](module/README.md#activate) to configure Magic Mount RS and install `modules/Dolby-Atmos-Find-X9-Ultra.zip` in KernelSU. Pause playback, calls and recording before activation.
3. Tap **Action** in KernelSU and look for `Decoder: ready` and `Studio: spatial-active`. Enable Spatial Audio in Apple Music.

**Optional controls.** Install the [signed Studio 1.5.0 APK](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.2/Studio-1.5.0.apk) and grant Studio KernelSU access. For more reliable processing with the screen off, see [battery settings](companion/README.md#battery-settings).

<details>
<summary>Developer guides and offline tests</summary>

Run these offline checks from the repository root with Python 3.9 or later.

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
python3 -B -m unittest discover -s module
```

[Build the kit](module/BUILD.md) · [Build the APK](companion/README.md) · [Studio design](companion/DESIGN.md) · [Phone logs](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)

</details>

## License

Copyright © 2026 boyuanx. The original source code is licensed under the [Mozilla Public License 2.0](LICENSE). Vendor libraries and firmware require separate permission to redistribute. See [NOTICE.md](NOTICE.md) for third-party components and trademarks.
