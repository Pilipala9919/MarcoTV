// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.SharedPreferences;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java offline checks for C3 NotificationRevivePolicy: default OFF, strict safety gates,
 * cooldown, backup exclusion, and SettingsTaxonomy registration.
 */
final class NotificationReviveChecks {
    private static int passed;

    private static void check(boolean cond, String name) {
        if (!cond) throw new AssertionError("FAILED: " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        checkDefaultsAndPersistence();
        checkTriggerPositiveAndCooldown();
        checkAllSafetyGates();
        checkBackupExclusionAndTaxonomy();
        System.out.println("ALL " + passed + " NotificationReviveChecks PASSED");
    }

    private static void checkDefaultsAndPersistence() {
        check("notification_quick_revive".equals(NotificationRevivePolicy.PREF_KEY), "pref_key_constant");
        check(!NotificationRevivePolicy.DEFAULT_ENABLED, "default_disabled");
        check(NotificationRevivePolicy.QUICK_REVIVE_DELAY_MS == 500L, "quick_revive_delay_500ms");
        check(NotificationRevivePolicy.COOLDOWN_MS == 15_000L, "cooldown_15s");
        check(!NotificationRevivePolicy.isEnabled(null), "null_prefs_disabled");

        MapPrefs prefs = new MapPrefs();
        check(!NotificationRevivePolicy.isEnabled(prefs), "empty_prefs_default_disabled");
        NotificationRevivePolicy.setEnabled(prefs, true);
        check(NotificationRevivePolicy.isEnabled(prefs), "opt_in_persists_true");
        NotificationRevivePolicy.setEnabled(prefs, false);
        check(!NotificationRevivePolicy.isEnabled(prefs), "opt_out_persists_false");
        NotificationRevivePolicy.setEnabled(null, true);
        check(true, "set_enabled_null_safe");
    }

    private static void checkTriggerPositiveAndCooldown() {
        check(NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, true, false, 10_000L, -1L),
                "triggers_when_all_gates_pass_first_time");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, true, false, 24_999L, 10_000L),
                "blocked_inside_15s_cooldown");
        check(NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, true, false, 25_000L, 10_000L),
                "allowed_at_exact_15s_cooldown_boundary");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, true, false, 5_000L, 10_000L),
                "blocked_on_clock_rewind");
    }

    private static void checkAllSafetyGates() {
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                false, true, true, false, false, true, false, false, true, false, 30_000L, -1L),
                "blocked_when_default_off");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, false, true, false, false, true, false, false, true, false, 30_000L, -1L),
                "blocked_when_direct_boot_locked");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, false, false, false, true, false, false, true, false, 30_000L, -1L),
                "blocked_when_home_compat_off");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, true, false, true, false, false, true, false, 30_000L, -1L),
                "blocked_when_paused");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, true, true, false, false, true, false, 30_000L, -1L),
                "blocked_when_compat_reset_pending");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, false, false, false, true, false, 30_000L, -1L),
                "blocked_when_service_not_enabled_preserving_standby_and_consent");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, true, false, true, false, 30_000L, -1L),
                "blocked_when_home_key_service_already_connected");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, true, true, false, 30_000L, -1L),
                "blocked_when_recovery_already_running");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, false, false, 30_000L, -1L),
                "blocked_when_not_authorized");
        check(!NotificationRevivePolicy.shouldTriggerQuickRevive(
                true, true, true, false, false, true, false, false, true, true, 30_000L, -1L),
                "blocked_when_own_rebind_in_progress");
    }

    private static void checkBackupExclusionAndTaxonomy() {
        check(!SettingsCatalog.allowed("home", NotificationRevivePolicy.PREF_KEY),
                "excluded_from_home_backup_allowlist");
        check(!SettingsCatalog.allowed("system_integration", NotificationRevivePolicy.PREF_KEY),
                "excluded_from_system_integration_backup_allowlist");

        SettingsTaxonomy.Category sys = SettingsTaxonomy.CATEGORIES[SettingsTaxonomy.SYSTEM];
        boolean found = false;
        for (SettingsTaxonomy.Section s : sys.sections) {
            if (!"诊断与高级恢复".equals(s.title)) continue;
            for (SettingsTaxonomy.Item item : s.items) {
                if ("notification_quick_revive".equals(item.key)) {
                    found = item.kind == SettingsTaxonomy.Item.TOGGLE
                            && item.title.contains("实验")
                            && item.hint.contains("默认关闭")
                            && item.hint.contains("不新增权限")
                            && item.hint.contains("不触碰其他应用服务");
                }
            }
        }
        check(found, "taxonomy_registers_experimental_default_off_toggle");
    }

    private static final class MapPrefs implements SharedPreferences {
        final Map<String, Object> data = new HashMap<>();
        @Override public Map<String, ?> getAll() { return new HashMap<>(data); }
        @Override public String getString(String k, String d) { Object v = data.get(k); return v instanceof String ? (String) v : d; }
        @Override public Set<String> getStringSet(String k, Set<String> d) { return d; }
        @Override public int getInt(String k, int d) { Object v = data.get(k); return v instanceof Integer ? (Integer) v : d; }
        @Override public long getLong(String k, long d) { Object v = data.get(k); return v instanceof Long ? (Long) v : d; }
        @Override public float getFloat(String k, float d) { Object v = data.get(k); return v instanceof Float ? (Float) v : d; }
        @Override public boolean getBoolean(String k, boolean d) { Object v = data.get(k); return v instanceof Boolean ? (Boolean) v : d; }
        @Override public boolean contains(String k) { return data.containsKey(k); }
        @Override public Editor edit() { return new MapEditor(); }
        @Override public void registerOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}
        @Override public void unregisterOnSharedPreferenceChangeListener(OnSharedPreferenceChangeListener l) {}

        private final class MapEditor implements Editor {
            final Map<String, Object> staged = new HashMap<>();
            final Set<String> removed = new HashSet<>();
            boolean clear;
            @Override public Editor putString(String k, String v) { staged.put(k, v); return this; }
            @Override public Editor putStringSet(String k, Set<String> v) { staged.put(k, v); return this; }
            @Override public Editor putInt(String k, int v) { staged.put(k, v); return this; }
            @Override public Editor putLong(String k, long v) { staged.put(k, v); return this; }
            @Override public Editor putFloat(String k, float v) { staged.put(k, v); return this; }
            @Override public Editor putBoolean(String k, boolean v) { staged.put(k, v); return this; }
            @Override public Editor remove(String k) { removed.add(k); return this; }
            @Override public Editor clear() { clear = true; return this; }
            @Override public boolean commit() { apply(); return true; }
            @Override public void apply() {
                if (clear) data.clear();
                for (String k : removed) data.remove(k);
                data.putAll(staged);
            }
        }
    }
}
