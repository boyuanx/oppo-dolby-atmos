package local.audio.roomlab;

import android.app.Activity;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.media.AudioTimestamp;
import java.util.concurrent.locks.LockSupport;
import android.media.Spatializer;
import android.os.Build;
import android.os.Bundle;
import android.util.Log;

/** Emulator-only public API check. No media files, microphone, or device volume changes. */
public final class Playback extends Activity {
    private Thread feeder;

    @Override protected void onCreate(Bundle saved) {
        super.onCreate(saved);
        if (!Build.HARDWARE.startsWith("ranchu")) { finish(); return; }
        Spatializer spatial = getSystemService(AudioManager.class).getSpatializer();
        AudioAttributes attrs = new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO).build();
        AudioFormat format = new AudioFormat.Builder().setSampleRate(48000)
                .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4).build();
        Log.i("RoomLab", "enabled=" + spatial.isEnabled() + " available=" + spatial.isAvailable()
                + " canSpatialize=" + spatial.canBeSpatialized(attrs, format));
        Intent options = new Intent(getIntent());
        boolean boundary = options.getBooleanExtra("boundary", false);
        int lead = Math.max(0, Math.min(400, options.getIntExtra("leadMs", 0)));
        int hold = Math.max(0, Math.min(1000, options.getIntExtra("holdMs", 0)));
        int gap = Math.max(0, Math.min(3000, options.getIntExtra("gapMs", 0)));
        boolean retain = options.getBooleanExtra("retain", false);
        feeder = new Thread(() -> {
            AudioTrack previous = null;
            try {
                for (int index = 0; index < (boundary ? 2 : 1); ++index) {
                    if (index > 0) LockSupport.parkNanos(gap*1000000L);
                    if (Thread.currentThread().isInterrupted()) return;
                    AudioTrack track = new AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(format)
                            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(16384*12*4).build();
                    try {
                        Log.i("RoomLab", "track=" + index + " boundary=" + boundary + " leadMs=" + lead);
                        if (!feed(track, options, boundary, index, lead)) return;
                        if (boundary && retain && index == 0) {
                            previous = track;
                            continue;
                        }
                        if (boundary && hold > 0) {
                            LockSupport.parkNanos(hold*1000000L);
                            Log.i("RoomLab", "heldMs=" + hold + " xruns=" + track.getUnderrunCount());
                        }
                    } finally {
                        if (track != previous) track.release();
                    }
                }
            } finally {
                if (previous != null) previous.release();
                runOnUiThread(this::finish);
            }
        }, "RoomLabFeed");
        feeder.start();
    }

    private static boolean feed(AudioTrack track, Intent options, boolean boundary, int index, int lead) {
        int impulse = options.getBooleanExtra("impulse", false)
                ? 48000 + Math.floorMod(options.getIntExtra("offset", 0), 4096) : -1;
        int markerMs = Math.max(500, Math.min(11000, options.getIntExtra("markerMs", 3000)));
        float amplitude = .001f / Math.max(1, Math.min(100, options.getIntExtra("divisor", 1)));
        int isolated = options.getBooleanExtra("isolated", false) ? markerMs*48 : -1;
        boolean reconnect = options.getBooleanExtra("reconnect", false);
        boolean finalOnly = options.getBooleanExtra("finalOnly", false);
        boolean drain = options.getBooleanExtra("waitForHead", false);
        float[] pcm = new float[480*12];
        AudioTimestamp stamp = new AudioTimestamp();
        track.play();
        long start = System.nanoTime();
        int blocks = boundary ? 500 + index*100 : 1500;
        if (options.getBooleanExtra("shortTrack", false)) blocks = 500;
        if (isolated >= 0) blocks = isolated/480+200;
        for (int block = 0; block < blocks; block++) {
            long remaining;
            while ((remaining = start + block*10000000L - System.nanoTime()) > 0) {
                if (Thread.currentThread().isInterrupted()) return false;
                LockSupport.parkNanos(remaining);
            }
            if (isolated >= 0) {
                java.util.Arrays.fill(pcm, 0.f);
                if (block == isolated/480) pcm[(isolated%480)*12] = amplitude;
            } else if (reconnect && block >= 600) {
                // Reconnect during silence. A single marker identifies the new route.
                java.util.Arrays.fill(pcm, 0.f);
                if (block == 1100) pcm[0] = amplitude;
            } else if (boundary && (block < 100 || block >= 400)) {
                // Place a marker near the end. The second track adds one second of silence.
                java.util.Arrays.fill(pcm, 0.f);
                int marker = 240000 - 1 - lead*48;
                if (block == marker/480) pcm[(marker%480)*12] = .001f;
            } else if (!boundary && impulse >= 0 && block < 200) {
                // Isolated front-left impulse at a selectable block offset.
                java.util.Arrays.fill(pcm, 0.f);
                if (block == impulse/480) pcm[(impulse%480)*12] = .001f;
            } else {
                for (int i = 0; i < pcm.length; i++)
                    pcm[i] = .0001f * (float)Math.sin(2*Math.PI*(block*480+i/12)*(220+20*(i%12))/48000);
            }
            int offset = 0;
            while (offset < pcm.length) {
                if (Thread.currentThread().isInterrupted()) return false;
                int n = track.write(pcm, offset, pcm.length-offset, AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0 || System.nanoTime() - start - block*10000000L > 1000000000L) {
                    Log.e("RoomLab", "stalled block=" + block + " write=" + n);
                    return false;
                }
                offset += n;
                if (n == 0) LockSupport.parkNanos(1000000);
            }
            if (block+1 != blocks && (finalOnly || block%100 != 99)) continue;
            AudioDeviceInfo device = track.getRoutedDevice();
            Log.i("RoomLab", "ms=" + (System.nanoTime()-start)/1000000 + " written=" + (block+1)*480
                    + " head=" + track.getPlaybackHeadPosition() + " stamp="
                    + (track.getTimestamp(stamp) ? stamp.framePosition : -1)
                    + " route=" + (device == null ? -1 : device.getType())
                    + " xruns=" + track.getUnderrunCount());
        }
        if (boundary && drain) {
            long deadline = System.nanoTime() + 1000000000L;
            while (track.getPlaybackHeadPosition() < blocks*480 && System.nanoTime() < deadline) {
                if (Thread.currentThread().isInterrupted()) return false;
                LockSupport.parkNanos(1000000);
            }
            Log.i("RoomLab", "drain head=" + track.getPlaybackHeadPosition()
                    + " expected=" + blocks*480 + " xruns=" + track.getUnderrunCount());
        }
        track.stop();
        return true;
    }

    @Override protected void onStop() {
        if (feeder != null) feeder.interrupt();
        super.onStop();
    }
}
