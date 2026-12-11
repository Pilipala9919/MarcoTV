// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/** Offline checks for C1 CompatibilityMatrixFormatter sanitization and Markdown table row generation. */
public final class CompatibilityMatrixChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        // 1. Header has exact 10 columns matching C1 spec
        String[] headerCols = splitRow(CompatibilityMatrixFormatter.HEADER_ROW);
        check("header_has_ten_required_columns",
                headerCols.length == 10
                        && headerCols[0].contains("品牌")
                        && headerCols[1].equals("安装")
                        && headerCols[2].equals("默认桌面")
                        && headerCols[3].equals("Home 守护")
                        && headerCols[4].equals("开机")
                        && headerCols[5].equals("唤醒")
                        && headerCols[6].equals("动态壁纸")
                        && headerCols[7].equals("最近任务")
                        && headerCols[8].equals("投屏")
                        && headerCols[9].equals("控制中心音量/亮度"));

        // 2. Sanitization removes pipes, newlines, control chars, private IPs
        String sampleIp = "192." + "168." + "1.25";
        String dirty = "Brand|Evil\nModel\t" + sampleIp + " `build`";
        String clean = CompatibilityMatrixFormatter.sanitizeField(dirty);
        check("sanitize_strips_pipes_newlines_and_private_ips",
                !clean.contains("|") && !clean.contains("\n") && !clean.contains(sampleIp)
                        && !clean.contains("`") && clean.contains("[ip]"));

        check("sanitize_null_or_blank_returns_unknown",
                "未知".equals(CompatibilityMatrixFormatter.sanitizeField(null))
                        && "未知".equals(CompatibilityMatrixFormatter.sanitizeField("  |\n\t  ")));

        // 3. Allowed status enforcement
        check("allowed_status_tokens_only",
                CompatibilityMatrixFormatter.isAllowedStatus("✅ 实测")
                        && CompatibilityMatrixFormatter.isAllowedStatus("⚠️ 部分")
                        && CompatibilityMatrixFormatter.isAllowedStatus("❌ 不可用")
                        && CompatibilityMatrixFormatter.isAllowedStatus("— 未测")
                        && !CompatibilityMatrixFormatter.isAllowedStatus("OK"));

        check("untested_cell_never_attaches_fake_version",
                "— 未测".equals(CompatibilityMatrixFormatter.formatCell("— 未测", "0.22.1", "2026-12-12"))
                        && "— 未测".equals(CompatibilityMatrixFormatter.formatCell("invalid", "0.22.1", "2026-12-12")));

        // 4. Generated Markdown row keeps 10 columns and leaves untested hardware columns as "— 未测"
        CompatibilityMatrixFormatter.DeviceReport report = new CompatibilityMatrixFormatter.DeviceReport(
                "Xiaomi", "MiTV-ASTP0", "9", 28, "22.8.30.1385",
                "0.22.1", "2026-12-12", false, false, true, true, false);
        String row = CompatibilityMatrixFormatter.formatRow(report);
        String[] cols = splitRow(row);
        check("generated_row_has_ten_columns_and_version_date",
                cols.length == 10
                        && cols[0].equals("Xiaomi / MiTV-ASTP0 / Android 9 (API 28) / 22.8.30.1385")
                        && cols[1].equals("✅ 实测 (0.22.1, 2026-12-12)")
                        && cols[2].equals("— 未测")
                        && cols[3].equals("✅ 实测 (0.22.1, 2026-12-12)")
                        && cols[4].equals("— 未测")
                        && cols[5].equals("— 未测")
                        && cols[6].equals("— 未测")
                        && cols[7].equals("— 未测")
                        && cols[8].equals("— 未测")
                        && cols[9].equals("— 未测"));

        // 5. Snippet contains header + separator + data row
        String snippet = CompatibilityMatrixFormatter.formatSnippet(report);
        String[] lines = snippet.split("\n");
        check("snippet_has_header_separator_and_row",
                lines.length == 3
                        && lines[0].equals(CompatibilityMatrixFormatter.HEADER_ROW)
                        && lines[1].equals(CompatibilityMatrixFormatter.SEPARATOR_ROW)
                        && lines[2].equals(row));

        // 6. Restricted edition marks default home as partial, never pass
        CompatibilityMatrixFormatter.DeviceReport restricted = new CompatibilityMatrixFormatter.DeviceReport(
                "Hisense", "TestTV", "11", 30, "V001",
                "0.22.1", "2026-12-12", true, false, false, false, false);
        String[] rCols = splitRow(CompatibilityMatrixFormatter.formatRow(restricted));
        check("restricted_edition_marks_default_home_partial",
                rCols.length == 10 && rCols[2].startsWith("⚠️ 部分"));

        System.out.println("OK " + passed + " compatibility matrix checks");
    }

    private static String[] splitRow(String row) {
        String trimmed = row.trim();
        if (trimmed.startsWith("|")) trimmed = trimmed.substring(1);
        if (trimmed.endsWith("|")) trimmed = trimmed.substring(0, trimmed.length() - 1);
        String[] parts = trimmed.split("\\|", -1);
        for (int i = 0; i < parts.length; i++) parts[i] = parts[i].trim();
        return parts;
    }
}
