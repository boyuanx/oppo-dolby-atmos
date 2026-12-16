package local.audio.roomlab;

import android.app.Activity;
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
        AudioTrack track = new AudioTrack.Builder().setAudioAttributes(attrs).setAudioFormat(format)
                .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(16384*12*4).build();
        int impulse = getIntent().getBooleanExtra("impulse", false)
                ? 48000 + Math.floorMod(getIntent().getIntExtra("offset", 0), 4096) : -1;
        feeder = new Thread(() -> {
            try {
                feed(track, impulse);
            } finally {
                track.release();
                runOnUiThread(this::finish);
            }
        }, "RoomLabFeed");
        feeder.start();
    }

    private static void feed(AudioTrack track, int impulse) {
        float[] pcm = new float[480*12];
        AudioTimestamp stamp = new AudioTimestamp();
        track.play();
        long start = System.nanoTime();
        for (int block = 0; block < 1500; block++) {
            long remaining;
            while ((remaining = start + block*10000000L - System.nanoTime()) > 0) {
                if (Thread.currentThread().isInterrupted()) return;
                LockSupport.parkNanos(remaining);
            }
            if (impulse >= 0 && block < 200) {
                // Isolated front-left impulse at a selectable block offset.
                java.util.Arrays.fill(pcm, 0.f);
                if (block == impulse/480) pcm[(impulse%480)*12] = .001f;
            } else {
                for (int i = 0; i < pcm.length; i++)
                    pcm[i] = .0001f * (float)Math.sin(2*Math.PI*(block*480+i/12)*(220+20*(i%12))/48000);
            }
            int offset = 0;
            while (offset < pcm.length) {
                if (Thread.currentThread().isInterrupted()) return;
                int n = track.write(pcm, offset, pcm.length-offset, AudioTrack.WRITE_NON_BLOCKING);
                if (n < 0 || System.nanoTime() - start - block*10000000L > 1000000000L) {
                    Log.e("RoomLab", "stalled block=" + block + " write=" + n);
                    return;
                }
                offset += n;
                if (n == 0) LockSupport.parkNanos(1000000);
            }
            if (block%100 != 99) continue;
            AudioDeviceInfo device = track.getRoutedDevice();
            Log.i("RoomLab", "ms=" + (System.nanoTime()-start)/1000000 + " written=" + (block+1)*480
                    + " head=" + track.getPlaybackHeadPosition() + " stamp="
                    + (track.getTimestamp(stamp) ? stamp.framePosition : -1)
                    + " route=" + (device == null ? -1 : device.getType())
                    + " xruns=" + track.getUnderrunCount());
        }
        track.stop();
    }

    @Override protected void onStop() {
        if (feeder != null) feeder.interrupt();
        super.onStop();
    }
}
