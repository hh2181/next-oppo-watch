package io.github.nextoppowatch.app;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.Button;

public final class WatchStyle {
    public static final int BACKGROUND = 0xff000000;
    public static final int SURFACE = 0xff242424;
    public static final int RAISED = 0xff2c2c2c;
    public static final int ACTIVE = 0xff203d2d;
    public static final int TEXT = 0xfff3f4f4;
    public static final int MUTED = 0xffa9adb0;
    public static final int ACCENT = 0xff73dfaa;
    public static final int ACCENT_TEXT = 0xff102417;
    public static final int WARNING = 0xffefbf76;
    public static final int CAUTION = 0xff3a2b19;
    public static final int DANGER = 0xfff2acac;
    public static final int DANGER_SURFACE = 0xff402425;
    public static final int CARD_RADIUS = 14;
    public static final int GAP = 8;

    private WatchStyle() {}

    public static int dp(Context context, float value) {
        return Math.round(value * context.getResources().getDisplayMetrics().density);
    }

    public static int pageInset(Context context) {
        int width = context.getResources().getConfiguration().screenWidthDp;
        return dp(context, width <= 211 ? 14 : 18);
    }

    public static GradientDrawable fill(Context context, int color, int radius) {
        GradientDrawable shape = new GradientDrawable();
        shape.setCornerRadius(dp(context, radius));
        shape.setColor(color);
        return shape;
    }

    public static RippleDrawable touch(Context context, int fill, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x24ffffff),
                fill(context, fill, radius), fill(context, 0xffffffff, radius));
    }

    public static void styleButton(Button button, int fill, int foreground) {
        button.setStateListAnimator(null);
        button.setBackground(touch(button.getContext(), fill, 12));
        button.setTextColor(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[0]},
                new int[]{fill == ACCENT ? 0xff365c45 : 0xff888b8e, foreground}));
    }
}
