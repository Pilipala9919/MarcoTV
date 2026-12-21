// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import java.util.Set;

/**
 * Pure platform-free parental lock / app password policy: 4-digit PIN validation,
 * salted SHA-256 verification, and per-app / global launch gating.
 */
final class AppLockPolicy {
    static final String PREFS_NAME = "app_lock";
    static final String KEY_MODE = "mode";
    static final String KEY_SALT = "salt";
    static final String KEY_HASH = "hash";
    static final String KEY_LOCKED_IDS = "locked_ids";

    static final int MODE_OFF = 0;
    static final int MODE_SELECTED = 1;
    static final int MODE_ALL = 2;
    static final int PIN_LENGTH = 4;

    private static final String HASH_DOMAIN = "marcotv:applock:v1:";

    private AppLockPolicy() {}

    static int clampMode(int mode) {
        if (mode <= MODE_OFF) return MODE_OFF;
        if (mode >= MODE_ALL) return MODE_ALL;
        return MODE_SELECTED;
    }

    static boolean isValidPin(String pin) {
        if (pin == null || pin.length() != PIN_LENGTH) return false;
        for (int i = 0; i < PIN_LENGTH; i++) {
            char c = pin.charAt(i);
            if (c < '0' || c > '9') return false;
        }
        return true;
    }

    static String generateSalt() {
        byte[] bytes = new byte[16];
        new SecureRandom().nextBytes(bytes);
        return toHex(bytes);
    }

    static String hashPin(String salt, String pin) {
        if (salt == null || salt.isEmpty() || !isValidPin(pin)) return "";
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] input = (HASH_DOMAIN + salt + ":" + pin).getBytes(StandardCharsets.UTF_8);
            return toHex(md.digest(input));
        } catch (Exception e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }

    static boolean isPinConfigured(String salt, String hash) {
        return salt != null && salt.length() >= 16
                && hash != null && hash.matches("[a-f0-9]{64}");
    }

    static boolean verifyPin(String salt, String expectedHash, String candidate) {
        if (!isPinConfigured(salt, expectedHash) || !isValidPin(candidate)) return false;
        String actual = hashPin(salt, candidate);
        if (actual.length() != expectedHash.length()) return false;
        int diff = 0;
        for (int i = 0; i < actual.length(); i++) {
            diff |= actual.charAt(i) ^ expectedHash.charAt(i);
        }
        return diff == 0;
    }

    /**
     * Determines whether launching {@code targetId} must first pass PIN verification.
     * Home folders open to display their tiles; launching a locked child inside the folder
     * still triggers PIN verification via its own app/input targetId.
     */
    static boolean shouldLockLaunch(int mode, boolean pinConfigured, Set<String> lockedIds,
                                    String targetId, boolean isFolder) {
        if (!pinConfigured || isFolder || targetId == null || targetId.isEmpty()) return false;
        int m = clampMode(mode);
        if (m == MODE_OFF) return false;
        if (m == MODE_ALL) return true;
        return lockedIds != null && lockedIds.contains(targetId);
    }

    static String modeLabel(int mode) {
        int m = clampMode(mode);
        if (m == MODE_ALL) return "锁定全部应用";
        if (m == MODE_SELECTED) return "仅锁定指定应用";
        return "关闭";
    }

    static String modeSummary(int mode, boolean pinConfigured, int lockedCount) {
        if (!pinConfigured || clampMode(mode) == MODE_OFF) return "已关闭";
        if (clampMode(mode) == MODE_ALL) return "已开启 · 全部应用";
        return lockedCount > 0 ? "已开启 · " + lockedCount + " 个应用" : "已开启 · 未选应用";
    }

    private static String toHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            sb.append(String.format(Locale.ROOT, "%02x", b & 0xFF));
        }
        return sb.toString();
    }
}
