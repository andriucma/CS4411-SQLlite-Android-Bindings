package com.cs4411.medialist;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.TimeInterpolator;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.VelocityTracker;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

import java.util.function.Consumer;

public final class SwipeCardView extends FrameLayout {
    private static final TimeInterpolator SETTLE = new PathInterpolator(0.19f, 0.78f, 0.23f, 1f);
    private static final TimeInterpolator RELEASE = new PathInterpolator(0.22f, 0.54f, 0.42f, 1f);

    interface MotionListener {
        void onMotion(SwipeAction direction, float lift);
    }

    private final GradientDrawable outline = new GradientDrawable();
    private final GradientDrawable chip = new GradientDrawable();
    private final int touchSlop;
    private final int maxVelocity;
    private View artwork;
    private View caption;
    private TextView badge;
    private Consumer<SwipeAction> listener;
    private MotionListener motionListener;
    private SwipeAction shownAction;
    private SwipeAction armedAction;
    private ValueAnimator motion;
    private VelocityTracker velocity;
    private boolean acceptingTouches;
    private boolean dragging;
    private float downX;
    private float downY;
    private float startX;
    private float startY;
    private float lift;
    private float releaseSpeed;

    public SwipeCardView(Context context, AttributeSet attrs) {
        super(context, attrs);
        ViewConfiguration config = ViewConfiguration.get(context);
        touchSlop = config.getScaledTouchSlop();
        maxVelocity = config.getScaledMaximumFlingVelocity();
        setClipToOutline(true);
        outline.setColor(Color.TRANSPARENT);
        outline.setCornerRadius(dp(24));
        outline.setStroke(dp(1), context.getColor(R.color.stroke));
        setForeground(outline);
        chip.setCornerRadius(dp(12));
    }

    @Override
    protected void onFinishInflate() {
        super.onFinishInflate();
        artwork = findViewById(R.id.swipe_poster);
        caption = findViewById(R.id.swipe_caption);
        badge = findViewById(R.id.swipe_feedback_badge);
        badge.setBackground(chip);
        badge.setCompoundDrawablePadding(dp(8));
        artwork.setScaleX(1.045f);
        artwork.setScaleY(1.045f);
    }

    void setActionListener(Consumer<SwipeAction> listener) {
        this.listener = listener;
    }

    void setMotionListener(MotionListener listener) {
        motionListener = listener;
    }

    void setInputEnabled(boolean enabled) {
        acceptingTouches = enabled;
    }

    void showIncoming(boolean animate, boolean promoted) {
        cancelMotion();
        releaseSpeed = 0f;
        applyPose(0f, 0f, 0f, 1f, 0f, null);
        caption.animate().cancel();
        caption.setAlpha(1f);
        caption.setTranslationY(0);

        if (!animate || !ValueAnimator.areAnimatorsEnabled()) {
            return;
        }

        if (promoted) {
            caption.setAlpha(0f);
            caption.setTranslationY(dp(12));
            caption.animate().alpha(1f).translationY(0).setDuration(205).setInterpolator(SETTLE).start();
        } else {
            applyPose(0f, dp(14), 0f, 0f, 0f, null);
            animatePose(0f, 0f, 0f, 1f, 0f, null, 225, SETTLE, null);
        }
    }

    void settleBack() {
        releaseSpeed = 0f;
        animatePose(0f, 0f, 0f, 1f, 0f, shownAction, 235, SETTLE,
                () -> updateFeedback(null, 0f));
    }

    void flyOut(SwipeAction action, Runnable finished) {
        cancelMotion();
        float distance = getResources().getDisplayMetrics().widthPixels + dp(44);
        float x = switch (action) {
            case DISMISS -> -distance;
            case TO_WATCH -> distance;
            case WATCHED -> clamp(getTranslationX() * 0.40f, -dp(24), dp(24));
        };
        float y = action == SwipeAction.WATCHED
                ? -getBottom() - dp(82) : getTranslationY() - dp(22);
        float rotation = switch (action) {
            case DISMISS -> -17f;
            case TO_WATCH -> 17f;
            case WATCHED -> 0f;
        };
        long duration = releaseSpeed == 0f ? 290
                : Math.round(clamp(350f - releaseSpeed / dp(12), 180f, 300f));
        releaseSpeed = 0f;
        animatePose(x, y, rotation, 0f, 1f, action, duration, RELEASE, finished);
    }

    @SuppressLint("ClickableViewAccessibility") // Labeled arrow buttons provide the same actions.
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!acceptingTouches) {
            return false;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                cancelMotion();
                releaseVelocity();
                velocity = VelocityTracker.obtain();
                velocity.addMovement(event);
                downX = event.getRawX();
                downY = event.getRawY();
                startX = getTranslationX();
                startY = getTranslationY();
                setAlpha(1f);
                dragging = false;
                armedAction = null;
            }
            case MotionEvent.ACTION_MOVE -> {
                if (velocity == null) {
                    return true;
                }
                velocity.addMovement(event);
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                dragging = dragging || Math.hypot(dx, dy) > touchSlop;
                if (dragging) {
                    drag(dx, dy);
                }
            }
            case MotionEvent.ACTION_UP -> release(event);
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                dragging = false;
                armedAction = null;
                releaseVelocity();
                settleBack();
            }
            default -> {}
        }
        return true;
    }

    private void drag(float dx, float dy) {
        SwipeAction action = direction(dx, dy);
        float progress = action == null ? 0f : Math.min(1f, strength(action, dx, dy));
        boolean up = action == SwipeAction.WATCHED;
        float x = startX + dx * (up ? 0.34f : 0.96f);
        float y = startY + dy * (up ? 0.94f : 0.58f);
        float rotation = clamp(x * 17f / Math.max(1, getWidth()), -13f, 13f);
        applyPose(x, y, up ? rotation * 0.3f : rotation, 1f, progress * 0.76f, action);
        if (progress >= 1f && armedAction != action) {
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            armedAction = action;
        } else if (progress < 0.84f) {
            armedAction = null;
        }
    }

    private void release(MotionEvent event) {
        if (velocity == null) {
            return;
        }
        float dx = event.getRawX() - downX;
        float dy = event.getRawY() - downY;
        SwipeAction action = dragging ? direction(dx, dy) : null;
        velocity.addMovement(event);
        velocity.computeCurrentVelocity(1000, maxVelocity);
        float speed = action == null ? 0f : switch (action) {
            case DISMISS -> -velocity.getXVelocity();
            case TO_WATCH -> velocity.getXVelocity();
            case WATCHED -> -velocity.getYVelocity();
        };
        releaseVelocity();
        dragging = false;
        armedAction = null;

        if (action != null && listener != null) {
            float distance = action == SwipeAction.WATCHED ? -dy : Math.abs(dx);
            boolean flick = distance >= dp(24) && speed >= dp(650);
            if (flick || strength(action, dx, dy) >= 1f) {
                releaseSpeed = Math.max(0f, speed);
                listener.accept(action);
                return;
            }
        }
        settleBack();
    }

    private SwipeAction direction(float dx, float dy) {
        if (Math.abs(dx) >= Math.abs(dy)) {
            return dx < 0 ? SwipeAction.DISMISS : SwipeAction.TO_WATCH;
        }
        return dy < 0 ? SwipeAction.WATCHED : null;
    }

    private float strength(SwipeAction action, float dx, float dy) {
        if (action == SwipeAction.WATCHED) {
            return -dy / Math.max(dp(52), getHeight() * 0.15f);
        }
        return Math.abs(dx) / Math.max(dp(52), getWidth() * 0.23f);
    }

    private void animatePose(float x, float y, float rotation, float alpha, float targetLift,
                             SwipeAction action, long duration, TimeInterpolator easing, Runnable finished) {
        cancelMotion();
        if (!ValueAnimator.areAnimatorsEnabled()) {
            applyPose(x, y, rotation, alpha, targetLift, action);
            if (finished != null) {
                finished.run();
            }
            return;
        }
        float x0 = getTranslationX();
        float y0 = getTranslationY();
        float rotation0 = getRotation();
        float alpha0 = getAlpha();
        float lift0 = lift;
        motion = ValueAnimator.ofFloat(0f, 1f);
        motion.setDuration(duration);
        motion.setInterpolator(easing);
        motion.addUpdateListener(frame -> {
            float progress = (float) frame.getAnimatedValue();
            applyPose(lerp(x0, x, progress), lerp(y0, y, progress),
                    lerp(rotation0, rotation, progress), lerp(alpha0, alpha, progress),
                    lerp(lift0, targetLift, progress), action);
        });
        motion.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                motion = null;
                if (finished != null) {
                    finished.run();
                }
            }
        });
        motion.start();
    }

    private void applyPose(float x, float y, float rotation, float alpha, float nextLift,
                           SwipeAction action) {
        setTranslationX(x);
        setTranslationY(y);
        setRotation(rotation);
        setAlpha(alpha);
        lift = nextLift;
        if (artwork != null) {
            if (ValueAnimator.areAnimatorsEnabled()) {
                artwork.setTranslationX(clamp(-x * 0.06f, -dp(6), dp(6)));
                artwork.setTranslationY(clamp(-y * 0.035f, -dp(7), dp(7)));
            } else {
                artwork.setTranslationX(0);
                artwork.setTranslationY(0);
            }
        }
        updateFeedback(action, lift);
        if (motionListener != null) {
            motionListener.onMotion(action, lift);
        }
    }

    private void updateFeedback(SwipeAction action, float progress) {
        if (action != shownAction) {
            shownAction = action;
            int color = getContext().getColor(action == null ? R.color.stroke : action.color);
            outline.setStroke(dp(action == null ? 1 : 2), color);
            if (badge != null) {
                badge.setVisibility(action == null ? GONE : VISIBLE);
                if (action != null) {
                    chip.setColor(getContext().getColor(R.color.ink));
                    chip.setStroke(dp(1), color);
                    badge.setTextColor(color);
                    badge.setCompoundDrawablesRelativeWithIntrinsicBounds(action.icon, 0, 0, 0);
                    badge.setCompoundDrawableTintList(ColorStateList.valueOf(color));
                    badge.setText(action.title);
                }
            }
        }
        if (badge != null && action != null) {
            badge.setAlpha(0.38f + 0.62f * progress);
            badge.setTranslationY(dp(8) * (1f - progress));
        }
    }

    private void cancelMotion() {
        if (motion != null) {
            motion.removeAllListeners();
            motion.cancel();
            motion = null;
        }
    }

    private void releaseVelocity() {
        if (velocity != null) {
            velocity.recycle();
            velocity = null;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        cancelMotion();
        releaseVelocity();
        super.onDetachedFromWindow();
    }

    private static float lerp(float from, float to, float amount) {
        return from + (to - from) * amount;
    }

    private static float clamp(float value, float min, float max) {
        return Math.max(min, Math.min(max, value));
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
