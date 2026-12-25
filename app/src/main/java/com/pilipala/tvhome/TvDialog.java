// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;

/** Remote-first Marco TV panel. No platform AlertDialog layouts or buttons. */
final class TvDialog extends Dialog {
    interface ConfirmGuard {boolean allow();}
    interface BackHandler {boolean onBack();}
    interface KeyHandler {boolean onKey(KeyEvent event);}
    private ConfirmGuard confirmGuard;
    void confirmGuard(ConfirmGuard guard){confirmGuard=guard;}
    void setSavedFocus(View view){savedFocus=view;}
    private final Builder spec;
    private DialogListBody body;
    private LinearLayout panel;
    private boolean returning;
    private boolean shownOnce;
    private PanelWindow surface;
    private boolean showing;
    private View savedFocus;
    private DialogInterface.OnDismissListener dismissListener;
    private Runnable leaveAction;
    private Runnable returnAction;
    void onLeave(Runnable action){
        leaveAction=action;
    }
    void onReturn(Runnable action){
        returnAction=action;
    }
    void leave(){
        if(leaveAction!=null){
            Runnable action=leaveAction;
            leaveAction=null;
            action.run();
        }
    }
    void focusItem(int index){
        for(TextView item:itemViews)if(item.getTag() instanceof Integer&&(Integer)item.getTag()==index){
            savedFocus=item;
            break;
        }
    }
    void rememberFocus(){
        if(showing&&panel!=null){
            View v=panel.findFocus();
            if(v!=null)savedFocus=v;
        }
    }
    void restoreFocus(){
        if(savedFocus!=null&&savedFocus.requestFocus())return;
        if(spec.single&&spec.selected>=0&&spec.selected<choices.size()&&choices.get(spec.selected).requestFocus())return;
        for(View v:choices)if(v.requestFocus())return;
    }
    @Override public void show(){
        forwardDismiss=false;
        if(panel==null)super.create();
        if((returning||shownOnce)&&returnAction!=null)returnAction.run();
        shownOnce=true;
        surface=((MainActivity)spec.activity).panelWindow();
        showing=true;
        surface.present(this,panel,spec.preview!=null,spec.centered,spec.network);
        onStart();
    }
    @Override public boolean isShowing(){
        return showing&&surface!=null&&surface.displays(this);
    }
    @Override public void dismiss(){
        if(!showing)return;
        if(!forwardDismiss)rememberFocus();
        showing=false;
        onStop();
        if(dismissListener!=null)dismissListener.onDismiss(this);
    }
    @Override public void setOnDismissListener(DialogInterface.OnDismissListener listener){
        dismissListener=listener;
    }
    @Override public Window getWindow(){
        return surface==null?super.getWindow():surface.getWindow();
    }
    @Override public View getCurrentFocus(){
        return panel==null?null:panel.findFocus();
    }
    private static final android.animation.ArgbEvaluator COLORS=new android.animation.ArgbEvaluator();
    void returning(boolean value){
        returning=value;
    }
    private final ArrayList<View> choices = new ArrayList<>();
    private final ArrayList<TextView> itemViews = new ArrayList<>();
    private ArrayList<Integer> itemOrder;
    private Runnable backAction;
    private TextView hint;
    private TextView messageView;
    void updateMessage(String value){
        spec.message=value;
        if(messageView!=null)messageView.setText(value);
    }
    void updateItems(String[] nextItems){
        if(nextItems==null||spec.items==null)return;
        if(spec.orderKey!=null&&nextItems.length!=spec.items.length)return;
        spec.items=nextItems;
        if(body==null)return;
        if(spec.orderKey!=null){
            for(TextView item:itemViews){
                if(item.getTag() instanceof Integer){
                    int idx=(Integer)item.getTag();
                    if(idx>=0&&idx<nextItems.length){
                        item.setText(nextItems[idx]);
                        item.setContentDescription(nextItems[idx]);
                    }
                }
            }
            return;
        }
        int oldCount=itemViews.size();
        int common=Math.min(oldCount,nextItems.length);
        for(int i=0;i<common;i++){
            TextView item=itemViews.get(i);
            item.setText(nextItems[i]);
            item.setContentDescription(nextItems[i]);
        }
        if(nextItems.length>oldCount){
            int choicePrefix=spec.view!=null?1:0;
            for(int idx=oldCount;idx<nextItems.length;idx++){
                TextView item=buildItemRow(idx);
                itemViews.add(item);
                if(itemOrder!=null)itemOrder.add(idx);
                body.addView(item,Math.min(body.getChildCount(),itemsOffset+idx),rowParams());
                choices.add(Math.min(choices.size(),choicePrefix+idx),item);
            }
        }else if(nextItems.length<oldCount){
            View focused=getCurrentFocus();
            boolean focusRemoved=false;
            for(int idx=oldCount-1;idx>=nextItems.length;idx--){
                TextView removed=itemViews.remove(idx);
                if(removed==focused||removed==savedFocus)focusRemoved=true;
                if(removed==savedFocus)savedFocus=null;
                body.removeView(removed);
                choices.remove(removed);
                if(itemOrder!=null&&idx<itemOrder.size())itemOrder.remove(idx);
            }
            if(lastItem>=itemViews.size())lastItem=Math.max(0,itemViews.size()-1);
            if(focusRemoved||(focused==null&&isShowing())){
                View fallback=!itemViews.isEmpty()?itemViews.get(itemViews.size()-1)
                        :(!choices.isEmpty()?choices.get(0):null);
                if(fallback!=null){
                    if(focusRemoved)savedFocus=fallback;
                    if(isShowing())fallback.requestFocus();
                }
            }
        }
    }
    private TextView buildItemRow(final int index){
        TextView item=row(spec.items[index],spec.single&&index==spec.selected,true);
        if(spec.icons!=null&&index<spec.icons.length&&spec.icons[index]!=null){
            android.graphics.drawable.Drawable icon=spec.icons[index];
            icon.setBounds(0,0,dp(32),dp(32));
            item.setCompoundDrawables(icon,null,null,null);
            item.setCompoundDrawablePadding(dp(14));
            item.setMaxLines(2);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
        }
        if(spec.signals!=null&&index<spec.signals.length&&spec.signals[index]>=0){
            item.setSingleLine(true);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            SignalDrawable signal=new SignalDrawable(spec.signals[index],spec.secured!=null&&spec.secured[index],spec.connected!=null&&spec.connected[index]);
            signal.setBounds(0,0,dp(spec.network?68:28),dp(24));
            item.setCompoundDrawables(null,null,signal,null);
            item.setCompoundDrawablePadding(dp(spec.network?8:20));
            item.setContentDescription(spec.items[index]+"，信号"+new String[]{"弱","一般","良好","强"}[spec.signals[index]]);
        }
        if(spec.single)item.setAccessibilityDelegate(new View.AccessibilityDelegate(){
            @Override public void onInitializeAccessibilityNodeInfo(View host,android.view.accessibility.AccessibilityNodeInfo info){
                super.onInitializeAccessibilityNodeInfo(host,info);
                info.setCheckable(true);
                info.setChecked(index==spec.selected);
            }
        });
        if(spec.network&&index==0&&spec.wifiEnabled!=null){
            ToggleDrawable toggle=new ToggleDrawable(spec.wifiEnabled);
            toggle.setBounds(0,0,dp(52),dp(32));
            item.setCompoundDrawables(null,null,toggle,null);
            item.setCompoundDrawablePadding(dp(12));
            item.setContentDescription("Wi-Fi，"+(spec.wifiEnabled?"已开启":"已关闭"));
            item.setAccessibilityDelegate(new View.AccessibilityDelegate(){
                @Override public void onInitializeAccessibilityNodeInfo(View view,android.view.accessibility.AccessibilityNodeInfo info){
                    super.onInitializeAccessibilityNodeInfo(view,info);
                    info.setClassName("android.widget.Switch");
                    info.setCheckable(true);
                    info.setChecked(spec.wifiEnabled);
                }
            });
        }
        item.setOnClickListener(v->{
            if(!isShowing())return;
            if(spec.items==null||index<0||index>=spec.items.length)return;
            savedFocus=item;
            // Close before invoking a callback so nested panels retain their focus/lifecycle.
            forwardDismiss=true;
            dismiss();
            if(spec.itemClick!=null)spec.itemClick.onClick(this,index);
        });
        item.setTag(index);
        if(spec.orderKey!=null)item.setOnLongClickListener(v->{
            beginMove(index,true);
            return true;
        });
        if(spec.network){
            item.setTextSize(14);
            item.setSingleLine(true);
            item.setEllipsize(android.text.TextUtils.TruncateAt.END);
            item.setMinHeight(dp(37));
            item.setPadding(dp(10),dp(6),dp(10),dp(6));
        }
        return item;
    }
    private int moving=-1, lastItem, itemsOffset;
    private boolean swallowMoveRelease;
    private boolean forwardDismiss;
    boolean isForwardDismiss(){
        return forwardDismiss;
    }
    String pageKey(){
        return spec.pageId!=null?spec.pageId:spec.orderKey==null?spec.title:spec.orderKey;
    }
    boolean reorderable(){
        return spec.orderKey!=null;
    }
    String previewKey(){
        return spec.preview;
    }
    void setPreviewScene(String key){
        spec.preview=key;
        if(isShowing())((MainActivity)spec.activity).home.preview(key);
    }
    boolean isPersonalization(){
        String key=pageKey();
        return "personalization".equals(key)||key.startsWith("card_size:");
    }
    boolean isFullscreen(){
        return spec.fullscreen;
    }
    int networkHeight(){
        return Math.min(350,94+(spec.items==null?0:spec.items.length)*43);
    }
    void setBackAction(Runnable action){
        backAction=action;
    }
    @Override public void onBackPressed(){
        if(moving>=0){
            finishMove();
            return;
        }
        if(spec.backHandler!=null&&spec.backHandler.onBack())return;
        if(backAction!=null)backAction.run();
        else super.onBackPressed();
    }
    private TvDialog(Builder spec) {
        super(spec.activity);
        this.spec = spec;
    }
    private int dp(float value) {
        return Math.round(value * getContext().getResources().getDisplayMetrics().density);
    }
    static GradientDrawable background(int color, float radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radius);
        return d;
    }
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        panel = new LinearLayout(getContext());
        panel.setOrientation(LinearLayout.VERTICAL);
        // Let the window renderer update scrolling rows without a panel-sized software cache.
        panel.setLayerType(View.LAYER_TYPE_NONE, null);
        panel.setClickable(true);
        TvFocusGuards.allowFocusOverflow(panel);
        if (spec.fullscreen) {
            panel.setPadding(0, 0, 0, 0);
            panel.setBackground(new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                    new int[]{DesignTokens.BG_LAYER_0, DesignTokens.BG_LAYER_1_MID, DesignTokens.BG_LAYER_1_END}));
            if (spec.view != null) {
                panel.addView(spec.view, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
                choices.add(spec.view);
            }
            setContentView(panel);
            Window w = getWindow();
            w.setBackgroundDrawableResource(android.R.color.transparent);
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            w.getDecorView().setSystemUiVisibility(5894);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
            w.setLayout(-1, -1);
            if (!choices.isEmpty()) choices.get(0).requestFocus();
            return;
        }
        boolean preview=spec.preview!=null;
        panel.setPadding(dp(spec.network?14:preview?14:22), dp(spec.network?14:preview?12:20), dp(spec.network?14:preview?14:22), dp(spec.network?10:preview?12:DesignTokens.SPACE_2));
        GradientDrawable bg = background(DesignTokens.BG_LAYER_2_DIALOG, dp(DesignTokens.RADIUS_M));
        bg.setStroke(dp(1), DesignTokens.GLASS_DIALOG_STROKE);
        panel.setBackground(bg);
        TextView brand = text("M A R C O  T V", 10, DesignTokens.TEXT_MUTED_BRAND);
        brand.setLetterSpacing(.12f);
        if(!preview&&!spec.network)panel.addView(brand);
        TextView title = text(spec.title, preview||spec.network?18:22, Color.WHITE);
        title.setTypeface(Typeface.create("sans-serif-medium", 0));
        title.setMaxLines(2);
        title.setEllipsize(android.text.TextUtils.TruncateAt.END);
        title.setLineSpacing(dp(2), 1f);
        title.setPadding(dp(spec.network?6:0), dp(preview||spec.network?0:6), 0, dp(preview||spec.network?6:12));
        panel.addView(title);
        MotionScrollView scroll = new MotionScrollView(getContext());
        scroll.setFadeColor(DesignTokens.BG_LAYER_2_DIALOG);
        scroll.setFillViewport(false);
        scroll.setVerticalScrollBarEnabled(false);
        body = new DialogListBody(getContext());
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(dp(6), dp(8), dp(6), dp(8));
        TvFocusGuards.configureScrollViewport(scroll, body, dp(6), dp(8));
        scroll.addView(body);
        if (spec.message != null && !preview) {
            TextView message = text(spec.message, spec.network?12:14, DesignTokens.TEXT_SECONDARY);
            message.setLineSpacing(dp(spec.network?2:4), 1);
            messageView=message;
            message.setPadding(dp(4),0,dp(4),dp(spec.network?DesignTokens.SPACE_1:12));
            body.addView(message);
        }
        if (spec.view != null) {
            View input = spec.view;
            if (input instanceof EditText) {
                EditText edit = (EditText) input;
                edit.setTextColor(Color.WHITE);
                edit.setHintTextColor(DesignTokens.TEXT_SECONDARY_HINT);
                edit.setTextSize(18);
                edit.setPadding(dp(18), dp(13), dp(18), dp(13));
                edit.setBackground(background(DesignTokens.BG_LAYER_3_INPUT, dp(DesignTokens.RADIUS_S)));
            }
            body.addView(input, new LinearLayout.LayoutParams(-1, -2));
            choices.add(input);
        }
        itemsOffset=body.getChildCount();
        if(spec.items!=null){
            String[] ids=spec.ids;
            if(ids==null){
                ids=new String[spec.items.length];
                for(int i=0;i<ids.length;i++)ids[i]=String.valueOf(i);
            }
            itemOrder=MenuOrder.resolve(spec.orderKey==null?"":getContext().getSharedPreferences("menu_order",0)
                    .getString(spec.orderKey,""),ids);
        }
        if (spec.items != null) for (int position = 0; position < itemOrder.size(); position++) {
            final int index = itemOrder.get(position);
            TextView item = buildItemRow(index);
            itemViews.add(item);
            body.addView(item,rowParams());
            choices.add(item);
        }
        panel.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        int totalButtons = spec.buttons.size() + (spec.orderKey != null ? 1 : 0);
        int maxBtnLen = spec.orderKey != null ? 4 : 0, sumBtnLen = maxBtnLen;
        for (ButtonSpec action : spec.buttons) {
            int len = action.text == null ? 0 : action.text.length();
            if (len > maxBtnLen) maxBtnLen = len;
            sumBtnLen += len;
        }
        boolean stackButtons = spec.stackedButtons || (!preview && !spec.centered
                && ((totalButtons >= 3 && (maxBtnLen > 4 || sumBtnLen > 10)) || (totalButtons == 2 && maxBtnLen > 6)));
        LinearLayout buttons = new LinearLayout(getContext());
        buttons.setOrientation(stackButtons?LinearLayout.VERTICAL:LinearLayout.HORIZONTAL);
        buttons.setPadding(dp(2), dp(10), dp(2), dp(6));
        TvFocusGuards.allowFocusOverflow(buttons);
        for (ButtonSpec action : spec.buttons) {
            TextView button = styleButton(row(action.text, false), preview);
            LinearLayout.LayoutParams p = stackButtons
                    ?new LinearLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT)
                    :new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1);
            p.setMargins(dp(3), dp(stackButtons?2:0), dp(3), dp(stackButtons?2:0));
            buttons.addView(button, p);
            choices.add(button);
            button.setOnClickListener(v -> {
                if(!isShowing())return;
                if(action.which==DialogInterface.BUTTON_POSITIVE&&confirmGuard!=null&&!confirmGuard.allow())return;
                forwardDismiss=false;
                if(!action.stayOpen)dismiss();
                if (action.callback != null) action.callback.onClick(this, action.which);
            });
        }
        if(spec.orderKey!=null){
            TextView sort=styleButton(row("调整顺序",false), preview);
            LinearLayout.LayoutParams p = stackButtons
                    ?new LinearLayout.LayoutParams(-1,ViewGroup.LayoutParams.WRAP_CONTENT)
                    :new LinearLayout.LayoutParams(0,dp(42),1);
            p.setMargins(dp(3), dp(stackButtons?2:0), dp(3), dp(stackButtons?2:0));
            buttons.addView(sort,p);
            choices.add(sort);
            sort.setOnClickListener(v->beginMove(lastItem,false));
        }
        if (buttons.getChildCount()>0) panel.addView(buttons);
        hint = text(spec.orderKey==null?"返回上一级  ·  Home 回桌面":"长按确定调整顺序  ·  返回上一级  ·  Home 回桌面", 11, DesignTokens.TEXT_MUTED_HINT);
        hint.setSingleLine(true);
        hint.setEllipsize(android.text.TextUtils.TruncateAt.END);
        hint.setPadding(dp(3), dp(10), 0, 0);
        if(!preview&&!spec.network)panel.addView(hint);
        setContentView(panel);
        Window w = getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_FULLSCREEN);
        w.setDimAmount(preview?0:.48f);
        w.getDecorView().setSystemUiVisibility(5894);
        w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING | WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);
        int screenW = getContext().getResources().getDisplayMetrics().widthPixels;
        int screenH = getContext().getResources().getDisplayMetrics().heightPixels;
        w.setLayout(Math.min(dp(preview?620:510), screenW - dp(80)), Math.min(dp(preview?188:458), screenH - dp(48)));
        w.setGravity(preview?Gravity.BOTTOM|Gravity.CENTER_HORIZONTAL:Gravity.RIGHT|Gravity.CENTER_VERTICAL);
        WindowManager.LayoutParams attrs = w.getAttributes();
        attrs.x = preview?0:dp(32);
        attrs.y=preview?dp(12):0;
        w.setAttributes(attrs);
        if (!choices.isEmpty()) choices.get(spec.single && spec.selected >= 0 && spec.selected < choices.size() ? spec.selected : 0)
                .requestFocus();
        w.setWindowAnimations(getContext().getResources().getIdentifier("PanelMotion","style",getContext()
                .getPackageName()));
    }
    private int motionDuration(){
        return Math.max(120,Math.min(500,getContext().getSharedPreferences("home",0).getInt("motion_duration",260)));
    }
    @Override protected void onStart(){
        super.onStart();
        // PanelWindow owns both sides of the transition.
    }
    @Override protected void onStop(){
        super.onStop();
    }
    boolean isReturning(){
        return returning;
    }
    private void beginMove(int index,boolean fromHold){
        moving=index;
        swallowMoveRelease=fromHold;
        hint.setText("上下移动  ·  确定放下  ·  返回结束排序");
        for(TextView item:itemViews)if((Integer)item.getTag()==index){
            item.setText("▲▼  "+spec.items[index]);
            item.requestFocus();
            break;
        }
    }
    private void finishMove(){
        for(TextView item:itemViews){
            item.setText(spec.items[(Integer)item.getTag()]);
            item.setPressed(false);
        }
        moving=-1;
        swallowMoveRelease=false;
        hint.setText("长按确定调整顺序  ·  返回上一级  ·  Home 回桌面");
    }
    @Override public boolean dispatchKeyEvent(KeyEvent event){
        return surface!=null?surface.dispatchKeyEvent(event):super.dispatchKeyEvent(event);
    }
    boolean handlePageKey(KeyEvent event){
        if(spec.keyHandler!=null&&spec.keyHandler.onKey(event))return true;
        int key=event.getKeyCode();
        // Some TV remotes report a long hold as a repeated key event rather than
        // allowing the View's delayed long-click callback to run first.
        if(moving<0&&spec.orderKey!=null&&event.getAction()==KeyEvent.ACTION_DOWN
                &&(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER)
                &&event.getRepeatCount()>0){
            View focused=getCurrentFocus();
            if(focused!=null&&focused.getTag() instanceof Integer){
                focused.cancelLongPress();
                focused.setPressed(false);
                beginMove((Integer)focused.getTag(),true);
                return true;
            }
        }
        if(moving>=0){
            if(key==KeyEvent.KEYCODE_DPAD_UP||key==KeyEvent.KEYCODE_DPAD_DOWN){
                if(event.getAction()==KeyEvent.ACTION_DOWN){
                    int at=itemOrder.indexOf(moving),next=at+(key==KeyEvent.KEYCODE_DPAD_UP?-1:1);
                    if(next>=0&&next<itemOrder.size()){
                        itemOrder.remove(at);
                        itemOrder.add(next,moving);
                        TextView selected=null;
                        for(TextView item:itemViews)if((Integer)item.getTag()==moving)selected=item;
                        body.removeView(selected);
                        body.addView(selected,itemsOffset+next,rowParams());
                        selected.requestFocus();
                        getContext().getSharedPreferences("menu_order",0).edit().putString(spec.orderKey,MenuOrder.encode(itemOrder,spec.ids))
                                .apply();
                    }
                }
                return true;
            }
            if(key==KeyEvent.KEYCODE_DPAD_CENTER||key==KeyEvent.KEYCODE_ENTER){
                if(event.getAction()==KeyEvent.ACTION_UP){
                    if(swallowMoveRelease)swallowMoveRelease=false;
                    else finishMove();
                }
                return true;
            }
            if(key==KeyEvent.KEYCODE_BACK){
                if(event.getAction()==KeyEvent.ACTION_UP)finishMove();
                return true;
            }
        }
        return false;
    }
    private TextView text(String value, int size, int color) {
        TextView t = new TextView(getContext());
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(color);
        t.setIncludeFontPadding(false);
        t.setFontFeatureSettings("kern");
        return t;
    }
    private TextView styleButton(TextView button, boolean preview) {
        button.setGravity(Gravity.CENTER);
        button.setTextSize(preview ? 14 : 15);
        button.setSingleLine(true);
        button.setEllipsize(android.text.TextUtils.TruncateAt.END);
        button.setMinHeight(dp(preview ? 36 : 42));
        button.setMinimumHeight(dp(preview ? 36 : 42));
        button.setPadding(dp(10), dp(preview ? 6 : 8), dp(10), dp(preview ? 6 : 8));
        return button;
    }
    private LinearLayout.LayoutParams rowParams() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.setMargins(0, dp(2), 0, dp(2));
        return p;
    }
    private TextView row(String value, boolean checked) {
        return row(value, checked, false);
    }
    private TextView row(String value, boolean checked, final boolean useSlidingRail) {
        final int restBg = checked ? DesignTokens.DIALOG_CHECKED_BG : DesignTokens.BG_LAYER_3_ROW;
        final int restText = checked ? DesignTokens.DIALOG_CHECKED_TEXT : DesignTokens.TEXT_PRIMARY_SOFT;
        final int focusedText = checked ? DesignTokens.DIALOG_CHECKED_FOCUSED_TEXT : DesignTokens.FOCUS_INK;
        final int activeBg = useSlidingRail ? DesignTokens.TRANSPARENT_WHITE : DesignTokens.FOCUS_WHITE;
        final int activeStroke = useSlidingRail ? DesignTokens.TRANSPARENT_WHITE : DesignTokens.FOCUS_STROKE;
        final float maxScale = useSlidingRail ? 0.016f : 0.03f;
        TextView t = text(value, 16, restText);
        t.setTypeface(Typeface.create("sans-serif-medium", 0));
        t.setMinHeight(dp(44));
        t.setLineSpacing(dp(2), 1f);
        t.setGravity(Gravity.CENTER_VERTICAL);
        t.setPadding(dp(15), dp(9), dp(15), dp(9));
        t.setFocusable(true);
        t.setFocusableInTouchMode(true);
        t.setClickable(true);
        t.setOnTouchListener((v, event) -> {
            if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                v.requestFocus();
                return true;
            }
            if (event.getActionMasked() == MotionEvent.ACTION_UP) {
                v.performClick();
                return true;
            }
            return true;
        });
        final GradientDrawable fill=background(restBg,dp(DesignTokens.RADIUS_S));
        if(checked)fill.setStroke(dp(1),DesignTokens.DIALOG_CHECKED_STROKE);
        t.setBackground(fill);
        UiMotion focusMotion=new UiMotion(t,0,34,progress->{
            fill.setColor((Integer)COLORS.evaluate(progress,restBg,activeBg));
            fill.setStroke(dp(1),(Integer)COLORS.evaluate(progress,checked?DesignTokens.DIALOG_CHECKED_STROKE:DesignTokens.TRANSPARENT_WHITE,activeStroke));
            t.setTextColor((Integer)COLORS.evaluate(progress,restText,focusedText));
            float s=1f+maxScale*progress;
            t.setScaleX(s);
            t.setScaleY(s);
        });
        t.setOnFocusChangeListener((v, focus) -> {
            if(focus&&v.getTag() instanceof Integer)lastItem=(Integer)v.getTag();
            if(useSlidingRail&&body!=null){
                if(focus)body.focusRow(v);
                else body.blurRow(v);
            }
            focusMotion.to(focus?1:0);
        });
        return t;
    }

    /** LinearLayout that renders a shared, smoothly gliding focus pill behind dialog list items. */
    private final class DialogListBody extends LinearLayout {
        private final Paint pillFill = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint pillStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pillRect = new RectF();
        private final UiMotion leftMotion;
        private final UiMotion topMotion;
        private final UiMotion rightMotion;
        private final UiMotion bottomMotion;
        private final UiMotion alphaMotion;
        private View tracked;
        private boolean positioned;

        DialogListBody(Context context) {
            super(context);
            pillFill.setStyle(Paint.Style.FILL);
            pillStroke.setStyle(Paint.Style.STROKE);
            pillStroke.setStrokeWidth(Math.max(1f, dp(1)));
            UiMotion.Update redraw = v -> invalidate();
            leftMotion = new UiMotion(this, 0f, 38f, redraw);
            topMotion = new UiMotion(this, 0f, 38f, redraw);
            rightMotion = new UiMotion(this, 0f, 38f, redraw);
            bottomMotion = new UiMotion(this, 0f, 38f, redraw);
            alphaMotion = new UiMotion(this, 0f, 34f, redraw);
        }

        void focusRow(View rowView) {
            tracked = rowView;
            syncTarget(false);
        }

        void blurRow(View rowView) {
            post(() -> {
                if (tracked == rowView && (tracked == null || !tracked.hasFocus())) {
                    View next = findFocus();
                    if (next == null || !(next.getTag() instanceof Integer)) {
                        alphaMotion.to(0f);
                    }
                }
            });
        }

        private void syncTarget(boolean fromLayout) {
            if (tracked == null || !tracked.hasFocus()) return;
            int w = tracked.getWidth(), h = tracked.getHeight();
            if (w <= 0 || h <= 0) return;
            float expandX = w * 0.008f;
            float expandY = h * 0.016f;
            float l = tracked.getLeft() - expandX;
            float t = tracked.getTop() - expandY;
            float r = tracked.getRight() + expandX;
            float b = tracked.getBottom() + expandY;
            if (!positioned || alphaMotion.spring.value < 0.06f) {
                leftMotion.snap(l);
                topMotion.snap(t);
                rightMotion.snap(r);
                bottomMotion.snap(b);
                positioned = true;
                if (fromLayout) alphaMotion.snap(1f);
                else alphaMotion.to(1f);
            } else {
                leftMotion.to(l);
                topMotion.to(t);
                rightMotion.to(r);
                bottomMotion.to(b);
                alphaMotion.to(1f);
            }
        }

        @Override protected void onLayout(boolean changed, int l, int t, int r, int b) {
            super.onLayout(changed, l, t, r, b);
            if (tracked != null && tracked.hasFocus()) {
                syncTarget(!positioned);
            }
        }

        @Override protected void dispatchDraw(Canvas canvas) {
            float a = Math.max(0f, Math.min(1f, alphaMotion.spring.value));
            if (positioned && a > 0.01f) {
                pillRect.set(leftMotion.spring.value, topMotion.spring.value,
                        rightMotion.spring.value, bottomMotion.spring.value);
                float rad = dp(DesignTokens.RADIUS_S);
                int fillAlpha = Math.round(Color.alpha(DesignTokens.FOCUS_WHITE) * a);
                pillFill.setColor((DesignTokens.FOCUS_WHITE & DesignTokens.RGB_MASK) | (fillAlpha << 24));
                canvas.drawRoundRect(pillRect, rad, rad, pillFill);
                int strokeAlpha = Math.round(Color.alpha(DesignTokens.FOCUS_STROKE) * a);
                pillStroke.setColor((DesignTokens.FOCUS_STROKE & DesignTokens.RGB_MASK) | (strokeAlpha << 24));
                canvas.drawRoundRect(pillRect, rad, rad, pillStroke);
            }
            super.dispatchDraw(canvas);
        }
    }
    private static final class ButtonSpec {
        String text;
        int which;
        boolean stayOpen;
        DialogInterface.OnClickListener callback;
        ButtonSpec(String t, int w, DialogInterface.OnClickListener c) {
            text=t;
            which=w;
            callback=c;
        }
    }
    static final class Builder {
        boolean stackedButtons;
        Builder stackedButtons(){stackedButtons=true;return this;}
        final Activity activity;
        String title="", message;
        String[] items;
        int selected=-1;
        boolean single,centered,network,fullscreen;
        Boolean wifiEnabled;
        View view;
        BackHandler backHandler;
        KeyHandler keyHandler;
        DialogInterface.OnClickListener itemClick;
        boolean[] secured,connected;
        String pageId,orderKey,preview;
        String[] ids;
        int[] signals;
        android.graphics.drawable.Drawable[] icons;
        final ArrayList<ButtonSpec> buttons = new ArrayList<>();
        Builder(Activity activity) {
            this.activity=activity;
        }
        Builder setTitle(String s) {
            title=s;
            return this;
        }
        Builder setPageId(String s) {
            pageId=s;
            return this;
        }
        Builder setMessage(String s) {
            message=s;
            return this;
        }
        Builder setView(View v) {
            view=v;
            return this;
        }
        Builder centered(){
            centered=true;
            return this;
        }
        Builder fullscreen(){
            fullscreen=true;
            return this;
        }
        Builder setBackHandler(BackHandler h){
            backHandler=h;
            return this;
        }
        Builder setKeyHandler(KeyHandler h){
            keyHandler=h;
            return this;
        }
        Builder network(){
            network=true;
            return this;
        }
        Builder setWifiEnabled(boolean enabled){
            wifiEnabled=enabled;
            return this;
        }
        Builder setPreview(String key){
            preview=key;
            return this;
        }
        Builder setOrder(String key,String... stableIds){
            orderKey=key;
            ids=stableIds;
            return this;
        }
        Builder setItems(String[] a, DialogInterface.OnClickListener c) {
            items=a;
            itemClick=c;
            return this;
        }
        Builder setIcons(android.graphics.drawable.Drawable[] values){
            icons=values;
            return this;
        }
        Builder setNetworkStates(boolean[] locks,boolean[] current){
            secured=locks;
            connected=current;
            return this;
        }
        Builder setSignals(int[] levels) {
            signals=levels;
            return this;
        }
        Builder setSingleChoiceItems(String[] a, int i, DialogInterface.OnClickListener c) {
            single=true;
            selected=i;
            return setItems(a,c);
        }
        Builder setPositiveButton(String s, DialogInterface.OnClickListener c) {
            buttons.add(new ButtonSpec(s, DialogInterface.BUTTON_POSITIVE,c));
            return this;
        }
        Builder setNegativeButton(String s, DialogInterface.OnClickListener c) {
            buttons.add(new ButtonSpec(s, DialogInterface.BUTTON_NEGATIVE,c));
            return this;
        }
        Builder setNeutralButton(String s, DialogInterface.OnClickListener c) {
            buttons.add(new ButtonSpec(s, DialogInterface.BUTTON_NEUTRAL,c));
            return this;
        }
        Builder setInlineButton(String s,DialogInterface.OnClickListener c){
            ButtonSpec b=new ButtonSpec(s,DialogInterface.BUTTON_NEUTRAL,c);
            b.stayOpen=true;
            buttons.add(b);
            return this;
        }
        TvDialog create() {
            return new TvDialog(this);
        }
    }
}
