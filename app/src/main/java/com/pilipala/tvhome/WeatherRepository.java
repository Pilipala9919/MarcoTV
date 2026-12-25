// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.SystemClock;
import android.util.Log;
import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Multi-track weather repository combining zero-permission local OEM probes,
 * automatic keyless HTTPS city detection, instant built-in city lookup,
 * and a 3-provider HTTPS waterfall (Open-Meteo -> MET Norway -> wttr.in)
 * with connectivity-aware recovery after cold boot.
 */
final class WeatherRepository {
    private static final String TAG = "MarcoTVWeather";

    static final class CityPreset {
        final String key;
        final String name;
        final String region;
        final String aliases;
        final double lat;
        final double lon;

        CityPreset(String key, String name, String region, double lat, double lon) {
            this(key, name, region, "", lat, lon);
        }

        CityPreset(String key, String name, String region, String aliases, double lat, double lon) {
            this.key = key;
            this.name = name;
            this.region = region;
            this.aliases = aliases == null ? "" : aliases;
            this.lat = lat;
            this.lon = lon;
        }

        String displayName() {
            return region.isEmpty() ? name : name + " · " + region;
        }
    }

    interface SearchCallback {
        void onResult(List<CityPreset> results, String error);
    }

    static final CityPreset[] PRESETS = {
            new CityPreset("beijing", "北京", "北京市", "beijing bj", 39.9042, 116.4074),
            new CityPreset("shanghai", "上海", "上海市", "shanghai sh", 31.2304, 121.4737),
            new CityPreset("guangzhou", "广州", "广东省", "guangzhou gz", 23.1291, 113.2644),
            new CityPreset("shenzhen", "深圳", "广东省", "shenzhen sz", 22.5431, 114.0579),
            new CityPreset("hangzhou", "杭州", "浙江省", "hangzhou hz", 30.2741, 120.1551),
            new CityPreset("chengdu", "成都", "四川省", "chengdu cd", 30.5728, 104.0668),
            new CityPreset("nanjing", "南京", "江苏省", "nanjing nj", 32.0603, 118.7969),
            new CityPreset("wuhan", "武汉", "湖北省", "wuhan wh", 30.5928, 114.3055),
            new CityPreset("xian", "西安", "陕西省", "xian xi'an xa", 34.3416, 108.9398),
            new CityPreset("chongqing", "重庆", "重庆市", "chongqing cq", 29.5630, 106.5516),
            new CityPreset("tianjin", "天津", "天津市", "tianjin tj", 39.0842, 117.2009),
            new CityPreset("suzhou", "苏州", "江苏省", "suzhou", 31.2989, 120.5853)
    };

    private static final CityPreset[] EXTENDED_CITIES = {
            // Provincial capitals & major municipalities
            new CityPreset("changsha", "长沙", "湖南省", "changsha cs", 28.2282, 112.9388),
            new CityPreset("zhengzhou", "郑州", "河南省", "zhengzhou zz", 34.7466, 113.6254),
            new CityPreset("jinan", "济南", "山东省", "jinan jn", 36.6512, 117.1201),
            new CityPreset("qingdao", "青岛", "山东省", "qingdao qd", 36.0671, 120.3826),
            new CityPreset("shenyang", "沈阳", "辽宁省", "shenyang sy", 41.8057, 123.4315),
            new CityPreset("dalian", "大连", "辽宁省", "dalian dl", 38.9140, 121.6147),
            new CityPreset("harbin", "哈尔滨", "黑龙江省", "haerbin harbin hrb", 45.8038, 126.5350),
            new CityPreset("changchun", "长春", "吉林省", "changchun cc", 43.8171, 125.3235),
            new CityPreset("shijiazhuang", "石家庄", "河北省", "shijiazhuang sjz", 38.0428, 114.5149),
            new CityPreset("taiyuan", "太原", "山西省", "taiyuan ty", 37.8706, 112.5489),
            new CityPreset("hohhot", "呼和浩特", "内蒙古", "huhehaote hohhot hhht", 40.8426, 111.7492),
            new CityPreset("hefei", "合肥", "安徽省", "hefei hf", 31.8206, 117.2272),
            new CityPreset("fuzhou", "福州", "福建省", "fuzhou fz", 26.0745, 119.2965),
            new CityPreset("xiamen", "厦门", "福建省", "xiamen xm", 24.4798, 118.0894),
            new CityPreset("nanchang", "南昌", "江西省", "nanchang nc", 28.6829, 115.8582),
            new CityPreset("nanning", "南宁", "广西", "nanning nn", 22.8170, 108.3665),
            new CityPreset("haikou", "海口", "海南省", "haikou hk", 20.0440, 110.1999),
            new CityPreset("sanya", "三亚", "海南省", "sanya", 18.2528, 109.5119),
            new CityPreset("guiyang", "贵阳", "贵州省", "guiyang gy", 26.6470, 106.6302),
            new CityPreset("kunming", "昆明", "云南省", "kunming km", 24.8801, 102.8329),
            new CityPreset("lhasa", "拉萨", "西藏", "lasa lhasa", 29.6500, 91.1000),
            new CityPreset("lanzhou", "兰州", "甘肃省", "lanzhou lz", 36.0611, 103.8343),
            new CityPreset("xining", "西宁", "青海省", "xining xn qinghai qh", 36.6171, 101.7782),
            new CityPreset("haidong", "海东", "青海省", "haidong hd", 36.5029, 102.1033),
            new CityPreset("golmud", "格尔木", "青海省", "geermu golmud gem", 36.4024, 94.9033),
            new CityPreset("delingha", "德令哈", "青海省", "delingha dlh", 37.3695, 97.3608),
            new CityPreset("yinchuan", "银川", "宁夏", "yinchuan yc", 38.4872, 106.2309),
            new CityPreset("urumqi", "乌鲁木齐", "新疆", "wulumuqi urumqi wlmq", 43.8256, 87.6168),
            // Major prefecture-level cities
            new CityPreset("ningbo", "宁波", "浙江省", "ningbo nb", 29.8683, 121.5440),
            new CityPreset("wenzhou", "温州", "浙江省", "wenzhou wz", 27.9943, 120.6994),
            new CityPreset("jiaxing", "嘉兴", "浙江省", "jiaxing jx", 30.7468, 120.7555),
            new CityPreset("shaoxing", "绍兴", "浙江省", "shaoxing sx", 30.0298, 120.5802),
            new CityPreset("jinhua", "金华", "浙江省", "jinhua jh", 29.0789, 119.6474),
            new CityPreset("taizhou_zj", "台州", "浙江省", "taizhou tz", 28.6564, 121.4208),
            new CityPreset("wuxi", "无锡", "江苏省", "wuxi wx", 31.4912, 120.3119),
            new CityPreset("changzhou", "常州", "江苏省", "changzhou", 31.8112, 119.9741),
            new CityPreset("nantong", "南通", "江苏省", "nantong nt", 31.9802, 120.8943),
            new CityPreset("xuzhou", "徐州", "江苏省", "xuzhou xz", 34.2058, 117.2841),
            new CityPreset("yangzhou", "扬州", "江苏省", "yangzhou yz", 32.3942, 119.4129),
            new CityPreset("yancheng", "盐城", "江苏省", "yancheng", 33.3474, 120.1636),
            new CityPreset("foshan", "佛山", "广东省", "foshan fs", 23.0215, 113.1214),
            new CityPreset("dongguan", "东莞", "广东省", "dongguan dg", 23.0207, 113.7518),
            new CityPreset("zhuhai", "珠海", "广东省", "zhuhai zh", 22.2710, 113.5767),
            new CityPreset("zhongshan", "中山", "广东省", "zhongshan zs", 22.5176, 113.3928),
            new CityPreset("huizhou", "惠州", "广东省", "huizhou", 23.1118, 114.4162),
            new CityPreset("shantou", "汕头", "广东省", "shantou st", 23.3541, 116.6820),
            new CityPreset("jiangmen", "江门", "广东省", "jiangmen jm", 22.5787, 113.0819),
            new CityPreset("zhanjiang", "湛江", "广东省", "zhanjiang zj", 21.2707, 110.3594),
            new CityPreset("quanzhou", "泉州", "福建省", "quanzhou qz", 24.8741, 118.6757),
            new CityPreset("zhangzhou", "漳州", "福建省", "zhangzhou", 24.5130, 117.6471),
            new CityPreset("yantai", "烟台", "山东省", "yantai yt", 37.4638, 121.4479),
            new CityPreset("weifang", "潍坊", "山东省", "weifang wf", 36.7069, 119.1618),
            new CityPreset("weihai", "威海", "山东省", "weihai", 37.5131, 122.1204),
            new CityPreset("linyi", "临沂", "山东省", "linyi ly", 35.1047, 118.3564),
            new CityPreset("jining", "济宁", "山东省", "jining", 35.4149, 116.5871),
            new CityPreset("zibo", "淄博", "山东省", "zibo zb", 36.8135, 118.0549),
            new CityPreset("tangshan", "唐山", "河北省", "tangshan ts", 39.6309, 118.1802),
            new CityPreset("baoding", "保定", "河北省", "baoding bd", 38.8739, 115.4646),
            new CityPreset("langfang", "廊坊", "河北省", "langfang lf", 39.5380, 116.6838),
            new CityPreset("handan", "邯郸", "河北省", "handan hd", 36.6256, 114.5391),
            new CityPreset("qinhuangdao", "秦皇岛", "河北省", "qinhuangdao qhd", 39.9354, 119.6005),
            new CityPreset("luoyang", "洛阳", "河南省", "luoyang", 34.6197, 112.4540),
            new CityPreset("nanyang", "南阳", "河南省", "nanyang ny", 32.9906, 112.5283),
            new CityPreset("xinxiang", "新乡", "河南省", "xinxiang xx", 35.3030, 113.9268),
            new CityPreset("wuhu", "芜湖", "安徽省", "wuhu", 31.3529, 118.4329),
            new CityPreset("yichang", "宜昌", "湖北省", "yichang", 30.6919, 111.2865),
            new CityPreset("xiangyang", "襄阳", "湖北省", "xiangyang xy", 32.0090, 112.1224),
            new CityPreset("zhuzhou", "株洲", "湖南省", "zhuzhou", 27.8274, 113.1338),
            new CityPreset("hengyang", "衡阳", "湖南省", "hengyang hy", 26.8938, 112.5720),
            new CityPreset("yueyang", "岳阳", "湖南省", "yueyang yy", 29.3571, 113.1289),
            new CityPreset("guilin", "桂林", "广西", "guilin gl", 25.2736, 110.2900),
            new CityPreset("liuzhou", "柳州", "广西", "liuzhou", 24.3255, 109.4155),
            new CityPreset("mianyang", "绵阳", "四川省", "mianyang my", 31.4675, 104.6791),
            new CityPreset("yibin", "宜宾", "四川省", "yibin yb", 28.7518, 104.6434),
            new CityPreset("nanchong", "南充", "四川省", "nanchong", 30.8378, 106.1107),
            new CityPreset("luzhou", "泸州", "四川省", "luzhou", 28.8717, 105.4423),
            new CityPreset("zunyi", "遵义", "贵州省", "zunyi zy", 27.7257, 106.9274),
            new CityPreset("dali", "大理", "云南省", "dali", 25.6065, 100.2676),
            new CityPreset("lijiang", "丽江", "云南省", "lijiang lj", 26.8550, 100.2278),
            new CityPreset("baotou", "包头", "内蒙古", "baotou bt", 40.6574, 109.8403),
            new CityPreset("ordos", "鄂尔多斯", "内蒙古", "eerduosi ordos eeds", 39.6083, 109.7813),
            new CityPreset("datong", "大同", "山西省", "datong dt", 40.0768, 113.3001),
            new CityPreset("xianyang", "咸阳", "陕西省", "xianyang", 34.3296, 108.7090),
            new CityPreset("baoji", "宝鸡", "陕西省", "baoji bj", 34.3619, 107.2373),
            new CityPreset("ganzhou", "赣州", "江西省", "ganzhou", 25.8318, 114.9350),
            new CityPreset("jiujiang", "九江", "江西省", "jiujiang jj", 29.7051, 115.9928),
            new CityPreset("jilin_city", "吉林", "吉林省", "jilin jl", 43.8378, 126.5496),
            new CityPreset("daqing", "大庆", "黑龙江省", "daqing dq", 46.5893, 125.1038),
            new CityPreset("anshan", "鞍山", "辽宁省", "anshan as", 41.1078, 122.9946),
            // HK / MO / TW
            new CityPreset("hongkong", "香港", "香港特别行政区", "xianggang hongkong hong kong hk", 22.3193, 114.1694),
            new CityPreset("macau", "澳门", "澳门特别行政区", "aomen macau macao mo", 22.1987, 113.5439),
            new CityPreset("taipei", "台北", "台湾省", "taibei taipei tp", 25.0330, 121.5654),
            new CityPreset("kaohsiung", "高雄", "台湾省", "gaoxiong kaohsiung", 22.6273, 120.3014),
            new CityPreset("taichung", "台中", "台湾省", "taizhong taichung", 24.1477, 120.6736)
    };

    private static final String WEATHER_PREFS = "weather";
    private static final String CACHE_FILE = "weather-cache.json";
    private static final String PREF_AUTO_DETECTED = "city_auto_detected";
    private static final String PREF_AUTO_SUPPRESSED = "city_auto_suppressed";
    private static final long[] OFFLINE_RETRY_DELAYS_MS = {3500L, 8000L, 15000L};

    final MainActivity host;
    final Context context;
    final SharedPreferences prefs;
    private final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "Marco-weather");
        t.setDaemon(true);
        return t;
    });
    private final WeatherRefreshPolicy policy = new WeatherRefreshPolicy();

    private volatile WeatherSnapshot current;
    private volatile LocalWeatherProbe.Result lastProbe;
    private volatile String statusNote = "等待初始化天气探测";
    private volatile boolean destroyed;
    private volatile long lastAutoLocateAttemptMs = -60000L;
    private volatile int offlineRetryIndex;
    private boolean connectivityRegistered;
    private Runnable listener;

    private final Runnable offlineRetryTask = new Runnable() {
        @Override public void run() {
            if (destroyed || !enabled()) return;
            refresh(false);
        }
    };

    private final BroadcastReceiver connectivityReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context ctx, Intent intent) {
            if (destroyed || !enabled()) return;
            if (!isOnline()) return;
            offlineRetryIndex = 0;
            host.handler.removeCallbacks(offlineRetryTask);
            WeatherSnapshot snap = current;
            boolean needsFetch = snap == null
                    || WeatherRefreshPolicy.freshness(System.currentTimeMillis(), snap.fetchedAtMs) != WeatherRefreshPolicy.Freshness.FRESH;
            if (needsFetch) {
                refresh(false);
            }
        }
    };

    WeatherRepository(MainActivity host) {
        this.host = host;
        this.context = host.getApplicationContext();
        this.prefs = context.getSharedPreferences(WEATHER_PREFS, 0);
        String savedKey = prefs.getString("city_key", "");
        if (!savedKey.isEmpty()) {
            try {
                policy.select(savedKey);
            } catch (IllegalArgumentException ignored) {
                policy.select(null);
            }
        }
        CachedRecord cached = readCacheRecord(context);
        if (cached != null && WeatherRefreshPolicy.freshness(System.currentTimeMillis(), cached.snapshot.fetchedAtMs) != WeatherRefreshPolicy.Freshness.EXPIRED) {
            current = cached.snapshot;
            statusNote = "已加载缓存天气（" + cached.snapshot.providerName + "）";
        }
        try {
            context.registerReceiver(connectivityReceiver, new IntentFilter(ConnectivityManager.CONNECTIVITY_ACTION));
            connectivityRegistered = true;
        } catch (RuntimeException ignored) {
            connectivityRegistered = false;
        }
    }

    synchronized void listen(Runnable cb) {
        listener = cb;
    }

    WeatherSnapshot current() {
        if (!enabled()) return null;
        return current;
    }

    boolean enabled() {
        return host.preferences.getBoolean("weather_enabled", true);
    }

    int sourceMode() {
        return Math.max(0, Math.min(2, host.preferences.getInt("weather_source", 0)));
    }

    LocalWeatherProbe.Result lastProbe() {
        return lastProbe;
    }

    String statusNote() {
        return statusNote;
    }

    String cityLabel() {
        String name = prefs.getString("city_name", "");
        if (!name.isEmpty()) {
            String region = prefs.getString("city_region", "");
            boolean auto = prefs.getBoolean(PREF_AUTO_DETECTED, false);
            if (auto) {
                return region.isEmpty() ? name + "（自动识别）" : name + "（自动识别 · " + region + "）";
            }
            return region.isEmpty() ? name : name + "（" + region + "）";
        }
        WeatherSnapshot snap = current;
        if (snap != null && !snap.city.isEmpty()) {
            return snap.city + "（本机识别）";
        }
        return "自动匹配中 / 未指定";
    }

    String summaryLine() {
        WeatherSnapshot snap = current;
        if (snap == null) return statusNote;
        StringBuilder sb = new StringBuilder();
        sb.append(snap.city.isEmpty() ? "当前区域" : snap.city).append(" · ")
                .append(WeatherSnapshot.conditionLabel(snap.condition));
        if (snap.tempC != null) sb.append(" ").append(snap.tempC).append("°");
        if (snap.lowC != null && snap.highC != null) {
            sb.append("（").append(snap.lowC).append("° ~ ").append(snap.highC).append("°）");
        }
        if (snap.precipProb != null) {
            sb.append(" · 降水概率 ").append(snap.precipProb).append("%");
        }
        sb.append("\n数据来自：").append(snap.providerName);
        return sb.toString();
    }

    void selectCity(CityPreset preset) {
        if (preset == null) return;
        saveCity(preset, false);
        statusNote = "已切换城市：" + preset.name + "，正在刷新...";
        notifyChanged();
        refresh(true);
    }

    private void saveCity(CityPreset preset, boolean autoDetected) {
        prefs.edit()
                .putString("city_key", preset.key)
                .putString("city_name", preset.name)
                .putString("city_region", preset.region)
                .putString("lat", String.format(Locale.US, "%.4f", preset.lat))
                .putString("lon", String.format(Locale.US, "%.4f", preset.lon))
                .putBoolean(PREF_AUTO_DETECTED, autoDetected)
                .putBoolean(PREF_AUTO_SUPPRESSED, false)
                .apply();
        policy.select(preset.key);
    }

    void clearCity() {
        prefs.edit()
                .remove("city_key")
                .remove("city_name")
                .remove("city_region")
                .remove("lat")
                .remove("lon")
                .remove(PREF_AUTO_DETECTED)
                .putBoolean(PREF_AUTO_SUPPRESSED, true)
                .apply();
        policy.select(null);
        File f = new File(context.getNoBackupFilesDir(), CACHE_FILE);
        if (f.exists()) f.delete();
        current = null;
        statusNote = "已清除城市与在线缓存，保留本机天气探测";
        notifyChanged();
        refresh(true);
    }

    void refresh(final boolean manual) {
        if (destroyed) return;
        final boolean isEnabled = enabled();
        if (!isEnabled) {
            statusNote = "首页天气显示已关闭";
            notifyChanged();
            return;
        }
        final int mode = sourceMode();
        // Use Activity foreground state rather than window focus so cold-start and post-reboot
        // onResume() refreshes are never silently dropped before onWindowFocusChanged(true).
        final boolean visible = host.foreground && !host.isFinishing() && !host.isDestroyed();
        worker.execute(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                try {
                    runRefresh(manual, mode, visible);
                } catch (Throwable t) {
                    Log.w(TAG, "Weather refresh error: " + t.getClass().getSimpleName());
                }
            }
        });
    }

    private void scheduleOfflineRetryIfNeeded() {
        if (destroyed) return;
        int idx = offlineRetryIndex;
        if (idx >= OFFLINE_RETRY_DELAYS_MS.length) return;
        offlineRetryIndex = idx + 1;
        long delayMs = OFFLINE_RETRY_DELAYS_MS[idx];
        host.handler.removeCallbacks(offlineRetryTask);
        host.handler.postDelayed(offlineRetryTask, delayMs);
    }

    private void runRefresh(boolean manual, int mode, boolean visible) {
        LocalWeatherProbe.Result localResult = null;
        if (mode != 2 || manual) {
            localResult = LocalWeatherProbe.probe(context);
            lastProbe = localResult;
        }

        WeatherSnapshot localSnap = localResult == null ? null : localResult.snapshot;
        if (mode == 1) {
            if (localSnap != null) {
                current = localSnap;
                writeCache(context, "local:" + localSnap.city, localSnap);
                statusNote = "已读取本机天气（" + localSnap.providerName + "）";
            } else {
                CachedRecord rec = readCacheRecord(context);
                if (rec != null && "local".equals(rec.snapshot.source)
                        && WeatherRefreshPolicy.freshness(System.currentTimeMillis(), rec.snapshot.fetchedAtMs) != WeatherRefreshPolicy.Freshness.EXPIRED) {
                    current = rec.snapshot;
                    statusNote = "本机暂未返回新数据，沿用最近本机缓存";
                } else {
                    current = null;
                    statusNote = localResult != null && !localResult.note.isEmpty()
                            ? localResult.note : "本机未开放免权系统天气接口";
                }
            }
            notifyChanged();
            return;
        }

        String cityKey = prefs.getString("city_key", "");
        String cityName = prefs.getString("city_name", "");
        String latStr = prefs.getString("lat", "");
        String lonStr = prefs.getString("lon", "");
        boolean hasCity = !cityKey.isEmpty() && !latStr.isEmpty() && !lonStr.isEmpty();
        boolean online = isOnline();
        if (online) {
            offlineRetryIndex = 0;
        }

        // If user manually taps refresh with no configured city, allow auto city matching again.
        if (manual && !hasCity && prefs.getBoolean(PREF_AUTO_SUPPRESSED, false)) {
            prefs.edit().putBoolean(PREF_AUTO_SUPPRESSED, false).apply();
        }

        // Automatic zero-permission city matching via fast domestic HTTPS IP lookup when OEM weather
        // is unavailable and the user has not explicitly cleared/suppressed city detection.
        if (!hasCity && localSnap == null && !prefs.getBoolean(PREF_AUTO_SUPPRESSED, false)) {
            if (!online) {
                statusNote = "等待网络连接后自动匹配城市天气...";
                scheduleOfflineRetryIfNeeded();
                notifyChanged();
                return;
            }
            long nowEl = SystemClock.elapsedRealtime();
            if ((visible || manual) && (manual || nowEl - lastAutoLocateAttemptMs >= 60_000L)) {
                lastAutoLocateAttemptMs = nowEl;
                CityPreset detected = detectCityByIp();
                if (detected != null) {
                    saveCity(detected, true);
                    cityKey = detected.key;
                    cityName = detected.name;
                    latStr = String.format(Locale.US, "%.4f", detected.lat);
                    lonStr = String.format(Locale.US, "%.4f", detected.lon);
                    hasCity = true;
                    Log.i(TAG, "Auto-detected city=" + detected.name + " (" + detected.key + ")");
                }
            }
        }

        if (!hasCity) {
            if (localSnap != null) {
                current = localSnap;
                writeCache(context, "local:" + localSnap.city, localSnap);
                statusNote = "使用本机系统天气" + (localSnap.precipProb == null ? "（选择城市后可补齐温差与降水概率）" : "");
            } else {
                statusNote = mode == 0
                        ? "未读到本机天气且自动匹配城市暂不可用，请手动选择常用城市"
                        : "尚未选择在线天气城市";
            }
            notifyChanged();
            return;
        }

        CachedRecord rec = readCacheRecord(context);
        boolean matchingFresh = rec != null
                && cityKey.equals(rec.cityKey)
                && WeatherRefreshPolicy.freshness(System.currentTimeMillis(), rec.snapshot.fetchedAtMs) == WeatherRefreshPolicy.Freshness.FRESH;

        long token = policy.begin(true, visible || manual, online, SystemClock.elapsedRealtime(), matchingFresh, manual);
        if (token == 0L) {
            WeatherSnapshot fallback = rec != null && cityKey.equals(rec.cityKey)
                    && WeatherRefreshPolicy.freshness(System.currentTimeMillis(), rec.snapshot.fetchedAtMs) != WeatherRefreshPolicy.Freshness.EXPIRED
                    ? rec.snapshot : null;
            if (mode == 0 && localSnap != null) {
                current = mergeLocalAndOnline(localSnap, fallback, cityName);
                statusNote = online ? "已使用本机天气与最新缓存" : "离线状态：已合并本机天气与缓存";
            } else if (fallback != null) {
                current = fallback;
                statusNote = online ? "当前缓存仍在有效期内" : "当前无网络连接，沿用最近城市缓存";
            } else if (!online) {
                statusNote = "当前无网络连接，联网后将自动刷新天气";
                scheduleOfflineRetryIfNeeded();
            } else if (manual) {
                statusNote = "请求间隔保护中，请 1 分钟后重试";
            }
            notifyChanged();
            return;
        }

        if (mode == 0 && localSnap != null) {
            current = mergeLocalAndOnline(localSnap, rec != null && cityKey.equals(rec.cityKey) ? rec.snapshot : null, cityName);
            notifyChanged();
        }

        WeatherSnapshot remote = null;
        long retryAfter = 0L;
        try {
            remote = fetchOnlineWithFallback(latStr, lonStr, cityName);
        } catch (RetryLaterException rle) {
            retryAfter = rle.retryAfterMs;
        } catch (Throwable t) {
            Log.w(TAG, "All online weather providers failed: " + t.getClass().getSimpleName());
        }

        boolean ok = policy.complete(token, SystemClock.elapsedRealtime(), remote != null, retryAfter);
        if (!ok) return;

        if (remote != null) {
            WeatherSnapshot combined = (mode == 0 && localSnap != null)
                    ? mergeLocalAndOnline(localSnap, remote, cityName)
                    : remote;
            current = combined;
            writeCache(context, cityKey, remote);
            statusNote = (mode == 0 && localSnap != null)
                    ? "已同步本机天气并补齐在线温差/降水概率"
                    : "已更新 " + combined.city + " 实况天气（" + combined.providerName + "）";
        } else if (mode == 0 && localSnap != null) {
            current = localSnap;
            statusNote = "在线请求未成功，已保留本机天气";
        } else if (rec != null && cityKey.equals(rec.cityKey)
                && WeatherRefreshPolicy.freshness(System.currentTimeMillis(), rec.snapshot.fetchedAtMs) != WeatherRefreshPolicy.Freshness.EXPIRED) {
            current = rec.snapshot;
            statusNote = retryAfter > 0L ? "气象服务暂时限流，沿用最近缓存" : "在线刷新失败，暂用最近缓存数据";
        } else {
            statusNote = retryAfter > 0L ? "气象服务请求繁忙，请稍后重试" : "在线天气请求失败，请检查网络或稍后重试";
        }
        notifyChanged();
    }

    void searchCities(final String query, final SearchCallback callback) {
        if (destroyed || callback == null) return;
        final String q = query == null ? "" : query.trim();
        if (q.isEmpty()) {
            host.handler.post(new Runnable() {
                @Override public void run() { callback.onResult(new ArrayList<CityPreset>(), "请输入城市名"); }
            });
            return;
        }
        worker.execute(new Runnable() {
            @Override public void run() {
                final List<CityPreset> found = new ArrayList<CityPreset>();
                final Set<String> seenNames = new HashSet<String>();
                // 1. Instant offline match against built-in Chinese cities (0 ms, never times out)
                for (CityPreset local : searchBuiltInCities(q)) {
                    found.add(local);
                    seenNames.add(local.name);
                }
                String err = null;
                // 2. Supplement with online geocoding only when online and local matches are sparse
                if (found.size() < 6 && isOnline()) {
                    try {
                        String url = "https://geocoding-api.open-meteo.com/v1/search?name="
                                + URLEncoder.encode(q, "UTF-8") + "&count=8&language=zh&format=json";
                        String body = httpGet(url, StandardCharsets.UTF_8, 6000, 6000);
                        JSONObject root = new JSONObject(body);
                        JSONArray arr = root.optJSONArray("results");
                        if (arr != null) {
                            for (int i = 0; i < arr.length() && found.size() < 10; i++) {
                                JSONObject item = arr.optJSONObject(i);
                                if (item == null) continue;
                                String name = item.optString("name", "");
                                if (name.isEmpty()) continue;
                                String admin = item.optString("admin1", "");
                                String country = item.optString("country", "");
                                String region = !admin.isEmpty() ? admin : country;
                                double lat = item.optDouble("latitude", Double.NaN);
                                double lon = item.optDouble("longitude", Double.NaN);
                                if (Double.isNaN(lat) || Double.isNaN(lon)) continue;
                                if (seenNames.contains(name)) continue;
                                long id = item.optLong("id", 0L);
                                String key = id > 0 ? "geo_" + id : String.format(Locale.US, "geo_%.3f_%.3f", lat, lon);
                                found.add(new CityPreset(key, name, region, lat, lon));
                                seenNames.add(name);
                            }
                        }
                    } catch (Throwable t) {
                        Log.w(TAG, "Online geocoding failed for '" + q + "': " + t.getClass().getSimpleName());
                        if (found.isEmpty()) {
                            err = "在线城市检索超时，请检查网络或尝试输入地级市中文名";
                        }
                    }
                } else if (found.isEmpty() && !isOnline()) {
                    err = "当前无网络连接，未在内置城市中找到匹配项";
                }
                final String finalErr = err;
                if (!destroyed) {
                    host.handler.post(new Runnable() {
                        @Override public void run() {
                            callback.onResult(found, finalErr);
                        }
                    });
                }
            }
        });
    }

    private static List<CityPreset> allBuiltInCities() {
        List<CityPreset> all = new ArrayList<CityPreset>(PRESETS.length + EXTENDED_CITIES.length);
        for (CityPreset p : PRESETS) all.add(p);
        for (CityPreset p : EXTENDED_CITIES) all.add(p);
        return all;
    }

    private static String normalizeCityToken(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        String[] suffixes = {"特别行政区", "维吾尔自治区", "壮族自治区", "回族自治区", "自治区", "自治州", "地区", "市", "省"};
        for (String suf : suffixes) {
            if (s.length() > suf.length() && s.endsWith(suf)) {
                s = s.substring(0, s.length() - suf.length());
                break;
            }
        }
        return s.trim();
    }

    private static List<CityPreset> searchBuiltInCities(String query) {
        List<CityPreset> exact = new ArrayList<CityPreset>();
        List<CityPreset> partial = new ArrayList<CityPreset>();
        String normQ = normalizeCityToken(query);
        String rawLower = query.trim().toLowerCase(Locale.ROOT);
        if (normQ.isEmpty() && rawLower.isEmpty()) return exact;
        for (CityPreset p : allBuiltInCities()) {
            String pName = p.name.toLowerCase(Locale.ROOT);
            String pRegion = normalizeCityToken(p.region);
            String pAlias = p.aliases.toLowerCase(Locale.ROOT);
            if (pName.equals(normQ) || pName.equals(rawLower) || p.key.equals(rawLower)) {
                exact.add(p);
                continue;
            }
            boolean aliasExact = false;
            for (String tok : pAlias.split("\\s+")) {
                if (!tok.isEmpty() && tok.equals(rawLower)) {
                    aliasExact = true;
                    break;
                }
            }
            if (aliasExact) {
                exact.add(p);
            } else if (pName.contains(normQ) || (!normQ.isEmpty() && normQ.contains(pName))
                    || pRegion.contains(normQ) || pAlias.contains(rawLower)) {
                partial.add(p);
            }
        }
        exact.addAll(partial);
        return exact.size() > 8 ? exact.subList(0, 8) : exact;
    }

    private static CityPreset matchBuiltInCity(String cityRaw, String regionRaw) {
        String normCity = normalizeCityToken(cityRaw);
        String normRegion = normalizeCityToken(regionRaw);
        List<CityPreset> all = allBuiltInCities();
        if (!normCity.isEmpty()) {
            for (CityPreset p : all) {
                String pName = p.name.toLowerCase(Locale.ROOT);
                if (normCity.equals(pName) || normCity.contains(pName) || pName.contains(normCity)) {
                    return p;
                }
            }
        }
        if (!normRegion.isEmpty()) {
            for (CityPreset p : all) {
                String pName = p.name.toLowerCase(Locale.ROOT);
                if (normRegion.equals(pName)) return p;
            }
            // Fall back to first provincial capital in the matched province
            for (CityPreset p : all) {
                String pReg = normalizeCityToken(p.region);
                if (!pReg.isEmpty() && (pReg.equals(normRegion) || pReg.contains(normRegion) || normRegion.contains(pReg))) {
                    return p;
                }
            }
        }
        return null;
    }

    private static CityPreset detectCityByIp() {
        // 1. Primary: fast domestic HTTPS IP lookup (pconline, GBK JSON)
        try {
            Charset gbk;
            try { gbk = Charset.forName("GBK"); }
            catch (Throwable ignored) { gbk = StandardCharsets.UTF_8; }
            String body = httpGet("https://whois.pconline.com.cn/ipJson.jsp?json=true", gbk, 4500, 4500);
            JSONObject obj = new JSONObject(body.trim());
            String city = obj.optString("city", "");
            String pro = obj.optString("pro", "");
            CityPreset matched = matchBuiltInCity(city, pro);
            if (matched != null) return matched;
        } catch (Throwable t) {
            Log.w(TAG, "IP city lookup (pconline) failed: " + t.getClass().getSimpleName());
        }
        // 2. Secondary: ipip.net keyless HTTPS JSON
        try {
            String body = httpGet("https://myip.ipip.net/json", StandardCharsets.UTF_8, 4500, 4500);
            JSONObject obj = new JSONObject(body.trim());
            JSONObject data = obj.optJSONObject("data");
            JSONArray loc = data != null ? data.optJSONArray("location") : null;
            if (loc != null) {
                String pro = loc.length() > 1 ? loc.optString(1, "") : "";
                String city = loc.length() > 2 ? loc.optString(2, "") : "";
                CityPreset matched = matchBuiltInCity(city, pro);
                if (matched != null) return matched;
            }
        } catch (Throwable t) {
            Log.w(TAG, "IP city lookup (ipip) failed: " + t.getClass().getSimpleName());
        }
        return null;
    }

    private static WeatherSnapshot mergeLocalAndOnline(WeatherSnapshot local, WeatherSnapshot online, String fallbackCity) {
        if (local == null) return online;
        if (online == null) return local;
        String city = !local.city.isEmpty() ? local.city : (fallbackCity.isEmpty() ? online.city : fallbackCity);
        int cond = local.condition != WeatherSnapshot.COND_UNKNOWN ? local.condition : online.condition;
        Integer temp = local.tempC != null ? local.tempC : online.tempC;
        Integer low = local.lowC != null ? local.lowC : online.lowC;
        Integer high = local.highC != null ? local.highC : online.highC;
        Integer precip = local.precipProb != null ? local.precipProb : online.precipProb;
        String onlineName = online.providerName.isEmpty() ? "在线气象" : online.providerName;
        return new WeatherSnapshot(
                "local+online",
                local.providerName + " + " + onlineName,
                city,
                cond,
                online.isDay,
                temp,
                low,
                high,
                precip,
                Math.max(local.observedAtMs, online.observedAtMs),
                Math.max(local.fetchedAtMs, online.fetchedAtMs)
        );
    }

    /**
     * 3-provider keyless HTTPS waterfall so CGNAT 429s or congested overseas routes on any single
     * service never break weather updates for TV users.
     */
    private static WeatherSnapshot fetchOnlineWithFallback(String latStr, String lonStr, String cityName) throws Exception {
        RetryLaterException rateLimit = null;
        try {
            WeatherSnapshot s = fetchOpenMeteo(latStr, lonStr, cityName);
            if (s != null && s.tempC != null) return s;
        } catch (RetryLaterException rle) {
            rateLimit = rle;
            Log.w(TAG, "Open-Meteo rate limited, falling back to MET Norway");
        } catch (Throwable t) {
            Log.w(TAG, "Open-Meteo failed (" + t.getClass().getSimpleName() + "), falling back to MET Norway");
        }
        try {
            WeatherSnapshot s = fetchMetNorway(latStr, lonStr, cityName);
            if (s != null && s.tempC != null) return s;
        } catch (RetryLaterException rle) {
            if (rateLimit == null) rateLimit = rle;
            Log.w(TAG, "MET Norway rate limited, falling back to wttr.in");
        } catch (Throwable t) {
            Log.w(TAG, "MET Norway failed (" + t.getClass().getSimpleName() + "), falling back to wttr.in");
        }
        try {
            WeatherSnapshot s = fetchWttrIn(latStr, lonStr, cityName);
            if (s != null && s.tempC != null) return s;
        } catch (RetryLaterException rle) {
            if (rateLimit == null) rateLimit = rle;
            Log.w(TAG, "wttr.in rate limited");
        } catch (Throwable t) {
            Log.w(TAG, "wttr.in failed (" + t.getClass().getSimpleName() + ")");
        }
        if (rateLimit != null) throw rateLimit;
        return null;
    }

    private static WeatherSnapshot fetchOpenMeteo(String latStr, String lonStr, String cityName) throws Exception {
        String endpoint = "https://api.open-meteo.com/v1/forecast?latitude="
                + URLEncoder.encode(latStr, "UTF-8")
                + "&longitude=" + URLEncoder.encode(lonStr, "UTF-8")
                + "&current=temperature_2m,weather_code,is_day"
                + "&daily=weather_code,temperature_2m_max,temperature_2m_min,precipitation_probability_max"
                + "&forecast_days=1&timezone=auto";
        String body = httpGet(endpoint, StandardCharsets.UTF_8, 6000, 6000);
        JSONObject root = new JSONObject(body);
        JSONObject currentObj = root.optJSONObject("current");
        JSONObject dailyObj = root.optJSONObject("daily");

        Integer tempC = null;
        int wmo = -1;
        boolean isDay = isLocalDaytime();
        if (currentObj != null) {
            if (currentObj.has("temperature_2m") && !currentObj.isNull("temperature_2m")) {
                tempC = Math.round((float) currentObj.getDouble("temperature_2m"));
            }
            if (currentObj.has("weather_code") && !currentObj.isNull("weather_code")) {
                wmo = currentObj.getInt("weather_code");
            }
            if (currentObj.has("is_day") && !currentObj.isNull("is_day")) {
                isDay = currentObj.getInt("is_day") != 0;
            }
        }

        Integer lowC = null, highC = null, precip = null;
        if (dailyObj != null) {
            JSONArray mins = dailyObj.optJSONArray("temperature_2m_min");
            JSONArray maxs = dailyObj.optJSONArray("temperature_2m_max");
            JSONArray probs = dailyObj.optJSONArray("precipitation_probability_max");
            JSONArray codes = dailyObj.optJSONArray("weather_code");
            if (mins != null && mins.length() > 0 && !mins.isNull(0)) {
                lowC = Math.round((float) mins.getDouble(0));
            }
            if (maxs != null && maxs.length() > 0 && !maxs.isNull(0)) {
                highC = Math.round((float) maxs.getDouble(0));
            }
            if (probs != null && probs.length() > 0 && !probs.isNull(0)) {
                precip = Math.max(0, Math.min(100, Math.round((float) probs.getDouble(0))));
            }
            if (wmo < 0 && codes != null && codes.length() > 0 && !codes.isNull(0)) {
                wmo = codes.getInt(0);
            }
        }

        long now = System.currentTimeMillis();
        return new WeatherSnapshot(
                "online",
                "Open-Meteo",
                cityName == null ? "" : cityName,
                WeatherSnapshot.mapWmoCode(wmo),
                isDay,
                tempC,
                lowC,
                highC,
                precip,
                now,
                now
        );
    }

    private static WeatherSnapshot fetchMetNorway(String latStr, String lonStr, String cityName) throws Exception {
        String endpoint = "https://api.met.no/weatherapi/locationforecast/2.0/compact?lat="
                + URLEncoder.encode(latStr, "UTF-8")
                + "&lon=" + URLEncoder.encode(lonStr, "UTF-8");
        String body = httpGet(endpoint, StandardCharsets.UTF_8, 6000, 6000);
        JSONObject root = new JSONObject(body);
        JSONObject props = root.optJSONObject("properties");
        JSONArray series = props != null ? props.optJSONArray("timeseries") : null;
        if (series == null || series.length() == 0) return null;

        Integer tempC = null;
        int cond = WeatherSnapshot.COND_UNKNOWN;
        boolean isDay = isLocalDaytime();
        Integer minT = null, maxT = null, precipProb = null;

        int limit = Math.min(series.length(), 24);
        for (int i = 0; i < limit; i++) {
            JSONObject entry = series.optJSONObject(i);
            JSONObject data = entry != null ? entry.optJSONObject("data") : null;
            if (data == null) continue;
            JSONObject inst = data.optJSONObject("instant");
            JSONObject details = inst != null ? inst.optJSONObject("details") : null;
            if (details != null && details.has("air_temperature") && !details.isNull("air_temperature")) {
                int t = Math.round((float) details.getDouble("air_temperature"));
                if (i == 0) tempC = t;
                if (minT == null || t < minT) minT = t;
                if (maxT == null || t > maxT) maxT = t;
            }
            if (i == 0) {
                JSONObject next1 = data.optJSONObject("next_1_hours");
                JSONObject next6 = data.optJSONObject("next_6_hours");
                JSONObject sum = next1 != null ? next1.optJSONObject("summary") : null;
                if (sum == null && next6 != null) sum = next6.optJSONObject("summary");
                String symbol = sum != null ? sum.optString("symbol_code", "") : "";
                if (!symbol.isEmpty()) {
                    cond = mapMetNorwaySymbol(symbol);
                    if (symbol.endsWith("_night")) isDay = false;
                    else if (symbol.endsWith("_day")) isDay = true;
                }
                JSONObject d6 = next6 != null ? next6.optJSONObject("details") : null;
                JSONObject d1 = next1 != null ? next1.optJSONObject("details") : null;
                if (d6 != null && d6.has("probability_of_precipitation") && !d6.isNull("probability_of_precipitation")) {
                    precipProb = Math.max(0, Math.min(100, Math.round((float) d6.getDouble("probability_of_precipitation"))));
                } else if (d1 != null && d1.has("probability_of_precipitation") && !d1.isNull("probability_of_precipitation")) {
                    precipProb = Math.max(0, Math.min(100, Math.round((float) d1.getDouble("probability_of_precipitation"))));
                }
            }
        }
        if (tempC == null) return null;
        long now = System.currentTimeMillis();
        return new WeatherSnapshot(
                "online",
                "MET Norway",
                cityName == null ? "" : cityName,
                cond,
                isDay,
                tempC,
                minT,
                maxT,
                precipProb,
                now,
                now
        );
    }

    private static int mapMetNorwaySymbol(String symbol) {
        String s = symbol == null ? "" : symbol.toLowerCase(Locale.ROOT);
        if (s.contains("thunder")) return WeatherSnapshot.COND_THUNDER;
        if (s.contains("sleet")) return WeatherSnapshot.COND_SLEET;
        if (s.contains("snow")) return WeatherSnapshot.COND_SNOW;
        if (s.contains("rain")) return WeatherSnapshot.COND_RAIN;
        if (s.contains("fog")) return WeatherSnapshot.COND_FOG;
        if (s.startsWith("clearsky")) return WeatherSnapshot.COND_CLEAR;
        if (s.startsWith("fair") || s.startsWith("partlycloudy")) return WeatherSnapshot.COND_PARTLY_CLOUDY;
        if (s.startsWith("cloudy")) return WeatherSnapshot.COND_CLOUDY;
        return WeatherSnapshot.COND_UNKNOWN;
    }

    private static WeatherSnapshot fetchWttrIn(String latStr, String lonStr, String cityName) throws Exception {
        String endpoint = "https://wttr.in/"
                + URLEncoder.encode(latStr + "," + lonStr, "UTF-8")
                + "?format=j1&lang=zh";
        String body = httpGet(endpoint, StandardCharsets.UTF_8, 6000, 6000);
        JSONObject root = new JSONObject(body);
        JSONArray curArr = root.optJSONArray("current_condition");
        JSONObject cur = (curArr != null && curArr.length() > 0) ? curArr.optJSONObject(0) : null;
        if (cur == null) return null;

        Integer tempC = WeatherSnapshot.parseTemp(cur.optString("temp_C", ""));
        int wwo = -1;
        try {
            wwo = Integer.parseInt(cur.optString("weatherCode", "-1").trim());
        } catch (NumberFormatException ignored) {}
        String desc = "";
        JSONArray descArr = cur.optJSONArray("weatherDesc");
        if (descArr != null && descArr.length() > 0 && descArr.optJSONObject(0) != null) {
            desc = descArr.optJSONObject(0).optString("value", "");
        }
        int cond = mapWwoCode(wwo, desc);

        Integer lowC = null, highC = null, precip = null;
        JSONArray days = root.optJSONArray("weather");
        JSONObject today = (days != null && days.length() > 0) ? days.optJSONObject(0) : null;
        if (today != null) {
            lowC = WeatherSnapshot.parseTemp(today.optString("mintempC", ""));
            highC = WeatherSnapshot.parseTemp(today.optString("maxtempC", ""));
            JSONArray hourly = today.optJSONArray("hourly");
            if (hourly != null) {
                int maxRain = -1;
                for (int i = 0; i < hourly.length(); i++) {
                    JSONObject h = hourly.optJSONObject(i);
                    if (h == null) continue;
                    Integer chance = WeatherSnapshot.parsePercent(h.optString("chanceofrain", ""));
                    if (chance != null && chance > maxRain) maxRain = chance;
                }
                if (maxRain >= 0) precip = maxRain;
            }
        }
        if (tempC == null) return null;
        long now = System.currentTimeMillis();
        return new WeatherSnapshot(
                "online",
                "wttr.in",
                cityName == null ? "" : cityName,
                cond,
                isLocalDaytime(),
                tempC,
                lowC,
                highC,
                precip,
                now,
                now
        );
    }

    private static int mapWwoCode(int code, String desc) {
        if (code == 113) return WeatherSnapshot.COND_CLEAR;
        if (code == 116) return WeatherSnapshot.COND_PARTLY_CLOUDY;
        if (code == 119 || code == 122) return WeatherSnapshot.COND_CLOUDY;
        if (code == 143 || code == 248 || code == 260) return WeatherSnapshot.COND_FOG;
        if (code == 200 || code == 386 || code == 389 || code == 392 || code == 395) return WeatherSnapshot.COND_THUNDER;
        if (code == 182 || code == 185 || code == 281 || code == 284 || code == 311 || code == 314
                || code == 317 || code == 320 || code == 350 || code == 362 || code == 365 || code == 374 || code == 377) {
            return WeatherSnapshot.COND_SLEET;
        }
        if (code == 179 || code == 227 || code == 230 || (code >= 323 && code <= 338) || code == 368 || code == 371) {
            return WeatherSnapshot.COND_SNOW;
        }
        if (code == 176 || code == 263 || code == 266 || (code >= 293 && code <= 308) || code == 353 || code == 356 || code == 359) {
            return WeatherSnapshot.COND_RAIN;
        }
        return WeatherSnapshot.mapOemCondition(desc, -1);
    }

    private static boolean isLocalDaytime() {
        int hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        return hour >= 6 && hour < 19;
    }

    private static final class RetryLaterException extends IOException {
        final long retryAfterMs;
        RetryLaterException(long retryAfterMs) {
            this.retryAfterMs = retryAfterMs;
        }
    }

    private static String httpGet(String urlText, Charset charset, int connectTimeoutMs, int readTimeoutMs) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(urlText).openConnection();
        LegacyTlsCompat.configure(conn);
        conn.setRequestMethod("GET");
        conn.setConnectTimeout(connectTimeoutMs);
        conn.setReadTimeout(readTimeoutMs);
        conn.setInstanceFollowRedirects(true);
        conn.setRequestProperty("User-Agent", "MarcoTV/" + ProjectInfo.VERSION + " (https://marcotv.wlj9919.top)");
        conn.setRequestProperty("Accept", "application/json");
        try {
            int code = conn.getResponseCode();
            if (code == 429 || code == 503) {
                long retryMs = 5 * 60 * 1000L;
                String ra = conn.getHeaderField("Retry-After");
                if (ra != null) {
                    try {
                        retryMs = Math.max(60_000L, Long.parseLong(ra.trim()) * 1000L);
                    } catch (NumberFormatException ignored) {}
                }
                throw new RetryLaterException(retryMs);
            }
            if (code < 200 || code >= 300) {
                throw new IOException("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            try {
                BufferedReader br = new BufferedReader(new InputStreamReader(in, charset));
                StringBuilder sb = new StringBuilder();
                char[] buf = new char[2048];
                int n;
                int total = 0;
                while ((n = br.read(buf)) >= 0) {
                    total += n;
                    if (total > 524288) throw new IOException("Response too large");
                    sb.append(buf, 0, n);
                }
                return sb.toString();
            } finally {
                in.close();
            }
        } finally {
            conn.disconnect();
        }
    }

    private boolean isOnline() {
        try {
            ConnectivityManager cm = (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            NetworkInfo active = cm.getActiveNetworkInfo();
            return active != null && active.isConnected();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void notifyChanged() {
        if (destroyed) return;
        host.handler.post(new Runnable() {
            @Override public void run() {
                if (destroyed) return;
                if (host.home != null) host.home.setWeather(current());
                Runnable cb;
                synchronized (WeatherRepository.this) {
                    cb = listener;
                }
                if (cb != null) cb.run();
            }
        });
    }

    void destroy() {
        destroyed = true;
        host.handler.removeCallbacks(offlineRetryTask);
        if (connectivityRegistered) {
            connectivityRegistered = false;
            try {
                context.unregisterReceiver(connectivityReceiver);
            } catch (RuntimeException ignored) {}
        }
        policy.cancel();
        synchronized (this) {
            listener = null;
        }
        worker.shutdownNow();
    }

    static WeatherSnapshot loadCached(Context context) {
        CachedRecord rec = readCacheRecord(context);
        if (rec == null) return null;
        if (WeatherRefreshPolicy.freshness(System.currentTimeMillis(), rec.snapshot.fetchedAtMs) == WeatherRefreshPolicy.Freshness.EXPIRED) {
            return null;
        }
        return rec.snapshot;
    }

    private static final class CachedRecord {
        final String cityKey;
        final WeatherSnapshot snapshot;
        CachedRecord(String cityKey, WeatherSnapshot snapshot) {
            this.cityKey = cityKey;
            this.snapshot = snapshot;
        }
    }

    private static CachedRecord readCacheRecord(Context context) {
        if (context == null) return null;
        File f = new File(context.getNoBackupFilesDir(), CACHE_FILE);
        if (!f.exists() || f.length() <= 0 || f.length() > 65536) return null;
        try {
            FileInputStream in = new FileInputStream(f);
            byte[] data;
            try {
                data = new byte[(int) f.length()];
                int read = 0;
                while (read < data.length) {
                    int r = in.read(data, read, data.length - read);
                    if (r < 0) break;
                    read += r;
                }
            } finally {
                in.close();
            }
            JSONObject o = new JSONObject(new String(data, StandardCharsets.UTF_8));
            if (o.optInt("schema", 0) != 1) return null;
            String cityKey = o.optString("cityKey", "");
            Integer temp = o.has("tempC") && !o.isNull("tempC") ? o.getInt("tempC") : null;
            Integer low = o.has("lowC") && !o.isNull("lowC") ? o.getInt("lowC") : null;
            Integer high = o.has("highC") && !o.isNull("highC") ? o.getInt("highC") : null;
            Integer precip = o.has("precipProb") && !o.isNull("precipProb") ? o.getInt("precipProb") : null;
            WeatherSnapshot snap = new WeatherSnapshot(
                    o.optString("source", "cache"),
                    o.optString("provider", "天气缓存"),
                    o.optString("city", ""),
                    o.optInt("condition", WeatherSnapshot.COND_UNKNOWN),
                    o.optBoolean("isDay", true),
                    temp, low, high, precip,
                    o.optLong("observedAtMs", 0L),
                    o.optLong("fetchedAtMs", 0L)
            );
            return new CachedRecord(cityKey, snap);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static void writeCache(Context context, String cityKey, WeatherSnapshot snap) {
        if (context == null || snap == null) return;
        File dir = context.getNoBackupFilesDir();
        if (dir == null) return;
        File tmp = new File(dir, CACHE_FILE + ".tmp");
        File target = new File(dir, CACHE_FILE);
        try {
            JSONObject o = new JSONObject();
            o.put("schema", 1);
            o.put("cityKey", cityKey == null ? "" : cityKey);
            o.put("source", snap.source);
            o.put("provider", snap.providerName);
            o.put("city", snap.city);
            o.put("condition", snap.condition);
            o.put("isDay", snap.isDay);
            if (snap.tempC != null) o.put("tempC", snap.tempC.intValue());
            if (snap.lowC != null) o.put("lowC", snap.lowC.intValue());
            if (snap.highC != null) o.put("highC", snap.highC.intValue());
            if (snap.precipProb != null) o.put("precipProb", snap.precipProb.intValue());
            o.put("observedAtMs", snap.observedAtMs);
            o.put("fetchedAtMs", snap.fetchedAtMs);
            FileOutputStream out = new FileOutputStream(tmp);
            try {
                out.write(o.toString().getBytes(StandardCharsets.UTF_8));
                out.getFD().sync();
            } finally {
                out.close();
            }
            if (!tmp.renameTo(target)) {
                tmp.delete();
            }
        } catch (Throwable ignored) {
            tmp.delete();
        }
    }
}
