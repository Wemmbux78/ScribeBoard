/**
 * ScribeBoard - Customized Gboard Enhancement Mod
 *
 * Customized by Sahil Bhardwaj (@Wemmbux78)
 * Repository: https://github.com/Wemmbux78/ScribeBoard
 * Based on PixelBoard by Akshay Kadam (@Akshayykadam)
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.keyboard;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;


import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * High-efficiency 120Hz rendering, per-key coloring, custom font, and haptic runtime
 * for ScribeBoard.
 *
 * <p>Battery optimization design:</p>
 * <ul>
 *   <li>Zero background threads, zero polling timers, zero network calls.</li>
 *   <li>Per-view dirty version tracking skips redundant view tree walks.</li>
 *   <li>Zero object allocations inside {@link ScribeKeyDrawable#draw(Canvas)}.</li>
 *   <li>Pure #000000 OLED backdrop option saves AMOLED display power.</li>
 * </ul>
 */
public final class ScribeBoardStudioRuntime {
    private static final String TAG = "ScribeBoardRuntime";
    private static final String SOFT_KEY_CLASS_SUFFIX = ".SoftKeyView";
    private static final String TOOLBAR_HOLDER_ID = "keyboard_header_view_holder";

    private static final int[] PRISM_PALETTE = new int[] {
            0xFFFF2E63, 0xFF00E5FF, 0xFFFFD600, 0xFF76FF03, 0xFFD500F9, 0xFFFF6D00
    };
    private static int prismCursor = 0;

    private static final Map<View, Integer> styledKeyVersions =
            Collections.synchronizedMap(new WeakHashMap<View, Integer>());
    private static final Map<View, String> styledKeyTokens =
            Collections.synchronizedMap(new WeakHashMap<View, String>());
    private static final Map<View, ValueAnimator> activeGlowAnimators =
            Collections.synchronizedMap(new WeakHashMap<View, ValueAnimator>());

    private static volatile Vibrator cachedVibrator;
    private static volatile boolean vibratorLookedUp;

    private ScribeBoardStudioRuntime() {
    }

    /** Schedules lightweight styling once per keyboard layout pass. */
    public static void onKeyboardView(View view) {
        if (view == null) {
            return;
        }
        try {
            Context ctx = view.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);
            if (!config.enabled && customFont == null) {
                return;
            }
            view.post(() -> applyToKeyboardRoot(view.getRootView()));
        } catch (Throwable t) {
            Log.w(TAG, "onKeyboardView failed", t);
        }
    }

    /** Applies OLED background, per-key colors, and custom keycap font cleanly. */
    public static void applyToKeyboardRoot(View root) {
        if (root == null || !root.isAttachedToWindow()) {
            return;
        }
        try {
            Context ctx = root.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);
            if (!config.enabled && customFont == null) {
                return;
            }
            if (config.enabled && config.oledBackground) {
                applyOledBackdrop(root);
            }
            walkAndStyle(root, config, customFont, false);
        } catch (Throwable t) {
            Log.w(TAG, "applyToKeyboardRoot failed", t);
        }
    }

    /** Applies custom font to key preview popups (BasicPopupView) without touching typed text. */
    public static void onPopupView(View popup) {
        if (popup == null) {
            return;
        }
        try {
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(popup.getContext());
            if (customFont != null) {
                applyFontRecursively(popup, customFont);
            }
        } catch (Throwable ignored) {
        }
    }

    /**
     * Handles ScribeBoard's 120Hz keypress animations.
     *
     * @return {@code true} if ScribeBoard handled the press animation (suppressing stock bounce),
     *         {@code false} to let standard Elastic Bounce run.
     */
    public static boolean onSoftKeyPressed(View key, boolean pressed) {
        if (key == null || !key.isAttachedToWindow() || key.getVisibility() != View.VISIBLE) {
            return false;
        }
        try {
            Context ctx = key.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            if (!config.enabled) {
                return false;
            }
            String anim = config.animStyle;
            if (ScribeBoardStudioSettings.ANIM_OFF.equals(anim)) {
                return true; // Suppress animation for zero-overhead max battery mode
            }
            if (ScribeBoardStudioSettings.ANIM_ELASTIC_BOUNCE.equals(anim)) {
                return false; // Let M3ExpressiveMotion spring bounce handle it
            }

            Drawable bg = key.getBackground();
            if (!(bg instanceof ScribeKeyDrawable)) {
                styleSingleKey(key, config, ScribeBoardStudioSettings.getCustomFont(ctx));
                bg = key.getBackground();
            }
            if (bg instanceof ScribeKeyDrawable) {
                ScribeKeyDrawable drawable = (ScribeKeyDrawable) bg;
                if (ScribeBoardStudioSettings.ANIM_CHROMA_GLOW.equals(anim)) {
                    animateDrawablePulse(key, drawable, pressed, false);
                } else if (ScribeBoardStudioSettings.ANIM_PRISM_WASH.equals(anim)) {
                    animateDrawablePulse(key, drawable, pressed, true);
                }
            }
            int width = key.getWidth();
            int height = key.getHeight();
            if (width > 0 && height > 0 && M3ExpressiveMotion.shouldAnimate(ctx)) {
                key.setPivotX(width * 0.5f);
                key.setPivotY(height * 0.5f);
                key.animate().cancel();
                if (pressed) {
                    key.animate()
                            .scaleX(0.95f)
                            .scaleY(0.95f)
                            .setDuration(40L)
                            .setInterpolator(M3ExpressiveMotion.pressIn())
                            .start();
                } else {
                    key.animate()
                            .scaleX(1.0f)
                            .scaleY(1.0f)
                            .setDuration(130L)
                            .setInterpolator(M3ExpressiveMotion.spatialFast())
                            .start();
                }
            }
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "onSoftKeyPressed failed", t);
            return false;
        }
    }

    /** Performs user-configured tactile haptic feedback on keypress. */
    public static boolean performConfiguredHapticFeedback(View view, int feedbackConstant) {
        if (view == null) {
            return false;
        }
        try {
            Context ctx = view.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            String strength = config.hapticStrength;
            if (!ScribeBoardStudioSettings.HAPTIC_DEFAULT.equals(strength)
                    && Build.VERSION.SDK_INT >= 26 && ctx != null) {
                Vibrator vibrator = getVibrator(ctx);
                if (vibrator != null && vibrator.hasVibrator()) {
                    VibrationEffect effect = buildVibrationEffect(strength);
                    if (effect != null) {
                        vibrator.vibrate(effect);
                        return true;
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        try {
            return view.performHapticFeedback(feedbackConstant, 1 /* FLAG_IGNORE_GLOBAL_SETTING */);
        } catch (Throwable t) {
            return view.performHapticFeedback(feedbackConstant);
        }
    }

    private static Vibrator getVibrator(Context context) {
        if (vibratorLookedUp) {
            return cachedVibrator;
        }
        vibratorLookedUp = true;
        try {
            Context app = context.getApplicationContext() != null ? context.getApplicationContext() : context;
            Object svc = app.getSystemService(Context.VIBRATOR_SERVICE);
            if (svc instanceof Vibrator) {
                cachedVibrator = (Vibrator) svc;
            }
        } catch (Throwable ignored) {
        }
        return cachedVibrator;
    }

    private static VibrationEffect buildVibrationEffect(String strength) {
        if (Build.VERSION.SDK_INT < 26) {
            return null;
        }
        if (ScribeBoardStudioSettings.HAPTIC_LIGHT.equals(strength)) {
            return VibrationEffect.createOneShot(8L, 70);
        }
        if (ScribeBoardStudioSettings.HAPTIC_CRISP.equals(strength)) {
            if (Build.VERSION.SDK_INT >= 29) {
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK);
            }
            return VibrationEffect.createOneShot(12L, 130);
        }
        if (ScribeBoardStudioSettings.HAPTIC_MECHANICAL.equals(strength)) {
            return VibrationEffect.createOneShot(16L, 185);
        }
        if (ScribeBoardStudioSettings.HAPTIC_STRONG.equals(strength)) {
            if (Build.VERSION.SDK_INT >= 29) {
                return VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK);
            }
            return VibrationEffect.createOneShot(22L, 235);
        }
        return null;
    }

    private static void animateDrawablePulse(View key, ScribeKeyDrawable drawable,
            boolean pressed, boolean prismMode) {
        ValueAnimator prev = activeGlowAnimators.remove(key);
        if (prev != null) {
            prev.cancel();
        }
        if (pressed) {
            int pulseColor = prismMode
                    ? PRISM_PALETTE[(prismCursor++) % PRISM_PALETTE.length]
                    : deriveChromaGlowColor(drawable.getBaseFill(), drawable.getBaseBorder());
            drawable.setPulseState(pulseColor, prismMode ? 0.85f : 1.0f, prismMode);
        } else {
            float startStrength = drawable.getPulseStrength();
            if (startStrength <= 0.01f) {
                drawable.clearPulse();
                return;
            }
            ValueAnimator fade = ValueAnimator.ofFloat(startStrength, 0f);
            fade.setDuration(155L);
            fade.setInterpolator(new DecelerateInterpolator(1.6f));
            fade.addUpdateListener(anim -> {
                float val = (Float) anim.getAnimatedValue();
                drawable.updatePulseStrength(val);
            });
            activeGlowAnimators.put(key, fade);
            fade.start();
        }
    }

    private static int deriveChromaGlowColor(int fillColor, int borderColor) {
        if (Color.red(borderColor) + Color.green(borderColor) + Color.blue(borderColor) > 220) {
            return borderColor;
        }
        float[] hsv = new float[3];
        Color.colorToHSV(fillColor, hsv);
        if (hsv[1] < 0.25f) {
            return 0xFF00E5FF;
        }
        hsv[2] = Math.min(1.0f, hsv[2] + 0.35f);
        return Color.HSVToColor(hsv);
    }

    private static void applyOledBackdrop(View root) {
        applyOledTag(root, ".keyboard-background");
        applyOledTag(root, ".keyboard-base-area");
        applyOledTag(root, ".keyboard-body-area");
    }

    private static void applyOledTag(View view, String tag) {
        if (view == null) return;
        if (tag.equals(view.getTag())) {
            Drawable bg = view.getBackground();
            if (!(bg instanceof ColorDrawable) || ((ColorDrawable) bg).getColor() != Color.BLACK) {
                view.setBackgroundColor(Color.BLACK);
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyOledTag(g.getChildAt(i), tag);
            }
        }
    }

    private static void walkAndStyle(View view, ScribeBoardStudioSettings.ConfigSnapshot config,
            Typeface customFont, boolean insideToolbar) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        boolean isToolbar = insideToolbar || isToolbarHolder(view);
        if (view.getClass().getName().endsWith(SOFT_KEY_CLASS_SUFFIX)) {
            if (!isToolbar) {
                styleSingleKey(view, config, customFont);
            } else if (customFont != null) {
                applyFontRecursively(view, customFont);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                walkAndStyle(group.getChildAt(i), config, customFont, isToolbar);
            }
        }
    }

    private static void styleSingleKey(View key, ScribeBoardStudioSettings.ConfigSnapshot config,
            Typeface customFont) {
        if (customFont != null) {
            applyFontRecursively(key, customFont);
        }
        if (!config.enabled) {
            return;
        }
        String token = resolveKeyToken(key);
        Integer prevVer = styledKeyVersions.get(key);
        String prevTok = styledKeyTokens.get(key);
        if (prevVer != null && prevVer.intValue() == config.version
                && token.equals(prevTok) && (key.getBackground() instanceof ScribeKeyDrawable)) {
            return;
        }

        String category = categorizeKey(token, key);
        ScribeBoardStudioSettings.KeyStyle style =
                ScribeBoardStudioSettings.resolveKeyStyle(config, token, category);
        if (style == null) {
            return;
        }

        float density = key.getResources().getDisplayMetrics().density;
        float radiusPx = config.keyRadiusDp * density;
        float strokePx = config.keyBorderDp * density;
        int insetH = Math.round(2.0f * density);
        int insetV = Math.round(3.0f * density);

        Drawable existing = key.getBackground();
        ScribeKeyDrawable drawable;
        if (existing instanceof ScribeKeyDrawable) {
            drawable = (ScribeKeyDrawable) existing;
            drawable.updateStyle(style.fillColor, style.borderColor, radiusPx, strokePx, insetH, insetV);
        } else {
            drawable = new ScribeKeyDrawable(style.fillColor, style.borderColor, radiusPx, strokePx, insetH, insetV);
            key.setBackground(drawable);
        }
        applyForegroundColors(key, style.textColor, customFont);
        styledKeyVersions.put(key, Integer.valueOf(config.version));
        styledKeyTokens.put(key, token);
    }

    private static void applyForegroundColors(View view, int textColor, Typeface customFont) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            if (tv.getCurrentTextColor() != textColor) {
                tv.setTextColor(textColor);
            }
            if (customFont != null && tv.getTypeface() != customFont) {
                tv.setTypeface(customFont);
            }
            return;
        }
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            ColorStateList csl = ColorStateList.valueOf(textColor);
            if (!csl.equals(iv.getImageTintList())) {
                iv.setImageTintList(csl);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyForegroundColors(g.getChildAt(i), textColor, customFont);
            }
        }
    }

    private static void applyFontRecursively(View view, Typeface customFont) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            if (tv.getTypeface() != customFont) {
                tv.setTypeface(customFont);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyFontRecursively(g.getChildAt(i), customFont);
            }
        }
    }

    private static boolean isToolbarHolder(View view) {
        int id = view.getId();
        if (id == View.NO_ID || (id >>> 24) == 0x01) {
            return false;
        }
        try {
            return TOOLBAR_HOLDER_ID.equals(view.getResources().getResourceEntryName(id));
        } catch (Resources.NotFoundException ignored) {
            return false;
        }
    }

    /** Identifies a Gboard SoftKeyView into a clean token like "7", "n", "space", "enter", "shift". */
    public static String resolveKeyToken(View key) {
        if (key == null) {
            return "";
        }
        int id = key.getId();
        if (id != View.NO_ID && (id >>> 24) != 0x01) {
            try {
                String entry = key.getResources().getResourceEntryName(id);
                if (entry != null) {
                    if (entry.contains("ime_action")) return "enter";
                    if (entry.contains("del") || entry.contains("backspace")) return "backspace";
                    if (entry.contains("shift")) return "shift";
                    if (entry.contains("space")) return "space";
                    if (entry.contains("symbol")) return "?123";
                    if (entry.contains("language") || entry.contains("globe")) return "globe";
                    if (entry.contains("emoji")) return "emoji";
                }
            } catch (Resources.NotFoundException ignored) {
            }
        }
        String label = findPrimaryText(key);
        if (label != null && !label.isEmpty()) {
            return ScribeBoardStudioSettings.normalizeKeyToken(label);
        }
        CharSequence desc = key.getContentDescription();
        if (desc != null && desc.length() > 0) {
            String d = desc.toString().toLowerCase(Locale.ROOT);
            if (d.contains("delete") || d.contains("backspace")) return "backspace";
            if (d.contains("shift") || d.contains("caps")) return "shift";
            if (d.contains("space")) return "space";
            if (d.contains("enter") || d.contains("search") || d.contains("send") || d.contains("go") || d.contains("done")) return "enter";
            if (d.contains("symbol") || d.contains("123")) return "?123";
            if (d.contains("emoji")) return "emoji";
            if (d.contains("language") || d.contains("next language")) return "globe";
            return ScribeBoardStudioSettings.normalizeKeyToken(d);
        }
        return "";
    }

    private static String findPrimaryText(View view) {
        if (view instanceof TextView) {
            CharSequence text = ((TextView) view).getText();
            if (text != null && text.length() > 0) {
                String s = text.toString().trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            String best = null;
            for (int i = 0; i < g.getChildCount(); i++) {
                String candidate = findPrimaryText(g.getChildAt(i));
                if (candidate != null && !candidate.isEmpty()) {
                    if (best == null || (best.length() == 1 && Character.isDigit(best.charAt(0)) && !Character.isDigit(candidate.charAt(0)))) {
                        best = candidate;
                    }
                }
            }
            return best;
        }
        return null;
    }

    public static String categorizeKey(String token, View key) {
        if (token == null || token.isEmpty()) {
            return "modifier";
        }
        if (token.length() == 1 && Character.isDigit(token.charAt(0))) {
            return "number";
        }
        if ("shift".equals(token) || "backspace".equals(token) || "enter".equals(token)
                || "?123".equals(token) || "abc".equals(token) || "globe".equals(token)
                || "emoji".equals(token) || "=\\<".equals(token)) {
            return "modifier";
        }
        return "letter";
    }

    /**
     * Zero-allocation custom keycap drawable implementing {@link KeyboardThemeColors.ModOwnedDrawable}
     * so Gboard's color sampler ignores it and 120Hz redraws stay allocation-free.
     */
    static final class ScribeKeyDrawable extends Drawable implements KeyboardThemeColors.ModOwnedDrawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF drawRect = new RectF();

        private int baseFill;
        private int baseBorder;
        private float radiusPx;
        private float strokePx;
        private int insetH;
        private int insetV;

        private int pulseColor;
        private float pulseStrength;
        private boolean prismWash;

        ScribeKeyDrawable(int fill, int border, float radiusPx, float strokePx, int insetH, int insetV) {
            fillPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            updateStyle(fill, border, radiusPx, strokePx, insetH, insetV);
        }

        void updateStyle(int fill, int border, float radiusPx, float strokePx, int insetH, int insetV) {
            this.baseFill = fill;
            this.baseBorder = border;
            this.radiusPx = radiusPx;
            this.strokePx = strokePx;
            this.insetH = insetH;
            this.insetV = insetV;
            fillPaint.setColor(fill);
            borderPaint.setColor(border);
            borderPaint.setStrokeWidth(strokePx);
            invalidateSelf();
        }

        int getBaseFill() { return baseFill; }
        int getBaseBorder() { return baseBorder; }
        float getPulseStrength() { return pulseStrength; }

        void setPulseState(int color, float strength, boolean prismWash) {
            this.pulseColor = color;
            this.pulseStrength = strength;
            this.prismWash = prismWash;
            invalidateSelf();
        }

        void updatePulseStrength(float strength) {
            this.pulseStrength = Math.max(0f, Math.min(1f, strength));
            invalidateSelf();
        }

        void clearPulse() {
            this.pulseStrength = 0f;
            invalidateSelf();
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            float halfStroke = strokePx * 0.5f;
            drawRect.set(
                    bounds.left + insetH + halfStroke,
                    bounds.top + insetV + halfStroke,
                    bounds.right - insetH - halfStroke,
                    bounds.bottom - insetV - halfStroke);
        }

        @Override
        public void draw(Canvas canvas) {
            if (drawRect.isEmpty()) {
                return;
            }
            canvas.drawRoundRect(drawRect, radiusPx, radiusPx, fillPaint);

            if (pulseStrength > 0.01f) {
                if (prismWash) {
                    pulsePaint.setStyle(Paint.Style.FILL);
                    int a = Math.round(180 * pulseStrength);
                    pulsePaint.setColor((pulseColor & 0x00FFFFFF) | (a << 24));
                    canvas.drawRoundRect(drawRect, radiusPx, radiusPx, pulsePaint);
                } else {
                    pulsePaint.setStyle(Paint.Style.FILL);
                    int innerA = Math.round(55 * pulseStrength);
                    pulsePaint.setColor((pulseColor & 0x00FFFFFF) | (innerA << 24));
                    canvas.drawRoundRect(drawRect, radiusPx, radiusPx, pulsePaint);

                    pulsePaint.setStyle(Paint.Style.STROKE);
                    pulsePaint.setStrokeWidth(Math.max(strokePx * 2.2f, 4.5f));
                    int rimA = Math.round(255 * pulseStrength);
                    pulsePaint.setColor((pulseColor & 0x00FFFFFF) | (rimA << 24));
                    canvas.drawRoundRect(drawRect, radiusPx, radiusPx, pulsePaint);
                }
            }

            if (strokePx > 0.1f) {
                canvas.drawRoundRect(drawRect, radiusPx, radiusPx, borderPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            borderPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            borderPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
