package local.audio.atmos;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.animation.PathInterpolator;
import android.widget.Switch;

final class Studio {
    // Main-thread UI preference shared by every output. Avoid preference lookups per frame.
    private static Boolean lowPower;

    static boolean lowPower(Context context) {
        if (lowPower == null) lowPower = Monitor.studioSettings(context).getBoolean("lowPower", false);
        return lowPower;
    }

    static void setLowPower(Context context, boolean enabled) {
        lowPower = enabled;
        Monitor.studioSettings(context).edit().putBoolean("lowPower", enabled).apply();
    }

    static boolean motionEnabled(Context context) {
        return !lowPower(context) && ValueAnimator.areAnimatorsEnabled();
    }

    // Fraction of the previous reading retained by Live EQ and the room meters.
    static float liveRetention(long elapsedMs) {
        return (float) Math.exp(-elapsedMs / 65.0);
    }

    static int meterDelayMs(boolean idle, boolean mapVisible, boolean lowPower) {
        if (idle) return 250;
        if (lowPower) return mapVisible ? 100 : 200;
        return mapVisible ? 40 : 120;
    }

    static final class Track extends Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;

        Track(float density) { d = density; }

        @Override public void draw(Canvas c) {
            Rect r = getBounds();
            float mid = r.exactCenterY();
            pen.setColor(0xff333333);
            c.drawRoundRect(r.left, mid-4.5f*d, r.right, mid+4.5f*d, 2*d, 2*d, pen);
            pen.setColor(0xff777777);
            pen.setStrokeWidth(d);
            for (int i = 1; i < 10; i++) {
                float x = r.left + r.width()*i/10f;
                c.drawLine(x, mid-2*d, x, mid+2*d, pen);
            }
        }

        @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final class Steps extends Drawable {
        private final Paint pen = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float d;
        Steps(float density) { d = density; }

        @Override protected boolean onLevelChange(int level) { invalidateSelf(); return true; }
        @Override public void draw(Canvas c) {
            Rect r = getBounds();
            float y = r.exactCenterY(), step = r.width() / 3f;
            int position = Math.round(getLevel() * 3f / 10000);
            pen.setStrokeWidth(3*d);
            pen.setColor(0xff504b46);
            c.drawLine(r.left, y, r.right, y, pen);
            pen.setColor(COPPER);
            c.drawLine(r.left, y, r.left + step*position, y, pen);
            for (int i = 0; i <= 3; ++i) {
                pen.setColor(i <= position ? COPPER : 0xff827970);
                c.drawCircle(r.left + step*i, y, 3.5f*d, pen);
            }
        }
        @Override public void setAlpha(int alpha) { pen.setAlpha(alpha); }
        @Override public void setColorFilter(ColorFilter filter) { pen.setColorFilter(filter); }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    static final int WHITE = 0xfff4f2ee, SECONDARY = 0xffd6d2cd, MUTED = 0xffb9b5b0,
            RED = 0xffd0142b, COPPER = 0xffd39960, GAIN = 0xffefbd8b,
            INK = 0xff141414, PANE = 0xff1f1f1f, BORDER = 0xff423a34, DIVIDER = 0xff35312e,
            SWITCH_TRACK_ON = 0xff795638, SWITCH_TRACK_OFF = 0xff504b46;

    static final int TYPE_SCREEN = 23, TYPE_TITLE = 20, TYPE_POPUP_TITLE = 17,
            TYPE_ITEM = 15, TYPE_CONTROL = 13, TYPE_CAPTION = 12, TYPE_OVERLINE = 11;

    static Typeface medium() {
        return Typeface.create("sans-serif-medium", Typeface.NORMAL);
    }

    static PathInterpolator ease() {
        return new PathInterpolator(.2f, 0, 0, 1);
    }

    static void styleSwitch(Switch toggle, String name, String subtitle, float density) {
        SpannableString text = new SpannableString(name + "\n" + subtitle);
        text.setSpan(new ForegroundColorSpan(MUTED), name.length() + 1, text.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        text.setSpan(new RelativeSizeSpan(TYPE_CAPTION / (float) TYPE_ITEM), name.length() + 1,
                text.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        toggle.setSingleLine(false);
        toggle.setText(text);
        toggle.setTextColor(WHITE);
        toggle.setTextSize(TYPE_ITEM);
        toggle.setLineSpacing(Math.round(2 * density), 1f);
        toggle.setMinHeight(Math.round(56 * density));
        toggle.setSwitchPadding(Math.round(14 * density));
        toggle.setThumbTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{COPPER, MUTED}));
        toggle.setTrackTintList(new ColorStateList(new int[][]{
                {android.R.attr.state_checked}, {}
        }, new int[]{SWITCH_TRACK_ON, SWITCH_TRACK_OFF}));
    }

    static LayerDrawable grip(int width, int height, int dot) {
        return grip(width, height, dot, RED);
    }

    static LayerDrawable grip(int width, int height, int dot, int color) {
        GradientDrawable handle = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{0xff595654, 0xff292827});
        handle.setSize(width, height);
        handle.setCornerRadius(width / 2f);
        GradientDrawable marker = new GradientDrawable();
        marker.setShape(GradientDrawable.OVAL);
        marker.setColor(color);
        LayerDrawable thumb = new LayerDrawable(new GradientDrawable[]{handle, marker});
        int x = (width - dot) / 2, y = (height - dot) / 2;
        thumb.setLayerInset(1, x, y, x, y);
        return thumb;
    }
}
