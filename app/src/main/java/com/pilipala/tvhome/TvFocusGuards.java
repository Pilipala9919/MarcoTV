// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ScrollView;

/**
 * Shared Android TV focus-scale overflow and scroll-clearance guards.
 *
 * <p>Prevents the classic Android TV bug where focused buttons, rows, or cards that scale above
 * {@code 1.0f} (or draw focus strokes/halos) have their top, bottom, left, or right pixels sliced
 * off by {@link ViewGroup}'s default {@code clipChildren=true} / {@code clipToPadding=true} or by
 * hard-edged scroll viewport fades.
 */
final class TvFocusGuards {
    static final float DEFAULT_SCROLL_HORIZONTAL_BLEED_DP = 24f;

    private TvFocusGuards() {}

    static int scrollHorizontalBleedPx(float density) {
        float safeDensity = density > 0f && !Float.isNaN(density) && !Float.isInfinite(density) ? density : 1f;
        return Math.max(0, Math.round(DEFAULT_SCROLL_HORIZONTAL_BLEED_DP * safeDensity));
    }

    /**
     * Computes {@code {left, top, right, bottom}} viewport clip bounds in a vertical
     * {@link ScrollView}'s scrolled canvas space: strictly locked to
     * {@code [scrollY, scrollY + viewportHeight]} along the scroll axis so scrolled items never
     * bleed over sibling headers/footers when parent containers disable {@code clipChildren}, while
     * keeping {@code horizBleedPx} on the non-scrolling axis for focus magnification and halos.
     */
    static void computeVerticalScrollClipRect(int scrollX, int scrollY,
                                              int viewportWidth, int viewportHeight,
                                              int horizBleedPx, int[] out) {
        int safeW = Math.max(0, viewportWidth);
        int safeH = Math.max(0, viewportHeight);
        int bleed = Math.max(0, horizBleedPx);
        out[0] = scrollX - bleed;
        out[1] = scrollY;
        out[2] = scrollX + safeW + bleed;
        out[3] = scrollY + safeH;
    }

    /**
     * Exact minimum padding (in px) required on each side of a container so an item of dimension
     * {@code itemSizePx} scaling around its center up to {@code maxScale} with {@code extraRimPx}
     * stroke/halo never touches the container clip boundary.
     */
    static int requiredClearancePx(int itemSizePx, float maxScale, int extraRimPx) {
        int safeItem = Math.max(0, itemSizePx);
        float extraScale = Math.max(0f, maxScale - 1f);
        int overhang = (int) Math.ceil(safeItem * extraScale * 0.5f);
        return overhang + Math.max(0, extraRimPx) + 2;
    }

    /**
     * Smooth {@code [0, 1]} alpha multiplier for scroll-edge fade overlays so top/bottom fades
     * disappear completely when scrolled within {@code 4px} of an edge and never slice across the
     * scaled overhang of the first or last focused item.
     */
    static float edgeFadeAlpha(int remainingScrollPx, int rampPx) {
        if (remainingScrollPx <= 4) return 0f;
        int span = Math.max(1, rampPx);
        return Math.min(1f, (remainingScrollPx - 4) / (float) span);
    }

    /** Disables child and padding clipping on every supplied container so scaled focused children render intact. */
    static void allowFocusOverflow(ViewGroup... groups) {
        if (groups == null) return;
        for (ViewGroup g : groups) {
            if (g == null) continue;
            g.setClipChildren(false);
            g.setClipToPadding(false);
        }
    }

    /**
     * Configures a {@link ScrollView} and its direct content container so scrolled content stays
     * bounded within the scroll area while the top-most, bottom-most, left-most, and right-most
     * items always retain enough unclipped padding headroom for focus-scale magnification.
     */
    static void configureScrollViewport(ScrollView scroll, ViewGroup content, int minHorizPadPx, int minVertPadPx) {
        if (scroll != null) {
            scroll.setClipToPadding(false);
            scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        }
        if (content != null) {
            content.setClipChildren(false);
            content.setClipToPadding(false);
            int pl = Math.max(content.getPaddingLeft(), Math.max(0, minHorizPadPx));
            int pt = Math.max(content.getPaddingTop(), Math.max(0, minVertPadPx));
            int pr = Math.max(content.getPaddingRight(), Math.max(0, minHorizPadPx));
            int pb = Math.max(content.getPaddingBottom(), Math.max(0, minVertPadPx));
            if (pl != content.getPaddingLeft() || pt != content.getPaddingTop()
                    || pr != content.getPaddingRight() || pb != content.getPaddingBottom()) {
                content.setPadding(pl, pt, pr, pb);
            }
        }
    }
}
