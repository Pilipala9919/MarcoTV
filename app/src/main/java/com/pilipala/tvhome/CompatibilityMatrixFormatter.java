// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.regex.Pattern;

/**
 * Generates privacy-sanitized Markdown compatibility matrix rows matching docs/兼容性矩阵.md
 * so users can paste device reports directly into GitHub issues.
 * Pure Java (zero Android runtime dependency).
 */
final class CompatibilityMatrixFormatter {
    private CompatibilityMatrixFormatter() {}

    static final String STATUS_PASS = "✅ 实测";
    static final String STATUS_PARTIAL = "⚠️ 部分";
    static final String STATUS_FAIL = "❌ 不可用";
    static final String STATUS_UNTESTED = "— 未测";

    static final String HEADER_ROW =
            "| 品牌 / 型号 / 系统 / 固件 | 安装 | 默认桌面 | Home 守护 | 开机 | 唤醒 | 动态壁纸 | 最近任务 | 投屏 | 控制中心音量/亮度 |";
    static final String SEPARATOR_ROW =
            "| --- | --- | --- | --- | --- | --- | --- | --- | --- | --- |";

    private static final Pattern PRIVATE_IP = Pattern.compile(
            "(?<![\\d.])(?:192\\.168\\.|10\\.\\d+\\.|172\\.(?:1[6-9]|2\\d|3[01])\\.)\\d+\\.\\d+(?![\\d.])");
    private static final Pattern WHITESPACE = Pattern.compile("\\s+");

    static final class DeviceReport {
        final String manufacturer;
        final String model;
        final String androidRelease;
        final int sdkInt;
        final String firmware;
        final String appVersion;
        final String date;
        final boolean restrictedEdition;
        final boolean nativeHome;
        final boolean homeVerified;
        final boolean compatConnected;
        final boolean bootVerified;

        DeviceReport(String manufacturer, String model, String androidRelease, int sdkInt,
                     String firmware, String appVersion, String date,
                     boolean restrictedEdition, boolean nativeHome,
                     boolean homeVerified, boolean compatConnected, boolean bootVerified) {
            this.manufacturer = manufacturer;
            this.model = model;
            this.androidRelease = androidRelease;
            this.sdkInt = sdkInt;
            this.firmware = firmware;
            this.appVersion = appVersion;
            this.date = date;
            this.restrictedEdition = restrictedEdition;
            this.nativeHome = nativeHome;
            this.homeVerified = homeVerified;
            this.compatConnected = compatConnected;
            this.bootVerified = bootVerified;
        }
    }

    static String sanitizeField(String raw) {
        if (raw == null) return "未知";
        String cleaned = raw.replace('|', ' ')
                .replace('\r', ' ')
                .replace('\n', ' ')
                .replace('\t', ' ')
                .replace('`', ' ');
        cleaned = PRIVATE_IP.matcher(cleaned).replaceAll("[ip]");
        StringBuilder sb = new StringBuilder(cleaned.length());
        for (int i = 0; i < cleaned.length(); i++) {
            char ch = cleaned.charAt(i);
            if (ch >= 0x20 && ch != 0x7F) sb.append(ch);
        }
        String collapsed = WHITESPACE.matcher(sb.toString().trim()).replaceAll(" ");
        if (collapsed.isEmpty()) return "未知";
        if (collapsed.length() > 48) collapsed = collapsed.substring(0, 48).trim();
        return collapsed;
    }

    static boolean isAllowedStatus(String status) {
        return STATUS_PASS.equals(status) || STATUS_PARTIAL.equals(status)
                || STATUS_FAIL.equals(status) || STATUS_UNTESTED.equals(status);
    }

    static String formatCell(String status, String version, String date) {
        if (!isAllowedStatus(status) || STATUS_UNTESTED.equals(status)) {
            return STATUS_UNTESTED;
        }
        String v = sanitizeField(version);
        String d = sanitizeField(date);
        return status + " (" + v + ", " + d + ")";
    }

    static String formatRow(DeviceReport r) {
        if (r == null) return "";
        String brand = sanitizeField(r.manufacturer);
        String model = sanitizeField(r.model);
        String release = sanitizeField(r.androidRelease);
        String fw = sanitizeField(r.firmware);
        String androidCol = r.sdkInt > 0 ? ("Android " + release + " (API " + r.sdkInt + ")") : ("Android " + release);
        String deviceCol = brand + " / " + model + " / " + androidCol + " / " + fw;

        String installCell = formatCell(STATUS_PASS, r.appVersion, r.date);
        String defaultHomeCell = r.restrictedEdition
                ? formatCell(STATUS_PARTIAL, r.appVersion, r.date)
                : (r.nativeHome ? formatCell(STATUS_PASS, r.appVersion, r.date) : STATUS_UNTESTED);
        String guardCell = r.homeVerified
                ? formatCell(STATUS_PASS, r.appVersion, r.date)
                : (r.compatConnected ? formatCell(STATUS_PARTIAL, r.appVersion, r.date) : STATUS_UNTESTED);
        String bootCell = r.bootVerified
                ? formatCell(STATUS_PASS, r.appVersion, r.date)
                : STATUS_UNTESTED;

        // Remaining hardware/runtime items default strictly to "— 未测" until manually tested by the user.
        return "| " + deviceCol
                + " | " + installCell
                + " | " + defaultHomeCell
                + " | " + guardCell
                + " | " + bootCell
                + " | " + STATUS_UNTESTED
                + " | " + STATUS_UNTESTED
                + " | " + STATUS_UNTESTED
                + " | " + STATUS_UNTESTED
                + " | " + STATUS_UNTESTED
                + " |";
    }

    static String formatSnippet(DeviceReport r) {
        return HEADER_ROW + "\n" + SEPARATOR_ROW + "\n" + formatRow(r);
    }
}
