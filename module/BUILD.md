# Build the offline kit

Use the [cross-build](../product/cross/README.md) and [Android 17](../product/isolated/README.md#private-build-and-repeat-runs) workspaces for `COMMON` and `LAB`. The tested host used macOS, NDK 30.0.14904198 and SDK Build Tools 36.0.0.

Prepare a private `INPUTS` directory with the Android 17 r1 files `media/codec2/vndk/C2Store.cpp` and `media/module/codecserviceregistrant/Android.bp` at its root. Put the pinned OPPO software APEX libraries under `sdk/` and the HyperOS 3 `libcodec2_store_dolby.so` under `dms/quiet/`. The service build uses those libraries for linking. The packager excludes them from the kit.

```sh
OUT=$(mktemp -d)
bash product/software/build_service.sh "$LAB" "$COMMON" "$INPUTS" "$OUT/mediaswcodec" CPH2841_17.0.1.200
bash product/software/build_dms_lab.sh "$OUT/adapter"
cp "$OUT/adapter/quiet/libdmshal.so" "$OUT/"
bash runtime/build-discovery.sh "$OUT"
python3 -B module/make_kit.py "$OUT" "$OUT/builder.zip"
```

The kit builder checks all three generated artifacts against the tested hashes. Follow the [kit guide](README.md) to supply firmware inputs and generate a private ZIP.
