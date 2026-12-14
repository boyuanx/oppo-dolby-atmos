package local.audio.atmoscheck;

import android.app.Activity;
import android.media.*;
import android.os.*;
import android.widget.*;

public class Check extends Activity {
    private TextView report;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView page = new ScrollView(this);
        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(24 * getResources().getDisplayMetrics().density);
        content.setPadding(pad, pad * 2, pad, pad * 2);
        report = new TextView(this);
        report.setTextSize(18);
        report.setTextIsSelectable(true);
        content.addView(report);
        Button refresh = new Button(this);
        refresh.setText("Check current output again");
        refresh.setOnClickListener(v -> check());
        content.addView(refresh);
        page.addView(content);
        setContentView(page);
    }

    @Override public void onResume() {
        super.onResume();
        check();
    }

    private void check() {
        try {
            String decoder = new MediaCodecList(MediaCodecList.ALL_CODECS)
                .findDecoderForFormat(MediaFormat.createAudioFormat("audio/eac3-joc", 48000, 2));
            AudioFormat format = new AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_E_AC3_JOC)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setSampleRate(48000).build();
            AudioAttributes attrs = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build();
            boolean direct = AudioTrack.isDirectPlaybackSupported(format, attrs);
            report.setText("E-AC-3 JOC  ·  48 kHz  ·  2 ch\n" + Build.MODEL + " / " + Build.DISPLAY
                + "\n\nDecoder\n" + (decoder == null ? "None found" : decoder)
                + "\n\nDirect playback\n" + (direct ? "Supported" : "Unavailable")
                + "\n\nApple Music 7.0.0 audio capability check\n"
                + (decoder != null || direct ? "Pass" : "Fail")
                + "\n\nThis checks Android’s reported capabilities. It cannot verify Apple Music settings, stream selection or Atmos rendering.\n\n");
        } catch (RuntimeException e) {
            report.setText("Check inconclusive\n" + e);
        }
    }
}
