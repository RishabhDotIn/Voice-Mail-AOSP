package com.poco.livevoicemail;

import android.app.Activity;
import android.app.Dialog;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

public final class IosContextMenu {
    public static final class Action {
        public final String label;
        public final int iconRes;
        public final boolean destructive;
        public final Runnable onSelect;

        public Action(String label, int iconRes, boolean destructive, Runnable onSelect) {
            this.label = label;
            this.iconRes = iconRes;
            this.destructive = destructive;
            this.onSelect = onSelect;
        }
    }

    private IosContextMenu() {}

    public static void show(Activity activity,
                            String title,
                            String subtitle,
                            String initials,
                            String photoUri,
                            int avatarFill,
                            int avatarTextColor,
                            List<Action> actions) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed() || actions == null || actions.isEmpty()) {
            return;
        }

        final Dialog dialog = new Dialog(activity, android.R.style.Theme_Translucent_NoTitleBar);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        final float d = activity.getResources().getDisplayMetrics().density;

        FrameLayout backdrop = new FrameLayout(activity);
        backdrop.setLayoutParams(new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        backdrop.setBackgroundColor(Color.parseColor("#88000000"));

        LinearLayout column = new LinearLayout(activity);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        int maxW = (int) Math.min(312 * d, activity.getResources().getDisplayMetrics().widthPixels * 0.86f);
        FrameLayout.LayoutParams colLp = new FrameLayout.LayoutParams(
                maxW, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        column.setLayoutParams(colLp);

        // 1. POPPED-OUT NUMBER / CALLER PREVIEW CARD
        LinearLayout previewCard = new LinearLayout(activity);
        previewCard.setOrientation(LinearLayout.HORIZONTAL);
        previewCard.setGravity(Gravity.CENTER_VERTICAL);
        previewCard.setPadding((int) (14 * d), (int) (12 * d), (int) (14 * d), (int) (12 * d));
        GradientDrawable cardBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#E8222938"), Color.parseColor("#DC131823")});
        cardBg.setCornerRadius(20 * d);
        cardBg.setStroke(Math.max(1, (int) (1f * d)), Color.parseColor("#48FFFFFF"));
        previewCard.setBackground(cardBg);
        previewCard.setElevation(18 * d);
        previewCard.setClickable(true);

        FrameLayout avatarBox = new FrameLayout(activity);
        int avSz = (int) (40 * d);
        avatarBox.setLayoutParams(new LinearLayout.LayoutParams(avSz, avSz));
        TextView avTv = new TextView(activity);
        avTv.setLayoutParams(new FrameLayout.LayoutParams(avSz, avSz));
        avTv.setGravity(Gravity.CENTER);
        avTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
        avTv.setTypeface(avTv.getTypeface(), android.graphics.Typeface.BOLD);
        ImageView avIv = new ImageView(activity);
        avIv.setLayoutParams(new FrameLayout.LayoutParams(avSz, avSz));
        avIv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarBox.addView(avTv);
        avatarBox.addView(avIv);
        DialerFormatters.bindAvatarView(
                activity, photoUri, (initials == null || initials.isEmpty()) ? "#" : initials,
                avatarFill, avatarTextColor, avTv, avIv);
        previewCard.addView(avatarBox);

        LinearLayout infoCol = new LinearLayout(activity);
        infoCol.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams infoLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        infoLp.setMarginStart((int) (12 * d));
        infoCol.setLayoutParams(infoLp);

        TextView titleTv = new TextView(activity);
        titleTv.setText(title != null && !title.isEmpty() ? title : "Caller");
        titleTv.setTextColor(Color.WHITE);
        titleTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17f);
        titleTv.setTypeface(titleTv.getTypeface(), android.graphics.Typeface.BOLD);
        titleTv.setSingleLine(true);
        titleTv.setEllipsize(TextUtils.TruncateAt.END);
        infoCol.addView(titleTv);

        if (subtitle != null && !subtitle.trim().isEmpty()) {
            TextView subTv = new TextView(activity);
            subTv.setText(subtitle.trim());
            subTv.setTextColor(Color.parseColor("#B5B5BE"));
            subTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            subTv.setSingleLine(true);
            subTv.setEllipsize(TextUtils.TruncateAt.END);
            infoCol.addView(subTv);
        }
        previewCard.addView(infoCol);
        column.addView(previewCard);

        // 2. FLOATING MENU CARD BELOW PREVIEW CARD
        LinearLayout menuCard = new LinearLayout(activity);
        menuCard.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams menuLp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        menuLp.topMargin = (int) (10 * d);
        menuCard.setLayoutParams(menuLp);
        GradientDrawable menuBg = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{Color.parseColor("#E61D2432"), Color.parseColor("#DC11151F")});
        menuBg.setCornerRadius(18 * d);
        menuBg.setStroke(Math.max(1, (int) (1f * d)), Color.parseColor("#3EFFFFFF"));
        menuCard.setBackground(menuBg);
        menuCard.setElevation(18 * d);
        menuCard.setClickable(true);

        final Runnable dismissWithAnim = () -> {
            previewCard.animate().cancel();
            menuCard.animate().cancel();
            backdrop.animate().alpha(0f).setDuration(155L).setInterpolator(UiMotion.exitEase()).start();
            previewCard.animate().withLayer().scaleX(0.92f).scaleY(0.92f).alpha(0f)
                    .setDuration(150L).setInterpolator(UiMotion.exitEase()).start();
            menuCard.animate().withLayer().scaleX(0.90f).scaleY(0.84f).alpha(0f)
                    .setDuration(155L).setInterpolator(UiMotion.exitEase())
                    .withEndAction(() -> {
                        try {
                            if (dialog.isShowing()) {
                                dialog.dismiss();
                            }
                        } catch (Exception ignored) {
                        }
                    }).start();
        };

        int rowH = (int) (48 * d);
        int padH = (int) (16 * d);
        int iconSz = (int) (18 * d);

        for (int i = 0; i < actions.size(); i++) {
            final Action action = actions.get(i);
            if (i > 0) {
                View div = new View(activity);
                div.setLayoutParams(new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, Math.max(1, (int) d)));
                div.setBackgroundColor(Color.parseColor("#29292E"));
                menuCard.addView(div);
            }

            LinearLayout row = new LinearLayout(activity);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setLayoutParams(new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, rowH));
            row.setPadding(padH, 0, padH, 0);
            row.setClickable(true);
            row.setFocusable(true);
            UiMotion.attachIosPressSpring(row, 0.96f, false);

            int textColor = action.destructive ? Color.parseColor("#FF453A") : Color.WHITE;
            TextView lbl = new TextView(activity);
            lbl.setLayoutParams(new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            lbl.setText(action.label);
            lbl.setTextColor(textColor);
            lbl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f);
            lbl.setSingleLine(true);
            lbl.setEllipsize(TextUtils.TruncateAt.END);
            row.addView(lbl);

            if (action.iconRes != 0) {
                ImageView iv = new ImageView(activity);
                LinearLayout.LayoutParams ilp = new LinearLayout.LayoutParams(iconSz, iconSz);
                ilp.setMarginStart((int) (10 * d));
                iv.setLayoutParams(ilp);
                iv.setImageResource(action.iconRes);
                iv.setColorFilter(action.destructive
                        ? Color.parseColor("#FF453A")
                        : Color.parseColor("#D1D1D6"));
                row.addView(iv);
            }

            row.setOnClickListener(v -> {
                v.performHapticFeedback(HapticFeedbackConstants.KEYBOARD_TAP);
                dismissWithAnim.run();
                if (action.onSelect != null) {
                    new Handler(Looper.getMainLooper()).postDelayed(action.onSelect, 90L);
                }
            });
            menuCard.addView(row);
        }

        column.addView(menuCard);
        backdrop.addView(column);
        backdrop.setOnClickListener(v -> dismissWithAnim.run());

        dialog.setContentView(backdrop);
        Window w = dialog.getWindow();
        if (w != null) {
            w.getDecorView().setPadding(0, 0, 0, 0);
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND
                    | WindowManager.LayoutParams.FLAG_BLUR_BEHIND);
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.dimAmount = 0.56f;
            try {
                lp.setBlurBehindRadius(Math.round(22 * d));
            } catch (Throwable ignored) {
            }
            w.setAttributes(lp);
        }

        // Initial states for bouncy popout animation
        backdrop.setAlpha(0f);
        previewCard.setAlpha(0f);
        previewCard.setScaleX(0.84f);
        previewCard.setScaleY(0.84f);

        menuCard.setAlpha(0f);
        menuCard.setScaleX(0.82f);
        menuCard.setScaleY(0.70f);
        menuCard.setTranslationY(-12 * d);

        dialog.show();

        menuCard.post(() -> {
            menuCard.setPivotX(menuCard.getWidth() * 0.5f);
            menuCard.setPivotY(0f);
            backdrop.animate().alpha(1f).setDuration(185L).setInterpolator(UiMotion.fluidEase()).start();
            previewCard.animate()
                    .withLayer()
                    .alpha(1f).scaleX(1f).scaleY(1f)
                    .setDuration(265L)
                    .setInterpolator(UiMotion.springRelease())
                    .start();
            menuCard.animate()
                    .withLayer()
                    .alpha(1f).scaleX(1f).scaleY(1f).translationY(0f)
                    .setStartDelay(24L)
                    .setDuration(295L)
                    .setInterpolator(UiMotion.springRelease())
                    .start();
        });
    }
}
