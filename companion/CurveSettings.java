package local.audio.atmos;

import android.content.SharedPreferences;

final class CurveSettings {
    private static final int[][] BASS = {{350,150,0,-50,0}, {400,350,250,150,50,0,-50,-50,0,0}};
    private static final int[][] VOCAL = {{-150,-50,150,250,50}, {-200,-150,-100,-50,50,150,250,200,100,50}};
    final boolean advanced, pro;
    final int[] hz;
    final int[] levels;
    final ChannelMix mix;
    final int channel;
    int preamp, preset;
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
        save();
    }

    void choose(int index) {
        if (pro && index != 0 && index != 3) throw new IllegalArgumentException();
        preset = index;
        int mode = advanced ? 1 : 0;
        for (int i = 0; i < hz.length; i++) {
            switch (index) {
                case 1: levels[i] = BASS[mode][i]; break;
                case 2: levels[i] = VOCAL[mode][i]; break;
                case 3: levels[i] = prefs.getInt(prefix + "custom" + hz[i], 0); break;
                default: levels[i] = 0;
            }
        }
        preamp = index == 3 ? prefs.getInt(prefix + "customPreamp", 0) : 0;
        save();
    }

    private void save() {
        write(prefs.edit(), preset);
    }

    void restore(SharedPreferences target) {
        write(target.edit().putString(mixKey(), mix.encode())
                .putBoolean("advanced", advanced).putBoolean("pro", pro), 3);
    }

    private void write(SharedPreferences.Editor out, int choice) {
        out.putInt(prefix + "preset", choice).putInt(prefix + "preamp", preamp);
        if (choice == 3) out.putInt(prefix + "customPreamp", preamp);
        for (int i = 0; i < hz.length; i++) {
            out.putInt(prefix + "hz" + hz[i], levels[i]);
            if (choice == 3) out.putInt(prefix + "custom" + hz[i], levels[i]);
        }
        out.apply();
    }
}
