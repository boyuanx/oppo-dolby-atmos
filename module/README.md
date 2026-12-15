# OPPO Find X9 Ultra module builder

The kit targets CPH2841_17.0.1.200(EX01), software codec APEX 372042380, KernelSU 3.3.2 and Magic Mount RS 4.2.1-999. Disable the module before changing firmware or codec APEX versions.

## Build a local ZIP

Use macOS or Linux with Python 3.9+ and erofs-utils with `dump.erofs --cat`. Allow 1 GB of temporary space for the verified vendor image. An extracted vendor directory works without erofs-utils. Supply the Xiaomi.eu NEZHA OS3.0.312.0.WPACNXM ROM and the original codec XML from the matching OPPO. Capture the XML before applying the module.

```sh
adb -s SERIAL exec-out cat /apex/com.android.media.swcodec/etc/media_codecs.xml > stock.xml
python3 package.py /path/to/rom.zip stock.xml atmos.zip
```

Run these commands from the extracted builder kit. The builder verifies all seven payload files. The resulting ZIP contains donor libraries. Keep it private.

## Activate

Configure Magic Mount RS with only `apex` added to the default KernelSU partitions list. Check other modules for conflicting system/apex files first. The installer leaves global settings alone. It checks the exact MMRS configuration file, including comments and spacing. The tested SHA-256 is `7190add45c08a9cf83be46bf04ade88a8ba28901e01fef06b04080b524e8fb97` (stock KernelSU config with `partitions = ["apex"]`).

Install the generated ZIP in KernelSU. After gaining temporary root, use KernelSU’s soft reboot. The module checks the device before mounting and queries Android’s codec list after boot. It refreshes stale media services only while idle. Use the module’s Action button to retry. The last result is in the module directory’s `status` file. A ready result confirms decoder discovery. Check playback separately in Apple Music.

For recovery, disable the module, restore the previous MMRS partition settings and fully reboot. Confirm ordinary playback works before removing the disabled module.
