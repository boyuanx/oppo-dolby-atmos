package local.audio.routeprobe;

import android.app.Activity;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.Spatializer;
import android.os.Bundle;
import android.util.Log;

public final class Probe extends Activity {
    private static final String TAG = "SpatialRouteProbe";

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        try {
            Spatializer spatial = getSystemService(AudioManager.class).getSpatializer();
            report(spatial);
            for (int content : new int[] {AudioAttributes.CONTENT_TYPE_MUSIC,
                    AudioAttributes.CONTENT_TYPE_MOVIE}) {
                AudioAttributes attrs = new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA).setContentType(content).build();
                for (int encoding : new int[] {AudioFormat.ENCODING_PCM_16BIT,
                        AudioFormat.ENCODING_PCM_FLOAT}) {
                    StringBuilder result = new StringBuilder(content == AudioAttributes.CONTENT_TYPE_MUSIC
                            ? "music" : "movie");
                    result.append(encoding == AudioFormat.ENCODING_PCM_FLOAT ? " float" : " pcm16");
                    for (int mask : new int[] {AudioFormat.CHANNEL_OUT_STEREO,
                            AudioFormat.CHANNEL_OUT_5POINT1, AudioFormat.CHANNEL_OUT_7POINT1_SURROUND,
                            AudioFormat.CHANNEL_OUT_7POINT1POINT4}) {
                        AudioFormat format = new AudioFormat.Builder().setSampleRate(48000)
                                .setEncoding(encoding).setChannelMask(mask).build();
                        result.append(" ").append(Integer.toHexString(mask)).append("=")
                                .append(spatial.canBeSpatialized(attrs, format));
                    }
                    Log.i(TAG, result.toString());
                }
            }
            report(spatial);
            Log.i(TAG, "done");
        } finally {
            finish();
        }
    }

    private static void report(Spatializer spatial) {
        Log.i(TAG, "level=" + spatial.getImmersiveAudioLevel() + " available=" + spatial.isAvailable()
                + " enabled=" + spatial.isEnabled() + " tracker=" + spatial.isHeadTrackerAvailable()
                + " masks=" + spatial.getSpatializedChannelMasks());
    }
}
