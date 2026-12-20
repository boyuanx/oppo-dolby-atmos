package local.audio.atmos;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.os.Bundle;
import android.view.*;
import android.view.accessibility.AccessibilityNodeInfo;
import java.util.function.IntConsumer;
import static local.audio.atmos.Studio.*;

final class ResponseView extends View {
    interface Edit { void change(int band, int mb, boolean animate); }
    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final CurveSettings model;
    private final int[] shared;
    private final int range;
    private final Edit edit;
    private final IntConsumer select;
    private final float d;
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
        slop = ViewConfiguration.get(context).getScaledTouchSlop();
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
        } else if (selected >= 0 && i != selected && isLaidOut() && ValueAnimator.areAnimatorsEnabled()) {
            bandMotion.cancel();
            highlightFrom = highlightPos < 0 ? selected : highlightPos;
            selected = i;
            bandMotion.start();
        } else {
            bandMotion.cancel();
            selected = i;
            highlightPos = i;
        }
        setStateDescription(i < 0 ? null : Panel.frequency(model.hz[i]) + " Hz");
        invalidate();
    }

    void syncToModel() {
        curveMotion.cancel();
        for (int i = 0; i < display.length; i++) display[i] = model.levels[i];
        invalidate();
    }

    void animateToModel() {
        curveMotion.cancel();
        if (!ValueAnimator.areAnimatorsEnabled()) {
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
        if (!ValueAnimator.areAnimatorsEnabled()) {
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
        curveMotion.cancel();
        bandMotion.cancel();
        super.onDetachedFromWindow();
    }

    private float step() { return (getWidth() - 44*d) / (model.hz.length - 1); }
    private float mid() { return (getHeight() - 20*d) / 2; }
    private float zero() { return mid(); }
    private float scale() { return (mid()*2 - zero() - 15*d) / range; }
    private float x(int i) { return d*22 + i*step(); }
    private int base(int i) { return shared == null ? 0 : shared[i]; }
    private float y(int i) {
        float value = base(i) + display[i];
        return zero() - scale()*(model.pro ? Math.max(-1500f, Math.min(1500f, value)) : value);
    }

    private boolean navigate(int delta) {
        int i = selected + delta;
        if (!isEnabled() || i < 0 || i >= model.hz.length) return false;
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
        if (!isEnabled()) return;
        info.setScrollable(true);
        if (selected > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD);
        if (selected < model.hz.length - 1)
            info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD);
    }

    @Override public boolean performAccessibilityAction(int action, Bundle args) {
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) return navigate(-1);
        if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) return navigate(1);
        return super.performAccessibilityAction(action, args);
    }

    private Path curve(boolean reference) {
        Path path = new Path();
        float last = 0;
        for (int i = 0; i < model.hz.length; i++) {
            float value = reference ? zero() - scale()*base(i) : y(i);
            if (i == 0) path.moveTo(x(i), value);
            else path.cubicTo(x(i)-step()/2, last, x(i)-step()/2, value, x(i), value);
            last = value;
        }
        return path;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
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
                int gain = Math.max(-1500, Math.min(1500, mb));
                if (model.pro) gain = Math.max(-1500 - base(touch), Math.min(1500 - base(touch), gain));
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

    @Override protected void onDraw(Canvas c) {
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
            pen.setPathEffect(new DashPathEffect(new float[]{5*d, 4*d}, 0));
            c.drawPath(curve(true), pen);
            pen.setPathEffect(null);
        }
        pen.setColor(COPPER);
        pen.setStrokeWidth(1.8f*d);
        c.drawPath(curve(false), pen);
        pen.setStyle(Paint.Style.FILL);
        pen.setTextSize(11*d);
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
            c.drawText(Panel.frequency(model.hz[i]), x, getHeight()-6*d, pen);
        }
        pen.setFakeBoldText(false);
    }
}
