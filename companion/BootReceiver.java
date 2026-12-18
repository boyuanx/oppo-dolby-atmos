package local.audio.atmos;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Resume playback following after unlock, without restoring any old session ID. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        if (!Intent.ACTION_BOOT_COMPLETED.equals(intent.getAction())) return;
        OutputSettings.refresh(context);
        if (!Monitor.anyEnabled(context)) return;
        try {
            context.startForegroundService(new Intent(context, Monitor.class));
            Log.i("AtmosBoot", "Requested playback monitor after boot");
        } catch (IllegalStateException | SecurityException denied) {
            Log.w("AtmosBoot", "Unable to start playback monitor after boot", denied);
        }
    }
}
