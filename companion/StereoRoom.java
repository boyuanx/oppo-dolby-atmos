package local.audio.atmos;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.PathInterpolator;

/** The room reflects saved slider positions even when playback is paused. */
final class StereoRoom extends View {
    private final Paint pen = new Paint(Paint.FILTER_BITMAP_FLAG);
    private Bitmap speaker;
    private Drawable upmixRoom;
    private boolean upmix;
    private final Rect source = new Rect();
    private final RectF bounds = new RectF(-60, -80, 60, 100);
    private final ValueAnimator movement = ValueAnimator.ofFloat(0, 1);
    private final ValueAnimator lighting = ValueAnimator.ofFloat(0, 1);
    private final float[] intensity = new float[3], start = new float[3];
    private int surround = -1, bass = -1;
    private float position;

    StereoRoom(Context context) {
        super(context);
        setContentDescription("Stereo listening room");
        movement.setDuration(380);
        movement.setInterpolator(new PathInterpolator(.22f, .8f, .2f, 1));
        movement.addUpdateListener(a -> {
            position = (float) a.getAnimatedValue();
            invalidate();
        });
        lighting.setDuration(250);
        lighting.addUpdateListener(a -> {
            for (int i = 0; i < intensity.length; i++)
                intensity[i] = start[i] + ((i < bass ? 1 : 0) - start[i]) * a.getAnimatedFraction();
            invalidate();
        });
    }

    private int drawable(String name) {
        return getResources().getIdentifier(name, "drawable", getContext().getPackageName());
    }

    // Decoding takes a few frames. Skip it until the room is about to be drawn.
    void loadArtwork() {
        if (speaker == null) {
            setBackgroundResource(drawable("stereo_room"));
            speaker = BitmapFactory.decodeResource(getResources(), drawable("stereo_speaker"));
        }
        if (upmix && upmixRoom == null) {
            // Resources share this bitmap with SpeakerMap.
            upmixRoom = getContext().getDrawable(drawable("monitor_room"));
            upmixRoom.setBounds(0, 0, 420, 360);
        }
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (visible) loadArtwork();
    }

    void setControls(boolean previewUpmix, int width, int level) {
        boolean animate = !upmix && !previewUpmix && isLaidOut() && isShown() && Studio.motionEnabled(getContext());
        if (upmix != previewUpmix) {
            upmix = previewUpmix;
            if (speaker != null) loadArtwork();
            setContentDescription(upmix ? "Stereo listening room, upmixed to 5.1.2" : "Stereo listening room");
            invalidate();
        }
        if (width != surround) {
            movement.cancel();
            surround = width;
            if (animate) {
                movement.setFloatValues(position, width);
                movement.start();
            } else position = width;
        }
        if (level != bass) {
            lighting.cancel();
            bass = level;
            if (animate) {
                System.arraycopy(intensity, 0, start, 0, intensity.length);
                lighting.start();
            } else {
                for (int i = 0; i < intensity.length; i++) intensity[i] = i < level ? 1 : 0;
            }
        }
        if (!animate) invalidate();
    }

    @Override protected void onDetachedFromWindow() {
        movement.cancel();
        lighting.cancel();
        surround = bass = -1;
        super.onDetachedFromWindow();
    }

    @Override protected void onMeasure(int w, int h) {
        int pixels = MeasureSpec.getSize(w);
        setMeasuredDimension(pixels, resolveSize(Math.round(pixels * 360f / 420), h));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.save();
        canvas.scale(getWidth()/420f, getHeight()/360f);
        if (upmix) {
            // The two rooms share a 420 × 360 perspective. Leave the stereo backdrop
            // exposed behind the rear height pair and back pair for a 5.1.2 layout.
            canvas.clipOutRect(0, 0, 100, 60);
            canvas.clipOutRect(320, 0, 420, 60);
            canvas.clipOutRect(55, 239, 365, 360);
            upmixRoom.draw(canvas);
        } else {
            float distance = 55 + position * 26;
            drawSpeaker(canvas, 210 - distance, .47f);
            drawSpeaker(canvas, 210 + distance, -.47f);
        }
        canvas.restore();
    }

    private void drawSpeaker(Canvas canvas, float x, float scale) {
        canvas.save();
        canvas.translate(x, 181);
        canvas.scale(scale, .47f);
        int cell = speaker.getWidth() / 4;
        // Cabinet first, then spill, cone and center from back to front.
        for (int i = 4; i > 0; --i) {
            int layer = i % 4;
            int alpha = layer == 0 ? 255 : Math.round(255 * intensity[layer - 1]);
            if (alpha == 0) continue;
            source.set(layer * cell, 0, (layer + 1) * cell, speaker.getHeight());
            pen.setAlpha(alpha);
            canvas.drawBitmap(speaker, source, bounds, pen);
        }
        canvas.restore();
    }
}
