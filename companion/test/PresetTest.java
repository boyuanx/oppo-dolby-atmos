package local.audio.atmos;

import android.content.SharedPreferences;
import java.io.*;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

public final class PresetTest {
    private static SharedPreferences preferences() {
        Map<String, Object> values = new HashMap<>();
        return (SharedPreferences) Proxy.newProxyInstance(PresetTest.class.getClassLoader(),
                new Class<?>[]{SharedPreferences.class, SharedPreferences.Editor.class}, (proxy, method, args) -> {
                    String name = method.getName();
                    if (name.equals("edit") || name.equals("apply")) return proxy;
                    if (name.equals("remove")) {
                        values.remove(args[0]);
                        return proxy;
                    }
                    if (name.equals("contains")) return values.containsKey(args[0]);
                    if (name.equals("getAll")) return new HashMap<>(values);
                    if (name.startsWith("get")) return values.getOrDefault(args[0], args[1]);
                    if (name.startsWith("put")) {
                        values.put((String) args[0], args[1]);
                        return proxy;
                    }
                    throw new AssertionError(name);
                });
    }

    private static PresetLibrary read(String data) throws IOException {
        return PresetLibrary.read(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
    }

    private static void reject(String data) {
        try {
            read(data);
            throw new AssertionError("Invalid file accepted");
        } catch (IOException | IllegalArgumentException | IllegalStateException expected) { }
    }

    private static CurveSettings curve(int bands) {
        int[] gains = new int[bands];
        gains[0] = bands == 31 ? -100 : 100;
        ChannelMix mix = new ChannelMix(bands);
        mix.setOverlay(11, bands - 1, -170);
        mix.setMuted(6, true);
        mix.setAttenuation(7, -820);
        return new CurveSettings(gains, -250, mix.encode());
    }

    private static void editing() throws Exception {
        SharedPreferences prefs = preferences();
        PresetLibrary saved = PresetLibrary.load(prefs);
        if (!saved.store(prefs, "One", curve(5), false)
                || !saved.store(prefs, "Two", curve(5), false)
                || !saved.store(prefs, "Three", curve(31), false)
                || !"Two".equals(saved.selected(prefs, 5))
                || !"Three".equals(saved.selected(prefs, 31))
                || !saved.select(prefs, "One")) throw new AssertionError("Per-mode selection");
        CurveSettings current = new CurveSettings(prefs);
        current.edit(2, 320);
        current.mix.setMuted(0, true);
        current.saveMix();
        PresetLibrary stale = PresetLibrary.load(prefs);
        saved = PresetLibrary.load(prefs);
        if (!"One".equals(saved.selected(prefs, 5)) || saved.entries.get("One").levels[2] != 0
                || saved.store(prefs, "Two", current, true) || saved.store(prefs, "One", current, false)
                || saved.store(prefs, "One", curve(31), true)
                || !saved.store(prefs, "One", new CurveSettings(prefs), true))
            throw new AssertionError("Explicit update");
        saved = PresetLibrary.load(prefs);
        CurveSettings updated = saved.entries.get("One");
        if (updated.levels[2] != 320 || !updated.mix.muted(0) || saved.entries.get("Two").levels[2] != 0
                || stale.delete(prefs, "One") || stale.store(prefs, "One", curve(5), true)
                || !saved.delete(prefs, "One") || saved.selected(prefs, 5) != null)
            throw new AssertionError("Stale operation or deletion");
        if (saved.merge(read(stale.encode()), false) != 1 || saved.selected(prefs, 5) != null
                || !"Three".equals(saved.selected(prefs, 31))) throw new AssertionError("Imported selection");
    }

    private static void layouts() {
        SharedPreferences stereo = preferences(), spatial = preferences();
        PresetLibrary old = PresetLibrary.load(stereo);
        if (!old.store(stereo, "Legacy", curve(10), false) || !old.select(stereo, "Legacy"))
            throw new AssertionError("Legacy selection");
        stereo.edit().putBoolean("spatialToggles", true).putBoolean("spatialSurround", true)
                .putBoolean("spatialLeveler", true).putBoolean("spatialIeq", true)
                .putBoolean("includeLfe", true).putInt("spatialProfile", 2).apply();
        PresetLibrary.seedSpatial(stereo, spatial);
        PresetLibrary copy = PresetLibrary.load(spatial);
        if (!"Legacy".equals(copy.selected(spatial, 10)) || new CurveSettings(spatial).hz.length != 10
                || spatial.contains("spatialToggles") || spatial.contains("spatialSurround")
                || spatial.contains("spatialLeveler") || spatial.contains("spatialIeq")
                || spatial.contains("spatialProfile") || spatial.contains("includeLfe"))
            throw new AssertionError("Migration");
        if (!old.store(stereo, "Room", curve(5), false) || !old.select(stereo, "Room")
                || !copy.store(spatial, "Room", curve(31), false) || !copy.select(spatial, "Room")
                || !copy.delete(spatial, "Legacy")) throw new AssertionError("Separate libraries");
        PresetLibrary.seedSpatial(stereo, spatial);
        if (new CurveSettings(stereo).hz.length != 5 || new CurveSettings(spatial).hz.length != 31
                || !"Room".equals(PresetLibrary.load(stereo).selected(stereo, 5))
                || !"Room".equals(PresetLibrary.load(spatial).selected(spatial, 31))
                || PresetLibrary.load(spatial).entries.containsKey("Legacy")
                || !PresetLibrary.load(stereo).entries.containsKey("Legacy"))
            throw new AssertionError("Layout recall");
        new CurveSettings(spatial).edit(0, -480);
        if (new CurveSettings(stereo).levels[0] != 100 || new CurveSettings(spatial).levels[0] != -480)
            throw new AssertionError("Edit isolation");
    }

    private static void outputs() {
        for (boolean spatial : new boolean[]{false, true}) {
            SharedPreferences speaker = preferences(), bt = preferences();
            speaker.edit().putInt("txBass", 2).putInt("txBluetoothWidth", 1)
                    .putString("ten.mix", "original").putBoolean("enabled", true)
                    .putLong("revision", 4L).putInt("spatialProfile", 3).apply();
            OutputSettings.migrate(speaker, bt, spatial);
            if (bt.getInt("txBass", 0) != 2 || bt.getLong("revision", 0) != 4L
                    || !bt.getBoolean("enabled", false) || !"original".equals(bt.getString("ten.mix", ""))
                    || (!spatial && (bt.contains("spatialProfile")
                            || !bt.getBoolean("spatialToggles", false)
                            || bt.getBoolean("spatialSurround", true)
                            || bt.getBoolean("spatialLeveler", true)
                            || bt.getBoolean("spatialIeq", true)
                            || bt.getBoolean("includeLfe", true))))
                throw new AssertionError("Output migration");
            bt.edit().putInt("txBass", 0).putBoolean("enabled", false).putString("ten.mix", "new").apply();
            OutputSettings.migrate(speaker, bt, spatial);
            if (speaker.getInt("txBass", 0) != 2 || !speaker.getBoolean("enabled", false)
                    || bt.getBoolean("enabled", true) || bt.getInt("txBass", 2) != 0
                    || !"original".equals(speaker.getString("ten.mix", ""))
                    || !"new".equals(bt.getString("ten.mix", "")))
                throw new AssertionError("Independent outputs");
        }
        for (int channels : new int[]{0, 2, 12}) {
            if (SpatialProfile.rendererLayout(channels, false) != (channels == 2 ? 2 : 0)
                    || SpatialProfile.rendererLayout(channels, true) != channels)
                throw new AssertionError("Wrong renderer");
        }
        if (!"output_bluetooth".equals(OutputSettings.iconFor("Bluetooth"))
                || !"output_speaker".equals(OutputSettings.iconFor("Speaker"))
                || !"output_wired".equals(OutputSettings.iconFor("Wired"))
                || !"output_usb".equals(OutputSettings.iconFor("USB"))
                || !"output_other".equals(OutputSettings.iconFor("Other output"))
                || !"output_other".equals(OutputSettings.iconFor(null)))
            throw new AssertionError("Wrong output icon");
        if (!OutputSettings.headphoneFor("Bluetooth")
                || !OutputSettings.headphoneFor("USB")
                || !OutputSettings.headphoneFor("Wired")
                || OutputSettings.headphoneFor("Speaker")
                || OutputSettings.headphoneFor("Other output")
                || OutputSettings.headphoneFor(null))
            throw new AssertionError("Wrong headphone classification");
    }

    private static void mobile() throws Exception {
        SharedPreferences prefs = preferences();
        PresetLibrary library = new PresetLibrary();
        prefs.edit().putInt("txWidth", 2).putInt("txBass", 1).apply();
        if (!library.store(prefs, "Old", curve(5), false) || !library.select(prefs, "Old")
                || prefs.getInt("txWidth", -1) != 2 || prefs.getInt("txBass", -1) != 1)
            throw new AssertionError("Older preset changed Dolby Mobile");
        for (int width = 0; width <= 3; width++) {
            for (int bass = 0; bass <= 3; bass++) {
                CurveSettings current = new CurveSettings(prefs);
                current.surround = width;
                current.bass = bass;
                if (!library.store(prefs, "Old", current, true)) throw new AssertionError("Update");
                PresetLibrary copy = read(library.encode());
                SharedPreferences target = preferences();
                target.edit().putInt("txPreset", 2).apply();
                if (!copy.select(target, "Old") || target.getInt("txWidth", -1) != width
                        || target.getInt("txBass", -1) != bass || target.getInt("txPreset", -1) != -1)
                    throw new AssertionError("Dolby Mobile round trip");
                SharedPreferences wireless = preferences();
                wireless.edit().putInt("txWidth", 3 - width).putInt("txPreset", 1).apply();
                if (Monitor.bluetoothWidth(wireless) != 0 || !read(library.encode()).select(wireless, "Old", true)
                        || Monitor.bluetoothWidth(wireless) != width || wireless.getInt("txBass", -1) != bass
                        || wireless.getInt("txWidth", -1) != 3 - width || wireless.getInt("txPreset", -1) != 1)
                    throw new AssertionError("Bluetooth width isolation");
            }
        }
        String json = library.encode();
        reject(json.replace("\"bass\":3", "\"bass\":4"));
        reject(json.replace("\"surround\":3", "\"surround\":-1"));
        reject(json.replace("\"surround\":3,", ""));
        reject(json.replace("\"bass\":3", "\"bass\":3,\"bass\":1"));
        SharedPreferences seeded = preferences();
        PresetLibrary.seedSpatial(prefs, seeded);
        PresetLibrary migrated = PresetLibrary.load(seeded);
        if (!migrated.select(seeded, "Old") || seeded.getInt("txWidth", -1) != -1
                || seeded.getInt("txBass", -1) != -1 || migrated.encode().contains("surround"))
            throw new AssertionError("Spatial migration");
        PresetLibrary spatial = new PresetLibrary();
        if (spatial.merge(read(json), true) != 1 || spatial.encode().contains("\"surround\"")
                || spatial.encode().contains("\"bass\"")) throw new AssertionError("Spatial import");
    }

    private static void spatialDolby() throws Exception {
        // Legacy spatial presets omit Dolby toggles and decode to (-1, -1).
        PresetLibrary legacy = new PresetLibrary();
        legacy.entries.put("Legacy", curve(10));
        CurveSettings parsedLegacy = read(legacy.encode()).entries.get("Legacy");
        if (parsedLegacy.dolbySurround != -1 || parsedLegacy.dolbyLeveler != -1
                || legacy.encode().contains("dolbySurround"))
            throw new AssertionError("Legacy spatial preset");

        // All 4 toggle combinations round-trip cleanly.
        for (int sb = 0; sb <= 1; sb++) {
            for (int lv = 0; lv <= 1; lv++) {
                CurveSettings c = curve(10);
                c.dolbySurround = sb;
                c.dolbyLeveler = lv;
                PresetLibrary lib = new PresetLibrary();
                lib.entries.put("Scene", c);
                String encoded = lib.encode();
                CurveSettings out = read(encoded).entries.get("Scene");
                if (out.dolbySurround != sb || out.dolbyLeveler != lv)
                    throw new AssertionError("Dolby round-trip");

                // Merge preserves Dolby toggles in spatial libraries and strips them in stereo libraries.
                PresetLibrary spatialDst = new PresetLibrary();
                if (spatialDst.merge(read(encoded), true) != 1
                        || spatialDst.entries.get("Scene").dolbySurround != sb
                        || spatialDst.entries.get("Scene").dolbyLeveler != lv)
                    throw new AssertionError("Spatial merge");
                PresetLibrary stereoDst = new PresetLibrary();
                if (stereoDst.merge(read(encoded), false) != 1
                        || stereoDst.entries.get("Scene").dolbySurround != -1
                        || stereoDst.entries.get("Scene").dolbyLeveler != -1
                        || stereoDst.encode().contains("dolbySurround"))
                    throw new AssertionError("Stereo merge");
            }
        }

        // Validation: reject partial, non-boolean, duplicate, or mixed Stereo+Spatial fields.
        CurveSettings full = curve(10);
        full.dolbySurround = 1;
        full.dolbyLeveler = 0;
        PresetLibrary lib = new PresetLibrary();
        lib.entries.put("Full", full);
        String json = lib.encode();
        reject(json.replace("\"dolbyLeveler\":false", "\"dolbyLeveler\":1"));
        reject(json.replace("\"dolbySurround\":true,", ""));
        reject(json.replace(",\"dolbyLeveler\":false", ""));
        reject(json.replace("\"dolbyLeveler\":false", "\"dolbyLeveler\":false,\"dolbyLeveler\":true"));
        reject(json.replace("\"dolbySurround\":true", "\"surround\":1,\"bass\":2,\"dolbySurround\":true"));
    }

    public static void main(String[] args) throws Exception {
        outputs();
        mobile();
        spatialDolby();
        layouts();
        SharedPreferences profiles = preferences();
        profiles.edit().putInt("spatialProfile", 2).putInt("txBass", 3).apply();
        if (Monitor.profile(profiles, true) != 0 || Monitor.profile(profiles, false) != 6)
            throw new AssertionError("Independent upmix defaults and Atmos migration");
        for (int i = 0; i < 8; i++) {
            profiles.edit().putInt("upmixProfile", i).apply();
            if (Monitor.stereoRequest(profiles, Monitor.MOBILE) != (i >= 4 ? SpatialProfile.MOBILE_IEQ : -1)
                    || Monitor.stereoRequest(profiles, Monitor.OFF) != -1
                    || Monitor.stereoRequest(profiles, Monitor.UPMIX) != i)
                throw new AssertionError("Shared stereo IEQ and independent upmix controls");
            if (Monitor.profile(profiles, true) != i || Monitor.profile(profiles, false) != 6
                    || profiles.getInt("txBass", 0) != 3) throw new AssertionError("Stereo profile isolation");
        }
        profiles.edit().putInt("upmixProfile", 8).apply();
        if (Monitor.profile(profiles, true) != 0) throw new AssertionError("Invalid profile");
        editing();
        PresetLibrary library = new PresetLibrary();
        library.entries.put("Quiet", curve(5));
        library.entries.put("Vocal \"B\"", curve(10));
        library.entries.put("原声", curve(31));
        String json = library.encode();
        PresetLibrary copy = read(json);
        if (!copy.encode().equals(json)) throw new AssertionError("Round trip");
        SharedPreferences prefs = preferences();
        copy.save(prefs);
        if (!PresetLibrary.load(prefs).encode().equals(json)) throw new AssertionError("Saved library");
        library.entries.forEach((name, original) -> {
            if (!copy.select(prefs, name)) throw new AssertionError(name);
            CurveSettings actual = new CurveSettings(prefs);
            if (actual.preset != 3) throw new AssertionError("Custom preset not selected");
            PresetLibrary.clearSelection(prefs, actual.hz.length);
            actual.choose(0);
            if (copy.selected(prefs, actual.hz.length) != null || actual.preamp != 0
                    || !Arrays.equals(actual.levels, new int[actual.hz.length])) throw new AssertionError("Flat");
            actual.choose(3);
            if (!Arrays.equals(original.levels, actual.levels) || original.preamp != actual.preamp
                    || !original.mix.encode().equals(actual.mix.encode())) throw new AssertionError(name);
        });
        PresetLibrary local = new PresetLibrary();
        local.entries.put("Quiet", curve(31));
        if (local.merge(copy, false) != 2 || !local.entries.get("Quiet").pro || local.merge(copy, false) != 0)
            throw new AssertionError("Conflict");
        reject(json + "{}");
        reject(json.replace("原声", "Quiet"));
        reject(json.replace("Quiet", ""));
        reject(json.replace("V1", "V2"));
        reject(json.replace("-250", "10"));
        reject(json.replace("-250", "\"-250\""));
        reject(json.replace("-250", "-250.1"));
        reject(json.replace("basic1", "v1"));
        read(json.replace("[-100,", "[1500,").replace(",-170\"", ",1500\""));
        read(json.replace("[-100,", "[-1500,"));
        reject(json.replace("[-100,", "[1501,"));
        reject(json.replace("[-100,", "[-1501,"));
        reject(json.replace(",-170\"", ",1501\""));
        reject(json.replace("[100,", "["));
        reject(json.replace("-820", "-6001"));
        reject(json.replace("\"name\":", "\"name\":\"test\",\"name\":"));
        reject(json + " ".repeat(256 * 1024));
        for (int i = 0; i < PresetLibrary.LIMIT; i++) library.entries.put("Preset " + i, curve(5));
        reject(library.encode());
        try {
            local.merge(library, false);
            throw new AssertionError("Capacity");
        } catch (IllegalArgumentException expected) {
            if (local.entries.size() != 3) throw new AssertionError("Partial import");
        }
        System.out.println("Preset tests passed");
    }
}
