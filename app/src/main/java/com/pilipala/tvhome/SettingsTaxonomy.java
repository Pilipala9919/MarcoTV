// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

/** Pure Apple TV-style settings taxonomy: 5 flat top-level categories with grouped rows. */
final class SettingsTaxonomy {
    static final int GENERAL = 0;
    static final int APPS = 1;
    static final int HOME = 2;
    static final int NETWORK = 3;
    static final int SYSTEM = 4;

    static final class Category {
        final String id;
        final String title;
        final String subtitle;
        final String summary;
        final Section[] sections;
        Category(String id, String title, String subtitle, String summary, Section... sections) {
            this.id = id;
            this.title = title;
            this.subtitle = subtitle;
            this.summary = summary;
            this.sections = sections;
        }
    }

    static final class Section {
        final String title;
        final Item[] items;
        Section(String title, Item... items) {
            this.title = title;
            this.items = items;
        }
    }

    static final class Item {
        static final int DRILL = 0;
        static final int TOGGLE = 1;
        static final int CYCLE = 2;
        static final int ACTION = 3;

        final String key;
        final String title;
        final int kind;
        final String hint;

        Item(String key, String title, int kind, String hint) {
            this.key = key;
            this.title = title;
            this.kind = kind;
            this.hint = hint;
        }
    }

    static final Category[] CATEGORIES = {
        new Category("general", "通用与桌面", "外观、壁纸与屏保",
                "管理桌面卡片样式、时钟字体、风景壁纸以及闲置屏保与休眠策略。",
                new Section("桌面外观",
                        new Item("magic_desktop", "Magic Desktop 个性化", Item.DRILL,
                                "实时 3D 预览并调整卡片高度、位置、圆角、自动生成磁贴、焦点弹性（稳重/灵动）、时钟字体、壁纸压暗与动效时长，修改后自动保存。"),
                        new Item("wallpaper", "桌面壁纸", Item.DRILL,
                                "在「我的壁纸」中通过缩略图切换静态、动态壁纸、本地壁纸目录或「必应每日一图」（仅 HTTPS，每天最多拉取一次），也可通过手机「扫码导入壁纸」上传图片与 MP4 动态壁纸。"),
                        new Item("weather", "桌面天气", Item.DRILL,
                                "在时间下方显示天气图标、实时温度、温度范围与降雨概率，支持本机系统天气探测与在线城市补齐。"),
                        new Item("festive_dress_mode", "节日限定桌面装扮", Item.CYCLE,
                                "为首页与全部应用的每张卡片佩戴立体毛绒圣诞帽（选中时轻微摆动），并在右上时间点缀圣诞帽、积雪微光与冬青果装饰；默认在 12.24–12.27 自动开启，节后自动恢复纯净极简桌面，也可随时手动开启或关闭。"),
                        new Item("control_center_enabled", "Marco 控制中心", Item.TOGGLE,
                                "开启右侧浮动玻璃控制中心。呼出方式：在顶栏按上键、焦点在右上 Wi-Fi 图标时按上或确定、或长按菜单键（单击菜单键仍打开设置）。"),
                        new Item("left_edge_menu_enabled", "左侧快捷操作栏", Item.TOGGLE,
                                "默认开启。在首页最左侧卡片继续按左键时呼出左侧快捷菜单；关闭后可防止长辈或家人误触，仍可通过顶栏或菜单键进入设置与分组管理。"),
                        new Item("launch_transition_enabled", "应用启动转场", Item.TOGGLE,
                                "在首页打开应用时，选中磁贴在 180ms 内放大至 1.15 倍并淡出，其余内容同步淡出 30%；关闭后立即直接打开应用。"),
                        new Item("performance_tier", "性能档位", Item.DRILL,
                                "首次启动按内存、分辨率与 GPU 自动判定效果优先、均衡或流畅优先，也可手动覆盖（用户设置优先）。流畅优先将关闭阴影位图、3D 厚度层、视差与启动转场，焦点缩放直接到位。")),
                new Section("屏保与休眠",
                        new Item("ambient_enabled", "Marco TV 屏保", Item.TOGGLE,
                                "桌面闲置后进入低干扰屏保，静态时钟会缓慢移动以减少烧屏风险。"),
                        new Item("ambient_source", "屏保来源", Item.CYCLE,
                                "切换「当前壁纸」或「照片轮播（Ken Burns 推拉）」；照片轮播使用「我的壁纸」中的静态图，每张 12 秒缓慢推拉缩放（1.0–1.08）。"),
                        new Item("ambient_pure_wallpaper", "闲置纯净壁纸模式", Item.TOGGLE,
                                "进入屏保或桌面按返回键时隐藏时钟并取消压暗，纯净欣赏动态或静态壁纸，按任意键恢复桌面。"),
                        new Item("ambient_sleep", "屏保后允许电视休眠", Item.CYCLE,
                                "到达设定时长后释放亮屏锁定并停止动态壁纸循环，交还电视自身的待机休眠设置。按确定切换时长。"),
                        new Item("ambient_preview", "立即预览屏保", Item.DRILL,
                                "立即查看当前屏保样式与渐变动画效果。"))),
        new Category("apps", "应用与媒体", "排序、卡片与正在播放",
                "整理桌面应用入口、卡片排序、收藏置顶与左上角正在播放媒体卡片。",
                new Section("应用与排序",
                        new Item("add_app", "添加应用到桌面", Item.DRILL,
                                "浏览已安装应用并手动添加到桌面，适合未自动显示的 TV 或手机应用。"),
                        new Item("shelf_groups", "桌面分组管理", Item.DRILL,
                                "新增、删除或隐藏桌面分组，自由配置各分组内的应用，并上下调整首页各分组的显示顺序。"),
                        new Item("all_apps", "全部应用", Item.DRILL,
                                "全屏毛玻璃 5 列 16:9 磁贴网格，支持全部/TV/手机/已隐藏筛选；按确定打开，长按可置顶、隐藏、卸载、查看应用信息或添加到桌面，按菜单键查找其他入口。"),
                        new Item("tv_sort", "应用排序", Item.DRILL,
                                "选择上次打开优先、首字母排序或自定义顺序；置顶卡片始终靠前。"),
                        new Item("app_lock", "家长模式与程序密码", Item.DRILL,
                                "设置 4 位数字密码，可对单个应用或全部应用启动进行密码确认，防止儿童误打开。")),
                new Section("卡片管理",
                        new Item("pinned_cards", "管理置顶卡片", Item.DRILL,
                                "查看或取消已置顶的应用卡片；在桌面长按卡片也可单独调整。"),
                        new Item("favorite_cards", "管理收藏卡片", Item.DRILL,
                                "集中管理收藏行中的应用卡片。"),
                        new Item("hidden_cards", "恢复隐藏的桌面卡片", Item.DRILL,
                                "恢复之前从桌面隐藏的卡片；隐藏不会卸载应用本体。")),
                new Section("正在播放卡片",
                        new Item("now_playing", "桌面播放卡片", Item.TOGGLE,
                                "在桌面展示当前播放的封面与标题；仅读取系统媒体会话，不保存普通通知。"),
                        new Item("playback_style", "播放展示样式", Item.CYCLE,
                                "按确定在「左上经典卡片」与「时钟旁灵动胶囊」（贴合右上时间左侧并自适应壁纸明暗对比）之间切换。"),
                        new Item("playback_source", "选择播放来源", Item.DRILL,
                                "同时存在多个播放器时，指定桌面优先显示的播放来源。"),
                        new Item("playback_permission", "通知使用权", Item.DRILL,
                                "媒体会话读取需要系统通知使用权；未提供设置页的电视可按说明通过 ADB 授权。"),
                        new Item("playback_restore", "恢复暂时隐藏的播放卡片", Item.ACTION,
                                "立即恢复本次运行期间暂时隐藏或暂停超时的媒体播放卡片。"))),
        new Category("home", "遥控器与多任务", "默认桌面、Home 与最近任务",
                "管理默认桌面启用、Home 键兼容与手势、开机唤醒恢复以及最近任务视图。",
                new Section("默认桌面与 Home 键",
                        new Item("default_home", "桌面启用与模式", Item.DRILL,
                                "整合「系统默认桌面」「窗口回拉（兼容模式）」「快速 Home」「原厂按键」四项入口，实时显示用户选择、当前实际生效方式与降级原因。"),
                        new Item("home_compat", "Home 键兼容模式", Item.TOGGLE,
                                "适用于限制替换默认桌面的厂商电视。仅管理 Marco TV 自身服务，保留其他辅助服务。"),
                        new Item("home_gestures", "遥控器与守护模式", Item.DRILL,
                                "切换系统默认桌面、窗口回拉（不拦截按键，音量和方向键交由系统处理）、快速 Home（有桥连调 / 无桥先点一下音量松手后再长按）或原厂按键模式。"),
                        new Item("restore_home", "恢复设置前的桌面", Item.DRILL,
                                "停用 Marco TV 桌面接管并尝试切回设置前的原厂桌面。")),
                new Section("开机与待机唤醒",
                        new Item("boot_home", "开机打开 Marco TV", Item.TOGGLE,
                                "电视重启解锁后自动打开 Marco TV；实际效果取决于电视固件是否允许自启。"),
                        new Item("recent_wake", "唤醒后恢复桌面", Item.TOGGLE,
                                "从待机唤醒后自动回到 Marco TV；需开启 Home 兼容，任务服务可进一步辅助恢复。"),
                        new Item("auto_launch_target", "开机/唤醒直达", Item.DRILL,
                                "开机或唤醒回到 Marco TV 后延迟 1.5 秒自动打开指定应用或信号源；全局仅保留一个，可在首页长按卡片设置或在此随时取消。")),
                new Section("最近任务",
                        new Item("recent_enabled", "双击 Home 打开最近任务", Item.TOGGLE,
                                "连续按两次 Home 键呼出 Marco 最近任务卡片，上键或上滑可清除所选任务。"),
                        new Item("recent_open", "立即打开最近任务", Item.DRILL,
                                "立即打开系统最近任务视图，快速切换或清理后台应用。"),
                        new Item("recent_style", "任务卡片与动画", Item.DRILL,
                                "在 Magic Desktop 中调整最近任务卡片的大小、间距、倾斜角度、圆角与数量。"))),
        new Category("network", "网络与互联", "Wi-Fi、投屏与声音",
                "管理无线网络、视频 App DLNA 投屏、手机扫码 Marco 互联与媒体音量。",
                new Section("网络连接",
                        new Item("wifi", "Wi-Fi 与网络", Item.DRILL,
                                "查看当前网络状态、开关 Wi-Fi、连接附近无线网络或跳转电视系统网络设置。")),
                new Section("投屏与手机互联",
                        new Item("cast", "无线投屏与镜像", Item.DRILL,
                                "支持手机视频 App DLNA 投屏、扫码快投照片视频，以及启动系统无线镜像。"),
                        new Item("phone", "Marco 互联", Item.DRILL,
                                "同局域网手机扫码即可在浏览器整理卡片、上传壁纸与快投媒体，无需安装 App。")),
                new Section("声音",
                        new Item("sound", "媒体音量", Item.DRILL,
                                "调整当前电视媒体输出音量；若系统限制接口，请使用电视遥控器音量键。"),
                        new Item("key_sound_enabled", "遥控器按键音", Item.TOGGLE,
                                "默认关闭。开启后在焦点移动与确认时播放系统按键音效，并遵循电视系统自身的触摸音设置。"))),
        new Category("system", "系统与关于", "更新、状态、备份与本机信息",
                "检查软件更新、查看只读状态中心、管理本地备份与脱敏诊断，或了解本机信息。",
                new Section("更新与备份",
                        new Item("updates", "软件更新", Item.DRILL,
                                "检查、下载并校验 Marco TV 新版，或调整自动检查方式与稳定/体验渠道。"),
                        new Item("health_status", "状态中心", Item.DRILL,
                                "只读查看默认桌面、Home 服务、系统授权、编译优化、播放会话、存储与任务服务状态。"),
                        new Item("aot_status", "编译优化", Item.ACTION,
                                "只读状态：完成本机调试授权、启动任务桥或在线更新后首次启动时，后台自动执行一次 ART speed 预编译；每个版本仅执行一次。"),
                        new Item("backup", "备份与恢复", Item.DRILL,
                                "导出设置与自定义封面到 U 盘或电脑，或从本机快照一键恢复（不上传云端）。")),
                new Section("诊断与高级恢复",
                        new Item("diagnostics", "本地诊断与问题反馈", Item.DRILL,
                                "查看、导出或清除本机脱敏异常记录，生成脱敏兼容性矩阵 Markdown 行，或预览后提交问题反馈。"),
                        new Item("adb_restore", "ADB 自动恢复", Item.DRILL,
                                "高级功能：开机或运行期间自动恢复调试开关，建议按需开启 24 小时后自动停止。"),
                        new Item("recover_now", "立即执行已启用的恢复", Item.DRILL,
                                "仅执行当前已启用的 ADB / Home 恢复项，不会新增任何未确认权限。"),
                        new Item("notification_quick_revive", "通知监听快速复活（实验）", Item.TOGGLE,
                                "默认关闭。实验性开关：仅在 Home 兼容已开启、服务仍启用但 HomeKeyService 暂未连接时，借已授权的播放通知监听重绑回调在 500ms 后触发既有自动恢复服务；不新增权限，不触碰其他应用服务，跨设备备份不迁移此项。"),
                        new Item("debug_help", "调试与授权说明", Item.DRILL,
                                "查看网络调试授权方式、不同电视固件差异与卸载后的重新授权说明。")),
                new Section("帮助与关于",
                        new Item("contact_author", "联系与反馈作者", Item.DRILL,
                                "查看作者各社媒账号名「PILIPALA来信」（小红书、B站、抖音、公众号、视频号）、Marco 官网与官网交流群链接，也可直接提交脱敏反馈。"),
                        new Item("guide", "首次使用引导", Item.DRILL,
                                "重新浏览 5 步快速上手引导，了解桌面导航、默认桌面与播放卡片设置。"),
                        new Item("device_info", "设备信息", Item.DRILL,
                                "查看电视品牌、型号、Android 与固件版本（不读取或显示设备序列号）。"),
                        new Item("about", "关于 Marco TV", Item.DRILL,
                                "查看版本、作者署名、官方下载说明、免费开源声明以及完整的第三方开源许可协议。")))
    };

    static int indexOfCategory(String id) {
        if (id == null) return -1;
        for (int i = 0; i < CATEGORIES.length; i++) if (CATEGORIES[i].id.equals(id)) return i;
        return -1;
    }

    static Item findItem(String key) {
        if (key == null) return null;
        for (Category c : CATEGORIES) {
            for (Section s : c.sections) {
                for (Item item : s.items) if (item.key.equals(key)) return item;
            }
        }
        return null;
    }

    static int totalItems() {
        int count = 0;
        for (Category c : CATEGORIES) for (Section s : c.sections) count += s.items.length;
        return count;
    }
}
