// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.*;

/** Stable settings identities and deterministic migration; independent of labels and Android. */
final class SettingsCatalog {
    static final String[] ROOT_IDS={"appearance","apps","recents","playback","device","startup","maintenance","phone"};
    static final String[] ROOT_LABELS={"桌面与外观","应用与分类","最近任务","正在播放","网络与声音","系统与启动","维护与帮助","Marco 互联"};
    static final Set<String> ORDER_KEYS=Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            "main","main_v2","clock","device","startup","cards","appearance","apps","wallpaper",
            "maintenance","recents","task_style","playback","diagnostics","health","backup","updates")));
    static final Map<String,int[]> INT_SPECS;
    static final Set<String> HOME_KEYS;
    static {
        Map<String,int[]> specs=new LinkedHashMap<>();
        specs.put("card_row_position",new int[]{0,100,75});
        specs.put("card_width",new int[]{60,160,100});
        specs.put("card_height",new int[]{70,130,100});
        specs.put("card_depth",new int[]{0,100,0});
        specs.put("card_radius",new int[]{0,90,32});
        specs.put("focus_scale",new int[]{0,30,16});
        specs.put("label_opacity",new int[]{0,100,0});
        specs.put("card_surface",new int[]{0,100,55});
        specs.put("motion_duration",new int[]{120,500,260});
        specs.put("focus_damping_mode",new int[]{0,1,0});
        specs.put("performance_tier_override",new int[]{0,3,0});
        specs.put("clock_style",new int[]{0,3,0});
        specs.put("clock_color_mode",new int[]{0,9,0});
        specs.put("clock_hue",new int[]{0,360,210});
        specs.put("clock_lightness",new int[]{15,95,82});
        specs.put("clock_shadow",new int[]{0,100,35});
        specs.put("weather_source",new int[]{0,2,0});
        specs.put("weather_precip_mode",new int[]{0,2,1});
        specs.put("weather_size",new int[]{75,135,100});
        specs.put("clock_tilt",new int[]{0,14,10});
        specs.put("clock_size",new int[]{36,160,68});
        specs.put("idle_seconds",new int[]{0,600,30});
        specs.put("ambient_clock_size",new int[]{100,280,176});
        specs.put("ambient_clock_brightness",new int[]{40,100,100});
        specs.put("ambient_dim",new int[]{0,100,72});
        specs.put("ambient_transition",new int[]{1,30,3});
        specs.put("ambient_source",new int[]{0,1,0});
        specs.put("ambient_sleep_minutes",new int[]{0,240,60});
        specs.put("wallpaper_dim",new int[]{0,100,10});
        specs.put("wallpaper_builtin",new int[]{0,3,0});
        specs.put("recent_size",new int[]{60,120,100});
        specs.put("recent_spacing",new int[]{80,360,210});
        specs.put("recent_tilt",new int[]{0,18,7});
        specs.put("recent_radius",new int[]{8,80,36});
        specs.put("recent_dim",new int[]{0,90,65});
        specs.put("recent_duration",new int[]{120,700,260});
        specs.put("recent_limit",new int[]{3,20,10});
        specs.put("recent_double_ms",new int[]{200,700,400});
        specs.put("auto_launch_kind",new int[]{0,1,0});
        specs.put("now_playing_style",new int[]{0,1,0});
        specs.put("festive_dress_mode",new int[]{0,2,0});
        INT_SPECS=Collections.unmodifiableMap(specs);
        Set<String> home=new LinkedHashSet<>(specs.keySet());
        home.addAll(Arrays.asList("auto_compose_tiles","control_center_enabled","left_edge_menu_enabled","launch_transition_enabled","key_sound_enabled","auto_launch_id","auto_launch_label","ambient_enabled","ambient_pure_wallpaper","ambient_weather","weather_enabled","weather_show_icon","weather_show_current","weather_show_range","weather_show_city","weather_icon_colorful","now_playing","recent_enabled","recent_wake","tv_sort","wallpaper_label","wallpaper_id","order_tv","order_inputs","order_favorites","order_other"));
        HOME_KEYS=Collections.unmodifiableSet(home);
    }
    static int[] range(String key){
        if("cast_mode".equals(key))return new int[]{0,2};
        int[] spec=INT_SPECS.get(key);
        return spec!=null?new int[]{spec[0],spec[1]}:new int[]{0,100};
    }
    static int defaultValue(String key,int fallback){
        if("cast_mode".equals(key))return 1;
        int[] spec=INT_SPECS.get(key);
        return spec!=null?spec[2]:fallback;
    }
    static boolean allowed(String group,String key){
        if(group==null||key==null)return false;
        if(group.equals("home"))return HOME_KEYS.contains(key)
                ||(key.startsWith("opened:")&&key.length()>7&&key.length()<=507)
                ||key.matches("order_group:[a-z0-9_-]{1,64}");
        if(group.equals("cards"))return Arrays.asList("favorites","hidden","pinned","manual_apps","pin_order","folders",
                "shelf_order","shelf_hidden","shelf_custom_ids",
                "shelf_tv_add","shelf_tv_remove","shelf_other_remove").contains(key)
                ||key.matches("(name|cover|manual|size|icon|hdmi_port):.{1,500}")||validFolderId(key)
                ||validCustomGroupId(key)||key.matches("gname:group:[a-z0-9_-]{1,64}");
        if(group.equals("cast"))return key.equals("cast_mode")||key.equals("cast_confirm");
        return group.equals("menu_order")&&ORDER_KEYS.contains(key);
    }
    static String expectedType(String group,String key){
        if(group.equals("menu_order"))return "s";
        if(group.equals("cards")){
            if(key.startsWith("hdmi_port:"))return "i";
            return (key.contains(":")||key.equals("pin_order")||key.equals("shelf_order"))?"s":"set";
        }
        if(group.equals("cast"))return key.equals("cast_confirm")?"b":"i";
        if(key.startsWith("opened:"))return "l";
        if(key.equals("auto_compose_tiles")||key.equals("control_center_enabled")||key.equals("left_edge_menu_enabled")||key.equals("launch_transition_enabled")||key.equals("key_sound_enabled")||key.equals("ambient_enabled")||key.equals("ambient_pure_wallpaper")||key.equals("ambient_weather")
                ||key.equals("weather_enabled")||key.equals("weather_show_icon")||key.equals("weather_show_current")
                ||key.equals("weather_show_range")||key.equals("weather_show_city")||key.equals("weather_icon_colorful")
                ||key.equals("now_playing")||key.equals("recent_enabled")||key.equals("recent_wake"))return "b";
        if(key.startsWith("order_")||key.equals("tv_sort")||key.equals("wallpaper_label")||key.equals("wallpaper_id")
                ||key.equals("auto_launch_id")||key.equals("auto_launch_label"))return "s";
        return "i";
    }
    static boolean imageName(String name){
        return name!=null&&(name.equals("wallpaper-image")||name.matches("cover-[a-f0-9]{64}\\.jpg"));
    }
    static boolean validCardSize(String raw){
        if(raw==null||raw.isEmpty()||raw.length()>32)return false;
        String[] parts=raw.split(",",-1);
        if(parts.length!=4)return false;
        try{
            int w=Integer.parseInt(parts[0]);
            int h=Integer.parseInt(parts[1]);
            int d=Integer.parseInt(parts[2]);
            int r=Integer.parseInt(parts[3]);
            return (w==0||(w>=60&&w<=160))&&(h==0||(h>=60&&h<=150))&&(d==-1||(d>=0&&d<=100))&&(r==-1||(r>=0&&r<=90));
        }catch(NumberFormatException ignored){
            return false;
        }
    }
    static boolean validFolderId(String id){
        return id!=null&&id.matches("folder:[a-z0-9_-]{1,64}");
    }
    static boolean validCustomGroupId(String id){
        return id!=null&&id.matches("group:[a-z0-9_-]{1,64}");
    }
    static boolean validFolderMembers(String raw){
        if(raw==null||raw.isEmpty()||raw.length()>16384)return false;
        String[] parts=raw.split("\\|",-1);
        if(parts.length<1||parts.length>36)return false;
        HashSet<String> seen=new HashSet<>();
        for(String part:parts){
            if(part.isEmpty()||part.length()>500||part.startsWith("folder:"))return false;
            if(!seen.add(part))return false;
        }
        return true;
    }
    static String remap(String saved,String[] from,String[] to){
        if(from.length!=to.length)throw new IllegalArgumentException("migration mapping");
        LinkedHashSet<String> result=new LinkedHashSet<>();
        for(String id:saved.split("\\|"))for(int i=0;i<from.length;i++)if(id.equals(from[i]))result.add(to[i]);
        StringBuilder out=new StringBuilder();
        for(String id:result){
            if(out.length()>0)out.append('|');
            out.append(id);
        }
        return out.toString();
    }
    static String migrateRoot(String saved){
        return remap(saved,new String[]{"clock","wallpapers","local_wallpaper","cards","device","about","startup","hidden","backup","health",
                "diagnostics","recents"},
                new String[]{"appearance","appearance","appearance","appearance","device","maintenance","startup","apps","maintenance","maintenance",
                "maintenance","recents"});
    }
    static String scope(String page,String subject){
        return page+":"+subject;
    }
    static Map<String,String> migration(Map<String,?> current){
        Map<String,String> updates=new LinkedHashMap<>();
        if(current.containsKey("main_v2"))return updates;
        Object value=current.get("main");
        String old=value instanceof String?(String)value:"";
        updates.put("main_v2",migrateRoot(old));
        if(!current.containsKey("appearance"))updates.put("appearance",remap(old,
                new String[]{"clock","wallpapers","local_wallpaper","cards"},new String[]{"clock","wallpaper","wallpaper","cards"}));
        if(!current.containsKey("maintenance"))updates.put("maintenance",remap(old,
                new String[]{"health","backup","diagnostics","about"},new String[]{"health","backup","diagnostics","about"}));
        return updates;
    }
}
