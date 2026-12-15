package local.audio.panelcaller;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Intent;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.audiofx.AudioEffect;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

public final class PanelCaller extends Activity {
    private static final String TAG = "PanelCaller";
    private static final int PANEL = 1;
    private final Handler timer = new Handler(Looper.getMainLooper());
    private Playback playback;
    private boolean rotate;

    private static final class Playback {
        AudioTrack track;
        long started;
        boolean replaced;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        rotate = getIntent().getBooleanExtra("rotate", false);
        playback = (Playback) getLastNonConfigurationInstance();
        if (state != null) {
            if (playback == null) finish();
            else if (rotate) scheduleRotation();
            return;
        }

        playback = new Playback();
        if (!startTrack()) return;
        if (rotate) {
            playback.started = SystemClock.uptimeMillis();
            scheduleRotation();
        }
        Intent panel = new Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL)
                .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName())
                .putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC);
        if (!rotate) panel.putExtra(AudioEffect.EXTRA_AUDIO_SESSION, playback.track.getAudioSessionId());
        try {
            startActivityForResult(panel, PANEL);
        } catch (ActivityNotFoundException e) {
            Log.e(TAG, "No audio effect panel installed");
            finish();
        }
    }

    private void scheduleRotation() {
        if (!playback.replaced) {
            timer.postAtTime(() -> {
                AudioTrack previous = playback.track;
                playback.replaced = true;
                startTrack();
                // Leave session discovery to the panel without a CLOSE broadcast.
                previous.release();
            }, playback.started + 15_000);
        }
        timer.postAtTime(this::finish, playback.started + 50_000);
    }

    private boolean startTrack() {
        // Loop 100 ms of silence.
        int frames = 4800;
        short[] silence = new short[frames * 2];
        AudioTrack track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(48000)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(silence.length * 2).build();
        if (track.write(silence, 0, silence.length) != silence.length
                || track.setLoopPoints(0, frames, -1) != AudioTrack.SUCCESS
                || track.getAudioSessionId() <= 0) {
            Log.e(TAG, "Could not prepare silent audio session");
            track.release();
            playback.track = null;
            finish();
            return false;
        }
        track.play();
        playback.track = track;
        Log.i(TAG, (rotate ? "Session " : "Opening panel for session ") + track.getAudioSessionId());
        return true;
    }

    @Override
    public Object onRetainNonConfigurationInstance() {
        return playback;
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PANEL && !rotate) {
            Log.i(TAG, "Panel returned " + result);
            finish();
        }
    }

    @Override
    protected void onDestroy() {
        timer.removeCallbacksAndMessages(null);
        AudioTrack track = playback == null ? null : playback.track;
        if (track != null && !isChangingConfigurations()) {
            sendBroadcast(new Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION)
                    .setPackage("local.audio.atmos")
                    .putExtra(AudioEffect.EXTRA_AUDIO_SESSION, track.getAudioSessionId())
                    .putExtra(AudioEffect.EXTRA_PACKAGE_NAME, getPackageName()));
            track.release();
        }
        super.onDestroy();
    }
}
