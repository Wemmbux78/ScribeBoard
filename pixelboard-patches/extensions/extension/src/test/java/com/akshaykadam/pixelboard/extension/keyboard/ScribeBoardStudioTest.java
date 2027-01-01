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
        overrides.put("7", new ScribeBoardStudioSettings.KeyStyle(0xFFFFD600, 0xFFFFFFFF, 0xFF000000));
        overrides.put("n", new ScribeBoardStudioSettings.KeyStyle(0xFFC62828, 0xFFFFFFFF, 0xFFFFFFFF));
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
        assertNotNull(key8);
        assertEquals(0xFF2962FF, key8.fillColor);
        assertNotNull(keyN);
        assertEquals(0xFFC62828, keyN.fillColor);
        assertNotNull(keySpace);
        assertEquals(0xFF00C853, keySpace.fillColor);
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
        assertEquals(4, feature.buildScreen(null).getSections().size());
    }
}
