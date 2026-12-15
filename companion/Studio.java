package local.audio.atmos;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;

final class Studio {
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

    static final int WHITE = 0xfff4f2ee, MUTED = 0xffb9b5b0, RED = 0xffd0142b,
            COPPER = 0xffd39960, INK = 0xff141414, PANE = 0xff1f1f1f;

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
