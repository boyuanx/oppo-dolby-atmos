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

    private static ByteBuffer adapterElf(int version, int capabilities) {
        ByteBuffer elf = ByteBuffer.allocate(148).order(ByteOrder.LITTLE_ENDIAN);
        elf.putInt(0x464c457f).put((byte) 2).put((byte) 1).put((byte) 1);
        elf.putShort(16, (short) 3).putShort(18, (short) 183).putInt(20, 1).putLong(32, 64);
        elf.putShort(52, (short) 64).putShort(54, (short) 56).putShort(56, (short) 1);
        elf.putInt(64, 4).putLong(72, 120).putLong(96, 28);
        elf.position(120);
        elf.putInt(7).putInt(8).putInt(0x53545544).putLong(0x00006f6964757453L);
        return elf.putInt(version).putInt(capabilities);
    }

    private static void checkAdapterCapabilities() throws Exception {
        Path dir = Files.createTempDirectory("studio-adapter");
        Path adapter = dir.resolve("adapter.so");
        Path swap = dir.resolve("swap.so");
        try {
            SpatialProfile profile = new SpatialProfile(adapter);
            check(profile.adapterCapabilities() == 0);
            Files.write(adapter, adapterElf(1, 63).array());
            check(profile.adapterCapabilities() == 63 && profile.hasMeter());
            check(profile.hasNativeRoute() && profile.hasRenderer());
            var modified = Files.getLastModifiedTime(adapter);
            Thread.sleep(20); // Allow a filesystem timestamp tick before restoring mtime.
            Files.write(adapter, adapterElf(2, 63).array());
            Files.setLastModifiedTime(adapter, modified);
            check(profile.adapterCapabilities() == 0 && !profile.hasMeter());
            Files.write(swap, adapterElf(1, 0x104).array());
            Files.setLastModifiedTime(swap, modified);
            Files.move(swap, adapter, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            check(profile.adapterCapabilities() == 4 && profile.hasMeter());
            check(!profile.hasNativeRoute() && !profile.hasRenderer());
            check(!SpatialProfile.hasLiveEq(profile.adapterCapabilities()) && profile.bluetoothHint(2) == 0);
            Files.write(adapter, adapterElf(1, 63).putInt(64, 1).array()); // Marker outside PT_NOTE.
            check(profile.adapterCapabilities() == 0);
            Files.write(adapter, adapterElf(1, 63).putLong(72, Long.MAX_VALUE).array());
            check(profile.adapterCapabilities() == 0);
            Files.write(adapter, adapterElf(1, 63).putInt(124, Integer.MAX_VALUE).array());
            check(profile.adapterCapabilities() == 0);
            Files.write(adapter, adapterElf(1, 63).putShort(18, (short) 62).array()); // x86-64.
            check(profile.adapterCapabilities() == 0);
            Files.delete(adapter);
            check(profile.adapterCapabilities() == 0);
        } finally {
            Files.deleteIfExists(adapter);
            Files.deleteIfExists(swap);
            Files.delete(dir);
        }
    }

    public static void main(String[] args) throws Exception {
        checkAdapterCapabilities();
        // Optional direct checks against the release adapter and a newly built ELF.
        for (String path : args)
            check(new SpatialProfile(Path.of(path)).adapterCapabilities() == 63);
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
        check("standard".equals(SpatialProfile.label(0)));
        check("surround".equals(SpatialProfile.label(1)));
        check("leveler".equals(SpatialProfile.label(2)));
        check("surround+leveler".equals(SpatialProfile.label(3)));
        check("ieq".equals(SpatialProfile.label(4)));
        check("surround+ieq".equals(SpatialProfile.label(5)));
        check("leveler+ieq".equals(SpatialProfile.label(6)));
        check("surround+leveler+ieq".equals(SpatialProfile.label(7)));
        check("Standard".equals(SpatialProfile.summary(false, false)));
        check("Surround".equals(SpatialProfile.summary(true, false)));
        check("Leveler".equals(SpatialProfile.summary(false, true)));
        check("Surround + Level".equals(SpatialProfile.summary(true, true)));
        int bt3 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V3);
        int bt4 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V4);
        int bt5 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V5);
        int bt6 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V6);
        int bt7 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V7);
        int bt8 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V8);
        int bt9 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V9);
        int bt10 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V10);
        int bt11 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH);
        int bt12 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V12);
        int bt13 = SpatialProfile.legacyCapabilities(SpatialProfile.NATIVE_ROUTE_HASH_V13);
        check(SpatialProfile.hasMeter(bt11));
        check(SpatialProfile.hasLiveEq(bt11));
        check(SpatialProfile.hasLiveEq(bt10));
        for (int capabilities : new int[]{bt12, bt13}) {
            check(SpatialProfile.hasMeter(capabilities) && SpatialProfile.hasLiveEq(capabilities));
            for (int width = 0; width <= 3; width++) {
                for (int bass = 0; bass <= 3; bass++) {
                    int hint = SpatialProfile.bluetoothHint(2, capabilities, SpatialProfile.MOBILE_IEQ, width, bass);
                    check(hint == 0x110 + width * 4 + bass);
                    check(SpatialProfile.postMobile(hint) && SpatialProfile.isStereoRenderer(hint));
                    check(SpatialProfile.sameRenderer(0x110, hint) && !SpatialProfile.sameRenderer(0x108, hint));
                    check(SpatialProfile.postMobileActive(hint, SpatialProfile.IEQ) == (width + bass > 0));
                    check(!SpatialProfile.postMobileActive(hint, SpatialProfile.UNSET));
                    check(!SpatialProfile.postMobileActive(hint, SpatialProfile.UNAVAILABLE));
                    check(SpatialProfile.bluetoothHint(2, bt11, 8, width, bass) == 0x108);
                    check(SpatialProfile.bluetoothHint(12, capabilities, 8, width, bass) == 12);
                    check(SpatialProfile.bluetoothHint(2, capabilities, -1, width, bass) == 2);
                }
            }
            check(SpatialProfile.bluetoothHint(2, capabilities, 8, 4, 0) == 2);
            check(SpatialProfile.bluetoothHint(2, capabilities, 8, 0, -1) == 2);
        }
        check(!SpatialProfile.isStereoRenderer(0x10f) && !SpatialProfile.isStereoRenderer(0x120));
        check(!SpatialProfile.postMobileActive(0x108, SpatialProfile.IEQ));
        // A renderer still being built is not a failed one.
        check(SpatialProfile.stereoPending(0, true) == SpatialProfile.UNSET);
        check(SpatialProfile.stereoPending(-1, false) == SpatialProfile.UNSET);
        check(SpatialProfile.stereoPending(-1, true) == SpatialProfile.UNAVAILABLE);
        for (int i = 0; i < 8; i++) {
            int hint = SpatialProfile.bluetoothHint(2, bt11, i);
            check(SpatialProfile.bluetoothHint(2, bt12, i, 3, 3) == hint
                    && SpatialProfile.bluetoothHint(2, bt13, i, 3, 3) == hint && !SpatialProfile.postMobile(hint));
            check(hint == 0x100 + i && SpatialProfile.isStereoRenderer(hint));
            check(SpatialProfile.bluetoothHint(12, bt11, i) == 12);
            check(SpatialProfile.bluetoothHint(0, bt11, i) == 0);
            check(SpatialProfile.bluetoothHint(2, bt10, i) == 2);
            check(SpatialProfile.bluetoothHint(2, 0, i) == 0);
        }
        check(!SpatialProfile.isStereoRenderer(2) && !SpatialProfile.isStereoRenderer(12) && !SpatialProfile.isStereoRenderer(0x109));
        check(SpatialProfile.bluetoothHint(2, bt11, -1) == 2);
        check(SpatialProfile.bluetoothHint(2, bt11, 8) == 0x108);
        check(SpatialProfile.isStereoRenderer(0x108) && SpatialProfile.stereoIeq(8) && !SpatialProfile.valid(8));
        check(SpatialProfile.bluetoothHint(2, bt10, 8) == 2);
        check(SpatialProfile.bluetoothHint(12, bt11, 8) == 12);
        check(SpatialProfile.bluetoothHint(2, bt11, 9) == 2);
        check(SpatialProfile.hasMeter(bt9));
        check(SpatialProfile.bluetoothHint(12, bt9) == 12);
        check(!SpatialProfile.hasLiveEq(bt9));
        check(!SpatialProfile.hasLiveEq(bt8));
        check(!SpatialProfile.hasLiveEq(bt7));
        check(!SpatialProfile.hasLiveEq(0));
        check(SpatialProfile.hasMeter(bt8));
        check(SpatialProfile.bluetoothHint(12, bt8) == 12);
        check(SpatialProfile.hasMeter(bt7));
        check(SpatialProfile.bluetoothHint(12, bt7) == 12);
        check(!SpatialProfile.hasMeter(bt6));
        check(!SpatialProfile.hasMeter(bt5));
        check(!SpatialProfile.hasMeter(bt4));
        check(!SpatialProfile.hasMeter(bt3));
        check(!SpatialProfile.hasMeter(0));
        check(SpatialProfile.rendererLayout(2, false) == 2 && SpatialProfile.rendererLayout(2, true) == 2);
        check(SpatialProfile.rendererLayout(12, false) == 0 && SpatialProfile.rendererLayout(12, true) == 12);
        check(SpatialProfile.rendererLayout(0, false) == 0 && SpatialProfile.rendererLayout(0, true) == 0);
        int legacy1 = SpatialProfile.legacyCapabilities("23893e9182bbfee05242fab28239e4ff5284cbe0258a2b163b8c6edee28c9ce2");
        int legacy2 = SpatialProfile.legacyCapabilities("e116257619de566f0119de1e6bcfaa54df4ad0676375b872a104426f35c5c829");
        check(SpatialProfile.bluetoothHint(2, bt11) == 2);
        check(SpatialProfile.bluetoothHint(12, bt11) == 12);
        check(SpatialProfile.bluetoothHint(2, bt6) == 2);
        check(SpatialProfile.bluetoothHint(12, bt6) == 12);
        check(SpatialProfile.bluetoothHint(2, bt5) == 2);
        check(SpatialProfile.bluetoothHint(12, bt5) == 12);
        check(SpatialProfile.bluetoothHint(2, bt4) == 2);
        check(SpatialProfile.bluetoothHint(12, bt4) == 12);
        check(SpatialProfile.bluetoothHint(2, bt3) == 2);
        check(SpatialProfile.bluetoothHint(12, bt3) == 12);
        check(SpatialProfile.bluetoothHint(2, legacy1) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy1) == 0);
        check(SpatialProfile.bluetoothHint(2, legacy2) == 2);
        check(SpatialProfile.bluetoothHint(12, legacy2) == 0);
        check(SpatialProfile.bluetoothHint(2, SpatialProfile.legacyCapabilities("unknown")) == 0);
        check(SpatialProfile.bluetoothHint(12, 0) == 0);
        check(new SpatialProfile().apply(8, true) == SpatialProfile.FAILED);
        check(new SpatialProfile().apply(-2, true) == SpatialProfile.FAILED);
        checkLiveEqPayload();
        System.out.println("Spatial profile tests passed");
    }
}
