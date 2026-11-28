package com.poco.livevoicemail;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.TextView;

/**
 * Floating incoming-call overlay banner:
 * - Unfolds smoothly downward from top edge
 * - Swipe down -> stretches smoothly and expands directly into full-screen InCallActivity
 * - Swipe up -> slides into notification shade & silences ringer/vibration
 * - Single tap on body does nothing; >=2 taps animates up/down chevron guide
 */
public final class CallOverlayBanner {
    private static final OvershootInterpolator SNAP_SPRING = new OvershootInterpolator(1.05f);
    private static final PathInterpolator MORPH_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(1.6f);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private View overlayView;
    private View bannerCard;
    private WindowManager.LayoutParams windowLp;
    private int baseWindowY;
    private float density = 3f;

    private TextView tvCaller;
    private TextView tvSub;
    private String baseSubtitle = "cellular call";

    private View swipeGuide;
    private TextView arrowUp;
    private TextView arrowDown;
    private ObjectAnimator upArrowAnim;
    private ObjectAnimator downArrowAnim;
    private ValueAnimator windowYAnim;

    private int tapCount = 0;
    private long lastTapMs = 0L;
    private boolean dismissing = false;
    private final Runnable hideGuideRunnable = this::hideSwipeGuide;

    private final class BannerDragContainer extends FrameLayout {
        private final int touchSlop;
        private float downX;
        private float downY;
        private boolean dragging;

        BannerDragContainer(Context context) {
            super(context);
            touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent ev) {
            if (dismissing) {
                return false;
            }
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = ev.getRawX();
                    downY = ev.getRawY();
                    dragging = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getRawY() - downY;
                    float dx = ev.getRawX() - downX;
                    if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.15f) {
                        dragging = true;
                        cancelWindowYAnim();
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return false;
                default:
                    return false;
            }
        }

        @Override
        public boolean onTouchEvent(MotionEvent ev) {
            if (!dragging || dismissing) {
                return super.onTouchEvent(ev);
            }
            float dy = ev.getRawY() - downY;
            switch (ev.getActionMasked()) {
                case MotionEvent.ACTION_MOVE: {
                    float maxShift = 120f * density;
                    float clamped = Math.max(-maxShift, Math.min(maxShift, dy * 0.82f));
                    updateWindowY(baseWindowY + Math.round(clamped));

                    if (bannerCard != null) {
                        if (dy > 0f) {
                            float stretch = Math.min(1f, dy / (95f * density));
                            bannerCard.setScaleX(1f + stretch * 0.035f);
                            bannerCard.setScaleY(1f + stretch * 0.085f);
                            setAlpha(1f);
                        } else {
                            bannerCard.setScaleX(1f);
                            bannerCard.setScaleY(1f);
                            float fade = Math.max(0.45f, 1f - Math.max(0f, Math.abs(clamped) - 32f * density) / (90f * density));
                            setAlpha(fade);
                        }
                    }

                    if (tvSub != null) {
                        if (dy >= 30f * density) {
                            tvSub.setText("↓ Release to expand");
                        } else if (dy <= -30f * density) {
                            tvSub.setText("↑ Release to Hide & Silence");
                        } else {
                            tvSub.setText(baseSubtitle);
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    dragging = false;
                    if (dy >= 44f * density) {
                        performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                        animateExpandToFullScreen();
                    } else if (dy <= -46f * density) {
                        performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                        animateSwipeUpAndSilence();
                    } else {
                        snapWindowBack();
                    }
                    return true;
                }
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    snapWindowBack();
                    return true;
                default:
                    return true;
            }
        }
    }

    public void show(Context serviceContext, String callerTitle, String subtitle) {
        if (serviceContext == null || !Settings.canDrawOverlays(serviceContext)) {
            return;
        }
        if (overlayView != null) {
            update(callerTitle, subtitle);
            return;
        }
        try {
            Context winCtx;
            try {
                winCtx = serviceContext.createWindowContext(
                        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY, null);
            } catch (Throwable ignored) {
                winCtx = serviceContext;
            }
            windowManager = winCtx.getSystemService(WindowManager.class);
            if (windowManager == null) {
                return;
            }
            density = winCtx.getResources().getDisplayMetrics().density;
            dismissing = false;

            BannerDragContainer container = new BannerDragContainer(winCtx);
            View content = LayoutInflater.from(winCtx).inflate(R.layout.overlay_incoming_banner, container, true);

            bannerCard = content.findViewById(R.id.banner_card);
            tvCaller = content.findViewById(R.id.tv_banner_caller);
            tvSub = content.findViewById(R.id.tv_banner_sub);
            swipeGuide = content.findViewById(R.id.banner_swipe_guide);
            arrowUp = content.findViewById(R.id.tv_guide_up_arrow);
            arrowDown = content.findViewById(R.id.tv_guide_down_arrow);
            tapCount = 0;
            lastTapMs = 0L;
            update(callerTitle, subtitle);

            View btnVm = content.findViewById(R.id.btn_banner_voicemail);
            View btnDecline = content.findViewById(R.id.btn_banner_decline);
            View btnAccept = content.findViewById(R.id.btn_banner_accept);

            UiMotion.attachIosPressSpring(btnVm, 0.90f, true);
            UiMotion.attachIosPressSpring(btnDecline, 0.90f, true);
            UiMotion.attachIosPressSpring(btnAccept, 0.90f, true);

            CallSessionManager mgr = CallSessionManager.getInstance();
            bannerCard.setOnClickListener(v -> onBannerBodyTapped(bannerCard));
            btnVm.setOnClickListener(v -> {
                dismiss();
                mgr.takeMessage();
            });
            btnDecline.setOnClickListener(v -> {
                dismiss();
                mgr.declineOrDisconnect();
            });
            btnAccept.setOnClickListener(v -> {
                dismiss();
                mgr.answerNormally();
                mgr.launchInCallUi(false);
            });

            int topInset = 0;
            try {
                topInset = windowManager.getCurrentWindowMetrics()
                        .getWindowInsets()
                        .getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())
                        .top;
            } catch (Throwable ignored) {
            }

            baseWindowY = topInset + Math.round(4f * density);
            windowLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                            | WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED,
                    PixelFormat.TRANSLUCENT
            );
            windowLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            windowLp.y = baseWindowY;

            container.setAlpha(0f);
            container.setScaleX(0.80f);
            container.setScaleY(0.72f);
            container.setTranslationY(-34f * density);
            windowManager.addView(container, windowLp);
            overlayView = container;

            container.post(() -> {
                container.setPivotX(container.getWidth() * 0.5f);
                container.setPivotY(0f);
                container.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(320L)
                        .setInterpolator(MORPH_EASE)
                        .start();
            });
        } catch (Throwable ignored) {
            overlayView = null;
            bannerCard = null;
            windowLp = null;
        }
    }

    private void onBannerBodyTapped(View card) {
        long now = SystemClock.elapsedRealtime();
        if (now - lastTapMs > 2400L) {
            tapCount = 1;
        } else {
            tapCount++;
        }
        lastTapMs = now;

        if (tapCount >= 2) {
            if (card != null) {
                card.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                card.animate().cancel();
                card.setTranslationY(0f);
                card.animate().translationY(4f * density).setDuration(80L)
                        .withEndAction(() -> card.animate().translationY(-3f * density).setDuration(80L)
                                .withEndAction(() -> card.animate().translationY(0f).setDuration(110L).start())
                                .start())
                        .start();
            }
            showSwipeGuide();
        }
    }

    private void showSwipeGuide() {
        if (swipeGuide == null) {
            return;
        }
        handler.removeCallbacks(hideGuideRunnable);
        if (swipeGuide.getVisibility() != View.VISIBLE) {
            swipeGuide.setVisibility(View.VISIBLE);
            UiMotion.animatePopReveal(swipeGuide);
        }
        startArrowBounce();
        handler.postDelayed(hideGuideRunnable, 3800L);
    }

    private void hideSwipeGuide() {
        stopArrowBounce();
        if (swipeGuide != null && swipeGuide.getVisibility() == View.VISIBLE) {
            swipeGuide.animate()
                    .alpha(0f)
                    .scaleY(0.92f)
                    .setDuration(170L)
                    .setInterpolator(EASE_OUT)
                    .withEndAction(() -> {
                        if (swipeGuide != null) {
                            swipeGuide.setVisibility(View.GONE);
                            swipeGuide.setAlpha(1f);
                            swipeGuide.setScaleY(1f);
                        }
                    }).start();
        }
    }

    private void startArrowBounce() {
        stopArrowBounce();
        if (arrowUp != null) {
            upArrowAnim = ObjectAnimator.ofFloat(arrowUp, "translationY", 0f, -3.5f * density, 0f);
            upArrowAnim.setDuration(750L);
            upArrowAnim.setRepeatCount(ValueAnimator.INFINITE);
            upArrowAnim.start();
        }
        if (arrowDown != null) {
            downArrowAnim = ObjectAnimator.ofFloat(arrowDown, "translationY", 0f, 3.5f * density, 0f);
            downArrowAnim.setDuration(750L);
            downArrowAnim.setRepeatCount(ValueAnimator.INFINITE);
            downArrowAnim.start();
        }
    }

    private void stopArrowBounce() {
        if (upArrowAnim != null) {
            upArrowAnim.cancel();
            upArrowAnim = null;
        }
        if (downArrowAnim != null) {
            downArrowAnim.cancel();
            downArrowAnim = null;
        }
        if (arrowUp != null) {
            arrowUp.setTranslationY(0f);
        }
        if (arrowDown != null) {
            arrowDown.setTranslationY(0f);
        }
    }

    private void updateWindowY(int y) {
        if (overlayView != null && windowManager != null && windowLp != null) {
            windowLp.y = y;
            try {
                windowManager.updateViewLayout(overlayView, windowLp);
            } catch (Throwable ignored) {
            }
        }
    }

    private void cancelWindowYAnim() {
        if (windowYAnim != null) {
            windowYAnim.cancel();
            windowYAnim = null;
        }
    }

    private void snapWindowBack() {
        if (tvSub != null) {
            tvSub.setText(baseSubtitle);
        }
        if (overlayView != null) {
            overlayView.animate().alpha(1f).setDuration(160L).start();
        }
        if (bannerCard != null) {
            bannerCard.animate().scaleX(1f).scaleY(1f).setDuration(220L).setInterpolator(SNAP_SPRING).start();
        }
        if (windowLp == null) {
            return;
        }
        cancelWindowYAnim();
        windowYAnim = ValueAnimator.ofInt(windowLp.y, baseWindowY);
        windowYAnim.setDuration(230L);
        windowYAnim.setInterpolator(SNAP_SPRING);
        windowYAnim.addUpdateListener(anim -> updateWindowY((int) anim.getAnimatedValue()));
        windowYAnim.start();
    }

    /**
     * Morph-expands the floating pill cleanly while InCallActivity blooms from top-center underneath.
     */
    private void animateExpandToFullScreen() {
        dismissing = true;
        cancelWindowYAnim();
        CallSessionManager.getInstance().launchInCallUi(true);

        View view = overlayView;
        if (view == null || windowLp == null) {
            dismiss();
            return;
        }
        int startY = windowLp.y;
        int endY = baseWindowY + Math.round(28f * density);
        windowYAnim = ValueAnimator.ofInt(startY, endY);
        windowYAnim.setDuration(210L);
        windowYAnim.setInterpolator(MORPH_EASE);
        windowYAnim.addUpdateListener(anim -> updateWindowY((int) anim.getAnimatedValue()));

        if (bannerCard != null) {
            bannerCard.setPivotX(bannerCard.getWidth() * 0.5f);
            bannerCard.setPivotY(0f);
            bannerCard.animate()
                    .scaleX(1.06f)
                    .scaleY(1.24f)
                    .setDuration(210L)
                    .setInterpolator(MORPH_EASE)
                    .start();
        }
        view.animate()
                .alpha(0f)
                .setStartDelay(45L)
                .setDuration(175L)
                .setInterpolator(EASE_OUT)
                .start();

        windowYAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                dismiss();
            }
        });
        windowYAnim.start();
    }

    private void animateSwipeUpAndSilence() {
        dismissing = true;
        cancelWindowYAnim();
        View view = overlayView;
        if (view == null || windowLp == null) {
            dismiss();
            CallSessionManager.getInstance().silenceRingerAndMinimizeToNotification();
            return;
        }
        int startY = windowLp.y;
        int endY = baseWindowY - Math.round(135f * density);
        windowYAnim = ValueAnimator.ofInt(startY, endY);
        windowYAnim.setDuration(165L);
        windowYAnim.setInterpolator(EASE_OUT);
        windowYAnim.addUpdateListener(anim -> updateWindowY((int) anim.getAnimatedValue()));
        view.animate().alpha(0f).scaleX(0.90f).scaleY(0.86f).setDuration(155L).setInterpolator(EASE_OUT).start();
        windowYAnim.addListener(new AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(Animator animation) {
                dismiss();
                CallSessionManager.getInstance().silenceRingerAndMinimizeToNotification();
            }
        });
        windowYAnim.start();
    }

    public void update(String callerTitle, String subtitle) {
        baseSubtitle = (subtitle != null && !subtitle.isEmpty()) ? subtitle : "cellular call";
        if (tvCaller != null) {
            tvCaller.setText(callerTitle != null && !callerTitle.isEmpty() ? callerTitle : "Unknown Caller");
        }
        if (tvSub != null) {
            tvSub.setText(baseSubtitle);
        }
    }

    public void dismiss() {
        handler.removeCallbacks(hideGuideRunnable);
        cancelWindowYAnim();
        stopArrowBounce();
        dismissing = false;
        View view = overlayView;
        overlayView = null;
        bannerCard = null;
        windowLp = null;
        tvCaller = null;
        tvSub = null;
        swipeGuide = null;
        arrowUp = null;
        arrowDown = null;
        if (view != null && windowManager != null) {
            view.animate().cancel();
            try {
                windowManager.removeViewImmediate(view);
            } catch (Throwable ignored) {
            }
        }
    }
}
