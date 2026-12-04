package com.poco.livevoicemail;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.widget.FrameLayout;

/**
 * Floating iOS-26-style Liquid Glass tab dock supporting both crisp taps and
 * Apple-style hold-and-slide interactive capsule scrubbing across tabs.
 */
public class LiquidGlassDockView extends FrameLayout {
    public interface OnDockScrubListener {
        void onScrubStart();
        void onScrubHoverTab(int tabIndex);
        void onScrubEnd(int landedTabIndex);
    }

    private static final long HOLD_ACTIVATION_MS = 115L;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final int touchSlop;
    private final float density;

    private View activePill;
    private View tabBar;
    private View[] tabViews;
    private OnDockScrubListener scrubListener;

    private boolean pointerDown = false;
    private boolean scrubbing = false;
    private long downTimeMs = 0L;
    private float downX = 0f;
    private float downY = 0f;
    private float lastX = 0f;
    private int lastHoverIndex = -1;

    private final Runnable holdActivateRunnable = () -> {
        if (!pointerDown || scrubbing || tabViews == null || tabViews.length == 0 || !isAttachedToWindow()) {
            return;
        }
        cancelChildTouches(lastX, downY);
        startScrub(lastX);
    };

    public LiquidGlassDockView(Context context) {
        this(context, null);
    }

    public LiquidGlassDockView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public LiquidGlassDockView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        this.touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        this.density = context.getResources().getDisplayMetrics().density;
    }

    public void configure(View pill, View bar, View[] tabs, OnDockScrubListener listener) {
        this.activePill = pill;
        this.tabBar = bar;
        this.tabViews = tabs;
        this.scrubListener = listener;
    }

    public boolean isScrubbing() {
        return scrubbing;
    }

    @Override
    protected void onDetachedFromWindow() {
        handler.removeCallbacks(holdActivateRunnable);
        pointerDown = false;
        scrubbing = false;
        super.onDetachedFromWindow();
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent ev) {
        if (tabViews == null || tabViews.length == 0 || activePill == null || tabBar == null) {
            return super.dispatchTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                handler.removeCallbacks(holdActivateRunnable);
                pointerDown = true;
                scrubbing = false;
                downTimeMs = ev.getDownTime();
                downX = ev.getX();
                downY = ev.getY();
                lastX = downX;
                lastHoverIndex = resolveNearestTabIndex(downX);
                handler.postDelayed(holdActivateRunnable, HOLD_ACTIVATION_MS);
                return super.dispatchTouchEvent(ev);

            case MotionEvent.ACTION_MOVE: {
                lastX = ev.getX();
                float dx = ev.getX() - downX;
                float dy = ev.getY() - downY;
                if (!scrubbing) {
                    if (Math.hypot(dx, dy) > touchSlop) {
                        handler.removeCallbacks(holdActivateRunnable);
                        if (Math.abs(dx) > Math.abs(dy) * 1.15f) {
                            cancelChildTouches(ev.getX(), ev.getY());
                            startScrub(ev.getX());
                            updateScrub(ev.getX());
                            return true;
                        }
                    }
                    return super.dispatchTouchEvent(ev);
                }
                updateScrub(ev.getX());
                return true;
            }

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                handler.removeCallbacks(holdActivateRunnable);
                pointerDown = false;
                if (scrubbing) {
                    int landed = resolveNearestTabIndex(ev.getX());
                    scrubbing = false;
                    endScrub(landed);
                    return true;
                }
                return super.dispatchTouchEvent(ev);

            default:
                return super.dispatchTouchEvent(ev);
        }
    }

    private void cancelChildTouches(float x, float y) {
        long now = SystemClock.uptimeMillis();
        MotionEvent cancel = MotionEvent.obtain(downTimeMs, now, MotionEvent.ACTION_CANCEL, x, y, 0);
        try {
            super.dispatchTouchEvent(cancel);
        } finally {
            cancel.recycle();
        }
    }

    private void startScrub(float x) {
        scrubbing = true;
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(true);
        }
        performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
        lastHoverIndex = resolveNearestTabIndex(x);

        activePill.animate().cancel();
        activePill.setVisibility(View.VISIBLE);
        activePill.setAlpha(1f);
        activePill.animate()
                .scaleX(1.09f)
                .scaleY(1.12f)
                .setDuration(150L)
                .setInterpolator(UiMotion.springRelease())
                .start();

        animate().cancel();
        animate()
                .scaleX(1.015f)
                .scaleY(1.02f)
                .setDuration(150L)
                .setInterpolator(UiMotion.springRelease())
                .start();

        if (scrubListener != null) {
            scrubListener.onScrubStart();
        }
        updateScrub(x);
    }

    private void updateScrub(float x) {
        if (activePill == null || tabViews == null || tabViews.length == 0 || tabBar == null) {
            return;
        }
        View first = tabViews[0];
        View last = tabViews[tabViews.length - 1];
        if (first == null || last == null || first.getWidth() <= 0) {
            return;
        }
        float padX = 2f * density;
        float minTx = first.getLeft() + padX;
        float maxTx = last.getLeft() + padX;
        float localBarX = x - getPaddingLeft() - tabBar.getLeft();
        float rawTx = localBarX - activePill.getWidth() * 0.5f;

        float tx;
        if (rawTx < minTx) {
            tx = minTx + (rawTx - minTx) * 0.22f;
        } else if (rawTx > maxTx) {
            tx = maxTx + (rawTx - maxTx) * 0.22f;
        } else {
            tx = rawTx;
        }
        activePill.setTranslationX(tx);

        int hover = resolveNearestTabIndex(x);
        if (hover >= 0 && hover != lastHoverIndex) {
            lastHoverIndex = hover;
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            if (scrubListener != null) {
                scrubListener.onScrubHoverTab(hover);
            }
        }
    }

    private void endScrub(int landedIndex) {
        if (getParent() != null) {
            getParent().requestDisallowInterceptTouchEvent(false);
        }
        animate().cancel();
        animate()
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(260L)
                .setInterpolator(UiMotion.springRelease())
                .start();

        if (scrubListener != null) {
            scrubListener.onScrubEnd(landedIndex);
        } else if (activePill != null && tabViews != null
                && landedIndex >= 0 && landedIndex < tabViews.length) {
            UiMotion.animateDockPillToTab(activePill, tabViews[landedIndex], true);
        }
    }

    private int resolveNearestTabIndex(float x) {
        if (tabViews == null || tabViews.length == 0 || tabBar == null) {
            return 0;
        }
        float localBarX = x - getPaddingLeft() - tabBar.getLeft();
        int bestIdx = 0;
        float bestDist = Float.MAX_VALUE;
        for (int i = 0; i < tabViews.length; i++) {
            View t = tabViews[i];
            if (t == null) {
                continue;
            }
            float center = t.getLeft() + t.getWidth() * 0.5f;
            float dist = Math.abs(localBarX - center);
            if (dist < bestDist) {
                bestDist = dist;
                bestIdx = i;
            }
        }
        return bestIdx;
    }
}
