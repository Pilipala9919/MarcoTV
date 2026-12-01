// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.Context;
import android.content.Intent;
import android.graphics.*;
import android.graphics.drawable.*;
import android.media.AudioManager;
import android.net.*;
import android.net.wifi.*;
import android.os.SystemClock;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.*;
import android.widget.*;
import java.io.*;
import java.util.HashMap;

/** The clock-side status and its anchored controls share the same connection snapshot. */
final class ControlCenter {
    private final MainActivity host;
    private final HashMap<String,Bitmap> art=new HashMap<>();
    private final Paint iconPaint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF iconBounds=new RectF();
    private String networkIcon="pending",networkText="读取网络状态";
    private long refreshAt,savedUntil;
    private int brightness,percent=-1;
    private boolean updateReady;
    private String lastIcon="";
    private Sheet visible;
    private final Runnable tick=new Runnable(){
        public void run(){
            refreshAt=0;readNetwork();
            updateReady=host.updates!=null&&host.updates.updates.ready();
            int progress=host.phone==null?-1:host.phone.receivePercent();
            String name=status();
            if(!lastIcon.equals(name)||percent!=progress){host.home.invalidate();lastIcon=name;percent=progress;}
            if(visible!=null&&host.isPage("control_center"))visible.updateLabels();
            host.handler.postDelayed(this,progress>=0?250:2500);
        }
    };
    void resume(){host.handler.removeCallbacks(tick);tick.run();}
    void pause(){host.handler.removeCallbacks(tick);}

    ControlCenter(MainActivity host){
        this.host=host;
        brightness=host.preferences.getInt("control_center_brightness",-1);
    }
    int dimColor(){
        int level=brightness<0?100:brightness;
        int alpha=Math.round((100-level)*2.05f);
        return Color.argb(alpha,0,0,0);
    }
    private void updateBrightness(int level){
        brightness=level;
        host.preferences.edit().putInt("control_center_brightness",level).apply();
        host.stage.invalidate();
        if(visible!=null&&visible.getParent() instanceof View)((View)visible.getParent()).invalidate();
    }
    private Bitmap icon(String name){
        Bitmap cached=art.get(name);
        if(cached!=null)return cached;
        try(InputStream in=host.getAssets().open("duo/"+name+".png")){
            cached=BitmapFactory.decodeStream(in);
            art.put(name,cached);
            return cached;
        }catch(IOException e){return null;}
    }
    private void readNetwork(){
        long now=SystemClock.elapsedRealtime();
        if(now<refreshAt)return;
        refreshAt=now+2500;
        try{
            ConnectivityManager cm=(ConnectivityManager)host.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network network=cm.getActiveNetwork();
            NetworkCapabilities caps=cm.getNetworkCapabilities(network);
            if(caps==null){networkIcon="off";networkText="未连接";return;}
            boolean wired=caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET);
            boolean wireless=caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
            networkIcon=wired?"wired":wireless?"wifi":"pending";
            networkText=wired?"有线优先":wireless?"Wi-Fi 已连接":"其他网络";
            if(wireless&&!wired){
                WifiManager manager=(WifiManager)host.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
                WifiInfo info=manager==null?null:manager.getConnectionInfo();
                String ssid=info==null?null:info.getSSID();
                if(ssid!=null&&!ssid.isEmpty()&&!"<unknown ssid>".equalsIgnoreCase(ssid))networkText=ssid.replaceAll("^\"|\"$","");
                if(!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)){
                    networkText+=" · 外网未验证";networkIcon="limited";
                }
            }
        }catch(RuntimeException ignored){networkIcon="pending";networkText="状态未知";}
    }
    private String status(){
        readNetwork();
        if("off".equals(networkIcon))return networkIcon;
        if(host.phone!=null&&host.phone.receivePercent()>=0)return "limited".equals(networkIcon)?"lan-recv":"recv";
        if(host.phone!=null&&host.phone.receiveFailed())return "fail";
        if("limited".equals(networkIcon))return networkIcon;
        boolean wired="wired".equals(networkIcon);
        if(host.phone!=null&&host.phone.awaitingConfirmation())return wired?"wired-pair":"pair";
        if(!wired && SystemClock.elapsedRealtime()<savedUntil)return "saved";
        if(!wired && host.cast!=null&&host.cast.isPlaying())return "cast";
        if(!wired && updateReady)return "update";
        if(host.phone!=null&&host.phone.paired())return wired?"wired-auth":"auth";
        return networkIcon;
    }
    void receivedFile(){
        savedUntil=SystemClock.elapsedRealtime()+5000;
        host.home.invalidate();
        host.home.postInvalidateDelayed(5050);
    }
    void drawStatus(Canvas canvas,float x,float y){
        Bitmap b=icon(status());
        if(b!=null){
            iconBounds.set(x-28,y-28,x+28,y+28);
            canvas.drawBitmap(b,null,iconBounds,iconPaint);
            int progress=host.phone==null?-1:host.phone.receivePercent();
            if(progress>=0){
                float radius=31.7f*.7f,cy=y-.9f*.7f;
                iconPaint.setStyle(Paint.Style.STROKE);iconPaint.setStrokeWidth(3.5f);
                iconPaint.setStrokeCap(Paint.Cap.ROUND);
                iconPaint.setColor("limited".equals(networkIcon)?0xffffc078:0xff8de0ba);
                canvas.drawArc(x-radius,cy-radius,x+radius,cy+radius,150,240,false,iconPaint);
                iconPaint.setColor(0xffabcfff);
                canvas.drawArc(x-radius,cy-radius,x+radius,cy+radius,150,240*progress/100f,false,iconPaint);
                iconPaint.setColor(-1);iconPaint.setStyle(Paint.Style.FILL);
            }
        }
    }
    void show(){
        refreshAt=0;readNetwork();
        Sheet sheet=new Sheet(host);
        TvDialog dialog=new TvDialog.Builder(host).network().setPageId("control_center")
                .setTitle("控制中心").setView(sheet).create();
        dialog.useControlGlass();
        visible=sheet;dialog.onLeave(()->{if(visible==sheet)visible=null;});
        dialog.onReturn(sheet::refresh);
        host.showDialog(dialog);
    }

    final class Sheet extends LinearLayout {
        static final int HEIGHT=253;
        final AudioManager audio;
        final TextView wifi,authorization;
        final PaletteSlider volume,light;

        int dp(float x){return Math.round(x*getResources().getDisplayMetrics().density);}
        Sheet(Context context){
            super(context);setOrientation(VERTICAL);setClipChildren(false);
            setPadding(dp(15),dp(12),dp(15),dp(10));setClipToPadding(false);
            audio=(AudioManager)context.getSystemService(Context.AUDIO_SERVICE);
            TextView title=label("控制中心",20);addView(title,-1,dp(32));
            wifi=button("Wi-Fi","wifi",()->host.network.show());addView(wifi,row(39));
            volume=new PaletteSlider(true);addView(volume,row(37));
            light=new PaletteSlider(false);addView(light,row(37));
            LinearLayout actions=new LinearLayout(context);
            actions.setClipChildren(false);
            actions.setClipToPadding(false);
            addView(actions,row(41));
            authorization=button("互联授权","qr",()->host.phone.showControlAuthorization());
            actions.addView(authorization,new LinearLayout.LayoutParams(0,-1,1));
            TextView settings=button("电视设置","settings",()->{
                try{host.startActivity(new Intent(Settings.ACTION_SETTINGS));}
                catch(RuntimeException e){host.toast("此设备未提供系统设置入口");}
            });
            LinearLayout.LayoutParams right=new LinearLayout.LayoutParams(0,-1,1);
            right.leftMargin=dp(10);actions.addView(settings,right);
            refresh();
        }
        void refresh(){
            refreshAt=0;readNetwork();
            updateLabels();volume.sync();light.sync();
        }
        void updateLabels(){
            wifi.setText("Wi-Fi   ·   "+networkText);
            authorization.setText(host.phone.paired()?"授权管理":"互联授权");
        }
        LinearLayout.LayoutParams row(int h){
            LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,dp(h));p.bottomMargin=dp(6);return p;
        }
        TextView label(String name,int size){
            TextView t=new TextView(host);t.setText(name);t.setTextSize(size);
            t.setTextColor(-1);t.setGravity(Gravity.CENTER_VERTICAL);t.setSingleLine();
            t.setEllipsize(TextUtils.TruncateAt.END);return t;
        }
        GradientDrawable fill(int color,int radius){return TvDialog.background(color,dp(radius));}
        void setIcon(TextView v,String name){
            if("wifi".equals(name)){
                SignalDrawable signal=new SignalDrawable(3);
                signal.setBounds(0,0,dp(20),dp(20));
                signal.setState(v.getDrawableState());
                v.setCompoundDrawables(signal,null,null,null);
                return;
            }
            Bitmap b=icon(name);if(b==null)return;
            BitmapDrawable d=new BitmapDrawable(getResources(),b);d.setBounds(0,0,dp(20),dp(20));
            if(v.isFocused())d.setTint(0xff203343);
            v.setCompoundDrawables(d,null,null,null);
        }
        TextView button(String name,String asset,Runnable click){
            TextView t=label(name,15);t.setFocusableInTouchMode(true);t.setPadding(dp(10),0,dp(8),0);
            t.setCompoundDrawablePadding(dp(7));t.setBackground(fill(0x454f6679,15));
            setIcon(t,asset);t.setOnClickListener(v->click.run());
            t.setOnFocusChangeListener((v,on)->{
                t.setTextColor(on?0xff203343:-1);t.setBackground(fill(on?0xffedf4f8:0x454f6679,15));
                setIcon(t,asset);
                t.animate().scaleX(on?1.025f:1).scaleY(on?1.025f:1).setDuration(140).start();
            });return t;
        }
        final class PaletteSlider extends FrameLayout {
            final boolean sound;final SeekBar bar;final TextView caption,amount;final View progress;
            PaletteSlider(boolean sound){
                super(host);this.sound=sound;
                setBackground(fill(0xaa192b39,18));setClipToOutline(true);
                progress=new View(host);progress.setBackgroundColor(0xff748d9b);progress.setPivotX(0);
                addView(progress,new FrameLayout.LayoutParams(-1,-1));
                caption=label(sound?"音量":"桌面亮度",14);caption.setPadding(dp(11),0,0,0);caption.setCompoundDrawablePadding(dp(8));
                addView(caption);amount=label("",14);amount.setGravity(Gravity.RIGHT|Gravity.CENTER_VERTICAL);
                amount.setPadding(0,0,dp(14),0);addView(amount);
                bar=new SeekBar(host);bar.setContentDescription(caption.getText());
                bar.setPadding(0,0,0,0);bar.setThumb(null);bar.setProgressDrawable(new ColorDrawable(0));
                bar.setBackgroundColor(0);bar.setFocusableInTouchMode(true);bar.setKeyProgressIncrement(sound?1:5);
                addView(bar,new FrameLayout.LayoutParams(-1,-1));
                bar.setOnFocusChangeListener((v,on)->{
                    GradientDrawable bg=fill(0xaa192b39,18);if(on)bg.setStroke(dp(2),-1);
                    setBackground(bg);setForeground(on?outline():null);
                });
                bar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener(){
                    public void onStartTrackingTouch(SeekBar b){}
                    public void onStopTrackingTouch(SeekBar b){}
                    public void onProgressChanged(SeekBar b,int value,boolean user){
                        if(user){
                            if(sound&&audio!=null){
                                try{audio.setStreamVolume(AudioManager.STREAM_MUSIC,value,0);}
                                catch(SecurityException e){host.toast("系统接管音量，请使用遥控器音量键");}
                                value=audio.getStreamVolume(AudioManager.STREAM_MUSIC);
                                if(value!=b.getProgress())b.setProgress(value);
                            }else if(!sound){
                                updateBrightness(10+value);
                            }
                        }
                        display(value);
                    }
                });
            }
            GradientDrawable outline(){GradientDrawable d=fill(0,18);d.setStroke(dp(2),-1);return d;}
            void display(int value){
                int pct=sound?Math.round(100f*value/Math.max(1,bar.getMax())):value+10;
                progress.setScaleX(pct/100f);amount.setText(pct+"%");
                setIcon(caption,sound?(pct==0?"mute":pct<26?"volume-low":"volume"):"brightness");
            }
            void sync(){
                int max=sound?(audio==null?0:audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)):90;
                int value=sound?(audio==null?0:audio.getStreamVolume(AudioManager.STREAM_MUSIC)):
                    (brightness>=0?brightness:100)-10;
                bar.setMax(max);bar.setKeyProgressIncrement(sound?1:5);
                bar.setProgress(Math.min(max,Math.max(0,value)));display(bar.getProgress());
                if(sound&&audio!=null&&audio.isVolumeFixed()){bar.setEnabled(false);amount.setText("系统固定");}
            }
        }
    }
}
