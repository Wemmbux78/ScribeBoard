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
 * <p>Replaces Gboard's ACTUAL inner keycap background view (rather than stacking on
 * the outer SoftKeyView) so Enter, A/L edge keys, and rounded keycaps never double-layer
 * and always preserve Gboard's native margins and padding.</p>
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
    private static final Map<View, ScribeKeyDrawable> styledKeyDrawables =
            Collections.synchronizedMap(new WeakHashMap<View, ScribeKeyDrawable>());
    private static final Map<View, View> styledKeyTargets =
            Collections.synchronizedMap(new WeakHashMap<View, View>());
    private static final Map<View, Drawable> originalKeyBackgrounds =
            Collections.synchronizedMap(new WeakHashMap<View, Drawable>());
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
            if (!ScribeBoardStudioSettings.hasAnyVisualStyling(config) && customFont == null) {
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
            if (!ScribeBoardStudioSettings.hasAnyVisualStyling(config) && customFont == null) {
                if (!styledKeyDrawables.isEmpty()) {
                    walkAndStyle(root, config, null, false);
                }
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
        // Never style or animate top bar icons, clipboard bar, word suggestions, or emoji suggestions!
        if (isHeaderOrNonTypingKey(key)) {
            return true;
        }
        try {
            Context ctx = key.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            if (!config.enabled) {
                return false;
            }
            String anim = config.animStyle;
            if (ScribeBoardStudioSettings.ANIM_OFF.equals(anim)) {
                return true;
            }
            if (ScribeBoardStudioSettings.ANIM_ELASTIC_BOUNCE.equals(anim)) {
                return false;
            }

            ScribeKeyDrawable drawable = styledKeyDrawables.get(key);
            if (drawable == null && ScribeBoardStudioSettings.hasAnyVisualStyling(config)) {
                styleSingleKey(key, config, ScribeBoardStudioSettings.getCustomFont(ctx));
                drawable = styledKeyDrawables.get(key);
            }
            if (drawable != null) {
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
            drawable.setPulseState(pulseColor, prismMode ? 0.80f : 0.95f, prismMode);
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
        if (Color.alpha(borderColor) > 100
                && (Color.red(borderColor) + Color.green(borderColor) + Color.blue(borderColor) > 260)) {
            return borderColor | 0xFF000000;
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
        applyOledTag(root, ".keyboard-header-area");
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
            Typeface customFont, boolean insideExcludedArea) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (insideExcludedArea || isExcludedContainer(view)) {
            return;
        }
        if (view.getClass().getName().endsWith(SOFT_KEY_CLASS_SUFFIX)) {
            if (!isHeaderOrNonTypingKey(view)) {
                styleSingleKey(view, config, customFont);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) {
                walkAndStyle(group.getChildAt(i), config, customFont, false);
            }
        }
    }

    /**
     * Returns {@code true} if {@code view} is any header, toolbar, suggestion strip,
     * emoji candidate bar, or clipboard panel container that must stay 100% native Gboard.
     */
    private static boolean isExcludedContainer(View view) {
        if (view == null) {
            return false;
        }
        Object tagObj = view.getTag();
        if (tagObj instanceof CharSequence) {
            String tag = tagObj.toString().toLowerCase(Locale.ROOT);
            if (tag.contains("header") || tag.contains("fast-access") || tag.contains("suggestion")
                    || tag.contains("candidate") || tag.contains("toolbar") || tag.contains("strip")) {
                return true;
            }
        }
        String cls = view.getClass().getName().toLowerCase(Locale.ROOT);
        if (cls.contains("candidate") || cls.contains("suggestion") || cls.contains("proactive")
                || cls.contains("accesspoint") || cls.contains("toolbar") || cls.contains("clipboard")
                || cls.contains("companionwidget") || cls.contains("emojipicker")
                || cls.contains("fastaccess")) {
            return true;
        }
        int id = view.getId();
        if (id != View.NO_ID && (id >>> 24) != 0x01) {
            try {
                String entry = view.getResources().getResourceEntryName(id);
                if (entry != null) {
                    String low = entry.toLowerCase(Locale.ROOT);
                    if (TOOLBAR_HOLDER_ID.equals(entry)
                            || low.contains("header")
                            || low.contains("toolbar")
                            || low.contains("access_point")
                            || low.contains("candidate")
                            || low.contains("suggestion")
                            || low.contains("proactive")
                            || low.contains("strip")
                            || low.contains("clipboard")
                            || low.contains("power_key")
                            || low.contains("fast_access")) {
                        return true;
                    }
                }
            } catch (Resources.NotFoundException ignored) {
            }
        }
        return false;
    }

    /**
     * Checks {@code key} and its parent chain to guarantee top-bar icons (Clipboard, GIF,
     * Menu, Voice) and suggestion/emoji chips are NEVER recolored or animated.
     */
    public static boolean isHeaderOrNonTypingKey(View key) {
        if (key == null) {
            return true;
        }
        // Reject emoji-only SoftKeyViews (e.g., emoji suggestions in top strip)
        String label = findPrimaryText(key);
        if (label != null && containsEmoji(label)) {
            return true;
        }
        View current = key;
        int depth = 0;
        while (current != null && depth < 14) {
            if (isExcludedContainer(current)) {
                return true;
            }
            Object parent = current.getParent();
            current = (parent instanceof View) ? (View) parent : null;
            depth++;
        }
        return false;
    }

    private static boolean containsEmoji(String text) {
        int len = text.length();
        for (int i = 0; i < len; ) {
            int cp = text.codePointAt(i);
            if ((cp >= 0x1F300 && cp <= 0x1FAFF) || (cp >= 0x2600 && cp <= 0x27BF)) {
                return true;
            }
            i += Character.charCount(cp);
        }
        return false;
    }

    /**
     * Finds the actual child View inside a SoftKeyView that renders Gboard's keycap
     * background (e.g., Enter's pill container or A/L's inset inner view), avoiding
     * TextViews and ImageViews. Returns {@code null} if the background lives on SoftKeyView itself.
     */
    private static View findInnerBackgroundTarget(View key) {
        if (!(key instanceof ViewGroup)) {
            return null;
        }
        ViewGroup group = (ViewGroup) key;
        View best = null;
        for (int i = 0; i < group.getChildCount(); i++) {
            View child = group.getChildAt(i);
            if (child.getVisibility() != View.VISIBLE
                    || child instanceof TextView
                    || child instanceof ImageView) {
                continue;
            }
            // Prefer deeper child if it holds a background drawable
            View deeper = findInnerBackgroundTarget(child);
            if (deeper != null) {
                return deeper;
            }
            if (child.getBackground() != null) {
                best = child;
            }
        }
        return best;
    }

    /** Clears any duplicate stock backgrounds on other non-icon containers inside SoftKeyView. */
    private static void clearDuplicateBackgrounds(View current, View keepTarget) {
        if (current == null || current instanceof TextView || current instanceof ImageView) {
            return;
        }
        if (current != keepTarget && current.getBackground() != null) {
            current.setBackground(null);
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                clearDuplicateBackgrounds(g.getChildAt(i), keepTarget);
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
        String category = categorizeKey(token, key);
        ScribeBoardStudioSettings.KeyStyle style =
                ScribeBoardStudioSettings.resolveKeyStyle(config, token, category);
        if (style == null) {
            restoreOriginalKeyIfStyled(key);
            return;
        }

        ScribeKeyDrawable existingDrawable = styledKeyDrawables.get(key);
        Integer prevVer = styledKeyVersions.get(key);
        String prevTok = styledKeyTokens.get(key);
        if (prevVer != null && prevVer.intValue() == config.version
                && token.equals(prevTok) && existingDrawable != null) {
            return;
        }

        View bgTarget = findInnerBackgroundTarget(key);
        boolean isInnerChild = (bgTarget != null);
        if (bgTarget == null) {
            bgTarget = key;
        }

        float density = key.getResources().getDisplayMetrics().density;
        float radiusPx = config.keyRadiusDp * density;
        // Hairline 0.85dp border for crisp modern look instead of thick chunky outlines
        float strokePx = config.keyBorderDp == 0 ? 0f
                : (config.keyBorderDp == 1 ? 0.85f * density : config.keyBorderDp * density);

        // Preserve Gboard's native insets/padding so keys never stretch or collide with symbols
        int insetL, insetT, insetR, insetB;
        Drawable currentBg = bgTarget.getBackground();
        if (currentBg instanceof ScribeKeyDrawable) {
            ScribeKeyDrawable prev = (ScribeKeyDrawable) currentBg;
            insetL = prev.insetL;
            insetT = prev.insetT;
            insetR = prev.insetR;
            insetB = prev.insetB;
        } else {
            Rect pad = new Rect();
            boolean hasPad = currentBg != null && currentBg.getPadding(pad);
            if (isInnerChild) {
                // Inner child view already carries Gboard's exact margins!
                insetL = Math.max(0, Math.min(pad.left, Math.round(3f * density)));
                insetT = Math.max(0, Math.min(pad.top, Math.round(3f * density)));
                insetR = Math.max(0, Math.min(pad.right, Math.round(3f * density)));
                insetB = Math.max(0, Math.min(pad.bottom, Math.round(3f * density)));
            } else if (hasPad && (pad.left > 0 || pad.top > 0 || pad.right > 0 || pad.bottom > 0)) {
                insetL = Math.max(Math.round(2.5f * density), Math.min(pad.left, Math.round(14f * density)));
                insetT = Math.max(Math.round(3.5f * density), Math.min(pad.top, Math.round(10f * density)));
                insetR = Math.max(Math.round(2.5f * density), Math.min(pad.right, Math.round(14f * density)));
                insetB = Math.max(Math.round(3.5f * density), Math.min(pad.bottom, Math.round(10f * density)));
            } else {
                insetL = Math.round(3.0f * density);
                insetT = Math.round(4.5f * density);
                insetR = Math.round(3.0f * density);
                insetB = Math.round(4.5f * density);
            }
        }

        // Remove any secondary stock background layers so Enter/A/L never double-draw!
        clearDuplicateBackgrounds(key, bgTarget);

        ScribeKeyDrawable drawable;
        if (currentBg instanceof ScribeKeyDrawable) {
            drawable = (ScribeKeyDrawable) currentBg;
            drawable.updateStyle(style.fillColor, style.borderColor, radiusPx, strokePx,
                    insetL, insetT, insetR, insetB);
        } else {
            if (!originalKeyBackgrounds.containsKey(key) && currentBg != null) {
                originalKeyBackgrounds.put(key, currentBg);
            }
            drawable = new ScribeKeyDrawable(style.fillColor, style.borderColor, radiusPx, strokePx,
                    insetL, insetT, insetR, insetB);
            bgTarget.setBackground(drawable);
        }

        int secondaryHintColor = (style.textColor & 0x00FFFFFF) | 0x8C000000; // 55% subtle hint alpha
        float hintThresholdPx = 14.5f * key.getResources().getDisplayMetrics().scaledDensity;
        applyForegroundColors(key, style.textColor, secondaryHintColor, hintThresholdPx, customFont);

        styledKeyTargets.put(key, bgTarget);
        styledKeyDrawables.put(key, drawable);
        styledKeyVersions.put(key, Integer.valueOf(config.version));
        styledKeyTokens.put(key, token);
    }

    private static void restoreOriginalKeyIfStyled(View key) {
        ScribeKeyDrawable prev = styledKeyDrawables.remove(key);
        View target = styledKeyTargets.remove(key);
        Drawable orig = originalKeyBackgrounds.remove(key);
        styledKeyVersions.remove(key);
        styledKeyTokens.remove(key);
        if (prev != null && target != null && orig != null
                && target.getBackground() instanceof ScribeKeyDrawable) {
            target.setBackground(orig);
        }
    }

    private static void applyForegroundColors(View view, int primaryColor, int hintColor,
            float hintThresholdPx, Typeface customFont) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            int targetColor = tv.getTextSize() < hintThresholdPx ? hintColor : primaryColor;
            if (tv.getCurrentTextColor() != targetColor) {
                tv.setTextColor(targetColor);
            }
            if (customFont != null && tv.getTypeface() != customFont) {
                tv.setTypeface(customFont);
            }
            return;
        }
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            ColorStateList csl = ColorStateList.valueOf(primaryColor);
            if (!csl.equals(iv.getImageTintList())) {
                iv.setImageTintList(csl);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyForegroundColors(g.getChildAt(i), primaryColor, hintColor, hintThresholdPx, customFont);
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
            float bestSize = -1f;
            for (int i = 0; i < g.getChildCount(); i++) {
                View child = g.getChildAt(i);
                if (child instanceof TextView) {
                    TextView tv = (TextView) child;
                    CharSequence t = tv.getText();
                    if (t != null && t.length() > 0) {
                        String s = t.toString().trim();
                        if (!s.isEmpty() && tv.getTextSize() > bestSize) {
                            best = s;
                            bestSize = tv.getTextSize();
                        }
                    }
                } else {
                    String nested = findPrimaryText(child);
                    if (nested != null && !nested.isEmpty() && best == null) {
                        best = nested;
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
        int insetL;
        int insetT;
        int insetR;
        int insetB;

        private int pulseColor;
        private float pulseStrength;
        private boolean prismWash;

        ScribeKeyDrawable(int fill, int border, float radiusPx, float strokePx,
                int insetL, int insetT, int insetR, int insetB) {
            fillPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            updateStyle(fill, border, radiusPx, strokePx, insetL, insetT, insetR, insetB);
        }

        void updateStyle(int fill, int border, float radiusPx, float strokePx,
                int insetL, int insetT, int insetR, int insetB) {
            this.baseFill = fill;
            this.baseBorder = border;
            this.radiusPx = radiusPx;
            this.strokePx = strokePx;
            this.insetL = insetL;
            this.insetT = insetT;
            this.insetR = insetR;
            this.insetB = insetB;
            fillPaint.setColor(fill);
            borderPaint.setColor(border);
            borderPaint.setStrokeWidth(strokePx);
            updateDrawRect(getBounds());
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
            updateDrawRect(bounds);
        }

        private void updateDrawRect(Rect bounds) {
            if (bounds == null || bounds.isEmpty()) {
                return;
            }
            float halfStroke = strokePx * 0.5f;
            float left = bounds.left + insetL + halfStroke;
            float top = bounds.top + insetT + halfStroke;
            float right = bounds.right - insetR - halfStroke;
            float bottom = bounds.bottom - insetB - halfStroke;
            if (right > left && bottom > top) {
                drawRect.set(left, top, right, bottom);
            } else {
                drawRect.set(bounds);
            }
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
                    int a = Math.round(170 * pulseStrength);
                    pulsePaint.setColor((pulseColor & 0x00FFFFFF) | (a << 24));
                    canvas.drawRoundRect(drawRect, radiusPx, radiusPx, pulsePaint);
                } else {
                    pulsePaint.setStyle(Paint.Style.FILL);
                    int innerA = Math.round(48 * pulseStrength);
                    pulsePaint.setColor((pulseColor & 0x00FFFFFF) | (innerA << 24));
                    canvas.drawRoundRect(drawRect, radiusPx, radiusPx, pulsePaint);

                    pulsePaint.setStyle(Paint.Style.STROKE);
                    pulsePaint.setStrokeWidth(Math.max(strokePx * 2.0f, 3.8f));
                    int rimA = Math.round(240 * pulseStrength);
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
