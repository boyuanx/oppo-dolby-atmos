package local.audio.atmos;

import android.view.accessibility.AccessibilityNodeInfo;

/** Accessibility steps matching the slider's resolution. Platform scroll actions move 1/20 of the range. */
final class GainActions {
    static final int STEP_MB = 10;
    // Custom ids need a nonzero top byte. The APK's own resources use package 0x7f.
    static final int INCREASE = 0x7e000001, DECREASE = 0x7e000002;

    static void add(AccessibilityNodeInfo info, int mb, int min, int max) {
        if (mb < max) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                INCREASE, "Increase by 0.1 dB"));
        if (mb > min) info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                DECREASE, "Decrease by 0.1 dB"));
    }

    static boolean handles(int action) { return action == INCREASE || action == DECREASE; }

    static int step(int action, int mb, int min, int max) {
        int next = mb + (action == INCREASE ? STEP_MB : -STEP_MB);
        return Math.max(min, Math.min(max, next));
    }

    private GainActions() { }
}
