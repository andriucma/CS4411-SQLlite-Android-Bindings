package com.cs4411.medialist;

import android.animation.ObjectAnimator;
import android.animation.PropertyValuesHolder;
import android.animation.ValueAnimator;
import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Rect;
import android.os.Bundle;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewTreeObserver;
import android.view.accessibility.AccessibilityManager;
import android.view.accessibility.AccessibilityNodeInfo;
import android.view.animation.AlphaAnimation;
import android.view.animation.Animation;
import android.view.animation.AnimationSet;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.TranslateAnimation;
import android.widget.ViewAnimator;

import java.util.function.IntConsumer;

public final class FeaturedCarousel extends ViewAnimator {
    private static final long DISPLAY_TIME_MS = 7_000;
    private static final long TRANSITION_TIME_MS = 320;
    private static final long ARTWORK_MOTION_TIME_MS = 1_500;
    private static final float ARTWORK_SCALE = 1.05f;

    private final Rect visibleBounds = new Rect();
    private final Runnable timedAdvance = this::advanceOnTimer;
    private final ViewTreeObserver.OnScrollChangedListener scrollListener = this::updateTimer;
    private final ViewTreeObserver.OnGlobalFocusChangeListener focusListener =
            (oldFocus, newFocus) -> updateTimer();
    private final AccessibilityManager.TouchExplorationStateChangeListener explorationListener =
            enabled -> updateTimer();
    private final AccessibilityManager accessibility;
    private final int touchSlop;
    private final int swipeDistance;

    private IntConsumer pageChanged;
    private ObjectAnimator artworkMotion;
    private boolean timerScheduled;
    private boolean touching;
    private boolean dragging;
    private float downX;
    private float downY;

    public FeaturedCarousel(Context context, AttributeSet attrs) {
        super(context, attrs);
        accessibility = context.getSystemService(AccessibilityManager.class);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        swipeDistance = dp(38);
    }

    void startAt(int initialPage, IntConsumer onPageChanged) {
        pageChanged = onPageChanged;
        if (getChildCount() < 2) {
            return;
        }

        setDisplayedChild(Math.floorMod(initialPage, getChildCount()));
        updateTimer();
    }

    @Override
    public void onInitializeAccessibilityNodeInfo(AccessibilityNodeInfo info) {
        super.onInitializeAccessibilityNodeInfo(info);
        if (pageChanged != null && getChildCount() > 1) {
            info.setScrollable(true);
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD,
                    getResources().getText(R.string.previous_featured)));
            info.addAction(new AccessibilityNodeInfo.AccessibilityAction(
                    AccessibilityNodeInfo.ACTION_SCROLL_FORWARD,
                    getResources().getText(R.string.next_featured)));
        }
    }

    @Override
    public boolean performAccessibilityAction(int action, Bundle arguments) {
        if (pageChanged != null && getChildCount() > 1) {
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_FORWARD) {
                step(1);
                return true;
            }
            if (action == AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD) {
                step(-1);
                return true;
            }
        }
        return super.performAccessibilityAction(action, arguments);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scrollListener);
        getViewTreeObserver().addOnGlobalFocusChangeListener(focusListener);
        accessibility.addTouchExplorationStateChangeListener(explorationListener);
        updateTimer();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopTimer();
        getViewTreeObserver().removeOnScrollChangedListener(scrollListener);
        getViewTreeObserver().removeOnGlobalFocusChangeListener(focusListener);
        accessibility.removeTouchExplorationStateChangeListener(explorationListener);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        updateTimer();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        updateTimer();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        updateTimer();
    }

    private boolean motionEnabled() {
        return ValueAnimator.areAnimatorsEnabled() && !accessibility.isTouchExplorationEnabled();
    }

    private boolean canAutoAdvance() {
        return pageChanged != null && getChildCount() > 1 && !touching
                && isShown() && getWindowVisibility() == VISIBLE
                && hasWindowFocus() && !hasFocus() && motionEnabled()
                && getLocalVisibleRect(visibleBounds)
                && visibleBounds.height() * 4 >= getHeight() * 3;
    }

    private void updateTimer() {
        if (!canAutoAdvance()) {
            stopTimer();
        } else if (!timerScheduled) {
            timerScheduled = true;
            startArtworkMotion();
            postDelayed(timedAdvance, DISPLAY_TIME_MS);
        }
    }

    private void stopTimer() {
        if (timerScheduled) {
            removeCallbacks(timedAdvance);
            timerScheduled = false;
        }
        if (artworkMotion != null) {
            artworkMotion.cancel();
            artworkMotion = null;
        }
    }

    private void advanceOnTimer() {
        timerScheduled = false;
        if (canAutoAdvance()) {
            step(1);
        }
    }

    private void step(int direction) {
        if (getChildCount() < 2) {
            return;
        }
        stopTimer();
        cancelDrag();
        for (int index = 0; index < getChildCount(); index++) {
            View page = getChildAt(index);
            page.clearAnimation();
            View artwork = page.findViewById(R.id.hero_art);
            artwork.setScaleX(1f);
            artwork.setScaleY(1f);
        }
        if (motionEnabled()) {
            int physicalDirection = getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -direction : direction;
            setInAnimation(enterAnimation(physicalDirection));
            AlphaAnimation exit = new AlphaAnimation(1f, 0f);
            exit.setDuration(TRANSITION_TIME_MS);
            setOutAnimation(exit);
        } else {
            setInAnimation(null);
            setOutAnimation(null);
        }
        setDisplayedChild(Math.floorMod(getDisplayedChild() + direction, getChildCount()));
        pageChanged.accept(getDisplayedChild());
        updateTimer();
    }

    private Animation enterAnimation(int direction) {
        AnimationSet animation = new AnimationSet(true);
        animation.addAnimation(new AlphaAnimation(0f, 1f));
        animation.addAnimation(new TranslateAnimation(
                Animation.RELATIVE_TO_SELF, direction * 0.04f, Animation.RELATIVE_TO_SELF, 0,
                Animation.ABSOLUTE, 0, Animation.ABSOLUTE, 0));
        animation.setInterpolator(new DecelerateInterpolator());
        animation.setDuration(TRANSITION_TIME_MS);
        return animation;
    }

    private void startArtworkMotion() {
        View artwork = getCurrentView().findViewById(R.id.hero_art);
        if (artwork.getScaleX() >= ARTWORK_SCALE) {
            return;
        }
        artworkMotion = ObjectAnimator.ofPropertyValuesHolder(artwork,
                PropertyValuesHolder.ofFloat(View.SCALE_X, artwork.getScaleX(), ARTWORK_SCALE),
                PropertyValuesHolder.ofFloat(View.SCALE_Y, artwork.getScaleY(), ARTWORK_SCALE));
        artworkMotion.setDuration(ARTWORK_MOTION_TIME_MS);
        artworkMotion.setInterpolator(new DecelerateInterpolator());
        artworkMotion.start();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            touching = true;
            downX = event.getX();
            downY = event.getY();
            stopTimer();
        }
        boolean handled = super.dispatchTouchEvent(event);
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            touching = false;
            updateTimer();
        }
        return handled;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            return startDragIfHorizontal(event);
        }
        return false;
    }

    private boolean startDragIfHorizontal(MotionEvent event) {
        if (getChildCount() < 2 || event.getPointerCount() != 1) {
            return false;
        }
        float dx = Math.abs(event.getX() - downX);
        float dy = Math.abs(event.getY() - downY);
        if (dx > touchSlop && dx > dy * 1.3f) {
            dragging = true;
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        return dragging;
    }

    @SuppressLint("ClickableViewAccessibility") // Screen readers get explicit scroll actions.
    @Override
    public boolean onTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE -> {
                if ((dragging || startDragIfHorizontal(event)) && motionEnabled()) {
                    float travel = (event.getX() - downX) * 0.12f;
                    getCurrentView().setTranslationX(Math.max(-dp(24), Math.min(dp(24), travel)));
                }
            }
            case MotionEvent.ACTION_UP -> {
                float travel = event.getX() - downX;
                if (dragging && Math.abs(travel) >= swipeDistance) {
                    int direction = travel < 0 ? 1 : -1;
                    step(getLayoutDirection() == LAYOUT_DIRECTION_RTL ? -direction : direction);
                } else {
                    cancelDrag();
                }
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> cancelDrag();
            default -> {}
        }
        return true;
    }

    private void cancelDrag() {
        if (dragging && getCurrentView() != null) {
            getCurrentView().setTranslationX(0);
        }
        dragging = false;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
