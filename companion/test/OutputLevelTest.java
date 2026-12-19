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
        AudioDeviceInfo device = track.getRoutedDevice();
        int type = device == null ? -1 : device.getType();
        if (type != AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
                && type != AudioDeviceInfo.TYPE_BLE_HEADSET
                && type != AudioDeviceInfo.TYPE_BLE_SPEAKER
                && type != AudioDeviceInfo.TYPE_USB_HEADSET
                && type != AudioDeviceInfo.TYPE_USB_DEVICE
                && type != AudioDeviceInfo.TYPE_WIRED_HEADSET
                && type != AudioDeviceInfo.TYPE_WIRED_HEADPHONES)
            throw new IOException("Lost headphone output: " + type);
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

    private static float[] synthesize(int frames, int hz, boolean surround) {
        float[] samples = new float[frames * 12];
        for (int i = 0; i < frames; i++) {
            double t = 2 * Math.PI * i / 48000;
            float center = (float)(.014 * Math.sin(hz * t) + .01 * Math.sin(120 * t));
            samples[12 * i] = center + (float)(.008 * Math.sin(1600 * t));
            samples[12 * i + 1] = center + (float)(.008 * Math.sin(2300 * t));
            if (surround) {
                samples[12 * i + 2] = (float)(.006 * Math.sin(330 * t));
                samples[12 * i + 4] = (float)(.005 * Math.sin(500 * t));
                samples[12 * i + 6] = (float)(.005 * Math.sin(700 * t));
            }
        }
        return samples;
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
                } else if (args.length == 1 && args[0].equals("atmos")) {
                    runAtmos(spatial);
                } else if (args.length == 1 && args[0].equals("profiles")) {
                    runProfiles(spatial);
                } else {
                    run(spatial, args.length != 0, false, 440);
                }
            } finally { spatial.releaseRenderer(); }
            System.exit(0);
        } catch (Throwable failure) {
            failure.printStackTrace();
            System.exit(1);
        }
    }

    static void runProfiles(SpatialProfile spatial) throws Exception {
        if (!spatial.hasNativeRoute() || !SpatialProfile.available()) throw new IOException("Unknown renderer");
        float[] samples = synthesize(48000, 440, true);
        int[] order = SpatialProfile.IDS;
        // 1. Mid-stream switching on one playing 7.1.4 track.
        AudioTrack track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length * 4).build();
        try {
            if (track.write(samples, 0, samples.length, AudioTrack.WRITE_BLOCKING) != samples.length ||
                    track.setLoopPoints(0, 48000, -1) != AudioTrack.SUCCESS) throw new IOException("static track");
            track.play();
            for (int p : order) {
                if (spatial.apply(p, false, 12) != p) throw new IOException("profile " + p);
                Thread.sleep(1250);
                sample(track, "mid-" + SpatialProfile.label(p));
            }
        } finally {
            track.stop();
            track.release();
        }
        // 2. Fresh-start selection before play().
        for (int p : order) {
            if (spatial.apply(p, false, 12) != p) throw new IOException("fresh profile " + p);
            Thread.sleep(300);
            AudioTrack fresh = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(samples.length * 4).build();
            try {
                if (fresh.write(samples, 0, samples.length, AudioTrack.WRITE_BLOCKING) != samples.length ||
                        fresh.setLoopPoints(0, 48000, -1) != AudioTrack.SUCCESS) throw new IOException("fresh static");
                fresh.play();
                Thread.sleep(1250);
                sample(fresh, "fresh-" + SpatialProfile.label(p));
            } finally {
                fresh.stop();
                fresh.release();
            }
        }
    }

    static void runAtmos(SpatialProfile spatial) throws Exception {
        if (!spatial.hasNativeRoute() || !SpatialProfile.available()) throw new IOException("Unknown renderer");
        int chunkFrames = 67200; // 1.4 s
        float[] surround = synthesize(chunkFrames, 440, true);
        float[] front = synthesize(chunkFrames, 440, false);
        AudioTrack track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(48000 * 3 * 12 * 4).build();
        try {
            spatial.apply(2, false, 0);
            if (track.write(surround, 0, surround.length, AudioTrack.WRITE_BLOCKING) != surround.length)
                throw new IOException("stream write 1");
            track.play();
            sample(track, "atmos-unhinted");
            if (track.write(front, 0, front.length, AudioTrack.WRITE_BLOCKING) != front.length)
                throw new IOException("stream write 2");
            sample(track, "atmos-front-latched");
            if (track.write(front, 0, front.length, AudioTrack.WRITE_BLOCKING) != front.length)
                throw new IOException("stream write 3");
            // Wait for any trailing surround frames queued before chunk 2 to drain.
            Thread.sleep(300);
            if (spatial.apply(2, false, 2) != 2) throw new IOException("stereo switch");
            sample(track, "atmos-to-stereo");
        } finally {
            track.stop();
            track.release();
        }
    }

    static void run(SpatialProfile spatial, boolean stable, boolean change, int hz) throws Exception {
        if (!spatial.hasNativeRoute() || !SpatialProfile.available()) throw new IOException("Unknown renderer");
        float[] samples = synthesize(48000, hz, false);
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
            sample(track, stable ? "off" : "cold-start-stereo");
            if (!stable) {
                if (spatial.apply(2, false, 12) != 2) throw new IOException("dolby");
                sample(track, "dolby-music");
                if (spatial.apply(2, false, 2) != 2) throw new IOException("direct-return");
                sample(track, "direct-stereo");
            }
            try (DedicatedEffect eq = new DedicatedEffect(track.getAudioSessionId(), 2, true)) {
                if (eq.effectChannels() != 12) throw new IOException("Not on spatializer");
                eq.apply(new int[12][10], new int[12], new boolean[12], 0, 0);
                sample(track, "flat-insert");
                System.out.println("blocks=" + eq.blocks());
                if (stable) eq.fadeOut();
                else spatial.releaseRenderer();
                sample(track, stable ? "flat-after-fade" : "after-release");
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
