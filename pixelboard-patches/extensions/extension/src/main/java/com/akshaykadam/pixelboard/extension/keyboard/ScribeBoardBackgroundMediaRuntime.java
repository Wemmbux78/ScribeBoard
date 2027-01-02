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
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.ImageDecoder;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.SurfaceTexture;
import android.graphics.drawable.AnimatedImageDrawable;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.OpenableColumns;
import android.util.Log;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewParent;
import android.widget.FrameLayout;
import android.widget.RelativeLayout;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.util.Collections;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * Battery-optimized keyboard background media engine for ScribeBoard:
 * <ul>
 *   <li>Static Image (.jpg / .png / .webp) downscaled cleanly on import.</li>
 *   <li>Animated GIF (.gif / animated .webp) via hardware-friendly {@link AnimatedImageDrawable}.</li>
 *   <li>5-Second Looping Video (.mp4 / .webm) on a touch-transparent {@link TextureView}.</li>
 *   <li>Strict lifecycle pause on hide/detach + 8-second Smart Idle Pause + Android Battery Saver freeze.</li>
 *   <li>Lossless restoration of Gboard's native Theme drawables whenever Studio media & OLED black are OFF.</li>
 * </ul>
 */
public final class ScribeBoardBackgroundMediaRuntime {
    private static final String TAG = "ScribeBoardBgMedia";

    private static final int MAX_IMAGE_DIM = 1080;
    private static final int MAX_GIF_WIDTH = 720;
    private static final long MAX_GIF_BYTES = 25L * 1024L * 1024L;
    private static final long MAX_VIDEO_BYTES = 45L * 1024L * 1024L;
    public static final int VIDEO_LOOP_LIMIT_MS = 5000;
    private static final long IDLE_PAUSE_DELAY_MS = 8000L;

    private static final String BASE_TAG = ".keyboard-base-area";
    private static final String BG_TAG = ".keyboard-background";
    private static final String BODY_TAG = ".keyboard-body-area";
    private static final String HEADER_TAG = ".keyboard-header-area";
    private static final String VIDEO_VIEW_TAG = "scribeboard_bg_video_view";

    private static final Map<View, Drawable> originalBackdrops =
            Collections.synchronizedMap(new WeakHashMap<View, Drawable>());
    private static final Map<View, ScribeMediaBackgroundDrawable> attachedMediaDrawables =
            Collections.synchronizedMap(new WeakHashMap<View, ScribeMediaBackgroundDrawable>());
    private static final Map<View, Integer> appliedBackdropVersions =
            Collections.synchronizedMap(new WeakHashMap<View, Integer>());

    private static volatile WeakReference<ScribeVideoTextureView> activeVideoViewRef =
            new WeakReference<ScribeVideoTextureView>(null);
    private static volatile WeakReference<ScribeMediaBackgroundDrawable> activeGifDrawableRef =
            new WeakReference<ScribeMediaBackgroundDrawable>(null);
    private static volatile WeakReference<View> activeGifHostRef =
            new WeakReference<View>(null);

    private static volatile int cachedAssetVersion = -1;
    private static volatile String cachedAssetMode = "";
    private static volatile Bitmap cachedStaticBitmap;
    private static volatile Drawable cachedGifDrawable;

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static volatile boolean isIdlePaused = false;
    private static volatile boolean currentBatterySaverEnabled = true;

    private static final Runnable IDLE_PAUSE_TASK = new Runnable() {
        @Override
        public void run() {
            if (!currentBatterySaverEnabled) {
                return;
            }
            isIdlePaused = true;
            pauseActiveAnimations();
        }
    };

    private ScribeBoardBackgroundMediaRuntime() {
    }

    public static void invalidateMediaCache() {
        cachedAssetVersion = -1;
        cachedAssetMode = "";
        cachedStaticBitmap = null;
        if (Build.VERSION.SDK_INT >= 28 && cachedGifDrawable instanceof AnimatedImageDrawable) {
            try {
                ((AnimatedImageDrawable) cachedGifDrawable).stop();
            } catch (Throwable ignored) {
            }
        }
        cachedGifDrawable = null;
        appliedBackdropVersions.clear();
    }

    /** Called on every keypress to resume animations after an idle pause and reset the 8s timer. */
    public static void onUserActivity() {
        if (isIdlePaused) {
            isIdlePaused = false;
            resumeActiveAnimationsIfVisible();
        }
        scheduleIdlePauseIfNeeded();
    }

    private static void scheduleIdlePauseIfNeeded() {
        MAIN_HANDLER.removeCallbacks(IDLE_PAUSE_TASK);
        if (currentBatterySaverEnabled) {
            MAIN_HANDLER.postDelayed(IDLE_PAUSE_TASK, IDLE_PAUSE_DELAY_MS);
        }
    }

    private static void pauseActiveAnimations() {
        ScribeVideoTextureView videoView = activeVideoViewRef.get();
        if (videoView != null) {
            videoView.pauseForIdleOrHide();
        }
        ScribeMediaBackgroundDrawable gifDr = activeGifDrawableRef.get();
        if (gifDr != null) {
            gifDr.setAnimationRunning(false);
        }
    }

    private static void resumeActiveAnimationsIfVisible() {
        ScribeVideoTextureView videoView = activeVideoViewRef.get();
        if (videoView != null && videoView.isAttachedToWindow() && videoView.isShown()) {
            videoView.resumeIfAllowed();
        }
        ScribeMediaBackgroundDrawable gifDr = activeGifDrawableRef.get();
        View gifHost = activeGifHostRef.get();
        if (gifDr != null && gifHost != null && gifHost.isAttachedToWindow() && gifHost.isShown()) {
            if (!isSystemPowerSaveMode(gifHost.getContext())) {
                gifDr.setAnimationRunning(true);
            }
        }
    }

    private static boolean isSystemPowerSaveMode(Context context) {
        if (context == null || Build.VERSION.SDK_INT < 21) {
            return false;
        }
        try {
            Object svc = context.getApplicationContext().getSystemService(Context.POWER_SERVICE);
            if (svc instanceof PowerManager) {
                return ((PowerManager) svc).isPowerSaveMode();
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /**
     * Applies either Background Media (Image/GIF/5s Video), Pure OLED Black, or
     * cleanly restores Gboard's native Theme background drawables.
     */
    public static void applyBackground(View root, ScribeBoardStudioSettings.ConfigSnapshot config) {
        if (root == null || config == null) {
            return;
        }
        currentBatterySaverEnabled = config.bgBatterySaver;
        boolean hasMedia = config.enabled
                && !ScribeBoardStudioSettings.BG_MEDIA_NONE.equals(config.bgMediaMode);
        boolean hasOled = config.enabled && !hasMedia && config.oledBackground;

        if (!hasMedia && !hasOled) {
            // Restore Gboard's native theme cleanly so built-in Gboard themes always work!
            removeVideoOverlay(root);
            restoreAllBackdrops(root);
            activeGifDrawableRef = new WeakReference<ScribeMediaBackgroundDrawable>(null);
            activeGifHostRef = new WeakReference<View>(null);
            MAIN_HANDLER.removeCallbacks(IDLE_PAUSE_TASK);
            return;
        }

        if (hasOled) {
            removeVideoOverlay(root);
            activeGifDrawableRef = new WeakReference<ScribeMediaBackgroundDrawable>(null);
            activeGifHostRef = new WeakReference<View>(null);
            MAIN_HANDLER.removeCallbacks(IDLE_PAUSE_TASK);
            applyTaggedBackdropColor(root, BG_TAG, Color.BLACK);
            applyTaggedBackdropColor(root, BASE_TAG, Color.BLACK);
            applyTaggedBackdropColor(root, BODY_TAG, Color.BLACK);
            applyTaggedBackdropColor(root, HEADER_TAG, Color.BLACK);
            return;
        }

        // Background Media is active (Image / GIF / 5-Second Video)
        View baseView = findViewByTag(root, BASE_TAG);
        View bgView = findViewByTag(root, BG_TAG);
        View hostView = (baseView != null) ? baseView : bgView;
        if (hostView == null) {
            return;
        }

        // Make inner Gboard surfaces transparent so our background media shines across the whole keyboard
        if (bgView != null && bgView != hostView) {
            applyTaggedBackdropColor(bgView, BG_TAG, Color.TRANSPARENT);
        }
        applyTaggedBackdropColor(root, BODY_TAG, Color.TRANSPARENT);
        applyTaggedBackdropColor(root, HEADER_TAG, Color.TRANSPARENT);

        int dimAlpha = Math.round((config.bgDimPercent / 100f) * 255f);

        if (ScribeBoardStudioSettings.BG_MEDIA_VIDEO.equals(config.bgMediaMode)) {
            applyVideoBackground(hostView, config, dimAlpha);
        } else {
            removeVideoOverlay(root);
            applyDrawableMediaBackground(hostView, config, dimAlpha);
        }
    }

    private static void applyDrawableMediaBackground(View hostView,
            ScribeBoardStudioSettings.ConfigSnapshot config, int dimAlpha) {
        Context ctx = hostView.getContext();
        Integer prevVer = appliedBackdropVersions.get(hostView);
        ScribeMediaBackgroundDrawable existing = attachedMediaDrawables.get(hostView);
        if (prevVer != null && prevVer.intValue() == config.version
                && existing != null && hostView.getBackground() == existing) {
            existing.setDimAlpha(dimAlpha);
            if (ScribeBoardStudioSettings.BG_MEDIA_GIF.equals(config.bgMediaMode)) {
                boolean allowAnim = !isIdlePaused && (!config.bgBatterySaver || !isSystemPowerSaveMode(ctx));
                existing.setAnimationRunning(allowAnim);
                activeGifDrawableRef = new WeakReference<ScribeMediaBackgroundDrawable>(existing);
                activeGifHostRef = new WeakReference<View>(hostView);
                scheduleIdlePauseIfNeeded();
            }
            return;
        }

        ensureMediaLoaded(ctx, config);
        ScribeMediaBackgroundDrawable mediaDrawable = null;
        if (ScribeBoardStudioSettings.BG_MEDIA_GIF.equals(config.bgMediaMode) && cachedGifDrawable != null) {
            mediaDrawable = new ScribeMediaBackgroundDrawable(cachedGifDrawable, null, dimAlpha);
            boolean allowAnim = !isIdlePaused && (!config.bgBatterySaver || !isSystemPowerSaveMode(ctx));
            mediaDrawable.setAnimationRunning(allowAnim);
            activeGifDrawableRef = new WeakReference<ScribeMediaBackgroundDrawable>(mediaDrawable);
            activeGifHostRef = new WeakReference<View>(hostView);
            attachGifLifecycleGuard(hostView, mediaDrawable);
            scheduleIdlePauseIfNeeded();
        } else if (cachedStaticBitmap != null && !cachedStaticBitmap.isRecycled()) {
            mediaDrawable = new ScribeMediaBackgroundDrawable(null, cachedStaticBitmap, dimAlpha);
            activeGifDrawableRef = new WeakReference<ScribeMediaBackgroundDrawable>(null);
            activeGifHostRef = new WeakReference<View>(null);
        }

        if (mediaDrawable == null) {
            return;
        }
        saveOriginalBackdropIfNeeded(hostView);
        hostView.setBackground(mediaDrawable);
        attachedMediaDrawables.put(hostView, mediaDrawable);
        appliedBackdropVersions.put(hostView, Integer.valueOf(config.version));
    }

    private static void applyVideoBackground(View hostView,
            ScribeBoardStudioSettings.ConfigSnapshot config, int dimAlpha) {
        Context ctx = hostView.getContext();
        File videoFile = ScribeBoardStudioSettings.getBackgroundVideoFile(ctx);
        if (videoFile == null || !videoFile.isFile() || videoFile.length() < 64) {
            return;
        }

        // First set the extracted static thumbnail behind the video for zero black flash + Battery Saver fallback
        ensureMediaLoaded(ctx, config);
        saveOriginalBackdropIfNeeded(hostView);
        if (cachedStaticBitmap != null && !cachedStaticBitmap.isRecycled()) {
            ScribeMediaBackgroundDrawable thumbDr =
                    new ScribeMediaBackgroundDrawable(null, cachedStaticBitmap, dimAlpha);
            hostView.setBackground(thumbDr);
            attachedMediaDrawables.put(hostView, thumbDr);
        } else {
            hostView.setBackground(new ScribeBackdropColorDrawable(Color.BLACK));
        }

        // Locate a safe overlay ViewGroup (FrameLayout or RelativeLayout — NEVER a LinearLayout!)
        ViewGroup overlayParent = findSafeOverlayParent(hostView);
        if (overlayParent == null) {
            appliedBackdropVersions.put(hostView, Integer.valueOf(config.version));
            return;
        }

        ScribeVideoTextureView videoView = overlayParent.findViewWithTag(VIDEO_VIEW_TAG);
        if (videoView == null) {
            videoView = new ScribeVideoTextureView(ctx);
            videoView.setTag(VIDEO_VIEW_TAG);
            ViewGroup.LayoutParams lp;
            if (overlayParent instanceof RelativeLayout) {
                RelativeLayout.LayoutParams rlp = new RelativeLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_TOP);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_BOTTOM);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_LEFT);
                rlp.addRule(RelativeLayout.ALIGN_PARENT_RIGHT);
                lp = rlp;
            } else {
                lp = new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
            }
            overlayParent.addView(videoView, 0, lp);
        }

        // Free GPU dimming: dim video by setting TextureView alpha over black/dimmed backdrop!
        float videoAlpha = Math.max(0.20f, 1.0f - (config.bgDimPercent / 100f));
        videoView.configure(videoFile.getAbsolutePath(), config.version, videoAlpha, config.bgBatterySaver);
        activeVideoViewRef = new WeakReference<ScribeVideoTextureView>(videoView);
        appliedBackdropVersions.put(hostView, Integer.valueOf(config.version));
        scheduleIdlePauseIfNeeded();
    }

    private static ViewGroup findSafeOverlayParent(View view) {
        if (view instanceof FrameLayout || view instanceof RelativeLayout) {
            return (ViewGroup) view;
        }
        ViewParent p = view != null ? view.getParent() : null;
        if (p instanceof FrameLayout || p instanceof RelativeLayout) {
            return (ViewGroup) p;
        }
        return null;
    }

    private static void removeVideoOverlay(View root) {
        if (root == null) return;
        View found = root.findViewWithTag(VIDEO_VIEW_TAG);
        if (found instanceof ScribeVideoTextureView) {
            ((ScribeVideoTextureView) found).releasePlayer();
            ViewParent p = found.getParent();
            if (p instanceof ViewGroup) {
                ((ViewGroup) p).removeView(found);
            }
        }
        ScribeVideoTextureView prev = activeVideoViewRef.get();
        if (prev != null && prev != found) {
            prev.releasePlayer();
        }
        activeVideoViewRef = new WeakReference<ScribeVideoTextureView>(null);
    }

    private static void attachGifLifecycleGuard(View host, ScribeMediaBackgroundDrawable drawable) {
        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override
            public void onViewAttachedToWindow(View v) {
                if (!isIdlePaused && (!currentBatterySaverEnabled || !isSystemPowerSaveMode(v.getContext()))) {
                    drawable.setAnimationRunning(true);
                }
            }

            @Override
            public void onViewDetachedFromWindow(View v) {
                drawable.setAnimationRunning(false);
                v.removeOnAttachStateChangeListener(this);
            }
        });
    }

    private static void ensureMediaLoaded(Context ctx, ScribeBoardStudioSettings.ConfigSnapshot config) {
        if (cachedAssetVersion == config.version && config.bgMediaMode.equals(cachedAssetMode)) {
            return;
        }
        cachedAssetVersion = config.version;
        cachedAssetMode = config.bgMediaMode;
        cachedStaticBitmap = null;
        if (Build.VERSION.SDK_INT >= 28 && cachedGifDrawable instanceof AnimatedImageDrawable) {
            try {
                ((AnimatedImageDrawable) cachedGifDrawable).stop();
            } catch (Throwable ignored) {
            }
        }
        cachedGifDrawable = null;

        try {
            if (ScribeBoardStudioSettings.BG_MEDIA_IMAGE.equals(config.bgMediaMode)) {
                File img = ScribeBoardStudioSettings.getBackgroundImageFile(ctx);
                if (img != null && img.isFile()) {
                    cachedStaticBitmap = decodeDownscaledBitmap(img, MAX_IMAGE_DIM);
                }
            } else if (ScribeBoardStudioSettings.BG_MEDIA_GIF.equals(config.bgMediaMode)) {
                File gif = ScribeBoardStudioSettings.getBackgroundGifFile(ctx);
                if (gif != null && gif.isFile()) {
                    if (Build.VERSION.SDK_INT >= 28) {
                        ImageDecoder.Source src = ImageDecoder.createSource(gif);
                        cachedGifDrawable = ImageDecoder.decodeDrawable(src, (decoder, info, s) -> {
                            int w = info.getSize().getWidth();
                            int h = info.getSize().getHeight();
                            if (w > MAX_GIF_WIDTH && w > 0 && h > 0) {
                                int targetH = Math.max(1, Math.round(h * (MAX_GIF_WIDTH / (float) w)));
                                decoder.setTargetSize(MAX_GIF_WIDTH, targetH);
                            }
                            decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                        });
                    }
                    if (cachedGifDrawable == null) {
                        cachedStaticBitmap = decodeDownscaledBitmap(gif, MAX_GIF_WIDTH);
                    }
                }
            } else if (ScribeBoardStudioSettings.BG_MEDIA_VIDEO.equals(config.bgMediaMode)) {
                File thumb = ScribeBoardStudioSettings.getBackgroundVideoThumbFile(ctx);
                if (thumb != null && thumb.isFile()) {
                    cachedStaticBitmap = decodeDownscaledBitmap(thumb, MAX_GIF_WIDTH);
                }
            }
        } catch (Throwable t) {
            Log.w(TAG, "Failed to load background media for mode=" + config.bgMediaMode, t);
        }
    }

    private static Bitmap decodeDownscaledBitmap(File file, int maxDim) {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bounds);
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            return null;
        }
        int sample = 1;
        while ((bounds.outWidth / sample) > maxDim * 2 || (bounds.outHeight / sample) > maxDim * 2) {
            sample *= 2;
        }
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inSampleSize = sample;
        opts.inPreferredConfig = Bitmap.Config.RGB_565; // Half RAM of ARGB_8888 for opaque backgrounds!
        return BitmapFactory.decodeFile(file.getAbsolutePath(), opts);
    }

    private static void saveOriginalBackdropIfNeeded(View view) {
        if (view == null || originalBackdrops.containsKey(view)) {
            return;
        }
        Drawable current = view.getBackground();
        if (!(current instanceof ScribeBackdropColorDrawable)
                && !(current instanceof ScribeMediaBackgroundDrawable)) {
            originalBackdrops.put(view, current);
        }
    }

    private static void applyTaggedBackdropColor(View view, String tag, int color) {
        if (view == null) return;
        if (tag.equals(view.getTag())) {
            saveOriginalBackdropIfNeeded(view);
            Drawable bg = view.getBackground();
            if (!(bg instanceof ScribeBackdropColorDrawable)
                    || ((ScribeBackdropColorDrawable) bg).getColor() != color) {
                view.setBackground(new ScribeBackdropColorDrawable(color));
            }
            return;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                applyTaggedBackdropColor(g.getChildAt(i), tag, color);
            }
        }
    }

    private static void restoreAllBackdrops(View view) {
        if (view == null) return;
        if (originalBackdrops.containsKey(view)) {
            Drawable orig = originalBackdrops.remove(view);
            Drawable current = view.getBackground();
            if (current instanceof ScribeBackdropColorDrawable
                    || current instanceof ScribeMediaBackgroundDrawable) {
                if (current instanceof ScribeMediaBackgroundDrawable) {
                    ((ScribeMediaBackgroundDrawable) current).setAnimationRunning(false);
                }
                view.setBackground(orig);
            }
            attachedMediaDrawables.remove(view);
            appliedBackdropVersions.remove(view);
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                restoreAllBackdrops(g.getChildAt(i));
            }
        }
    }

    private static View findViewByTag(View view, String tag) {
        if (view == null) return null;
        if (tag.equals(view.getTag())) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) view;
            for (int i = 0; i < g.getChildCount(); i++) {
                View found = findViewByTag(g.getChildAt(i), tag);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    // =========================================================================
    // STREAMING IMPORTERS (Zero OOM on large gallery images, GIFs & videos!)
    // =========================================================================

    public static String importBackgroundImage(Context context, Uri uri) {
        if (context == null || uri == null) return null;
        File target = ScribeBoardStudioSettings.getBackgroundImageFile(context);
        if (target == null) return null;
        try {
            // Pass 1: measure dimensions
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream is1 = context.getContentResolver().openInputStream(uri)) {
                if (is1 == null) return null;
                BitmapFactory.decodeStream(is1, null, bounds);
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
                return null;
            }
            int sample = 1;
            while ((bounds.outWidth / sample) > MAX_IMAGE_DIM * 2
                    || (bounds.outHeight / sample) > MAX_IMAGE_DIM * 2) {
                sample *= 2;
            }
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            Bitmap decoded;
            try (InputStream is2 = context.getContentResolver().openInputStream(uri)) {
                if (is2 == null) return null;
                decoded = BitmapFactory.decodeStream(is2, null, opts);
            }
            if (decoded == null) return null;

            Bitmap finalBmp = decoded;
            int w = decoded.getWidth();
            int h = decoded.getHeight();
            if (w > MAX_IMAGE_DIM || h > MAX_IMAGE_DIM) {
                float scale = Math.min((float) MAX_IMAGE_DIM / w, (float) MAX_IMAGE_DIM / h);
                finalBmp = Bitmap.createScaledBitmap(
                        decoded, Math.max(1, Math.round(w * scale)), Math.max(1, Math.round(h * scale)), true);
                if (finalBmp != decoded) {
                    decoded.recycle();
                }
            }
            try (FileOutputStream fos = new FileOutputStream(target)) {
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                fos.flush();
            } finally {
                finalBmp.recycle();
            }
            String displayName = resolveDisplayName(context, uri, "Custom Image");
            ScribeBoardStudioSettings.setBackgroundMedia(
                    context, ScribeBoardStudioSettings.BG_MEDIA_IMAGE, displayName);
            invalidateMediaCache();
            return displayName;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to import background image", t);
            return null;
        }
    }

    public static String importBackgroundGif(Context context, Uri uri) {
        if (context == null || uri == null) return null;
        File target = ScribeBoardStudioSettings.getBackgroundGifFile(context);
        if (target == null) return null;
        try {
            byte[] header = new byte[12];
            int headerRead;
            try (InputStream is = context.getContentResolver().openInputStream(uri)) {
                if (is == null) return null;
                headerRead = is.read(header);
            }
            if (headerRead < 6 || !isValidGifOrWebpHeader(header)) {
                return null;
            }
            if (!streamUriToFile(context, uri, target, MAX_GIF_BYTES)) {
                return null;
            }
            String displayName = resolveDisplayName(context, uri, "Animated GIF");
            ScribeBoardStudioSettings.setBackgroundMedia(
                    context, ScribeBoardStudioSettings.BG_MEDIA_GIF, displayName);
            invalidateMediaCache();
            return displayName;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to import background GIF", t);
            return null;
        }
    }

    public static String importBackgroundVideo(Context context, Uri uri) {
        if (context == null || uri == null) return null;
        File target = ScribeBoardStudioSettings.getBackgroundVideoFile(context);
        File thumbTarget = ScribeBoardStudioSettings.getBackgroundVideoThumbFile(context);
        if (target == null || thumbTarget == null) return null;
        try {
            if (!streamUriToFile(context, uri, target, MAX_VIDEO_BYTES)) {
                return null;
            }
            // Validate video & extract a crisp first-frame thumbnail for instant render + Battery Saver
            MediaMetadataRetriever retriever = new MediaMetadataRetriever();
            Bitmap frame = null;
            try {
                retriever.setDataSource(target.getAbsolutePath());
                frame = retriever.getFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC);
            } finally {
                try {
                    retriever.release();
                } catch (Throwable ignored) {
                }
            }
            if (frame == null) {
                target.delete();
                return null;
            }
            Bitmap scaled = frame;
            if (frame.getWidth() > MAX_GIF_WIDTH) {
                float s = (float) MAX_GIF_WIDTH / frame.getWidth();
                scaled = Bitmap.createScaledBitmap(
                        frame, MAX_GIF_WIDTH, Math.max(1, Math.round(frame.getHeight() * s)), true);
                if (scaled != frame) {
                    frame.recycle();
                }
            }
            try (FileOutputStream fos = new FileOutputStream(thumbTarget)) {
                scaled.compress(Bitmap.CompressFormat.JPEG, 88, fos);
                fos.flush();
            } finally {
                scaled.recycle();
            }
            String displayName = resolveDisplayName(context, uri, "5s Video");
            ScribeBoardStudioSettings.setBackgroundMedia(
                    context, ScribeBoardStudioSettings.BG_MEDIA_VIDEO, displayName);
            invalidateMediaCache();
            return displayName;
        } catch (Throwable t) {
            Log.w(TAG, "Failed to import background video", t);
            try {
                target.delete();
            } catch (Throwable ignored) {
            }
            return null;
        }
    }

    private static boolean streamUriToFile(Context context, Uri uri, File target, long maxBytes) {
        long total = 0L;
        byte[] buf = new byte[16384];
        try (InputStream is = context.getContentResolver().openInputStream(uri);
             FileOutputStream fos = new FileOutputStream(target)) {
            if (is == null) return false;
            int n;
            while ((n = is.read(buf)) != -1) {
                total += n;
                if (total > maxBytes) {
                    return false;
                }
                fos.write(buf, 0, n);
            }
            fos.flush();
            return total > 16;
        } catch (Throwable t) {
            Log.w(TAG, "streamUriToFile failed", t);
            try {
                target.delete();
            } catch (Throwable ignored) {
            }
            return false;
        }
    }

    public static boolean isValidGifOrWebpHeader(byte[] data) {
        if (data == null || data.length < 6) {
            return false;
        }
        boolean isGif = data[0] == 'G' && data[1] == 'I' && data[2] == 'F'
                && data[3] == '8' && (data[4] == '7' || data[4] == '9') && data[5] == 'a';
        boolean isWebp = data.length >= 12
                && data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
        return isGif || isWebp;
    }

    public static boolean isValidImageHeader(byte[] data) {
        if (data == null || data.length < 4) {
            return false;
        }
        int b0 = data[0] & 0xFF;
        int b1 = data[1] & 0xFF;
        int b2 = data[2] & 0xFF;
        int b3 = data[3] & 0xFF;
        boolean isJpg = b0 == 0xFF && b1 == 0xD8 && b2 == 0xFF;
        boolean isPng = b0 == 0x89 && b1 == 'P' && b2 == 'N' && b3 == 'G';
        return isJpg || isPng || isValidGifOrWebpHeader(data);
    }

    private static String resolveDisplayName(Context context, Uri uri, String fallback) {
        try (Cursor c = context.getContentResolver().query(
                uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                int idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (idx >= 0) {
                    String name = c.getString(idx);
                    if (name != null && !name.trim().isEmpty()) {
                        return name.trim();
                    }
                }
            }
        } catch (Throwable ignored) {
        }
        return fallback;
    }

    // =========================================================================
    // MARKER DRAWABLES & HARDWARE VIDEO TEXTURE VIEW
    // =========================================================================

    /** Marker ColorDrawable so ScribeBoard can distinguish its own overrides from Gboard's native theme. */
    static final class ScribeBackdropColorDrawable extends ColorDrawable
            implements KeyboardThemeColors.ModOwnedDrawable {
        ScribeBackdropColorDrawable(int color) {
            super(color);
        }
    }

    /**
     * Zero-allocation CENTER_CROP drawable supporting Static Bitmaps & Animated GIFs
     * with a clean dark dim overlay.
     */
    static final class ScribeMediaBackgroundDrawable extends Drawable
            implements KeyboardThemeColors.ModOwnedDrawable, Drawable.Callback {
        private final Drawable animatedChild;
        private final Bitmap staticBitmap;
        private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        private final Paint dimPaint = new Paint();
        private final Rect srcRect = new Rect();
        private final RectF dstRect = new RectF();
        private int dimAlpha;

        ScribeMediaBackgroundDrawable(Drawable animatedChild, Bitmap staticBitmap, int dimAlpha) {
            this.animatedChild = animatedChild;
            this.staticBitmap = staticBitmap;
            this.dimAlpha = Math.max(0, Math.min(230, dimAlpha));
            dimPaint.setStyle(Paint.Style.FILL);
            dimPaint.setColor(Color.argb(this.dimAlpha, 0, 0, 0));
            if (this.animatedChild != null) {
                this.animatedChild.setCallback(this);
            }
        }

        void setDimAlpha(int dimAlpha) {
            int clamped = Math.max(0, Math.min(230, dimAlpha));
            if (this.dimAlpha != clamped) {
                this.dimAlpha = clamped;
                dimPaint.setColor(Color.argb(clamped, 0, 0, 0));
                invalidateSelf();
            }
        }

        void setAnimationRunning(boolean running) {
            if (Build.VERSION.SDK_INT >= 28 && animatedChild instanceof AnimatedImageDrawable) {
                AnimatedImageDrawable anim = (AnimatedImageDrawable) animatedChild;
                try {
                    if (running) {
                        if (!anim.isRunning()) {
                            anim.start();
                        }
                    } else {
                        if (anim.isRunning()) {
                            anim.stop();
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        protected void onBoundsChange(Rect bounds) {
            super.onBoundsChange(bounds);
            if (bounds == null || bounds.isEmpty()) return;
            dstRect.set(bounds);
            if (animatedChild != null) {
                int iw = animatedChild.getIntrinsicWidth();
                int ih = animatedChild.getIntrinsicHeight();
                if (iw > 0 && ih > 0) {
                    float scale = Math.max((float) bounds.width() / iw, (float) bounds.height() / ih);
                    int dw = Math.round(iw * scale);
                    int dh = Math.round(ih * scale);
                    int left = bounds.left + (bounds.width() - dw) / 2;
                    int top = bounds.top + (bounds.height() - dh) / 2;
                    animatedChild.setBounds(left, top, left + dw, top + dh);
                } else {
                    animatedChild.setBounds(bounds);
                }
            } else if (staticBitmap != null && !staticBitmap.isRecycled()) {
                int bw = staticBitmap.getWidth();
                int bh = staticBitmap.getHeight();
                float viewAspect = (float) bounds.width() / Math.max(1, bounds.height());
                float bmpAspect = (float) bw / Math.max(1, bh);
                if (bmpAspect > viewAspect) {
                    int cropW = Math.round(bh * viewAspect);
                    int xOff = Math.max(0, (bw - cropW) / 2);
                    srcRect.set(xOff, 0, Math.min(bw, xOff + cropW), bh);
                } else {
                    int cropH = Math.round(bw / viewAspect);
                    int yOff = Math.max(0, (bh - cropH) / 2);
                    srcRect.set(0, yOff, bw, Math.min(bh, yOff + cropH));
                }
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect bounds = getBounds();
            if (bounds.isEmpty()) return;
            int save = canvas.save();
            canvas.clipRect(bounds);
            if (animatedChild != null) {
                animatedChild.draw(canvas);
            } else if (staticBitmap != null && !staticBitmap.isRecycled()) {
                if (srcRect.isEmpty()) {
                    onBoundsChange(bounds);
                }
                canvas.drawBitmap(staticBitmap, srcRect, dstRect, bitmapPaint);
            }
            if (dimAlpha > 0) {
                canvas.drawRect(bounds, dimPaint);
            }
            canvas.restoreToCount(save);
        }

        @Override
        public void invalidateDrawable(Drawable who) {
            invalidateSelf();
        }

        @Override
        public void scheduleDrawable(Drawable who, Runnable what, long when) {
            scheduleSelf(what, when);
        }

        @Override
        public void unscheduleDrawable(Drawable who, Runnable what) {
            unscheduleSelf(what);
        }

        @Override
        public void setAlpha(int alpha) {
            bitmapPaint.setAlpha(alpha);
            if (animatedChild != null) {
                animatedChild.setAlpha(alpha);
            }
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            bitmapPaint.setColorFilter(colorFilter);
            if (animatedChild != null) {
                animatedChild.setColorFilter(colorFilter);
            }
            invalidateSelf();
        }

        @Override
        @SuppressWarnings("deprecation")
        public int getOpacity() {
            return PixelFormat.OPAQUE;
        }
    }

    /**
     * Hardware-accelerated, muted, 5-second looping TextureView placed strictly at index 0
     * behind keys. Automatically pauses on hide/idle/Battery Saver and releases on detach.
     */
    static final class ScribeVideoTextureView extends TextureView
            implements TextureView.SurfaceTextureListener {
        private MediaPlayer mediaPlayer;
        private Surface activeSurface;
        private String videoPath;
        private int configVersion = -1;
        private boolean batterySaverAware = true;
        private boolean prepared = false;
        private boolean needsManual5sLoop = false;
        private int videoWidth = 0;
        private int videoHeight = 0;

        private final Runnable loopCheckRunnable = new Runnable() {
            @Override
            public void run() {
                MediaPlayer mp = mediaPlayer;
                if (mp == null || !prepared || !needsManual5sLoop) {
                    return;
                }
                try {
                    if (mp.isPlaying()) {
                        if (mp.getCurrentPosition() >= VIDEO_LOOP_LIMIT_MS) {
                            mp.seekTo(0);
                        }
                        postDelayed(this, 250L);
                    }
                } catch (Throwable ignored) {
                }
            }
        };

        ScribeVideoTextureView(Context context) {
            super(context);
            setOpaque(false);
            setClickable(false);
            setFocusable(false);
            setFocusableInTouchMode(false);
            if (Build.VERSION.SDK_INT >= 16) {
                setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            }
            setSurfaceTextureListener(this);
        }

        void configure(String path, int version, float alpha, boolean batterySaver) {
            this.batterySaverAware = batterySaver;
            if (Math.abs(getAlpha() - alpha) > 0.01f) {
                setAlpha(alpha);
            }
            boolean pathChanged = (videoPath == null || !videoPath.equals(path) || configVersion != version);
            this.videoPath = path;
            this.configVersion = version;

            if (batterySaver && isSystemPowerSaveMode(getContext())) {
                setVisibility(INVISIBLE);
                pauseForIdleOrHide();
                return;
            }
            if (getVisibility() != VISIBLE) {
                setVisibility(VISIBLE);
            }
            if (pathChanged) {
                releasePlayer();
                if (isAvailable() && getSurfaceTexture() != null) {
                    startPlayerOnSurface(getSurfaceTexture());
                }
            } else if (!isIdlePaused) {
                resumeIfAllowed();
            }
        }

        void pauseForIdleOrHide() {
            removeCallbacks(loopCheckRunnable);
            MediaPlayer mp = mediaPlayer;
            if (mp != null && prepared) {
                try {
                    if (mp.isPlaying()) {
                        mp.pause();
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        void resumeIfAllowed() {
            if (batterySaverAware && isSystemPowerSaveMode(getContext())) {
                setVisibility(INVISIBLE);
                pauseForIdleOrHide();
                return;
            }
            if (getVisibility() != VISIBLE) {
                setVisibility(VISIBLE);
            }
            MediaPlayer mp = mediaPlayer;
            if (mp != null && prepared) {
                try {
                    if (!mp.isPlaying()) {
                        mp.start();
                    }
                    if (needsManual5sLoop) {
                        removeCallbacks(loopCheckRunnable);
                        postDelayed(loopCheckRunnable, 250L);
                    }
                } catch (Throwable ignored) {
                }
            } else if (isAvailable() && getSurfaceTexture() != null && videoPath != null) {
                startPlayerOnSurface(getSurfaceTexture());
            }
        }

        private void startPlayerOnSurface(SurfaceTexture st) {
            if (videoPath == null || st == null) return;
            releasePlayer();
            try {
                MediaPlayer mp = new MediaPlayer();
                activeSurface = new Surface(st);
                mp.setSurface(activeSurface);
                mp.setVolume(0f, 0f);
                mp.setDataSource(videoPath);
                mp.setOnPreparedListener(player -> {
                    prepared = true;
                    videoWidth = player.getVideoWidth();
                    videoHeight = player.getVideoHeight();
                    applyCenterCropTransform(getWidth(), getHeight());
                    int duration = player.getDuration();
                    if (duration > 0 && duration <= VIDEO_LOOP_LIMIT_MS + 250) {
                        needsManual5sLoop = false;
                        player.setLooping(true);
                    } else {
                        needsManual5sLoop = true;
                        player.setLooping(true);
                    }
                    if (isAttachedToWindow() && isShown() && !isIdlePaused
                            && (!batterySaverAware || !isSystemPowerSaveMode(getContext()))) {
                        player.start();
                        if (needsManual5sLoop) {
                            removeCallbacks(loopCheckRunnable);
                            postDelayed(loopCheckRunnable, 250L);
                        }
                    }
                });
                mp.setOnErrorListener((player, what, extra) -> {
                    Log.w(TAG, "Background video player error: " + what + "/" + extra);
                    releasePlayer();
                    return true;
                });
                mediaPlayer = mp;
                mp.prepareAsync();
            } catch (Throwable t) {
                Log.w(TAG, "Failed to start background video", t);
                releasePlayer();
            }
        }

        private void applyCenterCropTransform(int viewW, int viewH) {
            if (viewW <= 0 || viewH <= 0 || videoWidth <= 0 || videoHeight <= 0) {
                return;
            }
            float viewAspect = (float) viewW / (float) viewH;
            float videoAspect = (float) videoWidth / (float) videoHeight;
            float scaleX = 1.0f;
            float scaleY = 1.0f;
            if (videoAspect > viewAspect) {
                scaleX = videoAspect / viewAspect;
            } else {
                scaleY = viewAspect / videoAspect;
            }
            Matrix matrix = new Matrix();
            matrix.setScale(scaleX, scaleY, viewW * 0.5f, viewH * 0.5f);
            setTransform(matrix);
        }

        void releasePlayer() {
            removeCallbacks(loopCheckRunnable);
            prepared = false;
            MediaPlayer mp = mediaPlayer;
            mediaPlayer = null;
            if (mp != null) {
                try {
                    mp.stop();
                } catch (Throwable ignored) {
                }
                try {
                    mp.release();
                } catch (Throwable ignored) {
                }
            }
            Surface s = activeSurface;
            activeSurface = null;
            if (s != null) {
                try {
                    s.release();
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
            if (!batterySaverAware || !isSystemPowerSaveMode(getContext())) {
                startPlayerOnSurface(surface);
            }
        }

        @Override
        public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {
            applyCenterCropTransform(width, height);
        }

        @Override
        public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
            releasePlayer();
            return true;
        }

        @Override
        public void onSurfaceTextureUpdated(SurfaceTexture surface) {
        }

        @Override
        protected void onWindowVisibilityChanged(int visibility) {
            super.onWindowVisibilityChanged(visibility);
            if (visibility == VISIBLE && !isIdlePaused) {
                resumeIfAllowed();
            } else {
                pauseForIdleOrHide();
            }
        }

        @Override
        protected void onVisibilityChanged(View changedView, int visibility) {
            super.onVisibilityChanged(changedView, visibility);
            if (visibility == VISIBLE && isShown() && !isIdlePaused) {
                resumeIfAllowed();
            } else {
                pauseForIdleOrHide();
            }
        }

        @Override
        protected void onDetachedFromWindow() {
            releasePlayer();
            super.onDetachedFromWindow();
        }
    }
}
