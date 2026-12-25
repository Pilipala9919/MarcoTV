// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** TV-remote-first 4-digit PIN parental lock manager and launch guard. */
final class AppLockPanel {
    private static final ArgbEvaluator COLORS = new ArgbEvaluator();
    private final MainActivity host;
    private final SharedPreferences prefs;

    private interface PinSubmission {
        /** Return null to accept and dismiss, or a non-empty error string to shake/reset input. */
        String onPinCompleted(String pin);
    }

    private interface CharInput {
        void accept(char ch);
    }

    AppLockPanel(MainActivity host) {
        this.host = host;
        this.prefs = host.getSharedPreferences(AppLockPolicy.PREFS_NAME, Context.MODE_PRIVATE);
    }

    boolean isPinConfigured() {
        return AppLockPolicy.isPinConfigured(
                prefs.getString(AppLockPolicy.KEY_SALT, ""),
                prefs.getString(AppLockPolicy.KEY_HASH, ""));
    }

    int mode() {
        return AppLockPolicy.clampMode(prefs.getInt(AppLockPolicy.KEY_MODE, AppLockPolicy.MODE_OFF));
    }

    Set<String> lockedIds() {
        Set<String> raw = prefs.getStringSet(AppLockPolicy.KEY_LOCKED_IDS, null);
        return raw == null ? new LinkedHashSet<>() : new LinkedHashSet<>(raw);
    }

    boolean isLockedId(String targetId) {
        return targetId != null && lockedIds().contains(targetId);
    }

    boolean requiresPinForLaunch(String targetId, boolean isFolder) {
        return AppLockPolicy.shouldLockLaunch(mode(), isPinConfigured(), lockedIds(), targetId, isFolder);
    }

    String settingsSummary() {
        return AppLockPolicy.modeSummary(mode(), isPinConfigured(), lockedIds().size());
    }

    void removeUninstalled(String pkg) {
        if (pkg == null || pkg.isEmpty()) return;
        Set<String> current = lockedIds();
        if (current.remove(pkg)) {
            prefs.edit().putStringSet(AppLockPolicy.KEY_LOCKED_IDS, current).apply();
        }
    }

    void guardLaunch(final String targetId, final String label, final boolean isFolder, final Runnable onAuthorized) {
        if (!requiresPinForLaunch(targetId, isFolder)) {
            onAuthorized.run();
            return;
        }
        String name = (label == null || label.trim().isEmpty()) ? "此应用" : label.trim();
        promptPin("app_lock_verify_launch", "家长密码确认",
                "打开「" + name + "」需要输入 4 位数字密码",
                pin -> {
                    if (!verify(pin)) {
                        return "密码错误，请重新输入";
                    }
                    host.exitMenus();
                    host.handler.post(onAuthorized);
                    return null;
                });
    }

    void openSettings() {
        if (isPinConfigured() && mode() != AppLockPolicy.MODE_OFF) {
            promptPin("app_lock_verify_settings", "验证家长密码",
                    "请输入当前 4 位密码以修改家长模式设置",
                    pin -> {
                        if (!verify(pin)) return "密码错误，请重新输入";
                        host.handler.post(() -> {
                            host.dialogs.popTo("main");
                            showSettingsDialog();
                        });
                        return null;
                    });
            return;
        }
        showSettingsDialog();
    }

    void toggleTileLockWithAuth(final Tile tile) {
        if (tile == null || tile.id == null || tile.isFolder()) return;
        if (!isPinConfigured()) {
            startSetPinFlow(true, () -> {
                Set<String> set = lockedIds();
                set.add(tile.id);
                prefs.edit()
                        .putInt(AppLockPolicy.KEY_MODE, AppLockPolicy.MODE_SELECTED)
                        .putStringSet(AppLockPolicy.KEY_LOCKED_IDS, set)
                        .apply();
                host.exitMenus();
                host.toast("已为「" + tile.label + "」开启密码保护");
            });
            return;
        }
        final boolean currentlyLocked = isLockedId(tile.id);
        promptPin("app_lock_verify_tile", "验证家长密码",
                (currentlyLocked ? "取消「" : "开启「") + tile.label + "」的密码保护需要验证当前密码",
                pin -> {
                    if (!verify(pin)) return "密码错误，请重新输入";
                    Set<String> set = lockedIds();
                    if (currentlyLocked) {
                        set.remove(tile.id);
                        prefs.edit().putStringSet(AppLockPolicy.KEY_LOCKED_IDS, set).apply();
                        host.exitMenus();
                        host.toast("已取消「" + tile.label + "」的密码保护");
                    } else {
                        set.add(tile.id);
                        SharedPreferences.Editor ed = prefs.edit().putStringSet(AppLockPolicy.KEY_LOCKED_IDS, set);
                        if (mode() == AppLockPolicy.MODE_OFF) {
                            ed.putInt(AppLockPolicy.KEY_MODE, AppLockPolicy.MODE_SELECTED);
                        }
                        ed.apply();
                        host.exitMenus();
                        host.toast("已为「" + tile.label + "」开启密码保护");
                    }
                    return null;
                });
    }

    private boolean verify(String candidate) {
        return AppLockPolicy.verifyPin(
                prefs.getString(AppLockPolicy.KEY_SALT, ""),
                prefs.getString(AppLockPolicy.KEY_HASH, ""),
                candidate);
    }

    private void savePin(String pin) {
        String salt = AppLockPolicy.generateSalt();
        String hash = AppLockPolicy.hashPin(salt, pin);
        prefs.edit()
                .putString(AppLockPolicy.KEY_SALT, salt)
                .putString(AppLockPolicy.KEY_HASH, hash)
                .apply();
    }

    private void showSettingsDialog() {
        boolean configured = isPinConfigured();
        int curMode = mode();
        int count = lockedIds().size();

        if (!configured) {
            host.showDialog(new TvDialog.Builder(host)
                    .setPageId("app_lock_settings")
                    .setTitle("家长模式与程序密码")
                    .setMessage("开启后可为指定应用或全部应用设置 4 位数字启动密码，在首页、全部应用、文件夹与最近任务中均生效。\n\n密码仅以加盐摘要保存在本机，不会随备份导出；若遗忘密码，需在系统应用管理中清除 Marco TV 数据重置。")
                    .setItems(new String[]{"设置 4 位密码并开启"}, (d, w) -> startSetPinFlow(false, () -> {
                        prefs.edit().putInt(AppLockPolicy.KEY_MODE, AppLockPolicy.MODE_SELECTED).apply();
                        host.toast("家长密码已设置，请勾选需要锁定的应用");
                        showSettingsDialog();
                    }))
                    .setNegativeButton("返回", null)
                    .create());
            return;
        }

        String msg = "当前模式：" + AppLockPolicy.modeLabel(curMode)
                + (curMode == AppLockPolicy.MODE_SELECTED ? "（已选 " + count + " 个应用）" : "")
                + "\n密码仅保存在本机，不会随配置备份导出。";
        String[] items = {
                "保护模式：" + AppLockPolicy.modeLabel(curMode),
                "选择需密码锁定的应用（" + count + "）",
                "修改 4 位数字密码",
                "清除密码并关闭家长模式"
        };
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("app_lock_settings")
                .setTitle("家长模式与程序密码")
                .setMessage(msg)
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        chooseModeDialog();
                    } else if (w == 1) {
                        chooseLockedApps(0);
                    } else if (w == 2) {
                        startSetPinFlow(false, () -> {
                            host.toast("家长密码已更新");
                            showSettingsDialog();
                        });
                    } else if (w == 3) {
                        confirmClearPin();
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private void chooseModeDialog() {
        int cur = mode();
        String[] labels = {
                "关闭（保留密码，暂不拦截应用启动）",
                "仅锁定指定应用（在列表中自由勾选）",
                "锁定全部应用（打开任意应用前均需输入密码）"
        };
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("app_lock_mode")
                .setTitle("选择保护模式")
                .setSingleChoiceItems(labels, cur, (d, which) -> {
                    int next = AppLockPolicy.clampMode(which);
                    prefs.edit().putInt(AppLockPolicy.KEY_MODE, next).apply();
                    host.toast("家长模式已切换为：" + AppLockPolicy.modeLabel(next));
                    showSettingsDialog();
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private void chooseLockedApps(int focusIdx) {
        final ArrayList<Tile> candidates = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (Tile t : host.allTiles) {
            if (t == null || t.id == null || t.isFolder() || !seen.add(t.id)) continue;
            candidates.add(t);
        }
        Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(candidates, (a, b) -> collator.compare(
                a.label == null ? "" : a.label,
                b.label == null ? "" : b.label));
        if (candidates.isEmpty()) {
            host.toast("暂无可配置的应用");
            return;
        }
        Set<String> locked = lockedIds();
        String[] labels = new String[candidates.size()];
        for (int i = 0; i < candidates.size(); i++) {
            Tile t = candidates.get(i);
            boolean on = locked.contains(t.id);
            String suffix = t.kind == Tile.KIND_INPUT ? " [信号源]" : "";
            labels[i] = (on ? "[✓] " : "[ ] ") + t.label + suffix;
        }
        TvDialog page = new TvDialog.Builder(host)
                .setPageId("app_lock_apps")
                .setTitle("选择需锁定的应用（" + locked.size() + "）")
                .setMessage("按确定键勾选或取消应用密码保护；在「仅锁定指定应用」模式下生效。")
                .setItems(labels, (d, w) -> {
                    if (w < 0 || w >= candidates.size()) return;
                    Tile chosen = candidates.get(w);
                    Set<String> next = lockedIds();
                    if (next.contains(chosen.id)) next.remove(chosen.id);
                    else next.add(chosen.id);
                    prefs.edit().putStringSet(AppLockPolicy.KEY_LOCKED_IDS, next).apply();
                    chooseLockedApps(w);
                })
                .setNegativeButton("完成", (d, w) -> showSettingsDialog())
                .create();
        host.showDialog(page);
        if (focusIdx >= 0 && focusIdx < labels.length) {
            page.focusItem(focusIdx);
            page.restoreFocus();
        }
    }

    private void confirmClearPin() {
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("app_lock_clear")
                .setTitle("清除家长密码？")
                .setMessage("将关闭家长模式并清除已保存的密码及锁定列表。")
                .setPositiveButton("确认清除", (d, w) -> {
                    prefs.edit().clear().apply();
                    host.toast("已清除家长密码并关闭保护");
                    showSettingsDialog();
                })
                .setNegativeButton("取消", null)
                .create());
    }

    private void startSetPinFlow(final boolean fromTile, final Runnable onSaved) {
        promptPin("app_lock_set_1", "设置 4 位数字密码",
                "使用遥控器方向键或数字键输入 4 位新密码",
                firstPin -> {
                    host.handler.post(() -> promptPin("app_lock_set_2", "请再次输入确认密码",
                            "再次输入刚才的 4 位密码以防误输",
                            secondPin -> {
                                if (!firstPin.equals(secondPin)) {
                                    return "两次输入不一致，请重新输入";
                                }
                                savePin(firstPin);
                                if (!fromTile) {
                                    host.dialogs.popTo("app_lock_settings");
                                }
                                host.handler.post(onSaved);
                                return null;
                            }));
                    return null;
                });
    }

    private int dp(float v) {
        return Math.round(v * host.getResources().getDisplayMetrics().density);
    }

    private void promptPin(String pageId, String title, String subtitle, final PinSubmission submission) {
        final StringBuilder entered = new StringBuilder(AppLockPolicy.PIN_LENGTH);

        LinearLayout container = new LinearLayout(host);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setGravity(Gravity.CENTER_HORIZONTAL);
        container.setPadding(dp(8), dp(6), dp(8), dp(6));
        TvFocusGuards.allowFocusOverflow(container);

        TextView subView = new TextView(host);
        subView.setText(subtitle);
        subView.setTextSize(13.5f);
        subView.setTextColor(DesignTokens.TEXT_SECONDARY);
        subView.setGravity(Gravity.CENTER);
        subView.setPadding(dp(4), 0, dp(4), dp(12));
        container.addView(subView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout dotsRow = new LinearLayout(host);
        dotsRow.setOrientation(LinearLayout.HORIZONTAL);
        dotsRow.setGravity(Gravity.CENTER);
        TvFocusGuards.allowFocusOverflow(dotsRow);
        final TextView[] dots = new TextView[AppLockPolicy.PIN_LENGTH];
        for (int i = 0; i < AppLockPolicy.PIN_LENGTH; i++) {
            TextView dot = new TextView(host);
            dot.setGravity(Gravity.CENTER);
            dot.setTextSize(20f);
            dot.setTextColor(Color.WHITE);
            dot.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            GradientDrawable bg = TvDialog.background(0xFF1D2534, dp(12));
            bg.setStroke(dp(1.2f), 0x44FFFFFF);
            dot.setBackground(bg);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(44), dp(44));
            if (i > 0) lp.leftMargin = dp(10);
            dotsRow.addView(dot, lp);
            dots[i] = dot;
        }
        container.addView(dotsRow, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final TextView statusView = new TextView(host);
        statusView.setText("请输入 4 位数字");
        statusView.setTextSize(12.5f);
        statusView.setTextColor(DesignTokens.TEXT_MUTED);
        statusView.setGravity(Gravity.CENTER);
        statusView.setPadding(0, dp(10), 0, dp(10));
        container.addView(statusView, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        final Runnable updateDots = () -> {
            int len = entered.length();
            for (int i = 0; i < AppLockPolicy.PIN_LENGTH; i++) {
                boolean filled = i < len;
                dots[i].setText(filled ? "●" : "");
                GradientDrawable bg = TvDialog.background(filled ? 0xFF284569 : 0xFF1D2534, dp(12));
                bg.setStroke(dp(1.2f), filled ? 0xAA6AB4FF : 0x38FFFFFF);
                dots[i].setBackground(bg);
            }
        };
        updateDots.run();

        final TvDialog[] dialogRef = {null};

        final CharInput appendDigit = ch -> {
            if (entered.length() >= AppLockPolicy.PIN_LENGTH) return;
            entered.append(ch);
            statusView.setTextColor(DesignTokens.TEXT_MUTED);
            statusView.setText("已输入 " + entered.length() + " / " + AppLockPolicy.PIN_LENGTH);
            updateDots.run();
            if (entered.length() == AppLockPolicy.PIN_LENGTH) {
                String pin = entered.toString();
                String error = submission.onPinCompleted(pin);
                if (error == null) {
                    if (dialogRef[0] != null && dialogRef[0].isShowing()) {
                        dialogRef[0].dismiss();
                    }
                } else {
                    entered.setLength(0);
                    updateDots.run();
                    statusView.setTextColor(0xFFFF8F87);
                    statusView.setText(error);
                }
            }
        };

        final Runnable backspace = () -> {
            if (entered.length() > 0) {
                entered.deleteCharAt(entered.length() - 1);
                statusView.setTextColor(DesignTokens.TEXT_MUTED);
                statusView.setText(entered.length() == 0 ? "请输入 4 位数字" : "已输入 " + entered.length() + " / " + AppLockPolicy.PIN_LENGTH);
                updateDots.run();
            }
        };

        final Runnable clearAll = () -> {
            entered.setLength(0);
            statusView.setTextColor(DesignTokens.TEXT_MUTED);
            statusView.setText("请输入 4 位数字");
            updateDots.run();
        };

        GridLayout pad = new GridLayout(host);
        pad.setColumnCount(3);
        pad.setRowCount(4);
        pad.setPadding(dp(6), dp(6), dp(6), dp(6));
        TvFocusGuards.allowFocusOverflow(pad);
        String[] keys = {"1", "2", "3", "4", "5", "6", "7", "8", "9", "清空", "0", "退格"};
        TextView[] cells = new TextView[keys.length];
        int keyW = dp(88);
        int keyH = dp(44);
        int gap = dp(6);

        for (int i = 0; i < keys.length; i++) {
            final String label = keys[i];
            final boolean utility = i == 9 || i == 11;
            TextView btn = new TextView(host);
            btn.setId(View.generateViewId());
            btn.setText(label);
            btn.setTextSize(utility ? 13.5f : 18f);
            btn.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
            btn.setGravity(Gravity.CENTER);
            btn.setFocusable(true);
            btn.setFocusableInTouchMode(true);
            btn.setClickable(true);
            btn.setContentDescription(utility ? label : "数字 " + label);

            final int restBg = utility ? 0xFF1F2735 : 0xFF263144;
            final int restFg = utility ? 0xFFB8C6DA : Color.WHITE;
            final GradientDrawable bg = TvDialog.background(restBg, dp(11));
            bg.setStroke(dp(1), 0x26FFFFFF);
            btn.setBackground(bg);
            btn.setTextColor(restFg);

            UiMotion motion = new UiMotion(btn, 0f, 34f, p -> {
                bg.setColor((Integer) COLORS.evaluate(p, restBg, 0xFFF4F6FA));
                bg.setStroke(dp(1), (Integer) COLORS.evaluate(p, 0x26FFFFFF, 0xFFFFFFFF));
                btn.setTextColor((Integer) COLORS.evaluate(p, restFg, 0xFF101318));
                float s = 1f + 0.04f * p;
                btn.setScaleX(s);
                btn.setScaleY(s);
            });
            btn.setOnFocusChangeListener((v, focused) -> motion.to(focused ? 1f : 0f));
            btn.setOnClickListener(v -> {
                if ("清空".equals(label)) clearAll.run();
                else if ("退格".equals(label)) backspace.run();
                else appendDigit.accept(label.charAt(0));
            });
            btn.setOnTouchListener((v, ev) -> {
                if (ev.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    v.requestFocus();
                    return true;
                }
                if (ev.getActionMasked() == MotionEvent.ACTION_UP) {
                    v.performClick();
                    return true;
                }
                return true;
            });

            GridLayout.LayoutParams glp = new GridLayout.LayoutParams(
                    GridLayout.spec(i / 3), GridLayout.spec(i % 3));
            glp.width = keyW;
            glp.height = keyH;
            glp.setMargins(gap, gap, gap, gap);
            pad.addView(btn, glp);
            cells[i] = btn;
        }

        for (int i = 0; i < cells.length; i++) {
            int row = i / 3;
            int col = i % 3;
            cells[i].setNextFocusLeftId(col > 0 ? cells[i - 1].getId() : cells[i].getId());
            cells[i].setNextFocusRightId(col < 2 ? cells[i + 1].getId() : cells[i].getId());
            cells[i].setNextFocusUpId(row > 0 ? cells[i - 3].getId() : cells[i].getId());
            if (row < 3) cells[i].setNextFocusDownId(cells[i + 3].getId());
        }

        container.addView(pad, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        TvDialog dialog = new TvDialog.Builder(host)
                .setPageId(pageId)
                .setTitle(title)
                .setView(container)
                .setKeyHandler(event -> {
                    if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
                    int code = event.getKeyCode();
                    if (code >= KeyEvent.KEYCODE_0 && code <= KeyEvent.KEYCODE_9) {
                        appendDigit.accept((char) ('0' + (code - KeyEvent.KEYCODE_0)));
                        return true;
                    }
                    if (code >= KeyEvent.KEYCODE_NUMPAD_0 && code <= KeyEvent.KEYCODE_NUMPAD_9) {
                        appendDigit.accept((char) ('0' + (code - KeyEvent.KEYCODE_NUMPAD_0)));
                        return true;
                    }
                    if (code == KeyEvent.KEYCODE_DEL) {
                        backspace.run();
                        return true;
                    }
                    return false;
                })
                .setNegativeButton("取消", null)
                .create();
        dialogRef[0] = dialog;
        dialog.setSavedFocus(cells[0]);
        host.showDialog(dialog);
        cells[0].post(cells[0]::requestFocus);
    }
}
