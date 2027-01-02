package com.akshaykadam.pixelboard.extension.keyboard;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.annotation.Config;

import java.util.HashMap;
import java.util.Map;

@RunWith(RobolectricTestRunner.class)
@Config(sdk = 35)
public final class ScribeBoardStudioTest {

    @Test
    public void perKeyOverrideTakesPrecedenceOverGroupAndPreset() {
        Map<String, ScribeBoardStudioSettings.KeyStyle> overrides =
                new HashMap<String, ScribeBoardStudioSettings.KeyStyle>();
        overrides.put("7", new ScribeBoardStudioSettings.KeyStyle(true, 0xFFFFD600, true, 0xFFFFFFFF, true, 0xFF000000));
        overrides.put("n", new ScribeBoardStudioSettings.KeyStyle(true, 0xFFC62828, false, 0xFFFFFFFF, true, 0xFFFFFFFF));
        overrides.put("space", new ScribeBoardStudioSettings.KeyStyle(0xFF00C853, 0xFFFFFFFF, 0xFFFFFFFF));
        overrides.put(ScribeBoardStudioSettings.GROUP_NUMBERS,
                new ScribeBoardStudioSettings.KeyStyle(0xFF2962FF, 0xFFFFFFFF, 0xFFFFFFFF));

        ScribeBoardStudioSettings.ConfigSnapshot config = new ScribeBoardStudioSettings.ConfigSnapshot(
                1, true, ScribeBoardStudioSettings.PRESET_OLED_NEON, true,
                10, 1, ScribeBoardStudioSettings.ANIM_CHROMA_GLOW,
                ScribeBoardStudioSettings.HAPTIC_CRISP, "", overrides);

        ScribeBoardStudioSettings.KeyStyle key7 = ScribeBoardStudioSettings.resolveKeyStyle(config, "7", "number");
        ScribeBoardStudioSettings.KeyStyle key8 = ScribeBoardStudioSettings.resolveKeyStyle(config, "8", "number");
        ScribeBoardStudioSettings.KeyStyle keyN = ScribeBoardStudioSettings.resolveKeyStyle(config, "N", "letter");
        ScribeBoardStudioSettings.KeyStyle keySpace = ScribeBoardStudioSettings.resolveKeyStyle(config, "English", "letter");

        assertNotNull(key7);
        assertEquals(0xFFFFD600, key7.fillColor);
        assertTrue(key7.borderEnabled);
        assertNotNull(key8);
        assertEquals(0xFF2962FF, key8.fillColor);
        assertNotNull(keyN);
        assertEquals(0xFFC62828, keyN.fillColor);
        assertFalse(keyN.borderEnabled);
        assertTrue(keyN.fillEnabled);
        assertTrue(keyN.textEnabled);
        assertNotNull(keySpace);
        assertEquals(0xFF00C853, keySpace.fillColor);
    }

    @Test
    public void parseOverridesSupportsPerKeyBooleanTogglesAndLegacyJson() {
        String json = "{\"n\":{\"fe\":true,\"f\":\"#C62828\",\"be\":false,\"b\":\"#FFFFFF\",\"te\":true,\"t\":\"#FFFFFF\"},"
                + "\"7\":{\"f\":\"#FFD600\",\"b\":\"#FFFFFF\",\"t\":\"#000000\"}}";
        Map<String, ScribeBoardStudioSettings.KeyStyle> parsed =
                ScribeBoardStudioSettings.parseOverrides(json);
        ScribeBoardStudioSettings.KeyStyle keyN = parsed.get("n");
        ScribeBoardStudioSettings.KeyStyle key7 = parsed.get("7");

        assertNotNull(keyN);
        assertTrue(keyN.fillEnabled);
        assertFalse(keyN.borderEnabled);
        assertTrue(keyN.textEnabled);

        assertNotNull(key7);
        assertTrue(key7.fillEnabled);
        assertTrue(key7.borderEnabled);
        assertTrue(key7.textEnabled);
    }

    @Test
    public void builtinMinecraftFontDecodesValidOpenTypeHeader() {
        byte[] bytes = ScribeBoardBuiltinFonts.decodeMinecraftFont();
        assertTrue(bytes.length > 10000);
        assertTrue(ScribeBoardStudioSettings.isValidFontHeader(bytes));
    }

    @Test
    public void fontHeaderValidationAcceptsTtfAndOtfOnly() {
        assertTrue(ScribeBoardStudioSettings.isValidFontHeader(new byte[] {0x00, 0x01, 0x00, 0x00, 0x01}));
        assertTrue(ScribeBoardStudioSettings.isValidFontHeader(new byte[] {'O', 'T', 'T', 'O', 0x01}));
        assertFalse(ScribeBoardStudioSettings.isValidFontHeader(new byte[] {'P', 'K', 0x03, 0x04}));
        assertFalse(ScribeBoardStudioSettings.isValidFontHeader(null));
    }

    @Test
    public void featureBuildsCleanSettingsScreen() {
        ScribeBoardStudioFeature feature = new ScribeBoardStudioFeature(null);
        assertEquals("ScribeBoard Studio", feature.getEntryTitle());
        assertTrue(feature.isAvailable(null));
        assertNotNull(feature.buildScreen(null));
        assertEquals(5, feature.buildScreen(null).getSections().size());
    }

    @Test
    public void backgroundMediaHeaderValidationDistinguishesGifAndImageFormats() {
        assertTrue(ScribeBoardBackgroundMediaRuntime.isValidGifOrWebpHeader(
                new byte[] {'G', 'I', 'F', '8', '9', 'a'}));
        assertTrue(ScribeBoardBackgroundMediaRuntime.isValidGifOrWebpHeader(
                new byte[] {'R', 'I', 'F', 'F', 0, 0, 0, 0, 'W', 'E', 'B', 'P'}));
        assertFalse(ScribeBoardBackgroundMediaRuntime.isValidGifOrWebpHeader(
                new byte[] {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A}));
        assertTrue(ScribeBoardBackgroundMediaRuntime.isValidImageHeader(
                new byte[] {(byte) 0x89, 'P', 'N', 'G'}));
        assertTrue(ScribeBoardBackgroundMediaRuntime.isValidImageHeader(
                new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0}));
        assertEquals(5000, ScribeBoardBackgroundMediaRuntime.VIDEO_LOOP_LIMIT_MS);
    }

    @Test
    public void argbTransparencyPreservedInFormatAndParseOverrides() {
        int translucentRed = ScribeBoardStudioSettings.withAlpha(0xFFC62828, 128);
        String hex = ScribeBoardStudioSettings.formatHex(translucentRed);
        assertEquals("#80C62828", hex);
        assertEquals("#C62828", ScribeBoardStudioSettings.formatHex(0xFFC62828));

        String json = "{\"a\":{\"fe\":true,\"f\":\"#80C62828\",\"be\":true,\"b\":\"#66FFFFFF\",\"te\":true,\"t\":\"#CCFFFFFF\"}}";
        Map<String, ScribeBoardStudioSettings.KeyStyle> parsed =
                ScribeBoardStudioSettings.parseOverrides(json);
        ScribeBoardStudioSettings.KeyStyle keyA = parsed.get("a");
        assertNotNull(keyA);
        assertEquals(0x80C62828, keyA.fillColor);
        assertEquals(0x66FFFFFF, keyA.borderColor);
        assertEquals(0xCCFFFFFF, keyA.textColor);
    }

    @Test
    public void headerBackButtonDetectsScreenshotAndClipboardSuggestionsOnly() {
        assertTrue(ScribeBoardHeaderBackButtonRuntime.isClipboardSuggestionLabel(
                "screenshot", "", false));
        assertTrue(ScribeBoardHeaderBackButtonRuntime.isClipboardSuggestionLabel(
                "hello world", "paste from clipboard", false));
        assertTrue(ScribeBoardHeaderBackButtonRuntime.isClipboardSuggestionLabel(
                "123456", "", true));
        assertFalse(ScribeBoardHeaderBackButtonRuntime.isClipboardSuggestionLabel(
                "hello", "", false));
    }
}
