// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.text.InputFilter;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Builds and navigates every settings panel; the activity only hosts dialogs. */
final class SettingsNavigator {
    private final MainActivity host;
    SettingsNavigator(MainActivity host) {
        this.host = host;
    }
    void personalization(String group){
        new PersonalizationPanel(host).show(group);
    }

    void settings(){
        host.showDialog(settingsDialog());
    }
    TvDialog settingsDialog() {
        SettingsScreen screen = new SettingsScreen(host);
        TvDialog page = new TvDialog.Builder(host)
                .setPageId("main")
                .setTitle("设置")
                .fullscreen()
                .setView(screen)
                .setBackHandler(screen::handleBack)
                .setKeyHandler(screen::handleKey)
                .create();
        screen.bindDialog(page);
        page.onReturn(screen::refresh);
        return page;
    }
    void applicationSettings(){
        host.showDialog(new TvDialog.Builder(host).setPageId("apps").setTitle("应用与分类")
                .setOrder("apps","add","sorting","favorites","pinned","hidden")
                .setItems(new String[]{"添加应用","应用排序","管理收藏卡片","管理置顶卡片","恢复隐藏的桌面卡片"},(d,w)->{
            switch(w){
                case 0:
                    host.library.show();
                    break;
                case 1:
                    sorting();
                    break;
                case 2:
                    managedCards("favorites","收藏卡片");
                    break;
                case 3:
                    managedCards("pinned","置顶卡片");
                    break;
                case 4:
                    hiddenCards();
                    break;
            }
        }).setNegativeButton("返回",null).create());
    }
    void managedCards(String key,String title){
        ArrayList<Tile> found=new ArrayList<>();
        for(Tile t:host.allTiles)if(host.cards.contains(key,t.id))found.add(t);
        if(found.isEmpty()){
            host.toast("暂无"+title);
            return;
        }
        String[] labels=new String[found.size()];
        for(int i=0;i<labels.length;i++)labels[i]=found.get(i).label;
        host.showDialog(new TvDialog.Builder(host).setPageId("manage_"+key).setTitle(title).setItems(labels,(d,w)->cardSettings(found.get(w)))
                .setNegativeButton("返回",null).create());
    }
    void maintenance(){
        host.showDialog(new TvDialog.Builder(host).setPageId("maintenance").setTitle("维护与帮助")
                .setOrder("maintenance","health","backup","diagnostics","contact","guide","info","about","updates")
                .setItems(new String[]{"状态中心","备份与恢复","本地诊断","联系与反馈作者","首次使用引导","设备信息","关于 Marco TV","软件更新"},(d,w)->{
            switch(w){
                case 0:
                    host.health.status();
                    break;
                case 1:
                    host.backups.show();
                    break;
                case 2:
                    host.health.diagnostics();
                    break;
                case 3:
                    contactAuthor();
                    break;
                case 4:
                    host.health.guide(0);
                    break;
                case 5:
                    deviceInfo();
                    break;
                case 6:
                    about();
                    break;
                case 7:
                    host.updates.show();
                    break;
            }
        }).setNegativeButton("返回",null).create());
    }
    void contactAuthor(){
        LinearLayout card=HealthPanel.qrInfoCard(host,ProjectInfo.COMMUNITY_GROUP_URL,
                "手机扫码打开官网交流群","官网交流群二维码",ProjectInfo.contactAuthor());
        host.showDialog(new TvDialog.Builder(host).centered()
                .setPageId("contact_author")
                .setTitle("联系与反馈作者")
                .setView(card)
                .setPositiveButton("提交问题反馈",(d,w)->new FeedbackPanel(host).show())
                .setNeutralButton("打开官网交流群",(d,w)->{
                    try{
                        host.startActivity(new Intent(Intent.ACTION_VIEW,Uri.parse(ProjectInfo.COMMUNITY_GROUP_URL)));
                    }catch(RuntimeException error){
                        host.toast("电视未提供浏览器，请用手机扫描左侧二维码打开官网交流群");
                    }
                })
                .setNegativeButton("返回",null).create());
    }
    void deviceInfo(){
        host.showDialog(new TvDialog.Builder(host).setPageId("device_info").setTitle("设备信息")
                .setMessage("品牌："+Build.MANUFACTURER+"\n型号："+Build.MODEL+"\nAndroid："+Build.VERSION.RELEASE+"（API "+Build.VERSION.SDK_INT+"）"
                +"\n固件版本："+Build.DISPLAY+"\n\n请结合固件逐项验证安装、Home 和开机恢复；不显示设备序列号。")
                .setPositiveButton("返回",null).create());
    }
    void wallpaperSettings(){
        WallpaperCenterDialog.show(host);
    }

    void about(){
        host.showDialog(new TvDialog.Builder(host).setPageId("about").setTitle("Marco TV")
                .setMessage(ProjectInfo.about())
                .setPositiveButton("返回",null)
                .setNeutralButton("圣诞致谢动效",(d,w)->host.handler.post(()->RemoteNoticeManager.get(host).showChristmasShowcase(host)))
                .setNeutralButton("开源许可",(d,w)->host.handler.post(()->host.showDialog(new TvDialog.Builder(host)
                .setPageId("licenses").setTitle("开源许可")
                .setMessage(ProjectInfo.licenses(host))
                .setPositiveButton("返回上一级",null).create())))
                .create());
    }

    void slider(String title, String key, int min, int max, int fallback, String unit) {
        // Local and phone previews have independent ownership; only Save writes preferences.
        if(host.phone!=null)host.phone.clearPreview();
        PreviewPreferences draft=new PreviewPreferences(host.preferences);
        final int[] chosen={host.preferences.getInt(key,fallback)};
        ContinuousSlider slider=new ContinuousSlider(host,title,unit,min,max,chosen[0],value->{
            chosen[0]=value;
            draft.values.put(key,value);
            host.home.refreshAppearance();
            host.home.invalidate();
            if(key.equals("ambient_transition"))host.home.replayPreview();
        });
        slider.compact();
        TvDialog page=new TvDialog.Builder(host).setPageId("slider:"+key).setTitle(title).setPreview(key)
                .setView(slider)
                .setPositiveButton("保存",(d,w)->host.preferences.edit().putInt(key,chosen[0]).apply())
                .setNegativeButton("取消",null).setInlineButton("默认值",(d,w)->{
            slider.setValue(fallback);
        }).create();
        page.onLeave(()->{
            if(host.localPreview==draft){
                host.localPreview=null;
                host.home.refreshAppearance();
                host.home.invalidate();
            }
        });
        host.showDialog(page);
        host.localPreview=draft;
    }

    static final int[] SLEEP_CHOICES={15,30,60,120,0};
    static String sleepLabel(int minutes){
        return minutes<=0?"不限制（始终保持亮屏）":minutes+" 分钟后";
    }
    void ambientSettings() {
        boolean enabled=host.preferences.getBoolean("ambient_enabled",true);
        boolean pure=host.preferences.getBoolean("ambient_pure_wallpaper",false);
        int source=PhotoSlideshowPolicy.clampSource(host.preferences.getInt(PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE,0));
        host.showDialog(new TvDialog.Builder(host).setPageId("clock").setTitle("屏保开关")
                .setMessage("本页修改即时生效；时钟大小、亮度与渐变时长可在 Magic Desktop 调整。\n开启「闲置纯净壁纸模式」后，进入屏保将隐藏时钟并取消压暗；「照片轮播（Ken Burns 推拉）」会轮播「我的壁纸」中的静态图，每张 12 秒缓慢缩放平移。")
                .setItems(new String[]{
                        "Marco TV 屏保："+(enabled?"已开启":"未开启"),
                        "屏保来源："+PhotoSlideshowPolicy.sourceLabel(source),
                        "闲置纯净壁纸模式："+(pure?"已开启":"未开启"),
                        "立即预览屏保",
                        "屏保后允许电视休眠："+sleepLabel(host.preferences.getInt("ambient_sleep_minutes",IdleController.DEFAULT_SLEEP_MINUTES))
                },(d,w)->{
            if(w==0){
                host.preferences.edit().putBoolean("ambient_enabled",!enabled).apply();
                AmbientIntegration.configure(host);
                host.screensaver.resume();
                ambientSettings();
                return;
            }
            if(w==1){
                int nextSource=source==PhotoSlideshowPolicy.SOURCE_CURRENT_WALLPAPER
                        ?PhotoSlideshowPolicy.SOURCE_PHOTO_KEN_BURNS
                        :PhotoSlideshowPolicy.SOURCE_CURRENT_WALLPAPER;
                host.preferences.edit().putInt(PhotoSlideshowPolicy.PREF_AMBIENT_SOURCE,nextSource).apply();
                host.home.refreshAppearance();
                ambientSettings();
                return;
            }
            if(w==2){
                host.preferences.edit().putBoolean("ambient_pure_wallpaper",!pure).apply();
                host.home.invalidate();
                ambientSettings();
                return;
            }
            if(w==3){
                previewAmbient();
                return;
            }
            int current=host.preferences.getInt("ambient_sleep_minutes",IdleController.DEFAULT_SLEEP_MINUTES),next=SLEEP_CHOICES[0];
            for(int i=0;i<SLEEP_CHOICES.length;i++)if(SLEEP_CHOICES[i]==current)next=SLEEP_CHOICES[(i+1)%SLEEP_CHOICES.length];
            host.preferences.edit().putInt("ambient_sleep_minutes",next).apply();
            ambientSettings();
        }).setNegativeButton("返回",null).create());
    }

    void previewAmbient(){
        host.showDialog(new TvDialog.Builder(host).setPageId("saver_preview").setTitle("屏保预览").setPreview("ambient_transition")
                .setPositiveButton("返回上一级",null)
                .setNeutralButton("重播预览",(d,w)->host.handler.post(this::previewAmbient)).create());
    }

    void folderOptions(Row row, Tile folder) {
        boolean pinned = host.cards.contains("pinned", folder.id);
        boolean atFirst = row.selected == 0;
        String pinLabel = pinned && atFirst ? "取消置顶" : "置顶到首位";
        String[] options = {"打开文件夹", pinLabel, "移动文件夹", "重命名文件夹", "解散文件夹"};
        host.showDialog(new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("folder", folder.id))
                .setTitle(folder.label + "（" + folder.folderChildren.size() + "）")
                .setItems(options, (d, w) -> {
                    if (w == 0) {
                        host.exitMenus();
                        host.openFolder(folder, host.home.focusedTileScreenRect());
                    } else if (w == 1) {
                        host.exitMenus();
                        if (pinned && atFirst) {
                            host.cards.unpin(folder.id);
                            host.loadApplications();
                            host.toast("已取消置顶");
                        } else {
                            AppOrder.pinToFirst(host.preferences, host.cards, row, folder);
                            host.focusAfterLoad = folder.id;
                            host.loadApplications();
                            host.toast("已置顶到首位");
                        }
                    } else if (w == 2) {
                        host.exitMenus();
                        host.home.beginMove();
                    } else if (w == 3) {
                        renameCard(folder);
                    } else if (w == 4) {
                        host.exitMenus();
                        host.cards.dissolveFolder(folder.id);
                        host.loadApplications();
                        host.toast("已解散文件夹");
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    void soundSettings() {
        android.media.AudioManager audio = (android.media.AudioManager) host.getSystemService(Context.AUDIO_SERVICE);
        int value = audio.getStreamVolume(android.media.AudioManager.STREAM_MUSIC);
        int max = audio.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC);
        ContinuousSlider slider = new ContinuousSlider(host, "媒体音量", "", 0, Math.max(1,max), value, v -> {
            try {
                audio.setStreamVolume(android.media.AudioManager.STREAM_MUSIC, v, 0);
            }
            catch (RuntimeException e) {
                host.toast("系统限制音量调整，请使用遥控器音量键");
            }
        });
        host.showDialog(new TvDialog.Builder(host).setPageId("sound").setTitle("媒体音量").setMessage("左右调整媒体音量")
                .setView(slider).setPositiveButton("完成", null).create());
    }

    void tileOptions() {
        if (host.home.row < 0 || host.home.rows.isEmpty()) return;
        Row row = host.home.rows.get(host.home.row);
        if (row.tiles.isEmpty()) return;
        Tile tile = row.tiles.get(row.selected);
        if (tile.isFolder()) {
            folderOptions(row, tile);
            return;
        }
        boolean pinned = host.cards.contains("pinned", tile.id);
        boolean atFirst = row.selected == 0;
        boolean favorite = host.cards.contains("favorites", tile.id);
        boolean isAutoLaunch = AutoLaunchPolicy.isCurrentTarget(host.preferences, tile.id);
        boolean isLocked = host.appLock != null && host.appLock.isLockedId(tile.id);
        String pinLabel = pinned && atFirst ? "取消置顶" : "置顶到首位";
        String autoLaunchLabel = AutoLaunchPolicy.menuLabel(isAutoLaunch);
        String lockLabel = isLocked ? "取消密码保护" : "设为密码保护";
        String[] options = tile.kind == 1
                ? new String[]{pinLabel,"移动卡片","重命名","设备图标","自定义长宽高","更换封面",favorite?"取消收藏":"加入收藏","加入 / 移出分组",autoLaunchLabel,lockLabel,"单独卡片设置","恢复默认外观","打开输入源"}
                : new String[]{pinLabel,"移动卡片","重命名","自定义长宽高","更换封面",favorite?"取消收藏":"加入收藏","加入 / 移出分组",autoLaunchLabel,lockLabel,"单独卡片设置","卸载应用","恢复默认外观","应用信息"};
        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("tile",tile.id)).setTitle(tile.label)
                .setItems(options,(d,w)->{
            if (tile.kind == 1) {
                if (w == 3) {
                    inputIconOptions(tile);
                    return;
                }
                if (w > 3) w--;
                if (w >= 10) w++;
            }
            switch(w){
                case 0:
                    host.exitMenus();
                    if(pinned&&atFirst){
                        host.cards.unpin(tile.id);
                        host.loadApplications();
                        host.toast("已取消置顶");
                    }else{
                        AppOrder.pinToFirst(host.preferences,host.cards,row,tile);
                        host.focusAfterLoad=tile.id;
                        host.loadApplications();
                        host.toast("已置顶到首位");
                    }
                    break;
                case 1:
                    host.exitMenus();
                    host.home.beginMove();
                    break;
                case 2:
                    renameCard(tile);
                    break;
                case 3:
                    cardCustomize(tile);
                    break;
                case 4:
                    coverOptions(tile);
                    break;
                case 5:
                    host.cards.toggle("favorites",tile.id,!favorite);
                    host.loadApplications();
                    host.toast(favorite?"已取消收藏":"已加入收藏");
                    break;
                case 6:
                    assignTileToGroups(tile, 0);
                    break;
                case 7:
                    if (isAutoLaunch) {
                        AutoLaunchPolicy.clear(host.preferences);
                        host.toast("已取消开机打开");
                    } else {
                        AutoLaunchPolicy.set(host.preferences, tile.id, tile.label, tile.kind);
                        host.toast("已设为开机打开：" + tile.label);
                    }
                    break;
                case 8:
                    if (host.appLock != null) host.appLock.toggleTileLockWithAuth(tile);
                    break;
                case 9:
                    cardSettings(tile);
                    break;
                case 10:
                    uninstall(tile);
                    break;
                case 11:
                    host.cards.reset(tile.id);
                    host.loadApplications();
                    break;
                case 12:
                    if(tile.kind==1)host.launch(tile);
                    else{
                        String pkg=packageNameOf(tile.id);
                        String version="";
                        boolean system=false,updated=false;
                        try{
                            PackageManager pm=host.getPackageManager();
                            PackageInfo pi=pm.getPackageInfo(pkg,0);
                            if(pi!=null&&pi.versionName!=null)version=pi.versionName;
                            ApplicationInfo ai=pm.getApplicationInfo(pkg,0);
                            system=(ai.flags&ApplicationInfo.FLAG_SYSTEM)!=0;
                            updated=(ai.flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0;
                        }catch(Exception ignored){}
                        String kindText=system?(updated?"系统预装（已更新，可卸载更新）":"系统预装应用"):"用户安装应用（可卸载）";
                        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("app_info",tile.id))
                                .setTitle(tile.label)
                                .setMessage("版本："+(version.isEmpty()?"未知":version)+"\n包名："+pkg+"\n类型："+kindText)
                                .setPositiveButton("打开应用",(x,y)->host.launch(tile))
                                .setNeutralButton("系统应用信息",(x,y)->openSystemAppInfo(pkg))
                                .setNegativeButton("返回",null).create());
                    }
                    break;
            }
        }).setNegativeButton("返回",null).create());
    }
    void cardCustomize(Tile tile){
        if(host.phone!=null)host.phone.clearPreview();
        CardStore.Dimensions dim=host.cards.dimensions(tile.id);
        int gWidth=host.preferences.getInt("card_width",100);
        int gHeight=host.preferences.getInt("card_height",100);
        int gDepth=host.preferences.getInt("card_depth",0);
        int gRadius=host.preferences.getInt("card_radius",32);
        LinearLayout panel=new LinearLayout(host);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setDescendantFocusability(LinearLayout.FOCUS_AFTER_DESCENDANTS);
        float density=host.getResources().getDisplayMetrics().density;
        int gap=Math.round(6*density);
        final ParameterCard[] cards=new ParameterCard[4];
        Runnable collapseOthers=()->{
            for(ParameterCard c:cards)if(c!=null&&c.isExpanded())c.collapse(false);
        };
        java.util.function.Consumer<ParameterCard> collapseExcept=keep->{
            for(ParameterCard c:cards)if(c!=null&&c!=keep&&c.isExpanded())c.collapse(false);
        };
        cards[0]=new ParameterCard(host,"卡片宽度","%",CardStore.MIN_WIDTH,CardStore.MAX_WIDTH,
                dim.width>0?dim.width:gWidth,
                dim.width>0?"已独立设置 · 范围 60%–160%":"当前跟随全局 · 调整即独立生效",
                v->{
                    dim.width=v;
                    host.cards.setDimensions(tile.id,dim);
                    host.catalog.applyDimensions(tile.id,dim);
                },null,()->collapseExcept.accept(cards[0]));
        cards[1]=new ParameterCard(host,"卡片高度","%",CardStore.MIN_HEIGHT,CardStore.MAX_HEIGHT,
                dim.height>0?dim.height:gHeight,
                dim.height>0?"已独立设置 · 范围 60%–150%":"当前跟随全局 · 调整即独立生效",
                v->{
                    dim.height=v;
                    host.cards.setDimensions(tile.id,dim);
                    host.catalog.applyDimensions(tile.id,dim);
                },null,()->collapseExcept.accept(cards[1]));
        cards[2]=new ParameterCard(host,"卡片厚度","%",CardStore.MIN_DEPTH,CardStore.MAX_DEPTH,
                dim.depth>=0?dim.depth:gDepth,
                dim.depth>=0?"已独立设置 · 立体厚度与悬浮阴影":"当前跟随全局 · 调整即独立生效",
                v->{
                    dim.depth=v;
                    host.cards.setDimensions(tile.id,dim);
                    host.catalog.applyDimensions(tile.id,dim);
                },null,()->collapseExcept.accept(cards[2]));
        cards[3]=new ParameterCard(host,"卡片圆角","",CardStore.MIN_RADIUS,CardStore.MAX_RADIUS,
                dim.radius>=0?dim.radius:gRadius,
                dim.radius>=0?"已独立设置 · 范围 0–90":"当前跟随全局 · 调整即独立生效",
                v->{
                    dim.radius=v;
                    host.cards.setDimensions(tile.id,dim);
                    host.catalog.applyDimensions(tile.id,dim);
                },null,()->collapseExcept.accept(cards[3]));
        for(ParameterCard c:cards){
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=gap;
            panel.addView(c,lp);
        }
        ArgbEvaluator colors=new ArgbEvaluator();
        String[] actions={"手机扫码上传封面图片…","更换封面样式 / 本地图片…"};
        for(int i=0;i<actions.length;i++){
            final int index=i;
            TextView row=new TextView(host);
            row.setText(actions[i]);
            row.setTextColor(Color.WHITE);
            row.setTextSize(13.5f);
            int pad=Math.round(12*density);
            row.setPadding(pad,pad,pad,pad);
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            GradientDrawable surface=TvDialog.background(0xFF232C37,pad);
            surface.setStroke(Math.round(density),0x14FFFFFF);
            row.setBackground(surface);
            UiMotion focus=new UiMotion(row,0,30,value->{
                surface.setColor((Integer)colors.evaluate(value,0xFF232C37,0xFF334A5E));
                surface.setStroke(Math.round(density),(Integer)colors.evaluate(value,0x14FFFFFF,0x55FFFFFF));
            });
            row.setOnFocusChangeListener((v,focused)->focus.to(focused?1:0));
            row.setOnClickListener(v->{
                collapseOthers.run();
                if(index==0)host.phone.showCardCoverImport(tile);
                else coverOptions(tile);
            });
            LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);
            lp.bottomMargin=gap;
            panel.addView(row,lp);
        }
        TvDialog page=new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("card_size",tile.id))
                .setTitle("自定义 · "+tile.label)
                .setPreview("cards")
                .setView(panel)
                .setBackHandler(()->{
                    for(ParameterCard c:cards){
                        if(c!=null&&c.isExpanded()){
                            c.collapse(true);
                            return true;
                        }
                    }
                    return false;
                })
                .setInlineButton("恢复跟随全局",(d,w)->{
                    collapseOthers.run();
                    dim.width=0;
                    dim.height=0;
                    dim.depth=-1;
                    dim.radius=-1;
                    host.cards.resetDimensions(tile.id);
                    host.catalog.applyDimensions(tile.id,dim);
                    cards[0].setValue(gWidth,false);
                    cards[1].setValue(gHeight,false);
                    cards[2].setValue(gDepth,false);
                    cards[3].setValue(gRadius,false);
                    host.toast("已恢复跟随全局尺寸");
                })
                .create();
        host.showDialog(page);
        panel.post(()->cards[0].focusHeader());
    }
    void cardSettings(Tile tile){
        boolean pinned=host.cards.contains("pinned",tile.id),favorite=host.cards.contains("favorites",tile.id);
        ArrayList<String> options=new ArrayList<>();
        options.add(pinned?"取消置顶":"置顶卡片");
        options.add(favorite?"取消收藏":"加入收藏");
        options.add("自定义长宽高");
        options.add("更换封面");
        if (tile.kind == 1) options.add("设备图标");
        options.add("隐藏卡片");
        if(tile.kind==0)options.add("卸载应用");
        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("card",tile.id)).setTitle("单独卡片设置 · "+tile.label)
                .setMessage("只影响当前卡片；整行排序请到应用与媒体设置。")
                .setItems(options.toArray(new String[0]),(d,w)->{
            if(w==0){
                if(pinned)host.cards.unpin(tile.id);
                else host.cards.pinFirst(tile.id);
                host.loadApplications();
                cardSettings(tile);
            }else if(w==1){
                host.cards.toggle("favorites",tile.id,!favorite);
                host.loadApplications();
                cardSettings(tile);
            }else if(w==2){
                cardCustomize(tile);
            }else if(w==3){
                coverOptions(tile);
            }else if(tile.kind==1&&w==4){
                inputIconOptions(tile);
            }
            else if((tile.kind==0&&w==4)||(tile.kind==1&&w==5))host.showDialog(new TvDialog.Builder(host).setPageId("hide_confirm").setTitle("隐藏「"+tile.label+"」？")
                    .setMessage("从桌面与收藏中隐藏，不卸载。可在应用与媒体设置中恢复。")
                    .setPositiveButton("隐藏",(x,y)->{
                host.cards.toggle("hidden",tile.id,true);
                host.loadApplications();
                host.showDialog(new TvDialog.Builder(host)
                        .setPageId("hide_done").setTitle("卡片已隐藏").setMessage("可以立即撤销，也可在应用与媒体设置中恢复。")
                        .setPositiveButton("撤销隐藏",(a,b)->{
                    host.cards.toggle("hidden",tile.id,false);
                    host.focusAfterLoad=tile.id;
                    host.exitMenus();
                    host.loadApplications();
                })
                        .setNegativeButton("返回桌面",(a,b)->host.exitMenus()).create());
            }).setNegativeButton("取消",null).create());
            else uninstall(tile);
        }).setNegativeButton("返回",null).create());
    }
    void sorting() {
        String mode=AppOrder.mode(host.preferences);
        int selected=java.util.Arrays.asList(AppOrder.MODES).indexOf(mode);
        host.showDialog(new TvDialog.Builder(host).setPageId("app_sort").setTitle("应用排序")
                .setMessage("置顶卡片始终优先。上次打开记录从 Marco TV 启动的应用；首字母按中文拼音 / 字母比较。自定义顺序独立保存，切换方式不会清空。")
                .setSingleChoiceItems(AppOrder.LABELS,selected,(d,w)->{
            if(AppOrder.MODES[w].equals("custom")&&host.preferences.getString("order_tv","").isEmpty()) {
                for(Row row:host.home.rows)if(row.orderKey.equals("order_tv")) {
                    StringBuilder order=new StringBuilder();
                    for(Tile t:row.tiles){
                        if(order.length()>0)order.append('|');
                        order.append(t.id);
                    }
                    host.preferences.edit().putString("order_tv",order.toString()).apply();
                }
            }
            host.preferences.edit().putString("tv_sort",AppOrder.MODES[w]).apply();
            host.sortCurrentApps();
            sorting();
        }).setNegativeButton("返回",null).create());
    }
    static String packageNameOf(String id){
        if(id==null)return "";
        int slash=id.indexOf('/');
        return slash>0?id.substring(0,slash):id;
    }
    void openSystemAppInfo(String pkg){
        try{
            host.startActivity(new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,Uri.parse("package:"+pkg)));
        }catch(RuntimeException error){
            host.toast("电视未提供应用信息页面");
        }
    }
    private static final class ManagedApp {
        String pkg,label,version;
        Intent intent;
        boolean system,updatedSystem,pinned,hidden;
        boolean canUninstall(){
            return !system||updatedSystem;
        }
    }
    private int appManagerGeneration;
    void appManager(){
        appManager(0);
    }
    void appManager(final int filter){
        final String[] filterNames={"全部应用","可卸载应用","已隐藏应用","系统应用"};
        final int mode=Math.max(0,Math.min(filterNames.length-1,filter));
        final int req=++appManagerGeneration;
        final int epoch=host.menuEpoch;
        host.showDialog(new TvDialog.Builder(host).setPageId("app_manager").setTitle("应用管理 · "+filterNames[mode])
                .setMessage("正在读取已安装应用…").setNegativeButton("返回",null).create());
        host.loader.execute(()->{
            ArrayList<ManagedApp> list=new ArrayList<>();
            HashSet<String> seen=new HashSet<>();
            PackageManager pm=host.getPackageManager();
            try{
                for(String category:new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER}){
                    for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN).addCategory(category),0)){
                        ActivityInfo a=info.activityInfo;
                        if(a==null||!AppEntries.launchable(host,a)||a.packageName.equals(host.getPackageName())||!seen.add(a.packageName))continue;
                        ManagedApp m=new ManagedApp();
                        m.pkg=a.packageName;
                        m.label=host.cards.name(m.pkg,String.valueOf(info.loadLabel(pm)));
                        m.intent=new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(a.packageName,a.name))
                                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                        int flags=a.applicationInfo.flags;
                        m.system=(flags&ApplicationInfo.FLAG_SYSTEM)!=0;
                        m.updatedSystem=(flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0;
                        m.pinned=host.cards.contains("pinned",m.pkg);
                        m.hidden=host.cards.contains("hidden",m.pkg);
                        try{
                            PackageInfo pi=pm.getPackageInfo(m.pkg,0);
                            m.version=pi!=null&&pi.versionName!=null?pi.versionName:"";
                        }catch(Exception ignored){
                            m.version="";
                        }
                        if(mode==1&&!m.canUninstall())continue;
                        if(mode==2&&!m.hidden)continue;
                        if(mode==3&&!m.system)continue;
                        list.add(m);
                    }
                }
                Collator order=Collator.getInstance(Locale.CHINA);
                Collections.sort(list,(a,b)->{
                    int tierA=a.system?(a.updatedSystem?1:2):0;
                    int tierB=b.system?(b.updatedSystem?1:2):0;
                    if(tierA!=tierB)return Integer.compare(tierA,tierB);
                    if(a.hidden!=b.hidden)return a.hidden?1:-1;
                    return order.compare(a.label,b.label);
                });
            }catch(RuntimeException ignored){}
            host.handler.post(()->{
                if(req!=appManagerGeneration||host.isDestroyed()||epoch!=host.menuEpoch||!host.isPage("app_manager"))return;
                String[] labels=new String[list.size()];
                for(int i=0;i<list.size();i++){
                    ManagedApp m=list.get(i);
                    StringBuilder sb=new StringBuilder(m.label);
                    if(m.pinned)sb.append(" [置顶]");
                    if(m.hidden)sb.append(" [已隐藏]");
                    if(m.system)sb.append(m.updatedSystem?" [系统·已更新]":" [系统]");
                    if(!m.version.isEmpty())sb.append(" · v").append(m.version);
                    sb.append(!m.system?" · 可卸载":(m.updatedSystem?" · 可卸载更新":" · 系统内置"));
                    labels[i]=sb.toString();
                }
                int nextFilter=(mode+1)%filterNames.length;
                TvDialog.Builder b=new TvDialog.Builder(host).setPageId("app_manager")
                        .setTitle("应用管理 · "+filterNames[mode]+"（"+list.size()+"）")
                        .setMessage(list.isEmpty()?"当前筛选下没有应用，可切换筛选条件查看。":"选择应用进行打开、置顶、隐藏、系统确认卸载或查看系统应用信息。")
                        .setNeutralButton("切换："+filterNames[nextFilter],(d,w)->appManager(nextFilter))
                        .setNegativeButton("返回",null);
                if(!list.isEmpty())b.setItems(labels,(d,w)->{
                    ManagedApp m=list.get(w);
                    managePackage(m.pkg,m.label,m.intent);
                });
                host.showDialog(b.create());
            });
        });
    }
    void managePackage(final String pkg,final String label,final Intent launchIntent){
        String version="";
        boolean system=false,updated=false;
        ApplicationInfo info=null;
        try{
            PackageManager pm=host.getPackageManager();
            info=pm.getApplicationInfo(pkg,0);
            system=(info.flags&ApplicationInfo.FLAG_SYSTEM)!=0;
            updated=(info.flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0;
            PackageInfo pi=pm.getPackageInfo(pkg,0);
            if(pi!=null&&pi.versionName!=null)version=pi.versionName;
        }catch(Exception ignored){
            host.toast("应用已发生变化，请重新打开列表");
            return;
        }
        final ApplicationInfo appInfo=info;
        final boolean isSystem=system,isUpdated=updated;
        final boolean pinned=host.cards.contains("pinned",pkg),hidden=host.cards.contains("hidden",pkg);
        String uninstallLabel=isSystem?(isUpdated?"卸载更新（系统确认）":"系统内置应用（不可直接卸载）"):"卸载应用（系统确认）";
        String[] options={
                "打开应用",
                "添加到桌面 / 选择入口",
                pinned?"取消置顶":"置顶到首位",
                hidden?"恢复显示到桌面":"从桌面隐藏",
                uninstallLabel,
                "系统应用信息（清缓存 / 强停）"
        };
        StringBuilder msg=new StringBuilder("包名：").append(pkg);
        if(!version.isEmpty())msg.append("\n版本：").append(version);
        msg.append("\n类型：").append(isSystem?(isUpdated?"系统预装（已更新，可卸载更新）":"系统预装应用"):"用户安装应用（可卸载）");
        if(pinned||hidden)msg.append("\n状态：").append(pinned?"已置顶":"").append(pinned&&hidden?" · ":"").append(hidden?"已隐藏":"");
        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("pkg",pkg))
                .setTitle("管理 · "+label).setMessage(msg.toString())
                .setItems(options,(d,w)->{
                    if(w==0){
                        Intent target=launchIntent!=null?launchIntent:host.getPackageManager().getLaunchIntentForPackage(pkg);
                        if(target==null){
                            host.toast("该应用没有默认可启动页面");
                            return;
                        }
                        Tile t=new Tile();
                        t.id=pkg;
                        t.label=label;
                        t.intent=target;
                        host.launch(t);
                    }else if(w==1){
                        host.library.choose(appInfo);
                    }else if(w==2){
                        if(pinned)host.cards.unpin(pkg);
                        else host.cards.pinFirst(pkg);
                        host.loadApplications();
                        host.toast(pinned?"已取消置顶":"已置顶到首位");
                        managePackage(pkg,label,launchIntent);
                    }else if(w==3){
                        host.cards.toggle("hidden",pkg,!hidden);
                        host.loadApplications();
                        host.toast(hidden?"已恢复显示到桌面":"已从桌面隐藏");
                        managePackage(pkg,label,launchIntent);
                    }else if(w==4){
                        uninstallPackage(pkg,label);
                    }else{
                        openSystemAppInfo(pkg);
                    }
                }).setNegativeButton("返回",null).create());
    }
    private void uninstall(Tile tile) {
        uninstallPackage(packageNameOf(tile.id),tile.label);
    }
    void uninstallPackage(String pkg,String label) {
        boolean system=false,updatedSystem=false;
        try {
            int flags=host.getPackageManager().getApplicationInfo(pkg,0).flags;
            system=(flags&ApplicationInfo.FLAG_SYSTEM)!=0;
            updatedSystem=(flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0;
        }catch(Exception ignored){}
        if(system&&!updatedSystem) {
            host.showDialog(new TvDialog.Builder(host).setTitle("系统内置应用")
                    .setMessage("此应用由电视系统预装，不能当作普通应用卸载。可以隐藏卡片，或前往系统应用信息查看缓存与停用选项。")
                    .setPositiveButton("查看系统应用信息",(d,w)->openSystemAppInfo(pkg))
                    .setNegativeButton("返回",null).create());
            return;
        }
        String title=updatedSystem?("卸载「"+label+"」的更新？"):("卸载「"+label+"」？");
        String body=updatedSystem
                ?"此为系统预装应用的更新版本。将打开系统卸载确认页，确认后将卸载更新并还原出厂版本。"
                :"将打开系统卸载确认页。确认卸载后，应用及其本地数据将被删除。";
        host.showDialog(new TvDialog.Builder(host).setTitle(title)
                .setMessage(body)
                .setPositiveButton("继续卸载",(d,w)->{
            try {
                host.startActivity(new Intent(Intent.ACTION_DELETE,Uri.parse("package:"+pkg)));
            }
            catch(RuntimeException error){
                host.toast("电视未允许卸载此应用");
            }
        }).setNegativeButton("取消",null).create());
    }

    void renameCard(Tile tile) {
        EditText input = new EditText(host);
        input.setSingleLine(true);
        input.setText(tile.label);
        input.selectAll();
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(32)});
        input.setHint("输入卡片名称");
        input.setContentDescription("卡片名称");
        int padding = Math.round(24 * host.getResources().getDisplayMetrics().density);
        input.setPadding(padding, padding / 2, padding, padding / 2);
        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("rename",tile.id))
                .setTitle("重命名卡片").setView(input)
                .setPositiveButton("保存", (d, w) -> {
            host.cards.setName(tile.id, input.getText().toString());
            host.loadApplications();
        })
                .setNeutralButton("原始名称", (d, w) -> {
            host.cards.setName(tile.id, "");
            host.loadApplications();
        })
                .setNegativeButton("返回", null).create());
    }

    void inputIconOptions(Tile tile) {
        String current = host.cards.inputIcon(tile.id);
        int selected = InputSourcePolicy.indexOfIcon(current);
        android.graphics.drawable.Drawable[] icons = new android.graphics.drawable.Drawable[InputSourcePolicy.ICON_KEYS.length];
        for (int i = 0; i < InputSourcePolicy.ICON_KEYS.length; i++) {
            icons[i] = new InputIconDrawable(InputSourcePolicy.ICON_KEYS[i]);
        }
        host.showDialog(new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("input_icon", tile.id))
                .setTitle("设备图标 · " + tile.label)
                .setMessage("选择信号源卡片的矢量设备图标；支持与自定义名称一并纳入本地备份。")
                .setSingleChoiceItems(InputSourcePolicy.ICON_LABELS, selected, (d, which) -> {
                    if (which >= 0 && which < InputSourcePolicy.ICON_KEYS.length) {
                        host.cards.setInputIcon(tile.id, InputSourcePolicy.ICON_KEYS[which]);
                        host.loadApplications();
                        host.toast("已更换图标：" + InputSourcePolicy.ICON_LABELS[which]);
                    }
                })
                .setIcons(icons)
                .setNegativeButton("返回", null)
                .create());
    }

    void coverOptions(Tile tile) {
        String[] names = {"手机扫码上传图片…", "电视本地图片…", "原始图标或横幅", "午夜蓝", "森林绿", "暖琥珀", "雾紫"};
        String[] styles = {"qr", "image", "original", "blue", "green", "amber", "purple"};
        host.showDialog(new TvDialog.Builder(host).setPageId(SettingsCatalog.scope("cover",tile.id)).setTitle("更换封面 · " + tile.label)
                .setItems(names, (d, which) -> {
            if (which == 0) {
                host.phone.showCardCoverImport(tile);
            }
            else if (which == 1) {
                host.cover.pendingId = tile.id;
                host.handler.post(host.cover::chooseCoverImage);
            }
            else {
                host.cards.cover(tile.id, styles[which]);
                host.loadApplications();
            }
        }).setNegativeButton("返回", null).create());
    }

    void hiddenCards() {
        ArrayList<Tile> hidden = new ArrayList<>();
        for (Tile tile : host.allTiles) if (host.cards.contains("hidden", tile.id)) hidden.add(tile);
        if (hidden.isEmpty()) {
            host.toast("没有隐藏的卡片");
            return;
        }
        String[] labels = new String[hidden.size()];
        for (int i = 0; i < hidden.size(); i++) labels[i] = hidden.get(i).label;
        host.showDialog(new TvDialog.Builder(host).setPageId("hidden_cards").setTitle("恢复隐藏的桌面卡片").setItems(labels, (d, which) -> {
            host.cards.toggle("hidden", hidden.get(which).id, false);
            host.loadApplications();
        }).setNeutralButton("全部恢复", (d, w) -> {
            for (String id : host.cards.set("hidden")) host.cards.toggle("hidden", id, false);
            host.loadApplications();
        }).setNegativeButton("返回", null).create());
    }

    void appearanceSettings(){
        personalization("cards");
    }

    void performanceTierSettings() {
        final int autoTier = host.performanceAutoTier();
        final int currentOverride = PerformanceTier.readManualOverride(host.preferences);
        String msg = "本机自动判定：" + PerformanceTier.tierLabel(autoTier)
                + "\n• 效果优先：阴影、3D 厚度层、掠光、视差与启动转场全开"
                + "\n• 均衡：关闭掠光，高斯阴影仅保留一层"
                + "\n• 流畅优先：关闭阴影位图、3D 厚度层、视差与启动转场，焦点缩放直接跳到目标"
                + "\n\n手动覆盖优先于自动判定；在中低配设备上强制开启更高渲染档位时，将提供 30 秒安全确认倒计时，超时未确认自动回滚。";
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("performance_tier")
                .setTitle("性能档位")
                .setMessage(msg)
                .setSingleChoiceItems(PerformanceTier.OVERRIDE_LABELS, currentOverride, (d, which) -> {
                    int livePrior = PerformanceTier.readManualOverride(host.preferences);
                    if (DisplaySafetyGuard.requiresSafetyConfirmation(autoTier, livePrior, which)) {
                        applyPerformanceTierWithSafetyCountdown(livePrior, which);
                        return;
                    }
                    DisplaySafetyGuard.confirmPending(DisplaySafetyGuard.prefs(host));
                    PerformanceTier.setManualOverride(host.preferences, which);
                    applyLivePerformanceRefresh();
                    host.toast("性能档位：" + PerformanceTier.settingsSummary(host.preferences, host.performanceAutoPrefs()));
                    performanceTierSettings();
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private void applyLivePerformanceRefresh() {
        if (host.home != null) {
            host.home.refreshAppearance();
            host.home.invalidate();
        }
        host.syncLiveWallpaper();
    }

    private void applyPerformanceTierWithSafetyCountdown(final int priorOverride, final int candidateOverride) {
        final android.content.SharedPreferences guardPrefs = DisplaySafetyGuard.prefs(host);
        DisplaySafetyGuard.armPending(host.preferences, guardPrefs, priorOverride, candidateOverride);
        applyLivePerformanceRefresh();

        final boolean[] settled = new boolean[]{false};
        final long deadlineElapsed = android.os.SystemClock.elapsedRealtime()
                + DisplaySafetyGuard.COUNTDOWN_SECONDS * 1000L;
        final android.widget.TextView countdownView = new android.widget.TextView(host);
        countdownView.setTextColor(0xFFFFDF9E);
        countdownView.setTextSize(15f);
        int pad = Math.round(8f * host.getResources().getDisplayMetrics().density);
        countdownView.setPadding(0, pad, 0, pad);
        countdownView.setText("剩余确认时间：" + DisplaySafetyGuard.COUNTDOWN_SECONDS + " 秒（超时或按返回将自动恢复原设置）");

        final Runnable refreshParentPage = () -> {
            if (!host.isDestroyed() && host.foreground && host.dialogs.hasPage("performance_tier")) {
                host.handler.post(() -> {
                    if (!host.isDestroyed() && host.foreground && host.isPage("performance_tier")) {
                        performanceTierSettings();
                    }
                });
            }
        };

        final Runnable doRollback = () -> {
            if (settled[0]) return;
            settled[0] = true;
            if (DisplaySafetyGuard.rollbackPending(host.preferences, guardPrefs) >= 0) {
                Diagnostics.event("DISPLAY_SAFETY_COUNTDOWN_ROLLBACK");
                applyLivePerformanceRefresh();
                if (!host.isDestroyed()) {
                    host.toast("未确认高画质渲染档位，已自动恢复为原安全设置");
                }
                refreshParentPage.run();
            }
        };

        final TvDialog confirmDialog = new TvDialog.Builder(host)
                .setPageId("performance_tier_confirm")
                .setTitle("确认保留新的渲染档位？")
                .setMessage("已临时切换为「" + PerformanceTier.overrideLabel(candidateOverride) + "」。\n"
                        + "若遥控器响应变慢或画面异常，无需操作，30 秒后将自动恢复原档位。")
                .setView(countdownView)
                .setPositiveButton("保留当前档位", (dlg, w) -> {
                    settled[0] = true;
                    DisplaySafetyGuard.confirmPending(guardPrefs);
                    host.toast("已保留性能档位：" + PerformanceTier.settingsSummary(host.preferences, host.performanceAutoPrefs()));
                    refreshParentPage.run();
                })
                .setNegativeButton("立即恢复原设置", (dlg, w) -> doRollback.run())
                .create();
        confirmDialog.onLeave(doRollback);
        host.showDialog(confirmDialog);

        final Runnable tick = new Runnable() {
            @Override public void run() {
                if (settled[0] || host.isDestroyed()) {
                    return;
                }
                long leftMs = deadlineElapsed - android.os.SystemClock.elapsedRealtime();
                int leftSec = (int) Math.ceil(leftMs / 1000.0);
                if (leftSec <= 0) {
                    doRollback.run();
                    if (confirmDialog.isShowing()) {
                        confirmDialog.dismiss();
                    } else if (host.dialogs.hasPage("performance_tier_confirm")) {
                        host.dialogs.popTo("performance_tier");
                    }
                    return;
                }
                countdownView.setText("剩余确认时间：" + leftSec + " 秒（超时或按返回将自动恢复原设置）");
                host.handler.postDelayed(this, Math.min(1000L, Math.max(150L, leftMs - (leftSec - 1) * 1000L)));
            }
        };
        host.handler.postDelayed(tick, 1000L);
    }

    void systemPanel(){
        final int epoch=host.menuEpoch;
        SystemIntegration.show(host,d->{
            if(epoch==host.menuEpoch)host.showDialog(d);
        });
    }

    void autoLaunchSettings() {
        AutoLaunchPolicy.Target current = AutoLaunchPolicy.read(host.preferences);
        boolean wakeEnabled = host.preferences.getBoolean("recent_wake", true);
        StringBuilder msg = new StringBuilder();
        if (current.isEmpty()) {
            msg.append("当前未设置开机/唤醒直达目标。\n\n可在首页任意应用或信号源卡片上长按确认键选择「设为开机打开」，或直接在下方列表选择。");
        } else {
            msg.append("当前目标：").append(current.displayLabel())
                    .append(current.kind == AutoLaunchPolicy.KIND_INPUT ? "（信号源）" : "（应用）")
                    .append("\n开机或唤醒回到 Marco TV 后延迟 1.5 秒自动打开；目标应用卸载时自动清除。");
            if (!wakeEnabled) {
                msg.append("\n\n提示：「唤醒后恢复桌面」当前已关闭，待机唤醒后不会自动直达，仅开机回到桌面时生效。");
            }
        }
        ArrayList<Tile> candidates = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        for (Tile t : host.allTiles) {
            if (t != null && t.id != null && seen.add(t.id)) candidates.add(t);
        }
        ArrayList<String> labels = new ArrayList<>();
        if (!current.isEmpty()) labels.add("取消开机打开（当前：" + current.displayLabel() + "）");
        for (Tile t : candidates) {
            String suffix = t.kind == AutoLaunchPolicy.KIND_INPUT ? " [信号源]" : "";
            String mark = t.id.equals(current.id) ? " ✓" : "";
            labels.add(t.label + suffix + mark);
        }
        TvDialog.Builder b = new TvDialog.Builder(host)
                .setPageId("auto_launch_target")
                .setTitle("开机/唤醒直达")
                .setMessage(msg.toString())
                .setNegativeButton("返回", null);
        if (!labels.isEmpty()) {
            final boolean hasCancel = !current.isEmpty();
            b.setItems(labels.toArray(new String[0]), (d, w) -> {
                if (hasCancel && w == 0) {
                    AutoLaunchPolicy.clear(host.preferences);
                    host.toast("已取消开机打开");
                    autoLaunchSettings();
                    return;
                }
                int idx = hasCancel ? w - 1 : w;
                if (idx >= 0 && idx < candidates.size()) {
                    Tile chosen = candidates.get(idx);
                    AutoLaunchPolicy.set(host.preferences, chosen.id, chosen.label, chosen.kind);
                    host.toast("已设为开机打开：" + chosen.label);
                    autoLaunchSettings();
                }
            });
        }
        host.showDialog(b.create());
    }

    // ── Custom & Built-in Shelf Group Management ────────────────────────────────
    private boolean isTileInShelfGroup(String groupId, Tile tile) {
        if (groupId == null || tile == null || tile.id == null) return false;
        if (ShelfGroupModel.isCustomGroupId(groupId)) {
            return host.cards.customGroupMembers(groupId).contains(tile.id);
        }
        if (ShelfGroupModel.GROUP_FAVORITES.equals(groupId)) {
            return host.cards.contains("favorites", tile.id);
        }
        if (ShelfGroupModel.GROUP_MY_APPS.equals(groupId)) {
            if (host.cards.contains(ShelfGroupModel.PREF_TV_ADD, tile.id)) return true;
            return tile.defaultShelf == 0 && !host.cards.contains(ShelfGroupModel.PREF_TV_REMOVE, tile.id);
        }
        if (ShelfGroupModel.GROUP_OTHER.equals(groupId)) {
            return tile.defaultShelf == 2 && !host.cards.contains(ShelfGroupModel.PREF_OTHER_REMOVE, tile.id);
        }
        if (ShelfGroupModel.GROUP_INPUTS.equals(groupId)) {
            return tile.defaultShelf == 1;
        }
        return false;
    }

    private int shelfGroupMemberCount(String groupId) {
        int count = 0;
        HashSet<String> seen = new HashSet<>();
        for (Tile t : host.allTiles) {
            if (t == null || t.id == null || !seen.add(t.id)) continue;
            if (host.cards.contains("hidden", t.id)) continue;
            if (isTileInShelfGroup(groupId, t)) count++;
        }
        return count;
    }

    private String[] buildShelfGroupLabels(List<String> order) {
        String[] labels = new String[order.size() + 1];
        int customCount = host.cards.customGroupIds().size();
        labels[0] = customCount >= ShelfGroupModel.MAX_CUSTOM_GROUPS
                ? "自定义分组已达上限（" + ShelfGroupModel.MAX_CUSTOM_GROUPS + "）"
                : "＋ 新增自定义分组";
        for (int i = 0; i < order.size(); i++) {
            String gid = order.get(i);
            String title = host.cards.shelfGroupTitle(gid);
            int count = shelfGroupMemberCount(gid);
            String tag = "";
            if (host.cards.isShelfHidden(gid)) tag = " · 已隐藏";
            else if (ShelfGroupModel.isCustomGroupId(gid)) tag = " · 自定义";
            labels[i + 1] = (i + 1) + ". " + title + "（" + count + " 项" + tag + "）";
        }
        return labels;
    }

    void shelfGroups() {
        @SuppressWarnings("unchecked")
        final List<String>[] orderRef = new List[]{host.cards.shelfOrder()};
        String[] labels = buildShelfGroupLabels(orderRef[0]);
        final TvDialog[] pageRef = {null};
        TvDialog page = new TvDialog.Builder(host)
                .setPageId("shelf_groups")
                .setTitle("桌面分组管理")
                .setMessage("新增、删除或隐藏桌面分组，配置每个分组内的应用，并上下调整首页各分组的显示顺序。")
                .setItems(labels, (d, w) -> {
                    if (w == 0) {
                        if (host.cards.customGroupIds().size() >= ShelfGroupModel.MAX_CUSTOM_GROUPS) {
                            host.toast("自定义分组最多支持 " + ShelfGroupModel.MAX_CUSTOM_GROUPS + " 个");
                            shelfGroups();
                            return;
                        }
                        createShelfGroupDialog(null);
                        return;
                    }
                    int idx = w - 1;
                    List<String> cur = orderRef[0];
                    if (idx >= 0 && idx < cur.size()) {
                        shelfGroupDetail(cur.get(idx), null);
                    }
                })
                .setNeutralButton("恢复默认顺序", (d, w) -> {
                    for (String builtin : ShelfGroupModel.DEFAULT_ORDER) {
                        host.cards.setShelfHidden(builtin, false);
                    }
                    host.cards.setShelfOrder(ShelfGroupModel.DEFAULT_ORDER);
                    host.loadApplications();
                    host.toast("已恢复默认分组顺序与显示");
                    shelfGroups();
                })
                .setNegativeButton("返回", null)
                .create();
        pageRef[0] = page;
        page.onReturn(() -> {
            orderRef[0] = host.cards.shelfOrder();
            if (pageRef[0] != null) {
                pageRef[0].updateItems(buildShelfGroupLabels(orderRef[0]));
            }
        });
        host.showDialog(page);
    }

    private void createShelfGroupDialog(final Tile initialTile) {
        String[] choices = new String[ShelfGroupModel.PRESET_NAMES.length + 1];
        choices[0] = "自定义输入名称…";
        System.arraycopy(ShelfGroupModel.PRESET_NAMES, 0, choices, 1, ShelfGroupModel.PRESET_NAMES.length);
        String msg = initialTile != null
                ? "选择常用分组名称，或自定义输入；创建后将自动把「" + initialTile.label + "」加入该分组。"
                : "选择常用分组名称，或自定义输入新分组名；创建后可直接挑选分组内的应用。";
        host.showDialog(new TvDialog.Builder(host)
                .setPageId("shelf_group_create")
                .setTitle("新增自定义分组")
                .setMessage(msg)
                .setItems(choices, (d, w) -> {
                    if (w == 0) {
                        promptCustomGroupName(null, initialTile);
                    } else {
                        finishCreateCustomGroup(ShelfGroupModel.PRESET_NAMES[w - 1], initialTile);
                    }
                })
                .setNegativeButton("返回", null)
                .create());
    }

    private void promptCustomGroupName(final String renameGroupId, final Tile initialTile) {
        final boolean isRename = renameGroupId != null;
        EditText input = new EditText(host);
        input.setSingleLine(true);
        if (isRename) {
            input.setText(host.cards.shelfGroupTitle(renameGroupId));
            input.selectAll();
        }
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24)});
        input.setHint("例如：影音追剧、游戏大厅");
        input.setContentDescription("分组名称");
        int padding = Math.round(24 * host.getResources().getDisplayMetrics().density);
        input.setPadding(padding, padding / 2, padding, padding / 2);
        host.showDialog(new TvDialog.Builder(host)
                .setPageId(isRename ? SettingsCatalog.scope("shelf_rename", renameGroupId) : "shelf_group_name")
                .setTitle(isRename ? "重命名分组" : "输入新分组名称")
                .setView(input)
                .setPositiveButton("确定", (d, w) -> {
                    String title = ShelfGroupModel.sanitizeTitle(input.getText().toString());
                    if (title.isEmpty()) {
                        host.toast("分组名称不能为空");
                        return;
                    }
                    if (isRename) {
                        if (host.cards.renameCustomGroup(renameGroupId, title)) {
                            host.loadApplications();
                            host.toast("已重命名为「" + title + "」");
                        }
                        shelfGroupDetail(renameGroupId, null);
                    } else {
                        finishCreateCustomGroup(title, initialTile);
                    }
                })
                .setNegativeButton("取消", null)
                .create());
    }

    private void finishCreateCustomGroup(String name, Tile initialTile) {
        List<String> members = initialTile != null ? Collections.singletonList(initialTile.id) : Collections.emptyList();
        String newId = host.cards.createCustomGroup(name, members);
        if (newId == null) {
            host.toast("自定义分组最多支持 " + ShelfGroupModel.MAX_CUSTOM_GROUPS + " 个");
            if (initialTile != null) assignTileToGroups(initialTile, 0);
            else shelfGroups();
            return;
        }
        if (initialTile != null && host.cards.contains("hidden", initialTile.id)) {
            host.cards.toggle("hidden", initialTile.id, false);
        }
        host.loadApplications();
        String title = host.cards.shelfGroupTitle(newId);
        if (initialTile != null) {
            host.toast("已创建分组「" + title + "」并加入「" + initialTile.label + "」");
            host.dialogs.popTo(SettingsCatalog.scope("tile_groups", initialTile.id));
            assignTileToGroups(initialTile, 0);
        } else {
            host.toast("已新增分组「" + title + "」，请勾选要显示的应用");
            host.dialogs.popTo("shelf_groups");
            configureGroupMembers(newId, 0);
        }
    }

    private void shelfGroupDetail(final String groupId, String focusAction) {
        final List<String> order = host.cards.shelfOrder();
        final int idx = order.indexOf(groupId);
        if (idx < 0) {
            if (!host.dialogs.popTo("shelf_groups")) shelfGroups();
            return;
        }
        final boolean custom = ShelfGroupModel.isCustomGroupId(groupId);
        final boolean hidden = host.cards.isShelfHidden(groupId);
        final String title = host.cards.shelfGroupTitle(groupId);
        final ArrayList<String> keys = new ArrayList<>();
        final ArrayList<String> labels = new ArrayList<>();
        final boolean canConfigure = !ShelfGroupModel.GROUP_INPUTS.equals(groupId);
        if (canConfigure) {
            keys.add("configure");
            labels.add("配置分组内应用（当前 " + shelfGroupMemberCount(groupId) + " 项）");
        }
        if (idx > 0) {
            keys.add("up");
            labels.add("上移一位（移至第 " + idx + " 位）");
        }
        if (idx < order.size() - 1) {
            keys.add("down");
            labels.add("下移一位（移至第 " + (idx + 2) + " 位）");
        }
        if (custom) {
            keys.add("rename");
            labels.add("重命名分组");
            keys.add("delete");
            labels.add("删除此分组");
        } else {
            keys.add(hidden ? "show" : "hide");
            labels.add(hidden ? "恢复在桌面显示此分组" : "从桌面隐藏此分组");
        }
        String statusText = "当前顺序：第 " + (idx + 1) + " / " + order.size() + " 位 · "
                + (custom ? "自定义分组" : (hidden ? "系统分组（已隐藏）" : "系统分组"));
        final TvDialog[] detailRef = {null};
        TvDialog page = new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("shelf_group", groupId))
                .setTitle("分组 · " + title)
                .setMessage(statusText)
                .setItems(labels.toArray(new String[0]), (d, w) -> {
                    if (w < 0 || w >= keys.size()) return;
                    String action = keys.get(w);
                    if ("configure".equals(action)) {
                        configureGroupMembers(groupId, 0);
                    } else if ("up".equals(action)) {
                        if (host.cards.moveShelfGroup(groupId, -1)) {
                            host.loadApplications();
                            host.toast("已将「" + title + "」上移一位");
                        }
                        shelfGroupDetail(groupId, "up");
                    } else if ("down".equals(action)) {
                        if (host.cards.moveShelfGroup(groupId, 1)) {
                            host.loadApplications();
                            host.toast("已将「" + title + "」下移一位");
                        }
                        shelfGroupDetail(groupId, "down");
                    } else if ("rename".equals(action)) {
                        promptCustomGroupName(groupId, null);
                    } else if ("delete".equals(action)) {
                        host.showDialog(new TvDialog.Builder(host)
                                .setPageId(SettingsCatalog.scope("shelf_delete", groupId))
                                .setTitle("删除分组「" + title + "」？")
                                .setMessage("仅移除此桌面分组，不会卸载或删除任何应用。")
                                .setPositiveButton("确认删除", (cd, cw) -> {
                                    host.cards.deleteCustomGroup(groupId);
                                    host.preferences.edit().remove(ShelfGroupModel.rowOrderKey(groupId)).apply();
                                    host.loadApplications();
                                    host.toast("已删除分组「" + title + "」");
                                    if (!host.dialogs.popTo("shelf_groups")) shelfGroups();
                                })
                                .setNegativeButton("取消", null)
                                .create());
                    } else if ("hide".equals(action)) {
                        if (!host.cards.setShelfHidden(groupId, true)) {
                            host.toast("桌面至少需要保留一个可见分组");
                        } else {
                            host.loadApplications();
                            host.toast("已隐藏分组「" + title + "」");
                        }
                        shelfGroupDetail(groupId, "show");
                    } else if ("show".equals(action)) {
                        host.cards.setShelfHidden(groupId, false);
                        host.loadApplications();
                        host.toast("已恢复显示「" + title + "」");
                        shelfGroupDetail(groupId, "hide");
                    }
                })
                .setNegativeButton("返回", null)
                .create();
        detailRef[0] = page;
        if (canConfigure) {
            page.onReturn(() -> {
                if (detailRef[0] != null && !labels.isEmpty()) {
                    labels.set(0, "配置分组内应用（当前 " + shelfGroupMemberCount(groupId) + " 项）");
                    detailRef[0].updateItems(labels.toArray(new String[0]));
                }
            });
        }
        host.showDialog(page);
        if (focusAction != null) {
            int targetIdx = keys.indexOf(focusAction);
            if (targetIdx < 0 && "up".equals(focusAction)) targetIdx = keys.indexOf("down");
            if (targetIdx < 0 && "down".equals(focusAction)) targetIdx = keys.indexOf("up");
            if (targetIdx >= 0 && targetIdx < labels.size()) {
                page.focusItem(targetIdx);
                page.restoreFocus();
            }
        }
    }

    void configureGroupMembers(final String groupId, int focusIdx) {
        final String title = host.cards.shelfGroupTitle(groupId);
        final ArrayList<Tile> candidates = new ArrayList<>();
        HashSet<String> seen = new HashSet<>();
        boolean otherOnly = ShelfGroupModel.GROUP_OTHER.equals(groupId);
        for (Tile t : host.allTiles) {
            if (t == null || t.id == null || !seen.add(t.id)) continue;
            if (otherOnly && t.defaultShelf != 2) continue;
            candidates.add(t);
        }
        final Collator collator = Collator.getInstance(Locale.CHINA);
        Collections.sort(candidates, (a, b) -> {
            String la = a.label == null ? "" : a.label;
            String lb = b.label == null ? "" : b.label;
            return collator.compare(la, lb);
        });
        if (candidates.isEmpty()) {
            host.toast("暂无可配置的应用");
            return;
        }
        String[] labels = new String[candidates.size()];
        int selectedCount = 0;
        for (int i = 0; i < candidates.size(); i++) {
            Tile t = candidates.get(i);
            boolean inGroup = !host.cards.contains("hidden", t.id) && isTileInShelfGroup(groupId, t);
            if (inGroup) selectedCount++;
            String suffix = t.kind == 1 ? " [信号源]" : "";
            labels[i] = (inGroup ? "[✓] " : "[ ] ") + t.label + suffix;
        }
        TvDialog page = new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("shelf_members", groupId))
                .setTitle("配置应用 · " + title + "（" + selectedCount + "）")
                .setMessage("按确定键立即勾选或取消该分组内的应用；修改即时生效。")
                .setItems(labels, (d, w) -> {
                    if (w < 0 || w >= candidates.size()) return;
                    Tile chosen = candidates.get(w);
                    boolean currentlyIn = !host.cards.contains("hidden", chosen.id) && isTileInShelfGroup(groupId, chosen);
                    boolean nextIn;
                    if (ShelfGroupModel.isCustomGroupId(groupId)) {
                        if (!currentlyIn && host.cards.customGroupMembers(groupId).size() >= ShelfGroupModel.MAX_MEMBERS) {
                            host.toast("单个分组最多支持 " + ShelfGroupModel.MAX_MEMBERS + " 项");
                            configureGroupMembers(groupId, w);
                            return;
                        }
                        nextIn = host.cards.toggleCustomGroupMember(groupId, chosen.id);
                    } else if (ShelfGroupModel.GROUP_FAVORITES.equals(groupId)) {
                        nextIn = !currentlyIn;
                        host.cards.toggle("favorites", chosen.id, nextIn);
                    } else if (ShelfGroupModel.GROUP_MY_APPS.equals(groupId)) {
                        nextIn = host.cards.toggleMyAppsMember(chosen.id, currentlyIn);
                    } else {
                        nextIn = host.cards.toggleOtherAppsMember(chosen.id, currentlyIn);
                    }
                    if (nextIn && host.cards.contains("hidden", chosen.id)) {
                        host.cards.toggle("hidden", chosen.id, false);
                    }
                    host.loadApplications();
                    configureGroupMembers(groupId, w);
                })
                .setNegativeButton("完成", null)
                .create();
        host.showDialog(page);
        if (focusIdx >= 0 && focusIdx < labels.length) {
            page.focusItem(focusIdx);
            page.restoreFocus();
        }
    }

    void assignTileToGroups(final Tile tile, int focusIdx) {
        if (tile == null || tile.id == null) return;
        final ArrayList<String> targetGroups = new ArrayList<>();
        for (String gid : host.cards.shelfOrder()) {
            if (ShelfGroupModel.GROUP_INPUTS.equals(gid)) continue;
            if (ShelfGroupModel.GROUP_OTHER.equals(gid) && tile.defaultShelf != 2) continue;
            targetGroups.add(gid);
        }
        String[] labels = new String[targetGroups.size() + 1];
        labels[0] = "＋ 新增分组并加入此卡片";
        for (int i = 0; i < targetGroups.size(); i++) {
            String gid = targetGroups.get(i);
            boolean inGroup = isTileInShelfGroup(gid, tile);
            String title = host.cards.shelfGroupTitle(gid);
            String suffix = ShelfGroupModel.isCustomGroupId(gid) ? " · 自定义" : "";
            labels[i + 1] = (inGroup ? "[✓] " : "[ ] ") + title + suffix;
        }
        TvDialog page = new TvDialog.Builder(host)
                .setPageId(SettingsCatalog.scope("tile_groups", tile.id))
                .setTitle("分组归属 · " + tile.label)
                .setMessage("按确定键将该卡片加入或移出对应桌面分组。")
                .setItems(labels, (d, w) -> {
                    if (w == 0) {
                        if (host.cards.customGroupIds().size() >= ShelfGroupModel.MAX_CUSTOM_GROUPS) {
                            host.toast("自定义分组最多支持 " + ShelfGroupModel.MAX_CUSTOM_GROUPS + " 个");
                            assignTileToGroups(tile, 0);
                            return;
                        }
                        createShelfGroupDialog(tile);
                        return;
                    }
                    int idx = w - 1;
                    if (idx < 0 || idx >= targetGroups.size()) return;
                    String gid = targetGroups.get(idx);
                    boolean currentlyIn = isTileInShelfGroup(gid, tile);
                    boolean nextIn;
                    if (ShelfGroupModel.isCustomGroupId(gid)) {
                        nextIn = host.cards.toggleCustomGroupMember(gid, tile.id);
                    } else if (ShelfGroupModel.GROUP_FAVORITES.equals(gid)) {
                        nextIn = !currentlyIn;
                        host.cards.toggle("favorites", tile.id, nextIn);
                    } else if (ShelfGroupModel.GROUP_MY_APPS.equals(gid)) {
                        nextIn = host.cards.toggleMyAppsMember(tile.id, currentlyIn);
                    } else {
                        nextIn = host.cards.toggleOtherAppsMember(tile.id, currentlyIn);
                    }
                    if (nextIn && host.cards.contains("hidden", tile.id)) {
                        host.cards.toggle("hidden", tile.id, false);
                    }
                    host.loadApplications();
                    String gTitle = host.cards.shelfGroupTitle(gid);
                    host.toast(nextIn ? "已加入「" + gTitle + "」" : "已移出「" + gTitle + "」");
                    assignTileToGroups(tile, w);
                })
                .setNegativeButton("完成", null)
                .create();
        host.showDialog(page);
        if (focusIdx >= 0 && focusIdx < labels.length) {
            page.focusItem(focusIdx);
            page.restoreFocus();
        }
    }
}
