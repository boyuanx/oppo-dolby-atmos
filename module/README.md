# Dolby Atmos for OPPO Find X9 Ultra

Extract [AtmosBuilder-CPH2841-1.5.0.zip](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.0/AtmosBuilder-CPH2841-1.5.0.zip) on your computer. It generates one KernelSU module (0.28) with decoder 1.3, Studio EQ 0.26 and the bt14 adapter.

## Check compatibility

The module supports **CPH2841 on ColorOS 17.x** with SELinux enforcing. Check your phone with `adb shell getprop ro.build.display.id`. Disable the module before system updates.

The active software codec APEX version identifies the stock mount. There is no fixed APEX version requirement.

| Check | What must be available |
| --- | --- |
| Native libraries | Arm64 ELF files with the expected library names, direct dependencies and exports for required imports, including symbol versions where specified. |
| Codec2 | The service requires the Codec2 AIDL V2 libraries. Each of the 36 stock codec factories and the Dolby decoder must export `CreateCodec2Factory` and `DestroyCodec2Factory`. |
| Audio effects | The EQ and spatializer implementations must link to audio effect AIDL V3 and expose `createEffect`, `queryEffect` and `destroyEffect`. Studio checks the running audio HAL’s mappings and validates EQ separately so it can remain active if spatializer compatibility fails. |
| Registration and policy | The codec XML must have one decoder list with stock AAC and no conflicting Dolby registration. The module also checks the relevant audio effect registrations, service sandbox rules and Magic Mount settings. |
| Studio controls | The app reads the adapter’s interface version and feature flags for routing, meters, live EQ and stereo processing. Known older adapters use a hash fallback. |

The decoder inserts its entry into the active stock XML. Studio verifies copied effects and tuning against snapshots taken during activation. The builder still checks the supplied binaries and exact donor files because the spatializer patch depends on that donor build.

These checks cannot prove that a library behaves correctly or that all system dependencies load at runtime. The checker passed against factory and active APEX snapshots. [Phone tests](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.0/product/effect/LAB.md#combined-module-028) covered a live update on CPH2841_17.0.1.200(EX01). Fresh boot activation and other firmware builds remain untested.

## Build the module ZIP

Use macOS or Linux with Python 3.9+, `awk`, `patchelf` (tested with 0.19.3) and erofs-utils with `dump.erofs --cat` (tested with 1.9.4). Allow 6 GB of temporary space in addition to the ROM. On macOS you can install the tools with `brew install erofs-utils patchelf`.

1. Obtain the Xiaomi.eu 17 Ultra **NEZHA OS3.0.312.0.WPACNXM** ROM. Keep the original ZIP on your computer. The builder reads only the pinned files and never flashes the ROM.
2. Open a terminal in the extracted builder folder. Supply your original OPPO software codec XML. With one phone connected and root access for ADB, save it from the versioned APEX, which also worked with the previous decoder active on the test phone.

```sh
adb exec-out 'su -c "cat /apex/apex-info-list.xml"' | grep 'moduleName="com.android.media.swcodec"' | grep 'isActive="true"'
# Use the active entry’s numeric versionCode here.
version=REPLACE_WITH_VERSION_CODE
adb exec-out "su -c 'cat /apex/com.android.media.swcodec@$version/etc/media_codecs.xml'" > stock.xml
```

3. Run one command with your ROM path, the stock XML and a **new** output directory.

```sh
python3 build_modules.py /path/to/rom.zip stock.xml modules
```

The builder generates `modules/Dolby-Atmos-CPH2841.zip`. It verifies both partitions before reading their contents, checks the extracted libraries and tuning, prepares the local compatibility changes and verifies the ZIP before publishing the directory. The ZIP contains donor files. **Keep it private.**

You can also pass a directory containing `images/super.img.N` splits, or a fully extracted ROM tree containing both `vendor/` and `odm/`. The latter skips erofs-utils. The decoder-only command remains available as `python3 package.py /path/to/rom.zip stock.xml decoder.zip`.

If the XML fails verification, check that it came from the versioned APEX above. A spatializer digest mismatch can indicate a different patchelf build. Use the tested version and keep the pin checks enabled.

## Activate

1. For the optional Studio controls, install [Studio 1.5.0](https://github.com/boyuanx/oppo-dolby-atmos/releases/download/v1.5.0/Studio-1.5.0.apk) before activating bt14. Studio 1.4.0 cannot detect the new adapter. Open Studio and grant KernelSU access. Release-signed 1.x users can update in place. For a differently signed debug build, export your presets before switching signatures.
   In phone settings, find **Studio** under **Battery optimization** and choose **Don’t optimize** or **Allow background usage → Unrestricted**. On ColorOS, also open **Studio → App info → Battery usage** and turn on **Allow background activity** so effects can recover with the screen off.
2. Configure Magic Mount RS with only `apex` added to the default KernelSU partitions list. Check for conflicting system/apex overlays. Set `mountsource = "KSU"`, `umount = false`, `partitions = ["apex"]` and `extra_mount = []`. Comments, key order and spacing can vary.
3. Use only one decoder overlay. The combined module shares its ID with the standalone Studio module and does not migrate an existing two-module setup. Install `Dolby-Atmos-CPH2841.zip` in KernelSU. It appears as **Dolby Atmos for OPPO Find X9 Ultra**, version `0.28`, with ID `atmos_studio_eq`. Pause playback, calls and recording before activation because audio services restart.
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

An interrupted or forced reboot during startup also counts as incomplete. A boot that completes clears its own marker. Action prints `activation-in-progress` while another activation is running. See the [Studio status guide](https://github.com/boyuanx/oppo-dolby-atmos/blob/v1.5.0/product/effect/studio_module/README.md#installation-and-status) for the Studio side.

The decoder status confirms discovery. Enable Spatial Audio in Apple Music and play a native Atmos track to verify playback. Studio should show **7.1.4**. For a stereo track on compatible headphones, choose **Dolby Atmos** beside **STEREO** and look for **Upmixed to 5.1.2**. Dolby Mobile and the stereo upmixer share an IEQ setting. Native Atmos has its own.

## Recovery

Turn off Studio if enabled and disable **Dolby Atmos for OPPO Find X9 Ultra** in KernelSU. Remove the `apex` partition setting you added to MMRS. Fully reboot when safe to clear temporary mounts. Confirm ordinary playback before removing the disabled module.
