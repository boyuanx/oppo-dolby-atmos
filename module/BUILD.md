# Build the offline kit

Use the [cross-build](../product/cross/README.md) and [Android 17](../product/isolated/README.md#private-build-and-repeat-runs) workspaces for `COMMON` and `LAB`. The tested host used macOS, NDK 30.0.14904198 and SDK Build Tools 36.0.0.

Export `TXDOLBY_ROOT` as described in the [EQ build guide](../product/effect/README.md). Prepare the [Studio effect workspace and patched spatializer](../product/effect/studio_module/README.md#build) for `EQ` and `SRC`. The release uses the compiled TxDolby processor with author permission. The spatializer is used for linking only.

Prepare a private `INPUTS` directory with the Android 17 r1 files `media/codec2/vndk/C2Store.cpp` and `media/module/codecserviceregistrant/Android.bp` at its root. Put the OPPO software APEX libraries used for linking under `sdk/` and the HyperOS 3 `libcodec2_store_dolby.so` under `dms/quiet/`. The service build uses those libraries for linking. The packager excludes them from the kit.

```sh
OUT=$(mktemp -d)
bash product/software/build_service.sh "$LAB" "$COMMON" "$INPUTS" "$OUT/mediaswcodec" FIND_X9_ULTRA_17
bash product/software/build_dms_lab.sh "$OUT/adapter"
cp "$OUT/adapter/quiet/libdmshal.so" "$OUT/"
bash runtime/build-discovery.sh "$OUT"
bash module/build_compat.sh
cp build/compat/compat "$OUT/"
# EQ, COMMON and SRC follow the Studio module guide. Use absolute paths.
bash product/effect/build.sh "$EQ" "$COMMON" "$EQ/sys" tx
cp "$EQ/libatmoseqlab.so" "$OUT/"
bash product/effect/spatial/build_lfe.sh "$EQ" "$COMMON" "$OUT/libstudiolfe.so" "$SRC/libswspatializeraidl.so"
python3 -B module/make_kit.py "$OUT" "$OUT/AtmosBuilder-Find-X9-Ultra-1.5.2.zip"
```

The kit builder checks all six generated artifacts against their pinned hashes. Follow the [kit guide](README.md) to supply the donor ROM and generate the private `Dolby-Atmos-Find-X9-Ultra.zip`.
