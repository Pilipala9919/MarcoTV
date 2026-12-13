// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.util.LruCache;
import java.util.HashMap;

/**
 * Pure Canvas vector device icons for TV input source cards, matching SettingsIconDrawable's
 * squircle gradient badge, subtle hairline stroke, and rounded-cap white line art.
 */
final class InputIconDrawable extends Drawable {
    private static final int TILE_WIDTH = 512;
    private static final int TILE_HEIGHT = 288;
    private static final float TILE_SCALE = TILE_WIDTH / 320f;
    private static final int MAX_CACHED_TILES = 12;

    private static final HashMap<String, LinearGradient> BADGE_GRADIENTS = new HashMap<>(8);
    private static final HashMap<String, LinearGradient> TILE_GRADIENTS = new HashMap<>(8);
    private static final Matrix SHADER_MATRIX = new Matrix();
    private static final LruCache<String, CachedInputTile> TILE_CACHE = new LruCache<>(MAX_CACHED_TILES);

    private static final class CachedInputTile {
        final Bitmap bitmap;
        final BitmapShader shader;

        CachedInputTile(Bitmap bitmap) {
            this.bitmap = bitmap;
            this.shader = new BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
        }
    }

    static void clearTileCache() {
        TILE_CACHE.evictAll();
    }

    private final String iconKey;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final Path path = new Path();

    InputIconDrawable(String iconKey) {
        this.iconKey = InputSourcePolicy.normalizeIconKey(iconKey);
    }

    static int topColor(String key) {
        switch (InputSourcePolicy.normalizeIconKey(key)) {
            case InputSourcePolicy.ICON_CONSOLE: return 0xFF8B6BF5;
            case InputSourcePolicy.ICON_APPLE_TV: return 0xFF4C5565;
            case InputSourcePolicy.ICON_PC: return 0xFF39BCD6;
            case InputSourcePolicy.ICON_STB: return 0xFF34C759;
            case InputSourcePolicy.ICON_CAMERA: return 0xFFE59B4C;
            default: return 0xFF4A78B5;
        }
    }

    static int bottomColor(String key) {
        switch (InputSourcePolicy.normalizeIconKey(key)) {
            case InputSourcePolicy.ICON_CONSOLE: return 0xFF5A3EC2;
            case InputSourcePolicy.ICON_APPLE_TV: return 0xFF232833;
            case InputSourcePolicy.ICON_PC: return 0xFF1D8EAA;
            case InputSourcePolicy.ICON_STB: return 0xFF1E9240;
            case InputSourcePolicy.ICON_CAMERA: return 0xFFB56924;
            default: return 0xFF28466E;
        }
    }

    @Override public void draw(Canvas canvas) {
        Rect b = getBounds();
        float side = Math.min(b.width(), b.height());
        if (side <= 0) return;
        drawBadge(canvas, iconKey, b.exactCenterX(), b.exactCenterY(), side, 1f, paint, rect, path);
    }

    private static LinearGradient badgeGradient(String normKey) {
        LinearGradient g = BADGE_GRADIENTS.get(normKey);
        if (g == null) {
            g = new LinearGradient(0f, 0f, 0f, 1f, topColor(normKey), bottomColor(normKey), Shader.TileMode.CLAMP);
            BADGE_GRADIENTS.put(normKey, g);
        }
        return g;
    }

    private static LinearGradient tileGradient(String normKey) {
        LinearGradient g = TILE_GRADIENTS.get(normKey);
        if (g == null) {
            int bgTop = mix(topColor(normKey), 0xFF141C27, 0.58f);
            int bgBot = mix(bottomColor(normKey), 0xFF0C121B, 0.72f);
            g = new LinearGradient(0f, 0f, 0f, 1f, bgTop, bgBot, Shader.TileMode.CLAMP);
            TILE_GRADIENTS.put(normKey, g);
        }
        return g;
    }

    private static void applyUnitVerticalShader(LinearGradient gradient, float top, float height, Paint paint) {
        SHADER_MATRIX.setScale(1f, Math.max(1f, height));
        SHADER_MATRIX.postTranslate(0f, top);
        gradient.setLocalMatrix(SHADER_MATRIX);
        paint.setShader(gradient);
    }

    /** Draws a squircle badge matching SettingsIconDrawable aesthetics. */
    static void drawBadge(Canvas canvas, String key, float cx, float cy, float side, float alpha,
                          Paint paint, RectF rect, Path path) {
        if (side <= 0f || alpha <= 0.005f) return;
        String norm = InputSourcePolicy.normalizeIconKey(key);
        float half = side * 0.5f;
        float u = side / 32f;
        int a = Math.max(0, Math.min(255, Math.round(255f * alpha)));

        rect.set(cx - half, cy - half, cx + half, cy + half);
        paint.setStyle(Paint.Style.FILL);
        applyUnitVerticalShader(badgeGradient(norm), rect.top, rect.height(), paint);
        paint.setAlpha(a);
        canvas.drawRoundRect(rect, 8.5f * u, 8.5f * u, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(1f, 0.8f * u));
        paint.setColor(0x2EFFFFFF);
        paint.setAlpha(Math.round(0x2E * alpha));
        rect.inset(0.5f * u, 0.5f * u);
        canvas.drawRoundRect(rect, 8f * u, 8f * u, paint);

        int white = (a << 24) | 0x00FFFFFF;
        drawGlyph(canvas, norm, cx, cy, side, white, paint, rect, path);
    }

    private static CachedInputTile getOrCreateTile(String normKey, String label, Typeface titleFace) {
        String safeLabel = label == null ? "" : label;
        String cacheKey = normKey + "\n" + safeLabel;
        CachedInputTile cached = TILE_CACHE.get(cacheKey);
        if (cached != null && cached.bitmap != null && !cached.bitmap.isRecycled()) {
            return cached;
        }
        try {
            Bitmap bmp = Bitmap.createBitmap(TILE_WIDTH, TILE_HEIGHT, Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(bmp);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            RectF full = new RectF(0f, 0f, TILE_WIDTH, TILE_HEIGHT);
            RectF scratch = new RectF();
            Path scratchPath = new Path();
            renderInputTileDirect(c, full, 0f, TILE_SCALE, normKey, safeLabel, 1f, 0f, 0f, p, scratch, scratchPath, titleFace);
            bmp.setHasAlpha(false);
            bmp.setHasMipMap(true);
            CachedInputTile created = new CachedInputTile(bmp);
            TILE_CACHE.put(cacheKey, created);
            return created;
        } catch (OutOfMemoryError | RuntimeException ignored) {
            return null;
        }
    }

    /** Renders a full 16:9 HomeView input tile via a cached opaque 512x288 BitmapShader (single GPU pass). */
    static void drawInputTile(Canvas canvas, RectF cardRect, float cardRadius, float contentZoom,
                              String key, String label, float opacity, float relDx, float relDy,
                              Paint paint, RectF scratchRect, Path scratchPath, Typeface titleFace) {
        String norm = InputSourcePolicy.normalizeIconKey(key);
        int a = Math.max(0, Math.min(255, Math.round(255f * opacity)));
        CachedInputTile cached = getOrCreateTile(norm, label, titleFace);
        if (cached != null && cached.bitmap != null && !cached.bitmap.isRecycled()) {
            float emphasisLift = Math.max(0f, Math.min(1f, (contentZoom - 1f) / 0.12f));
            float fit = Math.max(cardRect.width() / cached.bitmap.getWidth(),
                    cardRect.height() / cached.bitmap.getHeight()) * (1f + 0.045f * emphasisLift);
            SHADER_MATRIX.setScale(fit, fit);
            SHADER_MATRIX.postTranslate(
                    cardRect.centerX() - cached.bitmap.getWidth() * fit * 0.5f + relDx,
                    cardRect.centerY() - cached.bitmap.getHeight() * fit * 0.5f + relDy);
            cached.shader.setLocalMatrix(SHADER_MATRIX);
            boolean prevFilter = paint.isFilterBitmap();
            paint.setFilterBitmap(true);
            paint.setStyle(Paint.Style.FILL);
            paint.setShader(cached.shader);
            paint.setAlpha(a);
            canvas.drawRoundRect(cardRect, cardRadius, cardRadius, paint);
            paint.setShader(null);
            paint.setFilterBitmap(prevFilter);
            return;
        }
        renderInputTileDirect(canvas, cardRect, cardRadius, contentZoom, norm, label, opacity, relDx, relDy,
                paint, scratchRect, scratchPath, titleFace);
    }

    private static void renderInputTileDirect(Canvas canvas, RectF cardRect, float cardRadius, float contentZoom,
                                              String norm, String label, float opacity, float relDx, float relDy,
                                              Paint paint, RectF scratchRect, Path scratchPath, Typeface titleFace) {
        int a = Math.max(0, Math.min(255, Math.round(255f * opacity)));

        // Subtle dark slate-tinted gradient backdrop harmonized with the device icon's accent color
        paint.setStyle(Paint.Style.FILL);
        applyUnitVerticalShader(tileGradient(norm), cardRect.top, cardRect.height(), paint);
        paint.setAlpha(a);
        if (cardRadius <= 0.5f) {
            canvas.drawRect(cardRect, paint);
        } else {
            canvas.drawRoundRect(cardRect, cardRadius, cardRadius, paint);
        }
        paint.setShader(null);

        // Squircle vector badge shifted by parallax content layer
        float badgeSide = Math.min(cardRect.width(), cardRect.height()) * 0.44f;
        float badgeCx = cardRect.left + cardRect.width() * 0.30f + relDx;
        float badgeCy = cardRect.centerY() + relDy;
        drawBadge(canvas, norm, badgeCx, badgeCy, badgeSide, opacity, paint, scratchRect, scratchPath);

        // Right-side title label
        if (label != null && !label.isEmpty()) {
            float textLeft = badgeCx + badgeSide * 0.5f + 22f * contentZoom;
            float maxW = Math.max(40f, cardRect.right - 22f * contentZoom - textLeft);
            paint.setStyle(Paint.Style.FILL);
            paint.setTypeface(titleFace);
            paint.setTextSize(28f * contentZoom);
            paint.setTextAlign(Paint.Align.LEFT);
            String clipped = ellipsize(label, maxW, paint);
            Paint.FontMetrics fm = paint.getFontMetrics();
            float baseline = cardRect.centerY() - (fm.ascent + fm.descent) * 0.5f + relDy;
            paint.setColor((Math.round(0x50 * opacity) << 24));
            canvas.drawText(clipped, textLeft, baseline + 1.5f * contentZoom, paint);
            paint.setColor((a << 24) | 0x00FFFFFF);
            canvas.drawText(clipped, textLeft, baseline, paint);
        }
    }

    /** Draws only the crisp vector symbol centered at (cx, cy) scaled to a 32-unit virtual grid. */
    static void drawGlyph(Canvas canvas, String key, float cx, float cy, float size, int color,
                          Paint paint, RectF rect, Path path) {
        float u = size / 32f;
        canvas.save();
        canvas.translate(cx, cy);
        paint.setShader(null);
        paint.setColor(color);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);

        switch (InputSourcePolicy.normalizeIconKey(key)) {
            case InputSourcePolicy.ICON_CONSOLE:
                drawConsoleGlyph(canvas, u, paint, rect);
                break;
            case InputSourcePolicy.ICON_APPLE_TV:
                drawAppleTvGlyph(canvas, u, paint, rect);
                break;
            case InputSourcePolicy.ICON_PC:
                drawPcGlyph(canvas, u, paint, rect);
                break;
            case InputSourcePolicy.ICON_STB:
                drawStbGlyph(canvas, u, paint, rect);
                break;
            case InputSourcePolicy.ICON_CAMERA:
                drawCameraGlyph(canvas, u, paint, rect, path);
                break;
            default:
                drawHdmiGlyph(canvas, u, paint, rect, path);
                break;
        }
        paint.setStyle(Paint.Style.FILL);
        canvas.restore();
    }

    private static void drawConsoleGlyph(Canvas c, float u, Paint p, RectF r) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        r.set(-9.2f * u, -5.2f * u, 9.2f * u, 5.2f * u);
        c.drawRoundRect(r, 4.6f * u, 4.6f * u, p);
        // D-pad cross on left
        p.setStrokeWidth(1.8f * u);
        c.drawLine(-5.8f * u, 0f, -2.2f * u, 0f, p);
        c.drawLine(-4.0f * u, -1.8f * u, -4.0f * u, 1.8f * u, p);
        // Action buttons on right
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(3.2f * u, 1.0f * u, 1.25f * u, p);
        c.drawCircle(5.6f * u, -1.0f * u, 1.25f * u, p);
    }

    private static void drawAppleTvGlyph(Canvas c, float u, Paint p, RectF r) {
        // Rounded square set-top box
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.1f * u);
        r.set(-7.5f * u, -7.0f * u, 7.5f * u, 7.0f * u);
        c.drawRoundRect(r, 4.0f * u, 4.0f * u, p);
        // Inner sleek "tv" bars & status dot
        p.setStrokeWidth(1.9f * u);
        c.drawLine(-3.8f * u, -1.5f * u, 3.8f * u, -1.5f * u, p);
        c.drawLine(0f, -1.5f * u, 0f, 3.2f * u, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(4.0f * u, 3.4f * u, 1.15f * u, p);
    }

    private static void drawPcGlyph(Canvas c, float u, Paint p, RectF r) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        r.set(-8.8f * u, -6.8f * u, 8.8f * u, 3.8f * u);
        c.drawRoundRect(r, 2.2f * u, 2.2f * u, p);
        c.drawLine(0f, 3.8f * u, 0f, 7.6f * u, p);
        c.drawLine(-4.8f * u, 7.6f * u, 4.8f * u, 7.6f * u, p);
    }

    private static void drawStbGlyph(Canvas c, float u, Paint p, RectF r) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.1f * u);
        r.set(-9.2f * u, -3.6f * u, 9.2f * u, 5.2f * u);
        c.drawRoundRect(r, 2.4f * u, 2.4f * u, p);
        // Front LED and channel indicator bar
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(-5.4f * u, 0.8f * u, 1.35f * u, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(1.8f * u);
        c.drawLine(-1.2f * u, 0.8f * u, 5.6f * u, 0.8f * u, p);
        // Subtle top antenna/IR arc
        r.set(-3.2f * u, -8.2f * u, 3.2f * u, -1.8f * u);
        c.drawArc(r, 220f, 100f, false, p);
    }

    private static void drawCameraGlyph(Canvas c, float u, Paint p, RectF r, Path path) {
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        r.set(-8.8f * u, -5.2f * u, 3.0f * u, 5.2f * u);
        c.drawRoundRect(r, 2.4f * u, 2.4f * u, p);
        c.drawLine(3.2f * u, -2.0f * u, 8.8f * u, -4.6f * u, p);
        c.drawLine(8.8f * u, -4.6f * u, 8.8f * u, 4.6f * u, p);
        c.drawLine(8.8f * u, 4.6f * u, 3.2f * u, 2.0f * u, p);
        c.drawLine(3.2f * u, 2.0f * u, 3.2f * u, -2.0f * u, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(-5.4f * u, -1.8f * u, 1.3f * u, p);
    }

    private static void drawHdmiGlyph(Canvas c, float u, Paint p, RectF r, Path path) {
        // Trapezoidal HDMI port silhouette + pin bar drawn with GPU lines (zero PathCache miss)
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        c.drawLine(-8.8f * u, -4.4f * u, 8.8f * u, -4.4f * u, p);
        c.drawLine(8.8f * u, -4.4f * u, 8.8f * u, 1.2f * u, p);
        c.drawLine(8.8f * u, 1.2f * u, 6.0f * u, 4.4f * u, p);
        c.drawLine(6.0f * u, 4.4f * u, -6.0f * u, 4.4f * u, p);
        c.drawLine(-6.0f * u, 4.4f * u, -8.8f * u, 1.2f * u, p);
        c.drawLine(-8.8f * u, 1.2f * u, -8.8f * u, -4.4f * u, p);
        p.setStrokeWidth(1.9f * u);
        c.drawLine(-5.0f * u, -0.4f * u, 5.0f * u, -0.4f * u, p);
    }

    private static int mix(int a, int b, float t) {
        float k = Math.max(0f, Math.min(1f, t));
        int r = Math.round(Color.red(a) + (Color.red(b) - Color.red(a)) * k);
        int g = Math.round(Color.green(a) + (Color.green(b) - Color.green(a)) * k);
        int bl = Math.round(Color.blue(a) + (Color.blue(b) - Color.blue(a)) * k);
        return Color.rgb(r, g, bl);
    }

    private static String ellipsize(String text, float maxWidth, Paint p) {
        if (p.measureText(text) <= maxWidth) return text;
        int end = text.length();
        while (end > 0 && p.measureText(text.substring(0, end) + "…") > maxWidth) {
            end = text.offsetByCodePoints(end, -1);
        }
        return text.substring(0, end) + "…";
    }

    @Override public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
