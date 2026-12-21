package local.audio.atmos;

import java.util.Arrays;

/** Per-channel settings for the native Android 7.1.4 output mask. All gains are millibels. */
final class ChannelMix {
    // AudioFormat.CHANNEL_OUT_7POINT1POINT4 >> 2, in ascending native bit order.
    static final int MASK = 0x2d63f;
    static final int CHANNELS = 12, BANDS = 10;
    static final int[] BASIC = {60, 230, 910, 3600, 14000};
    static final int[] ADVANCED = {31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
    static final int[] THIRD = {20, 25, 31, 40, 50, 63, 80, 100, 125, 160, 200, 250,
            315, 400, 500, 630, 800, 1000, 1250, 1600, 2000, 2500, 3150, 4000, 5000,
            6300, 8000, 10000, 12500, 16000, 20000};
    private static final double[][] PRO = response(THIRD, 4.318);
    private static final double[][] FIVE = response(BASIC, .8), TEN = response(ADVANCED, 1.414);
    private static final String[] NAMES = {
            "FL", "FR", "FC", "LFE", "BL", "BR", "SL", "SR", "TFL", "TFR", "TBL", "TBR"
    };
    private final int[] attenuation = new int[CHANNELS];
    private final boolean[] muted = new boolean[CHANNELS];
    private final int[][] overlays;
    private final int bands;
    ChannelMix() { this(BANDS); }
    ChannelMix(int count) {
        if (count != 5 && count != BANDS && count != 31) throw new IllegalArgumentException("Unknown band count");
        bands = count;
        overlays = new int[CHANNELS][bands];
    }

    static String name(int ch) { return NAMES[ch]; }

    // Match the native 48 kHz peaking filters. Each filter's maximum in a frequency
    // interval is at the endpoint closest to its center, or at the center itself.
    private static double[][] response(int[] hz, double q) {
        double[][] ratios = new double[(hz.length - 1) * 8][hz.length];
        for (int k = 0; k < ratios.length; k++) {
            int j = k / 8;
            double step = (hz[j+1] - hz[j]) / 8.;
            for (int i = 0; i < hz.length; i++) {
                double f = hz[j] + step * (k % 8 + (i > j ? 1 : 0));
                double w = Math.PI * f / 24000, center = Math.PI * hz[i] / 24000;
                double r = (Math.cos(w) - Math.cos(center)) * 2 * q / (Math.sin(center) * Math.sin(w));
                ratios[k][i] = r*r;
            }
        }
        return ratios;
    }

    static int headroom(int[] levels) {
        int boosts = 0, max = 0;
        for (int mb : levels) if (mb > 0) { boosts++; max = Math.max(max, mb); }
        if (boosts <= 1) return boosts == 0 ? 0 : max + 100;
        double[] gains = new double[levels.length];
        for (int i = 0; i < levels.length; i++)
            if (levels[i] > 0) gains[i] = Math.pow(10, levels[i] / 2000.);
        double peak = 1;
        for (double[] ratio : levels.length == 5 ? FIVE : levels.length == 31 ? PRO : TEN) {
            double power = 1;
            for (int i = 0; i < gains.length; i++)
                if (gains[i] > 0) power *= (ratio[i] + gains[i]) / (ratio[i] + 1 / gains[i]);
            peak = Math.max(peak, power);
        }
        // Reserve one additional dB for boosted profiles. Cuts never offset boosts.
        return (int) Math.ceil(1000 * Math.log10(peak) - 1e-6) + 100;
    }
    int attenuation(int ch) { return attenuation[ch]; }
    boolean muted(int ch) { return muted[ch]; }
    int overlay(int ch, int band) { return overlays[ch][band]; }

    void setAttenuation(int ch, int mb) { attenuation[ch] = checked(mb, -6000, 0); }
    void setMuted(int ch, boolean value) { muted[ch] = value; }
    void setOverlay(int ch, int band, int mb) { overlays[ch][band] = checked(mb, -1500, 1500); }

    private static int checked(int value, int low, int high) {
        if (value < low || value > high) throw new IllegalArgumentException("Value out of range");
        return value;
    }

    static final class Effective {
        private final int[][] levels;
        private Effective(int bands) { levels = new int[CHANNELS][bands]; }
        private int sharedTrim;
        int sharedTrim() { return sharedTrim; }
        private final int[] trims = new int[CHANNELS];
        private final boolean[] muted = new boolean[CHANNELS];

        int[] levels(int ch) { return levels[ch].clone(); }
        int trim(int ch) { return trims[ch]; }
        boolean muted(int ch) { return muted[ch]; }
    }

    Effective effective(int[] levelsMb, int preampMb) {
        if (levelsMb == null || levelsMb.length != bands)
            throw new IllegalArgumentException("Invalid band count");
        for (int mb : levelsMb) checked(mb, -1500, 1500);
        Effective result = new Effective(bands);
        int shared = checked(preampMb, -1500, 0);
        int[] requiredHeadroom = new int[CHANNELS];
        // Include muted channels so toggling mute cannot change any other channel's gain.
        for (int ch = 0; ch < CHANNELS; ch++) {
            result.muted[ch] = muted[ch];
            for (int band = 0; band < bands; band++) {
                int level = levelsMb[band] + overlays[ch][band];
                result.levels[ch][band] = bands == 31 ? Math.max(-1500, Math.min(1500, level)) : level;
            }
            int previous = 0;
            while (previous < ch && !Arrays.equals(result.levels[previous], result.levels[ch])) previous++;
            requiredHeadroom[ch] = previous == ch ? headroom(result.levels[ch]) : requiredHeadroom[previous];
            shared = Math.min(shared, -requiredHeadroom[ch] - attenuation[ch]);
        }
        result.sharedTrim = shared;
        for (int ch = 0; ch < CHANNELS; ch++) result.trims[ch] =
                bands == 31 ? Math.max(-6000, shared + attenuation[ch]) : shared + attenuation[ch];
        return result;
    }

    String encode() {
        StringBuilder out = new StringBuilder(version());
        for (int ch = 0; ch < CHANNELS; ch++) {
            out.append(',').append(attenuation[ch]).append(',').append(muted[ch] ? 1 : 0);
            for (int mb : overlays[ch]) out.append(',').append(mb);
        }
        return out.toString();
    }

    private String version() { return bands == 31 ? "pro1" : bands == 5 ? "basic1" : "v1"; }

    // Ignore a malformed record as a whole instead of loading a partial channel layout.
    static ChannelMix decode(String text) {
        return decode(text, BANDS);
    }

    static ChannelMix decode(String text, int bands) {
        ChannelMix mix = new ChannelMix(bands);
        if (text == null) return mix;
        String[] values = text.split(",", -1);
        if (values.length != 1 + CHANNELS * (2 + bands) || !values[0].equals(mix.version())) return mix;
        int i = 1;
        try {
            for (int ch = 0; ch < CHANNELS; ch++) {
                mix.setAttenuation(ch, Integer.parseInt(values[i++]));
                mix.setMuted(ch, checked(Integer.parseInt(values[i++]), 0, 1) == 1);
                for (int band = 0; band < bands; band++)
                    mix.setOverlay(ch, band, Integer.parseInt(values[i++]));
            }
        } catch (IllegalArgumentException badRecord) {
            return new ChannelMix(bands);
        }
        return mix;
    }
}
