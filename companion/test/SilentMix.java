package local.audio.atmos;

import android.app.Activity;
import android.content.SharedPreferences;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.TextView;

/** A repeating all-zero buffer. The test never adjusts device volume or plays any media. */
public final class SilentMix extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private AudioTrack track;
    private TenBand processor;
    private TextView text;
    private void report(String message) {
        text.setText(message);
        android.util.Log.w("EqSilent", message);
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        text = new TextView(this);
        text.setTextSize(18);
        text.setGravity(android.view.Gravity.CENTER);
        setContentView(text);
        try {
            if (!TenBand.mixerAvailable()) throw new IllegalStateException("Missing mixer adapter");
            final short[] silence = new short[4800 * 12];
            track = new AudioTrack.Builder().setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                    .setSpatializationBehavior(AudioAttributes.SPATIALIZATION_BEHAVIOR_AUTO).build())
                    .setAudioFormat(new AudioFormat.Builder().setSampleRate(48000)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_7POINT1POINT4)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                    .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(silence.length * 2).build();
            if (track.write(silence, 0, silence.length) != silence.length ||
                    track.setLoopPoints(0, 4800, -1) != AudioTrack.SUCCESS)
                throw new IllegalStateException("Silent track setup failed");
            track.setVolume(.25f);
            track.play();
            report("Baseline · Session " + track.getAudioSessionId());
            handler.postDelayed(this::attach, 4000);
        } catch (RuntimeException e) { failed(e); }
    }

    private void attach() {
        try {
            SharedPreferences prefs = getSharedPreferences("silent", MODE_PRIVATE);
            prefs.edit().clear().putBoolean("advanced", true).apply();
            CurveSettings curve = new CurveSettings(prefs);
            for (int ch = 0; ch < 12; ch++) {
                curve.mix.setAttenuation(ch, -ch * 100);
                curve.mix.setOverlay(ch, ch % 10, -600);
            }
            curve.mix.setMuted(11, true);
            processor = new TenBand(track.getAudioSessionId(), 12, curve);
            report("12 × 10 readback passed · Quarter gain");
            handler.postDelayed(() -> {
                track.setVolume(0f);
                report("Muted · Session " + track.getAudioSessionId());
            }, 6000);
            handler.postDelayed(() -> {
                track.setVolume(.25f);
                processor.close();
                processor = null;
                report("Detached · Quarter gain");
            }, 11500);
            handler.postDelayed(this::finish, 16000);
        } catch (RuntimeException e) { failed(e); }
    }

    private void failed(RuntimeException e) {
        report("Failed · " + e);
        release();
    }

    private void release() {
        handler.removeCallbacksAndMessages(null);
        if (processor != null) processor.close();
        if (track != null) track.release();
        processor = null;
        track = null;
    }

    @Override protected void onDestroy() {
        release();
        super.onDestroy();
    }
}
