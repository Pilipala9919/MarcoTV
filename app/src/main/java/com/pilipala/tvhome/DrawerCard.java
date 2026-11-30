// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.graphics.*;
import android.content.res.Resources;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;

/** One focus target; the banner, rim and shadow lift together while the caption stays on its baseline. */
final class DrawerCard extends FrameLayout {
    final TextView face,caption;
    private final MainActivity host;
    private final float unit;
    // Some Android 6 TV renderers ignore outline clipping. Draw the bitmap itself with rounded geometry.
    private static final class RoundedBanner extends BitmapDrawable {
        private final BitmapShader shader;
        private final Matrix matrix=new Matrix();
        private final RectF area=new RectF();
        RoundedBanner(Resources resources,Bitmap bitmap){
            super(resources,bitmap);
            shader=new BitmapShader(bitmap,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
            getPaint().setAntiAlias(true);getPaint().setFilterBitmap(true);
            getPaint().setShader(shader);
        }
        @Override protected void onBoundsChange(Rect bounds){
            super.onBoundsChange(bounds);
            area.set(bounds);
            matrix.setScale(area.width()/getBitmap().getWidth(),area.height()/getBitmap().getHeight());
            matrix.postTranslate(area.left,area.top);
            shader.setLocalMatrix(matrix);
        }
        @Override public void draw(Canvas canvas){
            float corner=radius(getBounds().height());
            canvas.drawRoundRect(area,corner,corner,getPaint());
        }
    }
    private final boolean hasArt;
    private final UiMotion focus,press;
    private final GradientDrawable rim=new GradientDrawable();
    private float emphasis,compression;
    private boolean pressedTarget;

    DrawerCard(MainActivity host,AllAppsDrawer.Entry entry,float unit){
        super(host);
        this.host=host;this.unit=unit;hasArt=entry.artwork!=null;
        setTag(entry.id);setFocusable(true);setClickable(true);
        setClipChildren(false);setClipToPadding(false);
        String state=(host.cards.contains("pinned",entry.id)?" · 已置顶":"")
                +(host.cards.contains("hidden",entry.id)?" · 已隐藏":"");
        setContentDescription(entry.label+state+"，确定打开，长按管理");
        face=new TextView(host);
        face.setGravity(Gravity.CENTER);face.setTextColor(Color.WHITE);
        face.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        if(hasArt){
            face.setBackground(new RoundedBanner(getResources(),entry.artwork));
        }else{
            face.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{0xFF496678,0xFF293746}));
            face.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(58));
            if(!entry.label.isEmpty())face.setText(entry.label.substring(0,entry.label.offsetByCodePoints(0,1)));
        }
        face.setOutlineProvider(new ViewOutlineProvider(){
            @Override public void getOutline(View v,Outline outline){
                outline.setRoundRect(0,0,v.getWidth(),v.getHeight(),radius(v.getHeight()));
            }
        });
        face.setClipToOutline(true);
        rim.setColor(Color.TRANSPARENT);
        rim.setStroke(Math.max(1,px(2)),0xDDEBF6FF);
        face.setForeground(rim);
        addView(face,new LayoutParams(-1,-1));

        caption=new TextView(host);
        caption.setGravity(Gravity.CENTER);caption.setText(entry.label+state);
        caption.setTextColor(Color.WHITE);caption.setSingleLine(true);
        caption.setEllipsize(TextUtils.TruncateAt.END);caption.setIncludeFontPadding(false);
        caption.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(24));
        caption.setShadowLayer(px(3),0,px(1),0x90000000);
        caption.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        addView(caption,new LayoutParams(-1,-2));
        focus=new UiMotion(this,0,Tile.FOCUS_HZ,value->{emphasis=value;applyMotion();});
        press=new UiMotion(this,0,Tile.PRESS_HZ,value->{compression=value;applyMotion();});
        applyMotion();
    }

    private int px(float n){return Math.round(n*unit);}
    static float radius(int height){return height*.24f;}

    @Override protected void onMeasure(int widthSpec,int heightSpec){
        int width=MeasureSpec.getSize(widthSpec);
        int artWidth=Math.max(1,width-2*px(23));
        int artHeight=Math.max(1,Math.round(artWidth*9f/16));
        int titleHeight=px(41);
        face.measure(MeasureSpec.makeMeasureSpec(artWidth,MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(artHeight,MeasureSpec.EXACTLY));
        caption.measure(MeasureSpec.makeMeasureSpec(width-px(8),MeasureSpec.EXACTLY),MeasureSpec.makeMeasureSpec(titleHeight,MeasureSpec.EXACTLY));
        // Reserve the desktop's lift plus room for 30% focus zoom at the outer edges of the scroll viewport.
        setMeasuredDimension(width,px(42)+artHeight+titleHeight+px(9));
    }

    @Override protected void onLayout(boolean changed,int left,int top,int right,int bottom){
        int w=getWidth(),fw=face.getMeasuredWidth(),fh=face.getMeasuredHeight(),y=px(42);
        face.layout((w-fw)/2,y,(w+fw)/2,y+fh);
        rim.setCornerRadius(radius(fh));
        if(!hasArt)((GradientDrawable)face.getBackground()).setCornerRadius(radius(fh));
        face.invalidateOutline();
        int cw=caption.getMeasuredWidth();
        caption.layout((w-cw)/2,y+fh+px(6),(w+cw)/2,y+fh+px(6)+caption.getMeasuredHeight());
    }

    @Override protected void onFocusChanged(boolean gained,int direction,Rect previous){
        super.onFocusChanged(gained,direction,previous);
        if(focus!=null)focus.to(gained?1:0);
    }

    @Override protected void drawableStateChanged(){
        super.drawableStateChanged();
        if(press!=null&&pressedTarget!=isPressed()){
            pressedTarget=isPressed();
            press.to(pressedTarget?1:0);
        }
    }

    void applyMotion(){
        float e=Math.max(0,Math.min(1,emphasis));
        float p=Math.max(0,Math.min(1,compression));
        float zoom=Tile.zoom(host.home.cardFocusScale(),e,p);
        face.setScaleX(zoom);face.setScaleY(zoom);
        face.setTranslationY(-Tile.lift(e)*unit);
        face.setElevation(px(4)+unit*12*e);
        setTranslationZ(unit*e);
        rim.setAlpha(Math.round(38+172*e));
        caption.setAlpha(hasArt?e:1);
    }
}
