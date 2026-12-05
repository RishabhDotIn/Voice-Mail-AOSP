package com.poco.livevoicemail;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.view.animation.OvershootInterpolator;

/**
 * Lock-Screen "slide to answer" pill slider with shimmering label sweep,
 * strict thumb hit-testing to prevent pocket mistouches, and elastic snap-back.
 */
public class SlideToAnswerView extends View {
    public interface OnSlideAnsweredListener {
        void onSlideAnswered();
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbHighlightPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();

    private Drawable phoneIcon;
    private ValueAnimator shimmerAnimator;
    private ValueAnimator snapAnimator;
    private OnSlideAnsweredListener listener;
    private LinearGradient cachedShimmerShader;
    private final Matrix shimmerMatrix = new Matrix();
    private int cachedShaderWidth = -1;
    private float cachedTextSpan = 0f;
    private float cachedTextCenterX = 0f;
    private float cachedTextBaseline = 0f;

    private float density;
    private float shimmerFraction = 0f;
    private float slideProgress = 0f; // 0..1
    private boolean dragging = false;
    private boolean triggered = false;
    private boolean midpointHapticSent = false;
    private float downX;
    private float startProgress;

    public SlideToAnswerView(Context context) {
        this(context, null);
    }

    public SlideToAnswerView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        density = context.getResources().getDisplayMetrics().density;

        trackPaint.setStyle(Paint.Style.FILL);
        trackPaint.setColor(Color.parseColor("#62141B29"));

        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setStrokeWidth(1.2f * density);
        borderPaint.setColor(Color.parseColor("#54FFFFFF"));

        thumbPaint.setStyle(Paint.Style.FILL);
        thumbPaint.setColor(Color.parseColor("#30D158"));

        thumbHighlightPaint.setStyle(Paint.Style.STROKE);
        thumbHighlightPaint.setStrokeWidth(1.2f * density);
        thumbHighlightPaint.setColor(Color.parseColor("#66FFFFFF"));

        labelPaint.setTextSize(17.5f * getResources().getDisplayMetrics().scaledDensity);
        labelPaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.NORMAL));
        labelPaint.setTextAlign(Paint.Align.CENTER);
        labelPaint.setColor(Color.WHITE);

        phoneIcon = context.getDrawable(R.drawable.ic_call);
        if (phoneIcon != null) {
            phoneIcon = phoneIcon.mutate();
            phoneIcon.setTint(Color.WHITE);
        }
    }

    public void setOnSlideAnsweredListener(OnSlideAnsweredListener l) {
        this.listener = l;
    }

    public void resetSlider() {
        triggered = false;
        dragging = false;
        midpointHapticSent = false;
        if (snapAnimator != null) {
            snapAnimator.cancel();
        }
        slideProgress = 0f;
        invalidate();
        ensureShimmerRunning();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        ensureShimmerRunning();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
        if (snapAnimator != null) {
            snapAnimator.cancel();
            snapAnimator = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) {
            ensureShimmerRunning();
        } else if (shimmerAnimator != null) {
            shimmerAnimator.cancel();
            shimmerAnimator = null;
        }
    }

    private void ensureShimmerRunning() {
        if (shimmerAnimator == null && getVisibility() == VISIBLE) {
            shimmerAnimator = ValueAnimator.ofFloat(-0.35f, 1.35f);
            shimmerAnimator.setDuration(2300L);
            shimmerAnimator.setRepeatCount(ValueAnimator.INFINITE);
            shimmerAnimator.setInterpolator(new LinearInterpolator());
            shimmerAnimator.addUpdateListener(anim -> {
                shimmerFraction = (float) anim.getAnimatedValue();
                if (slideProgress < 0.7f) {
                    invalidate();
                }
            });
            shimmerAnimator.start();
        }
    }

    private float getInsetPx() {
        return 5f * density;
    }

    private float getThumbRadius() {
        return Math.max(20f * density, (getHeight() - 2f * getInsetPx()) * 0.5f);
    }

    private float getMaxTravelPx() {
        float inset = getInsetPx();
        float thumbD = getThumbRadius() * 2f;
        return Math.max(1f, getWidth() - 2f * inset - thumbD);
    }

    private float getThumbCenterX() {
        float inset = getInsetPx();
        float r = getThumbRadius();
        return inset + r + slideProgress * getMaxTravelPx();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }

        float radius = h * 0.5f;
        trackRect.set(1f, 1f, w - 1f, h - 1f);
        canvas.drawRoundRect(trackRect, radius, radius, trackPaint);
        canvas.drawRoundRect(trackRect, radius, radius, borderPaint);

        // Shimmering "slide to answer" label (zero allocations per frame)
        float labelAlpha = Math.max(0f, 1f - slideProgress * 2.1f);
        if (labelAlpha > 0.02f) {
            if (cachedShimmerShader == null || cachedShaderWidth != w) {
                cachedShaderWidth = w;
                cachedTextCenterX = w * 0.5f + 16f * density;
                Paint.FontMetrics fm = labelPaint.getFontMetrics();
                cachedTextBaseline = h * 0.5f - (fm.ascent + fm.descent) * 0.5f;
                float textWidth = labelPaint.measureText("slide to answer");
                cachedTextSpan = Math.max(40f, textWidth * 1.3f);
                int dimWhite = Color.argb(190, 255, 255, 255);
                int brightWhite = Color.argb(255, 255, 255, 255);
                cachedShimmerShader = new LinearGradient(
                        -cachedTextSpan * 0.35f, 0f,
                        cachedTextSpan * 0.35f, 0f,
                        new int[]{dimWhite, brightWhite, dimWhite},
                        new float[]{0f, 0.5f, 1f},
                        Shader.TileMode.CLAMP);
            }
            float gradStart = cachedTextCenterX - cachedTextSpan * 0.5f;
            float center = gradStart + shimmerFraction * cachedTextSpan;
            shimmerMatrix.setTranslate(center, 0f);
            cachedShimmerShader.setLocalMatrix(shimmerMatrix);
            labelPaint.setAlpha((int) (255 * labelAlpha));
            labelPaint.setShader(cachedShimmerShader);
            canvas.drawText("slide to answer", cachedTextCenterX, cachedTextBaseline, labelPaint);
            labelPaint.setShader(null);
            labelPaint.setAlpha(255);
        }

        // Green circular phone thumb
        float cx = getThumbCenterX();
        float cy = h * 0.5f;
        float tr = getThumbRadius();
        canvas.drawCircle(cx, cy, tr, thumbPaint);
        canvas.drawCircle(cx, cy, tr - 0.5f * density, thumbHighlightPaint);

        if (phoneIcon != null) {
            int iconHalf = Math.round(tr * 0.44f);
            phoneIcon.setBounds(
                    Math.round(cx - iconHalf),
                    Math.round(cy - iconHalf),
                    Math.round(cx + iconHalf),
                    Math.round(cy + iconHalf));
            phoneIcon.draw(canvas);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        if (!isEnabled() || triggered) {
            return false;
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                float cx = getThumbCenterX();
                float hitSlop = getThumbRadius() + 18f * density;
                if (Math.abs(ev.getX() - cx) > hitSlop) {
                    return false; // Require starting directly on thumb to prevent pocket mistouches
                }
                if (snapAnimator != null) {
                    snapAnimator.cancel();
                }
                dragging = true;
                midpointHapticSent = false;
                downX = ev.getX();
                startProgress = slideProgress;
                if (getParent() != null) {
                    getParent().requestDisallowInterceptTouchEvent(true);
                }
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                if (!dragging) {
                    return false;
                }
                float deltaX = ev.getX() - downX;
                float next = Math.max(0f, Math.min(1f, startProgress + deltaX / getMaxTravelPx()));
                slideProgress = next;
                if (!midpointHapticSent && next >= 0.82f) {
                    midpointHapticSent = true;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                }
                invalidate();
                return true;
            }
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL: {
                if (!dragging) {
                    return false;
                }
                dragging = false;
                if (slideProgress >= 0.82f) {
                    triggered = true;
                    animateProgressTo(1f, true);
                } else {
                    animateProgressTo(0f, false);
                }
                return true;
            }
            default:
                return super.onTouchEvent(ev);
        }
    }

    private void animateProgressTo(float target, boolean fireCallback) {
        if (snapAnimator != null) {
            snapAnimator.cancel();
        }
        snapAnimator = ValueAnimator.ofFloat(slideProgress, target);
        snapAnimator.setDuration(fireCallback ? 120L : 290L);
        snapAnimator.setInterpolator(fireCallback ? UiMotion.fluidEase() : UiMotion.springRelease());
        snapAnimator.addUpdateListener(anim -> {
            slideProgress = Math.max(0f, Math.min(1f, (float) anim.getAnimatedValue()));
            invalidate();
        });
        if (fireCallback) {
            snapAnimator.addListener(new android.animation.AnimatorListenerAdapter() {
                @Override
                public void onAnimationEnd(android.animation.Animator animation) {
                    performHapticFeedback(HapticFeedbackConstants.CONFIRM);
                    if (listener != null) {
                        listener.onSlideAnswered();
                    }
                }
            });
        }
        snapAnimator.start();
    }
}
