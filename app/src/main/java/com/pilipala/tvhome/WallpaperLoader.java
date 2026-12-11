// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Bitmap;

/** Decodes the configured wallpaper off the main thread; only the newest request reaches HomeView. */
final class WallpaperLoader {
    private final MainActivity host;
    private volatile int wallpaperGeneration;
    private volatile int publishedGeneration;

    WallpaperLoader(MainActivity host) {
        this.host = host;
    }

    int currentGeneration() {
        return publishedGeneration;
    }

    void load() {
        final int generation = ++wallpaperGeneration;
        final String uri=host.appearance().getString("wallpaper","");
        final String videoPath=host.appearance().getString("wallpaper_video","");
        final int builtin=host.appearance().getInt("wallpaper_builtin",0);
        final int width=host.home.getWidth()>0?host.home.getWidth():host.getResources().getDisplayMetrics().widthPixels;
        final int height=host.home.getHeight()>0?host.home.getHeight():host.getResources().getDisplayMetrics().heightPixels;
        host.wallpaperReads.execute(() -> {
            if(generation!=wallpaperGeneration||Thread.currentThread().isInterrupted())return;
            Bitmap ready = WallpaperSource.load(host,uri,builtin);
            PreviewBackdrop backdrop=new PreviewBackdrop();
            backdrop.prepare(ready,width,height,generation);
            final float topLeftLum = DesktopContrast.sampleTopLeftLuminance(ready);
            final float topRightLum = DesktopContrast.sampleTopRightLuminance(ready);
            final float shelfLum = DesktopContrast.sampleShelfLuminance(ready);
            host.handler.post(() -> {
                if (!host.isDestroyed() && generation == wallpaperGeneration) {
                    publishedGeneration = generation;
                    Bitmap previous = host.home.wallpaper;
                    host.home.setWallpaper(ready);
                    host.home.setWallpaperLuminance(topLeftLum, topRightLum, shelfLum);
                    host.home.overviewRenderer.backdrop(backdrop, generation);
                    host.onWallpaperGenerationChanged(generation);
                    if (previous != null && previous != ready && previous != host.home.wallpaper) previous.recycle();
                    if (host.stage != null) {
                        host.stage.liveWallpaper.setVideoPath(videoPath);
                        host.syncLiveWallpaper();
                    }
                    host.home.invalidate();
                }else{
                    backdrop.clear();
                    if(ready!=null)ready.recycle();
                }
            });
        });
    }
}
