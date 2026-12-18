package local.audio.atmos;

import android.media.*;
import android.os.Looper;
import java.io.*;
import java.util.ArrayDeque;

// Idle A2DP lab only. Synthesizes a low-level periodic signal and reads only
// the spatializer output thread's aggregate power history. No audio capture.
public final class OutputLevelTest {
    private static void sample(AudioTrack track, String phase) throws Exception {
        Thread.sleep(1250);
        if (track.getRoutedDevice() == null ||
                track.getRoutedDevice().getType() != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP)
            throw new IOException("Lost A2DP");
        System.out.println("phase=" + phase + " frames=" + track.getPlaybackHeadPosition()
                + " underruns=" + track.getUnderrunCount() + " ms=" + System.currentTimeMillis());
        Process dump = new ProcessBuilder("dumpsys", "-t", "2", "media.audio_flinger").start();
        boolean spatial = false, history = false;
        ArrayDeque<String> rows = new ArrayDeque<>();
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(dump.getInputStream()))) {
            for (String line; (line = lines.readLine()) != null;) {
                if (line.startsWith("Output thread ")) {
                    spatial = line.endsWith("(SPATIALIZER):");
                    history = false;
                }
                if (!spatial) continue;
                line = line.trim();
                if (line.startsWith("Local log:")) spatial = false;
                if (line.startsWith("Signal power history")) history = line.contains("50.0 ms");
                else if (history && line.matches("[0-9]{2}-[0-9]{2} .*")) {
                    if (line.contains("[")) rows.clear();
                    rows.addLast(line);
                    if (rows.size() > 4) rows.removeFirst();
                }
                else if (line.startsWith("activeTracks:") || line.startsWith("Output devices:") ||
                        line.startsWith("- name:")) System.out.println(line);
            }
        } finally { dump.destroy(); }
        rows.forEach(System.out::println);
    }

    public static void main(String[] args) {
        try {
            Looper.prepareMainLooper();
            Class<?> mm = Class.forName("android.media.MediaServiceManager");
            Class.forName("android.media.MediaFrameworkPlatformInitializer")
                    .getMethod("setMediaServiceManager", mm).invoke(null, mm.getConstructor().newInstance());
            Class.forName("android.app.ActivityThread").getMethod("systemMain").invoke(null);
            SpatialProfile spatial = new SpatialProfile();
            try {
                if (args.length == 1 && (args[0].equals("change") || args[0].equals("hold"))) {
                    run(spatial, true, true, 440);
                    if (args[0].equals("change")) spatial.releaseRenderer();
                    run(spatial, true, true, 660);
                } else run(spatial, args.length != 0, false, 440);
            } finally { spatial.releaseRenderer(); }
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    static void run(SpatialProfile spatial, boolean stable, boolean change, int hz) throws Exception {
        if (!spatial.hasRenderer() || !SpatialProfile.available()) throw new IOException("Unknown renderer");
        float[] samples = new float[48000 * 12];
        for (int i = 0; i < 48000; i++) {
            double t = 2 * Math.PI * i / 48000;
            float center = (float)(.014 * Math.sin(hz*t) + .01 * Math.sin(120*t));
            samples[12*i] = center + (float)(.008 * Math.sin(1600*t));
            samples[12*i+1] = center + (float)(.008 * Math.sin(2300*t));
        }
        AudioTrack track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length * 4).build();
        try {
            if (track.write(samples, 0, samples.length, AudioTrack.WRITE_BLOCKING) != samples.length ||
                    track.setLoopPoints(0, 48000, -1) != AudioTrack.SUCCESS) throw new IOException("static track");
            track.play();
            if (change) {
                // New audio session. Reproduce the measured control delay on a
                // constant-energy reference without changing a music queue.
                Thread.sleep(200);
                if (spatial.apply(2, false, 2) != 2) throw new IOException("direct");
                sample(track, "session-" + hz);
                return;
            }
            if (stable && spatial.apply(2, false, 2) != 2) throw new IOException("direct");
            sample(track, "off");
            try (DedicatedEffect eq = new DedicatedEffect(track.getAudioSessionId(), 2, true)) {
                if (eq.effectChannels() != 12) throw new IOException("Not on spatializer");
                eq.apply(new int[12][10], new int[12], new boolean[12], 0, 0);
                sample(track, "flat-insert");
                if (spatial.apply(2, false, 2) != 2) throw new IOException("direct");
                sample(track, "studio");
                System.out.println("blocks=" + eq.blocks());
                if (stable) eq.fadeOut();
                else spatial.releaseRenderer();
                sample(track, stable ? "flat-after-fade" : "dolby-again");
            }
            sample(track, "off-again");
            if (stable) {
                track.pause();
                Thread.sleep(80);
                spatial.releaseRenderer();
                Thread.sleep(700);
                track.play();
                Thread.sleep(180);
                if (spatial.apply(2, false, 2) != 2) throw new IOException("resume");
                sample(track, "resume");
            }
        } finally {
            track.stop();
            track.release();
        }
    }
}
