package local.audio.atmos;

import android.content.Context;
import android.graphics.*;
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
    private final Button[] speakers = new Button[ChannelMix.CHANNELS];
    private final boolean[] changed = new boolean[speakers.length];
    private final boolean[] muted = new boolean[speakers.length];

    static String name(int ch) { return NAMES[ch]; }

    SpeakerMap(Context context, IntConsumer select) {
        super(context);
        setMotionEventSplittingEnabled(false);
        setWillNotDraw(false);
        // The standalone aapt2 build does not generate R.java.
        setBackgroundResource(getResources().getIdentifier("monitor_room", "drawable", context.getPackageName()));
        pen.setTextAlign(Paint.Align.CENTER);
        pen.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        for (int i = 0; i < speakers.length; i++) {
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

    @Override public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        for (Button b : speakers) b.setEnabled(enabled);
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
        label(c, "YOU", 210, 333, false);
        for (int i = 0; i < speakers.length; i++) {
            int[] p = POSITION[i];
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
            label(c, i == 2 ? "C" : ChannelMix.name(i), p[2], p[3], selected);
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

    private void label(Canvas c, String text, int x, int y, boolean selected) {
        float half = pen.measureText(text)/2 + 4;
        pen.setColor(selected ? RED : 0xf2130f0b);
        c.drawRoundRect(x-half, y-8, x+half, y+8, 2, 2, pen);
        pen.setColor(selected ? WHITE : 0xffffdfb8);
        c.drawText(text, x, y-(pen.ascent()+pen.descent())/2, pen);
    }
}
