// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.RectF;
import java.io.InputStream;

/**
 * Shared zero-allocation renderer for the Pixar-style 3D plush Santa hat perched on app, folder,
 * and input cards across {@link HomeView} and {@link AllAppsDrawer}.
 *
 * <p>Decodes {@code assets/christmas/santa_hat.webp} lazily once per process (isolated from
 * {@link ArtworkCache} so switching dates or modes never invalidates or pollutes synthesized tile
 * caches) and draws a soft contact shadow + spring-wiggled hat in two hardware bitmap blits.
 */
final class FestiveHatRenderer {
    private static final String ASSET_PATH = "christmas/santa_hat.webp";
    private static final float BASE_CORNER_TILT_DEG = 15f;
    private static final Object LOCK = new Object();
    private static final ColorFilter CONTACT_SHADOW_FILTER =
            new PorterDuffColorFilter(0xFF06080E, PorterDuff.Mode.SRC_IN);

    private static volatile Bitmap cachedHat;
    private static volatile boolean decodeAttempted;

    private FestiveHatRenderer() {}

    static Bitmap getHatBitmap(Context context) {
        Bitmap existing = cachedHat;
        if (existing != null && !existing.isRecycled()) {
            return existing;
        }
        if (decodeAttempted || context == null) {
            return null;
        }
        synchronized (LOCK) {
            if (cachedHat != null && !cachedHat.isRecycled()) {
                return cachedHat;
            }
            if (decodeAttempted) {
                return null;
            }
            decodeAttempted = true;
            try (InputStream in = context.getAssets().open(ASSET_PATH)) {
                BitmapFactory.Options opts = new BitmapFactory.Options();
                opts.inScaled = false;
                opts.inPreferredConfig = Bitmap.Config.ARGB_8888;
                Bitmap decoded = BitmapFactory.decodeStream(in, null, opts);
                if (decoded != null) {
                    decoded.setHasMipMap(true);
                    cachedHat = decoded;
                }
            } catch (Throwable ignored) {
                cachedHat = null;
            }
            return cachedHat;
        }
    }

    /**
     * Draws the focus-following 3D plush Santa hat straddling the focused card's top-right corner
     * ({@code cardRight}, {@code cardTop}), gently landing and tilting with
     * {@link FestiveDressPolicy#hatWiggleDegrees(float, float)}. Unfocused cards skip drawing.
     */
    static void drawCardCornerHat(Canvas canvas, Context context,
                                  float cardRight, float cardTop,
                                  float cardWidth, float cardHeight,
                                  float clampedEmphasis, float rawEmphasis,
                                  float opacity, Paint paint, RectF scratchDst) {
        float focusAlpha = FestiveDressPolicy.focusHatOpacity(clampedEmphasis);
        float clampedAlpha = Math.max(0f, Math.min(1f, opacity)) * focusAlpha;
        if (canvas == null || paint == null || scratchDst == null || clampedAlpha <= 0.01f) {
            return;
        }
        Bitmap hat = getHatBitmap(context);
        if (hat == null || hat.isRecycled()) {
            return;
        }
        float hatW = FestiveDressPolicy.cardHatWidth(cardWidth, cardHeight);
        if (hatW <= 4f) {
            return;
        }
        float hatH = hatW * (hat.getHeight() / (float) Math.max(1, hat.getWidth()));
        float wiggleDeg = FestiveDressPolicy.hatWiggleDegrees(clampedEmphasis, rawEmphasis);
        float dropOffsetY = FestiveDressPolicy.focusHatDropOffsetPx(clampedEmphasis, rawEmphasis, hatH);

        // Pivot right on the card's top-right corner shoulder so wiggle rotates around the fur cuff
        float pivotX = cardRight - hatW * 0.14f;
        float pivotY = cardTop + hatH * 0.12f + dropOffsetY;
        float left = -hatW * 0.44f;
        float top = -hatH * 0.62f;

        ColorFilter prevFilter = paint.getColorFilter();
        int prevAlpha = paint.getAlpha();

        int save = canvas.save();
        canvas.translate(pivotX, pivotY);
        canvas.rotate(BASE_CORNER_TILT_DEG + wiggleDeg);

        // 1. Soft contact shadow onto the card's top-right corner (strengthens as hat lands)
        int shadowAlpha = Math.round(74f * clampedAlpha * focusAlpha);
        if (shadowAlpha > 2) {
            float shadowDx = hatW * 0.012f;
            float shadowDy = hatH * 0.042f;
            scratchDst.set(left + shadowDx, top + shadowDy, left + hatW + shadowDx, top + hatH + shadowDy);
            paint.setColorFilter(CONTACT_SHADOW_FILTER);
            paint.setAlpha(shadowAlpha);
            canvas.drawBitmap(hat, null, scratchDst, paint);
        }

        // 2. Crisp 3D velvet & sherpa-fur Santa hat
        scratchDst.set(left, top, left + hatW, top + hatH);
        paint.setColorFilter(null);
        paint.setAlpha(Math.round(255f * clampedAlpha));
        canvas.drawBitmap(hat, null, scratchDst, paint);

        canvas.restoreToCount(save);
        paint.setColorFilter(prevFilter);
        paint.setAlpha(prevAlpha);
    }
}
