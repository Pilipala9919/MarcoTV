// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import java.util.Locale;

/** Bundled guidance only: community hints never select privileged vendor commands. */
final class HomeDeviceGuide {
    enum Issue { NONE, CONNECTION, AUTHORIZATION, TIMEOUT, SYSTEM }
    final String brand, steps, source, evidence;

    private HomeDeviceGuide(String brand, String steps, String source, String evidence) {
        this.brand = brand;
        this.steps = steps;
        this.source = source;
        this.evidence = evidence;
    }

    static String family(String manufacturer, String brand) {
        String m = normalized(manufacturer), b = normalized(brand);
        if (one(m,b,"xiaomi","redmi","mitv")) return "小米 / Redmi";
        if (one(m,b,"tcl","ffalcon","ffalcontv","falcon")) return "TCL / 雷鸟";
        if (one(m,b,"hisense","vidda","vidaa")) return "海信 / Vidda";
        if (one(m,b,"skyworth","coocaa")) return "创维 / 酷开";
        if (one(m,b,"huawei","honor")) return "华为 / 荣耀";
        if (one(m,b,"sony")) return "索尼";
        if (one(m,b,"changhong","chiq")) return "长虹 / CHiQ";
        if (one(m,b,"konka")) return "康佳";
        if (one(m,b,"haier","casarte")) return "海尔 / 卡萨帝";
        if (one(m,b,"dangbei")) return "当贝";
        if (one(m,b,"xgimi")) return "极米";
        if (one(m,b,"jmgo")) return "坚果";
        if (one(m,b,"nvidia")) return "NVIDIA";
        if (one(m,b,"philips")) return "飞利浦";
        if (one(m,b,"letv","leeco")) return "乐视";
        return "其他品牌";
    }

    private static String normalized(String s) { return s == null ? "" : s.trim().toLowerCase(Locale.ROOT); }
    private static boolean one(String m, String b, String... names) {
        for (String n : names) if (m.equals(n) || b.equals(n)) return true;
        return false;
    }

    static HomeDeviceGuide find(String manufacturer, String brand) {
        String family = family(manufacturer,brand);
        String community = "社区入口参考 · 尚未核实当前型号与固件";
        String source = "https://www.znds.com/tv-1270973-1-1.html";
        if (family.equals("小米 / Redmi")) return new HomeDeviceGuide(family,
                "在原厂设置查找「账号与安全 → ADB 调试」，选择允许。若没有该项，先在「关于 → 产品型号」连续确认至开发者提示。不同固件菜单可能不同。",
                "https://dev.mi.com/docs/mitv/user_guide/", "官方旧版入口参考 · 新固件以本机菜单为准");
        if (family.equals("TCL / 雷鸟")) return new HomeDeviceGuide(family,
                "国内部分固件：设置 → 系统 → 系统信息／本机信息，在该页依次按上、下、左、右，查看是否出现 ADB 开关。海外 Google TV 请在关于页激活开发者选项。找不到时不要套用其他型号的工程参数。",
                source, community);
        if (family.equals("创维 / 酷开")) return new HomeDeviceGuide(family,
                "部分酷开系统：设置 → 关于本机 → 本机信息 → 更多信息，在该页依次按上、上、下、下、左、右、左、右，查看通用设置中的 ADB 开关。只查看调试项，其他工程参数保持原值；当前固件可能没有此入口。",
                "https://www.znds.com/tv-1239756-1-1.html", community);
        if (family.equals("海信 / Vidda")) return new HomeDeviceGuide(family,
                "先在原厂设置 → 关于／系统信息核对具体系统。若有开发者选项，查找 USB／网络调试。国内聚好看与海外 Google TV、VIDAA 的入口不同；没有调试项时先用手机向导核对型号，不需要修改工厂模式或清空电视。",
                source, community);
        if (family.equals("华为 / 荣耀")) return new HomeDeviceGuide(family,
                "第三方应用安装和默认桌面是两项能力。请在本机系统设置查找实际提供的开发人员选项与调试入口；未提供时可尝试辅助功能兼容。仅凭 HarmonyOS 版本不能确认 ADB 可用。",
                "https://consumer.huawei.com/cn/support/content/zh-cn15773624/", "官方安装资料 · 不代表开放 ADB 或默认桌面");
        return new HomeDeviceGuide(family,
                "设置 → 系统／设备偏好设置 → 关于 → Build／内部版本号，连续确认至开发者提示，再返回开发者选项查看调试开关。若仅提供无线调试配对码，安装助手 1.0.1 暂不支持配对；请改用手动辅助功能（Home 兼容），或用电脑官方 Android Platform Tools（adb pair / adb connect）按完整说明操作。",
                "https://developer.android.com/tools/adb", "Android 通用入口 · 以本机实际能力为准");
    }

    static String quickTip(String manufacturer, String brand,
                           boolean secureAuthorized, boolean hasPicker, boolean hasAccessibility) {
        String fam = family(manufacturer, brand);
        if ("小米 / Redmi".equals(fam)) {
            if (secureAuthorized) {
                return "本机已具备系统设置权限，点右侧主按钮即可直接重绑守护；若覆盖安装后系统仍未绑定，重启一次电视即可自动进入 Marco TV。";
            }
            return "设置 → 账号与安全 → 允许「ADB 调试」（若看不到该项，先在「关于 → 产品型号」连续按确认至开发者提示），开启后点右侧一键自动配置。";
        }
        if ("TCL / 雷鸟".equals(fam)) {
            return "国内固件：设置 → 系统 → 本机信息，依次按 上、下、左、右 打开 ADB 开关；海外 Google TV 可直接点右侧设原生默认桌面。";
        }
        if ("创维 / 酷开".equals(fam)) {
            return "部分酷开固件：设置 → 关于本机 → 更多信息，依次按 上上下下左右左右 查看通用设置中 ADB 开关；开启后点右侧一键配置。";
        }
        if ("海信 / Vidda".equals(fam)) {
            return "海外 Google TV 可直接点右侧选默认桌面；国内聚好看系统请在原厂设置开启 USB/网络调试后一键配置，或用无障碍守护。";
        }
        if ("华为 / 荣耀".equals(fam)) {
            return hasAccessibility
                    ? "优先点右侧进入系统无障碍开启 Marco TV 桌面守护；若系统开放开发者调试，也可开启后一键配置。"
                    : "在系统设置查找实际提供的辅助功能或开发者调试入口；未开放时可扫码查看详细向导。";
        }
        if ("索尼".equals(fam) || "NVIDIA".equals(fam) || "飞利浦".equals(fam)) {
            return hasPicker
                    ? "系统支持原生默认桌面选择：直接点右侧主按钮，在系统弹窗中选择 Marco TV 并点「始终」即可。"
                    : "可在「设备偏好设置 → 关于 → 内部版本号」连按 7 次开启开发者选项，或直接使用无障碍桌面守护。";
        }
        if (hasPicker) {
            return "系统已开放默认桌面选择入口，点右侧主按钮即可设为默认桌面（无需开启 ADB）。";
        }
        if (hasAccessibility) {
            return "系统已开放无障碍入口，点右侧主按钮开启 Marco TV 守护开关即可（无需开启 ADB）。";
        }
        return "设置 → 关于 → 内部版本号 连按确认开启开发者选项并打开网络调试（5555），或点右侧用电脑/手机查看向导。";
    }

    static String explanation(Issue issue) {
        switch(issue) {
            case CONNECTION: return "尚未连接电视本机普通网络调试（127.0.0.1:5555）。原因可能是调试开关未开、端口不同或系统仅提供无线配对码，不能仅凭连接失败判定只支持配对码；若仅提供配对码，请改用手动辅助功能或电脑 Android Platform Tools 配对。";
            case AUTHORIZATION: return "调试连接尚未授权，请在电视系统弹窗中选择允许。";
            case TIMEOUT: return "等待已结束。准备好调试开关和系统确认后，可以重新继续。";
            case SYSTEM: return "已连接调试，但配置尚未完成。请查看实际 Home 与服务状态，或尝试兼容方式。";
            default: return "按本机提供的入口开启普通网络调试，或直接使用手动辅助功能（Home 兼容）。";
        }
    }

    /** One explicit settings visit allows one continuation; stale/Home exits never resume it. */
    static final class ReturnGate {
        private int epoch;
        private boolean armed;
        void arm(int value) { epoch=value; armed=true; }
        boolean take(int value, boolean foreground) {
            boolean allowed=armed && epoch==value && foreground;
            armed=false;
            return allowed;
        }
        void cancel() { armed=false; }
    }
}
