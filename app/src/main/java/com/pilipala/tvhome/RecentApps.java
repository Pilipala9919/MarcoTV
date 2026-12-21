// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.animation.ValueAnimator;
import android.content.*;
import android.content.pm.*;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.view.*;
import java.util.*;

/** Real system recent tasks through the optional shell bridge. Never synthesizes usage history. */
final class RecentApps {
    private final MainActivity host;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final Typeface bold=Typeface.create("sans-serif",Typeface.BOLD),normal=Typeface.create("sans-serif",Typeface.NORMAL);
    private final RectF rect=new RectF();
    private final RectF frame=new RectF();
    private final LinearGradient cardGradient=new LinearGradient(0,0,0,1,0xFF34485E,0xFF172331,Shader.TileMode.CLAMP);
    private final Matrix gradientMatrix=new Matrix();
    private final ArrayList<Integer> drawOrder=new ArrayList<>(10);
    static final class Entry {
        int taskId;
        String id,name;
        Bitmap icon,snapshot,artwork;
        boolean removable;
        int background=0xFF243541;
        BitmapShader artworkShader;
        final Matrix artworkMatrix=new Matrix();
    }
    final ArrayList<Entry> entries=new ArrayList<>();
    boolean visible;
    int selected;
    private float position;
    private volatile int generation;
    private volatile int imageGeneration;
    private boolean switching;
    private boolean loading;
    private boolean canRemove;
    private boolean bridgeConnected;
    private String bridgeStatus="辅助服务尚未连接";
    private UiMotion animation;
    private ValueAnimator removalAnimation;
    private boolean removing,dragging;
    private float touchX,touchY,dragY;
    private int removingTask=-1;
    private UiMotion entranceAnimation,backdropAnimation;
    private boolean closing;
    private boolean confirmDown;
    private float drawAlpha=1;
    private float reveal=1,backdrop=1;
    private boolean entrancePending;
    RecentApps(MainActivity h){
        host=h;
    }
    boolean enabled(){
        return host.preferences.getBoolean("recent_enabled",false);
    }
    int value(String key,int fallback){
        return host.appearance().getInt("recent_"+key,fallback);
    }
    private int count(){
        return Math.min(entries.size(),value("limit",10));
    }
    private void motions(){
        if(animation==null){
            animation=new UiMotion(host.home,position,26,v->{position=v;host.home.invalidate();});
            entranceAnimation=new UiMotion(host.home,reveal,26,v->{reveal=v;host.home.invalidate();});
            backdropAnimation=new UiMotion(host.home,backdrop,26,v->{backdrop=v;host.home.invalidate();});
        }
        float speed=host.appearance().contains("recent_duration")
                ?260f/Math.max(120,Math.min(700,value("duration",280))):Float.NaN;
        animation.speedOverride=speed;
        entranceAnimation.speedOverride=speed;
        backdropAnimation.speedOverride=speed;
    }
    void show(){
        boolean reversing=visible&&closing;
        host.exitMenus();
        switching=false;
        motions();
        if(!reversing){
            selected=0;
            stop();
            entranceAnimation.snap(0);
            backdropAnimation.snap(0);
        }
        closing=false;
        confirmDown=false;
        visible=true;
        host.home.syncWallpaperLayer();
        host.home.setIdle(false);
        entrancePending=entries.isEmpty();
        backdropAnimation.to(1);
        if(!entries.isEmpty())enter();
        load();
        describe();
        host.home.invalidate();
    }
    /** User Back reverses the reveal; lifecycle and Home retain immediate close(). */
    void dismiss(){
        if(!visible||closing)return;
        cancelLoads();
        closing=true;
        confirmDown=false;
        motions();
        animation.cancel();
        if(removalAnimation!=null)removalAnimation.cancel();
        removing=false;
        removingTask=-1;
        dragging=false;
        dragY=0;
        entranceAnimation.to(0);
        backdropAnimation.to(0,()->{if(closing)close();});
    }
    void close(){
        closing=false;
        confirmDown=false;
        visible=false;
        cancelLoads();
        switching=false;
        stop();
        host.home.syncWallpaperLayer();
        host.home.describeFocus();
        host.home.invalidate();
        host.armIdle();
    }
    void cancelLoads(){
        generation++;
        imageGeneration++;
        host.taskReads.cancelPending();
        host.taskImages.cancelPending();
        loading=false;
    }
    void stop(){
        confirmDown=false;
        if(closing){visible=false;closing=false;cancelLoads();if(host.home!=null)host.home.syncWallpaperLayer();}
        if(animation!=null)animation.snap(selected);
        if(removalAnimation!=null)removalAnimation.cancel();
        if(entranceAnimation!=null)entranceAnimation.snap(1);
        if(backdropAnimation!=null)backdropAnimation.snap(1);
        entrancePending=false;
        reveal=1;
        backdrop=1;
        removing=false;
        removingTask=-1;
        dragY=0;
        position=selected;
    }
    private void enter(){
        entrancePending=false;
        motions();
        entranceAnimation.to(1);
    }
    void load(){
        switching=false;
        final int token=++generation;
        imageGeneration++;
        host.taskImages.cancelPending();
        loading=true;
        host.taskReads.execute(()->{
            if(generation!=token||Thread.currentThread().isInterrupted())return;
            ArrayList<Entry> result=new ArrayList<>();
            PackageManager pm=host.getPackageManager();
            String status;
            boolean removable=false,connected=false;
            try{
                org.json.JSONObject state=TaskBridgeClient.configure(host);
                connected=true;
                removable=state.optBoolean("canRemove",false);
                org.json.JSONArray tasks=TaskBridgeClient.request("list").getJSONArray("tasks");
                status="已连接系统任务服务 · "+state.optString("lastWake");
                for(int i=0;i<tasks.length()&&result.size()<20;i++){
                    if(generation!=token||Thread.currentThread().isInterrupted())return;
                    org.json.JSONObject task=tasks.getJSONObject(i);
                    String id=task.getString("package");
                    try{
                        ApplicationInfo app=pm.getApplicationInfo(id,0);
                        if(!app.enabled)continue;
                        Entry e=new Entry();
                        e.taskId=task.getInt("id");
                        e.id=id;
                        e.removable=task.optBoolean("removable",false);
                        e.name=String.valueOf(app.loadLabel(pm));
                        Drawable icon=app.loadIcon(pm);
                        e.icon=Bitmap.createBitmap(128,128,Bitmap.Config.ARGB_8888);
                        icon.setBounds(0,0,128,128);
                        icon.draw(new Canvas(e.icon));
                        e.artwork=ArtworkStyle.card(icon);
                        e.background=ArtworkStyle.background(e.icon);
                        result.add(e);
                    }catch(PackageManager.NameNotFoundException ignored){}
                }
            }catch(Exception error){
                status="任务服务未连接 · 按确定查看恢复方法";
                Diagnostics.event("TASK_BRIDGE_UNAVAILABLE");
            }
            final String message=status;
            final boolean allowRemove=removable,available=connected;
            host.handler.post(()->{
                if(host.isDestroyed()||generation!=token)return;
                int focused=entries.isEmpty()?-1:entries.get(Math.min(selected,entries.size()-1)).taskId;
                int previous=selected;
                if(animation!=null)animation.cancel();
                entries.clear();
                entries.addAll(result);
                bridgeStatus=message;
                bridgeConnected=available;
                canRemove=allowRemove;
                int[] ids=new int[entries.size()];
                for(int i=0;i<ids.length;i++)ids[i]=entries.get(i).taskId;
                selected=TaskSelection.resolve(ids,count(),focused,previous);
                position=selected;
                if(animation!=null)animation.snap(selected);
                loading=false;
                if(visible&&entrancePending)enter();
                describe();
                host.home.invalidate();
                loadVisibleImages();
            });
        });
    }
    /** Publish usable Logo cards first; screenshots follow only around the current focus. */
    private void loadVisibleImages(){
        final int token=generation,images=++imageGeneration;
        ArrayList<Entry> wanted=new ArrayList<>();
        int[] offsets={0,1,-1,2,-2};
        for(int offset:offsets){
            int index=selected+offset;
            if(index>=0&&index<count()&&entries.get(index).snapshot==null)wanted.add(entries.get(index));
        }
        host.taskImages.execute(()->{
            for(Entry entry:wanted){
                if(generation!=token||imageGeneration!=images||Thread.currentThread().isInterrupted())return;
                Bitmap decoded=null;
                try{
                    org.json.JSONObject shot=TaskBridgeClient.task("snapshot",entry.taskId);
                    if(shot.optBoolean("available")){
                        byte[] bytes=android.util.Base64.decode(shot.getString("image"),android.util.Base64.DEFAULT);
                        decoded=BitmapFactory.decodeByteArray(bytes,0,bytes.length);
                    }
                }catch(Exception ignored){}
                final Bitmap ready=decoded;
                if(ready!=null)host.handler.post(()->{
                    if(!host.isDestroyed()&&generation==token&&imageGeneration==images&&entries.contains(entry)){
                        entry.snapshot=ready;
                        entry.artworkShader=null;
                        host.home.invalidate();
                    }else ready.recycle();
                });
            }
        });
    }
    void describe(){
        if(visible)host.home.setContentDescription("最近任务，"+(entries.isEmpty()?(loading?"正在读取":"暂无任务"):entries.get(selected).name+"，"+(selected+1)+" / "+count())+"，左右切换，确定返回任务，菜单键设置，返回桌面");
    }
    void move(int direction){
        if(entries.isEmpty()||removing||switching)return;
        selected=Math.max(0,Math.min(count()-1,selected+direction));
        motions();
        animation.to(selected);
        describe();
        loadVisibleImages();
    }
    void open(){
        if(entries.isEmpty()){
            if(!loading)recovery();
            return;
        }
        if(removing||switching)return;
        Entry e=entries.get(selected);
        final int token=generation;
        if(host.appLock!=null&&host.appLock.requiresPinForLaunch(e.id,false)){
            host.appLock.guardLaunch(e.id,e.name,false,()->host.launchAfterWallpaperRelease(done -> switchTask(e, token, done)));
            return;
        }
        host.launchAfterWallpaperRelease(done -> switchTask(e, token, done));
    }

    private void switchTask(Entry e, int token, MainActivity.AppLaunchResult done){
        if(generation!=token){
            done.finished(false);
            return;
        }
        switching=true;
        host.taskCommands.execute(()->{
            if(generation!=token||Thread.currentThread().isInterrupted()){
                host.handler.post(()->done.finished(false));
                return;
            }
            try{
                TaskBridgeClient.task("switch",e.taskId);
                host.handler.post(()->{
                    done.finished(true);
                    if(generation==token&&!host.isDestroyed())close();
                });
            }catch(Exception error){
                Diagnostics.event("TASK_SWITCH_FAILED");
                host.handler.post(()->{
                    done.finished(false);
                    if(generation!=token||host.isDestroyed())return;
                    switching=false;
                    host.toast("任务已结束或系统不支持切换，请刷新");
                    load();
                });
            }
        });
    }
    void remove(){
        if(entries.isEmpty()||removing||switching)return;
        Entry entry=entries.get(selected);
        if(!entry.removable){
            dragY=0;
            host.home.invalidate();
            host.toast("此任务暂不支持单独清除");
            return;
        }
        final int token=++generation;
        imageGeneration++;
        host.taskImages.cancelPending();
        loading=false;
        removing=true;
        removingTask=entry.taskId;
        host.taskCommands.execute(()->{
            if(generation!=token||Thread.currentThread().isInterrupted())return;
            try{
                TaskBridgeClient.task("remove",entry.taskId);
                host.handler.post(()->{
                    if(generation!=token||host.isDestroyed())return;
                    removalAnimation=ValueAnimator.ofFloat(dragY,-900);
                    removalAnimation.setDuration(Math.round(220/UiMotion.speed(host.home)));
                    removalAnimation.setInterpolator(new android.view.animation.AccelerateInterpolator());
                    removalAnimation.addUpdateListener(a->{
                        dragY=(float)a.getAnimatedValue();
                        host.home.invalidate();
                    });
                    removalAnimation.addListener(new android.animation.AnimatorListenerAdapter(){
                        @Override public void onAnimationEnd(android.animation.Animator a){
                            if(generation!=token||host.isDestroyed())return;
                            for(Iterator<Entry> it=entries.iterator();it.hasNext();)if(it.next().taskId==entry.taskId)it.remove();
                            selected=Math.max(0,Math.min(selected,count()-1));
                            position=selected;
                            if(animation!=null)animation.snap(selected);
                            dragY=0;
                            removing=false;
                            removingTask=-1;
                            describe();
                            host.home.invalidate();
                            host.toast("已清除任务");
                            loadVisibleImages();
                        }
                    });
                    removalAnimation.start();
                });
            }catch(Exception error){
                host.handler.post(()->{
                    if(generation!=token||host.isDestroyed())return;
                    removing=false;
                    removingTask=-1;
                    dragY=0;
                    host.home.invalidate();
                    host.toast("系统未允许清除此任务，已保留卡片");
                });
            }
        });
    }
    boolean key(int code,KeyEvent event){
        if(!visible)return false;
        if(closing)return true;
        if(event.getAction()==KeyEvent.ACTION_DOWN){
            if(code==KeyEvent.KEYCODE_DPAD_LEFT)move(-1);
            else if(code==KeyEvent.KEYCODE_DPAD_RIGHT)move(1);
            else if(event.getRepeatCount()==0){
                if(HomeView.isConfirmKey(code)){
                    confirmDown=true;
                    event.startTracking();
                }else if(code==KeyEvent.KEYCODE_BACK)dismiss();
                else if(code==KeyEvent.KEYCODE_MENU)settings();
                else if(code==KeyEvent.KEYCODE_DPAD_UP)remove();
            }
        }else if(event.getAction()==KeyEvent.ACTION_UP&&HomeView.isConfirmKey(code)){
            boolean tracked=confirmDown;
            confirmDown=false;
            if(tracked&&!event.isCanceled())open();
        }
        return true;
    }
    void touch(int action,float x,float y){
        if(removing||closing)return;
        if(action==MotionEvent.ACTION_DOWN){
            touchX=x;
            touchY=y;
            dragging=x>580&&x<1340&&y>230&&y<850;
            dragY=0;
            return;
        }
        if(action==MotionEvent.ACTION_CANCEL){
            dragging=false;
            dragY=0;
            host.home.invalidate();
            return;
        }
        if(action==MotionEvent.ACTION_MOVE){
            if(dragging){
                dragY=Math.min(0,y-touchY);
                host.home.invalidate();
            }
            return;
        }
        if(action!=MotionEvent.ACTION_UP)return;
        float dx=x-touchX,dy=y-touchY;
        boolean swipe=dragging&&dy<-110&&-dy>Math.abs(dx)*1.2f;
        dragging=false;
        if(swipe){
            remove();
            return;
        }
        dragY=0;
        host.home.invalidate();
        if(Math.abs(dx)>110&&Math.abs(dx)>Math.abs(dy)){
            move(dx<0?1:-1);
            return;
        }
        if(Math.abs(dx)>35||Math.abs(dy)>35)return;
        if(y<200){
            dismiss();
            return;
        }
        if(x<650)move(-1);
        else if(x>1270)move(1);
        else open();
    }
    private void color(int color){
        paint.setColor((color&0x00FFFFFF)|(Math.round(Color.alpha(color)*drawAlpha)<<24));
    }
    void draw(Canvas c,boolean preview){
        draw(c,preview,1f);
    }
    void draw(Canvas c,boolean preview,float previewOpacity){
        float alpha=preview?Math.max(0f,Math.min(1f,previewOpacity)):backdrop;
        drawAlpha=1;
        paint.setShader(null);
        color(Color.argb(Math.round(value("dim",65)*2.55f*alpha),0,0,0));
        c.drawRect(0,0,1920,1080,paint);
        drawAlpha=alpha;
        text(c,"最近任务",112,120,46,bold,0xFFF5F7FA,Paint.Align.LEFT);
        text(c,"系统任务 · 返回上次停留的页面",112,168,24,normal,0xBBDCE3EC,Paint.Align.LEFT);
        if(entries.isEmpty()){
            text(c,loading?"正在读取系统任务…":bridgeConnected?"暂无可显示任务":"需要连接系统任务服务",960,485,32,normal,0xFFD8E1EA,Paint.Align.CENTER);
            String sub=(preview&&!loading&&!bridgeConnected)?"任务服务未连接 · 请在「遥控器与多任务 → 立即打开最近任务」中一键启动":bridgeStatus;
            text(c,sub,960,545,23,normal,0xBBC7D5E4,Paint.Align.CENTER);
        }
        else{
            drawOrder.clear();
            for(int i=0;i<count();i++)if(Math.abs(i-position)<4)drawOrder.add(i);
            Collections.sort(drawOrder,(a,b)->Float.compare(Math.abs(b-position),Math.abs(a-position)));
            for(int i:drawOrder)card(c,entries.get(i),i-position,preview);
        }
        if(!preview){
            text(c,"左右切换  ·  确定返回任务  ·  "+(!entries.isEmpty()&&entries.get(selected).removable?"上滑 / 上键清除":(entries.isEmpty()?"确定查看恢复选项":"此任务暂不支持清除"))+"  ·  菜单键自定义  ·  返回桌面",
                    960,976,25,normal,0xFFE2E8EF,Paint.Align.CENTER);
            text(c,"Marco TV  ·  Pilipala",1808,1030,19,normal,0x99DCE3EC,Paint.Align.RIGHT);
        }
    }
    private void card(Canvas c,Entry e,float offset,boolean preview){
        float progress=preview?1:reveal;
        float abs=Math.abs(offset),size=value("size",100)/100f,zoom=size*(1-Math.min(.28f,abs*.10f))*(.78f+.22f*progress);
        float cx=960+offset*value("spacing",210)*size*(.12f+.88f*progress),cy=555+Math.min(42,abs*15)*size+165*size*(1-progress),w=570*zoom,h=550*zoom;
        int save=c.save();
        if(e.taskId==removingTask||(dragging&&abs<.5f))c.translate(0,dragY);
        c.rotate(Math.max(-1,Math.min(1,offset))*value("tilt",7)*progress,cx,cy);
        float radius=value("radius",36)*zoom;
        rect.set(cx-w/2+10,cy-h/2+16,cx+w/2+10,cy+h/2+16);
        color(0x66000000);
        c.drawRoundRect(rect,radius,radius,paint);
        rect.set(cx-w/2,cy-h/2,cx+w/2,cy+h/2);
        color(Color.WHITE);
        gradientMatrix.setScale(1,h);
        gradientMatrix.postTranslate(cx,cy-h/2);
        cardGradient.setLocalMatrix(gradientMatrix);
        paint.setShader(cardGradient);
        c.drawRoundRect(rect,radius,radius,paint);
        paint.setShader(null);
        if(abs<.5f){
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(3);
            color(0xDDE0EDFA);
            c.drawRoundRect(rect,radius,radius,paint);
            paint.setStyle(Paint.Style.FILL);
        }
        color(Color.WHITE);
        paint.setAlpha(Math.round(255*drawAlpha));
        frame.set(cx-w/2+20*zoom,cy-h/2+20*zoom,cx+w/2-20*zoom,cy+72*zoom);
        Bitmap visual=e.snapshot!=null?e.snapshot:e.artwork;
        // Draw the curved image boundary with Paint antialiasing. Hardware clipPath
        // can leave stair-stepped edges on older TV GPUs, especially after rotation.
        if(visual!=null){
            if(e.artworkShader==null)e.artworkShader=new BitmapShader(visual,Shader.TileMode.CLAMP,Shader.TileMode.CLAMP);
            float ratio=Math.min(frame.width()/visual.getWidth(),frame.height()/visual.getHeight());
            e.artworkMatrix.setScale(ratio,ratio);
            e.artworkMatrix.postTranslate(frame.centerX()-visual.getWidth()*ratio/2,frame.centerY()-visual.getHeight()*ratio/2);
            e.artworkShader.setLocalMatrix(e.artworkMatrix);
            color(Color.WHITE);
            paint.setShader(e.artworkShader);
        }else color(e.background);
        float imageRadius=Math.max(8,radius-12*zoom);
        c.drawRoundRect(frame,imageRadius,imageRadius,paint);
        paint.setShader(null);
        text(c,fit(e.name,w-64*zoom,34*zoom),cx,cy+140*zoom,34*zoom,bold,0xFFF4F7FA,Paint.Align.CENTER);
        text(c,e.snapshot==null?"应用 Logo · 确定返回任务":"确定返回此任务",cx,cy+190*zoom,21*zoom,normal,0xFFCED8E4,Paint.Align.CENTER);
        c.restoreToCount(save);
    }
    private String fit(String s,float width,float size){
        paint.setTypeface(bold);
        paint.setTextSize(size);
        if(paint.measureText(s)<=width)return s;
        int end=s.length();
        while(end>0&&paint.measureText(s.substring(0,end)+"…")>width)end=s.offsetByCodePoints(end,-1);
        return s.substring(0,end)+"…";
    }
    private void text(Canvas c,String s,float x,float y,float size,Typeface face,int color,Paint.Align align){
        paint.setShader(null);
        color(color);
        paint.setTypeface(face);
        paint.setTextSize(size);
        paint.setTextAlign(align);
        c.drawText(s,x,y,paint);
    }
    void recovery(){
        host.showDialog(new TvDialog.Builder(host).setPageId("task_recovery").setTitle("最近任务连接")
                .setMessage("完整任务列表需要系统任务服务。电视重启、应用更新或系统清理后，服务可能断开；这不代表没有后台任务。\n\n本机已开启网络调试（5555 端口）时，可直接选择「本机一键启动任务服务」；也可使用电脑启动工具后重新检测。")
                .setItems(new String[]{"本机一键启动任务服务","重新检测连接","打开系统最近任务","Home 按键兼容设置","查看状态中心"},(d,w)->{
            if(w==0)reconnectBridge();
            else if(w==1){
                host.exitMenus();
                load();
            }
            else if(w==2){
                if(HomeKeyService.openSystemRecents()){
                    close();
                    host.exitMenus();
                }else host.toast("系统未提供此入口，请检查无障碍服务或使用原厂 Home 按键模式");
            }
            else if(w==3)SystemIntegration.homeGestures(host,host::showDialog);
            else host.health.status();
        }).setNegativeButton("返回",null).create());
    }
    void reconnectBridge(){
        final boolean[] cancelled={false};
        final LocalAdbWire[] activeWire={null};
        TvDialog progress=new TvDialog.Builder(host).setPageId("task_bridge_reconnect").setTitle("正在启动任务服务")
                .setMessage("正在通过本机调试接口（127.0.0.1:5555）启动任务辅助服务。\n若电视弹出调试授权提示，请用遥控器选择允许。")
                .setNegativeButton("取消",null).create();
        progress.onLeave(()->{
            cancelled[0]=true;
            if(activeWire[0]!=null)activeWire[0].close();
        });
        host.showDialog(progress);
        host.taskCommands.execute(()->{
            String failure=null;
            String successToast="任务辅助服务已连接";
            try(LocalAdbWire wire=new LocalAdbWire()){
                activeWire[0]=wire;
                java.io.File folder=new java.io.File(host.getNoBackupFilesDir(),"home-setup");
                if(!folder.isDirectory()&&!folder.mkdirs())throw new java.io.IOException("无法读取本机调试密钥目录");
                wire.connect("127.0.0.1",5555,LocalAdbWire.key(folder),msg->{});
                if(cancelled[0])return;
                HomeShellSetup shell=new HomeShellSetup(wire::shell,android.os.Process.myUid()/100000);
                shell.authenticate();
                AotCompiler.markLocalAdbAuthorized(host);
                HomeShellSetup.ProcessListStatus psStatus=shell.startTaskBridge(host.getApplicationInfo().sourceDir,android.os.Process.myUid());
                boolean connected=false;
                for(int i=0;i<35&&!cancelled[0];i++){
                    Thread.sleep(200);
                    try{
                        if(TaskBridgeClient.configure(host).optBoolean("ok",false)){
                            connected=true;
                            break;
                        }
                    }catch(Exception waiting){}
                }
                if(!connected){
                    failure=psStatus==HomeShellSetup.ProcessListStatus.UNVERIFIABLE
                            ?"无法验证进程列表，且服务握手尚未响应。请稍后选择「重新检测连接」或在状态中心确认实际状态。"
                            :"启动命令已发送，但服务握手尚未响应。请稍后选择「重新检测连接」查看。";
                }else{
                    if(psStatus==HomeShellSetup.ProcessListStatus.UNVERIFIABLE)successToast="任务辅助服务已连接（进程列表无法验证，握手已确认）";
                    Diagnostics.event("TASK_BRIDGE_LOCAL_STARTED");
                }
            }catch(Exception e){
                failure="未能通过本机调试启动任务服务（"+(e.getMessage()==null?e.getClass().getSimpleName():e.getMessage())+"）。\n请确认电视已开启网络调试（5555 端口），或使用电脑启动工具。";
                Diagnostics.event("TASK_BRIDGE_LOCAL_START_FAILED");
            }finally{
                activeWire[0]=null;
            }
            if(failure==null&&!cancelled[0])AotCompiler.triggerAsync(host);
            final String err=failure,okToast=successToast;
            host.handler.post(()->{
                if(cancelled[0]||host.isDestroyed()||!host.isPage("task_bridge_reconnect"))return;
                if(err==null){
                    host.exitMenus();
                    host.toast(okToast);
                    load();
                }else{
                    host.dialogs.replace(progress,new TvDialog.Builder(host).setPageId("task_bridge_reconnect_result")
                            .setTitle("任务服务尚未连接").setMessage(err)
                            .setItems(new String[]{"重试本机启动","重新检测连接","返回恢复选项"},(d,w)->{
                                if(w==0)reconnectBridge();
                                else if(w==1){host.exitMenus();load();}
                                else recovery();
                            }).setNegativeButton("返回",null).create());
                }
            });
        });
    }
    void settings(){
        host.showDialog(new TvDialog.Builder(host).setPageId("recents").setTitle("最近任务")
                .setOrder("recents","enabled","open","style","double","status")
                .setMessage("双击功能："+(enabled()?"已开启":"未开启")+"。需要默认桌面或 Home 兼容，以及已启动的任务辅助服务。上滑或上键清除所选任务，未保存的页面可能丢失。唤醒恢复请到系统与启动设置。")
                .setItems(new String[]{enabled()?"关闭双击 Home":"开启双击 Home","立即打开最近任务","任务卡片与动画","Home 按键设置","状态中心"},(d,w)->{
            switch(w){
                case 0:
                    host.preferences.edit().putBoolean("recent_enabled",!enabled()).apply();
                    settings();
                    break;
                case 1:
                    show();
                    break;
                case 2:
                    styleSettings();
                    break;
                case 3:
                    SystemIntegration.homeGestures(host,host::showDialog);
                    break;
                case 4:
                    host.health.status();
                    break;
            }
        }).setNegativeButton("返回",null).create());
    }
    void styleSettings(){
        host.navigator.personalization("recent");
    }
    private void slider(String title,String key,int min,int max,int fallback,String unit){
        host.navigator.slider(title,"recent_"+key,min,max,fallback,unit);
    }
}
