package local.audio.atmosdrm;

import android.app.Activity;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.widget.TextView;

public final class ProbeActivity extends Activity {
    private static final String TAG = "AtmosDrmCapabilityProbe";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setText("Running DRM capability queries…");
        setContentView(status);
        new Thread(() -> {
            boolean complete;
            try {
                complete = new DrmCapabilities(row -> Log.i(TAG, row)).run();
            } catch (RuntimeException e) {
                Log.i(TAG, "{\"kind\":\"app_error\",\"error\":\"" + e.getClass().getSimpleName() + "\"}");
                complete = false;
            }
            String statusText = complete
                    ? "DRM capability queries complete." : "DRM capability queries stopped.";
            Log.i(TAG, complete ? "{\"kind\":\"app_complete\"}" : "{\"kind\":\"app_incomplete\"}");
            runOnUiThread(() -> status.setText(statusText));
        }, "drm-capability-probe").start();
    }
}
