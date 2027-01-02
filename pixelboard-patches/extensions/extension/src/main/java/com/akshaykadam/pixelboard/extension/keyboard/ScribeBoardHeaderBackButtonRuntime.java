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
import android.content.res.Resources;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.content.res.ColorStateList;
import android.graphics.drawable.RippleDrawable;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.view.ViewTreeObserver;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.RelativeLayout;
import android.widget.TextView;

import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Adds a sleek Samsung-style rounded-box Back ({@code [<]}) button to Gboard's top bar ONLY when a
 * copied-item or screenshot suggestion pill is hiding the normal toolbar icons, so the
 * user can jump back to the toolbar / Clipboard without pasting the suggestion.
 */
public final class ScribeBoardHeaderBackButtonRuntime {
    private static final String TAG = "ScribeBoardHeaderBack";
    private static final String HEADER_TAG = ".keyboard-header-area";
    private static final String BACK_BUTTON_TAG = "scribeboard_header_clip_back_btn";

    private static final Map<View, Boolean> headerListenerAttached =
            Collections.synchronizedMap(new WeakHashMap<View, Boolean>());
    private static final Map<View, Long> lastSyncTimestampMs =
            Collections.synchronizedMap(new WeakHashMap<View, Long>());
    private static final Map<View, Long> dismissedSuggestionChips =
            Collections.synchronizedMap(new WeakHashMap<View, Long>());

    private ScribeBoardHeaderBackButtonRuntime() {
    }

    /**
     * Inspects Gboard's header strip and shows/hides the contextual Back button.
     * Safe to call on every keyboard layout pass.
     */
    public static void syncHeaderBackButton(View root) {
        if (root == null || !root.isAttachedToWindow()) {
            return;
        }
        try {
            View header = findHeaderArea(root);
            if (header == null || !header.isShown() || header.getWidth() <= 0) {
                return;
            }
            attachHeaderObserverOnce(header);
            updateBackButtonForHeader(header);
        } catch (Throwable t) {
            Log.w(TAG, "syncHeaderBackButton failed", t);
        }
    }

    private static void attachHeaderObserverOnce(View header) {
        if (headerListenerAttached.containsKey(header)) {
            return;
        }
        headerListenerAttached.put(header, Boolean.TRUE);
        final WeakReference<View> headerRef = new WeakReference<View>(header);
        final ViewTreeObserver.OnGlobalLayoutListener listener = new ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                View h = headerRef.get();
                if (h == null || !h.isAttachedToWindow()) {
                    return;
                }
                long now = SystemClock.uptimeMillis();
                Long last = lastSyncTimestampMs.get(h);
                if (last != null && (now - last.longValue()) < 90L) {
                    return;
                }
                lastSyncTimestampMs.put(h, Long.valueOf(now));
                try {
                    updateBackButtonForHeader(h);
                } catch (Throwable ignored) {
                }
            }
        };
        header.getViewTreeObserver().addOnGlobalLayoutListener(listener);
        header.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                try {
                    v.getViewTreeObserver().removeOnGlobalLayoutListener(listener);
                } catch (Throwable ignored) {
                }
                headerListenerAttached.remove(v);
                lastSyncTimestampMs.remove(v);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private static void updateBackButtonForHeader(View header) {
        ViewGroup overlayParent = findSafeOverlayParent(header);
        if (overlayParent == null) {
            return;
        }

        View existingBtn = overlayParent.findViewWithTag(BACK_BUTTON_TAG);
        int headerW = header.getWidth();
        int headerH = header.getHeight();
        if (headerW <= 0 || headerH <= 0 || !header.isShown()) {
            if (existingBtn != null) {
                existingBtn.setVisibility(View.GONE);
            }
            return;
        }

        // 1. If the normal toolbar (2+ center access-point buttons like Clipboard/Translate) is
        //    already visible, never show our contextual Back button.
        if (isNormalToolbarVisible(header, headerW)) {
            if (existingBtn != null && existingBtn.getVisibility() != View.GONE) {
                existingBtn.setVisibility(View.GONE);
            }
            return;
        }

        // 2. Look for a visible copied-item or screenshot suggestion chip in the center strip.
        View suggestionChip = findVisibleClipboardSuggestionChip(header, headerW);
        if (suggestionChip == null) {
            if (existingBtn != null && existingBtn.getVisibility() != View.GONE) {
                existingBtn.setVisibility(View.GONE);
            }
            return;
        }

        // 3. Respect a very recent dismissal of the exact same chip instance (within 1.5s)
        Long dismissedAt = dismissedSuggestionChips.get(suggestionChip);
        if (dismissedAt != null && (SystemClock.uptimeMillis() - dismissedAt.longValue()) < 1500L) {
            if (existingBtn != null) {
                existingBtn.setVisibility(View.GONE);
            }
            return;
        }

        // 4. Create or show our Samsung-style rounded-box '[<]' Back button beside the left 4-dots icon!
        Context ctx = header.getContext();
        float density = ctx.getResources().getDisplayMetrics().density;
        int btnSize = Math.round(40f * density);

        // Compute safe leftMargin right after the far-left icon (4-dots menu) without colliding with the chip
        int leftEdgePx = findLeftMostButtonRightEdge(header, headerW, density);
        int chipLeftPx = relativeLeft(suggestionChip, overlayParent);
        int desiredLeft = Math.max(Math.round(48f * density), leftEdgePx + Math.round(4f * density));
        if (chipLeftPx > btnSize + Math.round(12f * density)) {
            desiredLeft = Math.min(desiredLeft, chipLeftPx - btnSize - Math.round(6f * density));
        }

        BackArrowButtonView backBtn;
        if (existingBtn instanceof BackArrowButtonView) {
            backBtn = (BackArrowButtonView) existingBtn;
        } else {
            backBtn = new BackArrowButtonView(ctx);
            backBtn.setTag(BACK_BUTTON_TAG);
            backBtn.setContentDescription("Back to toolbar");
            ViewGroup.LayoutParams lp = buildOverlayParams(overlayParent, btnSize, desiredLeft);
            overlayParent.addView(backBtn, lp);
        }

        updateOverlayLeftMargin(backBtn, desiredLeft);
        final WeakReference<View> headerRef = new WeakReference<View>(header);
        final WeakReference<View> chipRef = new WeakReference<View>(suggestionChip);
        backBtn.setOnClickListener(v -> {
            v.setVisibility(View.GONE);
            View h = headerRef.get();
            View c = chipRef.get();
            if (h != null) {
                dismissSuggestionAndRestoreToolbar(h, c);
            }
        });

        if (backBtn.getVisibility() != View.VISIBLE) {
            backBtn.setVisibility(View.VISIBLE);
        }
        backBtn.bringToFront();
    }

    private static void dismissSuggestionAndRestoreToolbar(View header, View suggestionChip) {
        if (suggestionChip != null) {
            dismissedSuggestionChips.put(suggestionChip, Long.valueOf(SystemClock.uptimeMillis()));
        }

        // Step A: If Gboard has an explicit close/dismiss/expand-toolbar button (NOT the chip itself!), click it
        View nativeBackOrDismiss = findNativeDismissOrExpandButton(header, suggestionChip);
        if (nativeBackOrDismiss != null) {
            try {
                nativeBackOrDismiss.performClick();
                return;
            } catch (Throwable ignored) {
            }
        }

        // Step B: Hide the proactive/clipboard suggestion holder (never clicking the chip, so nothing pastes!)
        View suggestionHolder = findSuggestionHolderAncestor(header, suggestionChip);
        if (suggestionHolder != null) {
            suggestionHolder.setVisibility(View.GONE);
        } else if (suggestionChip != null) {
            suggestionChip.setVisibility(View.GONE);
        }

        // Step C: Restore visibility on Gboard's hidden toolbar / access-points bar
        int restoredButtons = restoreHiddenToolbarContainers(header);
        if (restoredButtons >= 2) {
            header.requestLayout();
            header.invalidate();
            return;
        }

        // Step D: Fallback if Gboard detached toolbar children during proactive suggestion —
        // open the 4-dots features menu (never pastes the chip) so Clipboard is 1 tap away!
        View featuresMenuBtn = findFeaturesMenuButton(header);
        if (featuresMenuBtn != null) {
            try {
                featuresMenuBtn.performClick();
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isNormalToolbarVisible(View header, int headerW) {
        int[] count = new int[] {0};
        countVisibleToolbarIcons(header, header, headerW, count);
        return count[0] >= 2;
    }

    private static void countVisibleToolbarIcons(View current, View headerRoot, int headerW, int[] count) {
        if (current == null || !current.isShown() || BACK_BUTTON_TAG.equals(current.getTag())) {
            return;
        }
        String desc = lowerContentDesc(current);
        String entry = lowerResEntry(current);
        int left = relativeLeft(current, headerRoot);
        int w = current.getWidth();
        boolean inCenterBand = (w > 0 && left > headerW * 0.12f && (left + w) < headerW * 0.88f);

        if (inCenterBand && current.isClickable()) {
            boolean isToolbarIcon = desc.contains("clipboard")
                    || desc.contains("translate")
                    || desc.contains("theme")
                    || desc.contains("settings")
                    || desc.contains("text editing")
                    || desc.contains("one-handed")
                    || desc.contains("floating")
                    || desc.contains("proofread")
                    || desc.contains("writing")
                    || desc.contains("undo")
                    || entry.contains("access_point");
            // Exclude a clipboard suggestion chip (which has visible non-empty text inside it)
            if (isToolbarIcon && !hasNonEmptyVisibleText(current)) {
                count[0]++;
                return;
            }
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                countVisibleToolbarIcons(g.getChildAt(i), headerRoot, headerW, count);
            }
        }
    }

    /**
     * Finds a visible copied-item or screenshot suggestion chip in Gboard's header center band.
     * Deliberately ignores normal word-prediction candidates (which have no icon/thumbnail or
     * proactive/clipboard/screenshot marker).
     */
    private static View findVisibleClipboardSuggestionChip(View header, int headerW) {
        return findClipboardChipRecursive(header, header, headerW, false);
    }

    private static View findClipboardChipRecursive(View current, View headerRoot,
            int headerW, boolean insideProactiveAncestor) {
        if (current == null || !current.isShown() || BACK_BUTTON_TAG.equals(current.getTag())) {
            return null;
        }
        String entry = lowerResEntry(current);
        String cls = current.getClass().getName().toLowerCase(Locale.ROOT);
        String desc = lowerContentDesc(current);

        boolean proactiveNow = insideProactiveAncestor
                || entry.contains("proactive")
                || entry.contains("clipboard_suggestion")
                || entry.contains("inline_suggestion")
                || entry.contains("suggestion_chip")
                || cls.contains("proactive");

        int left = relativeLeft(current, headerRoot);
        int w = current.getWidth();
        int h = current.getHeight();
        boolean inCenterStrip = (w > 0 && h > 0 && left > headerW * 0.10f && (left + w) < headerW * 0.90f);

        if (inCenterStrip) {
            // Direct hit: visible "Screenshot" / clipboard paste chip text
            if (current instanceof TextView) {
                CharSequence t = ((TextView) current).getText();
                String txt = t != null ? t.toString().trim().toLowerCase(Locale.ROOT) : "";
                if (isClipboardSuggestionLabel(txt, desc, proactiveNow)) {
                    return climbToChipContainer(current, headerRoot, headerW);
                }
            }
            // Container hit: pill holding BOTH a visible icon/thumbnail ImageView AND a visible TextView
            if (current instanceof ViewGroup && w < headerW * 0.72f) {
                boolean hasImg = hasVisibleChildImageView(current);
                boolean hasTxt = hasNonEmptyVisibleText(current);
                if (hasImg && hasTxt && (proactiveNow || current.isClickable()
                        || desc.contains("screenshot") || desc.contains("paste")
                        || desc.contains("clipboard"))) {
                    return current;
                }
            }
        }

        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findClipboardChipRecursive(g.getChildAt(i), headerRoot, headerW, proactiveNow);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    static boolean isClipboardSuggestionLabel(String textLower, String descLower, boolean insideProactive) {
        if (textLower == null) textLower = "";
        if (descLower == null) descLower = "";
        if (textLower.contains("screenshot") || descLower.contains("screenshot")) {
            return true;
        }
        if (descLower.contains("paste") || descLower.contains("copied") || descLower.contains("clipboard")) {
            return !textLower.isEmpty() || insideProactive;
        }
        return insideProactive && !textLower.isEmpty();
    }

    private static View climbToChipContainer(View leaf, View headerRoot, int headerW) {
        View best = leaf;
        View cur = leaf;
        int guard = 0;
        while (cur != null && cur != headerRoot && guard < 6) {
            if (cur.isClickable() && cur.getWidth() > 0 && cur.getWidth() < headerW * 0.75f) {
                best = cur;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
            guard++;
        }
        return best;
    }

    private static View findSuggestionHolderAncestor(View header, View chip) {
        if (chip == null) return null;
        View best = chip;
        View cur = chip;
        int guard = 0;
        while (cur != null && cur != header && guard < 8) {
            String entry = lowerResEntry(cur);
            String cls = cur.getClass().getName().toLowerCase(Locale.ROOT);
            if (entry.contains("proactive") || entry.contains("suggestion")
                    || entry.contains("clipboard") || cls.contains("proactive")) {
                best = cur;
            }
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
            guard++;
        }
        return best;
    }

    private static View findNativeDismissOrExpandButton(View current, View chip) {
        if (current == null || !current.isShown() || current == chip
                || BACK_BUTTON_TAG.equals(current.getTag())) {
            return null;
        }
        if (current.isClickable() && !isAncestorOf(current, chip)) {
            String entry = lowerResEntry(current);
            String desc = lowerContentDesc(current);
            if (entry.contains("dismiss") || entry.contains("close_suggestion")
                    || entry.contains("expand_access_points")
                    || desc.contains("show toolbar") || desc.contains("dismiss suggestion")) {
                return current;
            }
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findNativeDismissOrExpandButton(g.getChildAt(i), chip);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static int restoreHiddenToolbarContainers(View header) {
        int[] visibleIcons = new int[] {0};
        restoreHiddenToolbarWalk(header, header, header.getWidth());
        countVisibleToolbarIcons(header, header, header.getWidth(), visibleIcons);
        return visibleIcons[0];
    }

    private static void restoreHiddenToolbarWalk(View current, View headerRoot, int headerW) {
        if (current == null || BACK_BUTTON_TAG.equals(current.getTag())) {
            return;
        }
        String entry = lowerResEntry(current);
        String cls = current.getClass().getName().toLowerCase(Locale.ROOT);
        boolean isToolbarHolder = entry.contains("access_points_bar")
                || entry.contains("access_point")
                || entry.contains("toolbar")
                || cls.contains("accesspointsbar");
        if (isToolbarHolder && current != headerRoot) {
            if (current.getVisibility() != View.VISIBLE) {
                current.setVisibility(View.VISIBLE);
            }
            if (current.getAlpha() < 0.95f) {
                current.setAlpha(1.0f);
            }
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                restoreHiddenToolbarWalk(g.getChildAt(i), headerRoot, headerW);
            }
        }
    }

    private static View findFeaturesMenuButton(View current) {
        if (current == null || !current.isShown() || BACK_BUTTON_TAG.equals(current.getTag())) {
            return null;
        }
        if (current.isClickable()) {
            String desc = lowerContentDesc(current);
            String entry = lowerResEntry(current);
            if (desc.contains("features menu") || desc.contains("open features")
                    || entry.contains("open_access_points") || entry.contains("access_points_entry")) {
                return current;
            }
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findFeaturesMenuButton(g.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static int findLeftMostButtonRightEdge(View header, int headerW, float density) {
        int[] rightEdge = new int[] {Math.round(46f * density)};
        findLeftButtonWalk(header, header, headerW, rightEdge);
        return rightEdge[0];
    }

    private static void findLeftButtonWalk(View current, View headerRoot, int headerW, int[] bestRight) {
        if (current == null || !current.isShown() || BACK_BUTTON_TAG.equals(current.getTag())) {
            return;
        }
        int left = relativeLeft(current, headerRoot);
        int w = current.getWidth();
        if (current.isClickable() && w > 0 && left < headerW * 0.12f && (left + w) < headerW * 0.22f) {
            if (left + w > bestRight[0]) {
                bestRight[0] = left + w;
            }
        }
        if (current instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) current;
            for (int i = 0; i < g.getChildCount(); i++) {
                findLeftButtonWalk(g.getChildAt(i), headerRoot, headerW, bestRight);
            }
        }
    }

    private static View findHeaderArea(View view) {
        if (view == null) return null;
        if (HEADER_TAG.equals(view.getTag())) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findHeaderArea(g.getChildAt(i));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static ViewGroup findSafeOverlayParent(View header) {
        if (header instanceof FrameLayout || header instanceof RelativeLayout) {
            return (ViewGroup) header;
        }
        ViewParent p = header.getParent();
        if (p instanceof FrameLayout || p instanceof RelativeLayout) {
            return (ViewGroup) p;
        }
        return null;
    }

    private static ViewGroup.LayoutParams buildOverlayParams(ViewGroup parent, int sizePx, int leftMargin) {
        if (parent instanceof RelativeLayout) {
            RelativeLayout.LayoutParams rlp = new RelativeLayout.LayoutParams(sizePx, sizePx);
            rlp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
            rlp.addRule(RelativeLayout.CENTER_VERTICAL);
            rlp.leftMargin = leftMargin;
            return rlp;
        }
        FrameLayout.LayoutParams flp = new FrameLayout.LayoutParams(
                sizePx, sizePx, Gravity.START | Gravity.CENTER_VERTICAL);
        flp.leftMargin = leftMargin;
        return flp;
    }

    private static void updateOverlayLeftMargin(View btn, int leftMargin) {
        ViewGroup.LayoutParams lp = btn.getLayoutParams();
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            ViewGroup.MarginLayoutParams mlp = (ViewGroup.MarginLayoutParams) lp;
            if (mlp.leftMargin != leftMargin) {
                mlp.leftMargin = leftMargin;
                btn.setLayoutParams(mlp);
            }
        }
    }

    private static boolean hasVisibleChildImageView(View view) {
        if (view == null || !view.isShown()) return false;
        if (view instanceof ImageView) {
            ImageView iv = (ImageView) view;
            return iv.getDrawable() != null && iv.getWidth() > 0 && iv.getHeight() > 0;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasVisibleChildImageView(g.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean hasNonEmptyVisibleText(View view) {
        if (view == null || !view.isShown()) return false;
        if (view instanceof TextView) {
            CharSequence t = ((TextView) view).getText();
            return t != null && !t.toString().trim().isEmpty();
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                if (hasNonEmptyVisibleText(g.getChildAt(i))) {
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean isAncestorOf(View possibleAncestor, View node) {
        View cur = node;
        int guard = 0;
        while (cur != null && guard < 12) {
            if (cur == possibleAncestor) return true;
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
            guard++;
        }
        return false;
    }

    private static int relativeLeft(View child, View ancestor) {
        int left = 0;
        View cur = child;
        int guard = 0;
        while (cur != null && cur != ancestor && guard < 12) {
            left += cur.getLeft();
            ViewParent p = cur.getParent();
            cur = (p instanceof View) ? (View) p : null;
            guard++;
        }
        return left;
    }

    private static String lowerContentDesc(View v) {
        CharSequence cd = v.getContentDescription();
        return cd != null ? cd.toString().toLowerCase(Locale.ROOT) : "";
    }

    private static String lowerResEntry(View v) {
        int id = v.getId();
        if (id == View.NO_ID || (id >>> 24) == 0x01) {
            return "";
        }
        try {
            String name = v.getResources().getResourceEntryName(id);
            return name != null ? name.toLowerCase(Locale.ROOT) : "";
        } catch (Resources.NotFoundException ignored) {
            return "";
        }
    }

    /**
     * Exact Samsung Keyboard / One UI style Back button: crisp white rounded-rectangle outline
     * (~22dp x 18dp, aspect ~1.22:1) with a centered left-pointing chevron ({@code <}) inside
     * a comfortable 40dp borderless-ripple touch target.
     */
    private static final class BackArrowButtonView extends View {
        private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF boxRect = new RectF();
        private final Path chevronPath = new Path();
        private final float boxW;
        private final float boxH;
        private final float cornerRadius;

        BackArrowButtonView(Context context) {
            super(context);
            float d = context.getResources().getDisplayMetrics().density;
            boxW = 22f * d;
            boxH = 18f * d;
            cornerRadius = 4.6f * d;

            if (Build.VERSION.SDK_INT >= 21) {
                setBackground(new RippleDrawable(
                        ColorStateList.valueOf(0x38FFFFFF), null, null));
            } else {
                setBackgroundColor(Color.TRANSPARENT);
            }

            strokePaint.setStyle(Paint.Style.STROKE);
            strokePaint.setStrokeWidth(2.1f * d);
            strokePaint.setStrokeCap(Paint.Cap.ROUND);
            strokePaint.setStrokeJoin(Paint.Join.ROUND);
            strokePaint.setColor(0xFFF1F3F4);

            setClickable(true);
            setFocusable(true);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float w = getWidth();
            float h = getHeight();
            if (w <= 0 || h <= 0) return;

            float cx = w * 0.5f;
            float cy = h * 0.5f;
            float halfW = Math.min(boxW * 0.5f, w * 0.44f);
            float halfH = Math.min(boxH * 0.5f, h * 0.42f);

            // 1. Rounded-rectangle outline box
            boxRect.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH);
            canvas.drawRoundRect(boxRect, cornerRadius, cornerRadius, strokePaint);

            // 2. Centered left-pointing chevron (<) matching Samsung's exact inner proportions
            float chevW = halfW * 0.46f;
            float chevHalfH = halfH * 0.52f;
            float tipX = cx - chevW * 0.55f;
            float tailX = cx + chevW * 0.45f;

            chevronPath.reset();
            chevronPath.moveTo(tailX, cy - chevHalfH);
            chevronPath.lineTo(tipX, cy);
            chevronPath.lineTo(tailX, cy + chevHalfH);
            canvas.drawPath(chevronPath, strokePaint);
        }
    }
}
