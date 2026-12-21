// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Exercises the actual upgrade policy and ordering resolver without Android or user data. */
public final class SettingsMigrationChecks {
    static int passed;
    static void check(String name,boolean ok){if(!ok)throw new AssertionError(name);passed++;System.out.println("PASS "+name);}
    static String root(String saved){return MenuOrder.encode(MenuOrder.resolve(saved,SettingsCatalog.ROOT_IDS),SettingsCatalog.ROOT_IDS);}
    public static void main(String[] args){
        Map<String,Object> old=new HashMap<>();
        check("fresh_install_uses_new_default",root(SettingsCatalog.migration(old).get("main_v2")).equals("appearance|apps|recents|playback|device|startup|maintenance|phone"));
        old.put("main","diagnostics|backup|hidden|device|clock|wallpapers|local_wallpaper|cards|startup|recents|about");
        old.put("clock","dim|normal_size|wait");old.put("cards","labels|radius|zoom");old.put("untouched","value");
        Map<String,Object> before=new HashMap<>(old);Map<String,String> update=SettingsCatalog.migration(old);
        check("migration_does_not_mutate_input",old.equals(before));
        check("groups_preserve_first_old_occurrence",root(update.get("main_v2")).equals("maintenance|apps|device|appearance|startup|recents|playback|phone"));
        check("merged_wallpaper_entries_appear_once",update.get("appearance").equals("clock|wallpaper|cards"));
        check("maintenance_preserves_old_preference",update.get("maintenance").equals("diagnostics|backup|about"));
        old.putAll(update);
        check("migration_is_idempotent",SettingsCatalog.migration(old).isEmpty());
        check("existing_nested_sort_unchanged",old.get("clock").equals(before.get("clock"))&&old.get("cards").equals(before.get("cards")));
        check("unrelated_preferences_unchanged",old.get("untouched").equals("value"));
        old.remove("main_v2");old.put("appearance","cards|clock|wallpaper");old.put("maintenance","about|backup");
        update=SettingsCatalog.migration(old);
        check("partial_migration_keeps_new_nested_orders",!update.containsKey("appearance")&&!update.containsKey("maintenance"));
        check("unknown_legacy_ids_are_ignored",SettingsCatalog.migrateRoot("missing|clock|clock|unknown|cards").equals("appearance"));
        check("removed_items_drop_and_new_items_append",MenuOrder.encode(MenuOrder.resolve("startup|sound|network|info|sound",new String[]{"network","sound"}),new String[]{"network","sound"}).equals("sound|network"));
        check("unknown_only_root_falls_back",root(SettingsCatalog.migrateRoot("obsolete")).equals(root("")));
        // Restoring a legacy backup removes all allowlisted new order keys before upgrading again.
        Map<String,Object> restored=new HashMap<>(old);for(String key:SettingsCatalog.ORDER_KEYS)restored.remove(key);
        restored.put("main","hidden|recents|clock");update=SettingsCatalog.migration(restored);
        check("old_backup_replaces_previous_new_root",root(update.get("main_v2")).startsWith("apps|recents|appearance|"));
        check("new_backup_marker_blocks_remigration",SettingsCatalog.migration(Collections.singletonMap("main_v2","device|apps")).isEmpty());
        check("all_new_order_groups_are_backup_allowed",SettingsCatalog.ORDER_KEYS.containsAll(Arrays.asList("main_v2","appearance","apps","maintenance","task_style","health","diagnostics","playback","backup","wallpaper")));
        check("two_cards_with_same_label_have_distinct_pages",!SettingsCatalog.scope("card","fixture.one").equals(SettingsCatalog.scope("card","fixture.two")));
        boolean specsValid=SettingsCatalog.INT_SPECS.size()>=26;
        for(Map.Entry<String,int[]> entry:SettingsCatalog.INT_SPECS.entrySet()){
            String k=entry.getKey();
            int[] spec=entry.getValue();
            int[] r=SettingsCatalog.range(k);
            int def=SettingsCatalog.defaultValue(k,-999);
            specsValid&=spec.length==3&&r[0]==spec[0]&&r[1]==spec[1]&&r[0]<=def&&def<=r[1]
                    &&SettingsCatalog.HOME_KEYS.contains(k)&&SettingsCatalog.allowed("home",k)
                    &&"i".equals(SettingsCatalog.expectedType("home",k));
        }
        check("all_integer_settings_have_valid_bounds_and_backup_allowlist",specsValid);
        check("backup_allowlist_rejects_sensitive_and_unlisted_keys",
                !SettingsCatalog.allowed("system_integration","adb_restore")
                &&!SettingsCatalog.allowed("home","adb_restore")
                &&!SettingsCatalog.allowed("home","wallpaper")
                &&!SettingsCatalog.allowed("home","wallpaper_video")
                &&SettingsCatalog.allowed("home","wallpaper_id")
                &&"s".equals(SettingsCatalog.expectedType("home","wallpaper_id"))
                &&SettingsCatalog.allowed("home","ambient_pure_wallpaper")
                &&"b".equals(SettingsCatalog.expectedType("home","ambient_pure_wallpaper"))
                &&!SettingsCatalog.allowed("home","opened:")
                &&SettingsCatalog.allowed("home","opened:com.example.tv")
                &&"l".equals(SettingsCatalog.expectedType("home","opened:com.example.tv"))
                &&"b".equals(SettingsCatalog.expectedType("home","ambient_enabled"))
                &&"s".equals(SettingsCatalog.expectedType("home","tv_sort"))
                &&SettingsCatalog.allowed("cards","favorites")
                &&"set".equals(SettingsCatalog.expectedType("cards","favorites"))
                &&SettingsCatalog.allowed("cards","pin_order")
                &&"s".equals(SettingsCatalog.expectedType("cards","pin_order"))
                &&SettingsCatalog.allowed("cards","cover:com.example.tv")
                &&"s".equals(SettingsCatalog.expectedType("cards","cover:com.example.tv"))
                &&!SettingsCatalog.allowed("cards","cover:")
                &&SettingsCatalog.allowed("cards","size:com.example.tv")
                &&SettingsCatalog.allowed("cards","size:com.droidlogic.tvinput/.services.Hdmi1InputService/HW5")
                &&"s".equals(SettingsCatalog.expectedType("cards","size:com.example.tv"))
                &&!SettingsCatalog.allowed("cards","size:")
                &&SettingsCatalog.validCardSize("0,0,-1,-1")
                &&SettingsCatalog.validCardSize("130,110,45,24")
                &&!SettingsCatalog.validCardSize("50,100,0,0")
                &&!SettingsCatalog.validCardSize("100,200,0,0")
                &&!SettingsCatalog.validCardSize("100,100,120,0")
                &&!SettingsCatalog.validCardSize("100,100,0,99")
                &&!SettingsCatalog.validCardSize("bad")
                &&SettingsCatalog.allowed("home","recent_enabled")
                &&"b".equals(SettingsCatalog.expectedType("home","recent_enabled"))
                &&SettingsCatalog.allowed("home","recent_wake")
                &&"b".equals(SettingsCatalog.expectedType("home","recent_wake"))
                &&SettingsCatalog.allowed("home","weather_enabled")
                &&"b".equals(SettingsCatalog.expectedType("home","weather_enabled"))
                &&SettingsCatalog.allowed("home","ambient_weather")
                &&"b".equals(SettingsCatalog.expectedType("home","ambient_weather"))
                &&SettingsCatalog.allowed("home","clock_color_mode")
                &&"i".equals(SettingsCatalog.expectedType("home","clock_color_mode"))
                &&Arrays.equals(SettingsCatalog.range("clock_color_mode"),new int[]{0,9})
                &&SettingsCatalog.allowed("home","weather_size")
                &&"i".equals(SettingsCatalog.expectedType("home","weather_size"))
                &&Arrays.equals(SettingsCatalog.range("weather_size"),new int[]{75,135})
                &&SettingsCatalog.allowed("cast","cast_mode")
                &&"i".equals(SettingsCatalog.expectedType("cast","cast_mode"))
                &&Arrays.equals(SettingsCatalog.range("cast_mode"),new int[]{0,2})
                &&SettingsCatalog.allowed("cast","cast_confirm")
                &&"b".equals(SettingsCatalog.expectedType("cast","cast_confirm"))
                &&!SettingsCatalog.allowed("cast","cast_uuid")
                &&!SettingsCatalog.allowed("menu_order","unknown_page"));
        check("folder_keys_allowlisted_and_validated_for_backup_and_old_restore",
                SettingsCatalog.allowed("cards","folders")
                &&"set".equals(SettingsCatalog.expectedType("cards","folders"))
                &&SettingsCatalog.allowed("cards","folder:media_1")
                &&"s".equals(SettingsCatalog.expectedType("cards","folder:media_1"))
                &&SettingsCatalog.allowed("cards","name:folder:media_1")
                &&!SettingsCatalog.allowed("cards","folder:")
                &&!SettingsCatalog.allowed("cards","folder:../bad")
                &&SettingsCatalog.validFolderId("folder:abc_123-x")
                &&!SettingsCatalog.validFolderId("folder:UPPER")
                &&SettingsCatalog.validFolderMembers("com.a|com.b|com.c")
                &&!SettingsCatalog.validFolderMembers("")
                &&!SettingsCatalog.validFolderMembers("com.a|com.a")
                &&!SettingsCatalog.validFolderMembers("com.a|folder:nested"));
        String validCover="cover-0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef.jpg";
        check("backup_image_name_allowlist_blocks_traversal_and_bad_names",
                SettingsCatalog.imageName("wallpaper-image")
                &&SettingsCatalog.imageName(validCover)
                &&!SettingsCatalog.imageName("../wallpaper-image")
                &&!SettingsCatalog.imageName("images/"+validCover)
                &&!SettingsCatalog.imageName(validCover.toUpperCase(Locale.ROOT))
                &&!SettingsCatalog.imageName("cover-0123.jpg")
                &&!SettingsCatalog.imageName("wallpaper-image.png"));
        // Verify Apple TV-style reorganized settings taxonomy integrity.
        check("taxonomy_has_five_flat_categories",SettingsTaxonomy.CATEGORIES.length==5
                &&SettingsTaxonomy.indexOfCategory("general")==0
                &&SettingsTaxonomy.indexOfCategory("apps")==1
                &&SettingsTaxonomy.indexOfCategory("home")==2
                &&SettingsTaxonomy.indexOfCategory("network")==3
                &&SettingsTaxonomy.indexOfCategory("system")==4);
        Set<String> catIds=new HashSet<>(),itemKeys=new HashSet<>();
        boolean taxonomyValid=true;
        int inlineToggles=0;
        for(SettingsTaxonomy.Category cat:SettingsTaxonomy.CATEGORIES){
            taxonomyValid&=cat.id!=null&&!cat.id.isEmpty()&&catIds.add(cat.id)
                    &&cat.title!=null&&!cat.title.isEmpty()
                    &&cat.subtitle!=null&&!cat.subtitle.isEmpty()
                    &&cat.summary!=null&&!cat.summary.isEmpty()
                    &&cat.sections.length>0;
            for(SettingsTaxonomy.Section sec:cat.sections){
                taxonomyValid&=sec.title!=null&&!sec.title.isEmpty()&&sec.items.length>0;
                for(SettingsTaxonomy.Item item:sec.items){
                    taxonomyValid&=item.key!=null&&!item.key.isEmpty()&&itemKeys.add(item.key)
                            &&item.title!=null&&!item.title.isEmpty()
                            &&item.hint!=null&&!item.hint.isEmpty()
                            &&item.kind>=0&&item.kind<=3;
                    if(item.kind==SettingsTaxonomy.Item.TOGGLE)inlineToggles++;
                }
            }
        }
        check("taxonomy_categories_sections_and_items_are_unique_and_complete",taxonomyValid&&SettingsTaxonomy.totalItems()==itemKeys.size()&&inlineToggles>=6);
        check("settings_has_single_app_management_entry",SettingsTaxonomy.findItem("app_manager")==null
                &&SettingsTaxonomy.findItem("all_apps").hint.contains("长按"));
        boolean coreCovered=true;
        for(String required:new String[]{"magic_desktop","wallpaper","weather","left_edge_menu_enabled","ambient_enabled","ambient_pure_wallpaper","ambient_sleep","ambient_preview",
                "add_app","all_apps","tv_sort","pinned_cards","favorite_cards","hidden_cards","now_playing","playback_source",
                "default_home","home_compat","home_gestures","restore_home","boot_home","recent_wake","recent_enabled","recent_open","recent_style",
                "wifi","cast","phone","sound","updates","health_status","backup","diagnostics","adb_restore","contact_author","guide","device_info","about"}){
            coreCovered&=SettingsTaxonomy.findItem(required)!=null;
        }
        check("taxonomy_covers_every_existing_launcher_setting",coreCovered
                &&SettingsTaxonomy.findItem("app_lock")!=null
                &&SettingsCatalog.allowed("home","left_edge_menu_enabled")
                &&"b".equals(SettingsCatalog.expectedType("home","left_edge_menu_enabled"))
                &&!SettingsCatalog.allowed("app_lock","hash")
                &&!SettingsCatalog.allowed("home","local_wallpaper_dir"));
        // Issue #16: Parental mode / AppLockPolicy unit checks
        String salt=AppLockPolicy.generateSalt();
        String hash=AppLockPolicy.hashPin(salt,"2580");
        Set<String> lockedSet=new HashSet<>(Collections.singletonList("com.video.app"));
        check("app_lock_pin_validation_and_salted_verification",
                AppLockPolicy.isValidPin("0000")
                &&AppLockPolicy.isValidPin("2580")
                &&!AppLockPolicy.isValidPin("123")
                &&!AppLockPolicy.isValidPin("12345")
                &&!AppLockPolicy.isValidPin("12a4")
                &&AppLockPolicy.isPinConfigured(salt,hash)
                &&AppLockPolicy.verifyPin(salt,hash,"2580")
                &&!AppLockPolicy.verifyPin(salt,hash,"2581")
                &&!AppLockPolicy.verifyPin("different-salt-0000",hash,"2580"));
        check("app_lock_launch_gating_modes_and_folders",
                !AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_OFF,true,lockedSet,"com.video.app",false)
                &&!AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_ALL,false,lockedSet,"com.video.app",false)
                &&AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_SELECTED,true,lockedSet,"com.video.app",false)
                &&!AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_SELECTED,true,lockedSet,"com.other.app",false)
                &&AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_ALL,true,lockedSet,"com.other.app",false)
                &&!AppLockPolicy.shouldLockLaunch(AppLockPolicy.MODE_ALL,true,lockedSet,"folder:media",true)
                &&"已关闭".equals(AppLockPolicy.modeSummary(AppLockPolicy.MODE_OFF,true,1))
                &&"已开启 · 1 个应用".equals(AppLockPolicy.modeSummary(AppLockPolicy.MODE_SELECTED,true,1))
                &&"已开启 · 全部应用".equals(AppLockPolicy.modeSummary(AppLockPolicy.MODE_ALL,true,0)));
        SettingsTaxonomy.Item contactItem=SettingsTaxonomy.findItem("contact_author");
        check("taxonomy_contact_author_lists_socials_and_community_group",
                contactItem!=null
                &&"联系与反馈作者".equals(contactItem.title)
                &&contactItem.hint.contains("PILIPALA来信")
                &&contactItem.hint.contains("小红书")&&contactItem.hint.contains("B站")
                &&contactItem.hint.contains("抖音")&&contactItem.hint.contains("公众号")&&contactItem.hint.contains("视频号")
                &&contactItem.hint.contains("官网交流群"));
        System.out.println("OK "+passed+" settings migration checks");
    }
}
