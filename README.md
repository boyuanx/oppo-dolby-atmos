<div align="center">

<img src="docs/images/studio-icon.png" alt="Studio app icon" width="88" />

# Dolby Atmos & Studio for OPPO Find X9 Ultra

This KernelSU module lets Apple Music play Dolby Atmos tracks on a rooted OPPO Find X9 Ultra. The optional Studio app gives you separate EQ settings for stereo and 7.1.4 playback.

</div>

<p align="center">
  <img src="docs/images/studio-stereo.png" alt="Studio Stereo view with Dolby Mobile and inline Save" width="260" />
  &nbsp;&nbsp;&nbsp;&nbsp;
  <img src="docs/images/studio-settings.png" alt="Studio Settings and expanded Diagnostics readout" width="260" />
</p>

<p align="center">
  <sub><strong>Stereo &amp; Dolby Mobile</strong> (left) &nbsp;·&nbsp; <strong>Settings &amp; Diagnostics</strong> (right)</sub>
</p>

## What the phone played

The module adds a Dolby Digital Plus JOC decoder (`c2.dolby.eac3.decoder.eac3-joc`) to Android’s software codec service. The tester [reported seeing](evidence/oppo-live/README.md) the Spatial Audio switch and Dolby Atmos badge in Apple Music. The [playback log](evidence/oppo-live/apple-music/live.log) shows the decoder in use and a 48 kHz, 12-channel track feeding Android’s spatializer. The spatializer sent two channels to the output.

ColorOS can also send stereo through the spatializer thread. Studio selects the EQ from the track’s channel count, so a stereo song still uses your stereo preset.

## Studio

Studio keeps separate settings for the built-in speaker and headphones. Bluetooth, USB-C and wired headphones share one set of presets.

- Choose a 5-, 10- or 31-band parametric EQ with automatic headroom adjustment. Save, update or revert presets in the editor, or import and export them as JSON.
- For stereo, Dolby Mobile adds optional surround and bass. For 7.1.4, you can adjust individual channels and save Surround, Leveler and Intelligent EQ with each preset. The matching adapter also shows live RMS and peak levels for all 12 channels.
- Studio can keep Android Spatial Audio on, bypass ColorOS OReality and show the current mode, output and preset in a notification.

## Tested setup

| Component | Version |
| --- | --- |
| OPPO Find X9 Ultra (`CPH2841`) | Android 17, `CPH2841_17.0.1.200(EX01)` |
| Software codec APEX | `372042380` |
| Apple Music | 7.0.3 |
| Root | KernelSU 3.3.2 (temporary root) with Magic Mount RS 4.2.1-999 |

[Phone tests](PROGRESS.md) covered the built-in speaker, Bluetooth A2DP and a USB-C headset. Wired analog headphones, Bluetooth LE Audio, generic USB DACs and Android Auto remain unverified on the phone.

> [!WARNING]
> **Disable the decoder module before updating firmware or the software codec APEX.** The module checks the exact build and stops on a mismatch. If you already installed the trial, see the [post-reboot check](runtime/README.md#cph2841-post-reboot-check) and [recovery instructions](evidence/oppo-live/README.md#state-and-recovery).

## Installation

Build the ZIPs locally and keep them private. The repository excludes donor firmware and finished modules.

1. Capture the stock OPPO codec XML before installing anything. [Build the decoder kit](module/BUILD.md), then follow the [module guide](module/README.md) with the matching Xiaomi.eu 17 Ultra HyperOS 3 ROM. After temporary root and a KernelSU soft reboot, check the module’s `status` file ([example results](evidence/oppo-auto/)). If needed, tap **Action** when audio is idle. A `ready` result confirms decoder discovery. Play an Atmos track in Apple Music to check playback.
2. For Studio, install the [Studio KernelSU module](product/effect/studio_module/README.md) or try the [one-boot EQ trial](product/effect/README.md). The base module provides EQ. For the Dolby spatializer and live meters, build the combined package with `--spatial`, `--speaker-dap` and `--lfe`.
3. [Build and install the Studio app](companion/README.md) and grant it KernelSU access on first launch.

## Offline checks

Run the decoder and recovery tests from the repository root with Python 3.9 or later. These use recorded and synthetic inputs. You don’t need a phone.

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
python3 -B -m unittest discover -s module
```

## Further reading

- [Studio companion guide](companion/README.md) · [Studio design guidelines](companion/DESIGN.md)
- [Progress log](PROGRESS.md) · [Phone logs](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)
