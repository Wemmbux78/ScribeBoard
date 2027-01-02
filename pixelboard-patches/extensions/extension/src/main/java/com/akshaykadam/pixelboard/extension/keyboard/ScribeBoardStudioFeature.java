/**
 * ScribeBoard - Customized Gboard Enhancement Mod
 *
 * Customized by Sahil Bhardwaj (@Wemmbux78)
 * Repository: https://github.com/Wemmbux78/ScribeBoard
 * Based on PixelBoard by Akshay Kadam (@Akshayykadam)
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.keyboard;

import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.akshaykadam.pixelboard.extension.settings.GboardPatchesSettingsContract;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Interactive settings screen for ScribeBoard Studio:
 * Per-Key Color Painter, OLED Presets, 120Hz Tap Animations, Tactile Haptics,
 * and Custom Keycap Font (.ttf/.otf) importer.
 */
public final class ScribeBoardStudioFeature implements GboardPatchesSettingsContract.Feature {

    private static final String[][] KEYBOARD_ROWS = new String[][] {
            {"1", "2", "3", "4", "5", "6", "7", "8", "9", "0"},
            {"q", "w", "e", "r", "t", "y", "u", "i", "o", "p"},
            {"a", "s", "d", "f", "g", "h", "j", "k", "l"},
            {"shift", "z", "x", "c", "v", "b", "n", "m", "backspace"},
            {"?123", ",", "globe", "space", ".", "enter"}
    };

    private static final String[] SWATCH_NAMES = new String[] {
            "Pure Black", "Matte Dark", "Slate", "White",
            "Crimson Red", "Neon Yellow", "Emerald Green", "Electric Cyan",
            "Royal Blue", "Deep Purple", "Hot Pink", "Amber Orange"
    };

    private static final int[] SWATCH_COLORS = new int[] {
            0xFF000000, 0xFF141414, 0xFF3A3A3A, 0xFFFFFFFF,
            0xFFC62828, 0xFFFFD600, 0xFF00C853, 0xFF00E5FF,
            0xFF2962FF, 0xFF4A148C, 0xFFFF2E63, 0xFFFF6D00
    };

    public ScribeBoardStudioFeature(Context context) {
    }

    @Override
    public String getEntryTitle() {
        return "ScribeBoard Studio";
    }

    @Override
    public String getEntrySummary() {
        return "Per-key colors, OLED themes, 120Hz animations, haptics & custom fonts";
    }

    @Override
    public boolean isAvailable(Context context) {
        return true;
    }

    @Override
    public GboardPatchesSettingsContract.Screen buildScreen(
            GboardPatchesSettingsContract.FeatureHost host) {
        Context ctx = host != null ? host.getContext() : null;
        ScribeBoardStudioSettings.ConfigSnapshot cfg = ScribeBoardStudioSettings.getConfig(ctx);

        List<GboardPatchesSettingsContract.Section> sections =
                new ArrayList<GboardPatchesSettingsContract.Section>();

        // 1. Theme & Per-Key Color Studio
        List<GboardPatchesSettingsContract.Row> themeRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        themeRows.add(new GboardPatchesSettingsContract.ToggleRow(
                "Enable ScribeBoard Studio",
                "Applies your custom per-key colors, fonts, and effects on top of Gboard",
                true,
                cfg.enabled,
                checked -> {
                    ScribeBoardStudioSettings.setEnabled(ctx, checked);
                    GboardPatchesSettingsContract.refresh(host);
                }));

        themeRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Theme Preset",
                "Quick starting palette (your per-key edits always stay on top)",
                presetLabel(cfg.preset),
                true,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Theme Preset",
                        new String[] {
                                "Stock Google Look (Only Custom Keys Recolored)",
                                "OLED Stealth (Sleek Black & Graphite)",
                                "OLED Neon (Red Numbers + Purple Modifiers)",
                                "OLED Monochrome (Minimal Black & White)"
                        },
                        new String[] {
                                ScribeBoardStudioSettings.PRESET_STOCK,
                                ScribeBoardStudioSettings.PRESET_OLED_STEALTH,
                                ScribeBoardStudioSettings.PRESET_OLED_NEON,
                                ScribeBoardStudioSettings.PRESET_OLED_MONO
                        },
                        cfg.preset,
                        null,
                        null,
                        selected -> {
                            ScribeBoardStudioSettings.setPreset(ctx, selected);
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        themeRows.add(new GboardPatchesSettingsContract.ToggleRow(
                "Pure OLED Black Backdrop (#000000)",
                "Turns off AMOLED pixels behind keys to save battery",
                cfg.enabled,
                cfg.oledBackground,
                checked -> {
                    ScribeBoardStudioSettings.setOledBackground(ctx, checked);
                    GboardPatchesSettingsContract.refresh(host);
                }));

        themeRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Per-Key Color Painter",
                "Tap any individual key (7, N, Space, Enter...) to customize fill, border & text ("
                        + cfg.overrides.size() + " custom)",
                cfg.enabled,
                () -> openKeyboardPainterDialog(host)));

        themeRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Quick Group Painter",
                "Paint All Numbers, All Letters, or All Modifiers in one tap",
                cfg.enabled,
                () -> openGroupPainterChooser(host)));

        themeRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Key Corner Roundness",
                "Shape of each keycap",
                cfg.keyRadiusDp + " dp",
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Key Corner Roundness",
                        new String[] {"Sharp (2 dp)", "Subtle (6 dp)", "Rounded (10 dp)", "Pill (16 dp)"},
                        new String[] {"2", "6", "10", "16"},
                        String.valueOf(cfg.keyRadiusDp),
                        null,
                        null,
                        val -> {
                            try {
                                ScribeBoardStudioSettings.setKeyRadiusDp(ctx, Integer.parseInt(val));
                            } catch (NumberFormatException ignored) {
                            }
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        themeRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Key Border Outline",
                "Crisp keycap border thickness",
                cfg.keyBorderDp == 0 ? "None" : (cfg.keyBorderDp + " dp"),
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Key Border Outline",
                        new String[] {"None (0 dp)", "Crisp (1 dp)", "Bold (2 dp)"},
                        new String[] {"0", "1", "2"},
                        String.valueOf(cfg.keyBorderDp),
                        null,
                        null,
                        val -> {
                            try {
                                ScribeBoardStudioSettings.setKeyBorderDp(ctx, Integer.parseInt(val));
                            } catch (NumberFormatException ignored) {
                            }
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        sections.add(new GboardPatchesSettingsContract.Section("Per-Key Color Studio", themeRows));

        // 2. 120Hz Animations & Tactile Haptics
        List<GboardPatchesSettingsContract.Row> motionRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        motionRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "120Hz Keypress Animation",
                "Zero-allocation GPU-smooth tap effects tuned for low battery drain",
                animLabel(cfg.animStyle),
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "120Hz Keypress Animation",
                        new String[] {
                                "Chroma Glow (Neon Edge Pulse)",
                                "Elastic Bounce (120Hz Spring)",
                                "Prism Wash (Dynamic Color Sweep)",
                                "Off (Maximum Battery)"
                        },
                        new String[] {
                                ScribeBoardStudioSettings.ANIM_CHROMA_GLOW,
                                ScribeBoardStudioSettings.ANIM_ELASTIC_BOUNCE,
                                ScribeBoardStudioSettings.ANIM_PRISM_WASH,
                                ScribeBoardStudioSettings.ANIM_OFF
                        },
                        cfg.animStyle,
                        null,
                        null,
                        val -> {
                            ScribeBoardStudioSettings.setAnimStyle(ctx, val);
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        motionRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Keypress Haptic Feel",
                "Tactile vibration feedback on every keypress (sounds stay off by default)",
                hapticLabel(cfg.hapticStrength),
                true,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Keypress Haptic Feel",
                        new String[] {
                                "Gboard Default (Native)",
                                "Light Tap",
                                "Crisp Click",
                                "Mechanical Thock",
                                "Strong Tactile"
                        },
                        new String[] {
                                ScribeBoardStudioSettings.HAPTIC_DEFAULT,
                                ScribeBoardStudioSettings.HAPTIC_LIGHT,
                                ScribeBoardStudioSettings.HAPTIC_CRISP,
                                ScribeBoardStudioSettings.HAPTIC_MECHANICAL,
                                ScribeBoardStudioSettings.HAPTIC_STRONG
                        },
                        cfg.hapticStrength,
                        null,
                        null,
                        val -> {
                            ScribeBoardStudioSettings.setHapticStrength(ctx, val);
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        sections.add(new GboardPatchesSettingsContract.Section("120Hz Motion & Haptics", motionRows));

        // 3. Custom Keycap Font (.ttf / .otf)
        List<GboardPatchesSettingsContract.Row> fontRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        String fontStatus = cfg.customFontName.isEmpty()
                ? "Default keyboard font (tap to import .ttf or .otf)"
                : "Active: " + cfg.customFontName + " (keycaps & popups only; typing stays standard)";
        fontRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Import Custom Font (.ttf / .otf)",
                fontStatus,
                true,
                () -> GboardPatchesSettingsContract.openBinaryDocument(
                        host,
                        new String[] {"*/*"},
                        doc -> {
                            if (doc == null || ctx == null) return;
                            boolean ok = ScribeBoardStudioSettings.installCustomFont(
                                    ctx, doc.getDisplayName(), doc.getData());
                            GboardPatchesSettingsContract.showMessage(
                                    host,
                                    ok ? ("Applied custom font: " + doc.getDisplayName())
                                       : "Invalid font file. Please select a valid .ttf or .otf file.");
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        if (!cfg.customFontName.isEmpty()) {
            fontRows.add(new GboardPatchesSettingsContract.CommandRow(
                    "Reset to Default Font",
                    "Remove custom keycap font and restore default typography",
                    true,
                    () -> {
                        ScribeBoardStudioSettings.clearCustomFont(ctx);
                        GboardPatchesSettingsContract.showMessage(host, "Restored default font.");
                        GboardPatchesSettingsContract.refresh(host);
                    }));
        }

        sections.add(new GboardPatchesSettingsContract.Section("Custom Keycap Font", fontRows));

        // 4. Reset Controls
        List<GboardPatchesSettingsContract.Row> resetRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        resetRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Reset All Per-Key Color Overrides",
                "Clears all custom key & group colors back to the active preset",
                !cfg.overrides.isEmpty(),
                () -> {
                    ScribeBoardStudioSettings.clearAllOverrides(ctx);
                    GboardPatchesSettingsContract.showMessage(host, "All custom key colors reset.");
                    GboardPatchesSettingsContract.refresh(host);
                }));
        sections.add(new GboardPatchesSettingsContract.Section("Reset", resetRows));

        return new GboardPatchesSettingsContract.Screen(
                "ScribeBoard Studio",
                "ScribeBoard",
                "ScribeBoard Studio",
                "Customize individual keys, OLED colors, 120Hz tap animations, haptics, and keycap fonts.",
                Collections.emptyList(),
                sections);
    }

    private void openGroupPainterChooser(GboardPatchesSettingsContract.FeatureHost host) {
        GboardPatchesSettingsContract.showChoiceDialog(
                host,
                "Choose Key Group to Paint",
                new String[] {
                        "Number Row (1 - 0)",
                        "Letter Keys (A - Z)",
                        "Modifier & Action Keys (Shift, Del, Enter, ?123)"
                },
                new String[] {
                        ScribeBoardStudioSettings.GROUP_NUMBERS,
                        ScribeBoardStudioSettings.GROUP_LETTERS,
                        ScribeBoardStudioSettings.GROUP_MODIFIERS
                },
                ScribeBoardStudioSettings.GROUP_NUMBERS,
                null,
                null,
                groupToken -> openSingleKeyEditorDialog(host, groupToken, groupDisplayName(groupToken), groupCategory(groupToken)));
    }

    private void openKeyboardPainterDialog(GboardPatchesSettingsContract.FeatureHost host) {
        GboardPatchesSettingsContract.showManagedDialog(host, onDismiss -> {
            Context ctx = host != null ? host.getContext() : null;
            if (ctx == null) {
                return false;
            }
            ScribeBoardStudioSettings.ConfigSnapshot cfg = ScribeBoardStudioSettings.getConfig(ctx);
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);

            LinearLayout container = new LinearLayout(ctx);
            container.setOrientation(LinearLayout.VERTICAL);
            container.setBackgroundColor(Color.BLACK);
            int pad = dp(ctx, 10);
            container.setPadding(pad, pad, pad, pad);

            TextView hint = new TextView(ctx);
            hint.setText("Tap any key below to change its Fill, Border & Text color:");
            hint.setTextColor(0xFFCCCCCC);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            hint.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 10));
            container.addView(hint);

            AlertDialog[] holder = new AlertDialog[1];

            for (String[] rowKeys : KEYBOARD_ROWS) {
                LinearLayout row = new LinearLayout(ctx);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                rowLp.bottomMargin = dp(ctx, 6);
                row.setLayoutParams(rowLp);

                for (String token : rowKeys) {
                    String cat = ScribeBoardStudioRuntime.categorizeKey(token, null);
                    ScribeBoardStudioSettings.KeyStyle style =
                            ScribeBoardStudioSettings.resolveKeyStyle(cfg, token, cat);
                    int fill = style != null ? style.fillColor : 0xFF141414;
                    int border = style != null ? style.borderColor : 0xFF424242;
                    int text = style != null ? style.textColor : Color.WHITE;

                    TextView btn = new TextView(ctx);
                    btn.setText(prettyKeyLabel(token));
                    btn.setTextColor(text);
                    btn.setGravity(Gravity.CENTER);
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, token.length() > 2 ? 10f : 13f);
                    if (customFont != null) {
                        btn.setTypeface(customFont);
                    }

                    GradientDrawable gd = new GradientDrawable();
                    gd.setColor(fill);
                    gd.setCornerRadius(dp(ctx, Math.min(cfg.keyRadiusDp, 12)));
                    gd.setStroke(dp(ctx, Math.max(1, cfg.keyBorderDp)), border);
                    btn.setBackground(gd);

                    float weight = "space".equals(token) ? 3.5f
                            : ("enter".equals(token) || "shift".equals(token) || "backspace".equals(token) || "?123".equals(token) ? 1.5f : 1.0f);
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(ctx, 40), weight);
                    lp.leftMargin = dp(ctx, 2);
                    lp.rightMargin = dp(ctx, 2);
                    btn.setLayoutParams(lp);

                    btn.setOnClickListener(v -> {
                        if (holder[0] != null) {
                            holder[0].dismiss();
                        }
                        openSingleKeyEditorDialog(host, token, "Key '" + prettyKeyLabel(token) + "'", cat);
                    });
                    row.addView(btn);
                }
                container.addView(row);
            }

            AlertDialog dialog = new AlertDialog.Builder(ctx)
                    .setTitle("Per-Key Color Painter")
                    .setView(container)
                    .setNegativeButton("Done", null)
                    .create();
            holder[0] = dialog;
            dialog.setOnDismissListener(d -> {
                if (onDismiss != null) onDismiss.run();
            });
            dialog.show();
            return true;
        });
    }

    private void openSingleKeyEditorDialog(GboardPatchesSettingsContract.FeatureHost host,
            String token, String title, String category) {
        GboardPatchesSettingsContract.showManagedDialog(host, onDismiss -> {
            Context ctx = host != null ? host.getContext() : null;
            if (ctx == null) {
                return false;
            }
            ScribeBoardStudioSettings.ConfigSnapshot cfg = ScribeBoardStudioSettings.getConfig(ctx);
            ScribeBoardStudioSettings.KeyStyle current =
                    ScribeBoardStudioSettings.resolveKeyStyle(cfg, token, category);

            final int[] fillColor = new int[] {current != null ? current.fillColor : 0xFF141414};
            final int[] borderColor = new int[] {current != null ? current.borderColor : 0xFFFFFFFF};
            final int[] textColor = new int[] {current != null ? current.textColor : 0xFFFFFFFF};

            ScrollView scroll = new ScrollView(ctx);
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(ctx, 14);
            root.setPadding(pad, pad, pad, pad);
            scroll.addView(root);

            TextView preview = new TextView(ctx);
            preview.setText(prettyKeyLabel(token));
            preview.setGravity(Gravity.CENTER);
            preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
            LinearLayout.LayoutParams prevLp = new LinearLayout.LayoutParams(
                    dp(ctx, 140), dp(ctx, 54));
            prevLp.gravity = Gravity.CENTER_HORIZONTAL;
            prevLp.bottomMargin = dp(ctx, 14);
            preview.setLayoutParams(prevLp);
            root.addView(preview);

            final EditText fillHex = new EditText(ctx);
            final EditText borderHex = new EditText(ctx);
            final EditText textHex = new EditText(ctx);

            Runnable updatePreview = () -> {
                GradientDrawable gd = new GradientDrawable();
                gd.setColor(fillColor[0]);
                gd.setCornerRadius(dp(ctx, cfg.keyRadiusDp));
                gd.setStroke(dp(ctx, Math.max(1, cfg.keyBorderDp)), borderColor[0]);
                preview.setBackground(gd);
                preview.setTextColor(textColor[0]);
                fillHex.setText(ScribeBoardStudioSettings.formatHex(fillColor[0]));
                borderHex.setText(ScribeBoardStudioSettings.formatHex(borderColor[0]));
                textHex.setText(ScribeBoardStudioSettings.formatHex(textColor[0]));
            };

            addColorPickerSection(ctx, root, "Key Fill Color", fillColor, fillHex, updatePreview);
            addColorPickerSection(ctx, root, "Key Border Color", borderColor, borderHex, updatePreview);
            addColorPickerSection(ctx, root, "Key Label / Icon Color", textColor, textHex, updatePreview);
            updatePreview.run();

            AlertDialog dialog = new AlertDialog.Builder(ctx)
                    .setTitle("Customize " + title)
                    .setView(scroll)
                    .setPositiveButton("Save", (d, w) -> {
                        int f = ScribeBoardStudioSettings.parseHexOrDefault(fillHex.getText().toString(), fillColor[0]);
                        int b = ScribeBoardStudioSettings.parseHexOrDefault(borderHex.getText().toString(), borderColor[0]);
                        int t = ScribeBoardStudioSettings.parseHexOrDefault(textHex.getText().toString(), textColor[0]);
                        ScribeBoardStudioSettings.setKeyOverride(ctx, token, f, b, t);
                        Toast.makeText(ctx, "Saved " + title, Toast.LENGTH_SHORT).show();
                        GboardPatchesSettingsContract.refresh(host);
                    })
                    .setNeutralButton("Reset Key", (d, w) -> {
                        ScribeBoardStudioSettings.clearKeyOverride(ctx, token);
                        Toast.makeText(ctx, "Reset " + title, Toast.LENGTH_SHORT).show();
                        GboardPatchesSettingsContract.refresh(host);
                    })
                    .setNegativeButton("Cancel", null)
                    .create();
            dialog.setOnDismissListener(d -> {
                if (onDismiss != null) onDismiss.run();
            });
            dialog.show();
            return true;
        });
    }

    private void addColorPickerSection(Context ctx, LinearLayout parent, String label,
            int[] colorHolder, EditText hexInput, Runnable onChanged) {
        TextView header = new TextView(ctx);
        header.setText(label);
        header.setTypeface(Typeface.DEFAULT_BOLD);
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        header.setPadding(0, dp(ctx, 8), 0, dp(ctx, 4));
        parent.addView(header);

        for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
            LinearLayout swatchRow = new LinearLayout(ctx);
            swatchRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            rlp.bottomMargin = dp(ctx, 6);
            swatchRow.setLayoutParams(rlp);

            for (int col = 0; col < 6; col++) {
                int idx = rowIdx * 6 + col;
                final int swatchColor = SWATCH_COLORS[idx];
                View swatch = new View(ctx);
                swatch.setContentDescription(SWATCH_NAMES[idx]);
                GradientDrawable bg = new GradientDrawable();
                bg.setShape(GradientDrawable.OVAL);
                bg.setColor(swatchColor);
                bg.setStroke(dp(ctx, 1), 0xFF888888);
                swatch.setBackground(bg);

                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34));
                slp.rightMargin = dp(ctx, 8);
                swatch.setLayoutParams(slp);
                swatch.setOnClickListener(v -> {
                    colorHolder[0] = swatchColor;
                    onChanged.run();
                });
                swatchRow.addView(swatch);
            }
            parent.addView(swatchRow);
        }

        hexInput.setHint("#RRGGBB");
        hexInput.setSingleLine(true);
        hexInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        parent.addView(hexInput);
    }

    private static String prettyKeyLabel(String token) {
        if ("shift".equals(token)) return "SHIFT";
        if ("backspace".equals(token)) return "DEL";
        if ("enter".equals(token)) return "ENTER";
        if ("space".equals(token)) return "SPACE";
        if ("globe".equals(token)) return "LANG";
        if (ScribeBoardStudioSettings.GROUP_NUMBERS.equals(token)) return "123";
        if (ScribeBoardStudioSettings.GROUP_LETTERS.equals(token)) return "ABC";
        if (ScribeBoardStudioSettings.GROUP_MODIFIERS.equals(token)) return "MOD";
        return token.toUpperCase(Locale.ROOT);
    }

    private static String groupDisplayName(String groupToken) {
        if (ScribeBoardStudioSettings.GROUP_NUMBERS.equals(groupToken)) return "All Numbers";
        if (ScribeBoardStudioSettings.GROUP_MODIFIERS.equals(groupToken)) return "All Modifiers";
        return "All Letters";
    }

    private static String groupCategory(String groupToken) {
        if (ScribeBoardStudioSettings.GROUP_NUMBERS.equals(groupToken)) return "number";
        if (ScribeBoardStudioSettings.GROUP_MODIFIERS.equals(groupToken)) return "modifier";
        return "letter";
    }

    private static String presetLabel(String preset) {
        if (ScribeBoardStudioSettings.PRESET_OLED_STEALTH.equals(preset)) return "OLED Stealth";
        if (ScribeBoardStudioSettings.PRESET_OLED_NEON.equals(preset)) return "OLED Neon";
        if (ScribeBoardStudioSettings.PRESET_OLED_MONO.equals(preset)) return "OLED Monochrome";
        if (ScribeBoardStudioSettings.PRESET_CUSTOM.equals(preset)) return "Custom";
        return "Stock Google";
    }

    private static String animLabel(String anim) {
        if (ScribeBoardStudioSettings.ANIM_ELASTIC_BOUNCE.equals(anim)) return "Elastic Bounce";
        if (ScribeBoardStudioSettings.ANIM_PRISM_WASH.equals(anim)) return "Prism Wash";
        if (ScribeBoardStudioSettings.ANIM_OFF.equals(anim)) return "Off (Max Battery)";
        return "Chroma Glow";
    }

    private static String hapticLabel(String haptic) {
        if (ScribeBoardStudioSettings.HAPTIC_LIGHT.equals(haptic)) return "Light Tap";
        if (ScribeBoardStudioSettings.HAPTIC_CRISP.equals(haptic)) return "Crisp Click";
        if (ScribeBoardStudioSettings.HAPTIC_MECHANICAL.equals(haptic)) return "Mechanical";
        if (ScribeBoardStudioSettings.HAPTIC_STRONG.equals(haptic)) return "Strong Tactile";
        return "Gboard Default";
    }

    private static int dp(Context ctx, int value) {
        return Math.round(value * ctx.getResources().getDisplayMetrics().density);
    }
}
