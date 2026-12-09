package io.github.nextoppowatch.app;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;

import java.util.function.Consumer;

final class WatchPager extends FrameLayout {
    interface SelectionListener { void onSelected(int index); }

    private final int touchSlop;
    private final int pageGap;
    private final SelectionListener listener;
    private int selected;
    private float startX;
    private float startY;
    private float displacement;
    private boolean dragging;
    private ValueAnimator animation;
    private Consumer<MotionEvent> touchObserver;

    WatchPager(Context context, int initialIndex, int pageGap, SelectionListener listener) {
        super(context);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.listener = listener;
        this.pageGap = pageGap;
        selected = initialIndex;
        setClipChildren(true);
    }

    void addPage(View page) {
        addView(page, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        position(0);
    }

    View selectedPage() {
        return getChildAt(selected);
    }

    void observeTouch(Consumer<MotionEvent> observer) { touchObserver = observer; }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (touchObserver != null) touchObserver.accept(event);
        return super.dispatchTouchEvent(event);
    }

    void select(int index) {
        if (!valid(index) || index == selected) return;
        stopAnimation();
        dragging = false;
        if (Math.abs(index - selected) > 1 || getWidth() == 0) {
            complete(index);
        } else {
            settle(index);
        }
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        stopAnimation();
        dragging = false;
        position(0);
    }

    @Override public boolean onInterceptTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (animation != null) {
                    stopAnimation();
                    position(0);
                }
                dragging = false;
                startX = event.getX();
                startY = event.getY();
                return false;
            case MotionEvent.ACTION_MOVE:
                if (event.getPointerCount() != 1) return false;
                float dx = event.getX() - startX;
                float dy = event.getY() - startY;
                if (Math.abs(dx) > touchSlop && Math.abs(dx) > Math.abs(dy) * 1.3f
                        && valid(neighbor(dx))) {
                    dragging = true;
                    position(dragDistance(dx));
                    return true;
                }
                return false;
            default:
                return false;
        }
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (!dragging) return super.onTouchEvent(event);
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_MOVE:
                position(dragDistance(event.getX() - startX));
                return true;
            case MotionEvent.ACTION_UP:
                int destination = Math.abs(displacement) >= getWidth() * 0.24f
                        ? neighbor(displacement) : selected;
                dragging = false;
                settle(valid(destination) ? destination : selected);
                return true;
            case MotionEvent.ACTION_POINTER_DOWN:
            case MotionEvent.ACTION_CANCEL:
                dragging = false;
                settle(selected);
                return true;
            default:
                return true;
        }
    }

    private float dragDistance(float distance) {
        if (!valid(neighbor(distance))) return distance * 0.2f;
        return Math.max(-pageStride(), Math.min(pageStride(), distance));
    }

    private int pageStride() { return getWidth() + pageGap; }

    private int neighbor(float distance) { return selected + (distance < 0 ? 1 : -1); }

    private boolean valid(int index) { return index >= 0 && index < getChildCount(); }

    private void position(float offset) {
        displacement = offset;
        int width = getWidth();
        for (int i = 0; i < getChildCount(); i++) {
            View page = getChildAt(i);
            float x = (i - selected) * pageStride() + offset;
            boolean visible = i == selected || (width > 0 && Math.abs(x) < width);
            int visibility = visible ? VISIBLE : GONE;
            if (page.getVisibility() != visibility) page.setVisibility(visibility);
            if (visible) page.setTranslationX(x);
        }
    }

    private void settle(int destination) {
        stopAnimation();
        float end = (selected - destination) * pageStride();
        if (displacement == end) {
            complete(destination);
            return;
        }
        ValueAnimator transition = ValueAnimator.ofFloat(displacement, end);
        animation = transition;
        transition.setInterpolator(new DecelerateInterpolator());
        transition.setDuration(170);
        transition.addUpdateListener(value -> position((float) value.getAnimatedValue()));
        transition.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animator) {
                if (animation != animator) return;
                animation = null;
                complete(destination);
            }
        });
        transition.start();
    }

    private void complete(int index) {
        boolean changed = index != selected;
        selected = index;
        position(0);
        if (changed) listener.onSelected(index);
    }

    private void stopAnimation() {
        if (animation == null) return;
        ValueAnimator previous = animation;
        animation = null;
        previous.cancel();
    }

    @Override protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }
}
