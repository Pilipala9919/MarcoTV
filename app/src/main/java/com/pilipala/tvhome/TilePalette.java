// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Pure API-14 dominant color extraction, vertical gradient synthesis, and WCAG contrast ink
 * selection shared between Marco TV's TileComposer and Marco TV Lite.
 *
 * <p>Zero Android framework dependencies so host-side JVM tests and API 14 Lite builds compile
 * this class directly.
 */
final class TilePalette {
    static final int SAMPLE_SIZE = 24;
    static final int FALLBACK_DOMINANT = 0xFF253244;
    static final int TRANSPARENT_DARK_GLYPH_DOMINANT = 0xFFD8E0EC;
    static final int LIGHT_INK = 0xFFFFFFFF;
    static final int DARK_INK = 0xFF141A24;
    static final float GRADIENT_TOP_DELTA = 0.08f;
    static final float GRADIENT_BOTTOM_DELTA = -0.10f;

    private static final int HUE_BINS = 24;
    private static final int LIGHTNESS_BANDS = 3;
    private static final int BUCKET_COUNT = HUE_BINS * LIGHTNESS_BANDS;

    private TilePalette() {}

    /** Converts ARGB to HSL: outHsl[0] = hue [0,360), outHsl[1] = sat [0,1], outHsl[2] = light [0,1]. */
    static void rgbToHsl(int argb, float[] outHsl) {
        float r = ((argb >>> 16) & 0xFF) / 255f;
        float g = ((argb >>> 8) & 0xFF) / 255f;
        float b = (argb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b));
        float min = Math.min(r, Math.min(g, b));
        float d = max - min;
        float l = (max + min) * 0.5f;
        float h;
        float s;
        if (d <= 1e-6f) {
            h = 0f;
            s = 0f;
        } else {
            s = d / Math.max(1e-6f, 1f - Math.abs(2f * l - 1f));
            if (max == r) {
                h = ((g - b) / d) % 6f;
            } else if (max == g) {
                h = (b - r) / d + 2f;
            } else {
                h = (r - g) / d + 4f;
            }
            h *= 60f;
            if (h < 0f) h += 360f;
            if (h >= 360f) h -= 360f;
        }
        outHsl[0] = h;
        outHsl[1] = clamp01(s);
        outHsl[2] = clamp01(l);
    }

    /** Converts HSL (hue [0,360), sat [0,1], light [0,1]) to an opaque ARGB color. */
    static int hslToArgb(float hue, float sat, float light) {
        float h = hue % 360f;
        if (h < 0f) h += 360f;
        float s = clamp01(sat);
        float l = clamp01(light);
        float c = (1f - Math.abs(2f * l - 1f)) * s;
        float x = c * (1f - Math.abs(((h / 60f) % 2f) - 1f));
        float m = l - c * 0.5f;
        float r1, g1, b1;
        if (h < 60f) {
            r1 = c; g1 = x; b1 = 0f;
        } else if (h < 120f) {
            r1 = x; g1 = c; b1 = 0f;
        } else if (h < 180f) {
            r1 = 0f; g1 = c; b1 = x;
        } else if (h < 240f) {
            r1 = 0f; g1 = x; b1 = c;
        } else if (h < 300f) {
            r1 = x; g1 = 0f; b1 = c;
        } else {
            r1 = c; g1 = 0f; b1 = x;
        }
        int r = clampByte(Math.round((r1 + m) * 255f));
        int g = clampByte(Math.round((g1 + m) * 255f));
        int b = clampByte(Math.round((b1 + m) * 255f));
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }

    /**
     * Extracts the dominant brand color by sampling on a 24x24 grid, skipping transparent pixels
     * and near-white/near-black pixels, and taking the HSL saturation-weighted mode bucket.
     */
    static int extractDominantColor(int[] pixels, int width, int height) {
        if (pixels == null || width <= 0 || height <= 0 || (long) pixels.length < (long) width * (long) height) {
            return FALLBACK_DOMINANT;
        }
        float[] weights = new float[BUCKET_COUNT];
        float[] sumR = new float[BUCKET_COUNT];
        float[] sumG = new float[BUCKET_COUNT];
        float[] sumB = new float[BUCKET_COUNT];
        float[] hsl = new float[3];
        int grayCount = 0;
        long grayR = 0, grayG = 0, grayB = 0;
        int transparentCount = 0;
        int opaqueDarkCount = 0;
        int opaqueBrightCount = 0;

        int gridW = width == SAMPLE_SIZE ? width : SAMPLE_SIZE;
        int gridH = height == SAMPLE_SIZE ? height : SAMPLE_SIZE;
        for (int sy = 0; sy < gridH; sy++) {
            int y = (height == gridH) ? sy : Math.min(height - 1, (int) ((sy + 0.5f) * height / gridH));
            int rowOffset = y * width;
            for (int sx = 0; sx < gridW; sx++) {
                int x = (width == gridW) ? sx : Math.min(width - 1, (int) ((sx + 0.5f) * width / gridW));
                int argb = pixels[rowOffset + x];
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha < 128) {
                    transparentCount++;
                    continue;
                }

                rgbToHsl(argb, hsl);
                float h = hsl[0];
                float s = hsl[1];
                float l = hsl[2];
                if (l > 0.90f) {
                    opaqueBrightCount++;
                    continue;
                }
                if (l < 0.10f) {
                    opaqueDarkCount++;
                    continue;
                }

                int r = (argb >>> 16) & 0xFF;
                int g = (argb >>> 8) & 0xFF;
                int b = argb & 0xFF;
                if (s >= 0.12f) {
                    int hueBin = ((int) (h / (360f / HUE_BINS))) % HUE_BINS;
                    if (hueBin < 0) hueBin += HUE_BINS;
                    int lightBand = l < 0.36f ? 0 : (l <= 0.68f ? 1 : 2);
                    int idx = hueBin * LIGHTNESS_BANDS + lightBand;
                    float weight = 0.20f + s * s * 2.5f;
                    weights[idx] += weight;
                    sumR[idx] += r * weight;
                    sumG[idx] += g * weight;
                    sumB[idx] += b * weight;
                } else {
                    grayCount++;
                    grayR += r;
                    grayG += g;
                    grayB += b;
                }
            }
        }

        int bestIdx = -1;
        float bestWeight = 0f;
        for (int i = 0; i < BUCKET_COUNT; i++) {
            if (weights[i] > bestWeight) {
                bestWeight = weights[i];
                bestIdx = i;
            }
        }
        if (bestIdx >= 0 && bestWeight > 0f) {
            int r = clampByte(Math.round(sumR[bestIdx] / bestWeight));
            int g = clampByte(Math.round(sumG[bestIdx] / bestWeight));
            int b = clampByte(Math.round(sumB[bestIdx] / bestWeight));
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        if (grayCount > 0) {
            int r = clampByte((int) Math.round(grayR / (double) grayCount));
            int g = clampByte((int) Math.round(grayG / (double) grayCount));
            int b = clampByte((int) Math.round(grayB / (double) grayCount));
            return 0xFF000000 | (r << 16) | (g << 8) | b;
        }
        int totalSampled = gridW * gridH;
        if (transparentCount >= totalSampled / 4 && opaqueDarkCount > 0 && opaqueBrightCount == 0) {
            return TRANSPARENT_DARK_GLYPH_DOMINANT;
        }
        return FALLBACK_DOMINANT;
    }

    /** Returns {topColor (+8% lightness), bottomColor (-10% lightness)} for vertical tile fill. */
    static int[] gradientColors(int dominantColor) {
        float[] hsl = new float[3];
        rgbToHsl(dominantColor, hsl);
        int top = hslToArgb(hsl[0], hsl[1], clamp01(hsl[2] + GRADIENT_TOP_DELTA));
        int bottom = hslToArgb(hsl[0], hsl[1], clamp01(hsl[2] + GRADIENT_BOTTOM_DELTA));
        return new int[]{top, bottom};
    }

    /**
     * Detects whether an icon bitmap has a uniform opaque outer backdrop plate (e.g. a white square
     * icon like 小爱同学 or a solid colored rounded-square plate like 电视管家/天气).
     *
     * <p>Samples an inset perimeter ring inside the icon's opaque bounding box (avoiding rounded
     * corner transparency). Returns the opaque ARGB backdrop color when >= 72% of sampled perimeter
     * pixels are opaque and >= 68% agree within a tight RGB cluster; returns 0 otherwise so
     * free-floating transparent logos fall back to {@link #extractDominantColor}.
     */
    static int extractEdgeBackdropColor(int[] pixels, int width, int height) {
        if (pixels == null || width < 6 || height < 6 || (long) pixels.length < (long) width * (long) height) {
            return 0;
        }
        int minX = width, maxX = -1, minY = height, maxY = -1;
        int totalOpaque = 0;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                if (((pixels[row + x] >>> 24) & 0xFF) >= 200) {
                    totalOpaque++;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int boxW = maxX - minX + 1;
        int boxH = maxY - minY + 1;
        if (boxW < 6 || boxH < 6) return 0;
        // Require square/rounded-square/squircle plate geometry (circles are ~0.785, floating glyphs lower).
        if (totalOpaque < (boxW * boxH) * 0.85f) return 0;

        int inset = Math.max(1, Math.min(boxW, boxH) / 10);
        int x0 = minX + inset;
        int x1 = maxX - inset;
        int y0 = minY + inset;
        int y1 = maxY - inset;
        if (x1 - x0 < 3 || y1 - y0 < 3) return 0;

        int cornerSkipX = Math.max(1, (x1 - x0) / 5);
        int cornerSkipY = Math.max(1, (y1 - y0) / 5);

        int maxSamples = 2 * (x1 - x0 + 1) + 2 * (y1 - y0 + 1);
        int[] samples = new int[maxSamples];
        int totalRing = 0;
        int opaqueCount = 0;

        // Top & bottom edges (skipping outer rounded corners)
        for (int x = x0 + cornerSkipX; x <= x1 - cornerSkipX; x++) {
            totalRing += 2;
            int topPx = pixels[y0 * width + x];
            if (((topPx >>> 24) & 0xFF) >= 220) samples[opaqueCount++] = topPx;
            int botPx = pixels[y1 * width + x];
            if (((botPx >>> 24) & 0xFF) >= 220) samples[opaqueCount++] = botPx;
        }
        // Left & right edges (skipping outer rounded corners)
        for (int y = y0 + cornerSkipY; y <= y1 - cornerSkipY; y++) {
            totalRing += 2;
            int leftPx = pixels[y * width + x0];
            if (((leftPx >>> 24) & 0xFF) >= 220) samples[opaqueCount++] = leftPx;
            int rightPx = pixels[y * width + x1];
            if (((rightPx >>> 24) & 0xFF) >= 220) samples[opaqueCount++] = rightPx;
        }
        if (totalRing == 0 || opaqueCount < 8) return 0;
        if (opaqueCount < totalRing * 0.72f) return 0;

        // Find dominant tight RGB cluster among perimeter samples (quantized 16-step bins)
        int bestCount = 0;
        int bestSeed = samples[0];
        for (int i = 0; i < opaqueCount; i++) {
            int seed = samples[i];
            int sr = (seed >>> 16) & 0xFF;
            int sg = (seed >>> 8) & 0xFF;
            int sb = seed & 0xFF;
            int count = 0;
            for (int j = 0; j < opaqueCount; j++) {
                int p = samples[j];
                int dr = ((p >>> 16) & 0xFF) - sr;
                int dg = ((p >>> 8) & 0xFF) - sg;
                int db = (p & 0xFF) - sb;
                if (dr * dr + dg * dg + db * db <= 32 * 32) count++;
            }
            if (count > bestCount) {
                bestCount = count;
                bestSeed = seed;
            }
        }
        if (bestCount < opaqueCount * 0.68f) return 0;

        int sr = (bestSeed >>> 16) & 0xFF;
        int sg = (bestSeed >>> 8) & 0xFF;
        int sb = bestSeed & 0xFF;
        long sumR = 0, sumG = 0, sumB = 0;
        int matchCount = 0;
        for (int i = 0; i < opaqueCount; i++) {
            int p = samples[i];
            int r = (p >>> 16) & 0xFF;
            int g = (p >>> 8) & 0xFF;
            int b = p & 0xFF;
            int dr = r - sr, dg = g - sg, db = b - sb;
            if (dr * dr + dg * dg + db * db <= 32 * 32) {
                sumR += r;
                sumG += g;
                sumB += b;
                matchCount++;
            }
        }
        if (matchCount <= 0) return 0;
        int ar = clampByte((int) Math.round(sumR / (double) matchCount));
        int ag = clampByte((int) Math.round(sumG / (double) matchCount));
        int ab = clampByte((int) Math.round(sumB / (double) matchCount));
        return 0xFF000000 | (ar << 16) | (ag << 8) | ab;
    }

    /**
     * Gentle 3-stop vertical gradient {top, mid(=exact edgeColor), bottom} for seamless icon-plate
     * extension so the icon's outer background melts invisibly into the full 16:9 card.
     */
    static int[] seamlessGradientColors(int edgeColor) {
        float[] hsl = new float[3];
        rgbToHsl(edgeColor, hsl);
        int mid = 0xFF000000 | (edgeColor & 0x00FFFFFF);
        if (hsl[2] >= 0.90f) {
            // Near-white / white plate (e.g. 小爱同学): crisp white top/mid + whisper-soft cool pearl bottom
            int top = hslToArgb(hsl[0], hsl[1] * 0.5f, clamp01(hsl[2] + 0.01f));
            int bottom = hslToArgb(210f, 0.14f, Math.max(0.88f, hsl[2] - 0.055f));
            return new int[]{top, mid, bottom};
        }
        int top = hslToArgb(hsl[0], hsl[1], clamp01(hsl[2] + 0.035f));
        int bottom = hslToArgb(hsl[0], hsl[1], clamp01(hsl[2] - 0.05f));
        return new int[]{top, mid, bottom};
    }

    /** Exact WCAG 2.1 linearized relative luminance in [0, 1]. */
    static float wcagLuminance(int argb) {
        float r = linearize(((argb >>> 16) & 0xFF) / 255f);
        float g = linearize(((argb >>> 8) & 0xFF) / 255f);
        float b = linearize((argb & 0xFF) / 255f);
        return 0.2126f * r + 0.7152f * g + 0.0722f * b;
    }

    static float contrastRatio(int colorA, int colorB) {
        float la = wcagLuminance(colorA);
        float lb = wcagLuminance(colorB);
        float lighter = Math.max(la, lb);
        float darker = Math.min(la, lb);
        return (lighter + 0.05f) / (darker + 0.05f);
    }

    /** Chooses white or dark ink based on higher WCAG contrast ratio. */
    static int selectTextColor(int backgroundColor) {
        return selectTextColor(backgroundColor, backgroundColor);
    }

    /** Chooses white or dark ink maximizing the worst-case contrast across a vertical gradient. */
    static int selectTextColor(int topColor, int bottomColor) {
        float lightMin = Math.min(contrastRatio(topColor, LIGHT_INK), contrastRatio(bottomColor, LIGHT_INK));
        float darkMin = Math.min(contrastRatio(topColor, DARK_INK), contrastRatio(bottomColor, DARK_INK));
        return darkMin > lightMin ? DARK_INK : LIGHT_INK;
    }

    static boolean isDarkInk(int inkColor) {
        return inkColor == DARK_INK;
    }

    /**
     * True only when a declared {@code android:banner} drawable has a genuine wide TV aspect ratio
     * (>= 1.35:1). Sideloaded mobile/anime APKs frequently point {@code android:banner} at their
     * 1:1 square launcher icon, which must be synthesized via TileComposer instead of stretched.
     */
    static boolean isWideBannerAspect(int width, int height) {
        return width > 0 && height > 0 && (width / (float) height) >= 1.35f;
    }

    /**
     * Returns true when a non-seamless icon bitmap fills a sharp-cornered opaque square/rectangle
     * (e.g. full-bleed multi-colored anime character art) so TileComposer should apply a squircle
     * rounded-rect mask instead of floating raw 90-degree corners over the card gradient.
     */
    static boolean shouldRoundBoxIcon(int[] pixels, int width, int height) {
        if (pixels == null || width < 8 || height < 8 || (long) pixels.length < (long) width * (long) height) {
            return false;
        }
        int minX = width, maxX = -1, minY = height, maxY = -1;
        int opaque = 0;
        for (int y = 0; y < height; y++) {
            int row = y * width;
            for (int x = 0; x < width; x++) {
                if (((pixels[row + x] >>> 24) & 0xFF) >= 180) {
                    opaque++;
                    if (x < minX) minX = x;
                    if (x > maxX) maxX = x;
                    if (y < minY) minY = y;
                    if (y > maxY) maxY = y;
                }
            }
        }
        int boxW = maxX - minX + 1;
        int boxH = maxY - minY + 1;
        if (boxW < 8 || boxH < 8) return false;
        float fill = opaque / (float) (boxW * boxH);
        if (fill < 0.88f) return false;
        // Check 4 inner-corner pixels (inset by ~4% of box size); already-rounded icons are transparent there.
        int insetX = Math.max(1, boxW / 24);
        int insetY = Math.max(1, boxH / 24);
        int c0 = (pixels[(minY + insetY) * width + (minX + insetX)] >>> 24) & 0xFF;
        int c1 = (pixels[(minY + insetY) * width + (maxX - insetX)] >>> 24) & 0xFF;
        int c2 = (pixels[(maxY - insetY) * width + (minX + insetX)] >>> 24) & 0xFF;
        int c3 = (pixels[(maxY - insetY) * width + (maxX - insetX)] >>> 24) & 0xFF;
        int sharpCorners = (c0 >= 180 ? 1 : 0) + (c1 >= 180 ? 1 : 0) + (c2 >= 180 ? 1 : 0) + (c3 >= 180 ? 1 : 0);
        return sharpCorners >= 3;
    }

    private static float linearize(float channel) {
        if (channel <= 0.03928f) return channel / 12.92f;
        return (float) Math.pow((channel + 0.055f) / 1.055f, 2.4);
    }

    private static float clamp01(float v) {
        return Math.max(0f, Math.min(1f, v));
    }

    private static int clampByte(int v) {
        return Math.max(0, Math.min(255, v));
    }
}
