package com.poco.livevoicemail;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.ComponentCallbacks;
import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.Settings;
import android.telecom.CallAudioState;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.LayoutInflater;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.WindowMetrics;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

/**
 * Floating call overlay banner:
 * - Unfolds smoothly downward from top edge and stays compact/centered in landscape
 * - Adapts live on device rotation and display cutout / status-bar changes
 * - Accepting from banner answers in-place into a compact ongoing call pill (Speaker / End)
 * - Swipe down (or single-tap connected banner) expands smoothly into portrait InCallActivity
 * - Swipe up tucks quietly into the notification shade (silencing ringer when incoming)
 */
public final class CallOverlayBanner {
    private static final OvershootInterpolator SNAP_SPRING = new OvershootInterpolator(1.05f);
    private static final PathInterpolator MORPH_EASE = new PathInterpolator(0.22f, 1.0f, 0.36f, 1.0f);
    private static final DecelerateInterpolator EASE_OUT = new DecelerateInterpolator(1.6f);

    private final Handler handler = new Handler(Looper.getMainLooper());
    private WindowManager windowManager;
    private Context configContext;
    private ComponentCallbacks configCallback;
    private View overlayView;
    private View bannerCard;
    private WindowManager.LayoutParams windowLp;
    private int baseWindowY;
    private int lastScreenW = -1;
    private int lastScreenH = -1;
    private float density = 3f;

    private TextView tvCaller;
    private TextView tvSub;
    private TextView tvAvatar;
    private ImageView ivAvatar;
    private View ringActionsGroup;
    private View connectedActionsGroup;
    private FrameLayout btnBannerSpeaker;
    private ImageView icBannerSpeaker;
    private TextView tvGuideUpLabel;
    private String baseSubtitle = "cellular call";
    private String currentPhotoUri = "";

    private View swipeGuide;
    private TextView arrowUp;
    private TextView arrowDown;
    private ObjectAnimator upArrowAnim;
    private ObjectAnimator downArrowAnim;
    private ValueAnimator windowYAnim;

    private int tapCount = 0;
    private long lastTapMs = 0L;
    private boolean connectedMode = false;
    private boolean dragActive = false;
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
                    dragActive = false;
                    return false;
                case MotionEvent.ACTION_MOVE: {
                    float dy = ev.getRawY() - downY;
                    float dx = ev.getRawX() - downX;
                    if (Math.abs(dy) > touchSlop && Math.abs(dy) > Math.abs(dx) * 1.15f) {
                        dragging = true;
                        dragActive = true;
                        cancelWindowYAnim();
                        return true;
                    }
                    return false;
                }
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    dragActive = false;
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
                            tvSub.setText(connectedMode
                                    ? "↑ Release to Hide Banner"
                                    : "↑ Release to Hide & Silence");
                        } else {
                            tvSub.setText(baseSubtitle);
                        }
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP: {
                    dragging = false;
                    dragActive = false;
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
                    dragActive = false;
                    snapWindowBack();
                    return true;
                default:
                    return true;
            }
        }
    }

    public boolean isShowing() {
        return overlayView != null && !dismissing;
    }

    public boolean isConnectedMode() {
        return connectedMode;
    }

    public void show(Context serviceContext, String callerTitle, String subtitle) {
        show(serviceContext, callerTitle, subtitle, "");
    }

    public void show(Context serviceContext, String callerTitle, String subtitle, String photoUri) {
        if (serviceContext == null || !Settings.canDrawOverlays(serviceContext)) {
            return;
        }
        if (overlayView != null) {
            connectedMode = false;
            applyModeControlsVisibility(false);
            update(callerTitle, subtitle, photoUri);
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
            connectedMode = false;
            dragActive = false;
            lastScreenW = -1;
            lastScreenH = -1;

            BannerDragContainer container = new BannerDragContainer(winCtx);
            View content = LayoutInflater.from(winCtx).inflate(R.layout.overlay_incoming_banner, container, true);

            bannerCard = content.findViewById(R.id.banner_card);
            tvCaller = content.findViewById(R.id.tv_banner_caller);
            tvSub = content.findViewById(R.id.tv_banner_sub);
            tvAvatar = content.findViewById(R.id.tv_banner_avatar);
            ivAvatar = content.findViewById(R.id.iv_banner_avatar);
            ringActionsGroup = content.findViewById(R.id.banner_ring_actions);
            connectedActionsGroup = content.findViewById(R.id.banner_connected_actions);
            btnBannerSpeaker = content.findViewById(R.id.btn_banner_speaker);
            icBannerSpeaker = content.findViewById(R.id.ic_banner_speaker);
            tvGuideUpLabel = content.findViewById(R.id.tv_guide_up_label);
            swipeGuide = content.findViewById(R.id.banner_swipe_guide);
            arrowUp = content.findViewById(R.id.tv_guide_up_arrow);
            arrowDown = content.findViewById(R.id.tv_guide_down_arrow);
            tapCount = 0;
            lastTapMs = 0L;

            View btnVm = content.findViewById(R.id.btn_banner_voicemail);
            View btnDecline = content.findViewById(R.id.btn_banner_decline);
            View btnAccept = content.findViewById(R.id.btn_banner_accept);
            View btnEnd = content.findViewById(R.id.btn_banner_end);

            UiMotion.attachIosPressSpring(btnVm, 0.90f, true);
            UiMotion.attachIosPressSpring(btnDecline, 0.90f, true);
            UiMotion.attachIosPressSpring(btnAccept, 0.90f, true);
            UiMotion.attachIosPressSpring(btnBannerSpeaker, 0.90f, true);
            UiMotion.attachIosPressSpring(btnEnd, 0.90f, true);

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
                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                mgr.answerInBanner();
            });
            btnBannerSpeaker.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                mgr.toggleSpeaker();
            });
            btnEnd.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                dismiss();
                mgr.declineOrDisconnect();
            });

            windowLp = new WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                            | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
            );
            windowLp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            recomputeLayoutParams(false);

            applyModeControlsVisibility(false);
            update(callerTitle, subtitle, photoUri);

            container.setAlpha(0f);
            container.setScaleX(0.84f);
            container.setScaleY(0.76f);
            container.setTranslationY(-28f * density);
            windowManager.addView(container, windowLp);
            overlayView = container;
            registerConfigListener(winCtx);

            container.post(() -> {
                container.setPivotX(container.getWidth() * 0.5f);
                container.setPivotY(0f);
                container.animate()
                        .alpha(1f)
                        .scaleX(1f)
                        .scaleY(1f)
                        .translationY(0f)
                        .setDuration(330L)
                        .setInterpolator(UiMotion.springRelease())
                        .start();
            });
        } catch (Throwable ignored) {
            overlayView = null;
            bannerCard = null;
            windowLp = null;
        }
    }

    public void enterConnectedMode(Context serviceContext, String callerTitle,
                                   String subtitle, CallAudioState audioState) {
        enterConnectedMode(serviceContext, callerTitle, subtitle, currentPhotoUri, audioState);
    }

    public void enterConnectedMode(Context serviceContext, String callerTitle,
                                   String subtitle, String photoUri, CallAudioState audioState) {
        if (overlayView == null) {
            show(serviceContext, callerTitle, subtitle, photoUri);
            if (overlayView == null) {
                return;
            }
        }
        connectedMode = true;
        dismissing = false;
        tapCount = 0;
        lastTapMs = 0L;
        hideSwipeGuide();
        applyModeControlsVisibility(true);
        updateConnectedState(callerTitle, subtitle, photoUri, audioState);
    }

    public void updateConnectedState(String callerTitle, String subtitle, CallAudioState audioState) {
        updateConnectedState(callerTitle, subtitle, currentPhotoUri, audioState);
    }

    public void updateConnectedState(String callerTitle, String subtitle,
                                     String photoUri, CallAudioState audioState) {
        if (!connectedMode) {
            update(callerTitle, subtitle, photoUri);
            return;
        }
        recomputeLayoutParamsIfMetricsChanged();
        update(callerTitle, subtitle, photoUri);
        if (btnBannerSpeaker != null && icBannerSpeaker != null) {
            int route = audioState != null ? audioState.getRoute() : CallAudioState.ROUTE_EARPIECE;
            boolean active = (route == CallAudioState.ROUTE_SPEAKER || route == CallAudioState.ROUTE_BLUETOOTH);
            btnBannerSpeaker.setActivated(active);
            if (active) {
                icBannerSpeaker.setColorFilter(Color.parseColor("#111113"));
            } else {
                icBannerSpeaker.clearColorFilter();
            }
        }
    }

    private void applyModeControlsVisibility(boolean connected) {
        if (ringActionsGroup != null) {
            ringActionsGroup.setVisibility(connected ? View.GONE : View.VISIBLE);
        }
        if (connectedActionsGroup != null) {
            if (connected && connectedActionsGroup.getVisibility() != View.VISIBLE) {
                connectedActionsGroup.setVisibility(View.VISIBLE);
                UiMotion.animatePopReveal(connectedActionsGroup);
            } else if (!connected) {
                connectedActionsGroup.setVisibility(View.GONE);
            }
        }
        if (tvGuideUpLabel != null) {
            tvGuideUpLabel.setText(connected ? "Hide Banner" : "Hide & Silence");
        }
    }

    private void registerConfigListener(Context winCtx) {
        unregisterConfigListener();
        if (winCtx == null) {
            return;
        }
        configContext = winCtx;
        configCallback = new ComponentCallbacks() {
            @Override
            public void onConfigurationChanged(Configuration newConfig) {
                handler.post(() -> {
                    if (overlayView != null && !dismissing) {
                        density = overlayView.getResources().getDisplayMetrics().density;
                        recomputeLayoutParams(true);
                    }
                });
            }

            @Override
            public void onLowMemory() {
            }
        };
        try {
            configContext.registerComponentCallbacks(configCallback);
        } catch (Throwable ignored) {
            configCallback = null;
            configContext = null;
        }
    }

    private void unregisterConfigListener() {
        if (configContext != null && configCallback != null) {
            try {
                configContext.unregisterComponentCallbacks(configCallback);
            } catch (Throwable ignored) {
            }
        }
        configCallback = null;
        configContext = null;
    }

    private void recomputeLayoutParamsIfMetricsChanged() {
        if (windowManager == null || overlayView == null || dismissing) {
            return;
        }
        try {
            Rect bounds = windowManager.getCurrentWindowMetrics().getBounds();
            if (bounds.width() != lastScreenW || bounds.height() != lastScreenH) {
                density = overlayView.getResources().getDisplayMetrics().density;
                recomputeLayoutParams(true);
            }
        } catch (Throwable ignored) {
        }
    }

    private void recomputeLayoutParams(boolean applyToView) {
        if (windowManager == null || windowLp == null) {
            return;
        }
        int screenW = 0;
        int screenH = 0;
        int visBarTop = 0;
        int ignBarTop = 0;
        int cutoutTop = 0;
        int cutoutLeft = 0;
        int cutoutRight = 0;
        try {
            WindowMetrics metrics = windowManager.getCurrentWindowMetrics();
            Rect bounds = metrics.getBounds();
            screenW = bounds.width();
            screenH = bounds.height();
            WindowInsets wi = metrics.getWindowInsets();
            Insets visBars = wi.getInsets(WindowInsets.Type.statusBars());
            Insets ignBars = wi.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars());
            Insets cutout = wi.getInsetsIgnoringVisibility(WindowInsets.Type.displayCutout());
            visBarTop = visBars.top;
            ignBarTop = ignBars.top;
            cutoutTop = cutout.top;
            cutoutLeft = cutout.left;
            cutoutRight = cutout.right;
        } catch (Throwable ignored) {
        }
        if (screenW <= 0 && overlayView != null) {
            DisplayMetrics dm = overlayView.getResources().getDisplayMetrics();
            screenW = dm.widthPixels;
            screenH = dm.heightPixels;
        }
        lastScreenW = screenW;
        lastScreenH = screenH;

        boolean isLandscape = screenW > screenH && screenH > 0;
        int safeW = Math.max(0, screenW - cutoutLeft - cutoutRight);
        if (safeW <= 0) {
            safeW = screenW;
        }
        // Portrait uses natural phone width (<=436dp); landscape stays a compact centered iOS pill (~392dp card + 24dp outer shadow padding).
        int maxDp = isLandscape ? 416 : 436;
        int maxPx = Math.round(maxDp * density);
        int targetWidth = safeW > 0 ? Math.min(safeW, maxPx) : WindowManager.LayoutParams.MATCH_PARENT;

        int topOffset;
        if (isLandscape) {
            int safeTop = Math.max(visBarTop, cutoutTop);
            topOffset = safeTop > 0 ? safeTop + Math.round(6f * density) : Math.round(10f * density);
        } else {
            int safeTop = Math.max(Math.max(visBarTop, ignBarTop), cutoutTop);
            topOffset = safeTop + Math.round(4f * density);
        }

        baseWindowY = topOffset;
        windowLp.width = targetWidth;
        windowLp.y = baseWindowY;
        windowLp.x = (cutoutLeft - cutoutRight) / 2;
        if (applyToView && overlayView != null && !dismissing) {
            try {
                windowManager.updateViewLayout(overlayView, windowLp);
            } catch (Throwable ignored) {
            }
        }
    }

    private void onBannerBodyTapped(View card) {
        if (dismissing) {
            return;
        }
        if (connectedMode) {
            if (card != null) {
                card.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
            }
            animateExpandToFullScreen();
            return;
        }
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
     * Morph-expands the floating pill cleanly while InCallActivity blooms into full portrait view.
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
        final boolean wasConnected = connectedMode;
        cancelWindowYAnim();
        View view = overlayView;
        if (view == null || windowLp == null) {
            dismiss();
            onSwipedUpAction(wasConnected);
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
                onSwipedUpAction(wasConnected);
            }
        });
        windowYAnim.start();
    }

    private static void onSwipedUpAction(boolean wasConnected) {
        if (wasConnected) {
            CallSessionManager.getInstance().minimizeConnectedBannerToNotification();
        } else {
            CallSessionManager.getInstance().silenceRingerAndMinimizeToNotification();
        }
    }

    public void update(String callerTitle, String subtitle) {
        update(callerTitle, subtitle, currentPhotoUri);
    }

    public void update(String callerTitle, String subtitle, String photoUri) {
        recomputeLayoutParamsIfMetricsChanged();
        currentPhotoUri = photoUri != null ? photoUri : "";
        String safeTitle = (callerTitle != null && !callerTitle.isEmpty()) ? callerTitle : "Unknown Caller";
        baseSubtitle = (subtitle != null && !subtitle.isEmpty()) ? subtitle : "cellular call";
        if (tvCaller != null) {
            tvCaller.setText(safeTitle);
        }
        if (tvSub != null && !dragActive) {
            tvSub.setText(baseSubtitle);
        }
        if (tvAvatar != null) {
            Context avatarCtx = overlayView != null ? overlayView.getContext() : tvAvatar.getContext();
            String initials = "#";
            for (int i = 0; i < safeTitle.length(); i++) {
                char c = safeTitle.charAt(i);
                if (Character.isLetter(c)) {
                    initials = String.valueOf(Character.toUpperCase(c));
                    break;
                }
            }
            DialerFormatters.bindAvatarView(
                    avatarCtx, currentPhotoUri, initials,
                    Color.parseColor("#2A0A84FF"), Color.parseColor("#78B8FF"),
                    tvAvatar, ivAvatar);
        }
    }

    public void dismiss() {
        handler.removeCallbacks(hideGuideRunnable);
        cancelWindowYAnim();
        stopArrowBounce();
        unregisterConfigListener();
        dismissing = false;
        connectedMode = false;
        dragActive = false;
        currentPhotoUri = "";
        View view = overlayView;
        overlayView = null;
        bannerCard = null;
        windowLp = null;
        tvCaller = null;
        tvSub = null;
        tvAvatar = null;
        ivAvatar = null;
        ringActionsGroup = null;
        connectedActionsGroup = null;
        btnBannerSpeaker = null;
        icBannerSpeaker = null;
        tvGuideUpLabel = null;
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
