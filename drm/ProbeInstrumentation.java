package local.audio.atmosdrm;

import android.app.Activity;
import android.app.Instrumentation;
import android.os.Bundle;

// Targets only this APK. Return results directly to the invoking test runner.
public final class ProbeInstrumentation extends Instrumentation {
    @Override public void onCreate(Bundle args) {
        super.onCreate(args);
        start();
    }

    @Override public void onStart() {
        Bundle output = new Bundle();
        StringBuilder data = new StringBuilder("\n");
        boolean ok = new DrmCapabilities(row -> data.append(row).append('\n')).run();
        output.putString(REPORT_KEY_STREAMRESULT, data.toString());
        finish(ok ? Activity.RESULT_OK : Activity.RESULT_CANCELED, output);
    }
}
