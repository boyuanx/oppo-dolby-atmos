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
        liveEqScale();
        liveTrace();
        meterLevelCompensation();
        meterSmoothing();
        peakHold();
        check(Studio.meterDelayMs(false, true, false) == 40, "Normal map cadence");
        check(Studio.meterDelayMs(false, false, false) == 120, "Normal folded cadence");
        check(Studio.meterDelayMs(false, true, true) == 100, "Low power map cadence");
        check(Studio.meterDelayMs(false, false, true) == 200, "Low power folded cadence");
        check(Studio.meterDelayMs(true, true, true) == 250, "Keep idle backoff in low power");
        check(Studio.meterDelayMs(true, false, false) == 250, "Keep normal idle backoff");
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

    private static void liveTrace() {
        ResponseView.LiveTrace trace = new ResponseView.LiveTrace();
        ResponseView.LiveTrace folded = new ResponseView.LiveTrace();
        short[] sample = new short[20];
        sample[0] = -32;
        check(trace.update(sample, 0), "First frame draws immediately");
        near(trace.db[0], -2, 0, "No ramp from silence");
        folded.update(sample, 0);
        sample[0] = 32;
        trace.update(sample, 40);
        check(trace.db[0] > -1 && trace.db[0] < 1, "Immediate partial response");
        trace.update(sample, 80);
        trace.update(sample, 120);
        folded.update(sample, 120);
        near(trace.db[0], folded.db[0], .0001f, "Consistent at both polling rates");
        trace.update(sample, 160);
        check(trace.db[0] > 1.6f && trace.db[0] < 2, "Over 90% settled without overshoot");
        near(trace.db[1], 0, 0, "No spill into adjacent bands");
        trace.update(sample, 600);
        check(!trace.update(sample, 640), "Stable input stops redrawing");
        check(trace.update(null, 680) && !trace.available, "Clear stale data");
        sample[0] = -16;
        trace.update(sample, 720);
        near(trace.db[0], -1, 0, "No history from previous route");
    }

    private static void liveEqScale() {
        near(ResponseView.zoomRange(3, 6, .5f), 4, .0001f, "Halfway in pixels per dB");
        near(ResponseView.zoomRange(6, 3, 1), 3, 0, "Zoom ends at exact scale");
        near(ResponseView.zoomRange(4, 8, 0), 4, 0, "Retarget from displayed scale");
        near(ResponseView.tickOpacity(1, 12, 72, 16), 0, 0, "Hide crowded odd labels");
        near(ResponseView.tickOpacity(2, 12, 72, 16), 1, 0, "Keep spaced labels");
        near(ResponseView.tickOpacity(4, 12, 60, 16), 0, 0, "Clear endpoint labels");
        near(ResponseView.liveGainDb((short) -34), -2.125f, 0f, "Signed fractional cut");
        near(ResponseView.liveGainDb((short) 9), .5625f, 0f, "Fractional boost");
        near(ResponseView.liveFrequencyPosition(47), 0f, 0f, "First measured band at left edge");
        near(ResponseView.liveFrequencyPosition(19688), 1f, 0f, "Last measured band at right edge");
        near(ResponseView.liveFrequencyPosition(2000) - ResponseView.liveFrequencyPosition(200),
                ResponseView.liveFrequencyPosition(10000) - ResponseView.liveFrequencyPosition(1000),
                .0001f, "Equal spacing per decade");
        ResponseView.LiveScale scale = new ResponseView.LiveScale();
        short[] quiet = {0, 9, -34};
        check(scale.update(quiet, 0) == 3, "Zoom into small changes");
        check(scale.update(new short[]{-48}, 40) == 4, "Leave space for a cut");
        check(scale.update(new short[]{45}, 2100) == 4, "Avoid switching near the boundary");
        check(scale.update(new short[]{576}, 2200) == 40, "Show a +36 dB boost immediately");
        check(scale.update(quiet, 4199) == 40, "Hold the peak scale");
        check(scale.update(quiet, 4200) == 3, "Recover on repeated identical samples");
        check(scale.update(new short[]{-192}, 4300) == 15, "Show a −12 dB cut");
        check(scale.update(null, 4400) == 3, "Clear scale on stale data");
        check(scale.update(quiet, 4500) == 3, "New session starts fresh");
    }

    private static boolean frame(SpeakerMap.PeakMeter meter, long now, int elapsedMs) {
        return meter.step(now, elapsedMs / 1000f, Studio.liveRetention(elapsedMs));
    }

    private static void meterSmoothing() {
        SpeakerMap.PeakMeter normal = new SpeakerMap.PeakMeter();
        SpeakerMap.PeakMeter slow = new SpeakerMap.PeakMeter();
        ResponseView.LiveTrace trace = new ResponseView.LiveTrace();
        short[] gains = new short[20];
        trace.update(gains, 0);
        gains[0] = 16;
        trace.update(gains, 80);
        for (int i = 1; i <= 5; i++) {
            normal.sample(1f);
            frame(normal, i * 16, 16);
        }
        slow.sample(1f);
        frame(slow, 80, 80);
        near(normal.bar, slow.bar, .0001f, "Same response at low power cadence");
        near(normal.bar, trace.db[0], .0001f, "Peak bar follows Live EQ timing");
        near(SpeakerMap.smoothLevel(1f, 0f, Studio.liveRetention(80)), 1f - trace.db[0],
                .0001f, "RMS falls with the same time constant");
        near(SpeakerMap.smoothLevel(.01f, 0f, Studio.liveRetention(100)), 0f, 0f,
                "RMS settles to silence");
    }

    private static void peakHold() {
        SpeakerMap.PeakMeter meter = new SpeakerMap.PeakMeter();
        meter.sample(0.9f);
        meter.sample(0.2f);
        check(frame(meter, 100, 16), "Transient starts animation");
        near(meter.bar, .1964f, .001f, "Bar eases toward the peak");
        near(meter.marker, .9f, 0f, "Marker catches the full transient immediately");
        frame(meter, 200, 100);
        check(meter.bar < meter.marker, "Bar stays below held marker");
        meter.sample(0.8f);
        float previous = meter.bar;
        frame(meter, 240, 40);
        check(meter.bar > previous && meter.bar < .8f, "Lower peak lifts the bar smoothly");
        for (int now = 340; now <= 540; now += 100) frame(meter, now, 100);
        check(meter.bar < previous, "Bar releases during hold");
        near(meter.marker, 0.9f, 0f, "Lower peak leaves the hold unchanged");
        frame(meter, 570, 30);
        check(meter.marker < 0.9f && meter.marker >= meter.bar, "Marker releases after hold");
        for (int i = 1; i <= 15; i++) frame(meter, 570 + i * 100, 100);
        check(!frame(meter, 2100, 30), "Silence stops animation");
        meter.sample(1f);
        frame(meter, 2116, 16);
        meter.sample(1f);
        meter.clear();
        check(!frame(meter, 2200, 84), "Clearing discards pending peaks and smoothed history");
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
