// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.graphics.*;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/**
 * In-place floating glass grid overlay for F4 Home Folders.
 * Expands from the folder tile's screen bounds via UiMotion and traps D-pad focus until dismissed.
 */
final class FolderOverlay extends FrameLayout {
    private static final ArgbEvaluator COLORS = new ArgbEvaluator();
    private final MainActivity host;
    private final View scrim;
    private final LinearLayout panel;
    private final TextView titleView;
    private final TextView renameBtn;
    private final TextView dissolveBtn;
    private final MotionScrollView scrollView;
    private final GridLayout grid;
    private final TextView hintView;
    private final UiMotion revealMotion;

    private Tile activeFolder;
    private RectF activeAnchor;
    private boolean open;
    private float reveal;
    private Runnable onClosedRestoreFocus;
    private int lastNavKeyCode = KeyEvent.KEYCODE_DPAD_RIGHT;
    private boolean suppressFocusSound;

    FolderOverlay(MainActivity host) {
        super(host);
        this.host = host;
        setVisibility(GONE);
        setFocusable(false);
        setClipChildren(false);
        setClipToPadding(false);

        scrim = new View(host);
        scrim.setBackgroundColor(DesignTokens.FOLDER_OVERLAY_DIM);
        scrim.setAlpha(0f);
        scrim.setClickable(true);
        scrim.setFocusable(false);
        scrim.setOnClickListener(v -> close());
        addView(scrim, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        panel = new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(22), dp(18), dp(22), dp(16));
        panel.setClipChildren(false);
        panel.setClipToPadding(false);
        GradientDrawable panelBg = TvDialog.background(DesignTokens.FOLDER_OVERLAY_BG, dp(DesignTokens.RADIUS_L / 2f));
        panelBg.setStroke(Math.max(1, dp(1.2f)), DesignTokens.FOLDER_OVERLAY_STROKE);
        panel.setBackground(panelBg);

        LinearLayout header = new LinearLayout(host);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(4), 0, dp(4), dp(12));

        titleView = new TextView(host);
        titleView.setTextColor(DesignTokens.TEXT_WHITE);
        titleView.setTextSize(19f);
        titleView.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        titleView.setSingleLine(true);
        titleView.setEllipsize(TextUtils.TruncateAt.END);
        header.addView(titleView, new LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f));

        renameBtn = buildHeaderPill("重命名", v -> {
            Tile folder = activeFolder;
            if (folder == null) return;
            KeySoundPolicy.playClick(this, keySoundEnabled());
            closeImmediate();
            host.navigator.renameCard(folder);
        });
        LinearLayout.LayoutParams rLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        rLp.leftMargin = dp(8);
        header.addView(renameBtn, rLp);

        dissolveBtn = buildHeaderPill("解散", v -> {
            Tile folder = activeFolder;
            if (folder == null) return;
            KeySoundPolicy.playClick(this, keySoundEnabled());
            closeImmediate();
            host.cards.dissolveFolder(folder.id);
            host.loadApplications();
            host.toast("已解散文件夹");
        });
        LinearLayout.LayoutParams dLp = new LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        dLp.leftMargin = dp(8);
        header.addView(dissolveBtn, dLp);

        panel.addView(header, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        scrollView = new MotionScrollView(host);
        scrollView.setVerticalScrollBarEnabled(false);
        scrollView.setFadeColor(DesignTokens.FOLDER_OVERLAY_BG);

        grid = new GridLayout(host);
        grid.setPadding(dp(8), dp(10), dp(8), dp(10));
        TvFocusGuards.configureScrollViewport(scrollView, grid, dp(8), dp(10));
        scrollView.addView(grid, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        panel.addView(scrollView, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f));

        hintView = new TextView(host);
        hintView.setText("确定打开  ·  长按或菜单键移出文件夹  ·  返回关闭");
        hintView.setTextColor(DesignTokens.TEXT_SECONDARY_HINT);
        hintView.setTextSize(11f);
        hintView.setSingleLine(true);
        hintView.setEllipsize(TextUtils.TruncateAt.END);
        hintView.setPadding(dp(4), dp(8), dp(4), 0);
        panel.addView(hintView, new LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT));

        addView(panel, new LayoutParams(dp(560), dp(360)));

        revealMotion = new UiMotion(this, 0f, 28f, value -> {
            reveal = Math.max(0f, Math.min(1f, value));
            scrim.setAlpha(reveal);
            panel.setAlpha(reveal);
            float s = 0.72f + 0.28f * reveal;
            panel.setScaleX(s);
            panel.setScaleY(s);
            if (!open && reveal <= 0.002f) {
                setVisibility(GONE);
                activeFolder = null;
                if (onClosedRestoreFocus != null) {
                    Runnable r = onClosedRestoreFocus;
                    onClosedRestoreFocus = null;
                    r.run();
                }
            }
        });
    }

    private int dp(float v) {
        return Math.round(v * host.getResources().getDisplayMetrics().density);
    }

    boolean isOpen() {
        return open;
    }

    String activeFolderId() {
        return activeFolder == null ? null : activeFolder.id;
    }

    void open(Tile folder, RectF anchorRect, Runnable restoreFocus) {
        if (folder == null || !folder.isFolder()) return;
        this.activeFolder = folder;
        this.activeAnchor = anchorRect == null ? new RectF(0, 0, getWidth(), getHeight()) : new RectF(anchorRect);
        this.onClosedRestoreFocus = restoreFocus;
        this.open = true;

        ArrayList<Tile> children = new ArrayList<>(folder.folderChildren);
        int count = children.size();
        int cols = FolderModel.columnsForCount(count);
        int rows = Math.max(1, (count + cols - 1) / cols);
        titleView.setText(folder.label + " · " + count);

        int cellW = dp(176);
        int artH = Math.round(cellW * 9f / 16f);
        int cellH = artH + dp(28);
        int visibleRows = Math.min(3, rows);
        int panelW = cols * (cellW + dp(12)) + dp(56);
        int panelH = visibleRows * (cellH + dp(10)) + dp(112);

        int screenW = getWidth() > 0 ? getWidth() : host.getResources().getDisplayMetrics().widthPixels;
        int screenH = getHeight() > 0 ? getHeight() : host.getResources().getDisplayMetrics().heightPixels;
        float[] bounds = FolderModel.computeOverlayBounds(
                activeAnchor.left, activeAnchor.top, activeAnchor.right, activeAnchor.bottom,
                panelW, panelH, screenW, screenH, dp(24));

        LayoutParams lp = (LayoutParams) panel.getLayoutParams();
        lp.width = Math.round(bounds[2] - bounds[0]);
        lp.height = Math.round(bounds[3] - bounds[1]);
        lp.leftMargin = Math.round(bounds[0]);
        lp.topMargin = Math.round(bounds[1]);
        lp.gravity = Gravity.TOP | Gravity.LEFT;
        panel.setLayoutParams(lp);
        panel.setPivotX(bounds[4]);
        panel.setPivotY(bounds[5]);

        populateGrid(folder, children, cols, cellW, artH, cellH);

        setVisibility(VISIBLE);
        bringToFront();
        if (host.home != null && host.home.appearanceCache.snapFocusScale) {
            revealMotion.snap(1f);
        } else {
            revealMotion.snap(0f);
            revealMotion.to(1f);
        }
        suppressFocusSound = true;
        post(() -> {
            try {
                if (grid.getChildCount() > 0) grid.getChildAt(0).requestFocus();
                else renameBtn.requestFocus();
            } finally {
                suppressFocusSound = false;
            }
        });
    }

    void close() {
        if (!open) return;
        open = false;
        if (host.home != null && host.home.appearanceCache.snapFocusScale) {
            revealMotion.snap(0f);
        } else {
            revealMotion.to(0f);
        }
    }

    void closeImmediate() {
        open = false;
        revealMotion.snap(0f);
        setVisibility(GONE);
        activeFolder = null;
        onClosedRestoreFocus = null;
    }

    private void populateGrid(Tile folder, ArrayList<Tile> children, int cols, int cellW, int artH, int cellH) {
        grid.removeAllViews();
        grid.setColumnCount(cols);
        int n = children.size();
        int[] ids = new int[n];
        for (int i = 0; i < n; i++) ids[i] = View.generateViewId();

        renameBtn.setNextFocusLeftId(renameBtn.getId());
        renameBtn.setNextFocusRightId(dissolveBtn.getId());
        renameBtn.setNextFocusUpId(renameBtn.getId());
        renameBtn.setNextFocusDownId(n > 0 ? ids[0] : renameBtn.getId());

        dissolveBtn.setNextFocusLeftId(renameBtn.getId());
        dissolveBtn.setNextFocusRightId(dissolveBtn.getId());
        dissolveBtn.setNextFocusUpId(dissolveBtn.getId());
        dissolveBtn.setNextFocusDownId(n > 0 ? ids[Math.min(cols - 1, n - 1)] : dissolveBtn.getId());

        for (int i = 0; i < n; i++) {
            final Tile child = children.get(i);
            FolderTileView cell = new FolderTileView(child, artH);
            cell.setId(ids[i]);
            cell.setContentDescription(child.label + "，确定打开，长按移出文件夹");

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams();
            glp.width = cellW;
            glp.height = cellH;
            glp.columnSpec = GridLayout.spec(i % cols);
            glp.rowSpec = GridLayout.spec(i / cols);
            glp.setMargins(dp(5), dp(5), dp(5), dp(5));
            grid.addView(cell, glp);

            int left = FolderModel.leftNeighbor(i, cols);
            int right = FolderModel.rightNeighbor(i, n, cols);
            int up = FolderModel.upNeighbor(i, cols);
            int down = FolderModel.downNeighbor(i, n, cols);
            cell.setNextFocusLeftId(left >= 0 ? ids[left] : ids[i]);
            cell.setNextFocusRightId(right >= 0 ? ids[right] : ids[i]);
            cell.setNextFocusUpId(up >= 0 ? ids[up] : renameBtn.getId());
            cell.setNextFocusDownId(down >= 0 ? ids[down] : ids[i]);

            cell.setOnClickListener(v -> {
                KeySoundPolicy.playClick(this, keySoundEnabled());
                closeImmediate();
                host.launch(child);
            });
            cell.setOnLongClickListener(v -> {
                showChildOptions(folder, child);
                return true;
            });
            cell.setOnKeyListener((v, keyCode, event) -> {
                if (keyCode == KeyEvent.KEYCODE_MENU && event.getAction() == KeyEvent.ACTION_DOWN) {
                    showChildOptions(folder, child);
                    return true;
                }
                return false;
            });
        }
    }

    private void showChildOptions(Tile folder, Tile child) {
        String[] actions = child.kind == Tile.KIND_INPUT
                ? new String[]{"打开信号源", "移出文件夹", "单独卡片设置"}
                : new String[]{"打开应用", "移出文件夹", "单独卡片设置"};
        host.showDialog(new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("folder_item", child.id))
                .setTitle(folder.label + " · " + child.label)
                .setItems(actions, (d, which) -> {
                    if (which == 0) {
                        closeImmediate();
                        host.launch(child);
                    } else if (which == 1) {
                        closeImmediate();
                        host.cards.removeFromFolder(folder.id, child.id);
                        host.focusAfterLoad = child.id;
                        host.loadApplications();
                        host.toast("已将「" + child.label + "」移出文件夹");
                    } else {
                        closeImmediate();
                        host.navigator.cardSettings(child);
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private TextView buildHeaderPill(String text, OnClickListener onClick) {
        TextView btn = new TextView(host);
        btn.setId(View.generateViewId());
        btn.setText(text);
        btn.setTextSize(12.5f);
        btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        btn.setTextColor(DesignTokens.TEXT_PRIMARY);
        btn.setPadding(dp(12), dp(6), dp(12), dp(6));
        btn.setFocusable(true);
        btn.setFocusableInTouchMode(true);
        btn.setClickable(true);
        btn.setSoundEffectsEnabled(false);
        GradientDrawable bg = TvDialog.background(DesignTokens.DRAWER_CHIP_BG, dp(10));
        bg.setStroke(dp(1), DesignTokens.DRAWER_CHIP_STROKE);
        btn.setBackground(bg);
        UiMotion focus = new UiMotion(btn, 0f, 30f, p -> {
            bg.setColor((Integer) COLORS.evaluate(p, DesignTokens.DRAWER_CHIP_BG, DesignTokens.FOCUS_WHITE));
            bg.setStroke(dp(1), (Integer) COLORS.evaluate(p, DesignTokens.DRAWER_CHIP_STROKE, DesignTokens.FOCUS_STROKE));
            btn.setTextColor((Integer) COLORS.evaluate(p, DesignTokens.TEXT_PRIMARY, DesignTokens.FOCUS_INK));
        });
        btn.setOnFocusChangeListener((v, hasFocus) -> {
            if (host.home != null && host.home.appearanceCache.snapFocusScale) focus.snap(hasFocus ? 1f : 0f);
            else focus.to(hasFocus ? 1f : 0f);
            if (hasFocus && open && !suppressFocusSound) {
                KeySoundPolicy.playNavigation(FolderOverlay.this, keySoundEnabled(), lastNavKeyCode);
            }
        });
        btn.setOnClickListener(onClick);
        return btn;
    }

    private boolean keySoundEnabled() {
        return host.home != null && host.home.appearanceCache.keySoundEnabled;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent event) {
        if (!open) return super.dispatchKeyEvent(event);
        if (event.getKeyCode() == KeyEvent.KEYCODE_BACK) {
            if (event.getAction() == KeyEvent.ACTION_UP) close();
            return true;
        }
        if (event.getAction() == KeyEvent.ACTION_DOWN
                && KeySoundPolicy.navigationSoundForKeyCode(event.getKeyCode()) >= 0) {
            lastNavKeyCode = event.getKeyCode();
        }
        return super.dispatchKeyEvent(event);
    }

    private final class FolderTileView extends View {
        private final Tile tile;
        private final int artH;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG | Paint.DITHER_FLAG);
        private final android.text.TextPaint textPaint = new android.text.TextPaint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
        private final RectF cardRect = new RectF();
        private final RectF iconRect = new RectF();
        private final Path iconPath = new Path();
        private final Matrix matrix = new Matrix();
        private BitmapShader shader;
        private Bitmap shaderBitmap;
        private float emphasis;
        private final UiMotion focusMotion;

        FolderTileView(Tile tile, int artH) {
            super(host);
            this.tile = tile;
            this.artH = artH;
            setFocusable(true);
            setFocusableInTouchMode(true);
            setClickable(true);
            setLongClickable(true);
            setSoundEffectsEnabled(false);
            focusMotion = new UiMotion(this, 0f, 24f, v -> {
                emphasis = Math.max(0f, Math.min(1f, v));
                float scale = 1f + 0.06f * emphasis;
                setScaleX(scale);
                setScaleY(scale);
                invalidate();
            });
            setOnFocusChangeListener((v, hasFocus) -> {
                if (host.home != null && host.home.appearanceCache.snapFocusScale) focusMotion.snap(hasFocus ? 1f : 0f);
                else focusMotion.to(hasFocus ? 1f : 0f);
                if (hasFocus && open && !suppressFocusSound) {
                    KeySoundPolicy.playNavigation(FolderOverlay.this, keySoundEnabled(), lastNavKeyCode);
                }
            });
        }

        @Override protected void onDetachedFromWindow() {
            focusMotion.dispose();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            int vw = getWidth(), vh = getHeight();
            if (vw <= 0 || vh <= 0) return;
            float pad = dp(4);
            float w = Math.max(1f, vw - pad * 2f);
            float h = Math.min(artH, Math.max(1f, vh - dp(22)));
            cardRect.set(pad, pad, pad + w, pad + h);
            float rad = dp(10);

            paint.setShader(null);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(tile.tint != 0 ? tile.tint : (tile.banner ? Color.BLACK : DesignTokens.TILE_FALLBACK_BG));
            canvas.drawRoundRect(cardRect, rad, rad, paint);

            Bitmap art = tile.artwork;
            if (art != null && !art.isRecycled()) {
                if (tile.banner) {
                    if (shader == null || shaderBitmap != art) {
                        shaderBitmap = art;
                        shader = new BitmapShader(art, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP);
                    }
                    float fit = Math.max(w / art.getWidth(), h / art.getHeight());
                    matrix.setScale(fit, fit);
                    matrix.postTranslate(cardRect.centerX() - art.getWidth() * fit * 0.5f,
                            cardRect.centerY() - art.getHeight() * fit * 0.5f);
                    shader.setLocalMatrix(matrix);
                    paint.setShader(shader);
                    paint.setAlpha(255);
                    canvas.drawRoundRect(cardRect, rad, rad, paint);
                    paint.setShader(null);
                } else {
                    float side = Math.min(w, h) * 0.54f;
                    iconRect.set(cardRect.centerX() - side * 0.5f, cardRect.centerY() - side * 0.5f,
                            cardRect.centerX() + side * 0.5f, cardRect.centerY() + side * 0.5f);
                    paint.setAlpha(255);
                    canvas.drawBitmap(art, null, iconRect, paint);
                }
            } else if (tile.kind == Tile.KIND_INPUT) {
                InputIconDrawable.drawGlyph(canvas, tile.inputIcon, cardRect.centerX(), cardRect.centerY(),
                        Math.min(w, h) * 0.45f, DesignTokens.TEXT_WHITE, paint, iconRect, iconPath);
            }

            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(emphasis > 0.05f ? dp(2) : dp(1));
            paint.setColor((Integer) COLORS.evaluate(emphasis, DesignTokens.DRAWER_TILE_STROKE_REST, DesignTokens.FOCUS_STROKE));
            canvas.drawRoundRect(cardRect, rad, rad, paint);
            paint.setStyle(Paint.Style.FILL);

            if (emphasis > 0.38f && host.home != null
                    && host.home.appearanceCache.isFestiveDressActive(System.currentTimeMillis())) {
                float rawE = focusMotion != null ? focusMotion.spring.value : emphasis;
                FestiveHatRenderer.drawCardCornerHat(
                        canvas, host, cardRect.right, cardRect.top, w, h,
                        emphasis, rawE, 1f, paint, iconRect);
            }

            String label = tile.label == null ? "" : tile.label;
            textPaint.setTypeface(emphasis > 0.5f ? Typeface.DEFAULT_BOLD : Typeface.DEFAULT);
            textPaint.setTextSize(dp(11.5f));
            textPaint.setColor(emphasis > 0.5f ? DesignTokens.TEXT_WHITE : DesignTokens.TEXT_PRIMARY_DRAWER);
            CharSequence clipped = TextUtils.ellipsize(label, textPaint, Math.max(dp(20), w - dp(4)), TextUtils.TruncateAt.END);
            canvas.drawText(clipped, 0, clipped.length(), cardRect.left + dp(2), cardRect.bottom + dp(16), textPaint);
        }
    }
}
