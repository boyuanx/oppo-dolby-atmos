package local.audio.atmos;

import android.content.SharedPreferences;

final class CurveSettings {
    final boolean advanced, pro;
    final int[] hz;
    final int[] levels;
    final ChannelMix mix;
    final int channel;
    int preamp, preset;
    // Spatial and older presets omit both controls. Zero is an explicit bypass.
    int surround = -1, bass = -1;
    // Stereo and older spatial presets omit Dolby toggles (-1 = unset, 0 = off, 1 = on).
    int dolbySurround = -1, dolbyLeveler = -1;
    private final SharedPreferences prefs;
    private final String prefix;

    CurveSettings(SharedPreferences prefs) {
        this(prefs, -1);
    }

    CurveSettings(SharedPreferences prefs, int selected) {
        this.prefs = prefs;
        advanced = prefs.getBoolean("advanced", false);
        pro = advanced && prefs.getBoolean("pro", false);
        channel = selected;
        prefix = pro ? "pro." : advanced ? "ten." : "";
        hz = pro ? ChannelMix.THIRD : advanced ? ChannelMix.ADVANCED : ChannelMix.BASIC;
        mix = ChannelMix.decode(prefs.getString(mixKey(), null), hz.length);
        levels = new int[hz.length];
        preset = prefs.getInt(prefix + "preset", 0);
        for (int i = 0; i < hz.length; i++) levels[i] = prefs.getInt(prefix + "hz" + hz[i], 0);
        preamp = prefs.getInt(prefix + "preamp", 0);
        if (channel >= 0) {
            for (int i = 0; i < levels.length; ++i) levels[i] = mix.overlay(channel, i);
            preamp = mix.attenuation(channel);
        }
    }

    int trim() {
        return Math.min(preamp, -ChannelMix.headroom(levels));
    }

    private String mixKey() {
        return pro ? "pro714" : advanced ? "mix714" : "basic714";
    }

    // Read-only copy for the separate root process. No preferences or file paths cross the pipe.
    CurveSettings(int[] gains, int trim, String record) {
        advanced = gains.length != 5;
        pro = gains.length == 31;
        hz = pro ? ChannelMix.THIRD : advanced ? ChannelMix.ADVANCED : ChannelMix.BASIC;
        if (gains.length != hz.length || trim < -1500 || trim > 0) throw new IllegalArgumentException();
        for (int n : gains) if (n < -1500 || n > 1500) throw new IllegalArgumentException();
        levels = gains;
        preamp = trim;
        mix = ChannelMix.decode(record, hz.length);
        if (!mix.encode().equals(record)) throw new IllegalArgumentException();
        prefs = null;
        prefix = pro ? "pro." : advanced ? "ten." : "";
        channel = -1;
    }

    void saveMix() {
        prefs.edit().putString(mixKey(), mix.encode()).apply();
    }

    void edit(int i, int mb) {
        if (channel >= 0) {
            if (i < 0) mix.setAttenuation(channel, preamp = mb);
            else mix.setOverlay(channel, i, levels[i] = mb);
            saveMix();
            return;
        }
        if (i < 0) preamp = mb;
        else levels[i] = mb;
        preset = 3;
        write(prefs.edit(), preset);
    }

    void choose(int index) {
        if (index != 0 && index != 3) throw new IllegalArgumentException();
        if (index == preset && index == 3) return;
        SharedPreferences.Editor out = prefs.edit();
        // Back up the custom curve only when Flat replaces it. Edits write the live keys alone.
        if (index == 0 && preset == 3) {
            out.putInt(prefix + "customPreamp", preamp);
            for (int i = 0; i < hz.length; i++) out.putInt(prefix + "custom" + hz[i], levels[i]);
        }
        preset = index;
        for (int i = 0; i < hz.length; i++)
            levels[i] = index == 3 ? prefs.getInt(prefix + "custom" + hz[i], 0) : 0;
        preamp = index == 3 ? prefs.getInt(prefix + "customPreamp", 0) : 0;
        write(out, index);
    }

    void restore(SharedPreferences target, boolean bluetooth) {
        SharedPreferences.Editor out = target.edit().putString(mixKey(), mix.encode())
                .putBoolean("advanced", advanced).putBoolean("pro", pro);
        if (surround >= 0) {
            // Bluetooth presets must preserve the legacy speaker width fallback.
            if (!bluetooth) out.remove("txPreset");
            out.putInt(bluetooth ? "txBluetoothWidth" : "txWidth", surround).putInt("txBass", bass);
        }
        write(out, 3);
    }

    private void write(SharedPreferences.Editor out, int choice) {
        out.putInt(prefix + "preset", choice).putInt(prefix + "preamp", preamp);
        for (int i = 0; i < hz.length; i++) out.putInt(prefix + "hz" + hz[i], levels[i]);
        out.apply();
    }
}
