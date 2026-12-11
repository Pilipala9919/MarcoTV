// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Offline checks for F3 input source device icons, OEM explicit Intent fallbacks, and backup allowlist. */
public final class InputSourceChecks {
    private static int passed;

    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAIL " + name);
        passed++;
        System.out.println("PASS " + name);
    }

    public static void main(String[] args) {
        // 1. Six vector device icons & labels
        check("six_device_icons_and_labels_match_spec",
                InputSourcePolicy.ICON_KEYS.length == 6
                        && Arrays.equals(InputSourcePolicy.ICON_LABELS,
                        new String[]{"游戏机", "Apple TV", "电脑", "机顶盒", "摄像机", "通用 HDMI"}));

        boolean allValid = true;
        for (String key : InputSourcePolicy.ICON_KEYS) {
            allValid &= InputSourcePolicy.isValidIconKey(key) && key.equals(InputSourcePolicy.normalizeIconKey(key));
        }
        check("icon_validation_accepts_known_and_normalizes_unknown_to_hdmi",
                allValid
                        && !InputSourcePolicy.isValidIconKey("unknown")
                        && !InputSourcePolicy.isValidIconKey("")
                        && !InputSourcePolicy.isValidIconKey(null)
                        && InputSourcePolicy.ICON_HDMI.equals(InputSourcePolicy.normalizeIconKey("bad_icon")));

        // 2. Backup allowlist covers input icon and name, while preserving manual pkg/component cards
        String hdmiId = "com.droidlogic.tvinput/.services.Hdmi1InputService/HW5";
        String oemId = InputSourcePolicy.OEM_FALLBACKS.get(0).cardId();
        check("icon_and_name_included_in_backup_allowlist",
                SettingsCatalog.allowed("cards", "icon:" + hdmiId)
                        && "s".equals(SettingsCatalog.expectedType("cards", "icon:" + hdmiId))
                        && SettingsCatalog.allowed("cards", "icon:" + oemId)
                        && SettingsCatalog.allowed("cards", "name:" + hdmiId)
                        && SettingsCatalog.allowed("cards", "name:" + oemId)
                        && !SettingsCatalog.allowed("cards", "icon:"));

        check("manual_package_component_cards_unaffected",
                SettingsCatalog.allowed("cards", "manual_apps")
                        && SettingsCatalog.allowed("cards", "manual:com.example.manual")
                        && !InputSourcePolicy.isOemFallbackId("com.example.manual")
                        && !InputSourcePolicy.isOemFallbackId("com.example.manual/com.example.manual.Main")
                        && InputSourcePolicy.parseFallbackComponent("com.example.manual/com.example.manual.Main") == null);

        // 3. Brand matching for Xiaomi, Hisense VIDAA, HiSilicon/TPV, and unknown brand
        List<InputSourcePolicy.FallbackCandidate> mi = InputSourcePolicy.candidatesForDevice("Xiaomi", "MiTV", "amlogic", "astp0");
        List<InputSourcePolicy.FallbackCandidate> hisense = InputSourcePolicy.candidatesForDevice("Hisense", "VIDAA", "mt9653", "vidaa");
        List<InputSourcePolicy.FallbackCandidate> hisi = InputSourcePolicy.candidatesForDevice("TPV", "Philips", "hi3751", "hi3751v811");
        List<InputSourcePolicy.FallbackCandidate> unknown = InputSourcePolicy.candidatesForDevice("Generic", "Box", "rk3588", "board");
        check("brand_detection_matches_xiaomi_hisense_hisilicon_tpv",
                !mi.isEmpty() && !hisense.isEmpty() && !hisi.isEmpty() && unknown.isEmpty());

        // 4. Every OEM candidate is explicit, marked 待实测, and has unique isolated oem_input ID
        HashSet<String> cardIds = new HashSet<>();
        boolean allExplicitAndPending = !InputSourcePolicy.OEM_FALLBACKS.isEmpty();
        for (InputSourcePolicy.FallbackCandidate c : InputSourcePolicy.OEM_FALLBACKS) {
            String id = c.cardId();
            String[] parsed = InputSourcePolicy.parseFallbackComponent(id);
            allExplicitAndPending &= c.packageName != null && c.packageName.contains(".")
                    && c.className != null && c.className.contains(".")
                    && "待实测".equals(c.verificationStatus)
                    && InputSourcePolicy.isOemFallbackId(id)
                    && cardIds.add(id)
                    && parsed != null && c.packageName.equals(parsed[0]) && c.className.equals(parsed[1]);
        }
        check("all_oem_fallbacks_are_explicit_unique_and_marked_pending_test", allExplicitAndPending);

        System.out.println("OK " + passed + " input source checks");
    }
}
