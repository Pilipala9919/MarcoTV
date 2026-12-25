// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import com.pilipala.tvhome.RemoteNoticePolicy.Evaluation;
import com.pilipala.tvhome.RemoteNoticePolicy.Notice;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

/** Host JVM checks for MarcoTV RemoteNoticePolicy (Standard and Restricted editions). */
public final class RemoteNoticePolicyChecks {
    private static void check(boolean cond, String msg) {
        if (!cond) throw new AssertionError("FAILED: " + msg);
    }

    public static void main(String[] args) {
        long now = 1767225600000L; // 2026-01-01T00:00:00Z

        check("android-tv".equals(RemoteNoticePolicy.currentPlatform(false)), "standard platform id");
        check("android-tv-restricted".equals(RemoteNoticePolicy.currentPlatform(true)), "restricted platform id");

        String manifest = "{"
            + "\"schema\":1,\"enabled\":true,\"notices\":["
            + "{\"id\":\"tv-ann\",\"blocking\":false,\"platforms\":[\"marcotv\"],\"title\":\"公告\",\"message\":\"欢迎\"},"
            + "{\"id\":\"std-force\",\"blocking\":true,\"kind\":\"force_upgrade\",\"platforms\":[\"standard\"],\"minSupportedVersion\":\"0.27.0\",\"title\":\"请升级\",\"message\":\"老版不可用\",\"primaryActionType\":\"update\",\"primaryActionUrl\":\"https://marcotv.wlj9919.top/\"},"
            + "{\"id\":\"res-force\",\"blocking\":true,\"kind\":\"force_upgrade\",\"platforms\":[\"restricted\"],\"maxAffectedVersion\":\"0.26.0\",\"title\":\"受限版升级\",\"message\":\"请更新\"}"
            + "]}";

        Evaluation stdOld = RemoteNoticePolicy.evaluateManifest(
            manifest, "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now);
        check(stdOld.blockingNotice != null && "std-force".equals(stdOld.blockingNotice.id), "standard old matches std-force");

        Evaluation stdNew = RemoteNoticePolicy.evaluateManifest(
            manifest, "android-tv", "0.27.0", 58, Collections.<String>emptySet(), now);
        check(stdNew.blockingNotice == null, "standard upgraded not blocked");
        check(stdNew.dismissibleNotice != null && "tv-ann".equals(stdNew.dismissibleNotice.id), "standard sees announcement");

        Evaluation resOld = RemoteNoticePolicy.evaluateManifest(
            manifest, "android-tv-restricted", "0.26.0", 57, Collections.<String>emptySet(), now);
        check(resOld.blockingNotice != null && "res-force".equals(resOld.blockingNotice.id), "restricted old matches res-force");

        Evaluation resNew = RemoteNoticePolicy.evaluateManifest(
            manifest, "android-tv-restricted", "0.26.1", 58, Collections.<String>emptySet(), now);
        check(resNew.blockingNotice == null, "restricted upgraded not blocked");

        // Offline cache round-trip and auto-unlock after upgrade
        String cached = RemoteNoticePolicy.encodeCachedBlocking(stdOld.blockingNotice, "0.26.0", 57, now);
        check(RemoteNoticePolicy.resolveCachedBlocking(cached, "android-tv", "0.26.0", 57, now) != null, "offline cache locks same old version");
        check(RemoteNoticePolicy.resolveCachedBlocking(cached, "android-tv", "0.27.0", 58, now) == null, "offline cache auto-unlocks after upgrade");

        // Disabled manifest unlocks
        Evaluation disabled = RemoteNoticePolicy.evaluateManifest(
            "{\"schema\":1,\"enabled\":false,\"notices\":[{\"id\":\"x\",\"blocking\":true,\"title\":\"t\",\"message\":\"m\"}]}",
            "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now);
        check(disabled.blockingNotice == null && disabled.dismissibleNotice == null, "disabled root clears notices");

        // Invalid schema throws
        boolean threw = false;
        try {
            RemoteNoticePolicy.evaluateManifest("{\"schema\":9,\"notices\":[]}", "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now);
        } catch (IllegalArgumentException expected) {
            threw = true;
        }
        check(threw, "invalid schema must throw");

        // Action URL validation
        check("https://marcotv.wlj9919.top/".equals(RemoteNoticePolicy.sanitizeActionUrl("https://marcotv.wlj9919.top/")), "public https allowed");
        check("".equals(RemoteNoticePolicy.sanitizeActionUrl("http://marcotv.wlj9919.top/")), "http rejected");
        check("".equals(RemoteNoticePolicy.sanitizeActionUrl("https://localhost/")), "localhost rejected");
        String loopback = "https://" + "127" + ".0.0.1/";
        String lan = "https://" + "192" + ".168.0.1/";
        check("".equals(RemoteNoticePolicy.sanitizeActionUrl(loopback)), "loopback rejected");
        check("".equals(RemoteNoticePolicy.sanitizeActionUrl(lan)), "private IPv4 rejected");
        check("".equals(RemoteNoticePolicy.sanitizeActionUrl("https://[::1]/")), "IPv6 literal rejected");

        // Dismissed IDs cap
        Set<String> dismissed = new HashSet<>();
        for (int i = 0; i < 75; i++) {
            dismissed = RemoteNoticePolicy.decodeDismissedIds(
                RemoteNoticePolicy.encodeDismissedIds(dismissed, "n-" + i));
        }
        check(dismissed.size() == RemoteNoticePolicy.MAX_DISMISSED_IDS, "dismissed ids capped");
        check(dismissed.contains("n-74"), "latest dismissed retained");

        // ISO-8601 fractional-second, lowercase z, and date-only UTC expiry
        String expManifest = "{\"schema\":1,\"enabled\":true,\"notices\":["
            + "{\"id\":\"exp-z\",\"blocking\":true,\"expiresAt\":\"2025-12-31T23:59:59.5z\",\"title\":\"old\",\"message\":\"old\"},"
            + "{\"id\":\"live-us\",\"blocking\":true,\"expiresAt\":\"2026-01-01T00:00:00.123456Z\",\"title\":\"live\",\"message\":\"live\"}"
            + "]}";
        Evaluation expEval = RemoteNoticePolicy.evaluateManifest(
            expManifest, "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now);
        check(expEval.blockingNotice != null && "live-us".equals(expEval.blockingNotice.id),
            "fractional-second and lowercase z timestamps parsed accurately");

        String dateOnly = "{\"schema\":1,\"enabled\":true,\"notices\":[{\"id\":\"d1\",\"blocking\":true,\"expiresAt\":\"2026-01-01\",\"title\":\"t\",\"message\":\"m\"}]}";
        check(RemoteNoticePolicy.evaluateManifest(dateOnly, "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now).blockingNotice != null,
            "date-only active at UTC midnight");
        check(RemoteNoticePolicy.evaluateManifest(dateOnly, "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now + 1000L).blockingNotice == null,
            "date-only expired after UTC midnight");

        String naiveExp = "{\"schema\":1,\"enabled\":true,\"notices\":[{\"id\":\"naive\",\"blocking\":true,\"expiresAt\":\"2025-12-31T12:00:00\",\"title\":\"t\",\"message\":\"m\"}]}";
        check(RemoteNoticePolicy.evaluateManifest(naiveExp, "android-tv", "0.26.0", 57, Collections.<String>emptySet(), now).blockingNotice != null,
            "naive datetime must not prefix-match yyyy-MM-dd");

        // Festive Christmas notice: upgrade-safe animation dismiss key & expiry
        Notice xmas = RemoteNoticePolicy.defaultChristmas2026Notice();
        long xmasDay = 1798176000000L; // 2026-12-25T05:20:00Z
        check(xmas.isFestiveChristmas(), "default Christmas notice recognized as festive");
        check("christmas-thanks-2026:pixar_v2".equals(xmas.effectiveDismissKey()), "festive notice uses Pixar v2 dismiss key");
        check(xmas.matches("android-tv", "0.26.2", 59, xmasDay), "Christmas notice matches standard on Dec 25");
        check(xmas.matches("android-tv-restricted", "0.26.2", 59, xmasDay), "Christmas notice matches restricted on Dec 25");
        String xmasManifest = "{\"schema\":1,\"enabled\":true,\"notices\":[" + xmas.toJson().toString() + "]}";
        Set<String> legacyDismissedOnly = Collections.singleton("christmas-thanks-2026");
        Evaluation upgradedEval = RemoteNoticePolicy.evaluateManifest(
            xmasManifest, "android-tv", "0.26.2", 59, legacyDismissedOnly, xmasDay);
        check(upgradedEval.dismissibleNotice != null, "user upgrading from text-only 0.26.1 still sees animated Christmas showcase once");
        Set<String> animDismissed = new HashSet<String>();
        animDismissed.add("christmas-thanks-2026");
        animDismissed.add("christmas-thanks-2026:pixar_v2");
        Evaluation afterAnimDismiss = RemoteNoticePolicy.evaluateManifest(
            xmasManifest, "android-tv", "0.26.2", 59, animDismissed, xmasDay);
        check(afterAnimDismiss.dismissibleNotice == null, "dismissing animated Christmas showcase suppresses repeat popups");

        System.out.println("MarcoTV RemoteNoticePolicyChecks: ALL PASSED");
    }
}
