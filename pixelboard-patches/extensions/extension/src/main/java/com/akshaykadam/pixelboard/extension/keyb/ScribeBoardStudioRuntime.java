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
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;
import android.widget.ImageView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
    private static final Map<TextView, Float> lastAppliedTextSizes =
            Collections.synchronizedMap(new WeakHashMap<TextView, Float>());
    private static final Map<TextView, Integer> originalTextKeyHeights =
            Collections.synchronizedMap(new WeakHashMap<TextView, Integer>());
    private static final Map<View, Boolean> enterPreDrawGuarded =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Runnable> pendingDelayedRestyle =
            Collections.synchronizedMap(new WeakHashMap<View, Runnable>());
    private static final Map<TextView, Boolean> originalFakeBold =
            Collections.synchronizedMap(new WeakHashMap<TextView, Boolean>());
    private static final Map<View, Boolean> layoutListenerAttached =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Map<View, Drawable>> originalInnerBackgrounds =
            Collections.synchronizedMap(new WeakHashMap<View, Map<View, Drawable>>());
    private static final Map<Long, Float> measuredBaselineCache =
            Collections.synchronizedMap(new HashMap<Long, Float>());
    private static volatile Typeface cachedBaselineFont;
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

    /** Schedules lightweight styling once per keyboard layout pass (plus 1 catch-up pass for late-bound Gboard views). */
    public static void onKeyboardView(View view) {
        if (view == null) {
            return;
        }
        try {
            view.post(() -> applyToKeyboardRoot(view.getRootView()));
            Runnable prev = pendingDelayedRestyle.remove(view);
            if (prev != null) {
                view.removeCallbacks(prev);
            }
            Runnable followUp = () -> {
                pendingDelayedRestyle.remove(view);
                if (view.isAttachedToWindow()) {
                    applyToKeyboardRoot(view.getRootView());
                }
            };
            pendingDelayedRestyle.put(view, followUp);
            view.postDelayed(followUp, 75L);
        } catch (Throwable t) {
            Log.w(TAG, "onKeyboardView failed", t);
        }
    }

    /** Applies Background Media / OLED backdrop, contextual header Back button, per-key colors, and custom font. */
    public static void applyToKeyboardRoot(View root) {
        if (root == null || !root.isAttachedToWindow()) {
            return;
        }
        try {
            Context ctx = root.getContext();
            ScribeBoardStudioSettings.ConfigSnapshot config = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);
            ScribeBoardBackgroundMediaRuntime.applyBackground(root, config);
            ScribeBoardHeaderBackButtonRuntime.syncHeaderBackButton(root);
            if (!ScribeBoardStudioSettings.hasAnyVisualStyling(config) && customFont == null) {
                if (!styledKeyDrawables.isEmpty() || !originalTypefaces.isEmpty() || !translucentStockKeys.isEmpty()) {
                    walkAndStyle(root, config, null, false);
                }
                return;
            }
            walkAndStyle(root, config, customFont, false);
            if (customFont != null) {
                normalizeOutlierNumpadDigits(root, config, customFont);
            }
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

    private static boolean isFullHeightBottomKey(String token) {
        return "?123".equals(token) || "abc".equals(token) || "=\\<".equals(token)
                || "space".equals(token) || "enter".equals(token)
                || ".".equals(token) || ",".equals(token)
                || "globe".equals(token) || "emoji".equals(token);
    }

    private static void clearDuplicateBackgrounds(View keyRoot, View keepTarget) {
        clearDuplicateBackgroundsWalk(keyRoot, keyRoot, keepTarget);
    }

    private static void clearDuplicateBackgroundsWalk(View keyRoot, View current, View keepTarget) {
        if (current == null || current instanceof TextView || current instanceof ImageView) {
            return;
        }
        if (current != keepTarget && current.getBackground() != null) {
            Drawable oldBg = current.getBackground();
            if (!(oldBg instanceof ScribeKeyDrawable)) {
                Map<View, Drawable> saved = originalInnerBackgrounds.get(keyRoot);
                if (saved == null) {
                    saved = new WeakHashMap<View, Drawable>();
                    originalInnerBackgrounds.put(keyRoot, saved);
                }
                if (!saved.containsKey(current)) {
                    saved.put(current, oldBg);
                }
            }
            current.setBackground(null);
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                clearDuplicateBackgroundsWalk(keyRoot, g.getChildAt(i), keepTarget);
            }
        }
    }

    private static boolean hasUnexpectedInnerBackground(View current, View keepTarget) {
        if (current == null || current instanceof TextView || current instanceof ImageView) {
            return false;
        }
        if (current != keepTarget && current.getBackground() != null) {
            return true;
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasUnexpectedInnerBackground(g.getChildAt(i), keepTarget)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Guards Enter / IME Action keys against Gboard re-attaching its stock Material You
     * bright-blue pill drawable mid-session when switching input fields or IME actions.
     */
    private static void attachEnterPreDrawGuardOnce(View keyRoot, View bgTarget) {
        if (enterPreDrawGuarded.containsKey(keyRoot)) {
            return;
        }
        enterPreDrawGuarded.put(keyRoot, Boolean.TRUE);
        final java.lang.ref.WeakReference<View> keyRef = new java.lang.ref.WeakReference<View>(keyRoot);
        final java.lang.ref.WeakReference<View> targetRef = new java.lang.ref.WeakReference<View>(bgTarget);
        final ViewTreeObserver.OnPreDrawListener guard = new ViewTreeObserver.OnPreDrawListener() {
            @Override
            public boolean onPreDraw() {
                View k = keyRef.get();
                View t = targetRef.get();
                if (k == null || t == null || !k.isAttachedToWindow()) {
                    return true;
                }
                ScribeKeyDrawable expected = styledKeyDrawables.get(k);
                if (expected != null && (t.getBackground() != expected || hasUnexpectedInnerBackground(k, t))) {
                    clearDuplicateBackgrounds(k, t);
                    if (t.getBackground() != expected) {
                        t.setBackground(expected);
                    }
                    centerDirectActionIcons(k, t, expected);
                }
                return true;
            }
        };
        keyRoot.getViewTreeObserver().addOnPreDrawListener(guard);
        keyRoot.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                try {
                    v.getViewTreeObserver().removeOnPreDrawListener(guard);
                } catch (Throwable ignored) {
                }
                enterPreDrawGuarded.remove(v);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private static void centerDirectActionIcons(View current, View bgTarget, ScribeKeyDrawable dr) {
        if (current == null || current.getVisibility() != View.VISIBLE) return;
        int targetH = bgTarget.getHeight();
        if (targetH <= 4) return;
        float boxT = dr.insetT + dr.strokePx;
        float boxB = targetH - dr.insetB - dr.strokePx;
        centerActionIconsWalk(current, bgTarget, boxT, boxB);
    }

    private static void centerActionIconsWalk(View current, View keyRoot, float boxT, float boxB) {
        if (current == null || current.getVisibility() != View.VISIBLE) return;
        if (current instanceof ImageView && current.getHeight() > 0) {
            int[] off = offsetRelativeTo(current, keyRoot);
            float shiftY = ((boxT + boxB) * 0.5f) - (off[1] + current.getHeight() * 0.5f);
            float maxShift = (boxB - boxT) * 0.25f;
            shiftY = Math.max(-maxShift, Math.min(maxShift, shiftY));
            if (Math.abs(shiftY) < 1.0f) shiftY = 0f;
            if (Math.abs(current.getTranslationY() - shiftY) > 0.25f) {
                current.setTranslationY(shiftY);
            }
            return;
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                centerActionIconsWalk(g.getChildAt(i), keyRoot, boxT, boxB);
            }
        }
    }

    /**
     * Prevents the first-open Numpad '1' small-digit bug caused by Gboard recycling a small
     * QWERTY number-row TextView into the tall Numpad layout: if any tall single-digit key
     * (0-9) renders noticeably smaller than its sibling digits in the same Numpad, promotes
     * its textSize cleanly to match the rest of the pad.
     */
    private static void normalizeOutlierNumpadDigits(View root,
            ScribeBoardStudioSettings.ConfigSnapshot config, Typeface customFont) {
        float density = root.getResources().getDisplayMetrics().density;
        int tallKeyMinHeightPx = Math.round(62f * density);
        List<TextView> digitTvs = new ArrayList<TextView>();
        List<View> digitKeys = new ArrayList<View>();
        collectTallDigitTextViews(root, tallKeyMinHeightPx, digitTvs, digitKeys);
        if (digitTvs.size() < 4) {
            return;
        }
        float maxTextSize = 0f;
        for (int i = 0; i < digitTvs.size(); i++) {
            float sz = digitTvs.get(i).getTextSize();
            if (sz > maxTextSize) {
                maxTextSize = sz;
            }
        }
        if (maxTextSize <= 0f) {
            return;
        }
        float threshold = maxTextSize * 0.80f;
        for (int i = 0; i < digitTvs.size(); i++) {
            TextView tv = digitTvs.get(i);
            if (tv.getTextSize() < threshold) {
                float scale = Math.max(0.5f, config.fontScalePercent / 100f);
                originalTextSizes.put(tv, Float.valueOf(maxTextSize / scale));
                tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, maxTextSize);
                lastAppliedTextSizes.put(tv, Float.valueOf(maxTextSize));
                originalTextKeyHeights.put(tv, Integer.valueOf(digitKeys.get(i).getHeight()));
                styleSingleKey(digitKeys.get(i), config, customFont);
            }
        }
    }

    private static void collectTallDigitTextViews(View view, int minHeightPx,
            List<TextView> outTvs, List<View> outKeys) {
        if (view == null || view.getVisibility() != View.VISIBLE || isExcludedContainer(view)) {
            return;
        }
        if (view.getClass().getName().endsWith(SOFT_KEY_CLASS_SUFFIX)) {
            if (view.getHeight() >= minHeightPx && !isHeaderOrNonTypingKey(view)) {
                TextView primary = findLargestTextView(view);
                if (primary != null) {
                    CharSequence t = primary.getText();
                    if (t != null && t.length() == 1 && Character.isDigit(t.charAt(0))) {
                        outTvs.add(primary);
                        outKeys.add(view);
                    }
                }
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                collectTallDigitTextViews(g.getChildAt(i), minHeightPx, outTvs, outKeys);
            }
        }
    }

    private static void styleSingleKey(View key, ScribeBoardStudioSettings.ConfigSnapshot config,
            Typeface customFont) {
        float density = key.getResources().getDisplayMetrics().density;
        float hintThresholdPx = 14.5f * key.getResources().getDisplayMetrics().scaledDensity;

        // Attach a lightweight layout listener once per key so resizing / shift-toggle re-centers immediately
        if (!layoutListenerAttached.containsKey(key)) {
            layoutListenerAttached.put(key, Boolean.TRUE);
            key.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or2, ob) -> {
                if ((r - l) != (or2 - ol) || (b - t) != (ob - ot)) {
                    v.post(() -> {
                        if (v.isAttachedToWindow()) {
                            Context c = v.getContext();
                            ScribeBoardStudioSettings.ConfigSnapshot snap = ScribeBoardStudioSettings.getConfig(c);
                            styleSingleKey(v, snap, ScribeBoardStudioSettings.getCustomFont(c));
                        }
                    });
                }
            });
        }

        String token = resolveKeyToken(key);
        String category = categorizeKey(token, key);
        boolean forceFullHeightBottomKey = isFullHeightBottomKey(token);

        View bgTarget = forceFullHeightBottomKey ? key : findInnerBackgroundTarget(key);
        boolean isInnerChild = (!forceFullHeightBottomKey && bgTarget != null);
        if (bgTarget == null) {
            bgTarget = key;
        }

        ScribeKeyDrawable activeDrawable = null;
        if (!config.enabled) {
            restoreOriginalKeyIfStyled(key);
            clearStockKeyOpacity(key);
        } else {
            boolean bgMediaActive = !ScribeBoardStudioSettings.BG_MEDIA_NONE.equals(config.bgMediaMode);
            ScribeBoardStudioSettings.KeyStyle style =
                    ScribeBoardStudioSettings.resolveKeyStyle(config, token, category);

            if (style == null) {
                restoreOriginalKeyIfStyled(key);
                applyStockKeyOpacityForMedia(key, bgMediaActive, config.bgKeyOpacityPercent);
            } else {
                clearStockKeyOpacity(key);

                ScribeKeyDrawable existingDrawable = styledKeyDrawables.get(key);
                Integer prevVer = styledKeyVersions.get(key);
                String prevTok = styledKeyTokens.get(key);
                boolean bgReplacedByHost = (existingDrawable != null
                        && (bgTarget.getBackground() != existingDrawable
                                || hasUnexpectedInnerBackground(key, bgTarget)));
                boolean needsRebuild = (prevVer == null || prevVer.intValue() != config.version
                        || !token.equals(prevTok)
                        || bgReplacedByHost
                        || (existingDrawable == null && (style.fillEnabled || style.borderEnabled))
                        || (existingDrawable != null && !existingDrawable.measuredFromStock
                                && bgTarget.getWidth() > 4 && bgTarget.getHeight() > 4));

                if (!needsRebuild) {
                    activeDrawable = existingDrawable;
                } else {
                    boolean needsCustomBackground = style.fillEnabled || style.borderEnabled;
                    if (!needsCustomBackground) {
                        restoreBackgroundOnly(key);
                    } else {
                        float radiusPx = config.keyRadiusDp * density;
                        float strokePx;
                        if (!style.borderEnabled) {
                            strokePx = 0f;
                        } else if (config.keyBorderDp <= 1) {
                            strokePx = 1.0f * density;
                        } else {
                            strokePx = config.keyBorderDp * density;
                        }

                        int insetL, insetT, insetR, insetB;
                        boolean measured = false;
                        Drawable currentBg = bgTarget.getBackground();
                        if (forceFullHeightBottomKey) {
                            // Exact same full-row height & margins as '.' and ',' keys
                            insetL = Math.round(2.2f * density);
                            insetT = Math.round(2.4f * density);
                            insetR = Math.round(2.2f * density);
                            insetB = Math.round(2.4f * density);
                            measured = true;
                        } else if (currentBg instanceof ScribeKeyDrawable) {
                            ScribeKeyDrawable prev = (ScribeKeyDrawable) currentBg;
                            if (!prev.measuredFromStock && bgTarget.getWidth() > 4 && bgTarget.getHeight() > 4
                                    && prev.stockFallback != null) {
                                int[] m = measureVisualInsets(prev.stockFallback, bgTarget, key, isInnerChild, density);
                                insetL = m[0];
                                insetT = m[1];
                                insetR = m[2];
                                insetB = m[3];
                                measured = (m[4] == 1);
                            } else {
                                insetL = prev.insetL;
                                insetT = prev.insetT;
                                insetR = prev.insetR;
                                insetB = prev.insetB;
                                measured = prev.measuredFromStock;
                            }
                        } else {
                            int[] m = measureVisualInsets(currentBg, bgTarget, key, isInnerChild, density);
                            insetL = m[0];
                            insetT = m[1];
                            insetR = m[2];
                            insetB = m[3];
                            measured = (m[4] == 1);
                        }

                        if (!originalKeyBackgrounds.containsKey(key) && currentBg != null
                                && !(currentBg instanceof ScribeKeyDrawable)) {
                            originalKeyBackgrounds.put(key, currentBg);
                        }
                        Drawable stockBg = originalKeyBackgrounds.get(key);
                        clearDuplicateBackgrounds(key, bgTarget);

                        // Respect user's exact ARGB transparency directly on Fill & Border!
                        ScribeKeyDrawable drawable;
                        if (currentBg instanceof ScribeKeyDrawable) {
                            drawable = (ScribeKeyDrawable) currentBg;
                            drawable.updateStyle(style.fillEnabled, style.fillColor,
                                    style.borderEnabled, style.borderColor,
                                    radiusPx, strokePx, insetL, insetT, insetR, insetB, stockBg);
                            drawable.measuredFromStock = measured;
                        } else {
                            drawable = new ScribeKeyDrawable(style.fillEnabled, style.fillColor,
                                    style.borderEnabled, style.borderColor,
                                    radiusPx, strokePx, insetL, insetT, insetR, insetB, stockBg);
                            drawable.measuredFromStock = measured;
                            bgTarget.setBackground(drawable);
                        }
                        styledKeyTargets.put(key, bgTarget);
                        styledKeyDrawables.put(key, drawable);
                        activeDrawable = drawable;
                        if (forceFullHeightBottomKey && "enter".equals(token)) {
                            attachEnterPreDrawGuardOnce(key, bgTarget);
                        }
                    }

                    if (style.textEnabled) {
                        int baseAlpha = Color.alpha(style.textColor);
                        int hintAlpha = Math.max(0, Math.min(255, Math.round(baseAlpha * 0.65f)));
                        int secondaryHintColor = (style.textColor & 0x00FFFFFF) | (hintAlpha << 24);
                        applyForegroundColors(key, style.textColor, secondaryHintColor, hintThresholdPx);
                    } else {
                        restoreForegroundColors(key);
                    }

                    styledKeyVersions.put(key, Integer.valueOf(config.version));
                    styledKeyTokens.put(key, token);
                }
            }
        }

        // Always apply font, exact geometric centering inside the keycap box, and hint symbol tucking!
        applyFontAndGeometricAlignment(key, bgTarget, activeDrawable, customFont,
                config.fontScalePercent, hintThresholdPx, density);
    }

    /**
     * Measures the exact rendered visual bounds of Gboard's stock keycap drawable.
     * When Gboard's stock keycap is transparent (Key Borders OFF), applies identical
     * uniform insets to both edge keys (A/L) and interior keys (S..K, Q..P, Z..M)
     * so every key in a row has the exact same height and width.
     *
     * @return {@code int[]{insetL, insetT, insetR, insetB, measuredFlag}}
     */
    private static int[] measureVisualInsets(Drawable drawable, View target, View key,
            boolean isInnerChild, float density) {
        // Uniform keycap margins when Gboard's own keycap is borderless/transparent.
        // Note: On A/L, bgTarget is an inner child whose height equals the row height (~119px),
        // identical to S..K's SoftKeyView, so it MUST use the exact same insets unless it is
        // already substantially inset vertically (like Enter's pill).
        boolean alreadyVerticallyInset = isInnerChild && key != null
                && key.getHeight() > 0 && target.getHeight() > 0
                && (key.getHeight() - target.getHeight()) >= Math.round(6f * density);
        int uniformH = Math.round(2.2f * density);
        int uniformV = alreadyVerticallyInset ? 0 : Math.round(2.4f * density);

        if (drawable == null || drawable instanceof ScribeKeyDrawable) {
            return new int[] {uniformH, uniformV, uniformH, uniformV, 0};
        }
        if (drawable instanceof ColorDrawable) {
            int c = ((ColorDrawable) drawable).getColor();
            if (Color.alpha(c) < 40) {
                return new int[] {uniformH, uniformV, uniformH, uniformV, 1};
            }
            return new int[] {0, 0, 0, 0, 1};
        }
        int viewW = target.getWidth();
        int viewH = target.getHeight();
        if (viewW <= 4 || viewH <= 4) {
            return new int[] {uniformH, uniformV, uniformH, uniformV, 0};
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
                return new int[] {uniformH, uniformV, uniformH, uniformV, 1};
            }
            float scaleX = (float) viewW / (float) sampleW;
            float scaleY = (float) viewH / (float) sampleH;
            int insetL = Math.max(0, Math.round(minX * scaleX));
            int insetT = Math.max(0, Math.round(minY * scaleY));
            int insetR = Math.max(0, Math.round((sampleW - 1 - maxX) * scaleX));
            int insetB = Math.max(0, Math.round((sampleH - 1 - maxY) * scaleY));

            if ((viewW - insetL - insetR) < viewW * 0.55f
                    || (viewH - insetT - insetB) < viewH * 0.55f) {
                return new int[] {uniformH, uniformV, uniformH, uniformV, 1};
            }
            // Clamp excessive asymmetric top inset so hint symbols never collide with top border
            int maxTopInset = Math.round(4.5f * density);
            if (insetT > maxTopInset && insetB < insetT) {
                insetT = Math.min(insetT, maxTopInset);
            }
            return new int[] {insetL, insetT, insetR, insetB, 1};
        } catch (Throwable ignored) {
            return new int[] {uniformH, uniformV, uniformH, uniformV, 0};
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
        if (prev != null && target != null
                && target.getBackground() instanceof ScribeKeyDrawable) {
            target.setBackground(orig);
        }
        Map<View, Drawable> innerSaved = originalInnerBackgrounds.remove(key);
        if (innerSaved != null) {
            for (Map.Entry<View, Drawable> e : innerSaved.entrySet()) {
                View v = e.getKey();
                if (v != null && v.getBackground() == null) {
                    v.setBackground(e.getValue());
                }
            }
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
    /**
     * Computes exact keycap bounding rectangle in {@code key}'s coordinate space, applies
     * custom font (stripping Gboard fake-bold), centers primary key labels dead-center
     * inside the keycap using live {@link TextView#getBaseline()} + glyph bounds, and
     * tucks top-right hint symbols (% @ # ₹ & ! ?) cleanly inside the border.
     */
    private static void applyFontAndGeometricAlignment(View key, View bgTarget,
            ScribeKeyDrawable activeDrawable, Typeface customFont, int fontScalePercent,
            float hintThresholdPx, float density) {
        // Compute keycap visual rect in `key`'s local coordinate space
        float boxL, boxT, boxR, boxB;
        float strokePx = 0f;
        int[] targetOff = offsetRelativeTo(bgTarget, key);
        int targetW = bgTarget.getWidth();
        int targetH = bgTarget.getHeight();
        boolean hasValidBox = (targetW > 4 && targetH > 4);

        if (hasValidBox) {
            if (activeDrawable != null) {
                strokePx = activeDrawable.strokePx;
                boxL = targetOff[0] + activeDrawable.insetL + strokePx;
                boxT = targetOff[1] + activeDrawable.insetT + strokePx;
                boxR = targetOff[0] + targetW - activeDrawable.insetR - strokePx;
                boxB = targetOff[1] + targetH - activeDrawable.insetB - strokePx;
            } else {
                float padH = 2.2f * density;
                float padV = 2.4f * density;
                boxL = targetOff[0] + padH;
                boxT = targetOff[1] + padV;
                boxR = targetOff[0] + targetW - padH;
                boxB = targetOff[1] + targetH - padV;
            }
            if (boxR <= boxL || boxB <= boxT) {
                hasValidBox = false;
            }
        } else {
            boxL = boxT = boxR = boxB = 0f;
        }

        walkAlignTextViews(key, key, customFont, fontScalePercent, hintThresholdPx,
                density, hasValidBox, activeDrawable != null, boxL, boxT, boxR, boxB);
    }

    private static void walkAlignTextViews(View current, View keyRoot, Typeface customFont,
            int fontScalePercent, float hintThresholdPx, float density,
            boolean hasValidBox, boolean hasCustomBox,
            float boxL, float boxT, float boxR, float boxB) {
        if (current == null || current.getVisibility() != View.VISIBLE) {
            return;
        }
        if (current instanceof ImageView) {
            // Center action/modifier icons (Enter arrow, Shift, Backspace, Globe) inside resized full-height boxes
            if (hasCustomBox && hasValidBox && current.getWidth() > 0 && current.getHeight() > 0) {
                int[] ivOff = offsetRelativeTo(current, keyRoot);
                float ivCenterY = ivOff[1] + current.getHeight() * 0.5f;
                float boxCenterY = (boxT + boxB) * 0.5f;
                float shiftY = boxCenterY - ivCenterY;
                float maxShiftY = (boxB - boxT) * 0.25f;
                shiftY = Math.max(-maxShiftY, Math.min(maxShiftY, shiftY));
                if (Math.abs(shiftY) < 1.0f) shiftY = 0f;
                if (Math.abs(current.getTranslationY() - shiftY) > 0.25f) {
                    current.setTranslationY(shiftY);
                }
            } else if (!hasCustomBox && current.getTranslationY() != 0f) {
                current.setTranslationY(0f);
            }
            return;
        }
        if (current instanceof TextView) {
            TextView tv = (TextView) current;
            float currentSizePx = tv.getTextSize();
            Float lastApplied = lastAppliedTextSizes.get(tv);
            Float savedOrigSize = originalTextSizes.get(tv);
            Integer savedKeyH = originalTextKeyHeights.get(tv);
            int curKeyH = keyRoot.getHeight();
            boolean keyResizedAcrossLayout = (savedKeyH != null && curKeyH > 4 && savedKeyH.intValue() > 4
                    && Math.abs(curKeyH - savedKeyH.intValue()) > savedKeyH.intValue() * 0.25f);
            boolean hostChangedTextSize = (lastApplied != null
                    && Math.abs(currentSizePx - lastApplied.floatValue()) > 1.0f);

            // Refresh cached native base size whenever Gboard recycles this TextView across layouts
            // (fixes Numpad '1' staying small after opening QWERTY first!)
            if (savedOrigSize == null || hostChangedTextSize || keyResizedAcrossLayout) {
                if (currentSizePx > 0f) {
                    savedOrigSize = Float.valueOf(currentSizePx);
                    originalTextSizes.put(tv, savedOrigSize);
                    if (curKeyH > 4) {
                        originalTextKeyHeights.put(tv, Integer.valueOf(curKeyH));
                    }
                }
            }

            float baseSizePx = savedOrigSize != null ? savedOrigSize.floatValue() : currentSizePx;
            boolean isPrimary = baseSizePx >= hintThresholdPx;

            // 1. Apply or restore custom font & slim scale
            if (customFont != null) {
                if (!originalTypefaces.containsKey(tv)) {
                    originalTypefaces.put(tv, tv.getTypeface());
                }
                if (!originalFakeBold.containsKey(tv)) {
                    originalFakeBold.put(tv, Boolean.valueOf(tv.getPaint().isFakeBoldText()));
                }
                if (tv.getPaint().isFakeBoldText()) {
                    tv.getPaint().setFakeBoldText(false);
                }
                if (tv.getTypeface() != customFont || (tv.getTypeface() != null && tv.getTypeface().isBold())) {
                    tv.setTypeface(customFont, Typeface.NORMAL);
                }
                if (isPrimary) {
                    CharSequence cs = tv.getText();
                    boolean isShortKeyLabel = (cs != null && cs.length() <= 2);
                    float targetScale = isShortKeyLabel ? (fontScalePercent / 100f) : 1.0f;
                    float targetSizePx = baseSizePx * targetScale;
                    if (Math.abs(tv.getTextSize() - targetSizePx) > 0.5f) {
                        tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, targetSizePx);
                    }
                    lastAppliedTextSizes.put(tv, Float.valueOf(tv.getTextSize()));
                    if (tv.getIncludeFontPadding()) {
                        tv.setIncludeFontPadding(false);
                    }
                }
            } else if (originalTypefaces.containsKey(tv)) {
                Typeface orig = originalTypefaces.remove(tv);
                Boolean origBold = originalFakeBold.remove(tv);
                Float origSize = originalTextSizes.remove(tv);
                lastAppliedTextSizes.remove(tv);
                originalTextKeyHeights.remove(tv);
                if (origBold != null) {
                    tv.getPaint().setFakeBoldText(origBold.booleanValue());
                }
                tv.setTypeface(orig);
                if (origSize != null && Math.abs(tv.getTextSize() - origSize.floatValue()) > 0.5f) {
                    tv.setTextSize(TypedValue.COMPLEX_UNIT_PX, origSize.floatValue());
                }
                if (isPrimary && !tv.getIncludeFontPadding()) {
                    tv.setIncludeFontPadding(true);
                }
            }

            // 2. Pixel-accurate geometric centering for primary labels & inside-border tucking for hint symbols
            CharSequence text = tv.getText();
            boolean hasText = (text != null && text.length() > 0);
            if (!hasText) {
                return;
            }

            if (isPrimary) {
                if ((customFont != null || hasCustomBox) && hasValidBox
                        && tv.getWidth() > 0 && tv.getHeight() > 0) {
                    int[] tvOff = offsetRelativeTo(tv, keyRoot);
                    float boxW = boxR - boxL;
                    float boxH = boxB - boxT;
                    float boxCenterX = (boxL + boxR) * 0.5f;
                    float boxCenterY = (boxT + boxB) * 0.5f;
                    float tvContentCenterX = tvOff[0] + tv.getPaddingLeft()
                            + (tv.getWidth() - tv.getPaddingLeft() - tv.getPaddingRight()) * 0.5f;

                    // Detect multi-label dialpad keys ('2 ABC'..'9 WXYZ', '0 +', '* #') and
                    // off-center dialpad left-column keys ('1') so we NEVER clip them or collide '0' & '+'!
                    int siblingMode = inspectSiblingLabelLayout(keyRoot, tv, boxT, boxB, boxR, density);
                    boolean hasSideOrStackedSibling = (siblingMode != 0);
                    boolean hasVerticalStackedSibling = (siblingMode == 2);
                    boolean isIntentionallyOffCenterX = Math.abs(boxCenterX - tvContentCenterX) > (boxW * 0.11f);

                    float shiftY = 0f;
                    if (!hasVerticalStackedSibling) {
                        TextPaint paint = tv.getPaint();
                        float actualBaseline = resolveTrueBaselineInTextView(tv, text, customFont);

                        boolean isSingleLower = (text.length() == 1 && Character.isLowerCase(text.charAt(0)));
                        Rect capBounds = new Rect();
                        paint.getTextBounds("H0", 0, 2, capBounds);
                        float capMidRelBaseline = (capBounds.top + capBounds.bottom) * 0.5f;
                        float refMidRelBaseline;
                        if (isSingleLower) {
                            Rect lowerBounds = new Rect();
                            paint.getTextBounds("nx", 0, 2, lowerBounds);
                            float lowerMidRelBaseline = (lowerBounds.top + lowerBounds.bottom) * 0.5f;
                            refMidRelBaseline = (lowerMidRelBaseline * 0.80f) + (capMidRelBaseline * 0.20f);
                        } else {
                            refMidRelBaseline = capMidRelBaseline;
                        }

                        float glyphCenterY = tvOff[1] + actualBaseline + refMidRelBaseline;
                        shiftY = boxCenterY - glyphCenterY;
                        float maxShiftY = boxH * 0.35f;
                        shiftY = Math.max(-maxShiftY, Math.min(maxShiftY, shiftY));
                    }

                    // Horizontal centering ONLY for truly centered single-label keys (Q..P, A..L, Z..M, QWERTY 1..0).
                    // Never shift dialpad digits (1..9, 0 +) horizontally into their narrow sub-container edge!
                    float shiftX = 0f;
                    if (text.length() <= 2 && !hasSideOrStackedSibling && !isIntentionallyOffCenterX) {
                        shiftX = boxCenterX - tvContentCenterX;
                        float maxShiftX = boxW * 0.10f;
                        shiftX = Math.max(-maxShiftX, Math.min(maxShiftX, shiftX));
                    }

                    if (Math.abs(tv.getTranslationX() - shiftX) > 0.25f) {
                        tv.setTranslationX(shiftX);
                    }
                    if (Math.abs(tv.getTranslationY() - shiftY) > 0.25f) {
                        tv.setTranslationY(shiftY);
                    }
                } else if (customFont == null && !hasCustomBox) {
                    if (tv.getTranslationX() != 0f) tv.setTranslationX(0f);
                    if (tv.getTranslationY() != 0f) tv.setTranslationY(0f);
                }
            } else {
                // Secondary hint symbol (% \ | = [ ] @ # ₹ & - + ( ) * " ' : ; ! ?)
                if (hasCustomBox && hasValidBox && tv.getWidth() > 0 && tv.getHeight() > 0) {
                    int[] tvOff = offsetRelativeTo(tv, keyRoot);
                    int baseline = tv.getBaseline();
                    float glyphTopInKey;
                    if (baseline > 0) {
                        Rect hBounds = new Rect();
                        String s = text.toString();
                        tv.getPaint().getTextBounds(s, 0, Math.min(s.length(), 4), hBounds);
                        glyphTopInKey = tvOff[1] + baseline + hBounds.top;
                    } else {
                        glyphTopInKey = tvOff[1] + tv.getPaddingTop();
                    }

                    float desiredMinTop = boxT + (2.8f * density);
                    float tuckY = 0f;
                    if (glyphTopInKey < desiredMinTop) {
                        tuckY = Math.min(8f * density, desiredMinTop - glyphTopInKey);
                    }

                    float viewRightInKey = tvOff[0] + tv.getWidth() - tv.getPaddingRight();
                    float desiredMaxRight = boxR - (3.0f * density);
                    float tuckX = 0f;
                    if (viewRightInKey > desiredMaxRight) {
                        tuckX = -Math.min(8f * density, viewRightInKey - desiredMaxRight);
                    }

                    if (Math.abs(tv.getTranslationY() - tuckY) > 0.25f) {
                        tv.setTranslationY(tuckY);
                    }
                    if (Math.abs(tv.getTranslationX() - tuckX) > 0.25f) {
                        tv.setTranslationX(tuckX);
                    }
                } else {
                    if (tv.getTranslationX() != 0f) tv.setTranslationX(0f);
                    if (tv.getTranslationY() != 0f) tv.setTranslationY(0f);
                }
            }
            return;
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                walkAlignTextViews(g.getChildAt(i), keyRoot, customFont, fontScalePercent,
                        hintThresholdPx, density, hasValidBox, hasCustomBox, boxL, boxT, boxR, boxB);
            }
        }
    }

    /**
     * Measures the exact rendered baseline Y inside {@code tv} (in {@code tv}'s local coordinates)
     * by rendering {@code tv} once to a tiny scratch bitmap and inverting the glyph's painted
     * vertical bounds. Cached per {@code (height, padTop, padBottom, textSize, font)} so every
     * key in a row shares the exact same measurement with zero per-frame allocation.
     */
    /**
     * Checks whether {@code keyRoot} contains a visible sibling {@link TextView} other than a
     * standard top-right hint symbol (for example, {@code ABC}..{@code WXYZ} beside {@code 2}..{@code 9},
     * or {@code +} stacked with {@code 0} on phone dialpads).
     *
     * @return {@code 0} = none (normal single-label or top-right-hint key),
     *         {@code 1} = side-by-side sibling (e.g. {@code 2 ABC}),
     *         {@code 2} = vertically stacked sibling (e.g. {@code 0} over {@code +}).
     */
    private static int inspectSiblingLabelLayout(View keyRoot, TextView primaryTv,
            float boxT, float boxB, float boxR, float density) {
        int[] primaryOff = offsetRelativeTo(primaryTv, keyRoot);
        float pCenterX = primaryOff[0] + primaryTv.getWidth() * 0.5f;
        float pCenterY = primaryOff[1] + primaryTv.getHeight() * 0.5f;
        int[] result = new int[] {0};
        inspectSiblingWalk(keyRoot, keyRoot, primaryTv, pCenterX, pCenterY, boxT, boxB, boxR, density, result);
        return result[0];
    }

    private static void inspectSiblingWalk(View current, View keyRoot, TextView primaryTv,
            float pCenterX, float pCenterY, float boxT, float boxB, float boxR,
            float density, int[] result) {
        if (current == null || current == primaryTv || current.getVisibility() != View.VISIBLE) {
            return;
        }
        if (current instanceof TextView) {
            TextView sib = (TextView) current;
            CharSequence st = sib.getText();
            if (st != null && st.length() > 0 && sib.getWidth() > 0 && sib.getHeight() > 0) {
                int[] sOff = offsetRelativeTo(sib, keyRoot);
                float sCenterX = sOff[0] + sib.getWidth() * 0.5f;
                float sCenterY = sOff[1] + sib.getHeight() * 0.5f;
                float boxH = Math.max(1f, boxB - boxT);
                // Top-right corner hint symbol (% @ # ₹ & ! ?) sits in upper 38% and right side with 1-2 chars
                boolean isTopRightHint = (st.length() <= 2)
                        && (sCenterY < boxT + boxH * 0.40f)
                        && (sCenterX > pCenterX + 4f * density);
                if (!isTopRightHint) {
                    float dx = Math.abs(sCenterX - pCenterX);
                    float dy = Math.abs(sCenterY - pCenterY);
                    if (dy > dx && dy > 4f * density) {
                        result[0] = 2; // Vertically stacked (e.g. 0 +)
                    } else if (result[0] == 0) {
                        result[0] = 1; // Side-by-side (e.g. 2 ABC)
                    }
                }
            }
            return;
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                inspectSiblingWalk(g.getChildAt(i), keyRoot, primaryTv, pCenterX, pCenterY,
                        boxT, boxB, boxR, density, result);
            }
        }
    }

    private static float resolveTrueBaselineInTextView(TextView tv, CharSequence text, Typeface font) {
        if (cachedBaselineFont != font) {
            measuredBaselineCache.clear();
            cachedBaselineFont = font;
        }
        int w = tv.getWidth();
        int h = tv.getHeight();
        int pt = tv.getPaddingTop();
        int pb = tv.getPaddingBottom();
        int sizeBucket = Math.round(tv.getTextSize() * 2f);
        long cacheKey = (((long) h) << 36)
                ^ (((long) (pt & 0xFF)) << 28)
                ^ (((long) (pb & 0xFF)) << 20)
                ^ (long) (sizeBucket & 0xFFFFF);

        Float cached = measuredBaselineCache.get(cacheKey);
        if (cached != null) {
            return cached.floatValue();
        }

        // Measure actual drawn pixels via tv.draw(canvas) when label is visible & opaque enough
        if (w > 4 && h > 4 && w <= 320 && h <= 240
                && tv.getBackground() == null
                && Color.alpha(tv.getCurrentTextColor()) >= 40) {
            Bitmap bmp = null;
            try {
                bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
                Canvas canvas = new Canvas(bmp);
                tv.draw(canvas);
                int[] pixels = new int[w * h];
                bmp.getPixels(pixels, 0, w, 0, 0, w, h);

                int minY = h;
                int maxY = -1;
                for (int y = 0; y < h; y++) {
                    int rowOff = y * w;
                    for (int x = 0; x < w; x++) {
                        if ((pixels[rowOff + x] >>> 24) >= 32) {
                            if (y < minY) minY = y;
                            if (y > maxY) maxY = y;
                            break;
                        }
                    }
                }
                if (maxY >= minY) {
                    String s = text.toString();
                    Rect gBounds = new Rect();
                    tv.getPaint().getTextBounds(s, 0, s.length(), gBounds);
                    if (gBounds.height() > 0) {
                        float drawnMidY = (minY + maxY) * 0.5f;
                        float glyphMidRelBaseline = (gBounds.top + gBounds.bottom) * 0.5f;
                        float trueBaseline = drawnMidY - glyphMidRelBaseline;
                        measuredBaselineCache.put(cacheKey, Float.valueOf(trueBaseline));
                        return trueBaseline;
                    }
                }
            } catch (Throwable ignored) {
            } finally {
                if (bmp != null) {
                    bmp.recycle();
                }
            }
        }

        int bl = tv.getBaseline();
        if (bl > 0) {
            return (float) bl;
        }
        Paint.FontMetrics fm = tv.getPaint().getFontMetrics();
        float contentCenterY = pt + (h - pt - pb) * 0.5f;
        return contentCenterY - ((fm.ascent + fm.descent) * 0.5f);
    }

    /** Returns {@code int[]{left, top}} of {@code child} relative to {@code ancestor}. */
    private static int[] offsetRelativeTo(View child, View ancestor) {
        int left = 0;
        int top = 0;
        View cur = child;
        int guard = 0;
        while (cur != null && cur != ancestor && guard < 12) {
            left += cur.getLeft();
            top += cur.getTop();
            Object p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
            guard++;
        }
        return new int[] {left, top};
    }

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
                    String low = entry.toLowerCase(Locale.ROOT);
                    if (low.contains("ime_action") || low.contains("action_key") || low.contains("key_enter")) return "enter";
                    if (low.contains("del") || low.contains("backspace")) return "backspace";
                    if (low.contains("shift")) return "shift";
                    if (low.contains("space")) return "space";
                    if (low.contains("symbol")) return "?123";
                    if (low.contains("language") || low.contains("globe")) return "globe";
                    if (low.contains("emoji")) return "emoji";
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
            if (d.contains("enter") || d.contains("search") || d.contains("send")
                    || d.contains("go") || d.contains("done") || d.contains("next")
                    || d.contains("return") || d.contains("newline") || d.contains("submit")
                    || d.contains("confirm") || d.contains("previous")) {
                return "enter";
            }
            if (d.contains("symbol") || d.contains("123")) return "?123";
            if (d.contains("emoji")) return "emoji";
            if (d.contains("language") || d.contains("next language")) return "globe";
            return ScribeBoardStudioSettings.normalizeKeyToken(d);
        }
        return "";
    }

    private static String findPrimaryText(View view) {
        TextView best = findLargestTextView(view);
        if (best != null) {
            CharSequence t = best.getText();
            if (t != null) {
                String s = t.toString().trim();
                if (!s.isEmpty()) {
                    return s;
                }
            }
        }
        return null;
    }

    private static TextView findLargestTextView(View view) {
        TextView[] bestTv = new TextView[1];
        float[] bestSize = new float[] {-1f};
        findLargestTextViewWalk(view, bestTv, bestSize);
        return bestTv[0];
    }

    private static void findLargestTextViewWalk(View view, TextView[] bestTv, float[] bestSize) {
        if (view == null || view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            TextView tv = (TextView) view;
            CharSequence t = tv.getText();
            if (t != null && !t.toString().trim().isEmpty()) {
                float sz = tv.getTextSize();
                if (sz > bestSize[0]) {
                    bestSize[0] = sz;
                    bestTv[0] = tv;
                }
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                findLargestTextViewWalk(g.getChildAt(i), bestTv, bestSize);
            }
        }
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
        float strokePx;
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
