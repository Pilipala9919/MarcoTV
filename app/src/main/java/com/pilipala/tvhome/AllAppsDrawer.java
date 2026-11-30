// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.*;
import java.text.Collator;
import java.util.*;

/** Launchable application grid, independent of desktop visibility and add-to-home. */
final class AllAppsDrawer {
    final MainActivity host;
    volatile int generation;
    AllAppsDrawer(MainActivity h){
        host=h;
    }
    static final class Entry {
        String label,id;
        Intent intent;
        ResolveInfo resolve;
        Bitmap artwork;
    }
    private AllAppsPage page;
    void appearanceChanged(){
        if(page!=null)page.syncFocusedCard();
    }
    void wallpaperChanged(){
        if(page!=null)page.invalidate();
    }
    void show(){
        final int request=++generation;
        AllAppsPage next=new AllAppsPage(host);
        page=next;
        TvDialog dialog=new TvDialog.Builder(host).setPageId("all_apps").fullscreen().setView(next).create();
        dialog.onLeave(()->{
            if(page==next){page=null;generation++;}
        });
        host.showDialog(dialog);
        final int epoch=host.menuEpoch;
        final int screenWidth=host.getResources().getDisplayMetrics().widthPixels;
        host.loader.execute(()->{
            ArrayList<Entry> entries=new ArrayList<>();
            HashSet<String> seen=new HashSet<>();
            PackageManager pm=host.getPackageManager();
            try{
                for(String category:new String[]{Intent.CATEGORY_LEANBACK_LAUNCHER,Intent.CATEGORY_LAUNCHER})for(ResolveInfo info:pm.queryIntentActivities(new Intent(Intent.ACTION_MAIN)
                        .addCategory(category),0)){
                    ActivityInfo a=info.activityInfo;
                    if(a==null||!AppEntries.launchable(host,a)||a.packageName.equals(host.getPackageName())||!seen.add(a.packageName))continue;
                    Entry e=new Entry();
                    e.resolve=info;
                    e.id=a.packageName;
                    e.label=String.valueOf(info.loadLabel(pm));
                    e.intent=new Intent(Intent.ACTION_MAIN).setComponent(new ComponentName(a.packageName,a.name))
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED);
                    entries.add(e);
                }
                Collator order=Collator.getInstance(Locale.CHINA);
                Collections.sort(entries,(a,b)->order.compare(a.label,b.label));
                // Bound the whole catalog, while giving full-width focused banners a sharper source.
                boolean lean=ArtworkCache.lean(host);
                int budget=lean?3*1024*1024:12*1024*1024;
                int byCount=(int)Math.sqrt(budget/(Math.max(1,entries.size())*2.25));
                int desired=Math.min(screenWidth/AllAppsPage.COLUMNS,lean?160:384);
                int thumbWidth=Math.max(64,Math.min(desired,byCount)/16*16);
                int thumbHeight=thumbWidth*9/16;
                for(int i=0;i<entries.size();i++){
                    if(request!=generation||epoch!=host.menuEpoch||host.isDestroyed())break;
                    try{
                        Entry e=entries.get(i);
                        Drawable banner=AppCatalog.loadHighResDrawable(pm,e.resolve,true);
                        if(banner!=null){
                            e.artwork=Bitmap.createBitmap(thumbWidth,thumbHeight,Bitmap.Config.ARGB_8888);
                            banner.setBounds(0,0,thumbWidth,thumbHeight);
                            banner.draw(new Canvas(e.artwork));
                        }else{
                            Drawable icon=AppCatalog.loadHighResDrawable(pm,e.resolve,false);
                            if(icon!=null)e.artwork=ArtworkStyle.card(icon,thumbWidth,thumbHeight);
                        }
                    }catch(OutOfMemoryError lowMemory){
                        // Keep the remaining launch targets available by name.
                        break;
                    }catch(RuntimeException ignored){}
                }
            }catch(RuntimeException failure){
                recycle(entries);
                host.handler.post(()->{
                    if(request==generation && page==next && !host.isDestroyed())next.failed();
                });
                return;
            }
            host.handler.post(()->{
                if(request!=generation||host.isDestroyed()||epoch!=host.menuEpoch||page!=next){
                    recycle(entries);
                    return;
                }
                next.loaded(entries);
            });
        });
    }
    private static void recycle(List<Entry> entries){
        for(Entry e:entries)if(e.artwork!=null&&!e.artwork.isRecycled()){
            e.artwork.recycle();
            e.artwork=null;
        }
    }
}
