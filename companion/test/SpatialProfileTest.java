package local.audio.atmos;

import java.util.UUID;

final class SpatialProfileTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    public static void main(String[] args) {
        UUID type = UUID.fromString("ccd4cf09-a79d-46c2-9aae-06a1698d6c8f");
        UUID stock = UUID.fromString("de4d6aaf-4e9d-473d-8168-4ce92d50a637");
        check(SpatialProfile.matches(type, type, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(type, stock, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(stock, type, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(type, type, "Spatializer", "Oplus Holdings Corp."));
        check(!SpatialProfile.matches(type, type, "Other", "Dolby Laboratories"));
        for (int i = -128; i <= 127; ++i) check(SpatialProfile.valid(i) == (i >= 1 && i <= 3));
        check(SpatialProfile.IDS.length == SpatialProfile.NAMES.length);
        check(SpatialProfile.indexOf(-1) == -1 && SpatialProfile.name(-1) == null);
        check(SpatialProfile.indexOf(0) == -1 && SpatialProfile.name(0) == null);
        check(SpatialProfile.indexOf(1) == 0 && "Movie".equals(SpatialProfile.name(1)));
        check(SpatialProfile.indexOf(2) == 1 && "Music".equals(SpatialProfile.name(2)));
        check(SpatialProfile.indexOf(3) == 2 && "Voice".equals(SpatialProfile.name(3)));
        check(SpatialProfile.indexOf(4) == -1 && SpatialProfile.name(4) == null);
        check(SpatialProfile.NATIVE_ROUTE_HASH.length() == 64);
        check(SpatialProfile.NATIVE_ROUTE_HASH_V3.length() == 64);
        check(SpatialProfile.rendererLayout(2, false) == 2 && SpatialProfile.rendererLayout(2, true) == 2);
        check(SpatialProfile.rendererLayout(12, false) == 0 && SpatialProfile.rendererLayout(12, true) == 12);
        check(SpatialProfile.rendererLayout(0, false) == 0 && SpatialProfile.rendererLayout(0, true) == 0);
        String legacy1 = "23893e9182bbfee05242fab28239e4ff5284cbe0258a2b163b8c6edee28c9ce2";
        String legacy2 = "e116257619de566f0119de1e6bcfaa54df4ad0676375b872a104426f35c5c829";
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V3) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V3) == 12);
        check(SpatialProfile.bluetoothHint(2, legacy1) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy1) == 0);
        check(SpatialProfile.bluetoothHint(2, legacy2) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy2) == 0);
        check(SpatialProfile.bluetoothHint(2, "unknown") == 0);
        check(SpatialProfile.bluetoothHint(12, "") == 0);
        check(String.join(",", SpatialProfile.NAMES).equals("Movie,Music,Voice"));
        check(new SpatialProfile().apply(0, true) == SpatialProfile.FAILED);
        check(new SpatialProfile().apply(4, true) == SpatialProfile.FAILED);
        System.out.println("Spatial profile tests passed");
    }
}
