package com.poco.livevoicemail;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;

public class AlphabetIndexView extends View {
    public interface OnLetterSelectedListener {
        void onLetterSelected(String letter, boolean touching);
    }

    private static final String[] SECTIONS = {
            "A", "B", "C", "D", "E", "F", "G", "H", "I", "J", "K", "L", "M",
            "N", "O", "P", "Q", "R", "S", "T", "U", "V", "W", "X", "Y", "Z", "#"
    };

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint activePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int activeIdx = -1;
    private OnLetterSelectedListener listener;

    public AlphabetIndexView(Context context) {
        this(context, null);
    }

    public AlphabetIndexView(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public AlphabetIndexView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        float density = context.getResources().getDisplayMetrics().density;
        paint.setColor(Color.parseColor("#CC0A84FF"));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(density * 10.5f);

        activePaint.setColor(Color.WHITE);
        activePaint.setTextAlign(Paint.Align.CENTER);
        activePaint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        activePaint.setTextSize(density * 12f);
    }

    public void setOnLetterSelectedListener(OnLetterSelectedListener listener) {
        this.listener = listener;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (h <= 0) {
            return;
        }
        float step = (float) h / SECTIONS.length;
        float cx = getWidth() * 0.5f;
        for (int i = 0; i < SECTIONS.length; i++) {
            Paint p = (i == activeIdx) ? activePaint : paint;
            Paint.FontMetrics fm = p.getFontMetrics();
            float cy = getPaddingTop() + step * (i + 0.5f) - (fm.ascent + fm.descent) * 0.5f;
            canvas.drawText(SECTIONS[i], cx, cy, p);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        int action = event.getActionMasked();
        int h = getHeight() - getPaddingTop() - getPaddingBottom();
        if (h <= 0) {
            return false;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            int prev = activeIdx;
            activeIdx = -1;
            invalidate();
            if (listener != null && prev >= 0 && prev < SECTIONS.length) {
                listener.onLetterSelected(SECTIONS[prev], false);
            }
            return true;
        }

        float y = event.getY() - getPaddingTop();
        int idx = (int) Math.floor((y / h) * SECTIONS.length);
        idx = Math.max(0, Math.min(SECTIONS.length - 1, idx));
        if (idx != activeIdx || action == MotionEvent.ACTION_DOWN) {
            if (idx != activeIdx) {
                performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
            }
            activeIdx = idx;
            invalidate();
            if (listener != null) {
                listener.onLetterSelected(SECTIONS[idx], true);
            }
        }
        return true;
    }
}
