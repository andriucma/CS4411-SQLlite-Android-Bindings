package com.cs4411.medialist;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.PathInterpolator;

import java.util.Collections;
import java.util.List;

public final class MovieReelView extends View {
    private static final long ROLL_DURATION_MS = 1_950;
    private static final int ROLL_DISTANCE = 17;
    private static final long LANDING_HOLD_MS = 200;
    private static final float POSTER_RATIO = 1.49f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint shade = new Paint();
    private final Rect source = new Rect();
    private final RectF frame = new RectF();
    private final Path clip = new Path();
    private final Path brackets = new Path();
    private final int ink;
    private final int surface;
    private final int lime;

    private List<Bitmap> posters = Collections.emptyList();
    private Bitmap selectedPoster;
    private Bitmap nextPoster;
    private int selectedSlot;
    private int nextSlot;
    private float position;
    private float dim;
    private float cornerRadius;
    private float gap;
    private ValueAnimator roll;
    private ValueAnimator dimAnimation;
    private Runnable landingCallback;

    public MovieReelView(Context context, AttributeSet attrs) {
        super(context, attrs);
        ink = context.getColor(R.color.ink);
        surface = context.getColor(R.color.raised);
        lime = context.getColor(R.color.brand_lime);
        cornerRadius = dp(10);
        gap = dp(9);
    }

    void setPosters(List<Bitmap> posterPool) {
        posters = posterPool;
        invalidate();
    }

    void playRoll(Bitmap winner, Runnable onFinished) {
        cancelRoll();
        nextPoster = winner;
        nextSlot = (int) Math.ceil(position) + ROLL_DISTANCE;
        if (!ValueAnimator.areAnimatorsEnabled()) {
            settle();
            onFinished.run();
            return;
        }

        roll = ValueAnimator.ofFloat(position, nextSlot);
        roll.setDuration(ROLL_DURATION_MS);
        roll.setInterpolator(new PathInterpolator(0.13f, 0.80f, 0.19f, 1f));
        roll.addUpdateListener(animation -> {
            position = (float) animation.getAnimatedValue();
            invalidate();
        });
        roll.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                roll = null;
                settle();
                landingCallback = () -> {
                    landingCallback = null;
                    onFinished.run();
                };
                postDelayed(landingCallback, LANDING_HOLD_MS);
            }
        });
        roll.start();
    }

    void restorePoster(Bitmap poster) {
        selectedSlot = Math.round(position);
        position = selectedSlot;
        selectedPoster = poster;
        invalidate();
    }

    void showResult(boolean showing, boolean animate) {
        if (dimAnimation != null) {
            dimAnimation.cancel();
            dimAnimation = null;
        }
        float target = showing ? 1f : 0f;
        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            dim = target;
            invalidate();
            return;
        }
        dimAnimation = ValueAnimator.ofFloat(dim, target);
        dimAnimation.setDuration(220);
        dimAnimation.addUpdateListener(animation -> {
            dim = (float) animation.getAnimatedValue();
            invalidate();
        });
        dimAnimation.start();
    }

    void cancelRoll() {
        if (roll != null) {
            roll.removeAllListeners();
            roll.cancel();
            roll = null;
        }
        if (landingCallback != null) {
            removeCallbacks(landingCallback);
            landingCallback = null;
        }
        nextPoster = null;
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelRoll();
        if (dimAnimation != null) {
            dimAnimation.cancel();
            dimAnimation = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (height > 0) {
            shade.setShader(new LinearGradient(0, 0, 0, height,
                    new int[]{ink, 0x4D0C0F0A, 0x000C0F0A, 0x330C0F0A, ink},
                    new float[]{0f, 0.18f, 0.43f, 0.72f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(ink);
        float width = getWidth();
        float height = getHeight();
        if (width <= 0 || height <= 0) {
            return;
        }

        float focusY = height * 0.49f;
        float centerX = width * 0.5f;
        float centerWidth = Math.min(width * 0.46f, height * 0.42f);
        float sideWidth = centerWidth * 0.78f;
        float sideCenterOffset = (centerWidth + sideWidth) / 2f + gap;

        drawLane(canvas, centerX - sideCenterOffset, focusY, sideWidth,
                position * 0.93f + 3.43f, 5, false);
        drawLane(canvas, centerX + sideCenterOffset, focusY, sideWidth,
                position * 1.11f + 8.63f, 10, false);
        drawLane(canvas, centerX, focusY, centerWidth, position, 0, true);
        canvas.drawRect(0, 0, width, height, shade);

        if (dim < 1f) {
            drawSelection(canvas, centerX, focusY, centerWidth, 1f - dim);
        }
        if (dim > 0f) {
            canvas.drawColor(Color.argb(Math.round(dim * 205), Color.red(ink), Color.green(ink), Color.blue(ink)));
        }
    }

    private void drawLane(Canvas canvas, float centerX, float focusY, float width,
                          float lanePosition, int sequenceOffset, boolean center) {
        float tileHeight = width * POSTER_RATIO;
        float period = tileHeight + gap;
        int start = (int) Math.floor(lanePosition - focusY / period) - 1;
        int end = (int) Math.ceil(lanePosition + (getHeight() - focusY) / period) + 1;
        for (int slot = start; slot <= end; slot++) {
            float distance = slot - lanePosition;
            float tileY = focusY + distance * period;
            float scale = center ? 1f - Math.min(0.13f, Math.abs(distance) * 0.07f) : 1f;
            float halfWidth = width * scale / 2f;
            float halfHeight = tileHeight * scale / 2f;
            frame.set(centerX - halfWidth, tileY - halfHeight, centerX + halfWidth, tileY + halfHeight);
            Bitmap poster = posterFor(slot, sequenceOffset, center);
            int opacity = center ? 255 - Math.round(Math.min(100f, Math.abs(distance) * 65f)) : 132;
            drawPoster(canvas, poster, opacity);
        }
    }

    private Bitmap posterFor(int slot, int sequenceOffset, boolean center) {
        if (center && slot == nextSlot && nextPoster != null) {
            return nextPoster;
        }
        if (center && slot == selectedSlot && selectedPoster != null) {
            return selectedPoster;
        }
        return posters.isEmpty() ? null : posters.get(Math.floorMod(slot + sequenceOffset, posters.size()));
    }

    private void drawPoster(Canvas canvas, Bitmap poster, int opacity) {
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(surface);
        canvas.drawRoundRect(frame, cornerRadius, cornerRadius, paint);
        if (poster == null) {
            return;
        }

        clip.reset();
        clip.addRoundRect(frame, cornerRadius, cornerRadius, Path.Direction.CW);
        int saved = canvas.save();
        canvas.clipPath(clip);
        centerCrop(poster);
        paint.setAlpha(opacity);
        canvas.drawBitmap(poster, source, frame, paint);
        paint.setAlpha(255);
        canvas.restoreToCount(saved);
    }

    private void centerCrop(Bitmap poster) {
        int width = poster.getWidth();
        int height = poster.getHeight();
        float destinationRatio = frame.width() / frame.height();
        if (width > height * destinationRatio) {
            int left = Math.round((width - height * destinationRatio) / 2f);
            source.set(left, 0, width - left, height);
        } else {
            int top = Math.round((height - width / destinationRatio) / 2f);
            source.set(0, top, width, height - top);
        }
    }

    private void drawSelection(Canvas canvas, float centerX, float focusY, float width, float alpha) {
        float left = centerX - width / 2f - dp(5);
        float right = centerX + width / 2f + dp(5);
        float top = focusY - width * POSTER_RATIO / 2f - dp(5);
        float bottom = focusY + width * POSTER_RATIO / 2f + dp(5);
        float length = dp(16);

        brackets.reset();
        brackets.moveTo(left, top + length);
        brackets.lineTo(left, top);
        brackets.lineTo(left + length, top);
        brackets.moveTo(right - length, top);
        brackets.lineTo(right, top);
        brackets.lineTo(right, top + length);
        brackets.moveTo(right, bottom - length);
        brackets.lineTo(right, bottom);
        brackets.lineTo(right - length, bottom);
        brackets.moveTo(left + length, bottom);
        brackets.lineTo(left, bottom);
        brackets.lineTo(left, bottom - length);
        paint.setColor(lime);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(2));
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setAlpha(Math.round(255 * alpha));
        canvas.drawPath(brackets, paint);
        paint.setStyle(Paint.Style.FILL);
        canvas.drawCircle(centerX, bottom + dp(12), dp(2), paint);
        paint.setAlpha(255);
    }

    private void settle() {
        position = nextSlot;
        selectedSlot = nextSlot;
        selectedPoster = nextPoster;
        nextPoster = null;
        invalidate();
    }

    private float dp(int value) {
        return value * getResources().getDisplayMetrics().density;
    }
}
