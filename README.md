# Dolby Atmos for the OPPO Find X9 Ultra

This project adds a Dolby Digital Plus JOC decoder to Android’s software codec service so Apple Music can play Dolby Atmos tracks.

On the tested phone, Apple Music showed the Spatial Audio switch and the Dolby Atmos badge. [Android’s playback log](evidence/oppo-live/apple-music/live.log) confirmed that Apple Music used the decoder and sent 48 kHz multichannel audio to the system spatializer. Android Auto output hasn’t been tested.

## Tested setup

- OPPO Find X9 Ultra (CPH2841), Android 17, firmware `CPH2841_17.0.1.200(EX01)`
- Apple Music 7.0.3
- KernelSU 3.3.2 with temporary root and Magic Mount RS 4.2.1

## Installation

This is a source release. Building the [codec service](product/software/) requires separately supplied firmware libraries. The repository includes no flashable module or proprietary binaries.

**Disable the trial before updating the firmware or software codec APEX.** The service checks the exact firmware build and exits on a mismatch.

If you already have the trial installed, see the [post-reboot check](runtime/README.md#cph2841-post-reboot-check) and [recovery instructions](evidence/oppo-live/README.md#state-and-recovery).

## Verify the results

Run the recorded playback and recovery tests with Python 3.9 or later. They work offline without a phone.

```sh
python3 -B -m unittest discover -s public_probe
python3 -B -m unittest discover -s runtime
```

[Phone tests](evidence/oppo-live/) · [Emulator tests](evidence/mmrs-swcodec/loose/) · [Firmware comparison](docs/firmware-comparison.md)
