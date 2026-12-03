package com.poco.livevoicemail;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.Interpolator;
import android.view.animation.PathInterpolator;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public final class UiMotion {
    private static final Interpolator PRESS_INTERP = new PathInterpolator(0.25f, 0.1f, 0.25f, 1.0f);
    private static final Interpolator FLUID_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    private static final Interpolator EXIT_EASE = new PathInterpolator(0.4f, 0.0f, 0.6f, 1.0f);
    private static final Interpolator SPRING_RELEASE = t -> {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        // Lightly damped harmonic spring (normalized so f(1) == 1)
        float raw = (float) (1.0 - Math.exp(-6.8 * t) * Math.cos(10.8 * t));
        float end = (float) (1.0 - Math.exp(-6.8) * Math.cos(10.8));
        return raw / end;
    };
    private static final Interpolator SPRING_DOCK = t -> {
        if (t <= 0f) return 0f;
        if (t >= 1f) return 1f;
        float raw = (float) (1.0 - Math.exp(-6.2 * t) * Math.cos(9.6 * t));
        float end = (float) (1.0 - Math.exp(-6.2) * Math.cos(9.6));
        return raw / end;
    };

    private static final ThreadLocal<SimpleDateFormat> TIME_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("h:mm a", Locale.getDefault()));
    private static final ThreadLocal<SimpleDateFormat> WEEKDAY_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("EEEE", Locale.getDefault()));
    private static final ThreadLocal<SimpleDateFormat> DATE_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("dd/MM/yy", Locale.getDefault()));

    private UiMotion() {}

    public static Interpolator springRelease() {
        return SPRING_RELEASE;
    }

    public static Interpolator fluidEase() {
        return FLUID_EASE;
    }

    public static Interpolator exitEase() {
        return EXIT_EASE;
    }

    public static void attachIosPressSpring(View view) {
        attachIosPressSpring(view, 0.91f, true);
    }

    public static void attachIosPressSpring(View view, float pressedScale, boolean haptic) {
        if (view == null) {
            return;
        }
        view.setOnTouchListener((v, event) -> {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    if (haptic) {
                        v.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                    }
                    v.animate().cancel();
                    v.animate()
                            .scaleX(pressedScale)
                            .scaleY(pressedScale)
                            .alpha(0.84f)
                            .setDuration(64L)
                            .setInterpolator(PRESS_INTERP)
                            .start();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    v.animate().cancel();
                    v.animate()
                            .scaleX(1f)
                            .scaleY(1f)
                            .alpha(1f)
                            .setDuration(310L)
                            .setInterpolator(SPRING_RELEASE)
                            .start();
                    break;
                default:
                    break;
            }
            return false;
        });
    }

    public static void animatePopReveal(View view) {
        if (view == null) {
            return;
        }
        float d = view.getResources().getDisplayMetrics().density;
        view.animate().cancel();
        view.setVisibility(View.VISIBLE);
        view.setAlpha(0f);
        view.setScaleX(0.96f);
        view.setScaleY(0.96f);
        view.setTranslationY(-8f * d);
        view.animate()
                .withLayer()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(265L)
                .setInterpolator(SPRING_RELEASE)
                .start();
    }

    public static void animateVisibility(View view, boolean show) {
        if (view == null) {
            return;
        }
        if (show && view.getVisibility() == View.VISIBLE && view.getAlpha() >= 0.99f) {
            return;
        }
        if (!show && view.getVisibility() != View.VISIBLE) {
            return;
        }
        view.animate().cancel();
        if (show) {
            view.setVisibility(View.VISIBLE);
            view.setAlpha(0f);
            view.setScaleX(0.92f);
            view.setScaleY(0.92f);
            view.animate()
                    .withLayer()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(210L)
                    .setInterpolator(SPRING_RELEASE)
                    .start();
        } else {
            view.animate()
                    .withLayer()
                    .alpha(0f)
                    .scaleX(0.92f)
                    .scaleY(0.92f)
                    .setDuration(140L)
                    .setInterpolator(EXIT_EASE)
                    .withEndAction(() -> {
                        view.setVisibility(View.GONE);
                        view.setAlpha(1f);
                        view.setScaleX(1f);
                        view.setScaleY(1f);
                    })
                    .start();
        }
    }

    public static void animateSheetEnter(View backdrop, View card) {
        if (card == null) {
            return;
        }
        float d = card.getResources().getDisplayMetrics().density;
        if (backdrop != null) {
            backdrop.setAlpha(0f);
        }
        card.setAlpha(0f);
        card.setScaleX(0.90f);
        card.setScaleY(0.90f);
        card.setTranslationY(18f * d);
        card.post(() -> {
            if (backdrop != null) {
                backdrop.animate().alpha(1f).setDuration(200L).setInterpolator(FLUID_EASE).start();
            }
            card.animate()
                    .withLayer()
                    .alpha(1f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .translationY(0f)
                    .setDuration(285L)
                    .setInterpolator(SPRING_RELEASE)
                    .start();
        });
    }

    public static void animateSheetExit(View backdrop, View card, Runnable endAction) {
        if (card == null) {
            if (endAction != null) {
                endAction.run();
            }
            return;
        }
        float d = card.getResources().getDisplayMetrics().density;
        if (backdrop != null) {
            backdrop.animate().cancel();
            backdrop.animate().alpha(0f).setDuration(170L).setInterpolator(EXIT_EASE).start();
        }
        card.animate().cancel();
        card.animate()
                .withLayer()
                .alpha(0f)
                .scaleX(0.92f)
                .scaleY(0.92f)
                .translationY(14f * d)
                .setDuration(175L)
                .setInterpolator(EXIT_EASE)
                .withEndAction(() -> {
                    if (endAction != null) {
                        endAction.run();
                    }
                })
                .start();
    }

    public static void animateTabEnter(View view) {
        animateTabSwitch(null, view, 0);
    }

    /**
     * Smoothly transitions between two tab/segment views using directional horizontal glide
     * plus alpha crossfade without leaving flickering visibility state on rapid taps.
     */
    public static void animateTabSwitch(View outView, View inView, int direction) {
        if (inView == null) {
            return;
        }
        float d = inView.getResources().getDisplayMetrics().density;
        float slidePx = (direction == 0 ? 0f : (direction > 0 ? 24f * d : -24f * d));
        float liftPx = (direction == 0 ? 10f * d : 0f);

        if (outView != null && outView != inView && outView.getVisibility() == View.VISIBLE) {
            final View exiting = outView;
            exiting.animate().cancel();
            exiting.animate()
                    .withLayer()
                    .alpha(0f)
                    .translationX(-slidePx * 0.45f)
                    .scaleX(0.988f)
                    .scaleY(0.988f)
                    .setDuration(155L)
                    .setInterpolator(EXIT_EASE)
                    .setListener(new AnimatorListenerAdapter() {
                        @Override
                        public void onAnimationEnd(Animator animation) {
                            exiting.setVisibility(View.GONE);
                            exiting.setAlpha(1f);
                            exiting.setTranslationX(0f);
                            exiting.setScaleX(1f);
                            exiting.setScaleY(1f);
                            exiting.animate().setListener(null);
                        }

                        @Override
                        public void onAnimationCancel(Animator animation) {
                            exiting.setAlpha(1f);
                            exiting.setTranslationX(0f);
                            exiting.setScaleX(1f);
                            exiting.setScaleY(1f);
                            exiting.animate().setListener(null);
                        }
                    })
                    .start();
        }

        inView.animate().cancel();
        inView.animate().setListener(null);
        inView.setVisibility(View.VISIBLE);
        inView.setAlpha(0f);
        inView.setTranslationX(slidePx);
        inView.setTranslationY(liftPx);
        inView.setScaleX(0.988f);
        inView.setScaleY(0.988f);
        inView.animate()
                .withLayer()
                .alpha(1f)
                .translationX(0f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(265L)
                .setInterpolator(FLUID_EASE)
                .start();
    }

    /**
     * Glides the Liquid Glass active indicator capsule smoothly onto a target dock or segment slot.
     */
    public static void animateDockPillToTab(View indicator, View targetTab, boolean animate) {
        if (indicator == null || targetTab == null) {
            return;
        }
        Runnable applyPosition = () -> {
            int tw = targetTab.getWidth();
            int th = targetTab.getHeight();
            if (tw <= 0 || th <= 0) {
                return;
            }
            float d = indicator.getResources().getDisplayMetrics().density;
            int padX = Math.round(2f * d);
            int targetW = Math.max(1, tw - padX * 2);
            int targetH = Math.max(1, th - Math.round(2f * d));
            ViewGroup.LayoutParams lp = indicator.getLayoutParams();
            if (lp != null && (lp.width != targetW || lp.height != targetH)) {
                lp.width = targetW;
                lp.height = targetH;
                indicator.setLayoutParams(lp);
            }
            float targetX = targetTab.getLeft() + padX;
            indicator.animate().cancel();
            indicator.setVisibility(View.VISIBLE);
            if (!animate || indicator.getAlpha() < 0.05f) {
                indicator.setAlpha(1f);
                indicator.setScaleX(1f);
                indicator.setScaleY(1f);
                indicator.setTranslationX(targetX);
                return;
            }
            indicator.setScaleX(1.06f);
            indicator.setScaleY(0.94f);
            indicator.animate()
                    .translationX(targetX)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(360L)
                    .setInterpolator(SPRING_DOCK)
                    .start();
        };
        if (targetTab.getWidth() > 0) {
            applyPosition.run();
        } else {
            targetTab.post(applyPosition);
        }
    }

    public static void animateSlideSwapRight(View normalView, View confirmPill,
                                             boolean showConfirm, boolean animate) {
        if (normalView == null || confirmPill == null) {
            return;
        }
        normalView.animate().cancel();
        confirmPill.animate().cancel();
        if (!animate) {
            normalView.setAlpha(1f);
            normalView.setTranslationX(0f);
            normalView.setVisibility(showConfirm ? View.GONE : View.VISIBLE);

            confirmPill.setAlpha(1f);
            confirmPill.setTranslationX(0f);
            confirmPill.setScaleX(1f);
            confirmPill.setScaleY(1f);
            confirmPill.setVisibility(showConfirm ? View.VISIBLE : View.GONE);
            return;
        }

        float d = confirmPill.getResources().getDisplayMetrics().density;
        if (showConfirm) {
            if (normalView.getVisibility() == View.VISIBLE) {
                normalView.animate()
                        .alpha(0f)
                        .translationX(-18f * d)
                        .setDuration(140L)
                        .setInterpolator(EXIT_EASE)
                        .withEndAction(() -> {
                            normalView.setVisibility(View.GONE);
                            normalView.setAlpha(1f);
                            normalView.setTranslationX(0f);
                        }).start();
            } else {
                normalView.setVisibility(View.GONE);
            }
            confirmPill.setVisibility(View.VISIBLE);
            confirmPill.setAlpha(0f);
            confirmPill.setTranslationX(48f * d);
            confirmPill.setScaleX(0.90f);
            confirmPill.setScaleY(0.90f);
            confirmPill.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(290L)
                    .setInterpolator(SPRING_RELEASE)
                    .start();
        } else {
            if (confirmPill.getVisibility() == View.VISIBLE) {
                confirmPill.animate()
                        .alpha(0f)
                        .translationX(36f * d)
                        .setDuration(145L)
                        .setInterpolator(EXIT_EASE)
                        .withEndAction(() -> {
                            confirmPill.setVisibility(View.GONE);
                            confirmPill.setAlpha(1f);
                            confirmPill.setTranslationX(0f);
                            confirmPill.setScaleX(1f);
                            confirmPill.setScaleY(1f);
                        }).start();
            } else {
                confirmPill.setVisibility(View.GONE);
            }
            normalView.setVisibility(View.VISIBLE);
            normalView.setAlpha(0f);
            normalView.setTranslationX(-10f * d);
            normalView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(220L)
                    .setInterpolator(FLUID_EASE)
                    .start();
        }
    }

    public static String formatDurationClock(int totalSec) {
        int clamped = Math.max(0, totalSec);
        int mins = clamped / 60;
        int secs = clamped % 60;
        return String.format(Locale.US, "%02d:%02d", mins, secs);
    }

    public static String formatIosRelativeTime(long timestampMs) {
        if (timestampMs <= 0L) {
            return "";
        }
        Calendar now = Calendar.getInstance();
        Calendar target = Calendar.getInstance();
        target.setTimeInMillis(timestampMs);

        if (now.get(Calendar.YEAR) == target.get(Calendar.YEAR)
                && now.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)) {
            return TIME_FMT.get().format(new Date(timestampMs));
        }
        Calendar yesterday = (Calendar) now.clone();
        yesterday.add(Calendar.DAY_OF_YEAR, -1);
        if (yesterday.get(Calendar.YEAR) == target.get(Calendar.YEAR)
                && yesterday.get(Calendar.DAY_OF_YEAR) == target.get(Calendar.DAY_OF_YEAR)) {
            return "Yesterday";
        }
        long diffDays = (now.getTimeInMillis() - timestampMs) / 86_400_000L;
        if (diffDays >= 0 && diffDays < 6) {
            return WEEKDAY_FMT.get().format(new Date(timestampMs));
        }
        return DATE_FMT.get().format(new Date(timestampMs));
    }
}
