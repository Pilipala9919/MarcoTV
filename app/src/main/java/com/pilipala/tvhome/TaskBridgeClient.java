// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.*;
import android.os.*;
import org.json.*;
import java.io.*;

/** The only Binder handoff is the shell-protected provider. No network listener or ADB keys. */
final class TaskBridgeClient {
    private static final class ConnectionSlot {
        final long gen;
        final IBinder binder;
        ConnectionSlot(long g,IBinder b){gen=g;binder=b;}
    }
    private static final Object slotLock=new Object();
    private static volatile IBinder service;
    private static volatile Context appContext;
    private static final java.util.concurrent.atomic.AtomicLong attachGeneration=new java.util.concurrent.atomic.AtomicLong();
    private static volatile ConnectionSlot currentSlot=new ConnectionSlot(0L,null);
    private static volatile long pendingRetryGeneration=-1L;
    private static volatile boolean volumeAssistReady;
    private static volatile boolean volumeAudioReady;
    private static volatile boolean volumeAudioWriteFailed;
    private static volatile int volumeInputDevices;
    private static volatile String volumeAssistReason="disconnected";
    private static volatile boolean homeGuardSupportedFlag;
    private static volatile boolean homeGuardReady;
    private static volatile boolean homeTaskListenerReady;
    private static volatile int homeKeyDevices;
    private static volatile String homeGuardReason="disconnected";
    private static final java.util.concurrent.CopyOnWriteArraySet<Runnable> stateListeners=new java.util.concurrent.CopyOnWriteArraySet<>();
    static boolean connected(){
        IBinder binder=service;
        return binder!=null&&binder.isBinderAlive();
    }
    static boolean homeGuardSupported(){
        return connected()&&homeGuardSupportedFlag;
    }
    static boolean homeGuardActive(){
        return connected()&&homeGuardSupportedFlag&&homeGuardReady;
    }
    static boolean homeTaskListenerActive(){
        return connected()&&homeTaskListenerReady;
    }
    static int homeKeyDeviceCount(){
        return connected()?homeKeyDevices:0;
    }
    static String homeGuardReason(){
        return connected()?homeGuardReason:"disconnected";
    }
    static boolean volumeAssistActive(){
        return connected()&&volumeAssistReady;
    }
    static boolean volumeAudioReady(){
        return connected()&&volumeAudioReady;
    }
    static boolean volumeAudioWriteFailed(){
        return connected()&&volumeAudioWriteFailed;
    }
    static int volumeInputDeviceCount(){
        return connected()?volumeInputDevices:0;
    }
    static String volumeAssistReason(){
        return connected()?volumeAssistReason:"disconnected";
    }
    static void addStateListener(Runnable listener){
        if(listener!=null)stateListeners.add(listener);
    }
    static void removeStateListener(Runnable listener){
        if(listener!=null)stateListeners.remove(listener);
    }
    static void setStateListener(Runnable listener){
        stateListeners.clear();
        if(listener!=null)stateListeners.add(listener);
    }
    static void notifyStateChanged(){
        notifyStateListener();
    }
    private static void notifyStateListener(){
        if(stateListeners.isEmpty())return;
        for(Runnable l:stateListeners){
            try{
                new Handler(Looper.getMainLooper()).post(l);
            }catch(Throwable ignored){}
        }
    }
    private static boolean isSlotStale(long gen,IBinder pinned){
        ConnectionSlot slot=currentSlot;
        return slot.gen!=gen||slot.binder!=pinned||pinned==null||!pinned.isBinderAlive();
    }
    static void resetForTest(){
        synchronized(slotLock){
            long gen=attachGeneration.incrementAndGet();
            service=null;
            currentSlot=new ConnectionSlot(gen,null);
            pendingRetryGeneration=-1L;
            appContext=null;
            volumeAssistReady=false;
            volumeAudioReady=false;
            volumeAudioWriteFailed=false;
            volumeInputDevices=0;
            volumeAssistReason="disconnected";
            homeGuardSupportedFlag=false;
            homeGuardReady=false;
            homeTaskListenerReady=false;
            homeKeyDevices=0;
            homeGuardReason="disconnected";
        }
        stateListeners.clear();
    }
    static void attach(IBinder binder){
        attach(null,binder);
    }
    static void attach(Context context,IBinder binder){
        final long boundGen;
        synchronized(slotLock){
            boundGen=attachGeneration.incrementAndGet();
            if(context!=null)appContext=context.getApplicationContext();
            service=binder;
            currentSlot=new ConnectionSlot(boundGen,binder);
            pendingRetryGeneration=-1L;
            volumeAssistReady=false;
            volumeAudioReady=false;
            volumeAudioWriteFailed=false;
            volumeInputDevices=0;
            volumeAssistReason=binder==null?"disconnected":"initializing";
            homeGuardSupportedFlag=false;
            homeGuardReady=false;
            homeTaskListenerReady=false;
            homeKeyDevices=0;
            homeGuardReason=binder==null?"disconnected":"initializing";
        }
        if(binder==null){
            notifyStateListener();
            return;
        }
        try{
            binder.linkToDeath(()->{
                boolean cleared=false;
                synchronized(slotLock){
                    if(currentSlot.gen==boundGen&&service==binder){
                        long nextGen=attachGeneration.incrementAndGet();
                        service=null;
                        currentSlot=new ConnectionSlot(nextGen,null);
                        pendingRetryGeneration=-1L;
                        volumeAssistReady=false;
                        volumeAudioReady=false;
                        volumeAudioWriteFailed=false;
                        volumeInputDevices=0;
                        volumeAssistReason="disconnected";
                        homeGuardSupportedFlag=false;
                        homeGuardReady=false;
                        homeTaskListenerReady=false;
                        homeKeyDevices=0;
                        homeGuardReason="disconnected";
                        cleared=true;
                    }
                }
                if(cleared){
                    Context ctx=appContext;
                    if(ctx!=null)HomeKeyService.syncRuntimeKeyFilter(ctx);
                    notifyStateListener();
                }
            },0);
        }catch(RemoteException e){
            synchronized(slotLock){
                if(currentSlot.gen==boundGen&&service==binder){
                    long nextGen=attachGeneration.incrementAndGet();
                    service=null;
                    currentSlot=new ConnectionSlot(nextGen,null);
                    pendingRetryGeneration=-1L;
                    volumeAssistReady=false;
                    volumeAudioReady=false;
                    volumeAudioWriteFailed=false;
                    volumeInputDevices=0;
                    volumeAssistReason="disconnected";
                    homeGuardSupportedFlag=false;
                    homeGuardReady=false;
                    homeTaskListenerReady=false;
                    homeKeyDevices=0;
                    homeGuardReason="disconnected";
                }
            }
        }
    }
    static boolean supportsVolumeAssistProtocol(JSONObject status){
        return status!=null
                &&status.optInt("volumeProtocolVersion",0)>=TaskBridgeServer.VOLUME_PROTOCOL_VERSION
                &&status.has("volumeAudioReady")
                &&status.has("volumeInputDeviceCount")
                &&status.has("volumeAssistReason");
    }
    static boolean supportsHomeGuardProtocol(JSONObject status){
        return status!=null
                &&status.optInt("homeGuardProtocolVersion",0)>=TaskBridgeServer.HOME_GUARD_PROTOCOL_VERSION
                &&status.has("homeGuardActive");
    }
    static void onBridgeHomeTrigger(Context context,IBinder sender,JSONObject payload){
        if(payload==null)return;
        ConnectionSlot slot=currentSlot;
        if(sender==null||slot.binder!=sender)return;
        Context ctx=context!=null?context.getApplicationContext():appContext;
        if(ctx==null)return;
        if(HomeSetup.paused(ctx)||SystemIntegration.homeIsOurs(ctx))return;
        if(!SystemIntegration.prefs(ctx).getBoolean("home_compat",false))return;
        if(SystemIntegration.guardMode(ctx)==HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY)return;
        String source=payload.optString("source","bridge_key");
        boolean recentApps=payload.optBoolean("recentApps",false);
        long now=SystemClock.elapsedRealtime();
        Intent intent=SystemIntegration.homeIntent(ctx)
                .addFlags(Intent.FLAG_ACTIVITY_NO_ANIMATION)
                .putExtra("home_press_handled",true)
                .putExtra("bridge_home_guard",true)
                .putExtra("recent_apps",recentApps)
                .putExtra("home_return_source",source)
                .putExtra("home_return_at",now);
        if(recentApps){
            HomeSetup.cancelPendingShortPress();
            HomeSetup.clearPendingHomeEvent(ctx);
        }else{
            String evSource="bridge_key".equals(source)?HomeSetup.SOURCE_COMPAT_KEY:HomeSetup.SOURCE_WINDOW_FALLBACK;
            intent.putExtra(HomeSetup.EXTRA_EVENT_TOKEN,HomeSetup.issueHomeEvent(ctx,evSource));
        }
        try{
            ctx.startActivity(intent);
            Diagnostics.event("BRIDGE_HOME_GUARD_LAUNCH");
        }catch(RuntimeException ignored){
            if(!recentApps)HomeSetup.clearPendingHomeEvent(ctx);
        }
    }
    static void onServerStateChanged(Context context,JSONObject status){
        ConnectionSlot slot=currentSlot;
        onServerStateChanged(context,slot.binder,status);
    }
    static void onServerStateChanged(Context context,IBinder sender,JSONObject status){
        if(status==null)return;
        ConnectionSlot slot=currentSlot;
        if(sender==null||slot.binder!=sender)return;
        if(context!=null)appContext=context.getApplicationContext();
        Context ctx=appContext;
        boolean allowed=ctx!=null&&shouldEnableVolumeAssist(ctx);
        boolean guardAllowed=ctx!=null&&shouldEnableHomeGuard(ctx);
        applyServerStatusForSlot(ctx,slot.gen,sender,allowed,guardAllowed,status);
    }
    private static boolean applyServerStatusForSlot(Context ctx,long gen,IBinder pinned,boolean allowedByClient,
                                                    boolean guardAllowedByClient,JSONObject status){
        boolean changed;
        boolean readyChanged;
        synchronized(slotLock){
            if(currentSlot.gen!=gen||currentSlot.binder!=pinned)return false;
            boolean alive=pinned!=null&&pinned.isBinderAlive();
            boolean prevReady=volumeAssistReady;
            boolean prevAudio=volumeAudioReady;
            boolean prevWriteFailed=volumeAudioWriteFailed;
            int prevDevices=volumeInputDevices;
            String prevReason=volumeAssistReason;
            boolean prevHgSupported=homeGuardSupportedFlag;
            boolean prevHgReady=homeGuardReady;
            boolean prevHgTask=homeTaskListenerReady;
            int prevHgKeys=homeKeyDevices;
            String prevHgReason=homeGuardReason;
            if(!supportsVolumeAssistProtocol(status)){
                volumeAssistReady=false;
                volumeAudioReady=false;
                volumeAudioWriteFailed=false;
                volumeInputDevices=0;
                volumeAssistReason=alive?"bridge_update_required":"disconnected";
            }else{
                boolean audioOk=status.optBoolean("volumeAudioReady",false);
                boolean writeFailed=status.optBoolean("volumeAudioWriteFailed",false);
                int devices=status.optInt("volumeInputDeviceCount",0);
                boolean nextReady=alive&&allowedByClient&&status.optBoolean("volumeAssistActive",false)&&audioOk&&!writeFailed&&devices>0;
                String reason=status.optString("volumeAssistReason",nextReady?"ready":(devices<=0?"no_volume_input_device":"unavailable"));
                volumeAssistReady=nextReady;
                volumeAudioReady=audioOk&&!writeFailed;
                volumeAudioWriteFailed=writeFailed;
                volumeInputDevices=devices;
                volumeAssistReason=nextReady?"ready":(!allowedByClient?"key_filter_inactive":reason);
            }
            if(!supportsHomeGuardProtocol(status)){
                homeGuardSupportedFlag=false;
                homeGuardReady=false;
                homeTaskListenerReady=false;
                homeKeyDevices=0;
                homeGuardReason=alive?"bridge_update_required":"disconnected";
            }else{
                homeGuardSupportedFlag=alive;
                boolean nextHg=alive&&guardAllowedByClient&&status.optBoolean("homeGuardActive",false);
                homeGuardReady=nextHg;
                homeTaskListenerReady=alive&&status.optBoolean("homeTaskListenerActive",false);
                homeKeyDevices=alive?status.optInt("homeKeyDeviceCount",0):0;
                homeGuardReason=status.optString("homeGuardReason",nextHg?"ready":(!guardAllowedByClient?"disabled":"unavailable"));
            }
            readyChanged=(prevReady!=volumeAssistReady);
            changed=readyChanged||(prevAudio!=volumeAudioReady)||(prevWriteFailed!=volumeAudioWriteFailed)
                    ||(prevDevices!=volumeInputDevices)||!prevReason.equals(volumeAssistReason)
                    ||(prevHgSupported!=homeGuardSupportedFlag)||(prevHgReady!=homeGuardReady)
                    ||(prevHgTask!=homeTaskListenerReady)||(prevHgKeys!=homeKeyDevices)||!prevHgReason.equals(homeGuardReason);
        }
        if(changed){
            if(ctx!=null&&homeGuardReady)HomeSetup.markBridgeGuardEnrolled(ctx);
            if(ctx!=null&&readyChanged)HomeKeyService.syncRuntimeKeyFilter(ctx);
            notifyStateListener();
        }
        return true;
    }
    private static final java.util.concurrent.ExecutorService worker=java.util.concurrent.Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"Marco-bridge-sync");
        t.setDaemon(true);
        return t;
    });
    static void sync(Context c){
        Context app=c.getApplicationContext();
        appContext=app;
        final ConnectionSlot queued=currentSlot;
        worker.execute(()->{
            if(currentSlot.gen!=queued.gen)return;
            IBinder active=queued.binder;
            if(active==null||!active.isBinderAlive()){
                boolean cleared=false;
                synchronized(slotLock){
                    if(currentSlot.gen==queued.gen&&!connected()
                            &&(volumeAssistReady||volumeInputDevices!=0||volumeAudioReady||volumeAudioWriteFailed
                                    ||homeGuardSupportedFlag||homeGuardReady||homeTaskListenerReady||homeKeyDevices!=0)){
                        volumeAssistReady=false;
                        volumeAudioReady=false;
                        volumeAudioWriteFailed=false;
                        volumeInputDevices=0;
                        volumeAssistReason="disconnected";
                        homeGuardSupportedFlag=false;
                        homeGuardReady=false;
                        homeTaskListenerReady=false;
                        homeKeyDevices=0;
                        homeGuardReason="disconnected";
                        cleared=true;
                    }
                }
                if(cleared){
                    HomeKeyService.syncRuntimeKeyFilter(app);
                    notifyStateListener();
                }
                return;
            }
            try{
                configure(app,false);
            }catch(Exception ignored){
                boolean cleared=false;
                synchronized(slotLock){
                    if(currentSlot.gen==queued.gen&&currentSlot.binder==active
                            &&(volumeAssistReady||volumeInputDevices!=0||volumeAudioReady||volumeAudioWriteFailed
                                    ||homeGuardSupportedFlag||homeGuardReady||homeTaskListenerReady||homeKeyDevices!=0)){
                        volumeAssistReady=false;
                        volumeAudioReady=false;
                        volumeAudioWriteFailed=false;
                        volumeInputDevices=0;
                        volumeAssistReason="disconnected";
                        homeGuardSupportedFlag=false;
                        homeGuardReady=false;
                        homeTaskListenerReady=false;
                        homeKeyDevices=0;
                        homeGuardReason="disconnected";
                        cleared=true;
                    }
                }
                if(cleared){
                    HomeKeyService.syncRuntimeKeyFilter(app);
                    notifyStateListener();
                }
            }
        });
    }
    static void retryVolumeAssist(Context c){
        // Register the retry ONCE for the connection present at click time; all queued sync paths
        // (including preceding setGuardMode sync, this sync, or post-yield sync) share and consume it at most once.
        synchronized(slotLock){
            if(currentSlot.binder!=null&&currentSlot.binder.isBinderAlive()&&isKeyFilterTargetActive(c)){
                pendingRetryGeneration=currentSlot.gen;
            }
        }
        sync(c);
    }
    static void clearPendingVolumeAssistRetry(){
        synchronized(slotLock){
            pendingRetryGeneration=-1L;
        }
    }
    private static boolean isKeyFilterTargetActive(Context context){
        return !HomeSetup.paused(context)
                &&!SystemIntegration.homeIsOurs(context)
                &&SystemIntegration.guardMode(context)==HomeSetupPolicy.GuardMode.KEY_FILTER;
    }
    private static JSONObject callOn(IBinder binder,JSONObject request)throws Exception{
        if(binder==null||!binder.isBinderAlive())throw new IOException("任务服务未连接");
        Parcel data=Parcel.obtain(),result=Parcel.obtain();
        try{
            data.writeInterfaceToken(TaskBridgeServer.DESCRIPTOR);
            data.writeString(request.toString());
            if(!binder.transact(IBinder.FIRST_CALL_TRANSACTION,data,result,0))throw new IOException("unsupported bridge");
            result.readException();
            String json=result.readString();
            if(json==null||json.length()>500000)throw new IOException("response limit");
            JSONObject reply=new JSONObject(json);
            if(!reply.optBoolean("ok"))throw new IOException(reply.optString("error","桥接请求失败"));
            return reply;
        }finally{
            data.recycle();
            result.recycle();
        }
    }
    interface BootForeground { void observed(boolean stockHome); }
    static void checkBootHome(String component,BootForeground callback){
        ConnectionSlot slot=currentSlot;
        if(slot.binder==null || component.isEmpty())return;
        long requested=SystemClock.elapsedRealtime();
        worker.execute(()->{
            try{
                if(isSlotStale(slot.gen,slot.binder) || SystemClock.elapsedRealtime()-requested>1000)return;
                JSONObject reply=callOn(slot.binder,new JSONObject().put("action","bootHomeInFront").put("home",component));
                String state=reply.optString("foreground","");
                if("stock".equals(state)||"other".equals(state))new Handler(Looper.getMainLooper()).post(()->{
                    if(!isSlotStale(slot.gen,slot.binder) && SystemClock.elapsedRealtime()-requested<=1000)callback.observed("stock".equals(state));
                });
            }catch(Exception ignored){ /* Older or disconnected bridges provide no evidence. */ }
        });
    }
    static JSONObject call(JSONObject request)throws Exception{
        return callOn(service,request);
    }
    static JSONObject request(String action)throws Exception{
        return call(new JSONObject().put("action",action));
    }
    static JSONObject task(String action,int id)throws Exception{
        return call(new JSONObject().put("action",action).put("id",id));
    }
    static String configuredHomePackage(Context context){
        ComponentName original=ComponentName.unflattenFromString(SystemIntegration.trackedHome(context));
        return original==null?"":original.getPackageName();
    }
    static boolean shouldEnableWake(Context context){
        SharedPreferences p=SystemIntegration.prefs(context);
        String homePkg=configuredHomePackage(context);
        boolean wakePref=!HomeSetup.unlocked(context)||context.getSharedPreferences("home",0).getBoolean("recent_wake",true);
        return !HomeSetup.paused(context)
                &&!SystemIntegration.homeIsOurs(context)
                &&p.getBoolean("home_compat",false)
                &&!p.getBoolean("setup_accessibility_pending",false)
                &&SystemIntegration.guardMode(context).handlesWakeFallback()
                &&(HomeSetup.serviceEnabled(context)||homeGuardSupported())
                &&wakePref
                &&!homePkg.isEmpty();
    }
    static boolean shouldEnableHomeGuard(Context context){
        SharedPreferences p=SystemIntegration.prefs(context);
        String homePkg=configuredHomePackage(context);
        return !HomeSetup.paused(context)
                &&!SystemIntegration.homeIsOurs(context)
                &&!HomeKeyService.connected
                &&p.getBoolean("home_compat",false)
                &&!p.getBoolean("setup_accessibility_pending",false)
                &&SystemIntegration.guardMode(context)!=HomeSetupPolicy.GuardMode.NATIVE_KEYS_ONLY
                &&!homePkg.isEmpty();
    }
    static boolean shouldEnableVolumeAssist(Context context){
        SharedPreferences p=SystemIntegration.prefs(context);
        return !HomeSetup.paused(context)
                &&!SystemIntegration.homeIsOurs(context)
                &&p.getBoolean("home_compat",false)
                &&!p.getBoolean("setup_accessibility_pending",false)
                &&SystemIntegration.guardMode(context)==HomeSetupPolicy.GuardMode.KEY_FILTER
                &&HomeSetup.serviceEnabled(context)
                &&HomeKeyService.connected
                &&HomeKeyService.runtimeModeApplied
                &&HomeKeyService.runtimeKeyFilterRequested
                &&!HomeKeyService.runtimeVolumeYieldActive;
    }
    static JSONObject configure(Context context)throws Exception{
        return configure(context,false);
    }
    static JSONObject configure(Context context,boolean explicitRetryVolumeAssist)throws Exception{
        appContext=context.getApplicationContext();
        // If caller explicitly requested a retry, arm pendingRetryGeneration ONCE BEFORE entering the
        // handshake loop so it binds strictly to the connection present at call time and never re-arms
        // on a replacement peer or a second queued sync.
        if(explicitRetryVolumeAssist){
            synchronized(slotLock){
                if(currentSlot.binder!=null&&currentSlot.binder.isBinderAlive()&&isKeyFilterTargetActive(context)){
                    pendingRetryGeneration=currentSlot.gen;
                }
            }
        }
        final int maxAttempts=4;
        for(int attempt=0;attempt<maxAttempts;attempt++){
            ConnectionSlot slot=currentSlot;
            IBinder pinned=slot.binder;
            long gen=slot.gen;
            if(pinned==null||!pinned.isBinderAlive())throw new IOException("任务服务未连接");
            String homePkg=configuredHomePackage(context);
            boolean wake=shouldEnableWake(context);
            boolean wantsHomeGuard=shouldEnableHomeGuard(context);
            boolean wantsVolAssist=shouldEnableVolumeAssist(context);
            boolean recentsOn=false;
            int doubleMs=400;
            if(HomeSetup.unlocked(context)){
                SharedPreferences homePrefs=context.getSharedPreferences("home",0);
                recentsOn=homePrefs.getBoolean("recent_enabled",false);
                doubleMs=homePrefs.getInt("recent_double_ms",400);
            }
            boolean keyFilterTarget=isKeyFilterTargetActive(context);
            synchronized(slotLock){
                if(!keyFilterTarget&&pendingRetryGeneration==gen){
                    pendingRetryGeneration=-1L;
                }
            }
            try{
                // Pin protocol probe, configure write, and status readback to ONE (gen, IBinder).
                // If peer is replaced mid-handshake, discard stale result and re-handshake for the new connection.
                JSONObject preStatus=callOn(pinned,new JSONObject().put("action","status"));
                if(isSlotStale(gen,pinned)){
                    if(currentSlot.binder==null)throw new IOException("任务服务连接已变更");
                    continue;
                }
                boolean peerSupportsCurrent=supportsVolumeAssistProtocol(preStatus);
                boolean peerSupportsHomeGuard=supportsHomeGuardProtocol(preStatus);
                boolean sendVolAssist=peerSupportsCurrent&&wantsVolAssist;
                boolean sendHomeGuard=peerSupportsHomeGuard&&wantsHomeGuard;
                boolean sendRetry=false;
                synchronized(slotLock){
                    if(currentSlot.gen==gen&&currentSlot.binder==pinned){
                        if(!peerSupportsCurrent){
                            if(pendingRetryGeneration==gen)pendingRetryGeneration=-1L;
                        }else if(sendVolAssist&&pendingRetryGeneration==gen&&keyFilterTarget){
                            // Atomically consume the one-shot retry so normal sync, explicit sync, or yield expiry
                            // never send more than ONE retry to this connection and NEVER leak to a newer connection.
                            sendRetry=true;
                            pendingRetryGeneration=-1L;
                        }
                    }
                }
                JSONObject req=new JSONObject().put("action","configure").put("wake",wake).put("home",homePkg)
                        .put("volumeAssist",sendVolAssist)
                        .put("homeGuard",sendHomeGuard)
                        .put("recentsEnabled",recentsOn)
                        .put("doublePressMs",doubleMs);
                if(sendRetry)req.put("retryVolumeAssist",true);
                callOn(pinned,req);
                if(isSlotStale(gen,pinned)){
                    if(currentSlot.binder==null)throw new IOException("任务服务连接已变更");
                    continue;
                }
                JSONObject status=callOn(pinned,new JSONObject().put("action","status"));
                if(isSlotStale(gen,pinned)){
                    if(currentSlot.binder==null)throw new IOException("任务服务连接已变更");
                    continue;
                }
                if(applyServerStatusForSlot(appContext,gen,pinned,sendVolAssist,sendHomeGuard,status)){
                    return status;
                }
                if(currentSlot.binder==null)throw new IOException("任务服务连接已变更");
            }catch(Exception e){
                if(isSlotStale(gen,pinned)&&currentSlot.binder!=null)continue;
                throw e;
            }
        }
        throw new IOException("任务服务连接频繁切换，请重试");
    }
}
