package io.github.nextoppowatch.app;

import android.animation.ValueAnimator;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.ScrollView;

import java.util.function.Supplier;

/** Slides the top tab bar with GPU translation only, avoiding per-frame page relayout. */
final class CollapsingTabs {
    private final View bar;
    private final Supplier<ScrollView> currentPage;
    private final int expandedHeight;
    private final int touchSlop;
    private final int directionThreshold;
    private ValueAnimator animation;
    private int visibleHeight;
    private boolean collapsed;
    private float downX;
    private float downY;
    private float lastY;
    private float travel;
    private boolean vertical;
    private boolean horizontal;

    CollapsingTabs(View bar, Supplier<ScrollView> currentPage, int expandedHeight, boolean collapsed) {
        this.bar = bar;
        this.currentPage = currentPage;
        this.expandedHeight = expandedHeight;
        this.collapsed = collapsed;
        touchSlop = ViewConfiguration.get(bar.getContext()).getScaledTouchSlop();
        directionThreshold = Math.max(touchSlop, WatchStyle.dp(bar.getContext(), 12));
        applyHeight(collapsed ? 0 : expandedHeight);
    }

    boolean isCollapsed() { return collapsed; }

    void reveal() {
        if (collapsed) animate(false);
    }

    void observeTouch(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = event.getRawX();
                downY = event.getRawY();
                lastY = downY;
                travel = 0;
                vertical = false;
                horizontal = false;
                break;
            case MotionEvent.ACTION_MOVE:
                if (horizontal || event.getPointerCount() != 1) return;
                float y = event.getRawY();
                if (vertical) {
                    scrollBy(lastY - y);
                } else {
                    float dx = Math.abs(event.getRawX() - downX);
                    float dy = Math.abs(y - downY);
                    horizontal = dx > touchSlop && dx > 1.3f * dy;
                    vertical = dy > touchSlop && dy > 1.3f * dx;
                    if (vertical) scrollBy(downY - y);
                }
                lastY = y;
                break;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_UP:
                vertical = false;
                horizontal = true;
                travel = 0;
                ScrollView page = currentPage.get();
                if (page != null && page.getScrollY() == 0) reveal();
                break;
            default:
        }
    }

    void scrollBy(float offset) {
        if (offset == 0) return;
        boolean hide = offset > 0;
        if (hide) {
            ScrollView page = currentPage.get();
            if (page != null && page.getScrollY() == 0 && !page.canScrollVertically(1)) {
                travel = 0;
                return;
            }
        }
        if (collapsed == hide) {
            travel = 0;
            return;
        }
        travel = (travel > 0) == hide ? travel + offset : offset;
        if (Math.abs(travel) >= directionThreshold) animate(hide);
    }

    private void animate(boolean hide) {
        collapsed = hide;
        travel = 0;
        if (animation != null) animation.cancel();
        int target = hide ? 0 : expandedHeight;
        if (visibleHeight == target || !bar.isLaidOut()) {
            applyHeight(target);
            return;
        }
        animation = ValueAnimator.ofInt(visibleHeight, target);
        animation.setDuration(170);
        animation.setInterpolator(new DecelerateInterpolator());
        animation.addUpdateListener(frame -> applyHeight((int) frame.getAnimatedValue()));
        animation.start();
    }

    void stop() {
        if (animation != null) {
            animation.cancel();
            animation = null;
        }
        applyHeight(collapsed ? 0 : expandedHeight);
    }

    private void applyHeight(int height) {
        visibleHeight = height;
        bar.setTranslationY(height - expandedHeight);
        int visibility = height == 0 ? View.INVISIBLE : View.VISIBLE;
        if (bar.getVisibility() != visibility) bar.setVisibility(visibility);
    }
}
