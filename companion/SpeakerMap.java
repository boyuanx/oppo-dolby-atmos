package local.audio.atmos;

import android.content.Context;
import android.graphics.*;
import android.os.SystemClock;
import android.widget.Button;
import android.widget.FrameLayout;
import java.util.Locale;
import java.util.function.IntConsumer;
import static local.audio.atmos.Studio.*;

/** The room artwork, labels and native buttons share a 420 × 360 coordinate system. */
final class SpeakerMap extends FrameLayout {
    private static final String[] NAMES = {
        "Front left", "Front right", "Center", "Low-frequency effects", "Back left", "Back right",
        "Side left", "Side right", "Top front left", "Top front right", "Top back left", "Top back right"
    };
    // Native mask order. Speaker center, label center, then non-overlapping touch bounds.
    private static final int[][] POSITION = {
        {135,185,135,214, 102,149,161,231}, {285,185,285,214, 259,149,318,231},
        {210,161,174,161, 161,122,259,180}, {210,199,210,199, 161,180,259,238},
        {89,276,89,315,    59,241,120,330}, {331,276,331,315, 300,241,361,330},
        {29,232,29,269,     0,202,59,282},  {391,232,391,269, 361,202,420,282},
        {131,78,131,106,  100,48,162,122},  {289,78,289,106,  258,48,320,122},
        {70,32,70,64,      40,0,100,78},    {350,32,350,64,   320,0,380,78}
    };
    // Left cabinet silhouettes with clearance for the focus ring. Mirror for the right pair.
    private final Path front = outline(-14,-21, -4,-24, 20,-24, 20,15, 11,22, -14,22);
    private final Path rear = outline(-22,-28, -3,-35, 23,-30, 23,19, 7,32, -22,24);
    private final Path side = outline(-20,-20, 2,-28, 25,-28, 25,14, 5,26, -20,26);

    private static Path outline(int... points) {
        Path path = new Path();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i+1]);
        path.close();
        return path;
    }

    private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Button[] speakers = new Button[ChannelMix.CHANNELS];
    private final boolean[] changed = new boolean[speakers.length];
    private final boolean[] muted = new boolean[speakers.length];
    private final float[] targetRms = new float[speakers.length];
    private final float[] displayRms = new float[speakers.length];
    private final PeakMeter[] peaks = new PeakMeter[speakers.length];
    private int lastBlocks = -1;
    private long lastBlocksMs, lastFrameMs;
    private boolean animating;
    private final Runnable meterFrame = this::stepMeters;

    static String name(int ch) { return NAMES[ch]; }

    SpeakerMap(Context context, IntConsumer select) {
        super(context);
        setMotionEventSplittingEnabled(false);
        setWillNotDraw(false);
        pen.setTextAlign(Paint.Align.CENTER);
        pen.setTypeface(medium());
        glowPaint.setShader(new RadialGradient(0f, 0f, 1f,
                new int[]{COPPER, COPPER & 0x00ffffff}, new float[]{0f, 1f}, Shader.TileMode.CLAMP));
        for (int i = 0; i < speakers.length; i++) {
            peaks[i] = new PeakMeter();
            final int ch = i;
            Button b = speakers[i] = new Button(context);
            b.setStateListAnimator(null);
            b.setBackground(null);
            b.setContentDescription(name(ch));
            b.setOnClickListener(v -> select.accept(ch));
            b.setOnFocusChangeListener((v, focus) -> invalidate());
            addView(b);
        }
    }

    // Decoding takes a few frames. Skip it until the room is about to be drawn.
    void loadArtwork() {
        // The standalone aapt2 build does not generate R.java.
        if (getBackground() == null) setBackgroundResource(getResources()
                .getIdentifier("monitor_room", "drawable", getContext().getPackageName()));
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) loadArtwork();
    }

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        for (Button b : speakers) b.setEnabled(enabled);
    }

    static final float METER_WIRE_FLOOR_DB = -108f;
    static final float METER_DISPLAY_FLOOR_DB = -54f;

    static float meterLevel(int rawUnsigned, float volumeDb) {
        if (rawUnsigned <= 0 || !Float.isFinite(volumeDb)) return 0f;
        float rawDb = METER_WIRE_FLOOR_DB + (rawUnsigned / 255f) * -METER_WIRE_FLOOR_DB;
        float compDb = Math.max(-60f, Math.min(0f, volumeDb));
        float preVolDb = rawDb - compDb;
        if (preVolDb <= METER_DISPLAY_FLOOR_DB) return 0f;
        if (preVolDb >= 0f) return 1f;
        return (preVolDb - METER_DISPLAY_FLOOR_DB) / -METER_DISPLAY_FLOOR_DB;
    }

    static float smoothLevel(float current, float target, float retain) {
        float next = target + (current - target) * retain;
        return next < 0.003f && target <= 0.003f ? 0f : next;
    }

    static final class PeakMeter {
        private float pending, envelope;
        private long holdUntil;
        float bar, marker;

        void sample(float level) {
            // Several polls can arrive before a frame. Keep the highest one for the tick.
            pending = Math.max(pending, level);
        }

        boolean step(long now, float dt, float retain) {
            envelope = Math.max(pending, envelope - 1.5f * dt);
            bar = smoothLevel(bar, envelope, retain);
            if (pending > 0.003f && pending >= marker) {
                marker = pending;
                holdUntil = now + 450;
            } else if (now >= holdUntil) {
                marker = Math.max(bar, marker - 0.85f * dt);
                if (marker < 0.003f) marker = 0f;
            }
            pending = 0f;
            return bar > 0f || marker > 0f;
        }

        void clear() {
            pending = envelope = bar = marker = 0f;
            holdUntil = 0;
        }
    }

    void updateMeters(int blocks, byte[] rms, byte[] peak, float volumeDb) {
        if (rms == null || peak == null || rms.length < speakers.length || peak.length < speakers.length) return;
        long now = SystemClock.uptimeMillis();
        boolean fresh = blocks != lastBlocks;
        if (fresh) {
            lastBlocks = blocks;
            lastBlocksMs = now;
        }
        boolean active = false;
        for (int i = 0; i < speakers.length; i++) {
            if (muted[i]) continue;
            if (fresh) targetRms[i] = meterLevel(rms[i] & 0xff, volumeDb);
            else if (now - lastBlocksMs > 160) targetRms[i] = 0f;
            float level = meterLevel(peak[i] & 0xff, volumeDb);
            peaks[i].sample(level);
            if (level > 0.003f || targetRms[i] > 0.003f) active = true;
        }
        if (active && !animating) {
            animating = true;
            lastFrameMs = now;
            postOnAnimation(meterFrame);
        }
    }

    void clearMeters() {
        removeCallbacks(meterFrame);
        animating = false;
        lastBlocks = -1;
        for (int i = 0; i < speakers.length; i++) {
            targetRms[i] = displayRms[i] = 0f;
            peaks[i].clear();
        }
        invalidate();
    }

    private void stepMeters() {
        long now = SystemClock.uptimeMillis();
        long elapsedMs = Math.max(1, now - lastFrameMs);
        float dt = Math.min(0.1f, elapsedMs / 1000f);
        float retain = liveRetention(elapsedMs);
        lastFrameMs = now;
        if (now - lastBlocksMs > 160) {
            for (int i = 0; i < speakers.length; i++) targetRms[i] = 0f;
        }
        boolean active = false;
        for (int i = 0; i < speakers.length; i++) {
            if (muted[i]) {
                targetRms[i] = displayRms[i] = 0f;
                continue;
            }
            float t = targetRms[i];
            float next = smoothLevel(displayRms[i], t, retain);
            displayRms[i] = next;
            if (peaks[i].step(now, dt, retain) || next > 0.003f || t > 0.003f) active = true;
        }
        invalidate();
        if (!active) animating = false;
        else if (Studio.lowPower(getContext())) postDelayed(meterFrame, 80);
        else postOnAnimation(meterFrame);
    }

    @Override protected void onDetachedFromWindow() {
        removeCallbacks(meterFrame);
        animating = false;
        super.onDetachedFromWindow();
    }

    void update(CurveSettings model) {
        for (int i = 0; i < speakers.length; i++) {
            speakers[i].setSelected(i == model.channel);
            updateChannel(model, i);
        }
        invalidate();
    }

    void updateChannel(CurveSettings model, int ch) {
        ChannelMix mix = model.mix;
        boolean edited = mix.attenuation(ch) != 0;
        for (int i = 0; i < model.hz.length; i++) edited |= mix.overlay(ch, i) != 0;
        if (changed[ch] != edited || muted[ch] != mix.muted(ch)) invalidate();
        changed[ch] = edited;
        muted[ch] = mix.muted(ch);
        if (muted[ch]) {
            targetRms[ch] = displayRms[ch] = 0f;
            peaks[ch].clear();
        }
        speakers[ch].setStateDescription(muted[ch] ? "Muted" : edited ?
                String.format(Locale.US, "Adjusted, level %.1f dB", mix.attenuation(ch)/100f) : "Default");
    }

    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int height = resolveSize(Math.round(width * 360f / 420), heightSpec);
        setMeasuredDimension(width, height);
        for (int i = 0; i < speakers.length; i++) {
            int[] p = POSITION[i];
            speakers[i].measure(MeasureSpec.makeMeasureSpec((p[6]*width/420 - p[4]*width/420), MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec((p[7]*height/360 - p[5]*height/360), MeasureSpec.EXACTLY));
        }
    }

    @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
        for (int i = 0; i < speakers.length; i++) {
            int[] p = POSITION[i];
            speakers[i].layout(p[4]*getWidth()/420, p[5]*getHeight()/360,
                    p[6]*getWidth()/420, p[7]*getHeight()/360);
        }
    }

    @Override protected void onDraw(Canvas c) {
        c.save();
        c.scale(getWidth()/420f, getHeight()/360f);
        pen.setTextSize(Math.max(11, Math.min(14, 11 * getResources().getDisplayMetrics().density * 420 / getWidth())));
        label(c, "YOU", 210, 333, false, -1);
        for (int i = 0; i < speakers.length; i++) {
            int[] p = POSITION[i];
            float lvl = muted[i] ? 0f : displayRms[i];
            if (lvl > 0.01f) {
                float radius = i == 3 ? 36f : i >= 8 ? 24f : 28f;
                glowPaint.setAlpha(Math.min(95, Math.round(95f * (float) Math.pow(lvl, 0.85))));
                c.save();
                c.translate(p[0], p[1]);
                c.scale(radius, radius);
                c.drawCircle(0f, 0f, 1f, glowPaint);
                c.restore();
            }
            boolean selected = speakers[i].isSelected();
            if (selected || speakers[i].isFocused()) {
                c.save();
                c.translate(p[0], p[1]);
                pen.setStyle(Paint.Style.STROKE);
                pen.setStrokeWidth(2.2f);
                pen.setColor(selected ? RED : WHITE);
                pen.setShadowLayer(9, 0, 0, pen.getColor());
                if (i >= 8) {
                    float scale = i >= 10 ? 1.12f : .92f;
                    c.scale(scale, scale);
                    c.rotate((i >= 10 ? 33 : 27) * (i % 2 == 0 ? -1 : 1));
                    c.drawRoundRect(-20, -16, 20, 16, 4, 4, pen);
                } else if (i == 3) c.drawRoundRect(-45, -13, 45, 13, 3, 3, pen);
                else if (i == 2) c.drawRoundRect(-28, -12, 28, 12, 4, 4, pen);
                else {
                    if (i % 2 != 0) c.scale(-1, 1);
                    pen.setStrokeJoin(Paint.Join.ROUND);
                    c.drawPath(i < 2 ? front : i < 6 ? rear : side, pen);
                }
                pen.clearShadowLayer();
                pen.setStyle(Paint.Style.FILL);
                c.restore();
            }
            label(c, i == 2 ? "C" : ChannelMix.name(i), p[2], p[3], selected, i);
            if (!changed[i] && !muted[i]) continue;
            float x = p[0] + (i == 3 ? 35 : 14), y = p[1] - (i == 3 ? 0 : 12);
            pen.setColor(0xffffd8a5);
            c.drawCircle(x, y, muted[i] ? 7 : 3, pen);
            if (muted[i]) {
                pen.setColor(INK);
                pen.setStrokeWidth(2);
                c.drawLine(x-3, y-3, x+3, y+3, pen);
                c.drawLine(x-3, y+3, x+3, y-3, pen);
            }
        }
        c.restore();
    }

    private void label(Canvas c, String text, int x, int y, boolean selected, int ch) {
        float half = ch >= 0 ? Math.max(15f, pen.measureText(text)/2 + 4) : pen.measureText(text)/2 + 4;
        pen.setColor(selected ? RED : 0xf2130f0b);
        c.drawRoundRect(x-half, y-8, x+half, y+8, 2, 2, pen);
        pen.setColor(selected ? WHITE : 0xffffdfb8);
        c.drawText(text, x, y-(pen.ascent()+pen.descent())/2, pen);
        if (ch < 0) return;
        float left = x - half + 1f;
        float right = x + half - 1f;
        float top = y + 8.5f;
        float bottom = y + 11.5f;
        float width = right - left;
        pen.setColor(DIVIDER);
        c.drawRoundRect(left, top, right, bottom, 1.5f, 1.5f, pen);
        if (muted[ch]) return;
        float bar = peaks[ch].bar;
        if (bar > 0.003f) {
            float fillRight = left + width * Math.min(1f, bar);
            pen.setColor(bar > 0.85f ? GAIN : COPPER);
            c.drawRoundRect(left, top, Math.max(left + 2f, fillRight), bottom, 1.5f, 1.5f, pen);
        }
        float peak = peaks[ch].marker;
        if (peak > bar + 0.03f) {
            float tick = left + Math.max(0f, width * peak - 2f);
            pen.setColor(peak >= 0.94f ? RED : GAIN);
            c.drawRoundRect(tick, top, tick + 2f, bottom, 1f, 1f, pen);
        }
    }
}
