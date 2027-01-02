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
import android.graphics.Bitmap;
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
import android.os.Handler;
import android.os.Looper;
import android.os.Vibrator;
import android.util.TypedValue;
import android.text.TextPaint;
import android.util.Log;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * High-efficiency 120Hz rendering, per-key coloring (with independent Fill/Border/Label
 * toggles), universal optical font centering, and haptic runtime for ScribeBoard.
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
    private static final Map<View, Integer> translucentStockKeys =
            Collections.synchronizedMap(new WeakHashMap<View, Integer>());
    private static final Map<TextView, ColorStateList> originalTextColors =
            Collections.synchronizedMap(new WeakHashMap<TextView, ColorStateList>());
    private static final Map<ImageView, ColorStateList> originalImageTints =
            Collections.synchronizedMap(new WeakHashMap<ImageView, ColorStateList>());
    private static final Map<TextView, Typeface> originalTypefaces =
            Collections.synchronizedMap(new WeakHashMap<TextView, Typeface>());
    private static final Map<TextView, Float> originalTextSizes =
            Collections.synchronizedMap(new WeakHashMap<TextView, Float>());
    private static final Map<TextView, Boolean> originalFakeBold =
            Collections.synchronizedMap(new WeakHashMap<TextView, Boolean>());
    private static final Map<View, ValueAnimator> activeGlowAnimators =
            Collections.synchronizedMap(new WeakHashMap<View, ValueAnimator>());

    /** Cached optical (dx, dy) alignment per (Typeface, rounded textSize, isLowercase) for zero-GC 120Hz. */
    private static final Map<Long, float[]> opticalOffsetCache =
            Collections.synchronizedMap(new HashMap<Long, float[]>());
    private static volatile Typeface cachedOffsetFont;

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
            view.post(() -> applyToKeyboardRoot(view.getRootView()));
        } catch (Throwable t) {
            Log.w(TAG, "onKeyboardView failed", t);
        }
    }

    /** Applies Background Media / OLED backdrop (or restores Gboard native theme), per-key colors, and custom font. */
    public static void applyToKeyboardRoot(View root) {
        if (root == null || !root.isAttachedToWindow()) {
            return;
        }
        try {
            Context ctx = root.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);
            ScribeBoardBackgroundMediaRuntime.applyBackground(root, config);
            if (!ScribeBoardStudioSettings.hasAnyVisualStyling(config) && customFont == null) {
                if (!styledKeyDrawables.isEmpty() || !originalTypefaces.isEmpty() || !translucentStockKeys.isEmpty()) {
                    walkAndStyle(root, config, null, false);
                }
                return;
            }
            walkAndStyle(root, config, customFont, false);
        } catch (Throwable t) {
            Log.w(TAG, "applyToKeyboardRoot failed", t);
        }
    }

    /** Applies custom font + optical centering to key preview popups (BasicPopupView). */
    public static void onPopupView(View popup) {
        if (popup == null) {
            return;
        }
        try {
            Context ctx = popup.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot cfg = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);
            float hintThresholdPx = 14.5f * popup.getResources().getDisplayMetrics().scaledDensity;
            applyFontAndCenteringRecursively(popup, customFont, cfg.fontScalePercent, hintThresholdPx);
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
        if (pressed) {
            ScribeBoardBackgroundMediaRuntime.onUserActivity();
        }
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

    /**
     * Plays a realistic ~0.8-second typing preview burst (4 quick keypress taps) using
     * the exact haptic profile selected by the user in Settings.
     */
    public static void previewHapticStrength(View anchor, String strength) {
        if (anchor == null) {
            return;
        }
        Context ctx = anchor.getContext();
        Handler handler = new Handler(Looper.getMainLooper());
        long[] delaysMs = new long[] {0L, 180L, 360L, 540L};
        for (long delay : delaysMs) {
            handler.postDelayed(() -> triggerSingleHapticPulse(anchor, ctx, strength), delay);
        }
    }

    private static void triggerSingleHapticPulse(View anchor, Context ctx, String strength) {
        try {
            if (!ScribeBoardStudioSettings.HAPTIC_DEFAULT.equals(strength)
                    && Build.VERSION.SDK_INT >= 26 && ctx != null) {
                Vibrator vibrator = getVibrator(ctx);
                if (vibrator != null && vibrator.hasVibrator()) {
                    VibrationEffect effect = buildVibrationEffect(strength);
                    if (effect != null) {
                        vibrator.vibrate(effect);
                        return;
                    }
                }
            }
            if (anchor != null) {
                anchor.performHapticFeedback(
                        android.view.HapticFeedbackConstants.KEYBOARD_TAP,
                        1 /* FLAG_IGNORE_GLOBAL_SETTING */);
            }
        } catch (Throwable ignored) {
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

    public static boolean isHeaderOrNonTypingKey(View key) {
        if (key == null) {
            return true;
        }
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
        float hintThresholdPx = 14.5f * key.getResources().getDisplayMetrics().scaledDensity;
        applyFontAndCenteringRecursively(key, customFont, config.fontScalePercent, hintThresholdPx);

        if (!config.enabled) {
            restoreOriginalKeyIfStyled(key);
            return;
        }
        String token = resolveKeyToken(key);
        String category = categorizeKey(token, key);
        boolean bgMediaActive = config.enabled
                && !ScribeBoardStudioSettings.BG_MEDIA_NONE.equals(config.bgMediaMode);
        ScribeBoardStudioSettings.KeyStyle style =
                ScribeBoardStudioSettings.resolveKeyStyle(config, token, category);
        if (style == null) {
            restoreOriginalKeyIfStyled(key);
            applyStockKeyOpacityForMedia(key, bgMediaActive, config.bgKeyOpacityPercent);
            return;
        }
        clearStockKeyOpacity(key);

        ScribeKeyDrawable existingDrawable = styledKeyDrawables.get(key);
        Integer prevVer = styledKeyVersions.get(key);
        String prevTok = styledKeyTokens.get(key);
        if (prevVer != null && prevVer.intValue() == config.version
                && token.equals(prevTok)
                && (existingDrawable != null || (!style.fillEnabled && !style.borderEnabled))) {
            return;
        }

        boolean needsCustomBackground = style.fillEnabled || style.borderEnabled;
        if (!needsCustomBackground) {
            restoreBackgroundOnly(key);
        } else {
            View bgTarget = findInnerBackgroundTarget(key);
            boolean isInnerChild = (bgTarget != null);
            if (bgTarget == null) {
                bgTarget = key;
            }

            float density = key.getResources().getDisplayMetrics().density;
            float radiusPx = config.keyRadiusDp * density;
            // Per-key borderEnabled strictly controls whether THIS key shows a border!
            float strokePx;
            if (!style.borderEnabled) {
                strokePx = 0f;
            } else if (config.keyBorderDp <= 1) {
                strokePx = 0.9f * density;
            } else {
                strokePx = config.keyBorderDp * density;
            }

            int insetL, insetT, insetR, insetB;
            Drawable currentBg = bgTarget.getBackground();
            if (currentBg instanceof ScribeKeyDrawable) {
                ScribeKeyDrawable prev = (ScribeKeyDrawable) currentBg;
                if (!prev.measuredFromStock && bgTarget.getWidth() > 4 && bgTarget.getHeight() > 4
                        && prev.stockFallback != null) {
                    int[] m = measureVisualInsets(prev.stockFallback, bgTarget, isInnerChild, density);
                    insetL = m[0];
                    insetT = m[1];
                    insetR = m[2];
                    insetB = m[3];
                    prev.measuredFromStock = (m[4] == 1);
                } else {
                    insetL = prev.insetL;
                    insetT = prev.insetT;
                    insetR = prev.insetR;
                    insetB = prev.insetB;
                }
            } else {
                int[] m = measureVisualInsets(currentBg, bgTarget, isInnerChild, density);
                insetL = m[0];
                insetT = m[1];
                insetR = m[2];
                insetB = m[3];
            }

            if (!originalKeyBackgrounds.containsKey(key) && currentBg != null
                    && !(currentBg instanceof ScribeKeyDrawable)) {
                originalKeyBackgrounds.put(key, currentBg);
            }
            Drawable stockBg = originalKeyBackgrounds.get(key);
            clearDuplicateBackgrounds(key, bgTarget);

            ScribeKeyDrawable drawable;
            int effectiveFill = style.fillColor;
            if (bgMediaActive && config.bgKeyOpacityPercent < 100) {
                int fillAlpha = Math.max(200, Math.round((config.bgKeyOpacityPercent / 100f) * 255f));
                effectiveFill = (effectiveFill & 0x00FFFFFF) | (fillAlpha << 24);
            }
            if (currentBg instanceof ScribeKeyDrawable) {
                drawable = (ScribeKeyDrawable) currentBg;
                drawable.updateStyle(style.fillEnabled, effectiveFill,
                        style.borderEnabled, style.borderColor,
                        radiusPx, strokePx, insetL, insetT, insetR, insetB, stockBg);
            } else {
                drawable = new ScribeKeyDrawable(style.fillEnabled, effectiveFill,
                        style.borderEnabled, style.borderColor,
                        radiusPx, strokePx, insetL, insetT, insetR, insetB, stockBg);
                drawable.measuredFromStock = (bgTarget.getWidth() > 4 && bgTarget.getHeight() > 4);
                bgTarget.setBackground(drawable);
            }
            styledKeyTargets.put(key, bgTarget);
            styledKeyDrawables.put(key, drawable);
        }

        if (style.textEnabled) {
            int secondaryHintColor = (style.textColor & 0x00FFFFFF) | 0x8C000000;
            applyForegroundColors(key, style.textColor, secondaryHintColor, hintThresholdPx);
        } else {
            restoreForegroundColors(key);
        }

        styledKeyVersions.put(key, Integer.valueOf(config.version));
        styledKeyTokens.put(key, token);
    }

    /**
     * Measures the exact rendered visual bounds of Gboard's stock keycap drawable (ignoring
     * internal text padding like top-right hint offsets) so custom-colored keys like 'N'
     * match neighboring stock keys ('B', 'M') pixel-for-pixel.
     *
     * @return {@code int[]{insetL, insetT, insetR, insetB, measuredFlag}}
     */
    private static int[] measureVisualInsets(Drawable drawable, View target,
            boolean isInnerChild, float density) {
        int fallbackH = isInnerChild ? 0 : Math.round(2.5f * density);
        int fallbackV = isInnerChild ? 0 : Math.round(3.5f * density);
        if (drawable == null || drawable instanceof ScribeKeyDrawable) {
            return new int[] {fallbackH, fallbackV, fallbackH, fallbackV, 0};
        }
        if (drawable instanceof ColorDrawable) {
            return new int[] {0, 0, 0, 0, 1};
        }
        int viewW = target.getWidth();
        int viewH = target.getHeight();
        if (viewW <= 4 || viewH <= 4) {
            return new int[] {fallbackH, fallbackV, fallbackH, fallbackV, 0};
        }
        int sampleW = Math.min(viewW, 160);
        int sampleH = Math.min(viewH, 160);
        Rect prevBounds = new Rect(drawable.getBounds());
        Bitmap bitmap = null;
        try {
            bitmap = Bitmap.createBitmap(sampleW, sampleH, Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(bitmap);
            drawable.setBounds(0, 0, sampleW, sampleH);
            drawable.draw(canvas);

            int[] pixels = new int[sampleW * sampleH];
            bitmap.getPixels(pixels, 0, sampleW, 0, 0, sampleW, sampleH);

            int minX = sampleW;
            int maxX = -1;
            int minY = sampleH;
            int maxY = -1;
            for (int y = 0; y < sampleH; y++) {
                int rowOff = y * sampleW;
                for (int x = 0; x < sampleW; x++) {
                    if ((pixels[rowOff + x] >>> 24) >= 40) {
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            if (maxX <= minX || maxY <= minY) {
                return new int[] {fallbackH, fallbackV, fallbackH, fallbackV, 1};
            }
            float scaleX = (float) viewW / (float) sampleW;
            float scaleY = (float) viewH / (float) sampleH;
            int insetL = Math.max(0, Math.round(minX * scaleX));
            int insetT = Math.max(0, Math.round(minY * scaleY));
            int insetR = Math.max(0, Math.round((sampleW - 1 - maxX) * scaleX));
            int insetB = Math.max(0, Math.round((sampleH - 1 - maxY) * scaleY));

            if ((viewW - insetL - insetR) < viewW * 0.55f
                    || (viewH - insetT - insetB) < viewH * 0.55f) {
                return new int[] {fallbackH, fallbackV, fallbackH, fallbackV, 1};
            }
            return new int[] {insetL, insetT, insetR, insetB, 1};
        } catch (Throwable ignored) {
            return new int[] {fallbackH, fallbackV, fallbackH, fallbackV, 0};
        } finally {
            try {
                drawable.setBounds(prevBounds);
            } catch (Throwable ignored) {
            }
            if (bitmap != null) {
                bitmap.recycle();
            }
        }
    }

    private static void restoreBackgroundOnly(View key) {
        ScribeKeyDrawable prev = styledKeyDrawables.remove(key);
        View target = styledKeyTargets.remove(key);
        Drawable orig = originalKeyBackgrounds.remove(key);
        if (prev != null && target != null && orig != null
                && target.getBackground() instanceof ScribeKeyDrawable) {
            target.setBackground(orig);
        }
    }

    private static void restoreOriginalKeyIfStyled(View key) {
        restoreBackgroundOnly(key);
        restoreForegroundColors(key);
        styledKeyVersions.remove(key);
        styledKeyTokens.remove(key);
    }

    private static void applyStockKeyOpacityForMedia(View key, boolean bgMediaActive, int opacityPercent) {
        View target = findInnerBackgroundTarget(key);
        if (target == null) {
            target = key;
        }
        Drawable bg = target.getBackground();
        if (bg == null || bg instanceof ScribeKeyDrawable) {
            return;
        }
        if (!bgMediaActive || opacityPercent >= 100) {
            clearStockKeyOpacity(key);
            return;
        }
        int targetAlpha = Math.max(60, Math.min(255, Math.round((opacityPercent / 100f) * 255f)));
        Integer prev = translucentStockKeys.get(target);
        if (prev != null && prev.intValue() == targetAlpha) {
            return;
        }
        Drawable mutated = bg.mutate();
        mutated.setAlpha(targetAlpha);
        translucentStockKeys.put(target, Integer.valueOf(targetAlpha));
    }

    private static void clearStockKeyOpacity(View key) {
        View target = findInnerBackgroundTarget(key);
        if (target == null) {
            target = key;
        }
        if (translucentStockKeys.remove(target) != null) {
            Drawable bg = target.getBackground();
            if (bg != null && !(bg instanceof ScribeKeyDrawable)) {
                bg.mutate().setAlpha(255);
            }
        }
    }

    private static void applyForegroundColors(View view, int primaryColor, int hintColor,
            float hintThresholdPx) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            if (!originalTextColors.containsKey(tv) && tv.getTextColors() != null) {
                originalTextColors.put(tv, tv.getTextColors());
            }
            int targetColor = tv.getTextSize() < hintThresholdPx ? hintColor : primaryColor;
            if (tv.getCurrentTextColor() != targetColor) {
                tv.setTextColor(targetColor);
            }
            return;
        }
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (!originalImageTints.containsKey(iv)) {
                originalImageTints.put(iv, iv.getImageTintList());
            }
            ColorStateList csl = ColorStateList.valueOf(primaryColor);
            if (!csl.equals(iv.getImageTintList())) {
                iv.setImageTintList(csl);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyForegroundColors(g.getChildAt(i), primaryColor, hintColor, hintThresholdPx);
            }
        }
    }

    private static void restoreForegroundColors(View view) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            ColorStateList orig = originalTextColors.remove(tv);
            if (orig != null) {
                tv.setTextColor(orig);
            }
            return;
        }
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            if (originalImageTints.containsKey(iv)) {
                ColorStateList orig = originalImageTints.remove(iv);
                iv.setImageTintList(orig);
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                restoreForegroundColors(g.getChildAt(i));
            }
        }
    }

    /**
     * Applies custom font and universal optical centering so keycap labels stay
     * dead-center regardless of the font's ascender/descender/lineGap metrics.
     */
    private static void applyFontAndCenteringRecursively(View view, Typeface customFont,
            int fontScalePercent, float hintThresholdPx) {
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            Float savedOrigSize = originalTextSizes.get(tv);
            float baseSizePx = savedOrigSize != null ? savedOrigSize.floatValue() : tv.getTextSize();
            boolean isPrimary = baseSizePx >= hintThresholdPx;

            if (customFont != null) {
                if (!originalTypefaces.containsKey(tv)) {
                    originalTypefaces.put(tv, tv.getTypeface());
                }
                if (!originalFakeBold.containsKey(tv)) {
                    originalFakeBold.put(tv, Boolean.valueOf(tv.getPaint().isFakeBoldText()));
                }
                if (savedOrigSize == null && baseSizePx > 0f) {
                    originalTextSizes.put(tv, Float.valueOf(baseSizePx));
                }

                // Strip Gboard's synthetic BOLD / fakeBoldText so custom fonts never render thick or chunky
                if (tv.getPaint().isFakeBoldText()) {
                    tv.getPaint().setFakeBoldText(false);
                }
                if (tv.getTypeface() != customFont || (tv.getTypeface() != null && tv.getTypeface().isBold())) {
                    tv.setTypeface(customFont, Typeface.NORMAL);
                }

                if (isPrimary) {
                    // Apply slim custom font scale (e.g. 82%) to single-char alphabet & number keycaps
                    // so thick pixel/display fonts stay crisp and never look oversized
                    CharSequence cs = tv.getText();
                    boolean isShortKeyLabel = (cs != null && cs.length() <= 2);
                    float targetScale = isShortKeyLabel ? (fontScalePercent / 100f) : 1.0f;
                    float targetSizePx = baseSizePx * targetScale;
                    if (Math.abs(tv.getTextSize() - targetSizePx) > 0.5f) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSizePx);
                    }
                    if (tv.getIncludeFontPadding()) {
                        tv.setIncludeFontPadding(false);
                    }
                    float[] shift = computeOpticalOffset(tv, customFont);
                    if (Math.abs(tv.getTranslationX() - shift[0]) > 0.25f) {
                        tv.setTranslationX(shift[0]);
                    }
                    if (Math.abs(tv.getTranslationY() - shift[1]) > 0.25f) {
                        tv.setTranslationY(shift[1]);
                    }
                }
            } else {
                // Restoring default Gboard font cleanly resets typeface, fakeBold, textSize & translation
                if (originalTypefaces.containsKey(tv)) {
                    Typeface orig = originalTypefaces.remove(tv);
                    Boolean origBold = originalFakeBold.remove(tv);
                    Float origSize = originalTextSizes.remove(tv);
                    if (origBold != null) {
                        tv.getPaint().setFakeBoldText(origBold.booleanValue());
                    }
                    tv.setTypeface(orig);
                    if (origSize != null && Math.abs(tv.getTextSize() - origSize.floatValue()) > 0.5f) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, origSize.floatValue());
                    }
                    if (isPrimary) {
                        if (!tv.getIncludeFontPadding()) {
                            tv.setIncludeFontPadding(true);
                        }
                        if (tv.getTranslationX() != 0f) tv.setTranslationX(0f);
                        if (tv.getTranslationY() != 0f) tv.setTranslationY(0f);
                    }
                }
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyFontAndCenteringRecursively(g.getChildAt(i), customFont, fontScalePercent, hintThresholdPx);
            }
        }
    }

    /**
     * Computes the exact optical (dx, dy) translation needed to visually center a custom font's
     * rendered glyphs inside a TextView with {@code includeFontPadding = false}.
     * Cached per (Typeface, textSize, lowercaseFlag) for zero allocation at 120Hz.
     */
    static float[] computeOpticalOffset(TextView tv, Typeface font) {
        if (tv == null || font == null) {
            return new float[] {0f, 0f};
        }
        if (cachedOffsetFont != font) {
            opticalOffsetCache.clear();
            cachedOffsetFont = font;
        }
        float textSize = tv.getTextSize();
        CharSequence cs = tv.getText();
        boolean isSingleLower = (cs != null && cs.length() == 1 && Character.isLowerCase(cs.charAt(0)));
        int sizeBucket = Math.round(textSize * 2f);
        long cacheKey = (((long) sizeBucket) << 1) | (isSingleLower ? 1L : 0L);

        float[] cached = opticalOffsetCache.get(cacheKey);
        if (cached != null) {
            return cached;
        }

        TextPaint paint = tv.getPaint();
        Paint.FontMetrics fm = paint.getFontMetrics();
        float lineBoxMidY = (fm.ascent + fm.descent) * 0.5f;

        Rect capBounds = new Rect();
        paint.getTextBounds("H0", 0, 2, capBounds);
        float capMidY = (capBounds.top + capBounds.bottom) * 0.5f;

        float refMidY;
        if (isSingleLower) {
            Rect lowerBounds = new Rect();
            paint.getTextBounds("nx", 0, 2, lowerBounds);
            float lowerMidY = (lowerBounds.top + lowerBounds.bottom) * 0.5f;
            // Blend lowercase body with cap height so all letters share one clean baseline
            // while keeping ascenders (t,h,d) and descenders (q,y,p,g) balanced inside the keycap.
            refMidY = (lowerMidY * 0.65f) + (capMidY * 0.35f);
        } else {
            refMidY = capMidY;
        }

        float shiftY = lineBoxMidY - refMidY;
        float maxShiftY = textSize * 0.25f;
        shiftY = Math.max(-maxShiftY, Math.min(maxShiftY, shiftY));

        // Horizontal optical check (fixes asymmetric/italic custom fonts; stays 0 for balanced fonts)
        Rect hBounds = new Rect();
        paint.getTextBounds("H", 0, 1, hBounds);
        float hAdv = paint.measureText("H");
        float shiftX = 0f;
        if (hAdv > 1f && hBounds.width() > 0) {
            float visualMidX = (hBounds.left + hBounds.right) * 0.5f;
            shiftX = (hAdv * 0.5f) - visualMidX;
            float maxShiftX = textSize * 0.12f;
            if (Math.abs(shiftX) < 0.75f) {
                shiftX = 0f;
            } else {
                shiftX = Math.max(-maxShiftX, Math.min(maxShiftX, shiftX));
            }
        }

        float[] result = new float[] {shiftX, shiftY};
        opticalOffsetCache.put(cacheKey, result);
        return result;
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
     * Zero-allocation custom keycap drawable supporting independent Fill ON/OFF
     * (preserving stock Gboard keycap background when Fill is OFF) and Border ON/OFF.
     */
    static final class ScribeKeyDrawable extends Drawable implements KeyboardThemeColors.ModOwnedDrawable {
        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pulsePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF drawRect = new RectF();

        private boolean fillEnabled;
        private int baseFill;
        private boolean borderEnabled;
        private int baseBorder;
        private float radiusPx;
        private float strokePx;
        int insetL;
        int insetT;
        int insetR;
        int insetB;
        Drawable stockFallback;
        boolean measuredFromStock;

        private int pulseColor;
        private float pulseStrength;
        private boolean prismWash;

        ScribeKeyDrawable(boolean fillEnabled, int fill, boolean borderEnabled, int border,
                float radiusPx, float strokePx, int insetL, int insetT, int insetR, int insetB,
                Drawable stockFallback) {
            fillPaint.setStyle(Paint.Style.FILL);
            borderPaint.setStyle(Paint.Style.STROKE);
            updateStyle(fillEnabled, fill, borderEnabled, border, radiusPx, strokePx,
                    insetL, insetT, insetR, insetB, stockFallback);
        }

        void updateStyle(boolean fillEnabled, int fill, boolean borderEnabled, int border,
                float radiusPx, float strokePx, int insetL, int insetT, int insetR, int insetB,
                Drawable stockFallback) {
            this.fillEnabled = fillEnabled;
            this.baseFill = fill;
            this.borderEnabled = borderEnabled;
            this.baseBorder = border;
            this.radiusPx = radiusPx;
            this.strokePx = borderEnabled ? strokePx : 0f;
            this.insetL = insetL;
            this.insetT = insetT;
            this.insetR = insetR;
            this.insetB = insetB;
            this.stockFallback = (stockFallback instanceof ScribeKeyDrawable) ? null : stockFallback;
            fillPaint.setColor(fill);
            borderPaint.setColor(border);
            borderPaint.setStrokeWidth(this.strokePx);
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
            if (stockFallback != null) {
                stockFallback.setBounds(bounds);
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
            if (fillEnabled) {
                canvas.drawRoundRect(drawRect, radiusPx, radiusPx, fillPaint);
            } else if (stockFallback != null) {
                stockFallback.draw(canvas);
            }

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

            if (borderEnabled && strokePx > 0.1f) {
                canvas.drawRoundRect(drawRect, radiusPx, radiusPx, borderPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            borderPaint.setAlpha(alpha);
            if (stockFallback != null) {
                stockFallback.setAlpha(alpha);
            }
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            borderPaint.setColorFilter(colorFilter);
            if (stockFallback != null) {
                stockFallback.setColorFilter(colorFilter);
            }
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
