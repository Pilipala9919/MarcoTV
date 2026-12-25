// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.URI;
import java.text.ParsePosition;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.TimeZone;

/**
 * Pure Java evaluator, URL validator, and offline-cache codec for MarcoTV remote blocking
 * modals, force-upgrade gates, and dismissible announcements ({@code schema: 1}).
 * Supports both Standard ({@code android-tv}) and Restricted ({@code android-tv-restricted})
 * editions independently.
 */
final class RemoteNoticePolicy {
    static final int SCHEMA_VERSION = 1;
    static final int MAX_MANIFEST_BYTES = 256 * 1024;
    static final int MAX_DISMISSED_IDS = 64;
    static final long FOREGROUND_RECHECK_INTERVAL_MS = 5L * 60L * 1000L;

    static final String PRIMARY_MANIFEST_URL =
        "https://marcotv.wlj9919.top/updates/notice.json";
    static final String FALLBACK_MANIFEST_URL =
        "https://raw.githubusercontent.com/Pilipala9919/mtv/main/updates/notice.json";
    static final String DEFAULT_OFFICIAL_URL =
        "https://marcotv.wlj9919.top/";

    static final String ACTION_UPDATE = "update";
    static final String ACTION_URL = "url";
    static final String ACTION_NONE = "none";

    private RemoteNoticePolicy() {}

    static String[] manifestUrls() {
        return new String[] {PRIMARY_MANIFEST_URL, FALLBACK_MANIFEST_URL};
    }

    static Notice defaultChristmas2026Notice() {
        return new Notice(
            "christmas-thanks-2026",
            true,
            false,
            "christmas_thanks",
            Arrays.asList("android-tv", "android-tv-restricted"),
            "",
            0,
            "",
            0,
            Collections.<String>emptyList(),
            Collections.<String>emptyList(),
            "2026-12-27T15:59:59Z",
            "圣诞快乐 · 感谢每一位陪伴 MarcoTV 的你",
            "从第一行代码到客厅亮起的每一块屏幕，感谢你的信任、包容与真诚反馈。\n"
                + "因为有你们的陪伴，这方纯净、流畅、免费的电视桌面才有了温度。\n"
                + "愿今夜飘雪与暖光常伴左右，祝你与家人圣诞快乐、平安喜乐、万事胜意！",
            "",
            ACTION_NONE,
            "",
            "",
            "",
            "收下圣诞祝福",
            false,
            false
        );
    }

    static String currentPlatform(boolean restricted) {
        return restricted ? "android-tv-restricted" : "android-tv";
    }

    static final class Notice {
        final String id;
        final boolean enabled;
        final boolean blocking;
        final String kind;
        final List<String> platforms;
        final String minSupportedVersion;
        final int minSupportedBuild;
        final String maxAffectedVersion;
        final int maxAffectedBuild;
        final List<String> affectedVersions;
        final List<String> excludeVersions;
        final String expiresAt;
        final String title;
        final String message;
        final String primaryActionLabel;
        final String primaryActionType;
        final String primaryActionUrl;
        final String secondaryActionLabel;
        final String secondaryActionUrl;
        final String dismissLabel;
        final boolean allowRetryCheck;
        final boolean cacheOffline;

        Notice(
            String id,
            boolean enabled,
            boolean blocking,
            String kind,
            List<String> platforms,
            String minSupportedVersion,
            int minSupportedBuild,
            String maxAffectedVersion,
            int maxAffectedBuild,
            List<String> affectedVersions,
            List<String> excludeVersions,
            String expiresAt,
            String title,
            String message,
            String primaryActionLabel,
            String primaryActionType,
            String primaryActionUrl,
            String secondaryActionLabel,
            String secondaryActionUrl,
            String dismissLabel,
            boolean allowRetryCheck,
            boolean cacheOffline
        ) {
            this.id = safeTrim(id);
            this.enabled = enabled;
            this.blocking = blocking;
            this.kind = safeTrim(kind);
            this.platforms = platforms == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(platforms));
            this.minSupportedVersion = safeTrim(minSupportedVersion);
            this.minSupportedBuild = Math.max(0, minSupportedBuild);
            this.maxAffectedVersion = safeTrim(maxAffectedVersion);
            this.maxAffectedBuild = Math.max(0, maxAffectedBuild);
            this.affectedVersions = affectedVersions == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(affectedVersions));
            this.excludeVersions = excludeVersions == null
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<>(excludeVersions));
            this.expiresAt = safeTrim(expiresAt);
            this.title = safeTrim(title);
            this.message = safeTrim(message);
            this.primaryActionLabel = safeTrim(primaryActionLabel);
            this.primaryActionUrl = sanitizeActionUrl(primaryActionUrl);
            this.primaryActionType = normalizeActionType(primaryActionType, this.primaryActionUrl);
            this.secondaryActionLabel = safeTrim(secondaryActionLabel);
            this.secondaryActionUrl = sanitizeActionUrl(secondaryActionUrl);
            String cleanDismiss = safeTrim(dismissLabel);
            this.dismissLabel = cleanDismiss.isEmpty() ? "我知道了" : cleanDismiss;
            this.allowRetryCheck = allowRetryCheck;
            this.cacheOffline = cacheOffline;
        }

        boolean hasVersionConstraint() {
            return !minSupportedVersion.isEmpty()
                || minSupportedBuild > 0
                || !maxAffectedVersion.isEmpty()
                || maxAffectedBuild > 0
                || !affectedVersions.isEmpty();
        }

        String effectiveTitle() {
            if (!title.isEmpty()) return title;
            return blocking ? "版本升级提醒" : "系统公告";
        }

        String effectivePrimaryUrl() {
            if (!primaryActionUrl.isEmpty()) return primaryActionUrl;
            if (!secondaryActionUrl.isEmpty()) return secondaryActionUrl;
            return DEFAULT_OFFICIAL_URL;
        }

        boolean isFestiveChristmas() {
            if (blocking) return false;
            if ("christmas".equalsIgnoreCase(kind) || "christmas_thanks".equalsIgnoreCase(kind)) {
                return true;
            }
            return id.toLowerCase(Locale.ROOT).startsWith("christmas-");
        }

        String effectiveDismissKey() {
            return isFestiveChristmas() ? (id + ":pixar_v2") : id;
        }

        boolean matches(String platform, String currentVersion, int currentBuild, long nowEpochMs) {
            if (!enabled || id.isEmpty()) return false;
            if (title.isEmpty() && message.isEmpty()) return false;
            if (!matchesPlatform(platforms, platform)) return false;
            if (isExpired(expiresAt, nowEpochMs)) return false;
            return matchesVersion(currentVersion, currentBuild);
        }

        boolean matchesVersion(String currentVersion, int currentBuild) {
            String cleanCur = stripVersion(currentVersion);
            for (int i = 0; i < excludeVersions.size(); i++) {
                String ex = stripVersion(excludeVersions.get(i));
                if (!ex.isEmpty() && !cleanCur.isEmpty() && compareSemver(cleanCur, ex) == 0) {
                    return false;
                }
            }
            if (!hasVersionConstraint()) return true;
            for (int i = 0; i < affectedVersions.size(); i++) {
                String af = stripVersion(affectedVersions.get(i));
                if (!af.isEmpty() && !cleanCur.isEmpty() && compareSemver(cleanCur, af) == 0) {
                    return true;
                }
            }
            if (!minSupportedVersion.isEmpty()) {
                if (!cleanCur.isEmpty()) {
                    int cmp = compareSemver(cleanCur, minSupportedVersion);
                    if (cmp < 0) return true;
                    if (cmp == 0 && minSupportedBuild > 0 && currentBuild > 0 && currentBuild < minSupportedBuild) {
                        return true;
                    }
                }
            } else if (minSupportedBuild > 0 && currentBuild > 0 && currentBuild < minSupportedBuild) {
                return true;
            }

            if (!maxAffectedVersion.isEmpty()) {
                if (!cleanCur.isEmpty()) {
                    int cmp = compareSemver(cleanCur, maxAffectedVersion);
                    if (cmp < 0) return true;
                    if (cmp == 0 && (maxAffectedBuild <= 0 || currentBuild <= 0 || currentBuild <= maxAffectedBuild)) {
                        return true;
                    }
                }
            } else if (maxAffectedBuild > 0 && currentBuild > 0 && currentBuild <= maxAffectedBuild) {
                return true;
            }
            return false;
        }

        JSONObject toJson() throws JSONException {
            JSONObject obj = new JSONObject();
            obj.put("id", id);
            obj.put("enabled", enabled);
            obj.put("blocking", blocking);
            obj.put("kind", kind);
            obj.put("platforms", toJsonArray(platforms));
            obj.put("minSupportedVersion", minSupportedVersion);
            obj.put("minSupportedBuild", minSupportedBuild);
            obj.put("maxAffectedVersion", maxAffectedVersion);
            obj.put("maxAffectedBuild", maxAffectedBuild);
            obj.put("affectedVersions", toJsonArray(affectedVersions));
            obj.put("excludeVersions", toJsonArray(excludeVersions));
            obj.put("expiresAt", expiresAt);
            obj.put("title", title);
            obj.put("message", message);
            obj.put("primaryActionLabel", primaryActionLabel);
            obj.put("primaryActionType", primaryActionType);
            obj.put("primaryActionUrl", primaryActionUrl);
            obj.put("secondaryActionLabel", secondaryActionLabel);
            obj.put("secondaryActionUrl", secondaryActionUrl);
            obj.put("dismissLabel", dismissLabel);
            obj.put("allowRetryCheck", allowRetryCheck);
            obj.put("cacheOffline", cacheOffline);
            return obj;
        }

        static Notice fromJson(JSONObject obj) {
            if (obj == null) return null;
            String id = optCleanString(obj, "id");
            if (id.isEmpty()) return null;
            boolean enabled = obj.optBoolean("enabled", true);
            boolean blocking = obj.optBoolean("blocking", false);
            String kind = optCleanString(obj, "kind");
            List<String> platforms = readStringList(obj, "platforms", "platform");
            String minVer = firstNonEmpty(
                optCleanString(obj, "minSupportedVersion"),
                optCleanString(obj, "minVersion")
            );
            int minBuild = firstPositiveInt(
                obj.optInt("minSupportedBuild", 0),
                obj.optInt("minBuild", 0)
            );
            String maxVer = firstNonEmpty(
                optCleanString(obj, "maxAffectedVersion"),
                optCleanString(obj, "maxVersion")
            );
            int maxBuild = firstPositiveInt(
                obj.optInt("maxAffectedBuild", 0),
                obj.optInt("maxBuild", 0)
            );
            List<String> affected = readStringList(obj, "affectedVersions", null);
            List<String> excluded = readStringList(obj, "excludeVersions", null);
            String expiresAt = optCleanString(obj, "expiresAt");
            String title = optCleanString(obj, "title");
            String message = optCleanString(obj, "message");
            if (title.isEmpty() && message.isEmpty()) return null;

            String primaryLabel = optCleanString(obj, "primaryActionLabel");
            String primaryType = optCleanString(obj, "primaryActionType");
            String primaryUrl = optCleanString(obj, "primaryActionUrl");
            String secondaryLabel = optCleanString(obj, "secondaryActionLabel");
            String secondaryUrl = optCleanString(obj, "secondaryActionUrl");
            String dismissLabel = optCleanString(obj, "dismissLabel");
            boolean allowRetry = obj.optBoolean("allowRetryCheck", true);
            boolean cacheOffline = obj.optBoolean("cacheOffline", true);

            return new Notice(
                id, enabled, blocking, kind, platforms,
                minVer, minBuild, maxVer, maxBuild,
                affected, excluded, expiresAt,
                title, message,
                primaryLabel, primaryType, primaryUrl,
                secondaryLabel, secondaryUrl,
                dismissLabel, allowRetry, cacheOffline
            );
        }

        boolean sameVisualContent(Notice other) {
            if (other == null) return false;
            return id.equals(other.id)
                && blocking == other.blocking
                && title.equals(other.title)
                && message.equals(other.message)
                && primaryActionLabel.equals(other.primaryActionLabel)
                && primaryActionType.equals(other.primaryActionType)
                && primaryActionUrl.equals(other.primaryActionUrl)
                && secondaryActionLabel.equals(other.secondaryActionLabel)
                && secondaryActionUrl.equals(other.secondaryActionUrl)
                && dismissLabel.equals(other.dismissLabel)
                && allowRetryCheck == other.allowRetryCheck;
        }
    }

    static final class Evaluation {
        final Notice blockingNotice;
        final Notice dismissibleNotice;

        Evaluation(Notice blockingNotice, Notice dismissibleNotice) {
            this.blockingNotice = blockingNotice;
            this.dismissibleNotice = dismissibleNotice;
        }
    }

    static Evaluation evaluateManifest(
        String rawJson,
        String platform,
        String currentVersion,
        int currentBuild,
        Set<String> dismissedIds,
        long nowEpochMs
    ) {
        if (rawJson == null || rawJson.trim().isEmpty()) {
            throw new IllegalArgumentException("empty notice manifest");
        }
        final JSONObject root;
        try {
            root = new JSONObject(rawJson);
        } catch (JSONException e) {
            throw new IllegalArgumentException("invalid JSON notice manifest", e);
        }
        int schema = root.optInt("schema", -1);
        if (schema != SCHEMA_VERSION) {
            throw new IllegalArgumentException("unsupported notice schema: " + schema);
        }
        if (!root.optBoolean("enabled", true)) {
            return new Evaluation(null, null);
        }
        Object rawNotices = root.opt("notices");
        if (rawNotices == null || rawNotices == JSONObject.NULL) {
            return new Evaluation(null, null);
        }
        if (!(rawNotices instanceof JSONArray)) {
            throw new IllegalArgumentException("notices must be an array");
        }
        JSONArray arr = (JSONArray) rawNotices;
        Notice blocking = null;
        Notice dismissible = null;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item == null) continue;
            Notice notice = Notice.fromJson(item);
            if (notice == null) continue;
            if (!notice.matches(platform, currentVersion, currentBuild, nowEpochMs)) continue;
            if (notice.blocking) {
                if (blocking == null) blocking = notice;
            } else if (dismissible == null && (dismissedIds == null
                    || (!dismissedIds.contains(notice.effectiveDismissKey())
                        && (notice.isFestiveChristmas() || !dismissedIds.contains(notice.id))))) {
                dismissible = notice;
            }
        }
        return new Evaluation(blocking, dismissible);
    }

    static String encodeCachedBlocking(
        Notice notice,
        String cachedVersion,
        int cachedBuild,
        long cachedAtMs
    ) {
        if (notice == null || !notice.blocking || !notice.cacheOffline) return "";
        try {
            JSONObject wrap = new JSONObject();
            wrap.put("schema", SCHEMA_VERSION);
            wrap.put("cachedVersion", safeTrim(cachedVersion));
            wrap.put("cachedBuild", Math.max(0, cachedBuild));
            wrap.put("cachedAtMs", cachedAtMs);
            wrap.put("notice", notice.toJson());
            return wrap.toString();
        } catch (JSONException e) {
            return "";
        }
    }

    static Notice resolveCachedBlocking(
        String rawCachedJson,
        String platform,
        String currentVersion,
        int currentBuild,
        long nowEpochMs
    ) {
        if (rawCachedJson == null || rawCachedJson.trim().isEmpty()) return null;
        try {
            JSONObject wrap = new JSONObject(rawCachedJson);
            if (wrap.optInt("schema", -1) != SCHEMA_VERSION) return null;
            Notice notice = Notice.fromJson(wrap.optJSONObject("notice"));
            if (notice == null || !notice.blocking || !notice.cacheOffline) return null;
            if (!notice.matches(platform, currentVersion, currentBuild, nowEpochMs)) {
                return null;
            }
            if (!notice.hasVersionConstraint()) {
                String cachedVer = optCleanString(wrap, "cachedVersion");
                int cachedBuild = Math.max(0, wrap.optInt("cachedBuild", 0));
                if (isNewerInstalled(cachedVer, cachedBuild, currentVersion, currentBuild)) {
                    return null;
                }
            }
            return notice;
        } catch (JSONException e) {
            return null;
        }
    }

    static Set<String> decodeDismissedIds(String rawJson) {
        LinkedHashSet<String> out = new LinkedHashSet<>();
        if (rawJson == null || rawJson.trim().isEmpty()) return out;
        try {
            JSONArray arr = new JSONArray(rawJson);
            for (int i = 0; i < arr.length(); i++) {
                if (arr.isNull(i)) continue;
                String id = safeTrim(arr.optString(i, ""));
                if (!id.isEmpty()) out.add(id);
            }
        } catch (JSONException ignored) {
            return out;
        }
        return out;
    }

    static String encodeDismissedIds(Set<String> ids, String newlyDismissedId) {
        ArrayList<String> ordered = new ArrayList<>();
        if (ids != null) {
            for (String s : ids) {
                String clean = safeTrim(s);
                if (!clean.isEmpty() && !ordered.contains(clean)) {
                    ordered.add(clean);
                }
            }
        }
        String fresh = safeTrim(newlyDismissedId);
        if (!fresh.isEmpty()) {
            ordered.remove(fresh);
            ordered.add(fresh);
        }
        while (ordered.size() > MAX_DISMISSED_IDS) {
            ordered.remove(0);
        }
        return toJsonArray(ordered).toString();
    }

    static boolean matchesPlatform(List<String> declaredPlatforms, String currentPlatform) {
        if (declaredPlatforms == null || declaredPlatforms.isEmpty()) return true;
        String target = normalizePlatform(currentPlatform);
        boolean sawNonEmpty = false;
        for (int i = 0; i < declaredPlatforms.size(); i++) {
            String raw = normalizePlatform(declaredPlatforms.get(i));
            if (raw.isEmpty()) continue;
            sawNonEmpty = true;
            if ("all".equals(raw) || "*".equals(raw) || "marcotv".equals(raw)) return true;
            if (!target.isEmpty() && target.equals(raw)) return true;
        }
        return !sawNonEmpty;
    }

    static String normalizePlatform(String raw) {
        String s = safeTrim(raw).toLowerCase(Locale.ROOT);
        if ("standard".equals(s) || "tv".equals(s)) return "android-tv";
        if ("restricted".equals(s)) return "android-tv-restricted";
        return s;
    }

    static String stripVersion(String raw) {
        String clean = safeTrim(raw);
        if (!clean.isEmpty() && (clean.charAt(0) == 'v' || clean.charAt(0) == 'V')) {
            clean = clean.substring(1).trim();
        }
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            if (c == '-' || c == '+' || c == ' ') {
                return clean.substring(0, i);
            }
        }
        return clean;
    }

    static int compareSemver(String a, String b) {
        int[] pa = parseSemverParts(a);
        int[] pb = parseSemverParts(b);
        int len = Math.max(pa.length, pb.length);
        for (int i = 0; i < len; i++) {
            int va = i < pa.length ? pa[i] : 0;
            int vb = i < pb.length ? pb[i] : 0;
            if (va < vb) return -1;
            if (va > vb) return 1;
        }
        return 0;
    }

    static boolean isNewerInstalled(
        String previousVersion,
        int previousBuild,
        String currentVersion,
        int currentBuild
    ) {
        String prev = stripVersion(previousVersion);
        String cur = stripVersion(currentVersion);
        if (!prev.isEmpty() && !cur.isEmpty()) {
            int cmp = compareSemver(cur, prev);
            if (cmp > 0) return true;
            if (cmp < 0) return false;
        }
        return previousBuild > 0 && currentBuild > 0 && currentBuild > previousBuild;
    }

    static String sanitizeActionUrl(String rawUrl) {
        String trimmed = safeTrim(rawUrl);
        if (trimmed.isEmpty()) return "";
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (c <= 0x20 || c == 0x7F) return "";
        }
        final URI uri;
        try {
            uri = URI.create(trimmed);
        } catch (IllegalArgumentException e) {
            return "";
        }
        String scheme = uri.getScheme();
        if (scheme == null || !"https".equalsIgnoreCase(scheme)) return "";
        if (uri.getRawUserInfo() != null) return "";
        int port = uri.getPort();
        if (port != -1 && port != 443) return "";
        String host = uri.getHost();
        if (host == null) return "";
        host = host.trim().toLowerCase(Locale.ROOT);
        while (host.endsWith(".")) {
            host = host.substring(0, host.length() - 1);
        }
        if (host.isEmpty() || isPrivateOrLoopbackHost(host)) return "";
        return trimmed;
    }

    static boolean isPrivateOrLoopbackHost(String host) {
        if (host == null || host.isEmpty()) return true;
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if ("localhost".equals(h)
            || h.endsWith(".localhost")
            || h.endsWith(".local")
            || h.endsWith(".internal")) {
            return true;
        }
        if (h.indexOf(':') >= 0) return true;
        Long ipv4 = parseIpv4Numeric(h);
        if (ipv4 != null) {
            long ip = ipv4.longValue();
            int b0 = (int) ((ip >>> 24) & 0xFF);
            int b1 = (int) ((ip >>> 16) & 0xFF);
            if (b0 == 0 || b0 == 10 || b0 == 127) return true;
            if (b0 == 100 && b1 >= 64 && b1 <= 127) return true;
            if (b0 == 169 && b1 == 254) return true;
            if (b0 == 172 && b1 >= 16 && b1 <= 31) return true;
            if (b0 == 192 && b1 == 168) return true;
            if (b0 >= 224) return true;
            return false;
        }
        return h.indexOf('.') < 0;
    }

    private static Long parseIpv4Numeric(String host) {
        String[] parts = host.split("\\.", -1);
        if (parts.length == 0 || parts.length > 4) return null;
        long[] vals = new long[parts.length];
        for (int i = 0; i < parts.length; i++) {
            String p = parts[i];
            if (p.isEmpty()) return null;
            Long parsed = parseIpPart(p);
            if (parsed == null || parsed.longValue() < 0L) return null;
            vals[i] = parsed.longValue();
        }
        if (parts.length == 1) return vals[0] <= 0xFFFFFFFFL ? Long.valueOf(vals[0]) : null;
        if (parts.length == 2) {
            if (vals[0] > 0xFFL || vals[1] > 0xFFFFFFL) return null;
            return Long.valueOf((vals[0] << 24) | vals[1]);
        }
        if (parts.length == 3) {
            if (vals[0] > 0xFFL || vals[1] > 0xFFL || vals[2] > 0xFFFFL) return null;
            return Long.valueOf((vals[0] << 24) | (vals[1] << 16) | vals[2]);
        }
        if (vals[0] > 0xFFL || vals[1] > 0xFFL || vals[2] > 0xFFL || vals[3] > 0xFFL) return null;
        return Long.valueOf((vals[0] << 24) | (vals[1] << 16) | (vals[2] << 8) | vals[3]);
    }

    private static Long parseIpPart(String part) {
        try {
            if (part.startsWith("0x") || part.startsWith("0X")) {
                if (part.length() <= 2) return null;
                return Long.valueOf(Long.parseLong(part.substring(2), 16));
            }
            if (part.length() > 1 && part.charAt(0) == '0') {
                return Long.valueOf(Long.parseLong(part, 8));
            }
            return Long.valueOf(Long.parseLong(part, 10));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static boolean isExpired(String rawIso, long nowEpochMs) {
        String s = safeTrim(rawIso);
        if (s.isEmpty()) return false;
        Long parsed = parseIso8601UtcMs(s);
        return parsed != null && nowEpochMs > parsed.longValue();
    }

    static Long parseIso8601UtcMs(String raw) {
        String s = safeTrim(raw);
        if (s.isEmpty()) return null;
        if (s.endsWith("z")) {
            s = s.substring(0, s.length() - 1) + "Z";
        }
        long tzOffsetMs = 0L;
        String base = s;
        if (s.length() >= 19) {
            int tzIdx = -1;
            for (int i = 19; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '+' || c == '-') {
                    tzIdx = i;
                    break;
                }
            }
            if (tzIdx > 0) {
                Long offset = parseIsoOffsetMs(s.substring(tzIdx));
                if (offset == null) return null;
                tzOffsetMs = offset.longValue();
                base = s.substring(0, tzIdx) + "Z";
            }
        }
        // Normalize variable-length fractional seconds (.5Z / .123456Z -> .500Z / .123Z).
        int dotIdx = base.indexOf('.');
        if (dotIdx > 0 && base.endsWith("Z")) {
            String frac = base.substring(dotIdx + 1, base.length() - 1);
            boolean allDigits = !frac.isEmpty();
            for (int i = 0; i < frac.length(); i++) {
                char c = frac.charAt(i);
                if (c < '0' || c > '9') {
                    allDigits = false;
                    break;
                }
            }
            if (allDigits) {
                String ms = frac.length() >= 3
                    ? frac.substring(0, 3)
                    : (frac + "000").substring(0, 3);
                base = base.substring(0, dotIdx + 1) + ms + "Z";
            }
        }
        String[] patterns = new String[] {
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'",
            "yyyy-MM-dd HH:mm:ss'Z'",
            "yyyy-MM-dd"
        };
        for (String pattern : patterns) {
            SimpleDateFormat fmt = new SimpleDateFormat(pattern, Locale.US);
            fmt.setLenient(false);
            fmt.setTimeZone(TimeZone.getTimeZone("UTC"));
            ParsePosition pos = new ParsePosition(0);
            Date d = fmt.parse(base, pos);
            if (d != null && pos.getErrorIndex() < 0 && pos.getIndex() == base.length()) {
                return Long.valueOf(d.getTime() - tzOffsetMs);
            }
        }
        return null;
    }

    private static Long parseIsoOffsetMs(String tzPart) {
        if (tzPart == null || (tzPart.length() != 6 && tzPart.length() != 5)) return null;
        char signChar = tzPart.charAt(0);
        if (signChar != '+' && signChar != '-') return null;
        int sign = signChar == '-' ? -1 : 1;
        String digits = tzPart.length() == 6
            ? (tzPart.charAt(3) == ':' ? tzPart.substring(1, 3) + tzPart.substring(4, 6) : null)
            : tzPart.substring(1, 5);
        if (digits == null) return null;
        try {
            int hh = Integer.parseInt(digits.substring(0, 2));
            int mm = Integer.parseInt(digits.substring(2, 4));
            if (hh < 0 || hh > 23 || mm < 0 || mm > 59) return null;
            return Long.valueOf(sign * ((hh * 60L) + mm) * 60L * 1000L);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String normalizeActionType(String rawType, String sanitizedUrl) {
        String t = safeTrim(rawType).toLowerCase(Locale.ROOT);
        if (ACTION_UPDATE.equals(t)) return ACTION_UPDATE;
        if (ACTION_URL.equals(t)) return ACTION_URL;
        if (ACTION_NONE.equals(t)) return ACTION_NONE;
        return sanitizedUrl.isEmpty() ? ACTION_NONE : ACTION_URL;
    }

    private static int[] parseSemverParts(String raw) {
        String clean = stripVersion(raw);
        if (clean.isEmpty()) return new int[] {0};
        String[] segs = clean.split("\\.");
        int[] parts = new int[segs.length];
        for (int i = 0; i < segs.length; i++) {
            parts[i] = parseLeadingDigits(segs[i]);
        }
        return parts;
    }

    private static int parseLeadingDigits(String seg) {
        if (seg == null) return 0;
        String s = seg.trim();
        int value = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c < '0' || c > '9') break;
            int digit = c - '0';
            if (value > (Integer.MAX_VALUE - digit) / 10) return Integer.MAX_VALUE;
            value = value * 10 + digit;
        }
        return value;
    }

    private static List<String> readStringList(JSONObject obj, String arrayKey, String singleAliasKey) {
        ArrayList<String> out = new ArrayList<>();
        Object raw = obj.opt(arrayKey);
        if (raw instanceof JSONArray) {
            JSONArray arr = (JSONArray) raw;
            for (int i = 0; i < arr.length(); i++) {
                if (arr.isNull(i)) continue;
                String s = safeTrim(arr.optString(i, ""));
                if (!s.isEmpty()) out.add(s);
            }
        } else if (raw instanceof String) {
            String s = safeTrim((String) raw);
            if (!s.isEmpty()) out.add(s);
        }
        if (out.isEmpty() && singleAliasKey != null) {
            String single = optCleanString(obj, singleAliasKey);
            if (!single.isEmpty()) out.add(single);
        }
        return out;
    }

    private static String optCleanString(JSONObject obj, String key) {
        if (obj == null || key == null || obj.isNull(key)) return "";
        Object val = obj.opt(key);
        if (val == null || val == JSONObject.NULL) return "";
        return safeTrim(String.valueOf(val));
    }

    private static JSONArray toJsonArray(List<String> list) {
        JSONArray arr = new JSONArray();
        if (list != null) {
            for (String item : list) arr.put(item);
        }
        return arr;
    }

    private static String firstNonEmpty(String a, String b) {
        String sa = safeTrim(a);
        return sa.isEmpty() ? safeTrim(b) : sa;
    }

    private static int firstPositiveInt(int a, int b) {
        if (a > 0) return a;
        return Math.max(0, b);
    }

    private static String safeTrim(String s) {
        return s == null ? "" : s.trim();
    }
}
