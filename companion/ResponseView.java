package local.audio.atmos;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.Arrays;
import java.util.Locale;
import java.util.function.IntConsumer;
import static local.audio.atmos.Studio.*;

final class ResponseView extends View {
    interface Edit { void change(int band, int mb, boolean animate); }
    private static final String LIVE_TITLE = "Dolby Live EQ";
    static final String LIVE_WAITING = "No live readings yet";
    static final String LIVE_IDLE = "No active playback";
    private static final int[] LIVE_HZ = {
        47, 141, 234, 328, 469, 656, 844, 1031, 1313, 1688,
        2250, 3000, 3750, 4688, 5813, 7125, 9000, 11250, 13875, 19688
    };
    private static final int[] LIVE_TICKS = {50, 100, 250, 500, 1000, 2000, 5000, 10000};
    private static final String[] LIVE_TICK_LABELS = {"50", "100", "250", "500", "1k", "2k", "5k", "10k"};
    private static final float[] LIVE_POSITIONS = livePositions(LIVE_HZ);
    private static final float[] LIVE_TICK_POSITIONS = livePositions(LIVE_TICKS);
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path curve = new Path(), sharedCurve = new Path();
    private final PathEffect dashes;
    private final String[] labels;
    private final float labelTextSize, widestLabel;
    private float labelSize, labelHeight;
    private final Path liveCurve = new Path();
    private final CurveSettings model;
    private final int[] shared;
    private final int range;
    private final Edit edit;
    private final IntConsumer select;
    private final float d, liveTextSize;
    private final int slop;
    private final float[] display, from;
    private final ValueAnimator curveMotion = ValueAnimator.ofFloat(0f, 1f);
    private final ValueAnimator bandMotion = ValueAnimator.ofFloat(0f, 1f);
    private int selected = -1;
    private float highlightPos = -1f, highlightFrom = -1f;
    private int touch = -1;
    private int lastTap = -1;
    private long lastUp;
    private float startX, startY;
    private boolean onHandle, dragging;
    private boolean liveMode;
    private String liveEmpty = LIVE_WAITING;
    private final LiveTrace liveTrace = new LiveTrace();
    private final LiveScale liveScale = new LiveScale();
    private int liveRange = 3;
    private final ValueAnimator zoom = ValueAnimator.ofFloat(0f, 1f);
    private float zoomFrom, shownRange = 3;
    private final ValueAnimator playbackMotion = ValueAnimator.ofFloat(0f, 1f);
    private final float[] playbackFrom = new float[LIVE_HZ.length];
    private float playbackProgress = 1f, pausedRange = 3f, alphaFrom = 1f;
    private boolean awaitingResume;
    private final Path liveFill = new Path();
    private final Matrix shadeTransform = new Matrix();
    private final LinearGradient shade = new LinearGradient(0, 0, 0, 1,
            new int[]{0x54000000 | (COPPER & 0xffffff), 0x0f000000 | (COPPER & 0xffffff),
                    0x54000000 | (COPPER & 0xffffff)}, null, Shader.TileMode.CLAMP);
    private static final String LIVE_ZERO = "0 dB";
    private static final String[] ABOVE = liveLabels("+"), BELOW = liveLabels("−");

    private static String[] liveLabels(String sign) {
        String[] labels = new String[41];
        for (int i = 1; i < labels.length; i++) labels[i] = sign + i;
        return labels;
    }

    ResponseView(Context context, CurveSettings model, int[] shared, Edit edit, IntConsumer select) {
        super(context);
        this.model = model;
        this.shared = shared;
        display = new float[model.levels.length];
        from = new float[model.levels.length];
        for (int i = 0; i < model.levels.length; i++) display[i] = model.levels[i];
        // Keep the scale stable during a drag, including boosts added to the shared EQ.
        int max = 0;
        if (shared != null) for (int mb : shared) max = Math.max(max, Math.abs(mb));
        range = model.pro ? 1500 : 1500 + max;
        this.edit = edit;
        this.select = select;
        d = getResources().getDisplayMetrics().density;
        liveTextSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TYPE_CAPTION,
                getResources().getDisplayMetrics());
        dashes = shared == null ? null : new DashPathEffect(new float[]{5*d, 4*d}, 0);
        labels = new String[model.hz.length];
        labelTextSize = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, TYPE_OVERLINE,
                getResources().getDisplayMetrics());
        pen.setTextSize(labelTextSize);
        pen.setFakeBoldText(true);
        float widest = 0;
        for (int i = 0; i < labels.length; i++) {
            labels[i] = Panel.frequency(model.hz[i]);
            widest = Math.max(widest, pen.measureText(labels[i]));
        }
        pen.setFakeBoldText(false);
        widestLabel = widest;
        fitLabels();
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
        playbackMotion.addUpdateListener(a -> {
            playbackProgress = a.getAnimatedFraction();
            setAlpha(liveAlpha());
            invalidate();
        });
        zoom.setInterpolator(Studio.ease());
        zoom.addUpdateListener(a -> {
            shownRange = zoomRange(zoomFrom, liveRange, a.getAnimatedFraction());
            invalidate();
        });
        curveMotion.setDuration(280);
        curveMotion.setInterpolator(Studio.ease());
        curveMotion.addUpdateListener(a -> {
            float fraction = a.getAnimatedFraction();
            for (int i = 0; i < display.length; i++)
                display[i] = from[i] + (model.levels[i] - from[i]) * fraction;
            invalidate();
        });
        bandMotion.setDuration(180);
        bandMotion.setInterpolator(Studio.ease());
        bandMotion.addUpdateListener(a -> {
            highlightPos = highlightFrom + (selected - highlightFrom) * a.getAnimatedFraction();
            invalidate();
        });
        setFocusable(true);
        setContentDescription("Equalizer frequency");
    }

    void setSelectedBand(int i) {
        if (i < 0) {
            bandMotion.cancel();
            selected = -1;
            highlightPos = -1f;
        } else if (selected >= 0 && i != selected && isLaidOut() && Studio.motionEnabled(getContext())) {
            bandMotion.cancel();
            highlightFrom = highlightPos < 0 ? selected : highlightPos;
            selected = i;
            bandMotion.start();
        } else {
            bandMotion.cancel();
            selected = i;
            highlightPos = i;
        }
        if (!liveMode) setStateDescription(bandDescription());
        invalidate();
    }

    private String bandDescription() {
        return selected < 0 ? null : String.format(Locale.US, "%s Hz, %+.1f dB",
                labels[selected], model.levels[selected] / 100f);
    }

    boolean isLiveMode() { return liveMode; }
    private boolean resting() { return awaitingResume || LIVE_IDLE.equals(liveEmpty); }

    float liveAlpha() {
        float target = resting() ? .55f : 1f;
        return alphaFrom + (target - alphaFrom) * playbackProgress;
    }

    private float displayedDb(int i) {
        float target = resting() ? 0f : liveTrace.db[i];
        return playbackFrom[i] + (target - playbackFrom[i]) * playbackProgress;
    }

    private boolean canAnimatePlayback() {
        return isShown() && getWindowVisibility() == VISIBLE && Studio.motionEnabled(getContext());
    }

    private void capturePlayback() {
        // A quick play/pause reversal starts at the current frame, even mid-fade.
        playbackMotion.cancel();
        alphaFrom = liveAlpha();
        for (int i = 0; i < playbackFrom.length; i++) playbackFrom[i] = displayedDb(i);
    }

    private void animatePlayback(int duration) {
        playbackProgress = 0f;
        playbackMotion.setDuration(duration);
        playbackMotion.start();
    }

    void setLiveMode(boolean live, String empty) {
        if (liveMode == live && (!live || liveEmpty.equals(empty))) return;
        if (liveMode != live) {
            setContentDescription(live ? LIVE_TITLE : "Equalizer frequency");
            touch = lastTap = -1;
            dragging = false;
        }
        boolean pause = live && LIVE_IDLE.equals(empty);
        boolean resume = live && LIVE_WAITING.equals(empty) && (resting() || !liveTrace.available);
        boolean animate = pause && liveTrace.available && canAnimatePlayback();
        if (animate) capturePlayback();
        else if (!resume && !(pause && awaitingResume)) {
            playbackMotion.cancel();
            playbackProgress = 1f;
        }
        if ((pause || resume) && !resting()) pausedRange = shownRange;
        awaitingResume = resume;
        liveMode = live;
        liveEmpty = empty;
        if (!live || pause) setLiveGains(null);
        if (animate) animatePlayback(420);
        updateLiveDescription();
        invalidate();
    }

    void setLiveGains(short[] gains) {
        short[] next = liveMode && !LIVE_IDLE.equals(liveEmpty)
                && gains != null && gains.length == LIVE_HZ.length ? gains : null;
        // A stale reading follows the same fade as pause. Keep accepting new gains.
        boolean waiting = next == null && liveMode && LIVE_WAITING.equals(liveEmpty);
        boolean fade = waiting && liveTrace.available && canAnimatePlayback();
        if (waiting && liveTrace.available) {
            if (fade) capturePlayback();
            else {
                playbackMotion.cancel();
                playbackProgress = 1f;
            }
            pausedRange = shownRange;
            awaitingResume = true;
            setAlpha(liveAlpha());
        }
        if (next == null) {
            zoom.cancel();
            shownRange = 3;
            if (!liveTrace.available) return;
            if (!resting()) {
                playbackMotion.cancel();
                playbackProgress = 1f;
                if (liveMode) setAlpha(1f);
            }
        }
        // Session changes clear the meter buffer before the first live reading.
        // Keep the faded graph visible until there is a real curve to rise to.
        boolean rise = next != null && awaitingResume && canAnimatePlayback();
        if (rise) capturePlayback();
        else if (next != null && awaitingResume) {
            playbackMotion.cancel();
            playbackProgress = 1f;
            setAlpha(1f);
        }
        if (next != null) awaitingResume = false;
        long now = android.os.SystemClock.uptimeMillis();
        int range = liveScale.update(next, now);
        boolean availabilityChanged = liveTrace.available != (next != null);
        boolean changed = liveTrace.update(next, now);
        if (range == liveRange && !changed) return;
        if (fade) animatePlayback(420);
        if (rise) {
            shownRange = pausedRange;
            animatePlayback(320);
        }
        if (range != liveRange || rise) {
            zoom.cancel();
            liveRange = range;
            if ((!rise && availabilityChanged) || !canAnimatePlayback()) {
                shownRange = range;
            } else if (shownRange != range) {
                zoomFrom = shownRange;
                zoom.setDuration(rise ? 320 : range > shownRange ? 180 : 360);
                zoom.start();
            }
        }
        if (availabilityChanged) updateLiveDescription();
        invalidate();
    }

    private void updateLiveDescription() {
        if (!liveMode) setStateDescription(bandDescription());
        else setStateDescription(liveTrace.available ? "Read-only frequency response" : liveEmpty);
    }

    static float liveGainDb(short gain) { return gain / 16f; }

    static float liveFrequencyPosition(int hz) {
        double first = LIVE_HZ[0];
        return (float) (Math.log(hz / first) / Math.log(LIVE_HZ[LIVE_HZ.length - 1] / first));
    }

    private static float[] livePositions(int[] frequencies) {
        float[] positions = new float[frequencies.length];
        for (int i = 0; i < positions.length; i++) positions[i] = liveFrequencyPosition(frequencies[i]);
        return positions;
    }

    static final class LiveTrace {
        final float[] db = new float[LIVE_HZ.length];
        boolean available;
        private long lastSample;

        boolean update(short[] gains, long now) {
            if (gains == null) {
                boolean changed = available;
                available = false;
                return changed;
            }
            // One time constant for both polling rates. Snap the first sample
            // and settle below a fraction of the renderer's 1/16 dB resolution.
            float retain = available ? (float) Math.exp((lastSample - now) / 65.0) : 0f;
            boolean changed = !available;
            for (int i = 0; i < db.length; i++) {
                float target = liveGainDb(gains[i]);
                float residual = (db[i] - target) * retain;
                float value = Math.abs(residual) < .005f ? target : target + residual;
                if (db[i] != value) changed = true;
                db[i] = value;
            }
            lastSample = now;
            available = true;
            return changed;
        }
    }

    static final class LiveScale {
        private static final int[] STEPS = {3, 4, 6, 8, 10, 12, 15, 20, 25, 30, 35, 40};
        private final long[] holdUntil = new long[STEPS.length];
        private int index;

        int update(short[] gains, long now) {
            if (gains == null) {
                Arrays.fill(holdUntil, 0);
                index = 0;
                return STEPS[0];
            }
            float peak = 0;
            for (short gain : gains) peak = Math.max(peak, Math.abs(liveGainDb(gain)));
            // Expand immediately. Return to a smaller scale only after two seconds
            // with room to spare, so peaks near a boundary don't flip the axis.
            while (index < STEPS.length - 1 && peak > STEPS[index] * .95f) index++;
            for (int i = 0; i < index; i++) {
                if (peak > STEPS[i] * .85f) holdUntil[i] = now + 2000;
            }
            while (index > 0 && now >= holdUntil[index - 1]) index--;
            return STEPS[index];
        }
    }

    void syncToModel() {
        curveMotion.cancel();
        for (int i = 0; i < display.length; i++) display[i] = model.levels[i];
        if (!liveMode) setStateDescription(bandDescription());
        invalidate();
    }

    void animateToModel() {
        curveMotion.cancel();
        if (!liveMode) setStateDescription(bandDescription());
        if (!Studio.motionEnabled(getContext())) {
            syncToModel();
            return;
        }
        boolean differs = false;
        for (int i = 0; i < display.length; i++) {
            if (Math.abs(display[i] - model.levels[i]) >= 0.5f) {
                differs = true;
                break;
            }
        }
        if (!differs) {
            for (int i = 0; i < display.length; i++) display[i] = model.levels[i];
            invalidate();
            return;
        }
        System.arraycopy(display, 0, from, 0, display.length);
        curveMotion.start();
    }

    void animateFrom(float[] startLevels) {
        curveMotion.cancel();
        if (startLevels == null || startLevels.length != display.length) {
            syncToModel();
            return;
        }
        System.arraycopy(startLevels, 0, display, 0, display.length);
        System.arraycopy(startLevels, 0, from, 0, display.length);
        if (!Studio.motionEnabled(getContext())) {
            syncToModel();
            return;
        }
        boolean differs = false;
        for (int i = 0; i < display.length; i++) {
            if (Math.abs(display[i] - model.levels[i]) >= 0.5f) {
                differs = true;
                break;
            }
        }
        if (!differs) {
            for (int i = 0; i < display.length; i++) display[i] = model.levels[i];
            invalidate();
            return;
        }
        invalidate();
        curveMotion.start();
    }

    int[] frequencies() { return model.hz; }

    float[] captureTotal() {
        float[] total = new float[model.hz.length];
        for (int i = 0; i < total.length; i++) {
            float value = base(i) + display[i];
            total[i] = model.pro ? Math.max(-1500f, Math.min(1500f, value)) : value;
        }
        return total;
    }

    static float[] resample(int[] oldHz, float[] oldTotal, int[] newHz, int[] newBase, boolean pro) {
        if (oldHz == null || oldTotal == null || newHz == null
                || oldHz.length == 0 || oldHz.length != oldTotal.length) {
            return null;
        }
        float[] out = new float[newHz.length];
        for (int i = 0; i < newHz.length; i++) {
            float total;
            int f = newHz[i];
            if (f <= oldHz[0]) {
                total = oldTotal[0];
            } else if (f >= oldHz[oldHz.length - 1]) {
                total = oldTotal[oldHz.length - 1];
            } else {
                int k = 0;
                while (k + 1 < oldHz.length && oldHz[k + 1] < f) k++;
                double lo = Math.log(oldHz[k]);
                double hi = Math.log(oldHz[k + 1]);
                float t = hi > lo ? (float) ((Math.log(f) - lo) / (hi - lo)) : 0f;
                total = oldTotal[k] + (oldTotal[k + 1] - oldTotal[k]) * t;
            }
            int base = newBase == null ? 0 : newBase[i];
            float value = total - base;
            value = Math.max(-1500f, Math.min(1500f, value));
            if (pro) value = Math.max(-1500f - base, Math.min(1500f - base, value));
            out[i] = value;
        }
        return out;
    }

    @Override protected void onDetachedFromWindow() {
        playbackMotion.cancel();
        playbackProgress = 1f;
        curveMotion.cancel();
        bandMotion.cancel();
        zoom.cancel();
        shownRange = liveRange;
        super.onDetachedFromWindow();
    }

    private float step() { return (getWidth() - 44*d) / (model.hz.length - 1); }
    private float mid() { return (getHeight() - labelHeight) / 2; }
    private float zero() { return mid(); }
    private float scale() { return (mid()*2 - zero() - 15*d) / range; }
    private float x(int i) { return d*22 + i*step(); }
    private int base(int i) { return shared == null ? 0 : shared[i]; }
    private float y(int i) {
        float value = base(i) + display[i];
        return zero() - scale()*(model.pro ? Math.max(-1500f, Math.min(1500f, value)) : value);
    }

    static float fitLabel(float size, float floor, float widest, float room) {
        if (widest <= room) return size;
        return Math.max(Math.min(floor, size), size * room / widest);
    }

    /** Pro scrolls, so larger text widens its bands instead of shrinking the labels. */
    int editingWidth() {
        return (int) Math.ceil(44*d + (model.hz.length - 1) * Math.max(44*d, widestLabel + 4*d));
    }

    private void fitLabels() {
        labelSize = getWidth() == 0 ? labelTextSize
                : fitLabel(labelTextSize, TYPE_OVERLINE*d, widestLabel, step() - 4*d);
        labelHeight = Math.max(20*d, labelSize + 9*d);
    }

    @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
        super.onSizeChanged(w, h, oldW, oldH);
        fitLabels();
        if (shared != null) trace(sharedCurve, true);
    }

    private int lowest(int i) { return model.pro ? Math.max(-1500, -1500 - base(i)) : -1500; }
    private int highest(int i) { return model.pro ? Math.min(1500, 1500 - base(i)) : 1500; }

    private boolean navigate(int delta) {
        int i = selected + delta;
        if (liveMode || !isEnabled() || i < 0 || i >= model.hz.length) return false;
        select.accept(i);
        requestRectangleOnScreen(new Rect((int)(x(i)-22*d), 0, (int)(x(i)+22*d), getHeight()));
        return true;
    }

    @Override public boolean onKeyDown(int key, KeyEvent event) {
        if (key == KeyEvent.KEYCODE_DPAD_LEFT && navigate(-1)) return true;
        if (key == KeyEvent.KEYCODE_DPAD_RIGHT && navigate(1)) return true;
        return super.onKeyDown(key, event);
    }

    @Override public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (liveMode || !isEnabled()) return;
        info.setScrollable(true);
        if (selected > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (selected < model.hz.length - 1)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
        if (selected >= 0)
            GainActions.add(info, model.levels[selected], lowest(selected), highest(selected));
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return navigate(-1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return navigate(1);
        if (GainActions.handles(action)) {
            if (liveMode || !isEnabled() || selected < 0) return false;
            int gain = GainActions.step(action, model.levels[selected], lowest(selected), highest(selected));
            if (gain == model.levels[selected]) return false;
            edit.change(selected, gain, false);
            return true;
        }
        return super.performAccessibilityAction(action, args);
    }

    private void trace(Path path, boolean reference) {
        path.rewind();
        float last = 0;
        for (int i = 0; i < model.hz.length; i++) {
            float value = reference ? zero() - scale()*base(i) : y(i);
            if (i == 0) path.moveTo(x(i), value);
            else path.cubicTo(x(i)-step()/2, last, x(i)-step()/2, value, x(i), value);
            last = value;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (liveMode || !isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                startX = event.getX();
                startY = event.getY();
                touch = Math.max(0, Math.min(model.hz.length - 1, Math.round((startX-x(0))/step())));
                onHandle = Math.abs(y(touch)-startY) <= 22*d && Math.abs(x(touch)-startX) <= 22*d;
                dragging = false;
                if (onHandle) getParent().requestDisallowInterceptTouchEvent(true);
                break;
            case MotionEvent.ACTION_MOVE:
                if (touch < 0) break;
                float dx = Math.abs(event.getX()-startX);
                float dy = Math.abs(event.getY()-startY);
                if (!dragging) {
                    if (Math.max(dx, dy) <= slop) break;
                    if (!onHandle || dx > dy) {
                        touch = -1;
                        getParent().requestDisallowInterceptTouchEvent(false);
                        break;
                    }
                    dragging = true;
                    if (curveMotion.isRunning()) {
                        curveMotion.cancel();
                        for (int i = 0; i < display.length; i++) {
                            if (i != touch) display[i] = model.levels[i];
                        }
                    }
                    select.accept(touch);
                    // Preserve the grab offset so a touch near the point cannot jump the gain.
                    startY = startY + Math.copySign(slop, event.getY()-startY) - y(touch);
                }
                int mb = 10 * Math.round((zero() + startY - event.getY()) / (10 * scale())) - base(touch);
                int gain = Math.max(lowest(touch), Math.min(highest(touch), mb));
                if (gain != model.levels[touch]) edit.change(touch, gain, false);
                break;
            case MotionEvent.ACTION_UP:
                if (touch >= 0 && !dragging) {
                    boolean reset = onHandle && lastTap == touch && selected == touch
                            && event.getEventTime() - lastUp <= ViewConfiguration.getDoubleTapTimeout();
                    select.accept(touch);
                    if (reset && model.levels[touch] != 0) edit.change(touch, 0, true);
                    lastTap = onHandle && !reset ? touch : -1;
                    lastUp = event.getEventTime();
                } else {
                    if (dragging) syncToModel();
                    lastTap = -1;
                }
                touch = -1;
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                if (dragging) syncToModel();
                lastTap = -1;
                touch = -1;
                getParent().requestDisallowInterceptTouchEvent(false);
                break;
        }
        return true;
    }

    static float zoomRange(float from, float to, float fraction) {
        // Interpolate pixels per dB so a fixed gain follows the easing curve.
        if (fraction >= 1) return to;
        return 1f / ((1f - fraction) / from + fraction / to);
    }

    static float tickOpacity(int db, float pixelsPerDb, float halfHeight, float gap) {
        // Fade odd ticks first, then multiples of two, four, etc. Keep labels
        // away from the endpoints as they move through the grid.
        float spacing = Integer.lowestOneBit(db) * pixelsPerDb;
        float edge = halfHeight - db * pixelsPerDb;
        return Math.max(0f, Math.min(1f, (Math.min(spacing, edge) / gap - 1f) * 3f));
    }

    private void liveLine(Canvas c, float left, float right, float y, String label, int alpha) {
        pen.setColor(DIVIDER);
        pen.setAlpha(alpha);
        c.drawLine(left, y, right, y, pen);
        pen.setColor(MUTED);
        pen.setAlpha(alpha);
        c.drawText(label, left - 6*d, y + liveTextSize * .3f, pen);
    }

    private void drawLive(Canvas c) {
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(liveTextSize);
        pen.setTextAlign(Paint.Align.CENTER);
        pen.setColor(MUTED);
        boolean idle = resting();
        if (!idle && !liveTrace.available) {
            c.drawText(liveEmpty, getWidth() * .5f, mid() + liveTextSize * .3f, pen);
            return;
        }

        float left = 26*d + Math.max(pen.measureText(LIVE_ZERO), pen.measureText("−40"));
        float right = getWidth() - 22*d;
        float top = liveTextSize * .5f + 8*d;
        float bottom = getHeight() - liveTextSize - 12*d;
        if (right <= left || bottom <= top) return;
        pen.setStrokeWidth(.8f*d);
        pen.setTextAlign(Paint.Align.RIGHT);
        float zeroY = (top + bottom) * .5f;
        float half = (bottom - top) * .5f;
        float axis = idle ? pausedRange : shownRange;
        float pixelsPerDb = half / axis;
        float gap = Math.max(liveTextSize * 1.35f, half / 6.8f);
        int edge = Math.round(axis);
        liveLine(c, left, right, top, ABOVE[edge], 255);
        liveLine(c, left, right, bottom, BELOW[edge], 255);
        for (int db = 1; db < edge; db++) {
            int alpha = Math.round(255 * tickOpacity(db, pixelsPerDb, half, gap));
            if (alpha == 0) continue;
            liveLine(c, left, right, zeroY - db * pixelsPerDb, ABOVE[db], alpha);
            liveLine(c, left, right, zeroY + db * pixelsPerDb, BELOW[db], alpha);
        }
        pen.setColor(BORDER);
        c.drawLine(left, zeroY, right, zeroY, pen);
        pen.setColor(MUTED);
        c.drawText(LIVE_ZERO, left - 6*d, zeroY + liveTextSize * .3f, pen);
        pen.setTextAlign(Paint.Align.CENTER);
        float labelEnd = 0f;
        for (int i = 0; i < LIVE_TICKS.length; i++) {
            float x = left + (right - left) * LIVE_TICK_POSITIONS[i];
            pen.setColor(DIVIDER);
            c.drawLine(x, top, x, bottom, pen);
            String label = LIVE_TICK_LABELS[i];
            float labelHalf = pen.measureText(label) * .5f;
            if (x - labelHalf < labelEnd + 4*d) continue;
            pen.setColor(MUTED);
            c.drawText(label, x, getHeight() - 6*d, pen);
            labelEnd = x + labelHalf;
        }

        if (idle && playbackProgress >= 1f) {
            pen.setColor(GAIN);
            pen.setStrokeWidth(1.8f*d);
            c.drawLine(left, zeroY, right, zeroY, pen);
            return;
        }
        liveCurve.rewind();
        float lastX = 0f, lastY = 0f;
        for (int i = 0; i < LIVE_HZ.length; i++) {
            float x = left + (right - left) * LIVE_POSITIONS[i];
            float y = zeroY - displayedDb(i) * pixelsPerDb;
            if (i == 0) liveCurve.moveTo(x, y);
            else {
                float center = (lastX + x) * .5f;
                liveCurve.cubicTo(center, lastY, center, y, x, y);
            }
            lastX = x;
            lastY = y;
        }
        int save = c.save();
        c.clipRect(left, top, right, bottom);
        liveFill.set(liveCurve);
        liveFill.lineTo(lastX, zeroY);
        liveFill.lineTo(left, zeroY);
        liveFill.close();
        // The plot stays symmetric around 0 dB even when the curve is one-sided.
        shadeTransform.setScale(1f, bottom - top);
        shadeTransform.postTranslate(0f, top);
        shade.setLocalMatrix(shadeTransform);
        pen.setShader(shade);
        c.drawPath(liveFill, pen);
        pen.setShader(null);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeWidth(1.8f*d);
        pen.setColor(GAIN);
        c.drawPath(liveCurve, pen);
        c.restoreToCount(save);
        pen.setStyle(Paint.Style.FILL);
    }

    @Override protected void onDraw(Canvas c) {
        if (liveMode) {
            drawLive(c);
            return;
        }
        float top = zero() - 1500*scale();
        float bottom = zero() + 1500*scale();
        pen.setStrokeWidth(.8f*d);
        pen.setColor(0xff383531);
        for (int i = 0; i < model.hz.length; i++)
            c.drawLine(x(i), 10*d, x(i), mid()*2-6*d, pen);
        for (int n = 0; n <= 4; n++) {
            float y = top + (bottom-top)*n/4;
            pen.setColor(n == 2 ? 0xff776454 : 0xff302e2b);
            c.drawLine(x(0), y, getWidth()-22*d, y, pen);
        }
        if (selected >= 0 && highlightPos >= 0) {
            float center = d*22 + highlightPos*step(), radius = Math.min(16*d, step()*.42f);
            pen.setColor(RED);
            pen.setAlpha(35);
            c.drawRoundRect(center-radius, 6*d, center+radius, mid()*2, 5*d, 5*d, pen);
            pen.setAlpha(210);
            c.drawLine(center, 6*d, center, mid()*2, pen);
        }
        pen.setStyle(Paint.Style.STROKE);
        if (shared != null) {
            pen.setStrokeWidth(1.2f*d);
            pen.setColor(0xffa49b90);
            pen.setPathEffect(dashes);
            c.drawPath(sharedCurve, pen);
            pen.setPathEffect(null);
        }
        pen.setColor(COPPER);
        pen.setStrokeWidth(1.8f*d);
        trace(curve, false);
        c.drawPath(curve, pen);
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(labelSize);
        pen.setTextAlign(Paint.Align.CENTER);
        for (int i = 0; i < model.hz.length; i++) {
            boolean active = selected == i;
            float x = x(i), y = y(i);
            pen.setColor(active ? RED : COPPER);
            c.drawCircle(x, y, (active ? 12 : 4.5f)*d, pen);
            pen.setColor(0xff141211);
            c.drawCircle(x, y, (active ? 9 : 3)*d, pen);
            if (active) {
                pen.setColor(WHITE);
                pen.setStrokeWidth(1.5f*d);
                c.drawLine(x, y-5*d, x, y+5*d, pen);
                for (int sign = -1; sign <= 1; sign += 2) {
                    c.drawLine(x-3*d, y+sign*2*d, x, y+sign*5*d, pen);
                    c.drawLine(x+3*d, y+sign*2*d, x, y+sign*5*d, pen);
                }
            }
            pen.setColor(active ? 0xffffdbb2 : MUTED);
            pen.setFakeBoldText(active);
            c.drawText(labels[i], x, getHeight()-6*d, pen);
        }
        pen.setFakeBoldText(false);
    }
}
