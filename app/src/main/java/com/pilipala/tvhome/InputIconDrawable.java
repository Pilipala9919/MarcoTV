// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.*;
import android.graphics.drawable.Drawable;

/**
 * Pure Canvas vector device icons for TV input source cards, matching SettingsIconDrawable's
 * squircle gradient badge, subtle hairline stroke, and rounded-cap white line art.
 */
final class InputIconDrawable extends Drawable {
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

    /** Draws a squircle badge matching SettingsIconDrawable aesthetics. */
    static void drawBadge(Canvas canvas, String key, float cx, float cy, float side, float alpha,
                          Paint paint, RectF rect, Path path) {
        if (side <= 0f || alpha <= 0.005f) return;
        float half = side * 0.5f;
        float u = side / 32f;
        int a = Math.max(0, Math.min(255, Math.round(255f * alpha)));

        rect.set(cx - half, cy - half, cx + half, cy + half);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(rect.left, rect.top, rect.left, rect.bottom,
                topColor(key), bottomColor(key), Shader.TileMode.CLAMP));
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
        drawGlyph(canvas, key, cx, cy, side, white, paint, rect, path);
    }

    /** Renders a full 16:9 HomeView input tile with themed gradient backdrop, vector squircle icon, and label. */
    static void drawInputTile(Canvas canvas, RectF cardRect, float cardRadius, float contentZoom,
                              String key, String label, float opacity, float relDx, float relDy,
                              Paint paint, RectF scratchRect, Path scratchPath, Typeface titleFace) {
        String norm = InputSourcePolicy.normalizeIconKey(key);
        int a = Math.max(0, Math.min(255, Math.round(255f * opacity)));

        // Subtle dark slate-tinted gradient backdrop harmonized with the device icon's accent color
        int bgTop = mix(topColor(norm), 0xFF141C27, 0.58f);
        int bgBot = mix(bottomColor(norm), 0xFF0C121B, 0.72f);
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(new LinearGradient(cardRect.left, cardRect.top, cardRect.left, cardRect.bottom,
                bgTop, bgBot, Shader.TileMode.CLAMP));
        paint.setAlpha(a);
        canvas.drawRoundRect(cardRect, cardRadius, cardRadius, paint);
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
        path.reset();
        path.moveTo(3.2f * u, -2.0f * u);
        path.lineTo(8.8f * u, -4.6f * u);
        path.lineTo(8.8f * u, 4.6f * u);
        path.lineTo(3.2f * u, 2.0f * u);
        path.close();
        c.drawPath(path, p);
        p.setStyle(Paint.Style.FILL);
        c.drawCircle(-5.4f * u, -1.8f * u, 1.3f * u, p);
    }

    private static void drawHdmiGlyph(Canvas c, float u, Paint p, RectF r, Path path) {
        // Trapezoidal HDMI port silhouette + pin bar
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(2.0f * u);
        path.reset();
        path.moveTo(-8.8f * u, -4.4f * u);
        path.lineTo(8.8f * u, -4.4f * u);
        path.lineTo(8.8f * u, 1.2f * u);
        path.lineTo(6.0f * u, 4.4f * u);
        path.lineTo(-6.0f * u, 4.4f * u);
        path.lineTo(-8.8f * u, 1.2f * u);
        path.close();
        c.drawPath(path, p);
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
