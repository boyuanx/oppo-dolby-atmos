package local.audio.atmos;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.UUID;

final class SpatialProfileTest {
    private static void check(boolean ok) {
        if (!ok) throw new AssertionError();
    }

    private static void checkLiveEqPayload() {
        check(SpatialProfile.LIVE_EQ_METER_BYTES == 72);
        check(SpatialProfile.liveEqGains(null) == null);
        check(SpatialProfile.liveEqGains(new byte[28]) == null);
        check(SpatialProfile.liveEqGains(new byte[73]) == null);
        byte[] sample = new byte[72];
        ByteBuffer payload = ByteBuffer.wrap(sample).order(ByteOrder.LITTLE_ENDIAN);
        check(SpatialProfile.liveEqGains(sample) == null);
        payload.putInt(28, 1).putShort(32, (short) -192).putShort(70, (short) 576);
        short[] gains = SpatialProfile.liveEqGains(sample);
        check(gains != null && gains.length == 20);
        check(gains[0] == -192 && gains[1] == 0 && gains[19] == 576);
        // The same Dolby adjustments must survive silent and full-scale meter readings.
        for (int level : new int[]{0, 64, 128, 255}) {
            java.util.Arrays.fill(sample, 4, SpatialProfile.METER_BYTES, (byte) level);
            check(java.util.Arrays.equals(gains, SpatialProfile.liveEqGains(sample)));
        }
        payload.putShort(32, (short) -193);
        check(SpatialProfile.liveEqGains(sample) == null);
        payload.putShort(32, (short) 0).putShort(70, (short) 577);
        check(SpatialProfile.liveEqGains(sample) == null);
        payload.putShort(70, (short) 0).putInt(28, 257);
        check(SpatialProfile.liveEqGains(sample) == null);
    }

    public static void main(String[] args) throws Exception {
        Path dir = Files.createTempDirectory("studio-adapter");
        Path adapter = dir.resolve("adapter.so");
        Path swap = dir.resolve("swap.so");
        try {
            SpatialProfile profile = new SpatialProfile(adapter);
            check(profile.adapterHash().isEmpty());
            Files.writeString(adapter, "old");
            String first = profile.adapterHash();
            check(first.length() == 64 && !profile.hasMeter());
            check(profile.adapterHash() == first); // Reuse the digest even for unsupported adapters.
            var modified = Files.getLastModifiedTime(adapter);
            Thread.sleep(20); // Allow a filesystem timestamp tick before restoring mtime.
            Files.writeString(adapter, "new");
            Files.setLastModifiedTime(adapter, modified);
            String rewritten = profile.adapterHash();
            check(!first.equals(rewritten));
            Files.writeString(swap, "old");
            Files.setLastModifiedTime(swap, modified);
            Files.move(swap, adapter, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            check(first.equals(profile.adapterHash()));
            Files.writeString(adapter, "replacement");
            check(!first.equals(profile.adapterHash()));
            Files.delete(adapter);
            check(profile.adapterHash().isEmpty());
        } finally {
            Files.deleteIfExists(adapter);
            Files.deleteIfExists(swap);
            Files.delete(dir);
        }
        UUID type = UUID.fromString("ccd4cf09-a79d-46c2-9aae-06a1698d6c8f");
        UUID stock = UUID.fromString("de4d6aaf-4e9d-473d-8168-4ce92d50a637");
        check(SpatialProfile.matches(type, type, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(type, stock, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(stock, type, "Spatializer", "Dolby Laboratories"));
        check(!SpatialProfile.matches(type, type, "Spatializer", "Oplus Holdings Corp."));
        check(!SpatialProfile.matches(type, type, "Other", "Dolby Laboratories"));
        for (int i = -128; i <= 127; ++i) check(SpatialProfile.valid(i) == (i >= 0 && i < 8));
        check(SpatialProfile.IDS.length == 8);
        for (int i = 0; i < 8; ++i) check(SpatialProfile.IDS[i] == i);
        for (boolean sb : new boolean[]{false, true}) {
            for (boolean lv : new boolean[]{false, true}) {
                for (boolean ieq : new boolean[]{false, true}) {
                    int id = SpatialProfile.encode(sb, lv, ieq);
                    check(SpatialProfile.valid(id));
                    check(SpatialProfile.hasSurround(id) == sb);
                    check(SpatialProfile.hasLeveler(id) == lv);
                    check(SpatialProfile.hasIeq(id) == ieq);
                }
            }
        }
        check(SpatialProfile.label(-1) == null && SpatialProfile.label(8) == null);
        check("pure".equals(SpatialProfile.label(0)));
        check("surround".equals(SpatialProfile.label(1)));
        check("leveler".equals(SpatialProfile.label(2)));
        check("surround+leveler".equals(SpatialProfile.label(3)));
        check("ieq".equals(SpatialProfile.label(4)));
        check("surround+ieq".equals(SpatialProfile.label(5)));
        check("leveler+ieq".equals(SpatialProfile.label(6)));
        check("surround+leveler+ieq".equals(SpatialProfile.label(7)));
        check("Pure".equals(SpatialProfile.summary(false, false)));
        check("Surround".equals(SpatialProfile.summary(true, false)));
        check("Leveler".equals(SpatialProfile.summary(false, true)));
        check("Surround + Level".equals(SpatialProfile.summary(true, true)));
        check(SpatialProfile.NATIVE_ROUTE_HASH.length() == 64);
        check(SpatialProfile.NATIVE_ROUTE_HASH_V6.length() == 64);
        check(SpatialProfile.NATIVE_ROUTE_HASH_V5.length() == 64);
        check(SpatialProfile.NATIVE_ROUTE_HASH_V4.length() == 64);
        check(SpatialProfile.NATIVE_ROUTE_HASH_V3.length() == 64);
        check(SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH));
        check(SpatialProfile.hasLiveEq(SpatialProfile.NATIVE_ROUTE_HASH));
        check(SpatialProfile.hasLiveEq(SpatialProfile.NATIVE_ROUTE_HASH_V10));
        for (String digest : new String[]{SpatialProfile.NATIVE_ROUTE_HASH_V12, SpatialProfile.NATIVE_ROUTE_HASH_V13}) {
            check(digest.length() == 64 && SpatialProfile.hasMeter(digest) && SpatialProfile.hasLiveEq(digest));
            for (int width = 0; width <= 3; width++) {
                for (int bass = 0; bass <= 3; bass++) {
                    int hint = SpatialProfile.bluetoothHint(2, digest, SpatialProfile.MOBILE_IEQ, width, bass);
                    check(hint == 0x110 + width * 4 + bass);
                    check(SpatialProfile.postMobile(hint) && SpatialProfile.isStereoRenderer(hint));
                    check(SpatialProfile.sameRenderer(0x110, hint) && !SpatialProfile.sameRenderer(0x108, hint));
                    check(SpatialProfile.postMobileActive(hint, SpatialProfile.IEQ) == (width + bass > 0));
                    check(!SpatialProfile.postMobileActive(hint, SpatialProfile.UNSET));
                    check(!SpatialProfile.postMobileActive(hint, SpatialProfile.UNAVAILABLE));
                    check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH, 8, width, bass) == 0x108);
                    check(SpatialProfile.bluetoothHint(12, digest, 8, width, bass) == 12);
                    check(SpatialProfile.bluetoothHint(2, digest, -1, width, bass) == 2);
                }
            }
            check(SpatialProfile.bluetoothHint(2, digest, 8, 4, 0) == 2);
            check(SpatialProfile.bluetoothHint(2, digest, 8, 0, -1) == 2);
        }
        check(!SpatialProfile.isStereoRenderer(0x10f) && !SpatialProfile.isStereoRenderer(0x120));
        check(!SpatialProfile.postMobileActive(0x108, SpatialProfile.IEQ));
        // A renderer still being built is not a failed one.
        check(SpatialProfile.stereoPending(0, true) == SpatialProfile.UNSET);
        check(SpatialProfile.stereoPending(-1, false) == SpatialProfile.UNSET);
        check(SpatialProfile.stereoPending(-1, true) == SpatialProfile.UNAVAILABLE);
        for (int i = 0; i < 8; i++) {
            int hint = SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH, i);
            check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V12, i, 3, 3) == hint
                    && SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V13, i, 3, 3) == hint && !SpatialProfile.postMobile(hint));
            check(hint == 0x100 + i && SpatialProfile.isStereoRenderer(hint));
            check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH, i) == 12);
            check(SpatialProfile.bluetoothHint(0, SpatialProfile.NATIVE_ROUTE_HASH, i) == 0);
            check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V10, i) == 2);
            check(SpatialProfile.bluetoothHint(2, "", i) == 0);
        }
        check(!SpatialProfile.isStereoRenderer(2) && !SpatialProfile.isStereoRenderer(12) && !SpatialProfile.isStereoRenderer(0x109));
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH, -1) == 2);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH, 8) == 0x108);
        check(SpatialProfile.isStereoRenderer(0x108) && SpatialProfile.stereoIeq(8) && !SpatialProfile.valid(8));
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V10, 8) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH, 8) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH, 9) == 2);
        check(SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V9));
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V9) == 12);
        check(!SpatialProfile.hasLiveEq(SpatialProfile.NATIVE_ROUTE_HASH_V9));
        check(!SpatialProfile.hasLiveEq(SpatialProfile.NATIVE_ROUTE_HASH_V8));
        check(!SpatialProfile.hasLiveEq(SpatialProfile.NATIVE_ROUTE_HASH_V7));
        check(!SpatialProfile.hasLiveEq(""));
        check(SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V8));
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V8) == 12);
        check(SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V7));
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V7) == 12);
        check(!SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V6));
        check(!SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V5));
        check(!SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V4));
        check(!SpatialProfile.hasMeter(SpatialProfile.NATIVE_ROUTE_HASH_V3));
        check(!SpatialProfile.hasMeter(""));
        check(SpatialProfile.rendererLayout(2, false) == 2 && SpatialProfile.rendererLayout(2, true) == 2);
        check(SpatialProfile.rendererLayout(12, false) == 0 && SpatialProfile.rendererLayout(12, true) == 12);
        check(SpatialProfile.rendererLayout(0, false) == 0 && SpatialProfile.rendererLayout(0, true) == 0);
        String legacy1 = "23893e9182bbfee05242fab28239e4ff5284cbe0258a2b163b8c6edee28c9ce2";
        String legacy2 = "e116257619de566f0119de1e6bcfaa54df4ad0676375b872a104426f35c5c829";
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V6) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V6) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V5) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V5) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V4) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V4) == 12);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.NATIVE_ROUTE_HASH_V3) == 2);
        check(SpatialProfile.bluetoothHint(12, SpatialProfile.NATIVE_ROUTE_HASH_V3) == 12);
        check(SpatialProfile.bluetoothHint(2, legacy1) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy1) == 0);
        check(SpatialProfile.bluetoothHint(2, legacy2) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy2) == 0);
        check(SpatialProfile.bluetoothHint(2, "unknown") == 0);
        check(SpatialProfile.bluetoothHint(12, "") == 0);
        check(new SpatialProfile().apply(8, true) == SpatialProfile.FAILED);
        check(new SpatialProfile().apply(-2, true) == SpatialProfile.FAILED);
        checkLiveEqPayload();
        System.out.println("Spatial profile tests passed");
    }
}
