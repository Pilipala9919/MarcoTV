// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ArgbEvaluator;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.view.KeyEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.RadioButton;

/** Discrete choices use a menu; only continuous values use a slider. */
final class ChoiceMenu extends LinearLayout {
    private static final ArgbEvaluator COLORS = new ArgbEvaluator();
    interface Listener {
        void changed(int value);
    }
    private final String title;
    private final String[] names;
    private final Listener listener;
    private final Runnable focused;
    private final Button heading;
    private final GradientDrawable headingBg;
    private final LinearLayout menu;
    private final RadioButton[] options;
    private final GradientDrawable[] optionBgs;
    private Runnable onBeforeOpen;
    private Listener onOptionConfirmed;
    private int value;
    void setOnBeforeOpen(Runnable action){
        onBeforeOpen=action;
    }
    void setOnOptionConfirmed(Listener action){
        onOptionConfirmed=action;
    }
    ChoiceMenu(Context context,String title,String[] names,int value,Listener listener,Runnable focused){
        super(context);
        this.title=title;
        this.names=names.clone();
        this.listener=listener;
        this.focused=focused;
        this.value=Math.max(0,Math.min(names.length-1,value));
        setOrientation(VERTICAL);
        TvFocusGuards.allowFocusOverflow(this);
        heading=new Button(context);
        heading.setAllCaps(false);
        heading.setTextSize(13);
        heading.setTextColor(Color.WHITE);
        heading.setIncludeFontPadding(false);
        heading.setLineSpacing(dp(4),1f);
        heading.setGravity(android.view.Gravity.LEFT|android.view.Gravity.CENTER_VERTICAL);
        heading.setPadding(dp(12),dp(9),dp(12),dp(9));
        heading.setMinHeight(dp(58));
        heading.setMinimumHeight(dp(58));
        headingBg=TvDialog.background(0xFF242D38,dp(12));
        headingBg.setStroke(dp(1),0x18FFFFFF);
        heading.setBackground(headingBg);
        final UiMotion headingMotion=new UiMotion(heading,0f,32f,p->{
            headingBg.setColor((Integer)COLORS.evaluate(p,0xFF242D38,0xFF354B5D));
            headingBg.setStroke(dp(1),(Integer)COLORS.evaluate(p,0x18FFFFFF,0x58FFFFFF));
            float s=1f+0.016f*p;
            heading.setScaleX(s);
            heading.setScaleY(s);
        });
        heading.setOnClickListener(v->{
            if(isExpanded())closeMenu();
            else openMenu();
        });
        heading.setOnFocusChangeListener((v,hasFocus)->{
            headingMotion.to(hasFocus?1f:0f);
            refresh();
            if(hasFocus)focused.run();
        });
        addView(heading,new LinearLayout.LayoutParams(-1,android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        menu=new LinearLayout(context);
        menu.setOrientation(VERTICAL);
        menu.setVisibility(GONE);
        menu.setPadding(dp(6),dp(6),dp(6),dp(6));
        TvFocusGuards.allowFocusOverflow(menu);
        menu.setBackground(TvDialog.background(0xFF192532,dp(12)));
        addView(menu,new LinearLayout.LayoutParams(-1,-2));
        options=new RadioButton[names.length];
        optionBgs=new GradientDrawable[names.length];
        for(int i=0;i<names.length;i++){
            final int selected=i;
            final RadioButton row=new RadioButton(context);
            options[i]=row;
            row.setText(names[i]);
            row.setTextSize(13);
            row.setTextColor(Color.WHITE);
            row.setIncludeFontPadding(false);
            row.setMinHeight(dp(42));
            row.setPadding(dp(8),dp(6),dp(8),dp(6));
            row.setButtonTintList(ColorStateList.valueOf(0xFFA9DCE2));
            row.setFocusable(true);
            row.setFocusableInTouchMode(true);
            final GradientDrawable rowBg=TvDialog.background(0xFF192532,dp(8));
            optionBgs[i]=rowBg;
            row.setBackground(rowBg);
            final UiMotion rowMotion=new UiMotion(row,0f,34f,p->{
                rowBg.setColor((Integer)COLORS.evaluate(p,0xFF192532,0xFF354B5D));
                float s=1f+0.015f*p;
                row.setScaleX(s);
                row.setScaleY(s);
            });
            row.setOnFocusChangeListener((v,hasFocus)->{
                rowMotion.to(hasFocus?1f:0f);
                refresh();
                if(hasFocus)focused.run();
            });
            row.setOnClickListener(v->{
                setValue(selected);
                closeMenu();
                if(onOptionConfirmed!=null)onOptionConfirmed.changed(selected);
            });
            menu.addView(row,new LinearLayout.LayoutParams(-1,android.view.ViewGroup.LayoutParams.WRAP_CONTENT));
        }
        refresh();
    }
    private int dp(float n){
        return Math.round(n*getResources().getDisplayMetrics().density);
    }
    int getValue(){
        return value;
    }
    void setValue(int next){
        next=Math.max(0,Math.min(names.length-1,next));
        boolean changed=next!=value;
        value=next;
        refresh();
        if(changed)listener.changed(value);
    }
    boolean isExpanded(){
        return menu.getVisibility()==VISIBLE;
    }
    void openMenu(){
        if(onBeforeOpen!=null)onBeforeOpen.run();
        menu.setVisibility(VISIBLE);
        refresh();
        options[value].requestFocus();
        post(()->requestRectangleOnScreen(new Rect(0,0,getWidth(),getHeight()),true));
    }
    void closeMenu(){
        closeMenu(true);
    }
    void closeMenu(boolean refocusHeading){
        menu.setVisibility(GONE);
        refresh();
        if(refocusHeading)heading.requestFocus();
    }
    void focusHeading(){
        heading.requestFocus();
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        if(isExpanded()&&event.getKeyCode()==KeyEvent.KEYCODE_BACK){
            if(event.getAction()==KeyEvent.ACTION_UP)closeMenu();
            return true;
        }
        return super.dispatchKeyEvent(event);
    }
    private void refresh(){
        if(heading==null)return;
        String sub=names[value]+(menu!=null&&isExpanded()?"  ▲":"  ▼");
        android.text.SpannableString label=new android.text.SpannableString(title+"\n"+sub);
        label.setSpan(new android.text.style.ForegroundColorSpan(0xFFA9DCE2),title.length()+1,label.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        heading.setText(label);
        heading.setContentDescription(title+"，"+names[value]+"，按确定选择");
        if(options!=null)for(int i=0;i<options.length;i++)if(options[i]!=null){
            options[i].setChecked(i==value);
        }
    }
}
