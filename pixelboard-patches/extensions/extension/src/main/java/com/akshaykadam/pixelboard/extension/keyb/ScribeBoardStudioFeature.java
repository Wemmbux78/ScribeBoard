/**
 * ScribeBoard - Customized Gboard Enhancement Mod
 *
 * Customized by Sahil Bhardwaj (@Wemmbux78)
 * Repository: https://github.com/Wemmbux78/ScribeBoard
 * Based on PixelBoard by Akshay Kadam (@Akshayykadam)
 * Licensed under the GNU General Public License v3.0 (GPLv3)
 */
package com.akshaykadam.pixelboard.extension.keyboard;

import android.app.Activity;
import android.app.AlertDialog;
import android.net.Uri;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ComposeShader;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import com.akshaykadam.pixelboard.extension.BuildConfig;
import com.akshaykadam.pixelboard.extension.settings.GboardPatchesSettingsActivity;
import com.akshaykadam.pixelboard.extension.settings.GboardPatchesSettingsContract;
import com.akshaykadam.pixelboard.extension.updater.PixelBoardUpdateManager;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Interactive settings screen for ScribeBoard Studio:
 * Per-Key Color Painter with interactive 2D Color Pad + Hue Bar + independent
 * Fill/Border/Label ON/OFF toggles, Built-in Minecraft Font + Custom .ttf/.otf
 * Font Importer, 120Hz Tap Animations, and Tactile Haptics.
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
        return "Per-key colors, color pad, Minecraft & custom fonts, animations & haptics";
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

        // 1. Per-Key Color Studio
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
                "Tap any key (7, N, Space, Enter...) to pick Fill, Border & Label colors + transparency ("
                        + cfg.overrides.size() + " custom)",
                cfg.enabled,
                () -> openKeyboardPainterDialog(host)));

        themeRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Quick Group Painter",
                "Paint All Numbers, All Letters, or All Modifiers with color pad & transparency bars",
                cfg.enabled,
                () -> openGroupPainterChooser(host)));

        themeRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Key Corner Roundness",
                "Shape of custom-styled keycaps",
                cfg.keyRadiusDp + " dp",
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Key Corner Roundness",
                        new String[] {"Sharp (2 dp)", "Subtle (6 dp)", "Rounded (8 dp)", "Pill (16 dp)"},
                        new String[] {"2", "6", "8", "16"},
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
                "Key Border Thickness",
                "Outline thickness for keys that have Key Border turned ON",
                cfg.keyBorderDp == 0 ? "Thin (0.9 dp)" : (cfg.keyBorderDp + " dp"),
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Key Border Thickness",
                        new String[] {"Crisp (1 dp)", "Bold (2 dp)", "Thick (3 dp)"},
                        new String[] {"1", "2", "3"},
                        String.valueOf(Math.max(1, cfg.keyBorderDp)),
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

        // 2. Keyboard Background (Image / Animated GIF / 5-Second Video)
        List<GboardPatchesSettingsContract.Row> bgRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();

        boolean hasBgMedia = !ScribeBoardStudioSettings.BG_MEDIA_NONE.equals(cfg.bgMediaMode);
        String activeBgLabel = bgMediaStatusLabel(cfg);

        bgRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Set Background Image",
                ScribeBoardStudioSettings.BG_MEDIA_IMAGE.equals(cfg.bgMediaMode)
                        ? ("Active: " + activeBgLabel + " (works with per-key colors)")
                        : "Pick any photo (.jpg / .png / .webp) for your keyboard background",
                true,
                () -> GboardPatchesSettingsContract.openDocumentUri(
                        host,
                        new String[] {"image/*"},
                        uriStr -> {
                            if (uriStr == null || ctx == null) return;
                            String name = ScribeBoardBackgroundMediaRuntime.importBackgroundImage(
                                    ctx, Uri.parse(uriStr));
                            GboardPatchesSettingsContract.showMessage(
                                    host,
                                    name != null ? ("Applied background image: " + name)
                                            : "Could not load that image. Try another .jpg or .png file.");
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        bgRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Set Animated GIF Background",
                ScribeBoardStudioSettings.BG_MEDIA_GIF.equals(cfg.bgMediaMode)
                        ? ("Active: " + activeBgLabel + " (auto-pauses when hidden/idle)")
                        : "Pick any .gif or animated .webp (hardware-optimized for low battery)",
                true,
                () -> GboardPatchesSettingsContract.openDocumentUri(
                        host,
                        new String[] {"image/gif", "image/webp"},
                        uriStr -> {
                            if (uriStr == null || ctx == null) return;
                            String name = ScribeBoardBackgroundMediaRuntime.importBackgroundGif(
                                    ctx, Uri.parse(uriStr));
                            GboardPatchesSettingsContract.showMessage(
                                    host,
                                    name != null ? ("Applied animated GIF: " + name)
                                            : "Invalid GIF file (or larger than 25 MB). Please pick a .gif file.");
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        bgRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Set 5-Second Video Background",
                ScribeBoardStudioSettings.BG_MEDIA_VIDEO.equals(cfg.bgMediaMode)
                        ? ("Active: " + activeBgLabel + " (muted 5s loop, pauses when closed)")
                        : "Pick any .mp4 / .webm clip (automatically loops first 5 seconds muted)",
                true,
                () -> GboardPatchesSettingsContract.openDocumentUri(
                        host,
                        new String[] {"video/*"},
                        uriStr -> {
                            if (uriStr == null || ctx == null) return;
                            String name = ScribeBoardBackgroundMediaRuntime.importBackgroundVideo(
                                    ctx, Uri.parse(uriStr));
                            GboardPatchesSettingsContract.showMessage(
                                    host,
                                    name != null ? ("Applied 5s video background: " + name)
                                            : "Could not import video (max 45 MB .mp4/.webm).");
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        bgRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Background Dim Overlay",
                "Darkens the background media so key labels stay sharp and readable",
                cfg.bgDimPercent + "%",
                hasBgMedia,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Background Dim Overlay",
                        new String[] {
                                "0% (Full Brightness)",
                                "25% (Light Dim)",
                                "45% (Balanced - Recommended)",
                                "65% (Dark Dim)"
                        },
                        new String[] {"0", "25", "45", "65"},
                        String.valueOf(cfg.bgDimPercent),
                        null,
                        null,
                        val -> {
                            try {
                                ScribeBoardStudioSettings.setBackgroundDimPercent(ctx, Integer.parseInt(val));
                            } catch (NumberFormatException ignored) {
                            }
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        bgRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Key Transparency Over Media",
                "Controls how much your image, GIF, or video shines through the keys",
                keyOpacityLabel(cfg.bgKeyOpacityPercent),
                hasBgMedia,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Key Transparency Over Media",
                        new String[] {
                                "45% (Very Transparent)",
                                "65% (Translucent - Recommended)",
                                "85% (Subtle Tint)",
                                "100% (Solid Keys)"
                        },
                        new String[] {"45", "65", "85", "100"},
                        String.valueOf(cfg.bgKeyOpacityPercent),
                        null,
                        null,
                        val -> {
                            try {
                                ScribeBoardStudioSettings.setBackgroundKeyOpacityPercent(ctx, Integer.parseInt(val));
                            } catch (NumberFormatException ignored) {
                            }
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        bgRows.add(new GboardPatchesSettingsContract.ToggleRow(
                "GIF & Video Smart Battery Saver",
                "Pauses animation after 8s idle (resumes on tap) and freezes when Battery Saver is ON",
                hasBgMedia,
                cfg.bgBatterySaver,
                checked -> {
                    ScribeBoardStudioSettings.setBackgroundBatterySaver(ctx, checked);
                    GboardPatchesSettingsContract.refresh(host);
                }));

        if (hasBgMedia) {
            bgRows.add(new GboardPatchesSettingsContract.CommandRow(
                    "Remove Background Media",
                    "Restores Gboard's native Theme background immediately",
                    true,
                    () -> {
                        ScribeBoardStudioSettings.clearBackgroundMedia(ctx);
                        ScribeBoardBackgroundMediaRuntime.invalidateMediaCache();
                        GboardPatchesSettingsContract.showMessage(host, "Background media removed.");
                        GboardPatchesSettingsContract.refresh(host);
                    }));
        }

        sections.add(new GboardPatchesSettingsContract.Section(
                "Keyboard Background (Image / GIF / 5s Video)", bgRows));

        // 3. Custom Keycap Font (Built-in Minecraft + User File Import)
        List<GboardPatchesSettingsContract.Row> fontRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();

        String currentFontLabel = fontModeLabel(cfg);
        fontRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Keyboard Font Style",
                "Applies optically-centered font to keycaps & popups (typing stays normal)",
                currentFontLabel,
                true,
                () -> showFontModeDialog(host, ctx, cfg)));

        fontRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "Custom Font Size (Slimness)",
                "Keeps Minecraft & custom fonts sleek and crisp instead of overly bold",
                fontScaleLabel(cfg.fontScalePercent),
                !ScribeBoardStudioSettings.FONT_MODE_DEFAULT.equals(cfg.fontMode),
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "Custom Font Size (Slimness)",
                        new String[] {
                                "Compact (75%)",
                                "Slim & Crisp (82% - Recommended)",
                                "Medium (90%)",
                                "Full Size (100%)"
                        },
                        new String[] {"75", "82", "90", "100"},
                        String.valueOf(cfg.fontScalePercent),
                        null,
                        null,
                        val -> {
                            try {
                                ScribeBoardStudioSettings.setFontScalePercent(ctx, Integer.parseInt(val));
                            } catch (NumberFormatException ignored) {
                            }
                            GboardPatchesSettingsContract.refresh(host);
                        })));

        String importedLabel = ctx != null ? ScribeBoardStudioSettings.getImportedFontLabel(ctx) : "";
        String importSummary = importedLabel.isEmpty()
                ? "Pick any .ttf or .otf font file from your phone storage"
                : "Imported file: " + importedLabel + " (tap to replace)";
        fontRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Import Custom Font (.ttf / .otf)",
                importSummary,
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

        if (!ScribeBoardStudioSettings.FONT_MODE_DEFAULT.equals(cfg.fontMode)) {
            fontRows.add(new GboardPatchesSettingsContract.CommandRow(
                    "Reset to Default Font",
                    "Restore standard Gboard typography",
                    true,
                    () -> {
                        ScribeBoardStudioSettings.setFontMode(ctx, ScribeBoardStudioSettings.FONT_MODE_DEFAULT);
                        GboardPatchesSettingsContract.showMessage(host, "Restored default Gboard font.");
                        GboardPatchesSettingsContract.refresh(host);
                    }));
        }

        sections.add(new GboardPatchesSettingsContract.Section("Custom Keycap Font", fontRows));

        // 3. 120Hz Motion & Tactile Haptics
        List<GboardPatchesSettingsContract.Row> motionRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        motionRows.add(new GboardPatchesSettingsContract.SelectorRow(
                "120Hz Keypress Animation",
                "Zero-allocation GPU-smooth tap effects on typing keys",
                animLabel(cfg.animStyle),
                cfg.enabled,
                () -> GboardPatchesSettingsContract.showChoiceDialog(
                        host,
                        "120Hz Keypress Animation",
                        new String[] {
                                "Off (Stock Gboard / Max Battery)",
                                "Chroma Glow (Neon Edge Pulse)",
                                "Elastic Bounce (120Hz Spring)",
                                "Prism Wash (Dynamic Color Sweep)"
                        },
                        new String[] {
                                ScribeBoardStudioSettings.ANIM_OFF,
                                ScribeBoardStudioSettings.ANIM_CHROMA_GLOW,
                                ScribeBoardStudioSettings.ANIM_ELASTIC_BOUNCE,
                                ScribeBoardStudioSettings.ANIM_PRISM_WASH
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
                "Tap any option to feel a live vibration preview before saving",
                hapticLabel(cfg.hapticStrength),
                true,
                () -> openHapticPreviewDialog(host)));

        sections.add(new GboardPatchesSettingsContract.Section("120Hz Motion & Haptics", motionRows));

        // 4. Updates & Reset
        List<GboardPatchesSettingsContract.Row> resetRows =
                new ArrayList<GboardPatchesSettingsContract.Row>();
        resetRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Check for ScribeBoard Updates",
                "Installed: v" + resolveCurrentVersion() + " • Checks GitHub Releases for in-app update",
                true,
                () -> checkAndShowUpdatePopup(host)));
        resetRows.add(new GboardPatchesSettingsContract.CommandRow(
                "Reset All Per-Key Color Overrides",
                "Clears all custom key & group colors back to the active preset",
                !cfg.overrides.isEmpty(),
                () -> {
                    ScribeBoardStudioSettings.clearAllOverrides(ctx);
                    GboardPatchesSettingsContract.showMessage(host, "All custom key colors reset.");
                    GboardPatchesSettingsContract.refresh(host);
                }));
        sections.add(new GboardPatchesSettingsContract.Section("Updates & Reset", resetRows));

        return new GboardPatchesSettingsContract.Screen(
                "ScribeBoard Studio",
                "ScribeBoard",
                "ScribeBoard Studio",
                "Per-key color pad with Fill/Border/Label toggles, built-in Minecraft & custom fonts, 120Hz animations, and haptics.",
                Collections.emptyList(),
                sections);
    }

    private void showFontModeDialog(GboardPatchesSettingsContract.FeatureHost host,
            Context ctx, ScribeBoardStudioSettings.ConfigSnapshot cfg) {
        boolean hasImported = ctx != null && ScribeBoardStudioSettings.hasImportedCustomFont(ctx);
        String importedName = ctx != null ? ScribeBoardStudioSettings.getImportedFontLabel(ctx) : "";
        String[] labels;
        String[] values;
        if (hasImported) {
            labels = new String[] {
                    "Default (Gboard)",
                    "Minecraft (Built-in)",
                    "Imported: " + (importedName.isEmpty() ? "Custom Font" : importedName)
            };
            values = new String[] {
                    ScribeBoardStudioSettings.FONT_MODE_DEFAULT,
                    ScribeBoardStudioSettings.FONT_MODE_MINECRAFT,
                    ScribeBoardStudioSettings.FONT_MODE_CUSTOM
            };
        } else {
            labels = new String[] {
                    "Default (Gboard)",
                    "Minecraft (Built-in)"
            };
            values = new String[] {
                    ScribeBoardStudioSettings.FONT_MODE_DEFAULT,
                    ScribeBoardStudioSettings.FONT_MODE_MINECRAFT
            };
        }
        GboardPatchesSettingsContract.showChoiceDialog(
                host,
                "Keyboard Font Style",
                labels,
                values,
                cfg.fontMode,
                null,
                null,
                selected -> {
                    boolean ok = ScribeBoardStudioSettings.setFontMode(ctx, selected);
                    if (!ok && ScribeBoardStudioSettings.FONT_MODE_MINECRAFT.equals(selected)) {
                        GboardPatchesSettingsContract.showMessage(host, "Failed to load built-in Minecraft font.");
                    }
                    GboardPatchesSettingsContract.refresh(host);
                });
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
            hint.setText("Tap any key below to customize Fill, Border & Label independently:");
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
                    boolean fillOn = style != null && style.fillEnabled;
                    boolean borderOn = style == null || style.borderEnabled;
                    boolean textOn = style != null && style.textEnabled;
                    int fill = fillOn ? style.fillColor : 0xFF1A1A1E;
                    int border = (style != null && borderOn) ? style.borderColor : 0xFF424242;
                    int text = textOn ? style.textColor : Color.WHITE;

                    TextView btn = new TextView(ctx);
                    btn.setText(prettyKeyLabel(token));
                    btn.setTextColor(text);
                    btn.setGravity(Gravity.CENTER);
                    btn.setIncludeFontPadding(false);
                    btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, token.length() > 2 ? 10f : 13f);
                    if (customFont != null) {
                        btn.setTypeface(customFont);
                    }

                    GradientDrawable gd = new GradientDrawable();
                    gd.setColor(fill);
                    gd.setCornerRadius(dp(ctx, Math.min(cfg.keyRadiusDp, 12)));
                    gd.setStroke(borderOn ? dp(ctx, Math.max(1, cfg.keyBorderDp)) : 0, border);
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
            Typeface customFont = ScribeBoardStudioSettings.getCustomFont(ctx);

            // State arrays indexed by tab: 0 = Fill, 1 = Border, 2 = Label
            final boolean[] enabledState = new boolean[] {
                    current == null || current.fillEnabled,
                    current == null || current.borderEnabled,
                    current == null || current.textEnabled
            };
            final int[] colorState = new int[] {
                    current != null ? current.fillColor : 0xFFC62828,
                    current != null ? current.borderColor : 0xFFFFFFFF,
                    current != null ? current.textColor : 0xFFFFFFFF
            };
            final int[] alphaState = new int[] {
                    Color.alpha(colorState[0]),
                    Color.alpha(colorState[1]),
                    Color.alpha(colorState[2])
            };
            final int[] activeTab = new int[] {0};
            final boolean[] updatingHexProgrammatically = new boolean[] {false};

            ScrollView scroll = new ScrollView(ctx);
            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            root.setFocusableInTouchMode(true);
            root.requestFocus();
            int pad = dp(ctx, 14);
            root.setPadding(pad, dp(ctx, 10), pad, pad);
            scroll.addView(root);

            // 1. Live Key Preview over subtle checkerboard so transparency is visible live!
            LinearLayout previewStage = new LinearLayout(ctx);
            previewStage.setGravity(Gravity.CENTER);
            previewStage.setBackground(new CheckerboardDrawable(dp(ctx, 8), dp(ctx, 12)));
            LinearLayout.LayoutParams stageLp = new LinearLayout.LayoutParams(
                    dp(ctx, 176), dp(ctx, 72));
            stageLp.gravity = Gravity.CENTER_HORIZONTAL;
            stageLp.bottomMargin = dp(ctx, 12);
            previewStage.setLayoutParams(stageLp);
            root.addView(previewStage);

            TextView preview = new TextView(ctx);
            preview.setText(prettyKeyLabel(token));
            preview.setGravity(Gravity.CENTER);
            preview.setIncludeFontPadding(false);
            preview.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f);
            if (customFont != null) {
                preview.setTypeface(customFont, Typeface.NORMAL);
                preview.getPaint().setFakeBoldText(false);
            }
            preview.setLayoutParams(new LinearLayout.LayoutParams(dp(ctx, 148), dp(ctx, 56)));
            previewStage.addView(preview);

            // 2. Three clean tab buttons: [ Fill ] [ Border ] [ Label ]
            final String[] tabNames = new String[] {"Fill", "Border", "Label"};
            final String[] toggleTitles = new String[] {
                    "Enable Custom Fill Color",
                    "Enable Key Border",
                    "Enable Custom Label Color"
            };
            final TextView[] tabViews = new TextView[3];
            LinearLayout tabRow = new LinearLayout(ctx);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams tabRowLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            tabRowLp.bottomMargin = dp(ctx, 10);
            tabRow.setLayoutParams(tabRowLp);

            for (int i = 0; i < 3; i++) {
                TextView tv = new TextView(ctx);
                tv.setGravity(Gravity.CENTER);
                tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
                tv.setTypeface(Typeface.DEFAULT_BOLD);
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(0, dp(ctx, 38), 1f);
                if (i > 0) tlp.leftMargin = dp(ctx, 6);
                tv.setLayoutParams(tlp);
                tabViews[i] = tv;
                tabRow.addView(tv);
            }
            root.addView(tabRow);

            // 3. Independent ON/OFF toggle for the active tab (Fill / Border / Label)
            LinearLayout toggleRow = new LinearLayout(ctx);
            toggleRow.setOrientation(LinearLayout.HORIZONTAL);
            toggleRow.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout.LayoutParams trLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            trLp.bottomMargin = dp(ctx, 10);
            toggleRow.setLayoutParams(trLp);

            TextView toggleLabel = new TextView(ctx);
            toggleLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            toggleLabel.setTypeface(Typeface.DEFAULT_BOLD);
            toggleLabel.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            toggleRow.addView(toggleLabel);

            Switch propertySwitch = new Switch(ctx);
            propertySwitch.setShowText(false);
            toggleRow.addView(propertySwitch);
            root.addView(toggleRow);

            // 4. Interactive Color Pad + Hue Bar + Transparency Bar Container
            LinearLayout pickerBody = new LinearLayout(ctx);
            pickerBody.setOrientation(LinearLayout.VERTICAL);
            root.addView(pickerBody);

            final float[] currentHsv = new float[] {0f, 1f, 1f};
            Color.colorToHSV(colorState[0] | 0xFF000000, currentHsv);

            final ColorPadView colorPad = new ColorPadView(ctx);
            LinearLayout.LayoutParams padLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 148));
            padLp.bottomMargin = dp(ctx, 10);
            colorPad.setLayoutParams(padLp);
            pickerBody.addView(colorPad);

            final HueBarView hueBar = new HueBarView(ctx);
            LinearLayout.LayoutParams hueLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 26));
            hueLp.bottomMargin = dp(ctx, 10);
            hueBar.setLayoutParams(hueLp);
            pickerBody.addView(hueBar);

            // Transparency / Opacity Label + Interactive Alpha Bar (independent per Fill/Border/Label!)
            LinearLayout alphaLabelRow = new LinearLayout(ctx);
            alphaLabelRow.setOrientation(LinearLayout.HORIZONTAL);
            LinearLayout.LayoutParams alLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            alLp.bottomMargin = dp(ctx, 4);
            alphaLabelRow.setLayoutParams(alLp);

            TextView alphaTitle = new TextView(ctx);
            alphaTitle.setText("Opacity (Transparency)");
            alphaTitle.setTextColor(0xFFCCCCCC);
            alphaTitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            alphaTitle.setTypeface(Typeface.DEFAULT_BOLD);
            alphaTitle.setLayoutParams(new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            alphaLabelRow.addView(alphaTitle);

            final TextView alphaValueLabel = new TextView(ctx);
            alphaValueLabel.setTextColor(0xFF60A5FA);
            alphaValueLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
            alphaValueLabel.setTypeface(Typeface.DEFAULT_BOLD);
            alphaLabelRow.addView(alphaValueLabel);
            pickerBody.addView(alphaLabelRow);

            final AlphaBarView alphaBar = new AlphaBarView(ctx);
            LinearLayout.LayoutParams alphaBarLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 26));
            alphaBarLp.bottomMargin = dp(ctx, 12);
            alphaBar.setLayoutParams(alphaBarLp);
            pickerBody.addView(alphaBar);

            // Quick 12 Swatches (2 rows of 6)
            final Runnable[] refreshUiHolder = new Runnable[1];
            for (int rowIdx = 0; rowIdx < 2; rowIdx++) {
                LinearLayout swatchRow = new LinearLayout(ctx);
                swatchRow.setOrientation(LinearLayout.HORIZONTAL);
                swatchRow.setGravity(Gravity.CENTER_HORIZONTAL);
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

                    LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(ctx, 32), dp(ctx, 32));
                    if (col > 0) slp.leftMargin = dp(ctx, 10);
                    swatch.setLayoutParams(slp);
                    swatch.setOnClickListener(v -> {
                        int t = activeTab[0];
                        if (alphaState[t] == 0) {
                            alphaState[t] = 255;
                        }
                        colorState[t] = ScribeBoardStudioSettings.withAlpha(swatchColor, alphaState[t]);
                        enabledState[t] = true;
                        Color.colorToHSV(swatchColor, currentHsv);
                        if (refreshUiHolder[0] != null) refreshUiHolder[0].run();
                    });
                    swatchRow.addView(swatch);
                }
                pickerBody.addView(swatchRow);
            }

            // Hex input box (#RRGGBB or #AARRGGBB) with live sync
            final EditText hexInput = new EditText(ctx);
            hexInput.setHint("#RRGGBB or #AARRGGBB");
            hexInput.setSingleLine(true);
            hexInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f);
            LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            hexLp.topMargin = dp(ctx, 4);
            hexInput.setLayoutParams(hexLp);
            pickerBody.addView(hexInput);

            Runnable updatePreviewOnly = () -> {
                GradientDrawable pGd = new GradientDrawable();
                pGd.setColor(enabledState[0] ? colorState[0] : Color.TRANSPARENT);
                pGd.setCornerRadius(dp(ctx, cfg.keyRadiusDp));
                pGd.setStroke(enabledState[1] ? dp(ctx, Math.max(1, cfg.keyBorderDp)) : 0, colorState[1]);
                preview.setBackground(pGd);
                preview.setTextColor(enabledState[2] ? colorState[2] : 0xFFE5E5EA);
            };

            Runnable refreshUi = () -> {
                int t = activeTab[0];
                updatePreviewOnly.run();

                for (int i = 0; i < 3; i++) {
                    boolean selected = (i == t);
                    int pct = Math.round((alphaState[i] / 255f) * 100f);
                    String suffix = !enabledState[i] ? " (Off)" : (pct < 100 ? (" " + pct + "%") : " •");
                    tabViews[i].setText(tabNames[i] + suffix);
                    GradientDrawable tGd = new GradientDrawable();
                    tGd.setCornerRadius(dp(ctx, 18));
                    tGd.setColor(selected ? 0xFF334155 : 0xFF1E2026);
                    tGd.setStroke(dp(ctx, selected ? 2 : 1), selected ? 0xFF60A5FA : 0xFF3A3D45);
                    tabViews[i].setBackground(tGd);
                    tabViews[i].setTextColor(selected ? Color.WHITE : 0xFFAAAAAA);
                }

                toggleLabel.setText(toggleTitles[t]);
                propertySwitch.setOnCheckedChangeListener(null);
                propertySwitch.setChecked(enabledState[t]);
                propertySwitch.setOnCheckedChangeListener((btn, isChecked) -> {
                    enabledState[activeTab[0]] = isChecked;
                    if (refreshUiHolder[0] != null) refreshUiHolder[0].run();
                });

                pickerBody.setVisibility(enabledState[t] ? View.VISIBLE : View.GONE);

                colorPad.setHsv(currentHsv[0], currentHsv[1], currentHsv[2]);
                hueBar.setHue(currentHsv[0]);

                int opaqueRgb = colorState[t] | 0xFF000000;
                alphaBar.setColorAndAlpha(opaqueRgb, alphaState[t]);
                int opacityPct = Math.round((alphaState[t] / 255f) * 100f);
                alphaValueLabel.setText(opacityPct + "%");

                String formatted = ScribeBoardStudioSettings.formatHex(colorState[t]);
                if (!formatted.equalsIgnoreCase(hexInput.getText().toString().trim())) {
                    updatingHexProgrammatically[0] = true;
                    hexInput.setText(formatted);
                    hexInput.setSelection(formatted.length());
                    updatingHexProgrammatically[0] = false;
                }
            };
            refreshUiHolder[0] = refreshUi;

            for (int i = 0; i < 3; i++) {
                final int tabIndex = i;
                tabViews[i].setOnClickListener(v -> {
                    activeTab[0] = tabIndex;
                    Color.colorToHSV(colorState[tabIndex] | 0xFF000000, currentHsv);
                    refreshUi.run();
                });
            }

            colorPad.setOnSatValChangedListener((sat, val) -> {
                currentHsv[1] = sat;
                currentHsv[2] = val;
                int t = activeTab[0];
                int rgb = Color.HSVToColor(currentHsv);
                colorState[t] = ScribeBoardStudioSettings.withAlpha(rgb, alphaState[t]);
                enabledState[t] = true;
                refreshUi.run();
            });

            hueBar.setOnHueChangedListener(hue -> {
                currentHsv[0] = hue;
                int t = activeTab[0];
                int rgb = Color.HSVToColor(currentHsv);
                colorState[t] = ScribeBoardStudioSettings.withAlpha(rgb, alphaState[t]);
                enabledState[t] = true;
                refreshUi.run();
            });

            alphaBar.setOnAlphaChangedListener(alpha -> {
                int t = activeTab[0];
                alphaState[t] = alpha;
                colorState[t] = ScribeBoardStudioSettings.withAlpha(colorState[t], alpha);
                enabledState[t] = true;
                refreshUi.run();
            });

            hexInput.addTextChangedListener(new TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
                @Override
                public void onTextChanged(CharSequence s, int start, int before, int count) {}
                @Override
                public void afterTextChanged(Editable s) {
                    if (updatingHexProgrammatically[0] || s == null) return;
                    String raw = s.toString().trim();
                    if (raw.startsWith("#")) raw = raw.substring(1);
                    if (raw.length() == 6 || raw.length() == 8) {
                        try {
                            int parsed = Color.parseColor("#" + raw);
                            int t = activeTab[0];
                            if (raw.length() == 8) {
                                alphaState[t] = Color.alpha(parsed);
                                colorState[t] = parsed;
                            } else {
                                colorState[t] = ScribeBoardStudioSettings.withAlpha(parsed, alphaState[t]);
                            }
                            enabledState[t] = true;
                            Color.colorToHSV(colorState[t] | 0xFF000000, currentHsv);
                            colorPad.setHsv(currentHsv[0], currentHsv[1], currentHsv[2]);
                            hueBar.setHue(currentHsv[0]);
                            alphaBar.setColorAndAlpha(colorState[t] | 0xFF000000, alphaState[t]);
                            alphaValueLabel.setText(Math.round((alphaState[t] / 255f) * 100f) + "%");
                            updatePreviewOnly.run();
                        } catch (Throwable ignored) {
                        }
                    }
                }
            });

            refreshUi.run();

            AlertDialog dialog = new AlertDialog.Builder(ctx)
                    .setTitle("Customize " + title)
                    .setView(scroll)
                    .setPositiveButton("Save", (d, w) -> {
                        ScribeBoardStudioSettings.setKeyOverride(
                                ctx, token,
                                enabledState[0], colorState[0],
                                enabledState[1], colorState[1],
                                enabledState[2], colorState[2]);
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

    /** Interactive 2D Saturation (X) x Brightness/Value (Y) color pad with smooth touch dragging. */
    private static final class ColorPadView extends View {
        interface OnSatValChangedListener {
            void onChanged(float sat, float val);
        }

        private final Paint padPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectorOuter = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint selectorInner = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radiusPx;

        private float hue = 0f;
        private float sat = 1f;
        private float val = 1f;
        private OnSatValChangedListener listener;

        ColorPadView(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            radiusPx = 10f * d;
            setLayerType(LAYER_TYPE_SOFTWARE, null); // Required for ComposeShader with two LinearGradients
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(1.2f * d);
            borderPaint.setColor(0x66FFFFFF);

            selectorOuter.setStyle(Paint.Style.STROKE);
            selectorOuter.setStrokeWidth(2.4f * d);
            selectorOuter.setColor(Color.WHITE);

            selectorInner.setStyle(Paint.Style.STROKE);
            selectorInner.setStrokeWidth(1.2f * d);
            selectorInner.setColor(Color.BLACK);
        }

        void setOnSatValChangedListener(OnSatValChangedListener l) {
            this.listener = l;
        }

        void setHsv(float hue, float sat, float val) {
            boolean hueChanged = Math.abs(this.hue - hue) > 0.1f;
            this.hue = Math.max(0f, Math.min(360f, hue));
            this.sat = Math.max(0f, Math.min(1f, sat));
            this.val = Math.max(0f, Math.min(1f, val));
            if (hueChanged && rect.width() > 0 && rect.height() > 0) {
                rebuildShader();
            }
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            rect.set(2f, 2f, w - 2f, h - 2f);
            if (rect.width() > 0 && rect.height() > 0) {
                rebuildShader();
            }
        }

        private void rebuildShader() {
            int pureHueColor = Color.HSVToColor(new float[] {hue, 1f, 1f});
            Shader satShader = new LinearGradient(
                    rect.left, rect.top, rect.right, rect.top,
                    Color.WHITE, pureHueColor, Shader.TileMode.CLAMP);
            Shader valShader = new LinearGradient(
                    rect.left, rect.top, rect.left, rect.bottom,
                    Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP);
            padPaint.setShader(new ComposeShader(satShader, valShader, PorterDuff.Mode.MULTIPLY));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (rect.isEmpty()) return;
            canvas.drawRoundRect(rect, radiusPx, radiusPx, padPaint);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, borderPaint);

            float cx = rect.left + sat * rect.width();
            float cy = rect.top + (1f - val) * rect.height();
            float r = getResources().getDisplayMetrics().density * 8f;
            canvas.drawCircle(cx, cy, r, selectorOuter);
            canvas.drawCircle(cx, cy, r - getResources().getDisplayMetrics().density * 1.5f, selectorInner);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                ViewParent parent = getParent();
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(true);
                }
                if (rect.width() > 0 && rect.height() > 0) {
                    sat = Math.max(0f, Math.min(1f, (event.getX() - rect.left) / rect.width()));
                    val = 1f - Math.max(0f, Math.min(1f, (event.getY() - rect.top) / rect.height()));
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(sat, val);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }

    /** Full-spectrum rainbow Hue slider bar. */
    private static final class HueBarView extends View {
        interface OnHueChangedListener {
            void onChanged(float hue);
        }

        private static final int[] HUE_COLORS = new int[] {
                0xFFFF0000, 0xFFFFFF00, 0xFF00FF00, 0xFF00FFFF,
                0xFF0000FF, 0xFFFF00FF, 0xFFFF0000
        };

        private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final float radiusPx;

        private float hue = 0f;
        private OnHueChangedListener listener;

        HueBarView(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            radiusPx = 12f * d;
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbPaint.setColor(Color.WHITE);
            thumbStroke.setStyle(Paint.Style.STROKE);
            thumbStroke.setStrokeWidth(1.5f * d);
            thumbStroke.setColor(0xAA000000);
        }

        void setOnHueChangedListener(OnHueChangedListener l) {
            this.listener = l;
        }

        void setHue(float hue) {
            this.hue = Math.max(0f, Math.min(360f, hue));
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float padX = getResources().getDisplayMetrics().density * 8f;
            float padY = getResources().getDisplayMetrics().density * 4f;
            rect.set(padX, padY, w - padX, h - padY);
            if (rect.width() > 0) {
                barPaint.setShader(new LinearGradient(
                        rect.left, 0f, rect.right, 0f,
                        HUE_COLORS, null, Shader.TileMode.CLAMP));
            }
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (rect.isEmpty()) return;
            canvas.drawRoundRect(rect, radiusPx, radiusPx, barPaint);
            float cx = rect.left + (hue / 360f) * rect.width();
            float cy = rect.centerY();
            float r = rect.height() * 0.58f;
            canvas.drawCircle(cx, cy, r, thumbPaint);
            canvas.drawCircle(cx, cy, r, thumbStroke);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                ViewParent parent = getParent();
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(true);
                }
                if (rect.width() > 0) {
                    float frac = Math.max(0f, Math.min(1f, (event.getX() - rect.left) / rect.width()));
                    hue = frac * 360f;
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(hue);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }

    /** Transparency / Opacity slider bar with live checkerboard preview behind the color gradient. */
    private static final class AlphaBarView extends View {
        interface OnAlphaChangedListener {
            void onChanged(int alpha);
        }

        private final Paint checkerLight = new Paint();
        private final Paint checkerDark = new Paint();
        private final Paint gradPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint thumbStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF rect = new RectF();
        private final android.graphics.Path clipPath = new android.graphics.Path();
        private final float radiusPx;
        private final float tilePx;

        private int rgbColor = 0xFFFFFFFF;
        private int alphaValue = 255;
        private OnAlphaChangedListener listener;

        AlphaBarView(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            radiusPx = 12f * d;
            tilePx = Math.max(4f, 6f * d);
            checkerLight.setColor(0xFF4B5563);
            checkerDark.setColor(0xFF1F2937);
            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(1.0f * d);
            borderPaint.setColor(0x66FFFFFF);
            thumbPaint.setStyle(Paint.Style.FILL);
            thumbPaint.setColor(Color.WHITE);
            thumbStroke.setStyle(Paint.Style.STROKE);
            thumbStroke.setStrokeWidth(1.5f * d);
            thumbStroke.setColor(0xAA000000);
        }

        void setOnAlphaChangedListener(OnAlphaChangedListener l) {
            this.listener = l;
        }

        void setColorAndAlpha(int opaqueRgb, int alpha) {
            int cleanRgb = opaqueRgb | 0xFF000000;
            int clampedA = Math.max(0, Math.min(255, alpha));
            boolean rgbChanged = (this.rgbColor != cleanRgb);
            this.rgbColor = cleanRgb;
            this.alphaValue = clampedA;
            if (rgbChanged && rect.width() > 0) {
                rebuildShader();
            }
            invalidate();
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            float padX = getResources().getDisplayMetrics().density * 8f;
            float padY = getResources().getDisplayMetrics().density * 4f;
            rect.set(padX, padY, w - padX, h - padY);
            clipPath.reset();
            clipPath.addRoundRect(rect, radiusPx, radiusPx, android.graphics.Path.Direction.CW);
            if (rect.width() > 0) {
                rebuildShader();
            }
        }

        private void rebuildShader() {
            int clearColor = rgbColor & 0x00FFFFFF;
            gradPaint.setShader(new LinearGradient(
                    rect.left, 0f, rect.right, 0f,
                    clearColor, rgbColor, Shader.TileMode.CLAMP));
        }

        @Override
        protected void onDraw(Canvas canvas) {
            if (rect.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(clipPath);
            for (float y = rect.top; y < rect.bottom; y += tilePx) {
                int row = (int) ((y - rect.top) / tilePx);
                for (float x = rect.left; x < rect.right; x += tilePx) {
                    int col = (int) ((x - rect.left) / tilePx);
                    Paint p = ((row + col) % 2 == 0) ? checkerLight : checkerDark;
                    canvas.drawRect(x, y, Math.min(rect.right, x + tilePx),
                            Math.min(rect.bottom, y + tilePx), p);
                }
            }
            canvas.drawRect(rect, gradPaint);
            canvas.restoreToCount(save);
            canvas.drawRoundRect(rect, radiusPx, radiusPx, borderPaint);

            float cx = rect.left + (alphaValue / 255f) * rect.width();
            float cy = rect.centerY();
            float r = rect.height() * 0.58f;
            canvas.drawCircle(cx, cy, r, thumbPaint);
            canvas.drawCircle(cx, cy, r, thumbStroke);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
                ViewParent parent = getParent();
                if (parent != null) {
                    parent.requestDisallowInterceptTouchEvent(true);
                }
                if (rect.width() > 0) {
                    float frac = Math.max(0f, Math.min(1f, (event.getX() - rect.left) / rect.width()));
                    alphaValue = Math.round(frac * 255f);
                    invalidate();
                    if (listener != null) {
                        listener.onChanged(alphaValue);
                    }
                }
                return true;
            }
            return super.onTouchEvent(event);
        }
    }

    /** Subtle rounded checkerboard backdrop so key preview transparency is immediately visible. */
    private static final class CheckerboardDrawable extends android.graphics.drawable.Drawable {
        private final Paint light = new Paint();
        private final Paint dark = new Paint();
        private final android.graphics.Path clipPath = new android.graphics.Path();
        private final RectF boundsF = new RectF();
        private final int tilePx;
        private final float radiusPx;

        CheckerboardDrawable(int tilePx, int radiusPx) {
            this.tilePx = Math.max(6, tilePx);
            this.radiusPx = radiusPx;
            light.setColor(0xFF2D313A);
            dark.setColor(0xFF1A1D24);
        }

        @Override
        protected void onBoundsChange(android.graphics.Rect bounds) {
            super.onBoundsChange(bounds);
            boundsF.set(bounds);
            clipPath.reset();
            clipPath.addRoundRect(boundsF, radiusPx, radiusPx, android.graphics.Path.Direction.CW);
        }

        @Override
        public void draw(Canvas canvas) {
            android.graphics.Rect b = getBounds();
            if (b.isEmpty()) return;
            int save = canvas.save();
            canvas.clipPath(clipPath);
            for (int y = b.top; y < b.bottom; y += tilePx) {
                int r = (y - b.top) / tilePx;
                for (int x = b.left; x < b.right; x += tilePx) {
                    int c = (x - b.left) / tilePx;
                    canvas.drawRect(x, y, Math.min(b.right, x + tilePx),
                            Math.min(b.bottom, y + tilePx), ((r + c) % 2 == 0) ? light : dark);
                }
            }
            canvas.restoreToCount(save);
        }

        @Override
        public void setAlpha(int alpha) {}

        @Override
        public void setColorFilter(android.graphics.ColorFilter colorFilter) {}

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return android.graphics.PixelFormat.OPAQUE;
        }
    }

    private void openHapticPreviewDialog(GboardPatchesSettingsContract.FeatureHost host) {
        GboardPatchesSettingsContract.showManagedDialog(host, onDismiss -> {
            Context ctx = host != null ? host.getContext() : null;
            if (ctx == null) {
                return false;
            }
            ScribeBoardStudioSettings.ConfigSnapshot cfg = ScribeBoardStudioSettings.getConfig(ctx);
            final String[] values = new String[] {
                    ScribeBoardStudioSettings.HAPTIC_DEFAULT,
                    ScribeBoardStudioSettings.HAPTIC_LIGHT,
                    ScribeBoardStudioSettings.HAPTIC_CRISP,
                    ScribeBoardStudioSettings.HAPTIC_MECHANICAL,
                    ScribeBoardStudioSettings.HAPTIC_STRONG
            };
            final String[] titles = new String[] {
                    "Gboard Default (Native)",
                    "Light Tap",
                    "Crisp Click",
                    "Mechanical Thock",
                    "Strong Tactile"
            };
            final String[] descs = new String[] {
                    "Uses standard Google Keyboard vibration",
                    "Gentle 8ms micro-tap",
                    "Sharp system click feel",
                    "Firm 16ms mechanical key bump",
                    "Heavy tactile punch"
            };
            final String[] selected = new String[] {cfg.hapticStrength};

            LinearLayout root = new LinearLayout(ctx);
            root.setOrientation(LinearLayout.VERTICAL);
            int pad = dp(ctx, 14);
            root.setPadding(pad, dp(ctx, 8), pad, dp(ctx, 8));

            TextView hint = new TextView(ctx);
            hint.setText("Tap any option to feel a live typing preview:");
            hint.setTextColor(0xFFAAAAAA);
            hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
            hint.setPadding(dp(ctx, 4), 0, dp(ctx, 4), dp(ctx, 10));
            root.addView(hint);

            final LinearLayout[] cards = new LinearLayout[values.length];
            final TextView[] badges = new TextView[values.length];

            Runnable updateSelectionVisuals = () -> {
                for (int i = 0; i < values.length; i++) {
                    boolean active = values[i].equals(selected[0]);
                    GradientDrawable bg = new GradientDrawable();
                    bg.setCornerRadius(dp(ctx, 14));
                    bg.setColor(active ? 0xFF1E293B : 0xFF181A1F);
                    bg.setStroke(dp(ctx, active ? 2 : 1), active ? 0xFF60A5FA : 0xFF33363F);
                    cards[i].setBackground(bg);
                    badges[i].setText(active ? "●" : "○");
                    badges[i].setTextColor(active ? 0xFF60A5FA : 0xFF777777);
                }
            };

            for (int i = 0; i < values.length; i++) {
                final int idx = i;
                LinearLayout card = new LinearLayout(ctx);
                card.setOrientation(LinearLayout.HORIZONTAL);
                card.setGravity(Gravity.CENTER_VERTICAL);
                int cp = dp(ctx, 12);
                card.setPadding(cp, dp(ctx, 10), cp, dp(ctx, 10));
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                clp.bottomMargin = dp(ctx, 8);
                card.setLayoutParams(clp);

                TextView radio = new TextView(ctx);
                radio.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f);
                radio.setPadding(0, 0, dp(ctx, 12), 0);
                badges[i] = radio;
                card.addView(radio);

                LinearLayout col = new LinearLayout(ctx);
                col.setOrientation(LinearLayout.VERTICAL);
                TextView t = new TextView(ctx);
                t.setText(titles[i]);
                t.setTextColor(Color.WHITE);
                t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f);
                t.setTypeface(Typeface.DEFAULT_BOLD);
                col.addView(t);

                TextView s = new TextView(ctx);
                s.setText(descs[i]);
                s.setTextColor(0xFF9CA3AF);
                s.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f);
                col.addView(s);
                card.addView(col);

                card.setOnClickListener(v -> {
                    selected[0] = values[idx];
                    updateSelectionVisuals.run();
                    ScribeBoardStudioRuntime.previewHapticStrength(v, values[idx]);
                });

                cards[i] = card;
                root.addView(card);
            }

            updateSelectionVisuals.run();

            AlertDialog dialog = new AlertDialog.Builder(ctx)
                    .setTitle("Keypress Haptic Feel")
                    .setView(root)
                    .setPositiveButton("Save", (d, w) -> {
                        ScribeBoardStudioSettings.setHapticStrength(ctx, selected[0]);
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

    private void checkAndShowUpdatePopup(GboardPatchesSettingsContract.FeatureHost host) {
        Context ctx = host != null ? host.getContext() : null;
        if (ctx == null) return;
        PixelBoardUpdateManager mgr = PixelBoardUpdateManager.getInstance();
        if (mgr.getCurrentStatus() == PixelBoardUpdateManager.Status.DOWNLOADING) {
            if (ctx instanceof GboardPatchesSettingsActivity settingsAct) {
                settingsAct.openUpdatesScreenForLiveProgress();
            } else {
                int pct = mgr.getDownloadProgressPercent();
                GboardPatchesSettingsContract.showMessage(
                        host, pct >= 0 ? ("Downloading update... " + pct + "%") : "Update download in progress...");
            }
            return;
        }
        GboardPatchesSettingsContract.showMessage(host, "Checking GitHub for ScribeBoard updates...");
        String installed = resolveCurrentVersion();
        mgr.checkForUpdates(ctx, installed, (status, releaseInfo, error) -> {
            if (status == PixelBoardUpdateManager.Status.UPDATE_AVAILABLE && releaseInfo != null) {
                if (ctx instanceof Activity activity && !activity.isFinishing()) {
                    Runnable onStart = (activity instanceof GboardPatchesSettingsActivity settingsAct)
                            ? settingsAct::openUpdatesScreenForLiveProgress
                            : null;
                    mgr.showLastWaveUpdateDialog(activity, releaseInfo, installed, onStart, null);
                } else {
                    GboardPatchesSettingsContract.showMessage(host, "Update v" + releaseInfo.getVersion() + " is available!");
                }
            } else if (status == PixelBoardUpdateManager.Status.UP_TO_DATE) {
                GboardPatchesSettingsContract.showMessage(host, "You are already on the latest ScribeBoard (v" + installed + ").");
            } else if (status == PixelBoardUpdateManager.Status.ERROR) {
                GboardPatchesSettingsContract.showMessage(host, "Could not check updates: " + (error != null ? error : "Network error"));
            }
        });
    }

    private static String resolveCurrentVersion() {
        try {
            if (BuildConfig.PATCH_VERSION != null && !BuildConfig.PATCH_VERSION.trim().isEmpty()) {
                return BuildConfig.PATCH_VERSION.trim();
            }
        } catch (Throwable ignored) {
        }
        return "1.4.8";
    }

    private static String bgMediaStatusLabel(ScribeBoardStudioSettings.ConfigSnapshot cfg) {
        if (cfg == null || ScribeBoardStudioSettings.BG_MEDIA_NONE.equals(cfg.bgMediaMode)) {
            return "None (Gboard Theme)";
        }
        return cfg.bgMediaName.isEmpty() ? cfg.bgMediaMode : cfg.bgMediaName;
    }

    private static String keyOpacityLabel(int pct) {
        if (pct <= 50) return "Very Transparent (" + pct + "%)";
        if (pct <= 75) return "Translucent (" + pct + "%)";
        if (pct < 100) return "Subtle Tint (" + pct + "%)";
        return "Solid Keys (100%)";
    }

    private static String fontScaleLabel(int pct) {
        if (pct <= 77) return "Compact (" + pct + "%)";
        if (pct <= 86) return "Slim & Crisp (" + pct + "%)";
        if (pct <= 94) return "Medium (" + pct + "%)";
        return "Full Size (" + pct + "%)";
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

    private static String fontModeLabel(ScribeBoardStudioSettings.ConfigSnapshot cfg) {
        if (ScribeBoardStudioSettings.FONT_MODE_MINECRAFT.equals(cfg.fontMode)) {
            return ScribeBoardBuiltinFonts.MINECRAFT_DISPLAY_NAME;
        }
        if (ScribeBoardStudioSettings.FONT_MODE_CUSTOM.equals(cfg.fontMode)) {
            return cfg.customFontName.isEmpty() ? "Custom Font" : cfg.customFontName;
        }
        return "Default (Gboard)";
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
        if (ScribeBoardStudioSettings.ANIM_CHROMA_GLOW.equals(anim)) return "Chroma Glow";
        return "Off (Max Battery)";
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
