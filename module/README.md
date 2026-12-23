# Dolby Atmos for OPPO Find X9 Ultra

Extract `AtmosBuilder-Find-X9-Ultra-1.5.2.zip` on your computer. It generates one KernelSU module (0.30) with decoder 1.5, Studio EQ 0.26 and the bt14 adapter.

## Check compatibility

The installer checks for **CPH2841** or **PMA110** on **ColorOS 17.x** with SELinux enforcing. The module locates the active software codec APEX and checks the interfaces below.

> [!WARNING]
> **Disable the module before system updates.** After updating, confirm compatibility, re-enable the module and [check for `ready` and `spatial-active`](#activate).

| Check | What must be available |
| --- | --- |
| Native libraries | Arm64 ELF files with the expected library names, direct dependencies and exports for required imports, including symbol versions where specified. |
| Codec2 | The service requires the Codec2 AIDL V2 libraries. Each of the 36 stock codec factories and the Dolby decoder must export `CreateCodec2Factory` and `DestroyCodec2Factory`. |
| Audio effects | The EQ and spatializer implementations must link to audio effect AIDL V3 and expose `createEffect`, `queryEffect` and `destroyEffect`. Studio checks the running audio HAL’s mappings and validates EQ separately so it can remain active if spatializer compatibility fails. |
| Registration and policy | The codec XML must have one decoder list with stock AAC and no conflicting Dolby registration. The module also checks the relevant audio effect registrations, service sandbox rules and Magic Mount settings. |
| Studio controls | The app reads the adapter’s interface version and feature flags for routing, meters, live EQ and stereo processing. Known older adapters use a hash fallback. |

The decoder inserts its entry into the active stock XML. Studio verifies copied effects and tuning against snapshots taken during activation. The builder verifies the supplied binaries and donor files because the spatializer patch depends on the exact donor build.

[View CPH2841 recovery tests for the 0.30 startup fix](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.2/product/effect/LAB.md#combined-module-030).

## Build the module ZIP

Use macOS or Linux with Python 3.9+ and `patchelf`. For a ROM ZIP or split images, allow 6 GB of temporary space and install erofs-utils with `dump.erofs --cat`. A fully extracted `vendor/` and `odm/` tree skips partition reconstruction and erofs-utils. The reference build uses patchelf 0.19.3 and erofs-utils 1.9.4. On macOS, run `brew install erofs-utils patchelf`.

1. Use the Xiaomi.eu 17 Ultra **NEZHA OS3.0.312.0.WPACNXM** ROM ZIP, a directory containing `images/super.img.N` splits or the extracted tree. You only need the ROM when building.
2. Open a terminal in the extracted builder folder and run the following command. You can build offline with the phone disconnected.

```sh
python3 build_modules.py /path/to/rom.zip
```

The builder verifies the donor libraries and tuning, then writes `modules/Dolby-Atmos-Find-X9-Ultra.zip`. If `modules/` already exists, add `--output new-directory` to choose another destination.

The decoder-only command creates `decoder.zip` with `python3 package.py /path/to/rom.zip`.

At installation, the module generates the codec XML from the phone’s active, versioned software codec APEX. It checks for stock AAC and rejects conflicting Dolby entries. It repeats these checks at boot.

A spatializer digest mismatch can indicate a different patchelf build. Use patchelf 0.19.3 and keep the pin checks enabled.

## Activate

1. Configure Magic Mount RS in `/data/adb/magic_mount/config.toml` with `mountsource = "KSU"`, `umount = false`, `partitions = ["apex"]` and `extra_mount = []`.
2. Install `Dolby-Atmos-Find-X9-Ultra.zip` in KernelSU. It appears as **Dolby Atmos for OPPO Find X9 Ultra** (0.30). Use only one decoder overlay. The combined module shares the standalone Studio module ID and does not migrate an existing two-module setup.
3. **Pause playback, calls and recording before activation.** Audio services may restart. For a fresh temporary-root installation, restore temporary root, use the KernelSU soft reboot workflow and wait for startup to finish.
4. Tap **Action** in KernelSU while audio is idle. Look for `Decoder: ready` and `Studio: spatial-active`. Enable Spatial Audio in Apple Music and play an Atmos track.

### Optional Studio controls

The module runs independently. For bt14 controls, install [Studio 1.5.0](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.2/Studio-1.5.0.apk) and grant it KernelSU access. Release-signed 1.x users can update in place. Export presets before switching from a differently signed debug build. For more reliable background processing, you can adjust [battery settings](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.2/companion/README.md#battery-settings).

Studio shows **7.1.4** during native Atmos playback. For stereo on compatible headphones, choose **Dolby Atmos** beside **STEREO** and look for **Upmixed to 5.1.2**. Dolby Mobile and the stereo upmixer share an IEQ setting. Native Atmos has its own.

## Troubleshooting

If Studio reports `spatial-active` but Apple Music has no Spatial Audio option, check the decoder status as well. Older modules can report `incompatible` when KernelSU’s BusyBox parses the Magic Mount RS configuration. Rebuild with the 1.5.2 kit and install module 0.30 using the [activation steps](#activate). The fix keeps the firmware and mount checks in place.

**Optional ADB check.** Read the last status without retrying activation.

```sh
adb shell 'su -c "cat /data/adb/modules/atmos_studio_eq/decoder.status /data/adb/modules/atmos_studio_eq/status"'
```

If the decoder reports anything other than `ready`, check this table.

| Decoder status | Meaning |
| --- | --- |
| `busy` | Audio was active. Use Action when idle |
| `previous-boot-incomplete` | The previous boot stopped after the decoder files were mounted. They now stay unmounted. Use Action, then reboot to try again |
| `retry-next-boot` | Action cleared that marker. The next boot mounts the files |
| `conflict` | Another module has a `system/apex` directory. Check for an older decoder or another APEX overlay. |
| `incompatible`, `unexpected-files` | The decoder stayed unmounted. Check firmware compatibility, Magic Mount RS settings and module files. |

An interrupted or forced reboot during startup also counts as incomplete. A boot that completes clears its own marker. Action prints `activation-in-progress` while another activation is running. See the [Studio status guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.2/product/effect/studio_module/README.md#installation-and-status) for the Studio side.

## Recovery

Turn off Studio if enabled, disable **Dolby Atmos for OPPO Find X9 Ultra** in KernelSU and fully reboot when safe to clear temporary mounts. If you’re troubleshooting audio, check whether ordinary playback works again.

### Uninstall

Turn off Studio if enabled, remove the module in KernelSU and fully reboot when safe to clear temporary mounts.

**Optional cleanup during recovery or uninstall.** If you added `"apex"` solely for this module, you can remove it from `partitions` in `/data/adb/magic_mount/config.toml` to restore your previous settings. Leave it in place if another module uses it.
