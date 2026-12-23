# Build both OPPO Find X9 Ultra modules

Use the **AtmosBuilder-CPH2841-1.2.0.zip** asset from the [Studio 1.2.0 release](https://github.com/boyuanx/oppo-dolby-atmos/releases/tag/v1.2.0). Extract it on your computer. The builder runs offline. Only the two ZIPs it creates belong in KernelSU.

## Check compatibility

This kit targets **CPH2841_17.0.1.200(EX01)** with software codec APEX **372042380**, KernelSU 3.3.2 and Magic Mount RS 4.2.1-999. Check your phone first.

```sh
adb shell getprop ro.build.display.id
adb shell 'su -c "ls -d /apex/com.android.media.swcodec@*"'
```

Stop if the firmware or APEX version differs. Disable both modules before changing firmware or updating the codec APEX.

## Build the two ZIPs

Use macOS or Linux with Python 3.9+, `patchelf` (tested with 0.19.3) and erofs-utils with `dump.erofs --cat` (tested with 1.9.4). Allow 6 GB of temporary space in addition to the ROM. On macOS you can install the tools with `brew install erofs-utils patchelf`.

1. Obtain the Xiaomi.eu 17 Ultra **NEZHA OS3.0.312.0.WPACNXM** ROM. Keep the original ZIP on your computer. The builder reads only the pinned files and never flashes the ROM.
2. Open a terminal in the extracted builder folder. Supply your original OPPO software codec XML. With one phone connected and root access for ADB, save it from the versioned APEX, which also worked with the previous decoder active on the test phone.

```sh
adb exec-out 'su -c "cat /apex/com.android.media.swcodec@372042380/etc/media_codecs.xml"' > stock.xml
```

3. Run one command with your ROM path, the stock XML and a **new** output directory.

```sh
python3 build_modules.py /path/to/rom.zip stock.xml modules
```

| Generated file | Purpose | KernelSU status when ready |
| --- | --- | --- |
| `modules/Atmos-Decoder-CPH2841.zip` | Apple Music Dolby Atmos decoding | `ready` |
| `modules/Studio-bt12-CPH2841.zip` | Studio 0.25 EQ, spatializer, stereo upmix, meters and Intelligent EQ | `spatial-active` |

The builder verifies both partitions before reading their contents, checks the extracted libraries and tuning, prepares the local compatibility changes and verifies both ZIPs before publishing the directory. The generated ZIPs contain donor files. **Keep both private.**

You can also pass a directory containing `images/super.img.N` splits, or a fully extracted ROM tree containing both `vendor/` and `odm/`. The latter skips erofs-utils. The decoder-only command remains available as `python3 package.py /path/to/rom.zip stock.xml decoder.zip`.

If the XML fails verification, check that it came from the versioned APEX above. The expected SHA-256 is `ef788ca91abb0c782f5e53848376ab3ebe89323d7a00e1ff5a616246fc6fd89e`. A spatializer digest mismatch can indicate a different patchelf build. Use the tested version and keep the pin checks enabled.

## Activate

1. Install [Studio 1.2.1](https://github.com/boyuanx/oppo-dolby-atmos/releases/tag/v1.2.1) before activating bt12. Open Studio and grant KernelSU access. Release-signed 1.x users can update in place. For a differently signed debug build, export your presets before switching signatures.
   In phone settings, find **Studio** under **Battery optimization** and choose **Don’t optimize** or **Allow background usage → Unrestricted**. On ColorOS, also open **Studio → App info → Battery usage** and turn on **Allow background activity** so effects can recover with the screen off.
2. Configure Magic Mount RS with only `apex` added to the default KernelSU partitions list. Check for conflicting system/apex overlays. The decoder checks the exact MMRS configuration including whitespace. The tested SHA-256 is `7190add45c08a9cf83be46bf04ade88a8ba28901e01fef06b04080b524e8fb97` (stock KernelSU config with `partitions = ["apex"]`).
3. For an existing active Studio module, first follow **Upgrading Studio** below. Install the **decoder** ZIP in KernelSU. Existing users with the working 1.x decoder can keep it. Install the **Studio** ZIP for bt12. Pause playback, calls and recording before activation because audio services restart.
4. For a fresh temporary-root installation, restore temporary root and use the KernelSU soft reboot workflow. Allow boot to complete. See the [Studio module guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.2.0/product/effect/studio_module/README.md#installation-and-status).
5. Check each module's status. Use **Action** on the affected module while audio is idle to retry.

```sh
adb shell 'su -c "cat /data/adb/modules/atmos_swcodec_trial/status /data/adb/modules/atmos_studio_eq/status"'
```

If the decoder reports anything other than `ready`, check this table.

| Decoder status | Meaning |
| --- | --- |
| `busy` | Audio was active. At boot the module waits briefly for Studio to finish. Use Action when idle |
| `previous-boot-incomplete` | The previous boot stopped after the decoder files were mounted. They now stay unmounted. Use Action, then reboot to try again |
| `retry-next-boot` | Action cleared that marker. The next boot mounts the files |
| `incompatible`, `conflict`, `unexpected-files` | A firmware, MMRS, overlay or file check failed. Nothing was mounted |

An interrupted or forced reboot during startup also counts as incomplete. A boot that completes always clears its own marker. Action prints `activation-in-progress` while another activation is running.

The decoder status confirms discovery. Enable Spatial Audio in Apple Music and play a native Atmos track to verify playback. Studio should show **7.1.4**. For a stereo track on compatible headphones, choose **Dolby Atmos** beside **STEREO** and look for **Upmixed to 5.1.2**. Dolby Mobile and the stereo upmixer share an IEQ setting. Native Atmos has its own.

## Upgrading Studio

Keep your working decoder. Install the new app first. If Studio is already active, turn processing off and stop playback, calls and recording. Before replacing the old Studio files, undo the old spatializer overlay and then the old EQ overlay with the matching installed scripts. Run these commands only for active overlays, from the KernelSU master mount namespace. Skip the first command for an EQ-only installation.

```sh
adb shell 'su -c "sh /data/adb/modules/atmos_studio_eq/spatial.sh rollback"'
adb shell 'su -c "sh /data/adb/modules/atmos_studio_eq/trial.sh rollback"'
```

Wait for `stock-restored` after each active layer. Stop if a check fails. Let the old monitor exit, which can take a minute. Install the new Studio ZIP in KernelSU. On temporary-root phones with an in-place update, verify that the active module directory contains version 0.25, then use **Action** while idle. If KernelSU only staged the update, follow its activation workflow before using **Action**. Confirm `spatial-active` and turn Studio back on. If Action reports `stale-overlay`, the old spatializer is still mounted. Run the first command above, then use Action again.

## Recovery

Turn off Studio and disable the affected modules in KernelSU. Restore the previous MMRS partition settings if disabling the decoder. Fully reboot when safe to clear temporary mounts. Confirm ordinary playback before removing disabled modules. See the [decoder recovery guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.2.0/evidence/oppo-live/README.md#state-and-recovery) and [Studio status guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.2.0/product/effect/studio_module/README.md#installation-and-status).
