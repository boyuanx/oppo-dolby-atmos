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
        for (int i = -128; i <= 127; ++i) check(SpatialProfile.valid(i) == (i >= 0 && i <= 3));
        check(String.join(",", SpatialProfile.NAMES).equals("Dynamic,Movie,Music,Voice"));
        check(new SpatialProfile().apply(SpatialProfile.UNSET) == SpatialProfile.UNSET);
        System.out.println("Spatial profile tests passed");
    }
}
