// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/**
 * Pure policy for F3 TV input source device icons and brand-scoped explicit OEM fallback Intents.
 *
 * <p>OEM fallback explicit Intents (probed ONLY when {@code TvInputManager} exposes zero passthrough
 * inputs; hidden if {@code PackageManager.resolveActivity} fails or Activity is not exported/enabled):
 * <ul>
 *   <li>小米 / Redmi（待实测）:
 *       {@code com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.MainActivity}（待实测）、
 *       {@code com.xiaomi.mitv.tvplayer/com.xiaomi.mitv.tvplayer.AtvActivity}（待实测）、
 *       {@code com.mitv.tvplayer/com.mitv.tvplayer.MainActivity}（待实测）</li>
 *   <li>海信 / VIDAA（待实测）:
 *       {@code com.jamdeo.tv.livetv/com.jamdeo.tv.livetv.LiveTvActivity}（待实测）、
 *       {@code com.hisense.tv.source/com.hisense.tv.source.SourceActivity}（待实测）、
 *       {@code com.hisense.tv.livetv/com.hisense.tv.livetv.LiveTvActivity}（待实测）</li>
 *   <li>海思 / TPV（待实测）:
 *       {@code com.hisilicon.tvui/com.hisilicon.tvui.MainActivity}（待实测）、
 *       {@code com.hisilicon.android.tv/com.hisilicon.android.tv.MainActivity}（待实测）、
 *       {@code org.droidtv.playtv/org.droidtv.playtv.PlayTvActivity}（待实测）、
 *       {@code com.tpv.source/com.tpv.source.SourceActivity}（待实测）</li>
 * </ul>
 */
final class InputSourcePolicy {
    private InputSourcePolicy() {}

    static final String ICON_CONSOLE = "console";
    static final String ICON_APPLE_TV = "apple_tv";
    static final String ICON_PC = "pc";
    static final String ICON_STB = "stb";
    static final String ICON_CAMERA = "camera";
    static final String ICON_HDMI = "hdmi";

    static final String[] ICON_KEYS = {
            ICON_CONSOLE, ICON_APPLE_TV, ICON_PC, ICON_STB, ICON_CAMERA, ICON_HDMI
    };
    static final String[] ICON_LABELS = {
            "游戏机", "Apple TV", "电脑", "机顶盒", "摄像机", "通用 HDMI"
    };

    static final String BRAND_NONE = "";
    static final String BRAND_XIAOMI = "xiaomi";
    static final String BRAND_HISENSE_VIDAA = "hisense_vidaa";
    static final String BRAND_HISILICON_TPV = "hisilicon_tpv";

    /** Prefix isolated from manual_apps (package/component) IDs so manual cards are never collided with. */
    static final String OEM_INPUT_ID_PREFIX = "oem_input:";

    static final class FallbackCandidate {
        final String brandGroup;
        final String packageName;
        final String className;
        final String defaultLabel;
        final String verificationStatus;

        FallbackCandidate(String brandGroup, String packageName, String className,
                          String defaultLabel, String verificationStatus) {
            this.brandGroup = brandGroup;
            this.packageName = packageName;
            this.className = className;
            this.defaultLabel = defaultLabel;
            this.verificationStatus = verificationStatus;
        }

        String cardId() {
            return OEM_INPUT_ID_PREFIX + brandGroup + ":" + packageName + "/" + className;
        }

        String componentFlat() {
            return packageName + "/" + className;
        }
    }

    /**
     * Explicit OEM fallback Intent candidates.
     * Every entry below is marked "待实测" until verified on physical target hardware.
     */
    static final List<FallbackCandidate> OEM_FALLBACKS = Collections.unmodifiableList(Arrays.asList(
            // 小米 / Redmi 显式 Intent 兜底（待实测）
            new FallbackCandidate(BRAND_XIAOMI, "com.xiaomi.mitv.tvplayer",
                    "com.xiaomi.mitv.tvplayer.MainActivity", "小米信号源", "待实测"),
            new FallbackCandidate(BRAND_XIAOMI, "com.xiaomi.mitv.tvplayer",
                    "com.xiaomi.mitv.tvplayer.AtvActivity", "小米电视输入", "待实测"),
            new FallbackCandidate(BRAND_XIAOMI, "com.mitv.tvplayer",
                    "com.mitv.tvplayer.MainActivity", "小米输入源", "待实测"),

            // 海信 / VIDAA 显式 Intent 兜底（待实测）
            new FallbackCandidate(BRAND_HISENSE_VIDAA, "com.jamdeo.tv.livetv",
                    "com.jamdeo.tv.livetv.LiveTvActivity", "海信 VIDAA 信号源", "待实测"),
            new FallbackCandidate(BRAND_HISENSE_VIDAA, "com.hisense.tv.source",
                    "com.hisense.tv.source.SourceActivity", "海信信号源切换", "待实测"),
            new FallbackCandidate(BRAND_HISENSE_VIDAA, "com.hisense.tv.livetv",
                    "com.hisense.tv.livetv.LiveTvActivity", "海信电视输入", "待实测"),

            // 海思 / TPV 显式 Intent 兜底（待实测）
            new FallbackCandidate(BRAND_HISILICON_TPV, "com.hisilicon.tvui",
                    "com.hisilicon.tvui.MainActivity", "海思信号源", "待实测"),
            new FallbackCandidate(BRAND_HISILICON_TPV, "com.hisilicon.android.tv",
                    "com.hisilicon.android.tv.MainActivity", "海思 TV 输入", "待实测"),
            new FallbackCandidate(BRAND_HISILICON_TPV, "org.droidtv.playtv",
                    "org.droidtv.playtv.PlayTvActivity", "TPV 信号源", "待实测"),
            new FallbackCandidate(BRAND_HISILICON_TPV, "com.tpv.source",
                    "com.tpv.source.SourceActivity", "TPV 输入源切换", "待实测")
    ));

    static boolean isValidIconKey(String key) {
        if (key == null) return false;
        for (String k : ICON_KEYS) {
            if (k.equals(key)) return true;
        }
        return false;
    }

    static String normalizeIconKey(String key) {
        return isValidIconKey(key) ? key : ICON_HDMI;
    }

    static int indexOfIcon(String key) {
        String norm = normalizeIconKey(key);
        for (int i = 0; i < ICON_KEYS.length; i++) {
            if (ICON_KEYS[i].equals(norm)) return i;
        }
        return ICON_KEYS.length - 1;
    }

    static String labelForIcon(String key) {
        return ICON_LABELS[indexOfIcon(key)];
    }

    static String detectBrandGroup(String manufacturer, String brand, String hardware, String board) {
        String combined = (safeLower(manufacturer) + " " + safeLower(brand)
                + " " + safeLower(hardware) + " " + safeLower(board)).trim();
        if (combined.isEmpty()) return BRAND_NONE;
        if (combined.contains("xiaomi") || combined.contains("redmi") || combined.contains("mitv")) {
            return BRAND_XIAOMI;
        }
        if (combined.contains("hisense") || combined.contains("vidaa") || combined.contains("jamdeo")) {
            return BRAND_HISENSE_VIDAA;
        }
        if (combined.contains("hisilicon") || combined.contains("hi37")
                || combined.contains("tpv") || combined.contains("philips")
                || combined.contains("aoc") || combined.contains("droidtv")) {
            return BRAND_HISILICON_TPV;
        }
        return BRAND_NONE;
    }

    static List<FallbackCandidate> candidatesForDevice(String manufacturer, String brand, String hardware, String board) {
        String group = detectBrandGroup(manufacturer, brand, hardware, board);
        if (group.isEmpty()) return Collections.emptyList();
        ArrayList<FallbackCandidate> out = new ArrayList<>();
        for (FallbackCandidate c : OEM_FALLBACKS) {
            if (group.equals(c.brandGroup)) out.add(c);
        }
        return out;
    }

    static boolean isOemFallbackId(String tileId) {
        return tileId != null && tileId.startsWith(OEM_INPUT_ID_PREFIX);
    }

    /** Parses {packageName, className} from an oem_input card ID, or returns null for non-OEM IDs. */
    static String[] parseFallbackComponent(String tileId) {
        if (!isOemFallbackId(tileId)) return null;
        int secondColon = tileId.indexOf(':', OEM_INPUT_ID_PREFIX.length());
        if (secondColon <= 0 || secondColon + 1 >= tileId.length()) return null;
        String comp = tileId.substring(secondColon + 1);
        int slash = comp.indexOf('/');
        if (slash <= 0 || slash + 1 >= comp.length()) return null;
        return new String[]{comp.substring(0, slash), comp.substring(slash + 1)};
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
