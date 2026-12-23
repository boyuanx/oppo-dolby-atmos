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

[Studio 1.5.0 changelog](CHANGELOG.md)

## Tune your music with Studio

Studio switches presets as you listen. When an Atmos song ends and a stereo track comes on, your stereo EQ kicks back in. You can also give your headphones a little more bass without changing how the phone speaker sounds.

- **Stereo** — Choose Off, Dolby Mobile or Dolby Atmos on headphones. Dolby Mobile and the 5.1.2 upmixer share your Intelligent EQ setting.
- **Dolby Atmos** — Tune individual channels or turn on Intelligent EQ to see Dolby’s adjustments on the live graph. The 12 meters show the 7.1.4 mix entering Android’s spatializer.
- **EQ and presets** — Choose 5, 10 or 31 bands. Studio adjusts headroom automatically. Save your presets or share them as JSON.

## Before you install

Use the module on an **OPPO Find X9 Ultra (CPH2841)** running **ColorOS 17.x**. It [checks the phone’s codec and audio interfaces](module/README.md#check-compatibility), so the software codec APEX version can differ from the one below.

| Component | Tested version |
| --- | --- |
| Firmware | `CPH2841_17.0.1.200(EX01)` |
| Software codec APEX | `372042380` |
| Root | KernelSU 3.3.2 (temporary root) with Magic Mount RS 4.2.1-999 |
| Apple Music | 7.0.3 |

The combined module passed [decoding, EQ and Apple Music tests](product/effect/LAB.md#combined-module-028) after an in-place update without rebooting. Activation at boot remains untested.

> [!WARNING]
> **Disable the module before updating your firmware or software codec APEX.** See the [recovery guide](module/README.md#recovery).

## Get started

1. If you want Studio controls, install the [signed Studio 1.5.0 APK](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.0/Studio-1.5.0.apk), grant Studio KernelSU access and [set up background activity](companion/README.md#battery-settings).
2. Download the [offline builder kit](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.0/AtmosBuilder-CPH2841-1.5.0.zip) and [save your stock codec XML](module/README.md#build-the-module-zip). Extract the kit on macOS or Linux and run the following command with the Xiaomi.eu NEZHA OS3.0.312.0.WPACNXM ROM.

```sh
python3 build_modules.py /path/to/rom.zip stock.xml modules
```

3. Install `modules/Dolby-Atmos-CPH2841.zip` in KernelSU. It appears as **Dolby Atmos for OPPO Find X9 Ultra**. Keep the ZIP private because it contains donor files.
4. [Activate the module](module/README.md#activate) and check for `ready` and `spatial-active`, then enable Spatial Audio in Apple Music. Studio labels native Atmos **7.1.4** and stereo upmix **Upmixed to 5.1.2**.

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
