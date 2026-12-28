package app.memos.android;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.View;
import android.widget.EditText;
import android.widget.ProgressBar;
import android.widget.TextView;

final class ThemeUi {
    private static final int UPDATE_DOT_COLOR = 0xFFE5484D;

    private ThemeUi() {
    }

    static void applySettingsSheet(View content, ThemePalette palette) {
        Context context = content.getContext();
        content.setBackground(topRounded(context, palette.surfaceColor, 28f));

        View handle = content.findViewById(R.id.settings_handle);
        if (handle != null) {
            handle.setBackground(roundedRect(context, palette.lineColor, 2f, 0, 0f));
        }

        TextView title = content.findViewById(R.id.settings_title);
        if (title != null) {
            title.setTextColor(palette.textColor);
        }

        TextView subtitle = content.findViewById(R.id.settings_subtitle);
        if (subtitle != null) {
            subtitle.setTextColor(palette.secondaryTextColor);
        }

        TextView updateButton = content.findViewById(R.id.settings_update_button);
        if (updateButton != null) {
            updateButton.setBackground(buttonBackground(context, palette.wellColor,
                    ThemePalette.pressedColor(palette.wellColor, palette.textColor),
                    ThemePalette.disabledColor(palette.wellColor, palette.surfaceColor),
                    21f, palette.lineColor, 1f));
            updateButton.setTextColor(palette.textColor);
        }

        View updateDot = content.findViewById(R.id.settings_update_dot);
        if (updateDot != null) {
            updateDot.setBackground(circle(context, UPDATE_DOT_COLOR, palette.surfaceColor, 2f));
        }

        EditText urlInput = content.findViewById(R.id.settings_url_input);
        if (urlInput != null) {
            urlInput.setBackground(inputBackground(context, palette));
            urlInput.setTextColor(palette.textColor);
            urlInput.setHintTextColor(palette.secondaryTextColor);
        }

        TextView error = content.findViewById(R.id.settings_error);
        if (error != null) {
            error.setTextColor(palette.dangerColor);
        }

        TextView saveButton = content.findViewById(R.id.settings_save_button);
        if (saveButton != null) {
            saveButton.setBackground(buttonBackground(context, palette.primaryColor,
                    ThemePalette.pressedColor(palette.primaryColor, palette.onPrimaryColor),
                    ThemePalette.disabledColor(palette.primaryColor, palette.surfaceColor),
                    14f, 0, 0f));
            saveButton.setTextColor(buttonTextColors(palette.onPrimaryColor, palette.secondaryTextColor));
        }

        ProgressBar progress = content.findViewById(R.id.settings_progress);
        if (progress != null) {
            progress.setIndeterminateTintList(ColorStateList.valueOf(palette.onPrimaryColor));
        }

        styleSecondaryButton(content.findViewById(R.id.settings_reload_button), context, palette);
        styleSecondaryButton(content.findViewById(R.id.settings_cache_button), context, palette);
        styleFlatButton(content.findViewById(R.id.settings_clear_button), context, palette,
                palette.dangerColor);
        styleFlatButton(content.findViewById(R.id.settings_cancel_button), context, palette,
                palette.secondaryTextColor);
    }

    static void applyConfirmDialog(View content, ThemePalette palette) {
        Context context = content.getContext();
        content.setBackground(topRounded(context, palette.surfaceColor, 28f));

        View handle = content.findViewById(R.id.confirm_handle);
        if (handle != null) {
            handle.setBackground(roundedRect(context, palette.lineColor, 2f, 0, 0f));
        }

        TextView title = content.findViewById(R.id.confirm_title);
        if (title != null) {
            title.setTextColor(palette.textColor);
        }

        TextView message = content.findViewById(R.id.confirm_message);
        if (message != null) {
            message.setTextColor(palette.secondaryTextColor);
        }

        styleSecondaryButton(content.findViewById(R.id.confirm_cancel_button), context, palette);

        TextView ok = content.findViewById(R.id.confirm_ok_button);
        if (ok != null) {
            ok.setBackground(buttonBackground(context, palette.dangerColor,
                    ThemePalette.pressedColor(palette.dangerColor, onColor(palette.dangerColor)),
                    ThemePalette.disabledColor(palette.dangerColor, palette.surfaceColor),
                    14f, 0, 0f));
            ok.setTextColor(onColor(palette.dangerColor));
        }
    }

    private static void styleSecondaryButton(View button, Context context, ThemePalette palette) {
        if (button == null) {
            return;
        }
        button.setBackground(buttonBackground(context, palette.wellColor,
                ThemePalette.pressedColor(palette.wellColor, palette.textColor),
                ThemePalette.disabledColor(palette.wellColor, palette.surfaceColor),
                14f, 0, 0f));
        ((TextView) button).setTextColor(buttonTextColors(palette.textColor, palette.secondaryTextColor));
    }

    private static void styleFlatButton(View button, Context context, ThemePalette palette, int textColor) {
        if (button == null) {
            return;
        }
        button.setBackground(buttonBackground(context, 0x00000000,
                ThemePalette.pressedColor(palette.surfaceColor, palette.textColor),
                0x00000000, 14f, 0, 0f));
        ((TextView) button).setTextColor(buttonTextColors(textColor, palette.secondaryTextColor));
    }

    static int onColor(int background) {
        return ThemeColor.prefersLightIcons(background) ? 0xFFFFFFFF : 0xFF1A1A1A;
    }

    static Drawable cardBackground(Context context, ThemePalette palette) {
        return roundedRect(context, palette.surfaceColor, 18f, palette.lineColor, 1f);
    }

    static ColorStateList buttonTextColors(int enabled, int disabled) {
        return new ColorStateList(
                new int[][]{
                        new int[]{-android.R.attr.state_enabled},
                        new int[]{}
                },
                new int[]{disabled, enabled});
    }

    static Drawable buttonBackground(Context context, int fill, int pressed, int disabled,
                                     float radiusDp, int strokeColor, float strokeDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setCornerRadius(dp(context, radiusDp));
        if (strokeDp > 0f) {
            shape.setStroke(Math.max(1, Math.round(dp(context, strokeDp))), strokeColor);
        }
        shape.setColor(new ColorStateList(
                new int[][]{
                        new int[]{-android.R.attr.state_enabled},
                        new int[]{android.R.attr.state_pressed},
                        new int[]{}
                },
                new int[]{disabled, pressed, fill}));
        return shape;
    }

    private static Drawable inputBackground(Context context, ThemePalette palette) {
        GradientDrawable focused = new GradientDrawable();
        focused.setShape(GradientDrawable.RECTANGLE);
        focused.setCornerRadius(dp(context, 14f));
        focused.setColor(palette.keyColor);
        focused.setStroke(Math.max(1, Math.round(dp(context, 2f))), palette.primaryColor);

        GradientDrawable normal = new GradientDrawable();
        normal.setShape(GradientDrawable.RECTANGLE);
        normal.setCornerRadius(dp(context, 14f));
        normal.setColor(palette.keyColor);
        normal.setStroke(Math.max(1, Math.round(dp(context, 1f))), palette.lineColor);

        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused}, focused);
        states.addState(new int[]{}, normal);
        return states;
    }

    private static GradientDrawable topRounded(Context context, int fill, float radiusDp) {
        float r = dp(context, radiusDp);
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(fill);
        shape.setCornerRadii(new float[]{r, r, r, r, 0f, 0f, 0f, 0f});
        return shape;
    }

    private static GradientDrawable roundedRect(Context context, int fill, float radiusDp,
                                                int strokeColor, float strokeDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.RECTANGLE);
        shape.setColor(fill);
        shape.setCornerRadius(dp(context, radiusDp));
        if (strokeDp > 0f) {
            shape.setStroke(Math.max(1, Math.round(dp(context, strokeDp))), strokeColor);
        }
        return shape;
    }

    private static GradientDrawable circle(Context context, int fill, int strokeColor, float strokeDp) {
        GradientDrawable shape = new GradientDrawable();
        shape.setShape(GradientDrawable.OVAL);
        shape.setColor(fill);
        if (strokeDp > 0f) {
            shape.setStroke(Math.max(1, Math.round(dp(context, strokeDp))), strokeColor);
        }
        return shape;
    }

    private static float dp(Context context, float value) {
        return value * context.getResources().getDisplayMetrics().density;
    }
}