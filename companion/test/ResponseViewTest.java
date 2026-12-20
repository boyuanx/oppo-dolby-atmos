package local.audio.atmos;

import java.util.Arrays;

public final class ResponseViewTest {
    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    private static void near(float actual, float expected, float tolerance, String message) {
        if (Math.abs(actual - expected) > tolerance) {
            throw new AssertionError(message + ": expected " + expected + ", got " + actual);
        }
    }

    public static void main(String[] args) {
        identity();
        logFrequencyInterpolationAndClamp();
        baseSubtractionAndProClamp();
        invalidInputs();
        meterLevelCompensation();
        System.out.println("Response view tests passed");
    }

    private static void identity() {
        int[] hz = {60, 230, 910, 3600, 14000};
        float[] total = {-300f, 150f, 0f, 420f, -120f};
        float[] resampled = ResponseView.resample(hz, total, hz, null, false);
        check(resampled != null && resampled.length == hz.length, "Identity length mismatch");
        for (int i = 0; i < hz.length; i++) {
            near(resampled[i], total[i], 0.01f, "Identity value at " + hz[i] + " Hz");
        }
    }

    private static void logFrequencyInterpolationAndClamp() {
        int[] hz5 = {60, 230, 910, 3600, 14000};
        float[] total5 = {200f, 600f, 0f, -400f, 100f};
        int[] hz10 = {31, 62, 125, 250, 500, 1000, 2000, 4000, 8000, 16000};
        float[] r = ResponseView.resample(hz5, total5, hz10, null, false);
        check(r != null && r.length == 10, "5->10 length mismatch: " + Arrays.toString(r));
        near(r[0], 200f, 0.01f, "Clamped below lowest frequency");
        near(r[9], 100f, 0.01f, "Clamped above highest frequency");

        // Exact log-frequency midpoint between 60 Hz and 230 Hz
        double expectedT = (Math.log(125) - Math.log(60)) / (Math.log(230) - Math.log(60));
        float expected125 = (float) (200f + (600f - 200f) * expectedT);
        near(r[2], expected125, 0.01f, "Log-Hz interpolation at 125 Hz");

        // 10 -> 31 check
        int[] hz31 = {20, 31, 63, 125, 250, 500, 1000, 2000, 4000, 8000, 16000, 20000};
        float[] r31 = ResponseView.resample(hz10, r, hz31, null, true);
        check(r31 != null && r31.length == hz31.length, "10->31 length mismatch");
        near(r31[0], r[0], 0.01f, "31-band low clamp");
        near(r31[11], r[9], 0.01f, "31-band high clamp");
    }

    private static void baseSubtractionAndProClamp() {
        int[] oldHz = {100, 1000};
        float[] oldTotal = {1200f, -1200f};
        int[] newHz = {100, 1000};
        int[] base = {500, -500};

        float[] standard = ResponseView.resample(oldHz, oldTotal, newHz, base, false);
        near(standard[0], 700f, 0.01f, "Subtract positive base");
        near(standard[1], -700f, 0.01f, "Subtract negative base");

        // Pro mode clamps overlay so base + overlay stays inside [-1500, 1500]
        float[] extremeOld = {1500f, -1500f};
        int[] highBase = {800, -800};
        float[] proClamped = ResponseView.resample(oldHz, extremeOld, newHz, highBase, true);
        near(proClamped[0], 700f, 0.01f, "Pro positive clamp with positive base");
        near(proClamped[1], -700f, 0.01f, "Pro negative clamp with negative base");

        // Extreme total relative to opposite base clamps overlay itself to [-1500, 1500]
        int[] oppBase = {-800, 800};
        float[] proOverlayClamp = ResponseView.resample(oldHz, extremeOld, newHz, oppBase, true);
        near(proOverlayClamp[0], 1500f, 0.01f, "Pro positive overlay clamp");
        near(proOverlayClamp[1], -1500f, 0.01f, "Pro negative overlay clamp");
    }

    private static void invalidInputs() {
        int[] hz = {60, 230};
        float[] total = {0f, 0f};
        check(ResponseView.resample(null, total, hz, null, false) == null, "null oldHz");
        check(ResponseView.resample(hz, null, hz, null, false) == null, "null oldTotal");
        check(ResponseView.resample(hz, total, null, null, false) == null, "null newHz");
        check(ResponseView.resample(new int[0], new float[0], hz, null, false) == null, "empty oldHz");
        check(ResponseView.resample(hz, new float[]{0f}, hz, null, false) == null, "mismatched lengths");
    }

    private static void meterLevelCompensation() {
        // Silence and muted volume always map to 0
        near(SpeakerMap.meterLevel(0, 0f), 0f, 0.001f, "silence at 0 dB");
        near(SpeakerMap.meterLevel(200, Float.NEGATIVE_INFINITY), 0f, 0.001f, "muted stream");

        // Full volume (0 dB): -108..0 wire maps -54..0 display
        near(SpeakerMap.meterLevel(255, 0f), 1f, 0.001f, "0 dBFS at 0 dB vol");
        near(SpeakerMap.meterLevel(127, 0f), 0f, 0.01f, "-54 dBFS floor at 0 dB vol");
        // -27 dBFS = 191.25 raw -> 0.5 display
        near(SpeakerMap.meterLevel(191, 0f), 0.5f, 0.01f, "-27 dBFS at 0 dB vol");

        // Volume invariance: same -27 dBFS pre-volume signal at -14 dB and -45 dB volume
        int rawAtM14 = Math.round(((-27f - 14f) - SpeakerMap.METER_WIRE_FLOOR_DB) / 108f * 255f);
        int rawAtM45 = Math.round(((-27f - 45f) - SpeakerMap.METER_WIRE_FLOOR_DB) / 108f * 255f);
        near(SpeakerMap.meterLevel(rawAtM14, -14f), 0.5f, 0.01f, "-27 dBFS at -14 dB vol");
        near(SpeakerMap.meterLevel(rawAtM45, -45f), 0.5f, 0.01f, "-27 dBFS at -45 dB vol");

        // Clamping at display bounds
        near(SpeakerMap.meterLevel(255, -20f), 1f, 0.001f, "upper clamp");
        near(SpeakerMap.meterLevel(1, 0f), 0f, 0.001f, "lower clamp");
    }
}
