// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.widget.LinearLayout;

/** Shared floating surface for the control center and its Wi-Fi pages. */
final class ControlGlassPanel extends LinearLayout {
    private final MainActivity host;
    private final Path glassShape=new Path();
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float radius;
    private Shader tint;

    ControlGlassPanel(MainActivity host) {
        super(host);
        this.host=host;
        radius=22*getResources().getDisplayMetrics().density;
        setWillNotDraw(false);
        setClipChildren(false);
    }

    @Override protected void onSizeChanged(int width,int height,int oldWidth,int oldHeight) {
        super.onSizeChanged(width,height,oldWidth,oldHeight);
        tint=new LinearGradient(0,0,width,height,new int[]{0xbe54697a,0xc62a3c4a,0xbd34495d},null,Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int left=getLeft(),top=getTop(),width=getWidth(),height=getHeight();
        glassShape.reset();
        glassShape.addRoundRect(left,top,left+width,top+height,radius,radius,Path.Direction.CW);
        canvas.save();
        canvas.translate(-left,-top);
        host.home.overviewRenderer.drawGlassMask(canvas,glassShape,host.home.getWidth(),host.home.getHeight());
        canvas.restore();
        paint.setShader(tint);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(Color.WHITE);
        canvas.drawRoundRect(0,0,width,height,radius,radius,paint);
        paint.setShader(null);
        paint.setColor(0x79e4f1ff);
        paint.setStrokeWidth(getResources().getDisplayMetrics().density);
        paint.setStyle(Paint.Style.STROKE);
        canvas.drawRoundRect(1,1,width-1,height-1,radius,radius,paint);
    }

    @Override protected void dispatchDraw(Canvas canvas) {
        super.dispatchDraw(canvas);
        int dim=host.controlCenter.dimColor();
        if(Color.alpha(dim)==0)return;
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(dim);
        canvas.drawRoundRect(0,0,getWidth(),getHeight(),radius,radius,paint);
    }
}
