/**
 * ScribeBoard - Customized Gboard Enhancement Mod
 *
 * Customized by Sahil Bhardwaj (@Wemmbux78)
 * Repository: https://github.com/Wemmbux78/ScribeBoard
 * Based on PixelBoard by Akshay Kadam (@Akshayykadam)
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.keyboard;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.util.Log;

import com.akshaykadam.pixelboard.extension.settings.GboardExpressiveLookSettings;
import com.akshaykadam.pixelboard.extension.settings.GboardPatchesSettings;
import com.akshaykadam.pixelboard.extension.settings.GboardRoundedKeysSettings;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Battery-friendly, memory-cached settings store for ScribeBoard Studio:
 * per-key colors with independent Fill/Border/Label ON/OFF toggles, group colors,
 * presets, 120Hz tap animations, tactile haptics, built-in Minecraft font, and
 * custom imported (.ttf/.otf) keycap fonts.
 */
public final class ScribeBoardStudioSettings {
    private static final String TAG = "ScribeBoardStudio";

    public static final String PREF_ENABLED = "scribe_studio_enabled";
    public static final String PREF_PRESET = "scribe_preset";
    public static final String PREF_OLED_BG = "scribe_oled_background";
    public static final String PREF_KEY_RADIUS_DP = "scribe_key_radius_dp";
    public static final String PREF_KEY_BORDER_DP = "scribe_key_border_dp";
    public static final String PREF_ANIM_STYLE = "scribe_anim_style";
    public static final String PREF_HAPTIC_STRENGTH = "scribe_haptic_strength";
    public static final String PREF_PER_KEY_JSON = "scribe_per_key_json";
    public static final String PREF_CUSTOM_FONT_NAME = "scribe_custom_font_name";
    public static final String PREF_FONT_MODE = "scribe_font_mode";
    public static final String PREF_FONT_SCALE_PERCENT = "scribe_font_scale_percent";
    public static final int DEFAULT_FONT_SCALE_PERCENT = 82;
    public static final String PREF_BG_MEDIA_MODE = "scribe_bg_media_mode";
    public static final String PREF_BG_MEDIA_NAME = "scribe_bg_media_name";
    public static final String PREF_BG_DIM_PERCENT = "scribe_bg_dim_percent";
    public static final String PREF_BG_KEY_OPACITY = "scribe_bg_key_opacity";
    public static final String PREF_BG_BATTERY_SAVER = "scribe_bg_battery_saver";

    public static final String BG_MEDIA_NONE = "none";
    public static final String BG_MEDIA_IMAGE = "image";
    public static final String BG_MEDIA_GIF = "gif";
    public static final String BG_MEDIA_VIDEO = "video";
    public static final int DEFAULT_BG_DIM_PERCENT = 45;
    public static final int DEFAULT_BG_KEY_OPACITY = 65;
    private static final String PREF_CLEAN_BASE_MIGRATED = "scribe_clean_base_v3";

    public static final String FONT_MODE_DEFAULT = "default";
    public static final String FONT_MODE_MINECRAFT = "minecraft";
    public static final String FONT_MODE_CUSTOM = "custom";

    public static final String PRESET_STOCK = "stock";
    public static final String PRESET_OLED_STEALTH = "oled_stealth";
    public static final String PRESET_OLED_NEON = "oled_neon";
    public static final String PRESET_OLED_MONO = "oled_mono";
    public static final String PRESET_CUSTOM = "custom";

    public static final String ANIM_CHROMA_GLOW = "chroma_glow";
    public static final String ANIM_ELASTIC_BOUNCE = "elastic_bounce";
    public static final String ANIM_PRISM_WASH = "prism_wash";
    public static final String ANIM_OFF = "off";

    public static final String HAPTIC_DEFAULT = "default";
    public static final String HAPTIC_LIGHT = "light";
    public static final String HAPTIC_CRISP = "crisp";
    public static final String HAPTIC_MECHANICAL = "mechanical";
    public static final String HAPTIC_STRONG = "strong";

    public static final String GROUP_NUMBERS = "__group_numbers";
    public static final String GROUP_LETTERS = "__group_letters";
    public static final String GROUP_MODIFIERS = "__group_modifiers";

    private static final String CUSTOM_FONT_FILENAME = "scribeboard_custom_font.ttf";
    private static final String MINECRAFT_FONT_FILENAME = "scribeboard_builtin_minecraft.otf";
    private static final String BG_IMAGE_FILENAME = "scribeboard_bg_image.jpg";
    private static final String BG_GIF_FILENAME = "scribeboard_bg_gif.gif";
    private static final String BG_VIDEO_FILENAME = "scribeboard_bg_video.mp4";
    private static final String BG_VIDEO_THUMB_FILENAME = "scribeboard_bg_video_thumb.jpg";

    /** Immutable resolved color style for a single keycap with independent per-property toggles. */
    public static final class KeyStyle {
        public final boolean fillEnabled;
        public final int fillColor;
        public final boolean borderEnabled;
        public final int borderColor;
        public final boolean textEnabled;
        public final int textColor;

        public KeyStyle(int fillColor, int borderColor, int textColor) {
            this(true, fillColor, true, borderColor, true, textColor);
        }

        public KeyStyle(boolean fillEnabled, int fillColor,
                boolean borderEnabled, int borderColor,
                boolean textEnabled, int textColor) {
            this.fillEnabled = fillEnabled;
            this.fillColor = fillColor;
            this.borderEnabled = borderEnabled;
            this.borderColor = borderColor;
            this.textEnabled = textEnabled;
            this.textColor = textColor;
        }
    }

    /** Snapshot cached in memory to keep keyboard drawing zero-I/O and 120Hz smooth. */
    public static final class ConfigSnapshot {
        public final int version;
        public final boolean enabled;
        public final String preset;
        public final boolean oledBackground;
        public final int keyRadiusDp;
        public final int keyBorderDp;
        public final String animStyle;
        public final String hapticStrength;
        public final String fontMode;
        public final String customFontName;
        public final int fontScalePercent;
        public final String bgMediaMode;
        public final String bgMediaName;
        public final int bgDimPercent;
        public final int bgKeyOpacityPercent;
        public final boolean bgBatterySaver;
        public final Map<String, KeyStyle> overrides;

        ConfigSnapshot(int version, boolean enabled, String preset, boolean oledBackground,
                int keyRadiusDp, int keyBorderDp, String animStyle, String hapticStrength,
                String customFontName, Map<String, KeyStyle> overrides) {
            this(version, enabled, preset, oledBackground, keyRadiusDp, keyBorderDp,
                    animStyle, hapticStrength,
                    (customFontName != null && !customFontName.isEmpty())
                            ? FONT_MODE_CUSTOM : FONT_MODE_DEFAULT,
                    customFontName, overrides);
        }

        ConfigSnapshot(int version, boolean enabled, String preset, boolean oledBackground,
                int keyRadiusDp, int keyBorderDp, String animStyle, String hapticStrength,
                String fontMode, String customFontName, Map<String, KeyStyle> overrides) {
            this(version, enabled, preset, oledBackground, keyRadiusDp, keyBorderDp,
                    animStyle, hapticStrength, fontMode, customFontName,
                    DEFAULT_FONT_SCALE_PERCENT, overrides);
        }

        ConfigSnapshot(int version, boolean enabled, String preset, boolean oledBackground,
                int keyRadiusDp, int keyBorderDp, String animStyle, String hapticStrength,
                String fontMode, String customFontName, int fontScalePercent,
                Map<String, KeyStyle> overrides) {
            this(version, enabled, preset, oledBackground, keyRadiusDp, keyBorderDp,
                    animStyle, hapticStrength, fontMode, customFontName, fontScalePercent,
                    BG_MEDIA_NONE, "", DEFAULT_BG_DIM_PERCENT, DEFAULT_BG_KEY_OPACITY, true, overrides);
        }

        ConfigSnapshot(int version, boolean enabled, String preset, boolean oledBackground,
                int keyRadiusDp, int keyBorderDp, String animStyle, String hapticStrength,
                String fontMode, String customFontName, int fontScalePercent,
                String bgMediaMode, String bgMediaName, int bgDimPercent,
                int bgKeyOpacityPercent, boolean bgBatterySaver,
                Map<String, KeyStyle> overrides) {
            this.version = version;
            this.enabled = enabled;
            this.preset = preset;
            this.oledBackground = oledBackground;
            this.keyRadiusDp = keyRadiusDp;
            this.keyBorderDp = keyBorderDp;
            this.animStyle = animStyle;
            this.hapticStrength = hapticStrength;
            this.fontMode = sanitizeFontMode(fontMode);
            this.customFontName = customFontName != null ? customFontName : "";
            this.fontScalePercent = clamp(fontScalePercent, 65, 110);
            this.bgMediaMode = sanitizeBgMediaMode(bgMediaMode);
            this.bgMediaName = bgMediaName != null ? bgMediaName : "";
            this.bgDimPercent = clamp(bgDimPercent, 0, 80);
            this.bgKeyOpacityPercent = clamp(bgKeyOpacityPercent, 30, 100);
            this.bgBatterySaver = bgBatterySaver;
            this.overrides = overrides;
        }
    }

    private static final AtomicInteger VERSION_GEN = new AtomicInteger(1);
    private static volatile ConfigSnapshot cachedSnapshot;
    private static volatile String loadedFontMode;
    private static volatile Typeface cachedCustomFont;

    private static final KeyStyle STEALTH_NUMBER = new KeyStyle(0xFF1C1C1E, 0xFF343438, 0xFFE5E5EA);
    private static final KeyStyle STEALTH_LETTER = new KeyStyle(0xFF161618, 0xFF2A2A2E, 0xFFF5F5F7);
    private static final KeyStyle STEALTH_MODIFIER = new KeyStyle(0xFF242428, 0xFF3C3C42, 0xFFFFFFFF);

    private static final KeyStyle NEON_NUMBER = new KeyStyle(0xFFB71C1C, 0x99FFFFFF, 0xFFFFFFFF);
    private static final KeyStyle NEON_LETTER = new KeyStyle(0xFF151517, 0xFF2E2E33, 0xFFF5F5F7);
    private static final KeyStyle NEON_MODIFIER = new KeyStyle(0xFF3B1578, 0xAA9C64FF, 0xFFFFFFFF);

    private static final KeyStyle MONO_NUMBER = new KeyStyle(0xFF141414, 0xCCFFFFFF, 0xFFFFFFFF);
    private static final KeyStyle MONO_LETTER = new KeyStyle(0xFF0A0A0A, 0x66FFFFFF, 0xFFFFFFFF);
    private static final KeyStyle MONO_MODIFIER = new KeyStyle(0xFF1E1E1E, 0xCCFFFFFF, 0xFFFFFFFF);

    private ScribeBoardStudioSettings() {
    }

    public static SharedPreferences preferences(Context context) {
        return GboardPatchesSettings.preferences(context);
    }

    public static void invalidateCache() {
        cachedSnapshot = null;
        VERSION_GEN.incrementAndGet();
    }

    public static void invalidateFontCache() {
        loadedFontMode = null;
        cachedCustomFont = null;
        VERSION_GEN.incrementAndGet();
    }

    public static ConfigSnapshot getConfig(Context context) {
        ConfigSnapshot snap = cachedSnapshot;
        if (snap != null) {
            return snap;
        }
        SharedPreferences prefs = context != null ? preferences(context) : null;
        if (prefs != null && !prefs.getBoolean(PREF_CLEAN_BASE_MIGRATED, false)) {
            prefs.edit()
                    .putString(PREF_PRESET, PRESET_STOCK)
                    .putBoolean(PREF_OLED_BG, false)
                    .putString(PREF_ANIM_STYLE, ANIM_OFF)
                    .putString(PREF_HAPTIC_STRENGTH, HAPTIC_DEFAULT)
                    .putBoolean(GboardExpressiveLookSettings.PREF_KEY_ENABLED, false)
                    .putBoolean(GboardExpressiveLookSettings.PREF_KEY_KEY_BOUNCE_ENABLED, false)
                    .putBoolean(PREF_CLEAN_BASE_MIGRATED, true)
                    .apply();
            GboardExpressiveLookSettings.invalidateCache();
            if (context != null) {
                GboardRoundedKeysSettings.applyToGboardPreferences(context, false);
            }
        }

        boolean enabled = prefs == null || prefs.getBoolean(PREF_ENABLED, true);
        String preset = prefs != null ? prefs.getString(PREF_PRESET, PRESET_STOCK) : PRESET_STOCK;
        boolean oledBg = prefs != null && prefs.getBoolean(PREF_OLED_BG, false);
        int radiusDp = prefs != null ? prefs.getInt(PREF_KEY_RADIUS_DP, 6) : 6;
        int borderDp = prefs != null ? prefs.getInt(PREF_KEY_BORDER_DP, 1) : 1;
        String anim = prefs != null ? prefs.getString(PREF_ANIM_STYLE, ANIM_OFF) : ANIM_OFF;
        String haptic = prefs != null ? prefs.getString(PREF_HAPTIC_STRENGTH, HAPTIC_DEFAULT) : HAPTIC_DEFAULT;

        String importedName = prefs != null ? prefs.getString(PREF_CUSTOM_FONT_NAME, "") : "";
        if (importedName == null) importedName = "";
        String savedMode = prefs != null ? prefs.getString(PREF_FONT_MODE, null) : null;
        String fontMode;
        if (savedMode != null) {
            fontMode = sanitizeFontMode(savedMode);
        } else {
            fontMode = importedName.isEmpty() ? FONT_MODE_DEFAULT : FONT_MODE_CUSTOM;
        }
        String activeFontDisplay;
        if (FONT_MODE_MINECRAFT.equals(fontMode)) {
            activeFontDisplay = ScribeBoardBuiltinFonts.MINECRAFT_DISPLAY_NAME;
        } else if (FONT_MODE_CUSTOM.equals(fontMode)) {
            activeFontDisplay = importedName.isEmpty() ? "Custom Font" : importedName;
        } else {
            activeFontDisplay = "";
        }

        int fontScale = prefs != null
                ? prefs.getInt(PREF_FONT_SCALE_PERCENT, DEFAULT_FONT_SCALE_PERCENT)
                : DEFAULT_FONT_SCALE_PERCENT;
        String bgMode = prefs != null ? prefs.getString(PREF_BG_MEDIA_MODE, BG_MEDIA_NONE) : BG_MEDIA_NONE;
        String bgName = prefs != null ? prefs.getString(PREF_BG_MEDIA_NAME, "") : "";
        int bgDim = prefs != null ? prefs.getInt(PREF_BG_DIM_PERCENT, DEFAULT_BG_DIM_PERCENT) : DEFAULT_BG_DIM_PERCENT;
        int bgKeyOp = prefs != null ? prefs.getInt(PREF_BG_KEY_OPACITY, DEFAULT_BG_KEY_OPACITY) : DEFAULT_BG_KEY_OPACITY;
        boolean bgSaver = prefs == null || prefs.getBoolean(PREF_BG_BATTERY_SAVER, true);

        String rawJson = prefs != null ? prefs.getString(PREF_PER_KEY_JSON, "{}") : "{}";
        Map<String, KeyStyle> overrides = parseOverrides(rawJson);

        snap = new ConfigSnapshot(
                VERSION_GEN.get(),
                enabled,
                sanitizePreset(preset),
                oledBg,
                clamp(radiusDp, 0, 24),
                clamp(borderDp, 0, 3),
                sanitizeAnim(anim),
                sanitizeHaptic(haptic),
                fontMode,
                activeFontDisplay,
                clamp(fontScale, 65, 110),
                sanitizeBgMediaMode(bgMode),
                bgName != null ? bgName : "",
                clamp(bgDim, 0, 80),
                clamp(bgKeyOp, 30, 100),
                bgSaver,
                Collections.unmodifiableMap(overrides));
        cachedSnapshot = snap;
        return snap;
    }

    public static void setEnabled(Context context, boolean enabled) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putBoolean(PREF_ENABLED, enabled).apply();
            invalidateCache();
        }
    }

    public static void setPreset(Context context, String preset) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            String safe = sanitizePreset(preset);
            SharedPreferences.Editor ed = prefs.edit()
                    .putString(PREF_PRESET, safe)
                    .putBoolean(PREF_ENABLED, true);
            if (PRESET_STOCK.equals(safe)) {
                ed.putBoolean(PREF_OLED_BG, false);
            } else {
                ed.putBoolean(PREF_OLED_BG, true);
            }
            ed.apply();
            invalidateCache();
        }
    }

    public static void setOledBackground(Context context, boolean enabled) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            SharedPreferences.Editor ed = prefs.edit().putBoolean(PREF_OLED_BG, enabled);
            if (enabled) {
                ed.putString(PREF_BG_MEDIA_MODE, BG_MEDIA_NONE);
            }
            ed.apply();
            invalidateCache();
        }
    }

    public static void setKeyRadiusDp(Context context, int dp) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putInt(PREF_KEY_RADIUS_DP, clamp(dp, 0, 24)).apply();
            invalidateCache();
        }
    }

    public static void setKeyBorderDp(Context context, int dp) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putInt(PREF_KEY_BORDER_DP, clamp(dp, 0, 3)).apply();
            invalidateCache();
        }
    }

    public static void setAnimStyle(Context context, String style) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putString(PREF_ANIM_STYLE, sanitizeAnim(style)).apply();
            invalidateCache();
        }
    }

    public static void setHapticStrength(Context context, String strength) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putString(PREF_HAPTIC_STRENGTH, sanitizeHaptic(strength)).apply();
            invalidateCache();
        }
    }

    public static void setFontScalePercent(Context context, int percent) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putInt(PREF_FONT_SCALE_PERCENT, clamp(percent, 65, 110)).apply();
            invalidateCache();
        }
    }

    public static void setBackgroundMedia(Context context, String mode, String displayName) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            String safeMode = sanitizeBgMediaMode(mode);
            SharedPreferences.Editor ed = prefs.edit()
                    .putString(PREF_BG_MEDIA_MODE, safeMode)
                    .putString(PREF_BG_MEDIA_NAME, displayName != null ? displayName : "");
            if (!BG_MEDIA_NONE.equals(safeMode)) {
                ed.putBoolean(PREF_ENABLED, true);
                ed.putBoolean(PREF_OLED_BG, false);
            }
            ed.apply();
            invalidateCache();
        }
    }

    public static void clearBackgroundMedia(Context context) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit()
                    .putString(PREF_BG_MEDIA_MODE, BG_MEDIA_NONE)
                    .remove(PREF_BG_MEDIA_NAME)
                    .apply();
            invalidateCache();
        }
    }

    public static void setBackgroundDimPercent(Context context, int percent) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putInt(PREF_BG_DIM_PERCENT, clamp(percent, 0, 80)).apply();
            invalidateCache();
        }
    }

    public static void setBackgroundKeyOpacityPercent(Context context, int percent) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putInt(PREF_BG_KEY_OPACITY, clamp(percent, 30, 100)).apply();
            invalidateCache();
        }
    }

    public static void setBackgroundBatterySaver(Context context, boolean enabled) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putBoolean(PREF_BG_BATTERY_SAVER, enabled).apply();
            invalidateCache();
        }
    }

    public static File getBackgroundImageFile(Context context) {
        return resolveStorageFile(context, BG_IMAGE_FILENAME);
    }

    public static File getBackgroundGifFile(Context context) {
        return resolveStorageFile(context, BG_GIF_FILENAME);
    }

    public static File getBackgroundVideoFile(Context context) {
        return resolveStorageFile(context, BG_VIDEO_FILENAME);
    }

    public static File getBackgroundVideoThumbFile(Context context) {
        return resolveStorageFile(context, BG_VIDEO_THUMB_FILENAME);
    }

    private static String sanitizeBgMediaMode(String m) {
        if (BG_MEDIA_IMAGE.equals(m) || BG_MEDIA_GIF.equals(m) || BG_MEDIA_VIDEO.equals(m)) {
            return m;
        }
        return BG_MEDIA_NONE;
    }

    public static void setKeyOverride(Context context, String keyToken, int fillColor,
            int borderColor, int textColor) {
        setKeyOverride(context, keyToken, true, fillColor, true, borderColor, true, textColor);
    }

    public static void setKeyOverride(Context context, String keyToken,
            boolean fillEnabled, int fillColor,
            boolean borderEnabled, int borderColor,
            boolean textEnabled, int textColor) {
        SharedPreferences prefs = preferences(context);
        if (prefs == null || keyToken == null || keyToken.trim().isEmpty()) {
            return;
        }
        String normalized = normalizeKeyToken(keyToken);
        try {
            JSONObject root = new JSONObject(prefs.getString(PREF_PER_KEY_JSON, "{}"));
            JSONObject entry = new JSONObject();
            entry.put("fe", fillEnabled);
            entry.put("f", formatHex(fillColor));
            entry.put("be", borderEnabled);
            entry.put("b", formatHex(borderColor));
            entry.put("te", textEnabled);
            entry.put("t", formatHex(textColor));
            root.put(normalized, entry);
            prefs.edit()
                    .putString(PREF_PER_KEY_JSON, root.toString())
                    .putBoolean(PREF_ENABLED, true)
                    .apply();
            invalidateCache();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to save key color override for " + normalized, t);
        }
    }

    public static void clearKeyOverride(Context context, String keyToken) {
        SharedPreferences prefs = preferences(context);
        if (prefs == null || keyToken == null) {
            return;
        }
        String normalized = normalizeKeyToken(keyToken);
        try {
            JSONObject root = new JSONObject(prefs.getString(PREF_PER_KEY_JSON, "{}"));
            root.remove(normalized);
            prefs.edit().putString(PREF_PER_KEY_JSON, root.toString()).apply();
            invalidateCache();
        } catch (Throwable t) {
            Log.w(TAG, "Failed to clear key override for " + normalized, t);
        }
    }

    public static void clearAllOverrides(Context context) {
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putString(PREF_PER_KEY_JSON, "{}").apply();
            invalidateCache();
        }
    }

    /**
     * Resolves the effective style for a key token with strict precedence:
     * 1. Exact individual key override (e.g. "7", "n", "space", "enter")
     * 2. Group override (GROUP_NUMBERS / GROUP_LETTERS / GROUP_MODIFIERS)
     * 3. Active OLED preset (returns null on Stock preset so untouched keys stay native Gboard)
     */
    public static KeyStyle resolveKeyStyle(ConfigSnapshot config, String rawToken, String category) {
        if (config == null || !config.enabled) {
            return null;
        }
        String token = normalizeKeyToken(rawToken);
        KeyStyle exact = config.overrides.get(token);
        if (exact != null) {
            return exact;
        }
        String groupKey = GROUP_LETTERS;
        if ("number".equals(category)) {
            groupKey = GROUP_NUMBERS;
        } else if ("modifier".equals(category)) {
            groupKey = GROUP_MODIFIERS;
        }
        KeyStyle groupOverride = config.overrides.get(groupKey);
        if (groupOverride != null) {
            return groupOverride;
        }
        if (PRESET_STOCK.equals(config.preset)) {
            return null;
        }
        if (PRESET_OLED_STEALTH.equals(config.preset) || PRESET_CUSTOM.equals(config.preset)) {
            if ("number".equals(category)) return STEALTH_NUMBER;
            if ("modifier".equals(category)) return STEALTH_MODIFIER;
            return STEALTH_LETTER;
        }
        if (PRESET_OLED_MONO.equals(config.preset)) {
            if ("number".equals(category)) return MONO_NUMBER;
            if ("modifier".equals(category)) return MONO_MODIFIER;
            return MONO_LETTER;
        }
        if ("number".equals(category)) return NEON_NUMBER;
        if ("modifier".equals(category)) return NEON_MODIFIER;
        return NEON_LETTER;
    }

    public static boolean hasAnyVisualStyling(ConfigSnapshot config) {
        if (config == null || !config.enabled) {
            return false;
        }
        return config.oledBackground
                || !BG_MEDIA_NONE.equals(config.bgMediaMode)
                || !PRESET_STOCK.equals(config.preset)
                || !config.overrides.isEmpty();
    }

    private static File resolveStorageFile(Context context, String fileName) {
        if (context == null) {
            return null;
        }
        Context storage = context.getApplicationContext() != null
                ? context.getApplicationContext() : context;
        try {
            if (!storage.isDeviceProtectedStorage()) {
                Context dp = storage.createDeviceProtectedStorageContext();
                if (dp != null) {
                    storage = dp;
                }
            }
        } catch (Throwable ignored) {
        }
        return new File(storage.getFilesDir(), fileName);
    }

    public static File getCustomFontFile(Context context) {
        return resolveStorageFile(context, CUSTOM_FONT_FILENAME);
    }

    public static File getMinecraftFontFile(Context context) {
        return resolveStorageFile(context, MINECRAFT_FONT_FILENAME);
    }

    public static boolean hasImportedCustomFont(Context context) {
        File file = getCustomFontFile(context);
        return file != null && file.isFile() && file.length() > 12;
    }

    public static String getImportedFontLabel(Context context) {
        SharedPreferences prefs = preferences(context);
        if (prefs == null) return "";
        String name = prefs.getString(PREF_CUSTOM_FONT_NAME, "");
        return name != null ? name : "";
    }

    /** Switches between Default (Gboard), Minecraft (Built-in), and Custom Imported font. */
    public static boolean setFontMode(Context context, String mode) {
        if (context == null) {
            return false;
        }
        String safe = sanitizeFontMode(mode);
        if (FONT_MODE_MINECRAFT.equals(safe)) {
            if (!ensureMinecraftFontExtracted(context)) {
                return false;
            }
        } else if (FONT_MODE_CUSTOM.equals(safe)) {
            if (!hasImportedCustomFont(context)) {
                return false;
            }
        }
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit().putString(PREF_FONT_MODE, safe).apply();
        }
        invalidateFontCache();
        invalidateCache();
        return true;
    }

    private static boolean ensureMinecraftFontExtracted(Context context) {
        File target = getMinecraftFontFile(context);
        if (target == null) {
            return false;
        }
        if (target.isFile() && target.length() > 1000) {
            return true;
        }
        FileOutputStream fos = null;
        try {
            byte[] bytes = ScribeBoardBuiltinFonts.decodeMinecraftFont();
            if (!isValidFontHeader(bytes)) {
                return false;
            }
            fos = new FileOutputStream(target);
            fos.write(bytes);
            fos.flush();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to extract built-in Minecraft font", t);
            return false;
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    /** Validates and installs a user-selected .ttf or .otf font file. */
    public static boolean installCustomFont(Context context, String displayName, byte[] data) {
        if (context == null || data == null || data.length < 12 || !isValidFontHeader(data)) {
            return false;
        }
        File target = getCustomFontFile(context);
        if (target == null) {
            return false;
        }
        FileOutputStream fos = null;
        try {
            fos = new FileOutputStream(target);
            fos.write(data);
            fos.flush();
            Typeface verified = Typeface.createFromFile(target);
            if (verified == null) {
                target.delete();
                return false;
            }
            SharedPreferences prefs = preferences(context);
            if (prefs != null) {
                String label = (displayName != null && !displayName.trim().isEmpty())
                        ? displayName.trim() : "Custom Font";
                prefs.edit()
                        .putString(PREF_CUSTOM_FONT_NAME, label)
                        .putString(PREF_FONT_MODE, FONT_MODE_CUSTOM)
                        .apply();
            }
            cachedCustomFont = verified;
            loadedFontMode = FONT_MODE_CUSTOM;
            invalidateCache();
            return true;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to install custom font", t);
            try {
                target.delete();
            } catch (Throwable ignored) {
            }
            return false;
        } finally {
            if (fos != null) {
                try {
                    fos.close();
                } catch (Throwable ignored) {
                }
            }
        }
    }

    public static void clearCustomFont(Context context) {
        File target = getCustomFontFile(context);
        if (target != null && target.exists()) {
            target.delete();
        }
        SharedPreferences prefs = preferences(context);
        if (prefs != null) {
            prefs.edit()
                    .remove(PREF_CUSTOM_FONT_NAME)
                    .putString(PREF_FONT_MODE, FONT_MODE_DEFAULT)
                    .apply();
        }
        invalidateFontCache();
        invalidateCache();
    }

    /** Loads the active keycap font once per process (zero disk I/O while typing). */
    public static Typeface getCustomFont(Context context) {
        if (context == null) {
            return null;
        }
        ConfigSnapshot cfg = getConfig(context);
        String mode = cfg.fontMode;
        if (mode.equals(loadedFontMode)) {
            return cachedCustomFont;
        }
        loadedFontMode = mode;
        cachedCustomFont = null;
        try {
            if (FONT_MODE_MINECRAFT.equals(mode)) {
                if (ensureMinecraftFontExtracted(context)) {
                    File file = getMinecraftFontFile(context);
                    if (file != null && file.isFile()) {
                        cachedCustomFont = Typeface.createFromFile(file);
                    }
                }
            } else if (FONT_MODE_CUSTOM.equals(mode)) {
                File file = getCustomFontFile(context);
                if (file != null && file.isFile() && file.length() > 12) {
                    cachedCustomFont = Typeface.createFromFile(file);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Unable to load active custom font for mode=" + mode, t);
            cachedCustomFont = null;
        }
        return cachedCustomFont;
    }

    public static boolean isValidFontHeader(byte[] data) {
        if (data == null || data.length < 4) {
            return false;
        }
        int b0 = data[0] & 0xFF;
        int b1 = data[1] & 0xFF;
        int b2 = data[2] & 0xFF;
        int b3 = data[3] & 0xFF;
        boolean isTtf = (b0 == 0x00 && b1 == 0x01 && b2 == 0x00 && b3 == 0x00);
        boolean isOtf = (b0 == 'O' && b1 == 'T' && b2 == 'T' && b3 == 'O');
        boolean isTrue = (b0 == 't' && b1 == 'r' && b2 == 'u' && b3 == 'e');
        boolean isTtc = (b0 == 't' && b1 == 't' && b2 == 'c' && b3 == 'f');
        return isTtf || isOtf || isTrue || isTtc;
    }

    public static String normalizeKeyToken(String token) {
        if (token == null) {
            return "";
        }
        String trimmed = token.trim().toLowerCase(Locale.ROOT);
        if (trimmed.equals(" ") || trimmed.equals("english") || trimmed.equals("english (us)")
                || trimmed.equals("english (india)") || trimmed.equals("qwerty")) {
            return "space";
        }
        if (trimmed.equals("del") || trimmed.equals("delete")) {
            return "backspace";
        }
        if (trimmed.equals("go") || trimmed.equals("search") || trimmed.equals("done")
                || trimmed.equals("send") || trimmed.equals("next") || trimmed.equals("return")) {
            return "enter";
        }
        return trimmed;
    }

    public static String formatHex(int color) {
        int a = Color.alpha(color);
        if (a < 255) {
            return String.format(Locale.ROOT, "#%08X", color);
        }
        return String.format(Locale.ROOT, "#%06X", (0xFFFFFF & color));
    }

    public static String formatRgbHex(int color) {
        return String.format(Locale.ROOT, "#%06X", (0xFFFFFF & color));
    }

    public static int withAlpha(int color, int alpha) {
        int a = clamp(alpha, 0, 255);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    public static int parseHexOrDefault(String hex, int fallback) {
        if (hex == null) {
            return fallback;
        }
        String s = hex.trim();
        if (!s.startsWith("#")) {
            s = "#" + s;
        }
        try {
            return Color.parseColor(s);
        } catch (Throwable ignored) {
            return fallback;
        }
    }

    static Map<String, KeyStyle> parseOverrides(String rawJson) {
        Map<String, KeyStyle> map = new HashMap<String, KeyStyle>();
        if (rawJson == null) {
            return map;
        }
        String trimmed = rawJson.trim();
        if (trimmed.isEmpty() || "{}".equals(trimmed)) {
            return map;
        }
        try {
            JSONObject root = new JSONObject(trimmed);
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String key = keys.next();
                JSONObject obj = root.optJSONObject(key);
                if (obj == null) continue;
                boolean fe = obj.optBoolean("fe", true);
                int f = parseHexOrDefault(obj.optString("f", "#161618"), 0xFF161618);
                boolean be = obj.optBoolean("be", true);
                int b = parseHexOrDefault(obj.optString("b", "#2A2A2E"), 0xFF2A2A2E);
                boolean te = obj.optBoolean("te", true);
                int t = parseHexOrDefault(obj.optString("t", "#FFFFFF"), 0xFFFFFFFF);
                map.put(normalizeKeyToken(key), new KeyStyle(fe, f, be, b, te, t));
            }
        } catch (Throwable ignored) {
        }
        return map;
    }

    private static String sanitizeFontMode(String m) {
        if (FONT_MODE_MINECRAFT.equals(m) || FONT_MODE_CUSTOM.equals(m)) {
            return m;
        }
        return FONT_MODE_DEFAULT;
    }

    private static String sanitizePreset(String p) {
        if (PRESET_OLED_STEALTH.equals(p) || PRESET_OLED_NEON.equals(p)
                || PRESET_OLED_MONO.equals(p) || PRESET_CUSTOM.equals(p)
                || PRESET_STOCK.equals(p)) {
            return p;
        }
        return PRESET_STOCK;
    }

    private static String sanitizeAnim(String a) {
        if (ANIM_CHROMA_GLOW.equals(a) || ANIM_ELASTIC_BOUNCE.equals(a)
                || ANIM_PRISM_WASH.equals(a) || ANIM_OFF.equals(a)) {
            return a;
        }
        return ANIM_OFF;
    }

    private static String sanitizeHaptic(String h) {
        if (HAPTIC_LIGHT.equals(h) || HAPTIC_CRISP.equals(h)
                || HAPTIC_MECHANICAL.equals(h) || HAPTIC_STRONG.equals(h)) {
            return h;
        }
        return HAPTIC_DEFAULT;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
