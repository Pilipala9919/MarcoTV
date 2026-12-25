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

    /**
     * Extracts the TvInputService package prefix from a standard {@code TvInputInfo.getId()}
     * (e.g. {@code "com.tcl.tvinput/.passthrough.TclPassthroughService/HW1413744128"} ->
     * {@code "com.tcl.tvinput"}), or empty string for non-passthrough / OEM fallback IDs.
     */
    static String servicePackageOfInputId(String inputId) {
        if (inputId == null || inputId.isEmpty() || isOemFallbackId(inputId)) return "";
        int slash = inputId.indexOf('/');
        if (slash <= 0) return "";
        String pkg = inputId.substring(0, slash).trim();
        return pkg.contains(":") ? "" : pkg;
    }

    /**
     * Extracts an unambiguous physical HDMI port number (1..8) from a passthrough input's raw
     * system label or terminal ID token (e.g. {@code "HDMI 1"}, {@code "HDMI-2 (ARC)"},
     * {@code ".../HDMI3"}), ignoring opaque multi-digit hardware hashes such as {@code HW1413744128}.
     *
     * @return HDMI port number in {@code 1..8}, or {@code 0} when not an unambiguous HDMI port.
     */
    static int extractHdmiPort(String inputId, String rawLabel) {
        int fromLabel = findHdmiDigit(rawLabel);
        if (fromLabel > 0) return fromLabel;
        if (inputId != null && !isOemFallbackId(inputId)) {
            int lastSlash = inputId.lastIndexOf('/');
            String tail = lastSlash >= 0 ? inputId.substring(lastSlash + 1) : inputId;
            return findHdmiDigit(tail);
        }
        return 0;
    }

    private static int findHdmiDigit(String text) {
        if (text == null || text.isEmpty()) return 0;
        String s = text.toLowerCase(Locale.ROOT);
        int idx = s.indexOf("hdmi");
        while (idx >= 0) {
            int p = idx + 4;
            while (p < s.length()) {
                char ch = s.charAt(p);
                if (ch == ' ' || ch == '-' || ch == '_' || ch == '#') {
                    p++;
                } else {
                    break;
                }
            }
            if (p < s.length()) {
                char d = s.charAt(p);
                if (d >= '1' && d <= '8') {
                    char next = (p + 1 < s.length()) ? s.charAt(p + 1) : '\0';
                    boolean nextIsDigit = Character.isDigit(next);
                    boolean nextIsAsciiLetter = (next >= 'a' && next <= 'z');
                    boolean isSpecVersion = (next == '.' && p + 2 < s.length() && Character.isDigit(s.charAt(p + 2)));
                    if (!nextIsDigit && !nextIsAsciiLetter && !isSpecVersion) {
                        return d - '0';
                    }
                }
            }
            idx = s.indexOf("hdmi", idx + 4);
        }
        return 0;
    }

    /**
     * Reconciles drifted passthrough {@code TvInputInfo} IDs across firmware updates or service
     * restarts (e.g. Android 14 TCL TVs where {@code HW1413744128} becomes {@code HW1413744132}
     * for physical HDMI 1). Maps {@code oldId -> newId} ONLY when:
     * 1. {@code oldId} is absent from {@code currentIdToRawLabel};
     * 2. {@code oldId} has a known HDMI port (1..8) and {@code TvInputService} package;
     * 3. Exactly ONE unmatched current passthrough input in the same {@code TvInputService}
     *    package exposes that exact HDMI port number.
     */
    static Map<String, String> reconcileChangedHdmiIds(Map<String, String> currentIdToRawLabel,
                                                       Map<String, Integer> savedIdToHdmiPort) {
        if (currentIdToRawLabel == null || currentIdToRawLabel.isEmpty()
                || savedIdToHdmiPort == null || savedIdToHdmiPort.isEmpty()) {
            return Collections.emptyMap();
        }
        Set<String> unchangedIds = new HashSet<>();
        Map<String, Integer> currentPorts = new LinkedHashMap<>();
        for (Map.Entry<String, String> cur : currentIdToRawLabel.entrySet()) {
            String curId = cur.getKey();
            int curPort = extractHdmiPort(curId, cur.getValue());
            currentPorts.put(curId, curPort);
            Integer savedPort = savedIdToHdmiPort.get(curId);
            if (savedPort != null && savedPort > 0 && (curPort <= 0 || curPort == savedPort)) {
                // Exact ID is still present at the same physical HDMI port (or has no contradictory port).
                unchangedIds.add(curId);
            }
        }

        Map<String, List<String>> availableByPkgAndPort = new HashMap<>();
        for (Map.Entry<String, String> cur : currentIdToRawLabel.entrySet()) {
            String curId = cur.getKey();
            if (unchangedIds.contains(curId)) continue;
            String pkg = servicePackageOfInputId(curId);
            Integer portObj = currentPorts.get(curId);
            int port = portObj == null ? 0 : portObj;
            if (pkg.isEmpty() || port <= 0) continue;
            String bucketKey = pkg + "#hdmi" + port;
            List<String> bucket = availableByPkgAndPort.get(bucketKey);
            if (bucket == null) {
                bucket = new ArrayList<>(2);
                availableByPkgAndPort.put(bucketKey, bucket);
            }
            bucket.add(curId);
        }
        if (availableByPkgAndPort.isEmpty()) return Collections.emptyMap();

        Map<String, List<String>> missingByPkgAndPort = new HashMap<>();
        for (Map.Entry<String, Integer> saved : savedIdToHdmiPort.entrySet()) {
            String oldId = saved.getKey();
            if (unchangedIds.contains(oldId)) continue;
            Integer portObj = saved.getValue();
            int port = portObj == null ? 0 : portObj;
            if (port <= 0) continue;
            String pkg = servicePackageOfInputId(oldId);
            if (pkg.isEmpty()) continue;
            String bucketKey = pkg + "#hdmi" + port;
            List<String> list = missingByPkgAndPort.get(bucketKey);
            if (list == null) {
                list = new ArrayList<>(2);
                missingByPkgAndPort.put(bucketKey, list);
            }
            list.add(oldId);
        }

        Map<String, String> remapped = new LinkedHashMap<>();
        for (Map.Entry<String, List<String>> entry : missingByPkgAndPort.entrySet()) {
            List<String> oldIds = entry.getValue();
            List<String> newIds = availableByPkgAndPort.get(entry.getKey());
            if (oldIds != null && oldIds.size() == 1 && newIds != null && newIds.size() == 1) {
                String from = oldIds.get(0);
                String to = newIds.get(0);
                if (!from.equals(to)) {
                    remapped.put(from, to);
                }
            }
        }
        return remapped;
    }

    private static String safeLower(String value) {
        return value == null ? "" : value.toLowerCase(Locale.ROOT);
    }
}
