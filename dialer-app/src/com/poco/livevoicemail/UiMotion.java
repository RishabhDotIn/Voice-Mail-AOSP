package com.poco.livevoicemail;

import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.Locale;

public final class UiMotion {
    private static final DecelerateInterpolator PRESS_INTERP = new DecelerateInterpolator(1.6f);
    private static final OvershootInterpolator RELEASE_INTERP = new OvershootInterpolator(1.6f);
    private static final OvershootInterpolator POP_INTERP = new OvershootInterpolator(1.25f);
    private static final DecelerateInterpolator SMOOTH_INTERP = new DecelerateInterpolator(1.8f);

    private static final ThreadLocal<SimpleDateFormat> TIME_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("h:mm a", Locale.getDefault()));
    private static final ThreadLocal<SimpleDateFormat> WEEKDAY_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("EEEE", Locale.getDefault()));
    private static final ThreadLocal<SimpleDateFormat> DATE_FMT =
            ThreadLocal.withInitial(() -> new SimpleDateFormat("dd/MM/yy", Locale.getDefault()));

    private UiMotion() {}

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
                            .alpha(0.86f)
                            .setDuration(75L)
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
                            .setDuration(220L)
                            .setInterpolator(RELEASE_INTERP)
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
        view.setAlpha(0f);
        view.setScaleX(0.95f);
        view.setScaleY(0.95f);
        view.setTranslationY(-6f * d);
        view.animate()
                .alpha(1f)
                .scaleX(1f)
                .scaleY(1f)
                .translationY(0f)
                .setDuration(220L)
                .setInterpolator(POP_INTERP)
                .start();
    }

    public static void animateTabEnter(View view) {
        if (view == null) {
            return;
        }
        float d = view.getResources().getDisplayMetrics().density;
        view.animate().cancel();
        view.setAlpha(0f);
        view.setTranslationY(8f * d);
        view.setVisibility(View.VISIBLE);
        view.animate()
                .alpha(1f)
                .translationY(0f)
                .setDuration(170L)
                .setInterpolator(SMOOTH_INTERP)
                .start();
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
                        .setDuration(155L)
                        .setInterpolator(SMOOTH_INTERP)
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
            confirmPill.setTranslationX(52f * d);
            confirmPill.setScaleX(0.90f);
            confirmPill.setScaleY(0.90f);
            confirmPill.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .scaleX(1f)
                    .scaleY(1f)
                    .setDuration(240L)
                    .setInterpolator(POP_INTERP)
                    .start();
        } else {
            if (confirmPill.getVisibility() == View.VISIBLE) {
                confirmPill.animate()
                        .alpha(0f)
                        .translationX(40f * d)
                        .setDuration(150L)
                        .setInterpolator(SMOOTH_INTERP)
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
            normalView.setTranslationX(-12f * d);
            normalView.animate()
                    .alpha(1f)
                    .translationX(0f)
                    .setDuration(200L)
                    .setInterpolator(SMOOTH_INTERP)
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
