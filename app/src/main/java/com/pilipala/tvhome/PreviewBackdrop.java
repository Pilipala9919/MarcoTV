// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.*;

/** Small cached wallpaper-only blur, compatible with pre-Android 12 televisions. */
final class PreviewBackdrop {
    private Bitmap source,blurred;
    private BitmapShader shader;
    private final Matrix shaderMatrix=new Matrix();
    private int generation,width,height;
    private final StabilityGuards.BackdropVersionTracker versionTracker=new StabilityGuards.BackdropVersionTracker();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF bounds=new RectF();
    /** Can be prepared on the wallpaper worker before publication to the UI. */
    void prepare(Bitmap wallpaper,int viewWidth,int viewHeight){
        prepare(wallpaper,viewWidth,viewHeight,wallpaper==null?-1:wallpaper.getGenerationId());
    }
    /** Can be prepared on the wallpaper worker with an explicit wallpaperGeneration tag. */
    void prepare(Bitmap wallpaper,int viewWidth,int viewHeight,int wallpaperGeneration){
        if(wallpaper==null||wallpaper.isRecycled()||viewWidth<=0||viewHeight<=0){
            clear();
            return;
        }
        if(blurred==null||source!=wallpaper||generation!=wallpaper.getGenerationId()
                ||width!=viewWidth||height!=viewHeight
                ||versionTracker.needsRegeneration(wallpaperGeneration,viewWidth,viewHeight)){
            clear();
            source=wallpaper;
            generation=wallpaper.getGenerationId();
            width=viewWidth;
            height=viewHeight;
            versionTracker.markGenerated(wallpaperGeneration,viewWidth,viewHeight);
            float ratio=Math.min(1,160f/Math.max(viewWidth,viewHeight));
            int w=Math.max(1,Math.round(viewWidth*ratio)),h=Math.max(1,Math.round(viewHeight*ratio));
            blurred=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);
            Canvas small=new Canvas(blurred);
            small.drawColor(0xFF0B121C);
            float scale=Math.max(w/(float)wallpaper.getWidth(),h/(float)wallpaper.getHeight());
            float sw=wallpaper.getWidth()*scale,sh=wallpaper.getHeight()*scale;
            bounds.set((w-sw)/2,(h-sh)/2,(w+sw)/2,(h+sh)/2);
            paint.setColor(Color.WHITE);
            small.drawBitmap(wallpaper,null,bounds,paint);
            int[] pixels=new int[w*h],scratch=new int[w*h];
            blurred.getPixels(pixels,0,w,0,0,w,h);
            // Three separable box passes soften detail without full-size allocations or GPU blur APIs.
            for(int pass=0;pass<3;pass++){
                blur(pixels,scratch,w,h,true);
                blur(scratch,pixels,w,h,false);
            }
            blurred.setPixels(pixels,0,w,0,0,w,h);
            shader=new BitmapShader(blurred,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
        }
    }
    void syncWallpaperGeneration(int wallpaperGeneration){
        if(blurred!=null&&versionTracker.lastGeneration()!=wallpaperGeneration){
            clear();
        }
    }
    int wallpaperGeneration(){
        return versionTracker.lastGeneration();
    }
    void draw(Canvas canvas,Bitmap wallpaper,int viewWidth,int viewHeight){
        drawWithScrim(canvas,wallpaper,viewWidth,viewHeight,0x980B121C);
    }
    void draw(Canvas canvas,Bitmap wallpaper,int viewWidth,int viewHeight,int wallpaperGeneration){
        drawWithScrim(canvas,wallpaper,viewWidth,viewHeight,0x980B121C,wallpaperGeneration);
    }
    void drawWithScrim(Canvas canvas,Bitmap wallpaper,int viewWidth,int viewHeight,int scrimColor){
        drawWithScrim(canvas,wallpaper,viewWidth,viewHeight,scrimColor,
                wallpaper==null?-1:wallpaper.getGenerationId());
    }
    void drawWithScrim(Canvas canvas,Bitmap wallpaper,int viewWidth,int viewHeight,int scrimColor,int wallpaperGeneration){
        prepare(wallpaper,viewWidth,viewHeight,wallpaperGeneration);
        if(blurred==null){
            canvas.drawColor(0xFF0B121C);
            return;
        }
        bounds.set(0,0,viewWidth,viewHeight);
        paint.setShader(null);
        paint.setColor(Color.WHITE);
        canvas.drawBitmap(blurred,null,bounds,paint);
        if(Color.alpha(scrimColor)>0){
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(scrimColor);
            canvas.drawRect(0,0,viewWidth,viewHeight,paint);
        }
    }
    void drawMask(Canvas canvas,Path mask,int viewWidth,int viewHeight){
        paint.setStyle(Paint.Style.FILL);
        if(blurred!=null&&shader!=null&&viewWidth>0&&viewHeight>0){
            shaderMatrix.setScale(viewWidth/(float)blurred.getWidth(),viewHeight/(float)blurred.getHeight());
            shader.setLocalMatrix(shaderMatrix);
            paint.setShader(shader);
            paint.setColor(Color.WHITE);
            canvas.drawPath(mask,paint);
            paint.setShader(null);
            return;
        }
        paint.setShader(null);
        paint.setColor(0xFF0B121C);
        canvas.drawPath(mask,paint);
    }
    private static void blur(int[] input,int[] output,int w,int h,boolean horizontal){
        int length=horizontal?w:h,lines=horizontal?h:w,radius=6,divisor=radius*2+1;
        for(int line=0;line<lines;line++){
            int a=0,r=0,g=0,b=0;
            for(int offset=-radius;offset<=radius;offset++){
                int position=Math.max(0,Math.min(length-1,offset));
                int c=input[horizontal?line*w+position:position*w+line];
                a+=Color.alpha(c);
                r+=Color.red(c);
                g+=Color.green(c);
                b+=Color.blue(c);
            }
            for(int position=0;position<length;position++){
                output[horizontal?line*w+position:position*w+line]=Color.argb(a/divisor,r/divisor,g/divisor,b/divisor);
                int before=Math.max(0,position-radius),after=Math.min(length-1,position+radius+1);
                int old=input[horizontal?line*w+before:before*w+line],next=input[horizontal?line*w+after:after*w+line];
                a+=Color.alpha(next)-Color.alpha(old);
                r+=Color.red(next)-Color.red(old);
                g+=Color.green(next)-Color.green(old);
                b+=Color.blue(next)-Color.blue(old);
            }
        }
    }
    void clear(){
        if(blurred!=null)blurred.recycle();
        blurred=null;
        shader=null;
        source=null;
        versionTracker.reset();
    }
}
