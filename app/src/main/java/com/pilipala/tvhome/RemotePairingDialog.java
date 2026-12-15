// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.Gravity;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import io.nayuki.qrcodegen.QrCode;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Foreground TV UI for MarcoRemote Protocol v1.0:
 * - Service dashboard & paired phone management (max 8 devices, single revoke, clear all)
 * - 120s pairing QR dialog (marco-remote://pair/v1?...) with live countdown & fingerprint preview
 * - Explicit foreground allow / deny confirmation dialog for each incoming pair.request
 */
final class RemotePairingDialog {
    private static final String PAGE_HUB = "remote_control_hub";
    private static final String PAGE_QR = "remote_control_qr";
    private static final String PAGE_DEVICES = "remote_control_devices";
    private static final String PAGE_APPROVE = "remote_control_approve";

    private final MainActivity host;
    private final RemoteControlManager manager;
    private Runnable countdownTick;
    private boolean qrSessionApproved;

    RemotePairingDialog(MainActivity host, RemoteControlManager manager) {
        this.host = host;
        this.manager = manager;
    }

    void showHub() {
        boolean enabled = manager.isEnabled();
        boolean running = manager.isRunning();
        List<RemoteSessionServer.PairedClient> paired = manager.activePairedClients();
        String connected = manager.connectedClientName();
        String fpShort = manager.fingerprintPreview();
        int port = manager.port();

        StringBuilder msg = new StringBuilder();
        msg.append("状态：").append(running ? "加密监听中（端口 " + port + "）" : (enabled ? "启动中或网络未就绪" : "已关闭"));
        if (connected != null && !connected.isEmpty()) {
            msg.append("\n当前遥控：").append(connected);
        }
        msg.append("\n已配对手机：").append(paired.size()).append(" / ").append(RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS);
        if (!fpShort.isEmpty()) {
            msg.append("\n安全指纹：").append(fpShort);
        }
        msg.append("\n\n全程 TLS 加密并核对证书指纹；未点开二维码时默认关闭配对窗口。");

        String[] items = new String[]{
                "扫码配对新手机",
                "管理已配对手机（" + paired.size() + " / " + RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS + "）",
                enabled ? "关闭手机遥控服务" : "开启手机遥控服务"
        };

        host.showDialog(new TvDialog.Builder(host)
                .setPageId(PAGE_HUB)
                .setTitle("手机遥控 · MarcoRemote")
                .setMessage(msg.toString())
                .setItems(items, (d, w) -> {
                    if (w == 0) {
                        showPairingQr();
                    } else if (w == 1) {
                        showPairedDevices();
                    } else {
                        boolean next = !enabled;
                        manager.setEnabled(next);
                        host.toast(next ? "已开启手机遥控服务" : "已关闭手机遥控服务并断开连接");
                        showHub();
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    void showPairingQr() {
        stopCountdown();
        if (!manager.isEnabled()) {
            manager.setEnabled(true);
        }
        if (!manager.ensureStartedSync()) {
            host.toast("请先连接可用的 Wi-Fi 或有线局域网后重试");
            return;
        }
        if (manager.activePairedClients().size() >= RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS) {
            host.toast("已达 8 台配对上限，请先在「管理已配对手机」中移除旧设备");
            showPairedDevices();
            return;
        }
        final String pairUri;
        try {
            pairUri = manager.openPairingWindow();
        } catch (Exception e) {
            host.toast("请先连接局域网 Wi-Fi 或网线后再打开配对码");
            return;
        }

        qrSessionApproved = false;
        Bitmap bmp = renderQrBitmap(pairUri);

        LinearLayout box = new LinearLayout(host);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);

        ImageView image = new ImageView(host);
        image.setImageBitmap(bmp);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setContentDescription("MarcoRemote 手机遥控配对二维码");
        box.addView(image, new LinearLayout.LayoutParams(dp(230), dp(230)));

        LinearLayout info = new LinearLayout(host);
        info.setOrientation(LinearLayout.VERTICAL);
        info.setPadding(dp(28), 0, 0, 0);

        TextView heading = new TextView(host);
        heading.setTextColor(Color.WHITE);
        heading.setTextSize(21);
        heading.setText("打开 MarcoRemote App 扫码连接");
        heading.setPadding(0, 0, 0, dp(10));
        info.addView(heading);

        TextView steps = new TextView(host);
        steps.setTextColor(0xFFCBD6E2);
        steps.setTextSize(15);
        steps.setLineSpacing(dp(5), 1f);
        steps.setText("1  确认手机与电视连接同一个 Wi-Fi / 局域网\n"
                + "2  打开手机上的 MarcoRemote，点击「扫码连电视」\n"
                + "3  电视弹出授权确认框后，按遥控器选择「允许」\n\n"
                + "安全指纹：" + manager.fingerprintPreview() + "\n"
                + "配对一次后，下次打开手机 App 可直接免扫码连接");
        info.addView(steps);

        final TextView countdownView = new TextView(host);
        countdownView.setTextColor(0xFF7DD3FC);
        countdownView.setTextSize(15);
        countdownView.setPadding(0, dp(14), 0, 0);
        countdownView.setText("配对窗口有效：120 秒");
        info.addView(countdownView);

        box.addView(info, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f));

        TvDialog dialog = new TvDialog.Builder(host)
                .centered()
                .setPageId(PAGE_QR)
                .setTitle("扫码配对 · MarcoRemote")
                .setView(box)
                .setPositiveButton("刷新二维码", (d, w) -> showPairingQr())
                .setNeutralButton("查看连接码", (d, w) -> showManualPairUri(pairUri))
                .setNegativeButton("关闭配对窗口", (d, w) -> {
                    stopCountdown();
                    manager.closePairingWindow();
                })
                .create();

        dialog.onLeave(() -> {
            stopCountdown();
            if (!qrSessionApproved) {
                manager.closePairingWindow();
            }
        });

        host.showDialog(dialog);

        countdownTick = new Runnable() {
            @Override public void run() {
                if (!host.isPage(PAGE_QR)) {
                    stopCountdown();
                    return;
                }
                long remMs = manager.pairingRemainingMs();
                if (remMs <= 0L) {
                    countdownView.setTextColor(0xFFFCA5A5);
                    countdownView.setText("配对二维码已过期，请点击「刷新二维码」重新生成");
                    stopCountdown();
                    return;
                }
                long sec = (remMs + 999L) / 1000L;
                countdownView.setText("配对窗口有效：" + sec + " 秒（请勿将此码发给他人）");
                host.handler.postDelayed(this, 1000L);
            }
        };
        host.handler.postDelayed(countdownTick, 1000L);
    }

    private void showManualPairUri(String pairUri) {
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("remote_control_manual_uri")
                .setTitle("手动配对连接码")
                .setMessage("可在手机 MarcoRemote「粘贴连接码」或命令行调试工具中使用：\n\n"
                        + pairUri
                        + "\n\n注意：包含一次性 120 秒配对票据，请勿分享给他人。")
                .setNegativeButton("返回二维码", null)
                .create());
    }

    private void showPairedDevices() {
        List<RemoteSessionServer.PairedClient> list = manager.activePairedClients();
        if (list.isEmpty()) {
            host.showDialog(new TvDialog.Builder(host)
                    .setPageId(PAGE_DEVICES)
                    .setTitle("已配对手机（0 / " + RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS + "）")
                    .setMessage("当前没有已配对的手机。\n点击「扫码配对新手机」即可添加你的手机。")
                    .setPositiveButton("扫码配对新手机", (d, w) -> showPairingQr())
                    .setNegativeButton("返回", null)
                    .create());
            return;
        }

        SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        String[] labels = new String[list.size() + 1];
        for (int i = 0; i < list.size(); i++) {
            RemoteSessionServer.PairedClient c = list.get(i);
            String when = c.pairedAtEpochSec > 0 ? fmt.format(new Date(c.pairedAtEpochSec * 1000L)) : "已配对";
            labels[i] = c.clientName + "　(" + when + " · 点击撤销)";
        }
        labels[list.size()] = "一键清空全部已配对手机";

        host.showDialog(new TvDialog.Builder(host)
                .setPageId(PAGE_DEVICES)
                .setTitle("已配对手机（" + list.size() + " / " + RemoteProtocolV1Codec.MAX_PAIRED_CLIENTS + "）")
                .setMessage("撤销任意一台手机会立即断开其连接，且不影响其他已配对手机。")
                .setItems(labels, (d, w) -> {
                    if (w == list.size()) {
                        confirmClearAll();
                    } else {
                        confirmRevokeSingle(list.get(w));
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private void confirmRevokeSingle(final RemoteSessionServer.PairedClient client) {
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("remote_control_revoke_one")
                .setTitle("撤销「" + client.clientName + "」的遥控权限？")
                .setMessage("撤销后会立即踢断该手机当前连接，后续需重新扫码配对。")
                .setPositiveButton("确认撤销", (d, w) -> {
                    manager.revokeClient(client.clientId);
                    host.toast("已撤销 " + client.clientName);
                    showPairedDevices();
                })
                .setNegativeButton("取消", null)
                .create());
    }

    private void confirmClearAll() {
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("remote_control_clear_all")
                .setTitle("清空全部已配对手机？")
                .setMessage("将立即断开当前手机连接，并撤销所有已保存的手机授权。")
                .setPositiveButton("全部清空", (d, w) -> {
                    manager.clearAllPaired();
                    host.toast("已清空全部已配对手机");
                    showHub();
                })
                .setNegativeButton("取消", null)
                .create());
    }

    /**
     * Blocks the calling background connection thread while showing an explicit foreground
     * Allow / Deny confirmation dialog on the TV UI thread.
     */
    boolean promptPairApprovalBlocking(final String clientName, long remainingWindowMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final AtomicBoolean decision = new AtomicBoolean(false);
        final AtomicBoolean resolved = new AtomicBoolean(false);
        final long waitMs = Math.max(2000L, Math.min(remainingWindowMs, 28000L));

        boolean posted = host.handler.post(() -> {
            if (!host.foreground || host.isFinishing() || host.isDestroyed()) {
                latch.countDown();
                return;
            }
            TvDialog approveDialog = new TvDialog.Builder(host)
                    .centered()
                    .setPageId(PAGE_APPROVE)
                    .setTitle("允许手机遥控这台电视？")
                    .setMessage("请求设备：" + clientName + "\n"
                            + "安全连接：TLS 加密 + 证书指纹核验\n\n"
                            + "允许后该手机可控制 Marco TV 桌面焦点、打开应用与切换分组。\n"
                            + "可随时在「设置 → 网络与互联 → 手机遥控」中撤销授权。")
                    .setPositiveButton("允许", (d, w) -> {
                        if (resolved.compareAndSet(false, true)) {
                            decision.set(true);
                            qrSessionApproved = true;
                            latch.countDown();
                        }
                    })
                    .setNegativeButton("拒绝", (d, w) -> {
                        if (resolved.compareAndSet(false, true)) {
                            decision.set(false);
                            latch.countDown();
                        }
                    })
                    .create();
            approveDialog.onLeave(() -> {
                if (resolved.compareAndSet(false, true)) {
                    decision.set(false);
                    latch.countDown();
                }
            });
            host.showDialog(approveDialog);
        });

        if (!posted) return false;
        try {
            latch.await(waitMs, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
        return decision.get();
    }

    void onPairingCompletedUi(final String clientName, final boolean approved) {
        host.handler.post(() -> {
            if (host.isDestroyed()) return;
            stopCountdown();
            if (approved) {
                host.exitMenus();
                host.toast("已允许「" + clientName + "」遥控，现可在手机上滑动操作桌面");
            } else if (host.isPage(PAGE_APPROVE)) {
                host.dialogs.popTo(PAGE_QR);
                host.toast("已拒绝「" + clientName + "」的配对请求");
            }
        });
    }

    private void stopCountdown() {
        if (countdownTick != null) {
            host.handler.removeCallbacks(countdownTick);
            countdownTick = null;
        }
    }

    private static Bitmap renderQrBitmap(String content) {
        QrCode q = QrCode.encodeText(content, QrCode.Ecc.LOW);
        int margin = 4;
        int side = q.size + margin * 2;
        int scale = Math.max(6, 520 / Math.max(1, side));
        Bitmap bmp = Bitmap.createBitmap(side * scale, side * scale, Bitmap.Config.RGB_565);
        Canvas c = new Canvas(bmp);
        c.drawColor(Color.WHITE);
        Paint p = new Paint();
        p.setAntiAlias(false);
        p.setFilterBitmap(false);
        p.setColor(Color.BLACK);
        for (int y = 0; y < q.size; y++) {
            for (int x = 0; x < q.size; x++) {
                if (q.getModule(x, y)) {
                    c.drawRect((x + margin) * scale, (y + margin) * scale,
                            (x + margin + 1) * scale, (y + margin + 1) * scale, p);
                }
            }
        }
        return bmp;
    }

    private int dp(float value) {
        return Math.round(value * host.getResources().getDisplayMetrics().density);
    }
}
