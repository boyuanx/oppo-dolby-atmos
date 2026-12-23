package local.audio.atmos;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

/** Resume playback following after unlock or an app update, without restoring any old session ID. */
public final class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context context, Intent intent) {
        // Both broadcasts may start a foreground service from the background.
        String action = intent.getAction();
        if (!Intent.ACTION_BOOT_COMPLETED.equals(action) && !Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) return;
        OutputSettings.refresh(context);
        if (!Monitor.anyEnabled(context)) return;
        try {
            context.startForegroundService(new Intent(context, Monitor.class));
            Log.i("AtmosBoot", "Requested playback monitor after " + action);
        } catch (IllegalStateException | SecurityException denied) {
            Log.w("AtmosBoot", "Unable to start playback monitor after " + action, denied);
        }
    }
}
