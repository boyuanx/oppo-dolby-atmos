# Dolby Atmos for OPPO Find X9 Ultra

Extract `AtmosBuilder-Find-X9-Ultra-1.5.1.zip` on your computer. It generates one KernelSU module (0.29) with decoder 1.4, Studio EQ 0.26 and the bt14 adapter.

## Check compatibility

Use **CPH2841** or **PMA110** on **ColorOS 17.x** with SELinux enforcing. Run `adb shell getprop ro.build.display.id` and look for `CPH2841_17.` or `PMA110_17.` at the start of the result. The module uses the active software codec APEX version to locate the stock files, then checks the interfaces below.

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

[View CPH2841 phone results for module 0.29](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.1/product/effect/LAB.md#combined-module-029).

## Build the module ZIP

Use macOS or Linux with Python 3.9+, `patchelf` and erofs-utils with `dump.erofs --cat`. The reference build uses patchelf 0.19.3 and erofs-utils 1.9.4. Allow 6 GB of temporary space in addition to the ROM. On macOS you can install the tools with `brew install erofs-utils patchelf`.

1. Obtain the Xiaomi.eu 17 Ultra **NEZHA OS3.0.312.0.WPACNXM** ROM. Keep the original ZIP on your computer. The builder extracts the required files locally. **Do not flash the ROM.**
2. Open a terminal in the extracted builder folder and run the following command. You can build offline with the phone disconnected.

```sh
python3 build_modules.py /path/to/rom.zip
```

The builder checks both donor partitions, verifies the extracted libraries and tuning, then writes `modules/Dolby-Atmos-Find-X9-Ultra.zip`. If `modules/` already exists, add `--output new-directory` to choose another destination. The ZIP contains donor files. **Keep it private.**

You can also pass a directory containing `images/super.img.N` splits, or a fully extracted ROM tree containing both `vendor/` and `odm/`. The latter skips erofs-utils. The decoder-only command creates `decoder.zip` with `python3 package.py /path/to/rom.zip`.

At installation, the module generates the codec XML from the phone’s active, versioned software codec APEX. It checks for stock AAC and rejects conflicting Dolby entries. It repeats these checks at boot.

A spatializer digest mismatch can indicate a different patchelf build. Use patchelf 0.19.3 and keep the pin checks enabled.

## Activate

1. For the optional Studio controls, install [Studio 1.5.0](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.1/Studio-1.5.0.apk) before activating bt14. Studio 1.4.0 cannot detect the new adapter. Open Studio and grant KernelSU access. Release-signed 1.x users can update in place. For a differently signed debug build, export your presets before switching signatures.
   In phone settings, find **Studio** under **Battery optimization** and choose **Don’t optimize** or **Allow background usage → Unrestricted**. On ColorOS, also open **Studio → App info → Battery usage** and turn on **Allow background activity** so effects can recover with the screen off.
2. Configure Magic Mount RS with only `apex` added to the default KernelSU partitions list. Check for conflicting system/apex overlays. Set `mountsource = "KSU"`, `umount = false`, `partitions = ["apex"]` and `extra_mount = []`. Comments, key order and spacing can vary.
3. Use only one decoder overlay. The combined module shares its ID with the standalone Studio module and does not migrate an existing two-module setup. Install `Dolby-Atmos-Find-X9-Ultra.zip` in KernelSU. It appears as **Dolby Atmos for OPPO Find X9 Ultra**, version `0.29`, with ID `atmos_studio_eq`. Pause playback, calls and recording before activation because audio services restart.
4. For a fresh temporary-root installation, restore temporary root and use the KernelSU soft reboot workflow. Allow boot to complete.
5. Check for `ready` in `decoder.status` and `spatial-active` in `status`. To retry, use the module’s **Action** while audio is idle. It runs decoder activation first and Studio activation second.

```sh
adb shell 'su -c "cat /data/adb/modules/atmos_studio_eq/decoder.status /data/adb/modules/atmos_studio_eq/status"'
```

If the decoder reports anything other than `ready`, check this table.

| Decoder status | Meaning |
| --- | --- |
| `busy` | Audio was active. Use Action when idle |
| `previous-boot-incomplete` | The previous boot stopped after the decoder files were mounted. They now stay unmounted. Use Action, then reboot to try again |
| `retry-next-boot` | Action cleared that marker. The next boot mounts the files |
| `incompatible`, `conflict`, `unexpected-files` | A firmware, MMRS, overlay or file check failed. Nothing was mounted |

An interrupted or forced reboot during startup also counts as incomplete. A boot that completes clears its own marker. Action prints `activation-in-progress` while another activation is running. See the [Studio status guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.1/product/effect/studio_module/README.md#installation-and-status) for the Studio side.

Once the decoder reports `ready`, enable Spatial Audio in Apple Music and play a native Atmos track. Studio should show **7.1.4**. For a stereo track on compatible headphones, choose **Dolby Atmos** beside **STEREO** and look for **Upmixed to 5.1.2**. Dolby Mobile and the stereo upmixer share an IEQ setting. Native Atmos has its own.

## Recovery

Turn off Studio if enabled and disable **Dolby Atmos for OPPO Find X9 Ultra** in KernelSU. Fully reboot when safe to clear temporary mounts. Confirm ordinary playback before removing the disabled module.

**Optional cleanup during recovery or uninstall.** If you added `"apex"` solely for this module, you can remove it from `partitions` in `/data/adb/magic_mount/config.toml` to restore your previous settings. Leave it in place if another module uses it.
