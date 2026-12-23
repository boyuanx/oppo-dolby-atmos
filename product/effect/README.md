# Atmos EQ Studio trial

For OPPO Find X9 Ultra `CPH2841_17.0.1.200(EX01)` with temporary KernelSU root and the Atmos decoder. Extract the matching kit on the host. This ZIP is not a flashable module.

Studio adds a session insert alongside the stock effects. The temporary mounts register it system-wide but leave DynamicsProcessing unchanged. The companion attaches it to the verified playback session. AudioFlinger manages volume and mute.

For boot activation, use the separate [Studio KernelSU package](studio_module/README.md).

## Reapply after a reboot

Restore root and the decoder first. Start with the stock effects directory. Reboot to clear older trials. For 0.11 through 0.23, use the previous kit’s rollback script before installing 0.24. For 0.10, use the matching 0.10 script with `pro-rollback` followed by `rollback` if both old layers are active. Pause playback and stop calls and recording. Activation restarts audio services.

Run from the extracted folder with only the target phone connected. Stop on any failed check.

```sh
shasum -a 256 -c SHA256SUMS
adb shell mkdir -p /data/local/tmp/atmos-studio-024
adb push libatmoseqlab.so /data/local/tmp/atmos-studio-024/
adb shell "su -c 'sh -s -- check'" < trial.sh
adb shell "su -c 'sh -s -- activate'" < trial.sh
adb shell "su -c 'sh -s -- verify'" < trial.sh
adb install -r AtmosEQ.apk
```

Grant Atmos EQ KernelSU access and open the panel. The app and presets survive a reboot. The RAM mounts must be reapplied.

## Rollback

Switch off Atmos EQ and stop playback, calls and recording. Run the command below or reboot if audio fails to recover.

```sh
adb shell "su -c 'sh -s -- rollback'" < trial.sh
```

See [lab results](LAB.md) for scope and measurements.

## Source build

Use the repository's Codec2 cross lab for `COMMON`, including its generated FMQ headers and platform libc++ configuration. In a fresh private `EQ` directory, put the matching `android.hardware.audio.effect-V3-ndk.so` in `phone/`. Supply `libc++.so` and `libbinder_ndk.so` from the local Android 17 build in `SYS`. Use NDK 30.0.14904198 and SDK Build Tools 36.0.0.

```sh
bash product/effect/generate.sh "$EQ" "$COMMON"
bash product/effect/build.sh "$EQ" "$COMMON" "$SYS" tx
```

The generator checks its AOSP inputs against [pinned hashes](../aosp.sha256). For the 0.24 build set `TXDOLBY_ROOT` to the absolute path of the local TxDolby checkout at `2d35615060f9986a2774dcaf17df19605c956d01`. The build verifies its source and seed header and expands the workspace in a private staged copy. The EQ-only target `dedicated` builds without that checkout.

The trial script pins the tested Dolby Mobile binary. Verify new builds with the isolated tests in LAB.md before changing the library and tree digests. Never distribute device libraries.
