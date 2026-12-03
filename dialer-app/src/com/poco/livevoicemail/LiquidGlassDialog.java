package com.poco.livevoicemail;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import java.util.function.Consumer;
import java.util.function.IntConsumer;

/**
 * Shared Liquid Glass dialog, confirmation, option-picker, input, and progress sheets replacing
 * stock AlertDialog popups for consistent iOS-inspired aesthetics and fluid spring animations.
 */
public final class LiquidGlassDialog {

    public interface DialogHandle {
        boolean isShowing();
        void dismiss();
    }

    public interface ProgressHandle extends DialogHandle {
        void updateMessage(String message);
        void setProgress(int percent);
    }

    private LiquidGlassDialog() {}

    public static DialogHandle showConfirm(Activity activity,
                                           String title,
                                           String message,
                                           String positiveLabel,
                                           boolean destructivePositive,
                                           Runnable onPositive,
                                           String negativeLabel) {
        return showConfirm(activity, title, message, positiveLabel, destructivePositive,
                onPositive, null, null, negativeLabel, null);
    }

    public static DialogHandle showConfirm(Activity activity,
                                           String title,
                                           String message,
                                           String positiveLabel,
                                           boolean destructivePositive,
                                           Runnable onPositive,
                                           String neutralLabel,
                                           Runnable onNeutral,
                                           String negativeLabel,
                                           Runnable onNegative) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return emptyHandle();
        }
        float d = activity.getResources().getDisplayMetrics().density;
        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        SheetShell shell = createSheetShell(activity, true, false);

        addHeader(activity, shell.card, title, null,
                negativeLabel == null ? shell.dismiss : null);

        if (message != null && !message.trim().isEmpty()) {
            ScrollView scroll = new ScrollView(activity);
            LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            scroll.setLayoutParams(slp);
            TextView msgTv = new TextView(activity);
            msgTv.setText(message.trim());
            msgTv.setTextColor(Color.parseColor("#D4DAE6"));
            msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
            msgTv.setLineSpacing(0f, 1.28f);
            msgTv.setPadding(Math.round(2 * d), 0, Math.round(2 * d), Math.round(14 * d));
            scroll.addView(msgTv);
            if (message.length() > 260) {
                slp.height = Math.round(screenH * 0.36f);
                scroll.setLayoutParams(slp);
            }
            shell.card.addView(scroll);
        }

        LinearLayout btnRow = new LinearLayout(activity);
        btnRow.setOrientation(LinearLayout.VERTICAL);
        btnRow.setPadding(0, Math.round(2 * d), 0, 0);

        boolean hasThree = neutralLabel != null && !neutralLabel.isEmpty()
                && negativeLabel != null && !negativeLabel.isEmpty();

        if (hasThree) {
            if (positiveLabel != null && !positiveLabel.isEmpty()) {
                btnRow.addView(buildActionPill(activity, positiveLabel,
                        destructivePositive ? R.drawable.bg_ios_pill_red : R.drawable.bg_ios_pill_blue,
                        Color.WHITE, 0, () -> {
                            shell.dismiss.run();
                            if (onPositive != null) onPositive.run();
                        }));
            }
            btnRow.addView(buildActionPill(activity, neutralLabel, R.drawable.bg_ios_pill_glass,
                    Color.WHITE, Math.round(8 * d), () -> {
                        shell.dismiss.run();
                        if (onNeutral != null) onNeutral.run();
                    }));
            btnRow.addView(buildActionPill(activity, negativeLabel, R.drawable.bg_ios_pill_glass,
                    Color.parseColor("#B5BECE"), Math.round(8 * d), () -> {
                        shell.dismiss.run();
                        if (onNegative != null) onNegative.run();
                    }));
        } else {
            LinearLayout horiz = new LinearLayout(activity);
            horiz.setOrientation(LinearLayout.HORIZONTAL);
            boolean hasNeg = negativeLabel != null && !negativeLabel.isEmpty();
            boolean hasNeu = neutralLabel != null && !neutralLabel.isEmpty();
            if (hasNeg || hasNeu) {
                String leftLbl = hasNeg ? negativeLabel : neutralLabel;
                Runnable leftAct = hasNeg ? onNegative : onNeutral;
                TextView leftBtn = buildActionPill(activity, leftLbl, R.drawable.bg_ios_pill_glass,
                        Color.parseColor("#D4DAE6"), 0, () -> {
                            shell.dismiss.run();
                            if (leftAct != null) leftAct.run();
                        });
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, Math.round(44 * d), 1f);
                lp.setMarginEnd(Math.round(8 * d));
                leftBtn.setLayoutParams(lp);
                horiz.addView(leftBtn);
            }
            if (positiveLabel != null && !positiveLabel.isEmpty()) {
                TextView posBtn = buildActionPill(activity, positiveLabel,
                        destructivePositive ? R.drawable.bg_ios_pill_red : R.drawable.bg_ios_pill_blue,
                        Color.WHITE, 0, () -> {
                            shell.dismiss.run();
                            if (onPositive != null) onPositive.run();
                        });
                posBtn.setLayoutParams(new LinearLayout.LayoutParams(0, Math.round(44 * d), 1f));
                horiz.addView(posBtn);
            }
            btnRow.addView(horiz);
        }

        shell.card.addView(btnRow);
        return showShell(shell);
    }

    public static DialogHandle showChoices(Activity activity,
                                           String title,
                                           String subtitle,
                                           String[] items,
                                           IntConsumer onPick,
                                           String cancelLabel) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || items == null) {
            return emptyHandle();
        }
        float d = activity.getResources().getDisplayMetrics().density;
        int screenH = activity.getResources().getDisplayMetrics().heightPixels;
        SheetShell shell = createSheetShell(activity, true, false);

        addHeader(activity, shell.card, title, subtitle, shell.dismiss);

        ScrollView scroll = new ScrollView(activity);
        int maxH = Math.round(screenH * 0.48f);
        LinearLayout listCol = new LinearLayout(activity);
        listCol.setOrientation(LinearLayout.VERTICAL);

        for (int i = 0; i < items.length; i++) {
            final int idx = i;
            if (i > 0) {
                View div = new View(activity);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, Math.round(d))));
                div.setBackgroundColor(activity.getColor(R.color.divider));
                listCol.addView(div);
            }
            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(6 * d), Math.round(13 * d), Math.round(6 * d), Math.round(13 * d));
            row.setClickable(true);
            row.setFocusable(true);
            UiMotion.attachIosPressSpring(row, 0.97f, true);

            TextView tv = new TextView(activity);
            tv.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            tv.setText(items[i]);
            tv.setTextColor(Color.WHITE);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            tv.setSingleLine(true);
            tv.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(tv);

            TextView chev = new TextView(activity);
            chev.setText("›");
            chev.setTextColor(activity.getColor(R.color.text_secondary));
            chev.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            row.addView(chev);

            row.setOnClickListener(v -> {
                shell.dismiss.run();
                if (onPick != null) {
                    onPick.accept(idx);
                }
            });
            listCol.addView(row);
        }

        scroll.addView(listCol);
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                items.length > 7 ? maxH : ViewGroup.LayoutParams.WRAP_CONTENT);
        scroll.setLayoutParams(slp);
        shell.card.addView(scroll);

        if (cancelLabel != null && !cancelLabel.isEmpty()) {
            shell.card.addView(buildActionPill(activity, cancelLabel, R.drawable.bg_ios_pill_glass,
                    Color.parseColor("#D4DAE6"), Math.round(10 * d), shell.dismiss));
        }

        return showShell(shell);
    }

    public static DialogHandle showInput(Activity activity,
                                         String title,
                                         String subtitle,
                                         String hint,
                                         String prefill,
                                         int inputType,
                                         String positiveLabel,
                                         Consumer<String> onSubmit) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return emptyHandle();
        }
        float d = activity.getResources().getDisplayMetrics().density;
        SheetShell shell = createSheetShell(activity, true, true);
        addHeader(activity, shell.card, title, subtitle, shell.dismiss);

        EditText et = new EditText(activity);
        LinearLayout.LayoutParams elp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(44 * d));
        elp.bottomMargin = Math.round(14 * d);
        et.setLayoutParams(elp);
        et.setBackgroundResource(R.drawable.bg_ios_search);
        et.setPadding(Math.round(14 * d), 0, Math.round(14 * d), 0);
        et.setHint(hint != null ? hint : "");
        et.setHintTextColor(activity.getColor(R.color.text_secondary));
        et.setTextColor(Color.WHITE);
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
        et.setSingleLine(true);
        et.setInputType(inputType);
        if (prefill != null && !prefill.isEmpty()) {
            et.setText(prefill);
            et.setSelection(prefill.length());
        }
        shell.card.addView(et);

        LinearLayout horiz = new LinearLayout(activity);
        horiz.setOrientation(LinearLayout.HORIZONTAL);
        TextView cancelBtn = buildActionPill(activity, "Cancel", R.drawable.bg_ios_pill_glass,
                Color.parseColor("#D4DAE6"), 0, shell.dismiss);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(0, Math.round(44 * d), 1f);
        clp.setMarginEnd(Math.round(8 * d));
        cancelBtn.setLayoutParams(clp);
        horiz.addView(cancelBtn);

        TextView okBtn = buildActionPill(activity,
                positiveLabel != null ? positiveLabel : "Save",
                R.drawable.bg_ios_pill_blue, Color.WHITE, 0, () -> {
                    String value = et.getText() != null ? et.getText().toString().trim() : "";
                    shell.dismiss.run();
                    if (onSubmit != null) {
                        onSubmit.accept(value);
                    }
                });
        okBtn.setLayoutParams(new LinearLayout.LayoutParams(0, Math.round(44 * d), 1f));
        horiz.addView(okBtn);
        shell.card.addView(horiz);

        return showShell(shell);
    }

    public static ProgressHandle showProgress(Activity activity, String title, String initialMessage) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) {
            return new ProgressHandle() {
                @Override public void updateMessage(String message) {}
                @Override public void setProgress(int percent) {}
                @Override public boolean isShowing() { return false; }
                @Override public void dismiss() {}
            };
        }
        float d = activity.getResources().getDisplayMetrics().density;
        SheetShell shell = createSheetShell(activity, false, false);
        addHeader(activity, shell.card, title, null, null);

        TextView msgTv = new TextView(activity);
        msgTv.setText(initialMessage != null ? initialMessage : "Working...");
        msgTv.setTextColor(Color.parseColor("#D4DAE6"));
        msgTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
        msgTv.setPadding(Math.round(2 * d), 0, Math.round(2 * d), Math.round(12 * d));
        shell.card.addView(msgTv);

        ProgressBar bar = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(0);
        bar.setIndeterminate(true);
        LinearLayout.LayoutParams blp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(8 * d));
        blp.bottomMargin = Math.round(4 * d);
        bar.setLayoutParams(blp);
        shell.card.addView(bar);

        DialogHandle handle = showShell(shell);
        return new ProgressHandle() {
            @Override public void updateMessage(String message) {
                if (message != null) {
                    msgTv.setText(message);
                }
            }
            @Override public void setProgress(int percent) {
                if (percent >= 0) {
                    bar.setIndeterminate(false);
                    bar.setProgress(Math.min(100, percent));
                }
            }
            @Override public boolean isShowing() { return handle.isShowing(); }
            @Override public void dismiss() { handle.dismiss(); }
        };
    }

    private static final class SheetShell {
        final Dialog dialog;
        final FrameLayout backdrop;
        final LinearLayout card;
        final Runnable dismiss;

        SheetShell(Dialog dialog, FrameLayout backdrop, LinearLayout card, Runnable dismiss) {
            this.dialog = dialog;
            this.backdrop = backdrop;
            this.card = card;
            this.dismiss = dismiss;
        }
    }

    private static SheetShell createSheetShell(Activity activity, boolean cancelable, boolean adjustResize) {
        final Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar_Fullscreen);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(cancelable);
        dialog.setCanceledOnTouchOutside(cancelable);

        float d = activity.getResources().getDisplayMetrics().density;
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        int cardW = Math.min(Math.round(388 * d), Math.max(Math.round(280 * d), screenW - Math.round(40 * d)));

        FrameLayout backdrop = new FrameLayout(activity);
        backdrop.setBackgroundColor(Color.parseColor("#8804070E"));
        backdrop.setClickable(true);

        LinearLayout card = new LinearLayout(activity);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackgroundResource(R.drawable.bg_ios_glass_card);
        card.setElevation(18 * d);
        card.setClickable(true);
        int pad = Math.round(18 * d);
        card.setPadding(pad, pad, pad, Math.round(14 * d));
        card.setLayoutParams(new FrameLayout.LayoutParams(
                cardW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        backdrop.addView(card);
        dialog.setContentView(backdrop);

        Window w = dialog.getWindow();
        if (w != null) {
            w.getDecorView().setPadding(0, 0, 0, 0);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            if (adjustResize) {
                w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            }
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams wlp = w.getAttributes();
            wlp.dimAmount = 0.50f;
            try {
                wlp.setBlurBehindRadius(Math.round(22 * d));
            } catch (Throwable ignored) {
            }
            w.setAttributes(wlp);
        }

        final Runnable dismiss = () -> UiMotion.animateSheetExit(backdrop, card, () -> {
            try {
                if (dialog.isShowing()) {
                    dialog.dismiss();
                }
            } catch (Exception ignored) {
            }
        });

        if (cancelable) {
            backdrop.setOnClickListener(v -> dismiss.run());
        }
        return new SheetShell(dialog, backdrop, card, dismiss);
    }

    private static DialogHandle showShell(SheetShell shell) {
        shell.dialog.show();
        UiMotion.animateSheetEnter(shell.backdrop, shell.card);
        return new DialogHandle() {
            @Override public boolean isShowing() {
                return shell.dialog.isShowing();
            }
            @Override public void dismiss() {
                shell.dismiss.run();
            }
        };
    }

    private static void addHeader(Activity activity, LinearLayout card,
                                  String title, String subtitle, Runnable closeAction) {
        float d = activity.getResources().getDisplayMetrics().density;
        LinearLayout header = new LinearLayout(activity);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(Math.round(2 * d), 0, 0, Math.round(12 * d));

        LinearLayout titleCol = new LinearLayout(activity);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        TextView tvTitle = new TextView(activity);
        tvTitle.setText(title != null ? title : "");
        tvTitle.setTextColor(Color.WHITE);
        tvTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f);
        tvTitle.setTypeface(tvTitle.getTypeface(), Typeface.BOLD);
        titleCol.addView(tvTitle);

        if (subtitle != null && !subtitle.trim().isEmpty()) {
            TextView tvSub = new TextView(activity);
            tvSub.setText(subtitle.trim());
            tvSub.setTextColor(activity.getColor(R.color.text_secondary));
            tvSub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
            tvSub.setPadding(0, Math.round(2 * d), 0, 0);
            titleCol.addView(tvSub);
        }
        header.addView(titleCol);

        if (closeAction != null) {
            TextView closeBtn = new TextView(activity);
            closeBtn.setLayoutParams(new LinearLayout.LayoutParams(Math.round(28 * d), Math.round(28 * d)));
            closeBtn.setBackgroundResource(R.drawable.bg_ios_pill_glass);
            closeBtn.setGravity(Gravity.CENTER);
            closeBtn.setText("✕");
            closeBtn.setTextColor(Color.WHITE);
            closeBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f);
            closeBtn.setClickable(true);
            UiMotion.attachIosPressSpring(closeBtn, 0.88f, true);
            closeBtn.setOnClickListener(v -> closeAction.run());
            header.addView(closeBtn);
        }
        card.addView(header);
    }

    private static TextView buildActionPill(Activity activity, String label, int bgRes,
                                            int textColor, int topMarginPx, Runnable action) {
        float d = activity.getResources().getDisplayMetrics().density;
        TextView tv = new TextView(activity);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, Math.round(44 * d));
        lp.topMargin = topMarginPx;
        tv.setLayoutParams(lp);
        tv.setBackgroundResource(bgRes);
        tv.setGravity(Gravity.CENTER);
        tv.setText(label);
        tv.setTextColor(textColor);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f);
        tv.setTypeface(tv.getTypeface(), Typeface.BOLD);
        tv.setClickable(true);
        tv.setFocusable(true);
        UiMotion.attachIosPressSpring(tv, 0.96f, true);
        tv.setOnClickListener(v -> {
            if (action != null) {
                action.run();
            }
        });
        return tv;
    }

    private static DialogHandle emptyHandle() {
        return new DialogHandle() {
            @Override public boolean isShowing() { return false; }
            @Override public void dismiss() {}
        };
    }
}
