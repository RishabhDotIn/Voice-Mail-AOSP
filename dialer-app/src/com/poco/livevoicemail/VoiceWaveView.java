package com.poco.livevoicemail;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.view.View;
import android.view.animation.LinearInterpolator;

public final class VoiceWaveView extends View {
    private static final int BAR_COUNT = 24;

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF barRect = new RectF();
    private final float[] levels = new float[BAR_COUNT];

    private ValueAnimator animator;
    private float targetAmplitude = 0.08f;
    private float smoothedAmplitude = 0.08f;
    private float phase = 0f;
    private boolean active = false;

    public VoiceWaveView(Context context) {
        this(context, null);
    }

    public VoiceWaveView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public VoiceWaveView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        barPaint.setColor(Color.parseColor("#BF5AF2"));
        barPaint.setStyle(Paint.Style.FILL);
        for (int i = 0; i < BAR_COUNT; i++) {
            levels[i] = 0.14f;
        }
    }

    public void setWaveColor(int color) {
        barPaint.setColor(color);
        invalidate();
    }

    public void setAmplitude(float normalizedLevel) {
        targetAmplitude = Math.max(0.06f, Math.min(1f, normalizedLevel));
    }

    public void setActive(boolean running) {
        if (active == running) {
            return;
        }
        active = running;
        if (running) {
            startAnimator();
        } else {
            stopAnimator();
            targetAmplitude = 0.08f;
            invalidate();
        }
    }

    private void startAnimator() {
        if (animator != null) {
            return;
        }
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(1000L);
        animator.setRepeatCount(ValueAnimator.INFINITE);
        animator.setInterpolator(new LinearInterpolator());
        animator.addUpdateListener(anim -> {
            phase += 0.18f;
            if (phase > 628.3185f) {
                phase -= 628.3185f;
            }
            float rate = targetAmplitude > smoothedAmplitude ? 0.35f : 0.14f;
            smoothedAmplitude += (targetAmplitude - smoothedAmplitude) * rate;
            for (int i = 0; i < BAR_COUNT; i++) {
                float centerWeight = 1f - Math.abs((i - (BAR_COUNT - 1) * 0.5f) / (BAR_COUNT * 0.55f));
                float wave = 0.5f + 0.5f * (float) Math.sin(phase + i * 0.58f);
                float next = Math.max(0.12f, Math.min(1f, (0.14f + smoothedAmplitude * 0.86f * wave) * (0.55f + 0.45f * centerWeight)));
                levels[i] += (next - levels[i]) * 0.42f;
            }
            invalidate();
        });
        animator.start();
    }

    private void stopAnimator() {
        if (animator != null) {
            animator.cancel();
            animator.removeAllUpdateListeners();
            animator = null;
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) {
            return;
        }
        float step = w / (float) BAR_COUNT;
        float barW = Math.max(4f, step * 0.52f);
        float radius = barW * 0.5f;
        float cy = h * 0.5f;
        for (int i = 0; i < BAR_COUNT; i++) {
            float barH = Math.max(barW, h * levels[i]);
            float left = i * step + (step - barW) * 0.5f;
            barRect.set(left, cy - barH * 0.5f, left + barW, cy + barH * 0.5f);
            canvas.drawRoundRect(barRect, radius, radius, barPaint);
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        active = false;
        stopAnimator();
        super.onDetachedFromWindow();
    }
}
