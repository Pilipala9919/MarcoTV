// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/**
 * Pure geometry and attenuation policy for continuous vertical shelf scrolling and next-row preview.
 * Zero Android runtime dependencies so host-side offline checks can verify scroll continuity directly.
 */
final class HomeShelfScrollPolicy {
    private HomeShelfScrollPolicy() {}

    static final float CLIP_TOP = 285f;
    static final float CLIP_BOTTOM = 1080f;
    static final float BOTTOM_FADE_HEIGHT = 30f;
    static final float BOTTOM_FADE_TOP = CLIP_BOTTOM - BOTTOM_FADE_HEIGHT;

    static final float NEXT_ROW_PEEK_PX = 96f;
    static final float NEXT_ROW_PEEK_RATIO = NEXT_ROW_PEEK_PX / 180f;
    static final float NEXT_ROW_OPACITY = 0.45f;
    static final float ACTIVE_TITLE_LIFT = 86f;
    static final float PREVIEW_TITLE_LIFT = 28f;
    static final float MIN_VISIBLE_OPACITY = 0.004f;

    /**
     * Vertical center-to-center pitch between adjacent shelves.
     * Targets exposing ~96px of the next row's tiles at the default 180px card height while
     * enforcing safe clearance below the active row's tile label across all card heights and positions.
     */
    static float rowPitch(float shelfCenterY, float cardHeight) {
        float h = Math.max(60f, cardHeight);
        float desiredNextTop = CLIP_BOTTOM - h * NEXT_ROW_PEEK_RATIO;
        float desiredNextCenter = desiredNextTop + h * 0.5f;
        float targetPitch = desiredNextCenter - shelfCenterY;
        float minPitch = h + 120f;
        float maxPitch = Math.max(minPitch, h + 240f);
        return Math.max(minPitch, Math.min(maxPitch, targetPitch));
    }

    static float rowCenterY(float shelfCenterY, float distance, float pitch) {
        return shelfCenterY + distance * pitch;
    }

    /**
     * Continuous distance-based shelf opacity with no hard cutoff at 0.96 rows:
     * - distance == 0: 1.0 (active row)
     * - distance == +1: 0.45 (next-row preview)
     * - distance > +1: continues smooth linear attenuation
     * - distance < 0: smooth quadratic fade-out above the active row toward the top clip boundary
     */
    static float rowOpacity(float distance) {
        if (distance >= 0f) {
            if (distance <= 1f) {
                return 1f - (1f - NEXT_ROW_OPACITY) * distance;
            }
            return NEXT_ROW_OPACITY * Math.max(0f, 1f - (distance - 1f) * 0.65f);
        }
        float up = Math.max(0f, 1f + distance);
        return up * up;
    }

    /**
     * Per-row Y-based alpha attenuation across the bottom fade band [1050, 1080] (zero offscreen saveLayer).
     * Active rows and the next-row preview (top <= 1050) remain at full 1.0 so shadows are never hard-cut.
     */
    static float bottomFadeAlpha(float rowCenterY, float rowHeight) {
        float rowTop = rowCenterY - Math.max(60f, rowHeight) * 0.5f;
        if (rowTop <= BOTTOM_FADE_TOP) return 1f;
        if (rowTop >= CLIP_BOTTOM) return 0f;
        return (CLIP_BOTTOM - rowTop) / BOTTOM_FADE_HEIGHT;
    }

    static float effectiveRowOpacity(float rowCenterY, float rowHeight, float distance) {
        return rowOpacity(distance) * bottomFadeAlpha(rowCenterY, rowHeight);
    }

    /**
     * Suppresses tile labels on previewed/off-center rows (exact 0 at |distance| >= 0.6, including +1.0).
     */
    static float tileLabelAlphaScale(float distance) {
        float abs = Math.abs(distance);
        if (abs >= 0.6f) return 0f;
        return 1f - abs / 0.6f;
    }

    /**
     * Smoothly attenuates expensive Gaussian shadow bitmaps away from the active row
     * (1.0 at distance == 0, exact 0.0 at |distance| >= 0.65 including the bottom +1.0 preview row)
     * so horizontal focus motion never pays double blurred-shadow GPU fill cost.
     */
    static float tileShadowAlphaScale(float distance) {
        float abs = Math.abs(distance);
        if (abs >= 0.65f) return 0f;
        return 1f - abs / 0.65f;
    }

    /**
     * Smoothly attenuates decorative glass sheen, specular rim, and 3D depth slabs away from the
     * active row (1.0 at distance == 0, exact 0.0 at |distance| >= 0.70 including the +1.0 preview row).
     */
    static float tileDetailAlphaScale(float distance) {
        float abs = Math.abs(distance);
        if (abs >= 0.70f) return 0f;
        return 1f - abs / 0.70f;
    }

    /**
     * Smoothly tightens row heading lift from 86px (active row with zoomed/lifted focused tile)
     * to 28px (unfocused next-row preview) so the preview heading stays clear of the active tile label
     * while leaving ~96px of next-row tile preview visible at the bottom edge.
     */
    static float titleLift(float distance) {
        float t = Math.max(0f, Math.min(1f, distance));
        return ACTIVE_TITLE_LIFT + (PREVIEW_TITLE_LIFT - ACTIVE_TITLE_LIFT) * t;
    }

    static float visualTop(float rowCenterY, float rowHeight, float distance) {
        return rowCenterY - rowHeight * 0.5f - titleLift(distance) - 24f;
    }

    static float visualBottom(float rowCenterY, float rowHeight) {
        return rowCenterY + rowHeight * 0.5f + 96f;
    }

    static boolean isRowVisible(float rowCenterY, float rowHeight, float distance) {
        if (effectiveRowOpacity(rowCenterY, rowHeight, distance) <= MIN_VISIBLE_OPACITY) return false;
        return visualBottom(rowCenterY, rowHeight) > CLIP_TOP
                && visualTop(rowCenterY, rowHeight, distance) < CLIP_BOTTOM;
    }

    /** Pixels of the next row's tile height visible above CLIP_BOTTOM at distance == +1. */
    static float exposedNextRowPx(float shelfCenterY, float cardHeight) {
        float h = Math.max(60f, cardHeight);
        float pitch = rowPitch(shelfCenterY, h);
        float nextTop = rowCenterY(shelfCenterY, 1f, pitch) - h * 0.5f;
        return Math.max(0f, Math.min(h, CLIP_BOTTOM - nextTop));
    }

    /** Fraction of the next row's tile height visible above CLIP_BOTTOM at distance == +1. */
    static float exposedNextRowRatio(float shelfCenterY, float cardHeight) {
        float h = Math.max(60f, cardHeight);
        return exposedNextRowPx(shelfCenterY, h) / h;
    }
}
