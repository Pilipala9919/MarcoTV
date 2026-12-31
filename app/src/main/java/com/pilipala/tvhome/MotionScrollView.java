// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;
import android.widget.ScrollView;

/**
 * D-pad focus scrolls retarget smoothly from the current position without fighting
 * double-scroll callbacks, while keeping scale-safe unclipped breathing room at every edge.
 */
final class MotionScrollView extends ScrollView {
    private final UiMotion motion;
    private final boolean fadeEdges;
    private final Paint edgePaint = new Paint();
    private final Rect paddedFocusRect = new Rect();
    private final int[] viewportClip = new int[4];
    private int fadeHeight;
    private int fadeColor = 0xFF171B23;
    private LinearGradient topFade, bottomFade;
    private Runnable scrollListener;

    MotionScrollView(Context context) {
        this(context, 28, true);
    }

    MotionScrollView(Context context, float frequency, boolean fadeEdges) {
        super(context);
        this.fadeEdges = fadeEdges;
        setSmoothScrollingEnabled(false);
        setClipToPadding(false);
        setOverScrollMode(OVER_SCROLL_NEVER);
        motion = new UiMotion(this, 0, frequency, v -> scrollTo(0, Math.round(v)));
    }

    void setScrollListener(Runnable listener) {
        scrollListener = listener;
    }

    @Override protected void onScrollChanged(int l, int t, int oldl, int oldt) {
        super.onScrollChanged(l, t, oldl, oldt);
        if (scrollListener != null && t != oldt) scrollListener.run();
    }

    void setFadeColor(int color) {
        if (fadeColor != color) {
            fadeColor = color;
            fadeHeight = -1;
            invalidate();
        }
    }

    void snapTop() {
        motion.snap(0);
        scrollTo(0, 0);
    }

    private void follow(int before, int target) {
        if (before == target) return;
        scrollTo(0, before);
        if (Math.abs(motion.spring.value - before) > 1) motion.snap(before);
        motion.to(target);
    }

    @Override protected int computeScrollDeltaToGetChildRectOnScreen(Rect rect) {
        if (rect == null) return 0;
        int margin = Math.round(18f * getResources().getDisplayMetrics().density);
        paddedFocusRect.set(rect.left, rect.top - margin, rect.right, rect.bottom + margin);
        return super.computeScrollDeltaToGetChildRectOnScreen(paddedFocusRect);
    }

    @Override public void requestChildFocus(View child, View focused) {
        int before = getScrollY();
        super.requestChildFocus(child, focused);
        if (isLaidOut()) follow(before, getScrollY());
    }

    @Override public boolean requestChildRectangleOnScreen(View child, Rect rectangle, boolean immediate) {
        int before = getScrollY();
        boolean changed = super.requestChildRectangleOnScreen(child, rectangle, true);
        int target = getScrollY();
        if (changed && !immediate && isLaidOut()) {
            follow(before, target);
        } else if (changed) {
            motion.snap(target);
        }
        return changed;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) motion.cancel();
        return super.onTouchEvent(event);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        int w = getWidth(), h = getHeight(), x = getScrollX(), y = getScrollY();
        float density = getResources().getDisplayMetrics().density;
        // Parent containers disable clipChildren for focus scale overflow, which also disables
        // ScrollView's RenderNode clipToBounds; enforce vertical viewport bounds explicitly here.
        int horizBleedPx = TvFocusGuards.scrollHorizontalBleedPx(density);
        TvFocusGuards.computeVerticalScrollClipRect(x, y, w, h, horizBleedPx, viewportClip);
        int clipSave = canvas.save();
        try {
            canvas.clipRect(viewportClip[0], viewportClip[1], viewportClip[2], viewportClip[3]);
            super.dispatchDraw(canvas);
        } finally {
            canvas.restoreToCount(clipSave);
        }
        if (!fadeEdges || getChildCount() == 0 || h <= 0 || w <= 0) return;
        float fade = 14f * density;
        int rampPx = Math.max(8, Math.round(18f * density));
        if (fadeHeight != h) {
            fadeHeight = h;
            int opaque = (fadeColor & 0x00FFFFFF) | 0xFF000000;
            int transparent = fadeColor & 0x00FFFFFF;
            topFade = new LinearGradient(0, 0, 0, fade, opaque, transparent, Shader.TileMode.CLAMP);
            bottomFade = new LinearGradient(0, h - fade, 0, h, transparent, opaque, Shader.TileMode.CLAMP);
        }
        int maxScroll = Math.max(0, getChildAt(0).getBottom() + getPaddingBottom() - h);
        float topAlpha = TvFocusGuards.edgeFadeAlpha(y, rampPx);
        float botAlpha = TvFocusGuards.edgeFadeAlpha(maxScroll - y, rampPx);
        if (topAlpha <= 0.005f && botAlpha <= 0.005f) return;

        int save = canvas.save();
        canvas.translate(x, y);
        if (topAlpha > 0.005f) {
            edgePaint.setShader(topFade);
            edgePaint.setAlpha(Math.round(255f * topAlpha));
            canvas.drawRect(0, 0, w, fade, edgePaint);
        }
        if (botAlpha > 0.005f) {
            edgePaint.setShader(bottomFade);
            edgePaint.setAlpha(Math.round(255f * botAlpha));
            canvas.drawRect(0, h - fade, w, h, edgePaint);
        }
        edgePaint.setAlpha(255);
        edgePaint.setShader(null);
        canvas.restoreToCount(save);
    }
}
