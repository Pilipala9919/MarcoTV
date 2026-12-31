// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.pilipala.tvhome.RemoteNoticePolicy.Evaluation;
import com.pilipala.tvhome.RemoteNoticePolicy.Notice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.ref.WeakReference;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Fetches, caches, and enforces MarcoTV remote blocking notices, force-upgrade gates,
 * and one-time announcements in a dedicated non-cancelable TV overlay {@link Dialog}
 * isolated from {@link DialogStack} so Home-key {@code onNewIntent -> closeMenus} cannot
 * dismiss an active blocking gate.
 */
final class RemoteNoticeManager {
    private static final String PREFS_FILE = "remote_notice";
    private static final String KEY_CACHED_BLOCKING = "cached_blocking_v1";
    private static final String KEY_DISMISSED_IDS = "dismissed_ids_v1";
    private static final int CONNECT_TIMEOUT_MS = 8000;
    private static final int READ_TIMEOUT_MS = 8000;
    private static final int MAX_REDIRECTS = 3;

    private static volatile RemoteNoticeManager instance;

    private final Context appContext;
    private final SharedPreferences prefs;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    private WeakReference<MainActivity> hostRef = new WeakReference<>(null);
    private Dialog activeDialog;
    private Notice activeDialogNotice;
    private TextView activeStatusView;

    private Notice activeBlockingNotice;
    private boolean allowingUpdatePanel;
    private boolean fetchInFlight;
    private long lastSuccessfulFetchElapsedMs;
    private boolean initialFetchStarted;

    private RemoteNoticeManager(Context context) {
        this.appContext = context.getApplicationContext();
        this.prefs = appContext.getSharedPreferences(PREFS_FILE, Context.MODE_PRIVATE);
    }

    static RemoteNoticeManager get(Context context) {
        if (instance == null) {
            synchronized (RemoteNoticeManager.class) {
                if (instance == null) {
                    instance = new RemoteNoticeManager(context);
                }
            }
        }
        return instance;
    }

    boolean isBlockingActive() {
        return activeBlockingNotice != null;
    }

    private static final String[] ALLOWED_UPDATE_PAGES = new String[] {
        "updates",
        "update_notes",
        "update_mode",
        "update_channel",
        "update_help",
        "update_permission",
        "update_confirm"
    };

    private static boolean isAllowedUpdatePage(MainActivity activity) {
        if (activity == null) return false;
        for (String id : ALLOWED_UPDATE_PAGES) {
            if (activity.isPage(id)) return true;
        }
        return false;
    }

    void onActivityForeground(MainActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        hostRef = new WeakReference<>(activity);
        if (!isAllowedUpdatePage(activity)) {
            allowingUpdatePanel = false;
        }
        restoreCachedBlockingIfNeeded(activity);
        enforceBlockingIfNeeded(activity);
        boolean shouldFetch = !initialFetchStarted
                || lastSuccessfulFetchElapsedMs == 0L
                || (SystemClock.elapsedRealtime() - lastSuccessfulFetchElapsedMs)
                        >= RemoteNoticePolicy.FOREGROUND_RECHECK_INTERVAL_MS;
        if (shouldFetch) {
            initialFetchStarted = true;
            refreshAsync(false);
        }
    }

    void onActivityNewIntent(MainActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        hostRef = new WeakReference<>(activity);
        allowingUpdatePanel = false;
        restoreCachedBlockingIfNeeded(activity);
        enforceBlockingIfNeeded(activity);
    }

    void onMenusClosed(MainActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (allowingUpdatePanel) {
            allowingUpdatePanel = false;
            mainHandler.post(() -> {
                MainActivity host = hostRef.get();
                if (host != null && !host.isFinishing() && !host.isDestroyed()) {
                    enforceBlockingIfNeeded(host);
                }
            });
        }
    }

    void onActivityDestroyed(MainActivity activity) {
        if (activity == null) return;
        if (hostRef.get() == activity) {
            dismissActiveDialogQuietly();
            hostRef = new WeakReference<>(null);
        }
    }

    void enforceBlockingIfNeeded(MainActivity activity) {
        if (activity == null || activity.isFinishing() || activity.isDestroyed()) return;
        if (activeBlockingNotice == null) return;
        if (allowingUpdatePanel && isAllowedUpdatePage(activity)) return;
        allowingUpdatePanel = false;
        if (activity.cast != null && activity.cast.isPlaying()) {
            activity.cast.stopPlayback();
        }
        if (activity.dialogs != null && activity.dialogs.open() && !isAllowedUpdatePage(activity)) {
            activity.closeMenus();
        }
        showNoticeDialog(activity, activeBlockingNotice);
    }

    private void restoreCachedBlockingIfNeeded(MainActivity activity) {
        String raw = prefs.getString(KEY_CACHED_BLOCKING, "");
        if (raw == null || raw.trim().isEmpty()) return;
        String platform = RemoteNoticePolicy.currentPlatform(BuildEdition.RESTRICTED);
        String ver = ProjectInfo.VERSION;
        int code = safeInstalledCode(activity);
        Notice resolved = RemoteNoticePolicy.resolveCachedBlocking(
                raw, platform, ver, code, System.currentTimeMillis());
        if (resolved == null) {
            prefs.edit().remove(KEY_CACHED_BLOCKING).apply();
            if (activeBlockingNotice != null) {
                activeBlockingNotice = null;
                dismissActiveDialogQuietly();
            }
        } else {
            activeBlockingNotice = resolved;
        }
    }

    void refreshAsync(final boolean manualRetry) {
        if (fetchInFlight) return;
        fetchInFlight = true;
        if (manualRetry) {
            updateInlineStatus("正在连接服务器重新检查状态…", 0xff9bd1ff);
        }
        final MainActivity host = hostRef.get();
        final String platform = RemoteNoticePolicy.currentPlatform(BuildEdition.RESTRICTED);
        final String version = ProjectInfo.VERSION;
        final int build = safeInstalledCode(host != null ? host : appContext);
        final Set<String> dismissedIds =
                RemoteNoticePolicy.decodeDismissedIds(prefs.getString(KEY_DISMISSED_IDS, ""));

        executor.execute(() -> {
            Evaluation evaluation = null;
            String[] urls = RemoteNoticePolicy.manifestUrls();
            for (String url : urls) {
                try {
                    String payload = fetchHttpsText(url);
                    evaluation = RemoteNoticePolicy.evaluateManifest(
                            payload, platform, version, build, dismissedIds, System.currentTimeMillis());
                    break;
                } catch (Exception ignored) {
                    // try fallback
                }
            }
            final Evaluation finalEval = evaluation;
            mainHandler.post(() -> {
                fetchInFlight = false;
                applyFetchResult(finalEval, version, build, manualRetry);
            });
        });
    }

    private void applyFetchResult(
            Evaluation eval, String version, int build, boolean manualRetry) {
        MainActivity activity = hostRef.get();
        if (eval == null) {
            if (manualRetry) {
                updateInlineStatus("暂时无法连接服务器，请检查网络后重试。", 0xffffb4a9);
            }
            if (activity != null && activeBlockingNotice != null) {
                enforceBlockingIfNeeded(activity);
            } else if (!manualRetry && activity != null && !activity.isFinishing() && !activity.isDestroyed()
                    && (activeDialog == null || !activeDialog.isShowing())
                    && !activity.dialogs.open()) {
                maybeShowSeasonalOfflineChristmas(activity, version, build);
            }
            return;
        }

        lastSuccessfulFetchElapsedMs = SystemClock.elapsedRealtime();

        if (eval.blockingNotice != null) {
            activeBlockingNotice = eval.blockingNotice;
            if (eval.blockingNotice.cacheOffline) {
                String encoded = RemoteNoticePolicy.encodeCachedBlocking(
                        eval.blockingNotice, version, build, System.currentTimeMillis());
                prefs.edit().putString(KEY_CACHED_BLOCKING, encoded).apply();
            } else {
                prefs.edit().remove(KEY_CACHED_BLOCKING).apply();
            }
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                if (!(allowingUpdatePanel && isAllowedUpdatePage(activity))) {
                    enforceBlockingIfNeeded(activity);
                    if (manualRetry) {
                        updateInlineStatus("当前版本仍受限，请按上方提示完成更新后再试。", 0xffffcf87);
                    }
                }
            }
            return;
        }

        boolean wasBlocking = activeBlockingNotice != null;
        activeBlockingNotice = null;
        allowingUpdatePanel = false;
        prefs.edit().remove(KEY_CACHED_BLOCKING).apply();
        if (wasBlocking) {
            dismissActiveDialogQuietly();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                activity.toast("限制已解除，可继续正常使用");
            }
        }

        if (eval.dismissibleNotice != null
                && activity != null
                && !activity.isFinishing()
                && !activity.isDestroyed()
                && (activeDialog == null || !activeDialog.isShowing())
                && !activity.dialogs.open()) {
            showNoticeDialog(activity, eval.dismissibleNotice);
        } else if (eval.dismissibleNotice == null
                && activity != null
                && !activity.isFinishing()
                && !activity.isDestroyed()
                && (activeDialog == null || !activeDialog.isShowing())
                && !activity.dialogs.open()) {
            maybeShowSeasonalOfflineChristmas(activity, version, build);
        }
    }

    private void maybeShowSeasonalOfflineChristmas(MainActivity activity, String version, int build) {
        Notice festive = RemoteNoticePolicy.defaultChristmas2026Notice();
        String platform = RemoteNoticePolicy.currentPlatform(BuildEdition.RESTRICTED);
        Set<String> dismissed = RemoteNoticePolicy.decodeDismissedIds(prefs.getString(KEY_DISMISSED_IDS, ""));
        if (!dismissed.contains(festive.effectiveDismissKey())
                && festive.matches(platform, version, build, System.currentTimeMillis())) {
            showNoticeDialog(activity, festive);
        }
    }

    void showChristmasShowcase(MainActivity host) {
        if (host == null || host.isFinishing() || host.isDestroyed()) return;
        if (activeBlockingNotice != null) return;
        if (host.dialogs != null && host.dialogs.open()) {
            host.closeMenus();
        }
        showFestiveChristmasDialog(host, RemoteNoticePolicy.defaultChristmas2026Notice(), true);
    }

    private void showFestiveChristmasDialog(final MainActivity host, final Notice notice, final boolean manualReplay) {
        if (host == null || host.isFinishing() || host.isDestroyed() || notice == null) return;
        dismissActiveDialogQuietly();
        final ChristmasThanksView[] stageRef = new ChristmasThanksView[1];
        final Dialog dialog = new Dialog(host, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                ChristmasThanksView s = stageRef[0];
                if (s != null && event != null) {
                    int code = event.getKeyCode();
                    if (ChristmasThanksView.InteractionController.isConfirmKey(code)
                            || code == KeyEvent.KEYCODE_BACK
                            || code == KeyEvent.KEYCODE_ESCAPE) {
                        return s.dispatchKeyEvent(event);
                    }
                }
                return super.dispatchKeyEvent(event);
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(true);
        dialog.setCanceledOnTouchOutside(true);

        final ChristmasThanksView stage = new ChristmasThanksView(
                host,
                notice.effectiveTitle(),
                notice.message,
                notice.dismissLabel,
                () -> {
                    if (!manualReplay) {
                        markNoticeDismissed(notice);
                    }
                    dialog.dismiss();
                });
        stageRef[0] = stage;
        dialog.setContentView(stage, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }
        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
                activeDialogNotice = null;
                activeStatusView = null;
            }
            if (!manualReplay) {
                markNoticeDismissed(notice);
            }
        });
        activeDialog = dialog;
        activeDialogNotice = notice;
        dialog.show();
        stage.requestInitialFocus();
    }

    private void showNoticeDialog(final MainActivity host, final Notice notice) {
        if (host == null || host.isFinishing() || host.isDestroyed() || notice == null) return;
        if (activeDialog != null
                && activeDialog.isShowing()
                && activeDialogNotice != null
                && activeDialogNotice.sameVisualContent(notice)) {
            return;
        }
        if (notice.isFestiveChristmas()) {
            showFestiveChristmasDialog(host, notice, false);
            return;
        }
        dismissActiveDialogQuietly();

        final Dialog dialog = new Dialog(host, android.R.style.Theme_Black_NoTitleBar_Fullscreen) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent event) {
                if (notice.blocking && event != null) {
                    int code = event.getKeyCode();
                    if (code == KeyEvent.KEYCODE_BACK
                            || code == KeyEvent.KEYCODE_ESCAPE
                            || code == KeyEvent.KEYCODE_MENU
                            || code == KeyEvent.KEYCODE_SEARCH) {
                        return true;
                    }
                }
                return super.dispatchKeyEvent(event);
            }
        };
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(!notice.blocking);
        dialog.setCanceledOnTouchOutside(!notice.blocking);

        FrameLayout backdrop = new FrameLayout(host);
        backdrop.setBackgroundColor(notice.blocking ? 0xe8080c14 : 0xcc080c14);
        backdrop.setPadding(dp(host, 48), dp(host, 36), dp(host, 48), dp(host, 36));
        TvFocusGuards.allowFocusOverflow(backdrop);

        LinearLayout card = new LinearLayout(host);
        card.setOrientation(LinearLayout.VERTICAL);
        TvFocusGuards.allowFocusOverflow(card);
        GradientDrawable cardBg = new GradientDrawable();
        cardBg.setColor(0xf4161c28);
        cardBg.setCornerRadius(dp(host, 22));
        cardBg.setStroke(dp(host, 1), 0x33ffffff);
        card.setBackground(cardBg);
        card.setPadding(dp(host, 32), dp(host, 26), dp(host, 32), dp(host, 26));

        if (notice.blocking) {
            TextView badge = new TextView(host);
            badge.setText("force_upgrade".equalsIgnoreCase(notice.kind) ? "强制版本更新" : "重要系统通知");
            badge.setTextColor(0xffffd4cc);
            badge.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            badge.setTypeface(null, Typeface.BOLD);
            GradientDrawable badgeBg = new GradientDrawable();
            badgeBg.setColor(0x44d94b3d);
            badgeBg.setCornerRadius(dp(host, 999));
            badge.setBackground(badgeBg);
            badge.setPadding(dp(host, 14), dp(host, 5), dp(host, 14), dp(host, 5));
            LinearLayout.LayoutParams bLp = new LinearLayout.LayoutParams(-2, -2);
            bLp.bottomMargin = dp(host, 12);
            card.addView(badge, bLp);
        }

        TextView titleView = new TextView(host);
        titleView.setText(notice.effectiveTitle());
        titleView.setTextColor(Color.WHITE);
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 24);
        titleView.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(-1, -2);
        tLp.bottomMargin = dp(host, 14);
        card.addView(titleView, tLp);

        MotionScrollView scroll = new MotionScrollView(host);
        scroll.setFadeColor(0xFF161C28);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout bodyCol = new LinearLayout(host);
        bodyCol.setOrientation(LinearLayout.VERTICAL);
        TvFocusGuards.configureScrollViewport(scroll, bodyCol, dp(host, 6), dp(host, 8));

        String qrUrl = !notice.primaryActionUrl.isEmpty()
                ? notice.primaryActionUrl
                : (!notice.secondaryActionUrl.isEmpty()
                        ? notice.secondaryActionUrl
                        : (RemoteNoticePolicy.ACTION_UPDATE.equals(notice.primaryActionType)
                                ? RemoteNoticePolicy.DEFAULT_OFFICIAL_URL
                                : ""));
        if (!qrUrl.isEmpty()) {
            boolean isUpgrade = "force_upgrade".equalsIgnoreCase(notice.kind)
                    || RemoteNoticePolicy.ACTION_UPDATE.equals(notice.primaryActionType);
            LinearLayout qrCard = HealthPanel.qrInfoCard(
                    host,
                    qrUrl,
                    isUpgrade ? "手机扫码获取最新版本" : "手机扫码查看详情",
                    qrUrl,
                    notice.message);
            bodyCol.addView(qrCard, new LinearLayout.LayoutParams(-1, -2));
        } else if (!notice.message.isEmpty()) {
            TextView msgView = new TextView(host);
            msgView.setText(notice.message);
            msgView.setTextColor(0xffeef3fb);
            msgView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
            msgView.setLineSpacing(dp(host, 5), 1.0f);
            bodyCol.addView(msgView, new LinearLayout.LayoutParams(-1, -2));
        }

        TextView statusView = new TextView(host);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        statusView.setTextColor(0xff9bd1ff);
        statusView.setVisibility(View.GONE);
        LinearLayout.LayoutParams stLp = new LinearLayout.LayoutParams(-1, -2);
        stLp.topMargin = dp(host, 12);
        bodyCol.addView(statusView, stLp);
        activeStatusView = statusView;

        scroll.addView(bodyCol, new MotionScrollView.LayoutParams(-1, -2));
        LinearLayout.LayoutParams scrollLp = new LinearLayout.LayoutParams(-1, 0, 1f);
        card.addView(scroll, scrollLp);

        LinearLayout actions = new LinearLayout(host);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
        actions.setPadding(dp(host, 6), dp(host, 6), dp(host, 6), dp(host, 6));
        TvFocusGuards.allowFocusOverflow(actions);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(-1, -2);
        actLp.topMargin = dp(host, 18);

        boolean hasPrimary = !RemoteNoticePolicy.ACTION_NONE.equals(notice.primaryActionType);
        String primaryLabel = !notice.primaryActionLabel.isEmpty()
                ? notice.primaryActionLabel
                : (RemoteNoticePolicy.ACTION_UPDATE.equals(notice.primaryActionType)
                        ? "立即更新"
                        : "打开链接");

        TextView firstFocusBtn = null;
        if (hasPrimary && !primaryLabel.isEmpty()) {
            TextView primaryBtn = makeTvButton(host, primaryLabel, true);
            primaryBtn.setOnClickListener(v -> {
                if (!notice.blocking) {
                    markNoticeDismissed(notice);
                    dialog.dismiss();
                }
                triggerPrimaryAction(host, notice);
            });
            actions.addView(primaryBtn, buttonParams(host));
            firstFocusBtn = primaryBtn;
        }

        if (!notice.secondaryActionLabel.isEmpty() && !notice.secondaryActionUrl.isEmpty()) {
            TextView secBtn = makeTvButton(host, notice.secondaryActionLabel, false);
            secBtn.setOnClickListener(v -> openUrlOrShowHint(host, notice.secondaryActionUrl));
            actions.addView(secBtn, buttonParams(host));
            if (firstFocusBtn == null) firstFocusBtn = secBtn;
        }

        if (notice.blocking && notice.allowRetryCheck) {
            TextView retryBtn = makeTvButton(host, "重新检查状态", firstFocusBtn == null);
            retryBtn.setOnClickListener(v -> refreshAsync(true));
            actions.addView(retryBtn, buttonParams(host));
            if (firstFocusBtn == null) firstFocusBtn = retryBtn;
        }

        if (!notice.blocking) {
            TextView closeBtn = makeTvButton(host, notice.dismissLabel, firstFocusBtn == null);
            closeBtn.setOnClickListener(v -> {
                markNoticeDismissed(notice);
                dialog.dismiss();
            });
            actions.addView(closeBtn, buttonParams(host));
            if (firstFocusBtn == null) firstFocusBtn = closeBtn;
        }

        card.addView(actions, actLp);

        FrameLayout.LayoutParams cardLp = new FrameLayout.LayoutParams(
                Math.min(dp(host, 860), host.getResources().getDisplayMetrics().widthPixels - dp(host, 96)),
                Math.min(dp(host, 520), host.getResources().getDisplayMetrics().heightPixels - dp(host, 72)),
                Gravity.CENTER);
        backdrop.addView(card, cardLp);
        dialog.setContentView(backdrop);

        Window win = dialog.getWindow();
        if (win != null) {
            win.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            win.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT);
        }

        dialog.setOnDismissListener(d -> {
            if (activeDialog == dialog) {
                activeDialog = null;
                activeDialogNotice = null;
                activeStatusView = null;
            }
            if (!notice.blocking) {
                markNoticeDismissed(notice);
            } else if (activeBlockingNotice != null && !allowingUpdatePanel) {
                mainHandler.post(() -> {
                    MainActivity currentHost = hostRef.get();
                    if (currentHost != null && !currentHost.isFinishing() && !currentHost.isDestroyed()) {
                        enforceBlockingIfNeeded(currentHost);
                    }
                });
            }
        });

        activeDialog = dialog;
        activeDialogNotice = notice;
        dialog.show();

        final TextView focusTarget = firstFocusBtn;
        if (focusTarget != null) {
            focusTarget.post(focusTarget::requestFocus);
        }
    }

    private void triggerPrimaryAction(MainActivity host, Notice notice) {
        if (RemoteNoticePolicy.ACTION_UPDATE.equals(notice.primaryActionType)) {
            if (notice.blocking) {
                allowingUpdatePanel = true;
                dismissActiveDialogQuietly();
            }
            if (host.updates != null) {
                host.updates.updates.check(true);
                host.updates.show();
            }
            return;
        }
        String url = notice.effectivePrimaryUrl();
        if (!url.isEmpty()) {
            openUrlOrShowHint(host, url);
        }
    }

    private void openUrlOrShowHint(MainActivity host, String rawUrl) {
        String safe = RemoteNoticePolicy.sanitizeActionUrl(rawUrl);
        if (safe.isEmpty()) return;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(safe));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            host.startActivity(intent);
        } catch (RuntimeException ignored) {
            updateInlineStatus("电视未安装可用浏览器，请直接用手机扫描左侧二维码访问：" + safe, 0xffffcf87);
        }
    }

    private TextView makeTvButton(final Context c, String label, final boolean primary) {
        final TextView tv = new TextView(c);
        tv.setText(label);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        tv.setTypeface(null, primary ? Typeface.BOLD : Typeface.NORMAL);
        tv.setGravity(Gravity.CENTER);
        tv.setFocusable(true);
        tv.setFocusableInTouchMode(true);
        tv.setClickable(true);
        tv.setPadding(dp(c, 22), dp(c, 11), dp(c, 22), dp(c, 11));
        applyButtonStyle(c, tv, primary, false);
        final UiMotion btnMotion = new UiMotion(tv, 0f, 34f, p -> {
            float s = 1f + 0.038f * p;
            tv.setScaleX(s);
            tv.setScaleY(s);
        });
        tv.setOnFocusChangeListener((v, hasFocus) -> {
            applyButtonStyle(c, tv, primary, hasFocus);
            btnMotion.to(hasFocus ? 1f : 0f);
        });
        return tv;
    }

    private static void applyButtonStyle(Context c, TextView tv, boolean primary, boolean focused) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(dp(c, 999));
        if (focused) {
            bg.setColor(Color.WHITE);
            tv.setTextColor(0xff0d1117);
        } else if (primary) {
            bg.setColor(0xff4a78ff);
            tv.setTextColor(Color.WHITE);
        } else {
            bg.setColor(0x28ffffff);
            bg.setStroke(dp(c, 1), 0x44ffffff);
            tv.setTextColor(0xffeef3fb);
        }
        tv.setBackground(bg);
    }

    private static LinearLayout.LayoutParams buttonParams(Context c) {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.leftMargin = dp(c, 12);
        return lp;
    }

    private static int dp(Context c, int value) {
        return Math.round(value * c.getResources().getDisplayMetrics().density);
    }

    private void updateInlineStatus(final String text, final int color) {
        mainHandler.post(() -> {
            if (activeStatusView != null) {
                activeStatusView.setText(text);
                activeStatusView.setTextColor(color);
                activeStatusView.setVisibility(View.VISIBLE);
            }
        });
    }

    private void markNoticeDismissed(Notice notice) {
        if (notice == null) return;
        markDismissed(notice.id);
        String eff = notice.effectiveDismissKey();
        if (!eff.equals(notice.id)) {
            markDismissed(eff);
        }
    }

    private void markDismissed(String id) {
        Set<String> existing =
                RemoteNoticePolicy.decodeDismissedIds(prefs.getString(KEY_DISMISSED_IDS, ""));
        String updated = RemoteNoticePolicy.encodeDismissedIds(existing, id);
        prefs.edit().putString(KEY_DISMISSED_IDS, updated).apply();
    }

    private void dismissActiveDialogQuietly() {
        Dialog dlg = activeDialog;
        activeDialog = null;
        activeDialogNotice = null;
        activeStatusView = null;
        if (dlg != null && dlg.isShowing()) {
            try {
                dlg.dismiss();
            } catch (RuntimeException ignored) {
                // ignore teardown race
            }
        }
    }

    private static int safeInstalledCode(Context c) {
        int code = UpdateManager.installedCode(c);
        return (code == Integer.MAX_VALUE || code < 0) ? 0 : code;
    }

    private static String fetchHttpsText(String rawUrl) throws IOException {
        String current = RemoteNoticePolicy.sanitizeActionUrl(rawUrl);
        if (current.isEmpty()) {
            throw new IOException("unsafe notice URL");
        }
        for (int hop = 0; hop <= MAX_REDIRECTS; hop++) {
            HttpURLConnection conn = (HttpURLConnection) new URL(current).openConnection();
            LegacyTlsCompat.configure(conn);
            conn.setInstanceFollowRedirects(false);
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setUseCaches(false);
            conn.setRequestMethod("GET");
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Cache-Control", "no-cache");
            conn.setRequestProperty("User-Agent", "MarcoTV-RemoteNotice");
            try {
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = conn.getHeaderField("Location");
                    if (location == null || location.trim().isEmpty()) {
                        throw new IOException("empty redirect");
                    }
                    String next = new URL(new URL(current), location).toString();
                    String safeNext = RemoteNoticePolicy.sanitizeActionUrl(next);
                    if (safeNext.isEmpty()) {
                        throw new IOException("unsafe redirect target");
                    }
                    current = safeNext;
                    continue;
                }
                if (code != 200) {
                    throw new IOException("HTTP " + code);
                }
                try (InputStream in = conn.getInputStream()) {
                    ByteArrayOutputStream buf = new ByteArrayOutputStream();
                    byte[] chunk = new byte[4096];
                    int total = 0;
                    int read;
                    while ((read = in.read(chunk)) != -1) {
                        total += read;
                        if (total > RemoteNoticePolicy.MAX_MANIFEST_BYTES) {
                            throw new IOException("manifest too large");
                        }
                        buf.write(chunk, 0, read);
                    }
                    return new String(buf.toByteArray(), StandardCharsets.UTF_8);
                }
            } finally {
                conn.disconnect();
            }
        }
        throw new IOException("too many redirects");
    }
}
