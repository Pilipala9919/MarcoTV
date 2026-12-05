// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;
import android.app.*;import android.os.*;import android.content.*;import android.view.*;import android.widget.*;import java.util.*;import java.lang.reflect.*;
public final class DrawerHomeChecks extends Instrumentation {
 MainActivity host;int passed;
 Object field(Object o,String n){try{Field f=o.getClass().getDeclaredField(n);f.setAccessible(true);return f.get(o);}catch(Exception e){throw new RuntimeException(e);}}
 void check(String n,boolean ok){if(!ok)throw new AssertionError(n);passed++;Bundle b=new Bundle();b.putString("stream","PASS "+n+"\n");sendStatus(0,b);}
 void ui(Runnable r){final Throwable[] e={null};runOnMainSync(()->{try{r.run();}catch(Throwable t){e[0]=t;}});if(e[0]!=null)throw new AssertionError(e[0]);}
 TvDialog page(){return (TvDialog)field(host.dialogs,"activeDialog");}
 boolean capture;
 GridLayout grid(){
  if(page()==null)return null;
  Object view=field(field(page(),"spec"),"view");
  return view instanceof AllAppsPage?((AllAppsPage)view).grid:null;
 }
 public void onCreate(Bundle b){super.onCreate(b);capture=b!=null&&"true".equals(b.getString("screenshot"));start();}
 void checkScaleSettings(){
  android.content.SharedPreferences prefs=host.preferences;
  boolean had=prefs.contains("focus_scale");
  int before=prefs.getInt("focus_scale",16);
  try{
   for(int value:new int[]{0,30}){
    prefs.edit().putInt("focus_scale",value).apply();
    host.home.refreshAppearance();
    DrawerCard first=(DrawerCard)grid().getChildAt(0);
    check("drawer_follows_scale_setting_"+value,Math.abs(first.face.getScaleX()-(1+value/100f))<.001);
   }
  }finally{
   android.content.SharedPreferences.Editor restore=prefs.edit();
   if(had)restore.putInt("focus_scale",before);else restore.remove("focus_scale");
   restore.apply();host.home.refreshAppearance();
  }
 }
 void awaitScale(boolean pressed)throws Exception{
  final boolean[] ready={false};
  for(int i=0;i<100&&!ready[0];i++){
   ui(()->{
    DrawerCard card=(DrawerCard)grid().getChildAt(0);
    float expected=Tile.zoom(host.home.cardFocusScale(),1,pressed?1:0);
    ready[0]=Math.abs(card.face.getScaleX()-expected)<.0005f && Math.abs(card.face.getScaleY()-expected)<.0005f;
   });
   if(!ready[0])Thread.sleep(60);
  }
  check(pressed?"drawer_matches_desktop_press_scale":"drawer_matches_desktop_focus_scale",ready[0]);
 }
 void chooseDrawerFilter(int option){
  ui(()->{
   AllAppsPage drawer=(AllAppsPage)field(field(page(),"spec"),"view");
   TextView button=(TextView)field(drawer,"filterButton");
   button.requestFocus();button.performClick();
   check("drawer_filter_picker_"+option,host.isPage("all_apps_filter"));
   chooseItem(option);
  });waitForIdleSync();
 }
 void chooseItem(int index){
  ((TextView)((List<?>)field(page(),"itemViews")).get(index)).performClick();
 }
 void checkShortPress(){
  final AllAppsDrawer.Entry[] selected={null};
  ui(()->{
   AllAppsPage drawer=(AllAppsPage)field(field(page(),"spec"),"view");
   DrawerCard card=(DrawerCard)grid().getChildAt(0);
   card.requestFocus();
   for(Object item:(List<?>)field(drawer,"catalog")){
    AllAppsDrawer.Entry entry=(AllAppsDrawer.Entry)item;
    if(entry.id.equals(card.getTag()))selected[0]=entry;
   }
  });
  android.content.SharedPreferences prefs=host.preferences;
  String openedKey="opened:"+selected[0].id;
  Map<String,?> before=prefs.getAll();
  ActivityMonitor launch=addMonitor(selected[0].intent.getComponent().getClassName(),null,true);
  try{
   sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
   check("remote_short_press_launches_selected_app_once",launch.getHits()==1);
  }finally{
   removeMonitor(launch);
   android.content.SharedPreferences.Editor restore=prefs.edit();
   for(String key:new String[]{openedKey,"last_open_counter"}){
    if(before.containsKey(key))restore.putLong(key,(Long)before.get(key));else restore.remove(key);
   }
   restore.apply();
  }
 }
 void checkMergedManagement()throws Exception{
  final String[] pkg={null};
  ui(()->{
   DrawerCard card=(DrawerCard)grid().getChildAt(Math.min(1,grid().getChildCount()-1));
   pkg[0]=(String)card.getTag();card.requestFocus();
  });
  final boolean hidden=host.cards.contains("hidden",pkg[0]);
  long down=SystemClock.uptimeMillis();
  sendKeySync(new KeyEvent(down,down,KeyEvent.ACTION_DOWN,KeyEvent.KEYCODE_DPAD_CENTER,0));
  Thread.sleep(ViewConfiguration.getLongPressTimeout()+250);
  sendKeySync(new KeyEvent(down,SystemClock.uptimeMillis(),KeyEvent.ACTION_UP,KeyEvent.KEYCODE_DPAD_CENTER,0));
  try{
   ui(()->{
    check("remote_hold_manages_selected_package",host.isPage(SettingsCatalog.scope("pkg",pkg[0])));
    if(!hidden)chooseItem(3);
    host.panelWindow().onBackPressed();
   });waitForIdleSync();
   ui(()->check("back_from_management_focuses_same_package",grid().findViewWithTag(pkg[0]).isFocused()));
   chooseDrawerFilter(2);
   ui(()->{
    View card=grid().findViewWithTag(pkg[0]);
    check("hidden_app_remains_manageable",card!=null&&card.getContentDescription().toString().contains("已隐藏"));
    card.requestFocus();card.performLongClick();chooseItem(3);
    host.panelWindow().onBackPressed();
   });waitForIdleSync();
   ui(()->{
    check("restored_app_leaves_hidden_filter",grid().findViewWithTag(pkg[0])==null);
    check("filtered_grid_retains_focus_after_removal",page().getCurrentFocus()!=null);
   });
   for(int filter:new int[]{1,3}){
    chooseDrawerFilter(filter);
    ui(()->{
     boolean valid=true;
     for(int i=0;i<grid().getChildCount();i++){
      String id=(String)grid().getChildAt(i).getTag();
      try{
       int flags=host.getPackageManager().getApplicationInfo(id,0).flags;
       boolean system=(flags&android.content.pm.ApplicationInfo.FLAG_SYSTEM)!=0;
       valid&=filter==3?system:(!system||(flags&android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)!=0);
      }catch(Exception e){throw new AssertionError(e);}
     }
     check("filter_matches_package_flags_"+filter,valid);
    });
   }
   chooseDrawerFilter(0);
   ui(()->check("restored_app_returns_to_all",grid().findViewWithTag(pkg[0])!=null));
   checkShortPress();
  }finally{
   ui(()->{host.cards.toggle("hidden",pkg[0],hidden);host.loadApplications();});
  }
 }
 void saveScreen(String filename) throws Exception {
  android.app.UiAutomation automation=getUiAutomation();
  android.graphics.Bitmap shot=null;
  for(int i=0;i<6;i++){
   Thread.sleep(450);
   try(android.os.ParcelFileDescriptor.AutoCloseInputStream in=new android.os.ParcelFileDescriptor.AutoCloseInputStream(
           automation.executeShellCommand("screencap -p"))){
    shot=android.graphics.BitmapFactory.decodeStream(in);
   }
   if(shot!=null && android.graphics.Color.rgb(0,0,0)!=shot.getPixel(shot.getWidth()/2,shot.getHeight()/2))break;
   if(shot!=null)shot.recycle();
   shot=null;
  }
  if(shot==null)throw new AssertionError("No rendered screenshot for "+filename+"");
  try(java.io.FileOutputStream out=new java.io.FileOutputStream(new java.io.File(host.getExternalFilesDir(null),filename))){
   shot.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out);
  }finally{shot.recycle();}
 }
 void waitForHomeWindow() throws Exception {
  for(int i=0;i<150;i++){
   final boolean[] ready={false};
   ui(()->ready[0]=host.hasWindowFocus()&&host.home.isFocused()&&!host.panelWindow().isAnimatingClose());
   if(ready[0])return;
   Thread.sleep(100);
  }
  throw new AssertionError("Desktop did not regain window focus");
 }
 void checkWallpaperFocus() throws Exception {
  final Dialog[] overlay={null};
  ui(()->{
   check("focused_home_allows_wallpaper",host.canDecodeWallpaperFrames());
   overlay[0]=new Dialog(host);
   overlay[0].setContentView(new TextView(host));
   overlay[0].show();
  });
  try{
   final boolean[] transferred={false};
   for(int i=0;i<100&&!transferred[0];i++){
    ui(()->transferred[0]=overlay[0].getWindow().getDecorView().hasWindowFocus()
        && !host.hasWindowFocus() && !host.canDecodeWallpaperFrames());
    if(!transferred[0])Thread.sleep(50);
   }
   ui(()->check("focus_loss_stops_wallpaper_with_activity_still_resumed overlay="
       +overlay[0].getWindow().getDecorView().hasWindowFocus()+" home="+host.hasWindowFocus()
       +" resumed="+host.foreground+" framesAllowed="+host.canDecodeWallpaperFrames(),
       transferred[0]&&host.foreground));
  }finally{
   ui(()->overlay[0].dismiss());
  }
  waitForHomeWindow();
  ui(()->check("returning_focus_allows_wallpaper_again",host.canDecodeWallpaperFrames()));
  java.util.concurrent.CountDownLatch dispatched=new java.util.concurrent.CountDownLatch(1);
  ui(()->host.launchAfterWallpaperRelease(result->{
   result.finished(true);
   dispatched.countDown();
  }));
  if(!dispatched.await(10,java.util.concurrent.TimeUnit.SECONDS))throw new AssertionError("Wallpaper release timed out");
  ui(()->{
   // Android also reports user interaction just before it pauses an Activity for an app launch.
   host.onUserInteraction();
   check("departure_callback_keeps_wallpaper_released",!host.canDecodeWallpaperFrames());
   host.launchAfterWallpaperRelease(result->result.finished(false));
   check("failed_launch_restores_visible_wallpaper",host.canDecodeWallpaperFrames());
  });
 }
 void checkControlCenter() throws Exception {
  ui(()->{host.exitMenus();host.home.setIdle(false);host.home.row=-1;host.home.headerMenu.collapseToBrand();host.home.requestFocus();});
  waitForHomeWindow();
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
  Thread.sleep(600);
  ui(()->check("clock_button_opens_control_center",host.isPage("control_center")));
  if(capture)saveScreen("control-center.png");
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
  ui(()->check("control_center_opens_device_wifi",host.isPage("wifi_popover")||host.isPage("网络与 Wi-Fi")));
  sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);Thread.sleep(300);
  ui(()->{
   check("wifi_back_restores_control_center",host.isPage("control_center"));
   ControlCenter.Sheet sheet=(ControlCenter.Sheet)field(field(page(),"spec"),"view");
   check("wifi_entry_retains_focus",sheet.wifi.isFocused());
  });
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
  ui(()->check("focus_moves_to_control_slider",page().getCurrentFocus() instanceof SeekBar));
  sendKeyDownUpSync(KeyEvent.KEYCODE_BACK);Thread.sleep(400);
  ui(()->check("control_center_returns_to_clock",!host.dialogs.open()&&host.home.headerMenu.selected()==HomeHeaderMenu.SLOT_WIFI));
 }
 public void onStart(){Bundle result=new Bundle();try{
 setInTouchMode(false);
 host=(MainActivity)startActivitySync(new Intent().setClassName("com.pilipala.tvhome","com.pilipala.tvhome.MainActivity").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));Thread.sleep(1500);
 for(int i=0;i<150;i++){
  final boolean[] ready={false};ui(()->ready[0]=host.hasWindowFocus()&&!host.home.rows.isEmpty());
  if(ready[0])break;
  Thread.sleep(100);
 }
 ui(()->{host.exitMenus();host.home.setIdle(false);host.home.row=-1;host.home.headerMenu.collapseToBrand();host.home.requestFocus();});
 waitForHomeWindow();
 checkWallpaperFocus();
 sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
 sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
 ui(()->check("header_all_apps_focused",host.home.headerMenu.selected()==HomeHeaderMenu.SLOT_ALL_APPS));
 sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_CENTER);
 ui(()->check("header_all_apps_opens_drawer",host.isPage("all_apps")&&!host.home.headerMenu.isExpanded()));
 for(int i=0;i<100;i++){final boolean[] ready={false};ui(()->ready[0]=grid()!=null&&grid().getChildCount()>0&&grid().getChildAt(0).getWidth()>0);if(ready[0])break;Thread.sleep(100);}
 ui(()->{
  GridLayout g=grid();
  check("drawer_grid_loaded",g!=null&&g.getChildCount()>0&&page().isFullscreen());
  check("drawer_has_five_columns",g.getColumnCount()==5);
  HashSet<Object> ids=new HashSet<>();boolean labels=true,focusable=true;int art=0;
  for(int i=0;i<g.getChildCount();i++){
   DrawerCard card=(DrawerCard)g.getChildAt(i);
   labels&=card.caption.getText().length()>0;focusable&=card.isFocusable();ids.add(card.getTag());
   if(card.face.getBackground() instanceof android.graphics.drawable.BitmapDrawable){
    android.graphics.Bitmap bmp=((android.graphics.drawable.BitmapDrawable)card.face.getBackground()).getBitmap();
    if(bmp.getWidth()*9!=bmp.getHeight()*16)throw new AssertionError("drawer artwork aspect");
    art++;
   }
  }
  check("drawer_packages_unique",ids.size()==g.getChildCount());
  check("drawer_has_accessible_names",labels);
  check("drawer_cells_focusable",focusable);
  DrawerCard first=(DrawerCard)g.getChildAt(0);
  check("drawer_first_cell_focuses",first.requestFocus());
  check("drawer_directional_target",g.getChildCount()==1||first.getNextFocusRightId()==g.getChildAt(1).getId());
  check("drawer_contains_wide_artwork",art>0);
  check("drawer_rounds_actual_banner",first.face.getClipToOutline()&&DrawerCard.radius(first.face.getHeight())>=first.face.getHeight()*.23f);
 });
 awaitScale(false);
 ui(this::checkScaleSettings);
 if(capture)saveScreen("drawer-check.png");
 ui(()->((DrawerCard)grid().getChildAt(0)).setPressed(true));
 awaitScale(true);
 ui(()->((DrawerCard)grid().getChildAt(0)).setPressed(false));
 final int[] total={0};ui(()->total[0]=grid().getChildCount());
 if(total[0]>1){
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_RIGHT);
  ui(()->check("remote_right_moves_to_next_banner",grid().getChildAt(1).isFocused()));
 }
 if(total[0]>6){
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_DOWN);
  ui(()->check("remote_down_keeps_column",grid().getChildAt(6).isFocused()));
  sendKeyDownUpSync(KeyEvent.KEYCODE_DPAD_UP);
  ui(()->check("remote_up_returns_to_column",grid().getChildAt(1).isFocused()));
 }
 ui(()->{
  DrawerCard first=(DrawerCard)grid().getChildAt(0);
  android.graphics.Bitmap sample=android.graphics.Bitmap.createBitmap(first.face.getWidth(),first.face.getHeight(),android.graphics.Bitmap.Config.ARGB_8888);
  first.face.getBackground().draw(new android.graphics.Canvas(sample));
  check("drawer_artwork_pixels_follow_rounded_outline",android.graphics.Color.alpha(sample.getPixel(1,1))==0);
  sample.recycle();
  if(grid().getChildCount()>1){
   View next=first.focusSearch(View.FOCUS_RIGHT);
   check("drawer_focus_moves_right",next==grid().getChildAt(1)&&next.requestFocus());
   next.performLongClick();
   check("drawer_long_press_opens_management",!host.isPage("all_apps"));
   host.panelWindow().onBackPressed();
   check("drawer_returns_to_managed_app",host.isPage("all_apps")&&next.isFocused());
  }
 });checkMergedManagement();ui(()->{
 host.panelWindow().onBackPressed();check("drawer_back_skips_loading_page",!host.isPage("all_apps"));
 check("drawer_back_returns_to_brand",host.home.row==-1&&!host.home.headerMenu.isExpanded()&&host.home.headerMenu.selected()==HomeHeaderMenu.SLOT_BRAND);
 Map<String,?> before=SystemIntegration.prefs(host).getAll();int alias=host.getPackageManager().getComponentEnabledSetting(new ComponentName(host,"com.pilipala.tvhome.HomeActivity"));host.defaultHome.show();check("simple_home_page_opens",host.isPage("default_home"));check("opening_home_help_does_not_change_settings",before.equals(SystemIntegration.prefs(host).getAll())&&alias==host.getPackageManager().getComponentEnabledSetting(new ComponentName(host,"com.pilipala.tvhome.HomeActivity")));host.defaultHome.help();check("blocked_home_has_plain_help",host.isPage("default_home_help"));host.panelWindow().onBackPressed();check("home_help_back_restores_parent",host.isPage("default_home"));host.exitMenus();
 host.home.row=-1;host.home.headerMenu.collapseToBrand();check("header_starts_collapsed",!host.home.headerMenu.isExpanded());host.home.onKeyUp(23,new KeyEvent(1,23));check("header_expands_on_confirm",host.home.headerMenu.isExpanded()&&host.home.headerMenu.selected()==HomeHeaderMenu.SLOT_SETTINGS);host.home.onKeyDown(22,new KeyEvent(0,22));host.home.onKeyUp(23,new KeyEvent(1,23));check("header_reopens_unified_drawer",host.isPage("all_apps")&&!host.home.headerMenu.isExpanded());host.exitMenus();
 });Thread.sleep(400);ui(()->check("closed_drawer_does_not_reopen_after_load",!host.isPage("all_apps")));
 checkControlCenter();
 result.putString("stream","OK "+passed+" drawer/home checks\n");
 }catch(Throwable e){result.putString("stream","FAIL "+e+"\n");}finally{if(host!=null)ui(()->host.exitMenus());}finish(-1,result);}
}
