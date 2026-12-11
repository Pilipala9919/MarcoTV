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
        if (pixels == null || width <= 0 || height <= 0 || pixels.length < width * height) {
            return FALLBACK_DOMINANT;
        }
        float[] weights = new float[BUCKET_COUNT];
        float[] sumR = new float[BUCKET_COUNT];
        float[] sumG = new float[BUCKET_COUNT];
        float[] sumB = new float[BUCKET_COUNT];
        float[] hsl = new float[3];
        int grayCount = 0;
        long grayR = 0, grayG = 0, grayB = 0;

        int gridW = width == SAMPLE_SIZE ? width : SAMPLE_SIZE;
        int gridH = height == SAMPLE_SIZE ? height : SAMPLE_SIZE;
        for (int sy = 0; sy < gridH; sy++) {
            int y = (height == gridH) ? sy : Math.min(height - 1, (int) ((sy + 0.5f) * height / gridH));
            int rowOffset = y * width;
            for (int sx = 0; sx < gridW; sx++) {
                int x = (width == gridW) ? sx : Math.min(width - 1, (int) ((sx + 0.5f) * width / gridW));
                int argb = pixels[rowOffset + x];
                int alpha = (argb >>> 24) & 0xFF;
                if (alpha < 128) continue;

                rgbToHsl(argb, hsl);
                float h = hsl[0];
                float s = hsl[1];
                float l = hsl[2];
                if (l > 0.90f || l < 0.10f) continue;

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
