// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Async 16:9 tvOS-style tile banner synthesizer for apps without a native TV banner or custom cover.
 *
 * <p>Pipeline:
 * 1. Downscale icon to 24x24 and extract saturation-weighted dominant color via {@link TilePalette}.
 * 2. Fill 16:9 canvas with vertical gradient (+8% lightness top, -10% lightness bottom) and overlay
 *    a very low-opacity zoomed blurred icon texture.
 * 3. Place crisp icon at left 1/3 sized at 52% of card height, and draw the app title on the right
 *    using Title typography with contrast-selected white or dark ink.
 * 4. Cache result in {@link ArtworkCache}'s memory + cacheDir disk layer (isolated from BackupStore).
 */
final class TileComposer {
    static final int COMPOSER_VERSION = 3;
    static final int RICH_WIDTH = 640;
    static final int RICH_HEIGHT = 360;
    static final int LEAN_WIDTH = 512;
    static final int LEAN_HEIGHT = 288;
    static final float ICON_HEIGHT_RATIO = 0.52f;
    static final float SEAMLESS_ICON_HEIGHT_RATIO = 0.60f;
    static final float ICON_CENTER_X_RATIO = 1f / 3f;
    static final int BLUR_TEXTURE_ALPHA = 20;

    private static final int EDGE_SAMPLE_SIZE = 48;

    private static final int ICON_RASTER_SIZE = 192;
    private static final int BLUR_SOURCE_SIZE = 32;
    private static final int BLUR_RADIUS = 3;
    private static final Typeface TITLE_FACE = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private static final ExecutorService WORKER = Executors.newFixedThreadPool(2, r -> {
        Thread t = new Thread(r, "MarcoTV-TileComposer");
        t.setDaemon(true);
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });

    interface Callback {
        void onComposed(Bitmap bitmap);
    }

    private TileComposer() {}

    static String cacheKey(String packageName, String label, long lastUpdateTime, boolean lean) {
        String safePkg = packageName == null ? "" : packageName;
        String safeLabel = label == null ? "" : label;
        return "pkg:" + safePkg + ":composed:v" + COMPOSER_VERSION
                + ":" + (lean ? "lean" : "rich") + ":" + lastUpdateTime + ":" + safeLabel;
    }

    static String cacheKey(String packageName, String label, long lastUpdateTime, int width, int height) {
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        if (w == RICH_WIDTH && h == RICH_HEIGHT) {
            return cacheKey(packageName, label, lastUpdateTime, false);
        }
        if (w == LEAN_WIDTH && h == LEAN_HEIGHT) {
            return cacheKey(packageName, label, lastUpdateTime, true);
        }
        String safePkg = packageName == null ? "" : packageName;
        String safeLabel = label == null ? "" : label;
        return "pkg:" + safePkg + ":composed:v" + COMPOSER_VERSION
                + ":" + w + "x" + h + ":" + lastUpdateTime + ":" + safeLabel;
    }

    /**
     * Validates and renders a declared {@code android:banner} drawable into an opaque 16:9 bitmap,
     * rejecting fake 1:1 square launcher icons or centered square icons padded with transparency
     * (common in sideloaded anime/mobile APKs) so callers fall back to {@link TileComposer}.
     */
    static Bitmap renderValidatedBanner(Drawable bannerArt, int targetW, int targetH) {
        if (bannerArt == null || targetW <= 0 || targetH <= 0) return null;
        int iw = bannerArt.getIntrinsicWidth();
        int ih = bannerArt.getIntrinsicHeight();
        if (iw > 0 && ih > 0 && !TilePalette.isWideBannerAspect(iw, ih)) {
            return null;
        }
        Bitmap raw = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        Canvas rawCanvas = new Canvas(raw);
        bannerArt.setBounds(0, 0, targetW, targetH);
        bannerArt.draw(rawCanvas);

        final int gx = 32, gy = 18;
        int minX = gx, maxX = -1, minY = gy, maxY = -1;
        int opaqueSamples = 0;
        for (int sy = 0; sy < gy; sy++) {
            int py = Math.min(targetH - 1, (sy * targetH + targetH / 2) / gy);
            for (int sx = 0; sx < gx; sx++) {
                int px = Math.min(targetW - 1, (sx * targetW + targetW / 2) / gx);
                int a = (raw.getPixel(px, py) >>> 24) & 0xFF;
                if (a >= 48) {
                    opaqueSamples++;
                    if (sx < minX) minX = sx;
                    if (sx > maxX) maxX = sx;
                    if (sy < minY) minY = sy;
                    if (sy > maxY) maxY = sy;
                }
            }
        }
        if (opaqueSamples == 0) {
            raw.recycle();
            return null;
        }
        int spanPxW = (maxX - minX + 1) * targetW / gx;
        int spanPxH = (maxY - minY + 1) * targetH / gy;
        if (opaqueSamples < (gx * gy) * 0.62f && !TilePalette.isWideBannerAspect(spanPxW, spanPxH)) {
            raw.recycle();
            return null;
        }
        if (opaqueSamples >= gx * gy) {
            raw.setHasMipMap(true);
            raw.setHasAlpha(false);
            return raw;
        }
        int dominant = extractDominant(raw);
        int[] grad = TilePalette.gradientColors(dominant);
        Bitmap out = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888);
        out.setHasMipMap(true);
        Canvas outCanvas = new Canvas(out);
        Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
        bgPaint.setShader(new LinearGradient(0f, 0f, 0f, targetH, grad[0], grad[1], Shader.TileMode.CLAMP));
        outCanvas.drawRect(0f, 0f, targetW, targetH, bgPaint);
        bgPaint.setShader(null);
        outCanvas.drawBitmap(raw, 0f, 0f, null);
        raw.recycle();
        out.setHasAlpha(false);
        return out;
    }

    private static boolean shouldRoundIconBox(Bitmap iconBitmap) {
        if (iconBitmap == null || iconBitmap.isRecycled()) return false;
        Bitmap sample = Bitmap.createBitmap(EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(sample);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(iconBitmap, null, new Rect(0, 0, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE), p);
            int[] pixels = new int[EDGE_SAMPLE_SIZE * EDGE_SAMPLE_SIZE];
            sample.getPixels(pixels, 0, EDGE_SAMPLE_SIZE, 0, 0, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE);
            return TilePalette.shouldRoundBoxIcon(pixels, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE);
        } finally {
            sample.recycle();
        }
    }

    /** Renders a Drawable into a square ARGB bitmap safe to pass across worker threads. */
    static Bitmap rasterizeIcon(Drawable icon) {
        if (icon == null) return null;
        Bitmap bmp = Bitmap.createBitmap(ICON_RASTER_SIZE, ICON_RASTER_SIZE, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bmp);
        int iw = Math.max(1, icon.getIntrinsicWidth());
        int ih = Math.max(1, icon.getIntrinsicHeight());
        float fit = (ICON_RASTER_SIZE - 8f) / Math.max(iw, ih);
        int dw = Math.max(1, Math.round(iw * fit));
        int dh = Math.max(1, Math.round(ih * fit));
        int left = (ICON_RASTER_SIZE - dw) / 2;
        int top = (ICON_RASTER_SIZE - dh) / 2;
        icon.setBounds(left, top, left + dw, top + dh);
        icon.draw(canvas);
        return bmp;
    }

    /** Extracts the dominant color from an icon bitmap by downscaling to 24x24. */
    static int extractDominant(Bitmap iconBitmap) {
        if (iconBitmap == null || iconBitmap.isRecycled()) return TilePalette.FALLBACK_DOMINANT;
        Bitmap sample = Bitmap.createBitmap(TilePalette.SAMPLE_SIZE, TilePalette.SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(sample);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(iconBitmap, null, new Rect(0, 0, TilePalette.SAMPLE_SIZE, TilePalette.SAMPLE_SIZE), p);
            int[] pixels = new int[TilePalette.SAMPLE_SIZE * TilePalette.SAMPLE_SIZE];
            sample.getPixels(pixels, 0, TilePalette.SAMPLE_SIZE, 0, 0, TilePalette.SAMPLE_SIZE, TilePalette.SAMPLE_SIZE);
            return TilePalette.extractDominantColor(pixels, TilePalette.SAMPLE_SIZE, TilePalette.SAMPLE_SIZE);
        } finally {
            sample.recycle();
        }
    }

    /** Asynchronously composes a 16:9 tile banner and caches it in ArtworkCache memory + disk layers. */
    static void composeAsync(String packageName, String key, Bitmap iconBitmap, String label,
                             boolean lean, Callback callback) {
        composeAsync(packageName, key, iconBitmap, label,
                lean ? LEAN_WIDTH : RICH_WIDTH, lean ? LEAN_HEIGHT : RICH_HEIGHT, callback);
    }

    /** Asynchronously composes a tile banner at an explicit target display size. */
    static void composeAsync(String packageName, String key, Bitmap iconBitmap, String label,
                             int width, int height, Callback callback) {
        if (iconBitmap == null || callback == null) return;
        final int targetW = Math.max(1, width);
        final int targetH = Math.max(1, height);
        WORKER.execute(() -> {
            Bitmap hit = null;
            try {
                if (!iconBitmap.isRecycled()) {
                    hit = ArtworkCache.get(key);
                    if (hit == null) hit = ArtworkCache.getDisk(packageName, key);
                    if (hit == null) {
                        hit = composeFromIcon(iconBitmap, label, targetW, targetH);
                        if (hit != null) {
                            ArtworkCache.putDisk(packageName, key, hit);
                        }
                    }
                    if (hit != null) {
                        ArtworkCache.put(key, hit);
                    }
                }
            } catch (Exception | OutOfMemoryError ignored) {
                hit = null;
                Diagnostics.event("TILE_COMPOSE_FAILED");
            }
            callback.onComposed(hit);
        });
    }

    /** Synchronously synthesizes a 16:9 banner bitmap from an icon bitmap and app title. */
    static Bitmap composeFromIcon(Bitmap iconBitmap, String label, boolean lean) {
        return composeFromIcon(iconBitmap, label, lean ? LEAN_WIDTH : RICH_WIDTH, lean ? LEAN_HEIGHT : RICH_HEIGHT);
    }

    /** Detects uniform outer icon backdrop color by downsampling to 48x48; returns 0 if none. */
    static int extractEdgeBackdrop(Bitmap iconBitmap) {
        if (iconBitmap == null || iconBitmap.isRecycled()) return 0;
        Bitmap sample = Bitmap.createBitmap(EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE, Bitmap.Config.ARGB_8888);
        try {
            Canvas c = new Canvas(sample);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(iconBitmap, null, new Rect(0, 0, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE), p);
            int[] pixels = new int[EDGE_SAMPLE_SIZE * EDGE_SAMPLE_SIZE];
            sample.getPixels(pixels, 0, EDGE_SAMPLE_SIZE, 0, 0, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE);
            return TilePalette.extractEdgeBackdropColor(pixels, EDGE_SAMPLE_SIZE, EDGE_SAMPLE_SIZE);
        } finally {
            sample.recycle();
        }
    }

    /**
     * Softly feathers the outer edge of an icon bitmap whose perimeter matches {@code edgeBg}
     * so its square/rounded-square box boundary melts invisibly into the full-bleed card backdrop.
     */
    private static Bitmap featherIconEdges(Bitmap src, int edgeBg) {
        int sw = src.getWidth();
        int sh = src.getHeight();
        int[] px = new int[sw * sh];
        src.getPixels(px, 0, sw, 0, 0, sw, sh);

        int minX = sw, maxX = -1, minY = sh, maxY = -1;
        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            for (int x = 0; x < sw; x++) {
                if (((px[row + x] >>> 24) & 0xFF) >= 200) {
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int boxW = maxX - minX + 1;
        int boxH = maxY - minY + 1;
        if (boxW < 8 || boxH < 8) return null;

        float feather = Math.max(4f, Math.min(boxW, boxH) * 0.14f);
        int er = (edgeBg >>> 16) & 0xFF;
        int eg = (edgeBg >>> 8) & 0xFF;
        int eb = edgeBg & 0xFF;

        for (int y = 0; y < sh; y++) {
            int row = y * sw;
            float dy = Math.min(y - minY, maxY - y);
            for (int x = 0; x < sw; x++) {
                int argb = px[row + x];
                int a = (argb >>> 24) & 0xFF;
                if (a == 0) continue;
                float dx = Math.min(x - minX, maxX - x);
                float dist = Math.min(dx, dy);
                if (dist <= 0f) {
                    px[row + x] = 0;
                    continue;
                }
                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                int dr = r - er, dg = g - eg, db = b - eb;
                int colorDistSq = dr * dr + dg * dg + db * db;
                if (dist < feather) {
                    float t = dist / feather;
                    // Smoothstep fade to completely dissolve outer icon borders & anti-aliased fringes
                    float mask = t * t * (3f - 2f * t);
                    if (colorDistSq <= 42 * 42) {
                        mask *= t;
                    }
                    int na = Math.max(0, Math.min(255, Math.round(a * mask)));
                    px[row + x] = (na << 24) | (argb & 0x00FFFFFF);
                } else if (dist < feather * 1.6f && colorDistSq <= 24 * 24) {
                    // Gently attenuate inner plate backdrop close to rim so the card gradient shines through seamlessly
                    float t = (dist - feather) / (feather * 0.6f);
                    float mask = 0.25f + 0.75f * t;
                    int na = Math.max(0, Math.min(255, Math.round(a * mask)));
                    px[row + x] = (na << 24) | (argb & 0x00FFFFFF);
                }
            }
        }
        Bitmap feathered = Bitmap.createBitmap(sw, sh, Bitmap.Config.ARGB_8888);
        feathered.setPixels(px, 0, sw, 0, 0, sw, sh);
        return feathered;
    }

    /** Synchronously synthesizes a banner bitmap at the requested display size. */
    static Bitmap composeFromIcon(Bitmap iconBitmap, String label, int width, int height) {
        if (iconBitmap == null || iconBitmap.isRecycled()) return null;
        int w = Math.max(1, width);
        int h = Math.max(1, height);
        int edgeBg = extractEdgeBackdrop(iconBitmap);
        boolean seamless = edgeBg != 0;
        int textColor;

        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setHasMipMap(true);
        Canvas canvas = new Canvas(out);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);

        if (seamless) {
            // Seamless icon-backdrop extension: extend the icon's own plate color edge-to-edge
            // across the full 16:9 card so square icons (e.g. 小爱同学) dissolve into native banners.
            int[] sGrad = TilePalette.seamlessGradientColors(edgeBg);
            textColor = TilePalette.selectTextColor(sGrad[0], sGrad[2]);
            paint.setShader(new LinearGradient(0f, 0f, 0f, h, sGrad, new float[]{0f, 0.50f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, paint);
            paint.setShader(null);
        } else {
            int dominant = extractDominant(iconBitmap);
            int[] grad = TilePalette.gradientColors(dominant);
            textColor = TilePalette.selectTextColor(grad[0], grad[1]);
            // 1. Vertical gradient (+8% lightness top, -10% lightness bottom)
            paint.setShader(new LinearGradient(0f, 0f, 0f, h, grad[0], grad[1], Shader.TileMode.CLAMP));
            canvas.drawRect(0f, 0f, w, h, paint);
            paint.setShader(null);

            // 2. Very low-opacity zoomed blurred icon texture
            Bitmap blurred = blurTexture(iconBitmap);
            if (blurred != null) {
                try {
                    float texSize = h * 1.65f;
                    float texCx = w * 0.58f;
                    float texCy = h * 0.52f;
                    paint.setAlpha(BLUR_TEXTURE_ALPHA);
                    canvas.drawBitmap(blurred, null,
                            new RectF(texCx - texSize * 0.5f, texCy - texSize * 0.5f,
                                    texCx + texSize * 0.5f, texCy + texSize * 0.5f), paint);
                    paint.setAlpha(255);
                } finally {
                    blurred.recycle();
                }
            }
        }

        // 3. Crisp icon placed at left 1/3
        float iconSize = h * (seamless ? SEAMLESS_ICON_HEIGHT_RATIO : ICON_HEIGHT_RATIO);
        float iconCenterX = w * ICON_CENTER_X_RATIO;
        float iconCenterY = h * 0.5f;
        float iconLeft = iconCenterX - iconSize * 0.5f;
        float iconTop = iconCenterY - iconSize * 0.5f;

        if (seamless) {
            Bitmap feathered = featherIconEdges(iconBitmap, edgeBg);
            Bitmap drawSrc = feathered != null ? feathered : iconBitmap;
            try {
                canvas.drawBitmap(drawSrc, null,
                        new RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize), paint);
            } finally {
                if (feathered != null) feathered.recycle();
            }
        } else {
            // Subtle soft contact shadow behind free-floating or rounded-box icon
            float shadowR = iconSize * 0.56f;
            paint.setShader(new RadialGradient(
                    iconCenterX, iconCenterY + iconSize * 0.08f, shadowR,
                    new int[]{0x38000000, 0x14000000, 0x00000000},
                    new float[]{0.35f, 0.72f, 1f}, Shader.TileMode.CLAMP));
            canvas.drawCircle(iconCenterX, iconCenterY + iconSize * 0.08f, shadowR, paint);
            paint.setShader(null);

            RectF dst = new RectF(iconLeft, iconTop, iconLeft + iconSize, iconTop + iconSize);
            if (shouldRoundIconBox(iconBitmap)) {
                float cornerRadius = iconSize * 0.225f;
                BitmapShader shader = new BitmapShader(iconBitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                Matrix m = new Matrix();
                m.setRectToRect(new RectF(0f, 0f, iconBitmap.getWidth(), iconBitmap.getHeight()), dst, Matrix.ScaleToFit.FILL);
                shader.setLocalMatrix(m);
                paint.setShader(shader);
                canvas.drawRoundRect(dst, cornerRadius, cornerRadius, paint);
                paint.setShader(null);

                Paint rim = new Paint(Paint.ANTI_ALIAS_FLAG);
                rim.setStyle(Paint.Style.STROKE);
                rim.setStrokeWidth(Math.max(1f, 1.35f * (h / (float) RICH_HEIGHT)));
                rim.setColor(0x36FFFFFF);
                float inset = rim.getStrokeWidth() * 0.5f;
                RectF rimRect = new RectF(dst.left + inset, dst.top + inset, dst.right - inset, dst.bottom - inset);
                canvas.drawRoundRect(rimRect, cornerRadius, cornerRadius, rim);
            } else {
                canvas.drawBitmap(iconBitmap, null, dst, paint);
            }
        }

        // 4. Right-side app name in Title typography with contrast-selected ink
        String title = label == null ? "" : label.trim();
        if (!title.isEmpty()) {
            float textLeft = iconLeft + iconSize + w * 0.044f;
            float textRight = w - w * 0.062f;
            float maxWidth = Math.max(40f, textRight - textLeft);
            float textSize = DesignTokens.TEXT_TITLE * (h / (float) RICH_HEIGHT);

            Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
            textPaint.setTypeface(TITLE_FACE);
            textPaint.setTextSize(textSize);
            textPaint.setTextAlign(Paint.Align.LEFT);

            String[] lines = wrapTwoLines(title, maxWidth, textPaint);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float lineHeight = (fm.descent - fm.ascent) * 1.15f;
            float totalHeight = lines.length == 1 ? (fm.descent - fm.ascent) : (fm.descent - fm.ascent) + lineHeight;
            float firstBaseline = h * 0.5f - totalHeight * 0.5f - fm.ascent;
            int shadowColor = TilePalette.isDarkInk(textColor) ? 0x26FFFFFF : 0x3A000000;
            float shadowDy = 1.5f * (h / (float) RICH_HEIGHT);

            for (int i = 0; i < lines.length; i++) {
                float baseline = firstBaseline + i * lineHeight;
                textPaint.setColor(shadowColor);
                canvas.drawText(lines[i], textLeft, baseline + shadowDy, textPaint);
                textPaint.setColor(textColor);
                canvas.drawText(lines[i], textLeft, baseline, textPaint);
            }
        }
        out.setHasAlpha(false);
        return out;
    }

    private static Bitmap blurTexture(Bitmap iconBitmap) {
        Bitmap small = Bitmap.createBitmap(BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE, Bitmap.Config.ARGB_8888);
        Canvas c = new Canvas(small);
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
        c.drawBitmap(iconBitmap, null, new Rect(0, 0, BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE), p);
        int[] src = new int[BLUR_SOURCE_SIZE * BLUR_SOURCE_SIZE];
        int[] tmp = new int[src.length];
        small.getPixels(src, 0, BLUR_SOURCE_SIZE, 0, 0, BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE);
        boxBlurPass(src, tmp, BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE, BLUR_RADIUS);
        boxBlurPass(tmp, src, BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE, BLUR_RADIUS);
        small.setPixels(src, 0, BLUR_SOURCE_SIZE, 0, 0, BLUR_SOURCE_SIZE, BLUR_SOURCE_SIZE);
        return small;
    }

    /** Separable horizontal + vertical box blur on a tiny 32x32 buffer (fast pure Java, API-independent). */
    private static void boxBlurPass(int[] in, int[] out, int w, int h, int radius) {
        int[] mid = new int[w * h];
        for (int y = 0; y < h; y++) {
            int row = y * w;
            for (int x = 0; x < w; x++) {
                int sa = 0, sr = 0, sg = 0, sb = 0, count = 0;
                int x0 = Math.max(0, x - radius), x1 = Math.min(w - 1, x + radius);
                for (int nx = x0; nx <= x1; nx++) {
                    int px = in[row + nx];
                    sa += (px >>> 24) & 0xFF;
                    sr += (px >>> 16) & 0xFF;
                    sg += (px >>> 8) & 0xFF;
                    sb += px & 0xFF;
                    count++;
                }
                mid[row + x] = ((sa / count) << 24) | ((sr / count) << 16) | ((sg / count) << 8) | (sb / count);
            }
        }
        for (int y = 0; y < h; y++) {
            int y0 = Math.max(0, y - radius), y1 = Math.min(h - 1, y + radius);
            for (int x = 0; x < w; x++) {
                int sa = 0, sr = 0, sg = 0, sb = 0, count = 0;
                for (int ny = y0; ny <= y1; ny++) {
                    int px = mid[ny * w + x];
                    sa += (px >>> 24) & 0xFF;
                    sr += (px >>> 16) & 0xFF;
                    sg += (px >>> 8) & 0xFF;
                    sb += px & 0xFF;
                    count++;
                }
                out[y * w + x] = ((sa / count) << 24) | ((sr / count) << 16) | ((sg / count) << 8) | (sb / count);
            }
        }
    }

    private static int alignSurrogateCut(String s, int index) {
        int cut = Math.max(0, Math.min(index, s.length()));
        if (cut > 0 && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1))
                && Character.isLowSurrogate(s.charAt(cut))) {
            cut--;
        }
        return cut == 0 && !s.isEmpty() ? s.offsetByCodePoints(0, 1) : cut;
    }

    private static String[] wrapTwoLines(String text, float maxWidth, Paint paint) {
        if (paint.measureText(text) <= maxWidth) return new String[]{text};
        int split = alignSurrogateCut(text, paint.breakText(text, true, maxWidth, null));
        // Prefer breaking at whitespace if close to the end of line 1
        int space = text.lastIndexOf(' ', Math.min(split, text.length() - 1));
        if (space > split / 2 && space > 0) split = space;
        String line1 = text.substring(0, split).trim();
        String rest = text.substring(split).trim();
        if (rest.isEmpty()) return new String[]{line1};
        if (paint.measureText(rest) <= maxWidth) return new String[]{line1, rest};
        float ellipsisW = paint.measureText("…");
        int fit = alignSurrogateCut(rest, paint.breakText(rest, true, Math.max(1f, maxWidth - ellipsisW), null));
        return new String[]{line1, rest.substring(0, fit).trim() + "…"};
    }
}
