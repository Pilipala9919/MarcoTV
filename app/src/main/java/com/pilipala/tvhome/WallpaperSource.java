// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.graphics.*;
import android.net.Uri;
import android.util.DisplayMetrics;
import android.view.Display;
import android.view.WindowManager;
import java.io.*;

final class WallpaperSource {
    static final String[] TITLES={"雾蓝海岸","暖沙丘","极夜山脊","旧版峡谷","圣诞松林 · 圣诞姐姐","暖灯木屋 · 圣诞姐姐"};
    static final String[] ASSETS={"wallpapers/coast.jpg","wallpapers/dunes.jpg","wallpapers/aurora.jpg","canyon.jpg","wallpapers/christmas-sister-forest.jpg","wallpapers/christmas-sister-cabin.jpg"};
    static Bitmap load(Context context){
        SharedPreferences p=context.getSharedPreferences("home",0);
        return load(context,p.getString("wallpaper",""),p.getInt("wallpaper_builtin",0));
    }
    static Bitmap load(Context context,String uri,int builtin){
        int maxWidth=cap(context)[0], maxHeight=cap(context)[1];
        Bitmap.Config leanConfig=ArtworkCache.lean(context)?Bitmap.Config.RGB_565:Bitmap.Config.ARGB_8888;
        if(!uri.isEmpty())try {
            BitmapFactory.Options o=new BitmapFactory.Options();
            o.inJustDecodeBounds=true;
            try(InputStream in=context.getContentResolver().openInputStream(Uri.parse(uri))){
                BitmapFactory.decodeStream(in,null,o);
            }
            o.inSampleSize=1;
            while(o.outWidth/o.inSampleSize>maxWidth||o.outHeight/o.inSampleSize>maxHeight)o.inSampleSize*=2;
            o.inJustDecodeBounds=false;
            o.inPreferredConfig=leanConfig;
            try(InputStream in=context.getContentResolver().openInputStream(Uri.parse(uri))){
                Bitmap b=BitmapFactory.decodeStream(in,null,o);
                if(b!=null)return b;
            }
        }catch(Exception ignored){}
        int index=Math.max(0,Math.min(ASSETS.length-1,builtin));
        try {
            BitmapFactory.Options o=new BitmapFactory.Options();
            o.inJustDecodeBounds=true;
            try(InputStream in=context.getAssets().open(ASSETS[index])){
                BitmapFactory.decodeStream(in,null,o);
            }
            o.inSampleSize=1;
            while(o.outWidth/o.inSampleSize>maxWidth||o.outHeight/o.inSampleSize>maxHeight)o.inSampleSize*=2;
            o.inJustDecodeBounds=false;
            o.inPreferredConfig=leanConfig;
            try(InputStream in=context.getAssets().open(ASSETS[index])){
                return BitmapFactory.decodeStream(in,null,o);
            }
        }catch(IOException ignored){}
        return null;
    }

    /** Wallpapers are drawn into a 1920x1080 design canvas; cap decode size accordingly. */
    private static int[] cap(Context context){
        WindowManager manager=(WindowManager)context.getSystemService(Context.WINDOW_SERVICE);
        DisplayMetrics metrics=new DisplayMetrics();
        if(manager!=null&&manager.getDefaultDisplay()!=null)manager.getDefaultDisplay().getRealMetrics(metrics);
        return new int[]{Math.min(Math.max(metrics.widthPixels,1280),1920),Math.min(Math.max(metrics.heightPixels,720),1080)};
    }
}
