package local.audio.atmos;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.media.audiofx.AudioEffect;

public final class CloseSession extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION.equals(intent.getAction())) {
            Panel.sessionEnded(intent.getIntExtra(AudioEffect.EXTRA_AUDIO_SESSION, -1));
        }
    }
}
