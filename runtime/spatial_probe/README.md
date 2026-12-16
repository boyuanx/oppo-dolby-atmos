# Spatial route probe

Build with Android SDK 36 and run on the selected Android 16 or newer
device with the intended headphones already connected. The app uses
no permissions, opens no audio stream and changes no audio settings.
Each build uses a temporary signing key. Install only on a device where
the package is absent.

```sh
bash runtime/spatial_probe/build.sh "$OUT"
adb -s "$SERIAL" install "$OUT/RouteProbe.apk"
adb -s "$SERIAL" shell am start -W -n local.audio.routeprobe/.Probe
adb -s "$SERIAL" shell logcat -d -s SpatialRouteProbe:I | tail -7
adb -s "$SERIAL" uninstall local.audio.routeprobe
```

Check for a fresh group ending in `done` and matching start and end
states. Results use Android Java channel masks in hex. The columns are
stereo, 5.1, 7.1 and 7.1.4, all at 48 kHz. The
[Spatializer API](https://developer.android.com/reference/android/media/Spatializer)
reports format eligibility separately from availability and enablement.
Use the [live route check](../bluetooth_route.py) during Apple Music
playback to verify the decoder, mixer and effects.
