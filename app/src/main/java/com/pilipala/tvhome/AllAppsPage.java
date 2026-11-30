// Copyright (C) 2026 Pilipala
// SPDX-License-Identifier: GPL-3.0-only
package com.pilipala.tvhome;

import android.content.pm.ApplicationInfo;
import android.graphics.*;
import android.graphics.drawable.StateListDrawable;
import android.util.TypedValue;
import android.view.*;
import android.widget.*;
import java.util.ArrayList;
import java.util.List;

/** Wallpaper-backed full screen drawer. Only wallpaper pixels inside the sheet are blurred. */
final class AllAppsPage extends LinearLayout {
    static final int COLUMNS=5;
    final MainActivity host;
    final GridLayout grid;
    private final TextView count, status;
    private final FrameLayout viewport;
    private final MotionScrollView scroll;
    private final TextView filterButton;
    private static final String[] FILTERS={"全部","可卸载","已隐藏","系统应用"};
    private List<AllAppsDrawer.Entry> catalog;
    private int filter;
    private boolean dirty;
    private String managedId;
    private int managedIndex;
    private final float unit;
    private final Paint paint=new Paint(Paint.ANTI_ALIAS_FLAG|Paint.FILTER_BITMAP_FLAG);
    private final RectF image=new RectF(),glass=new RectF();
    private final Path mask=new Path();
    private LinearGradient glaze;
    private int px(float value){return Math.round(unit*value);}

    AllAppsPage(MainActivity host){
        super(host);
        this.host=host;
        android.util.DisplayMetrics dm=getResources().getDisplayMetrics();
        unit=Math.min(dm.widthPixels/1920f,dm.heightPixels/1080f);
        setOrientation(VERTICAL);
        setDescendantFocusability(FOCUS_AFTER_DESCENDANTS);
        setWillNotDraw(false);
        setPadding(px(82),px(40),px(82),px(28));

        LinearLayout header=new LinearLayout(host);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(px(16),0,px(16),0);
        TextView title=text("全部应用",54,0xFFFFFFFF);
        title.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        title.setShadowLayer(px(5),0,px(2),0x98000000);
        header.addView(title,new LayoutParams(0,-2,1));
        count=text("",24,0xFFEDF2F6);
        count.setShadowLayer(px(4),0,px(1),0xCC000000);
        header.addView(count);
        addView(header,new LayoutParams(-1,px(98)));

        viewport=new FrameLayout(host);
        LayoutParams shelf=new LayoutParams(-1,0,1);
        shelf.topMargin=px(16);
        addView(viewport,shelf);
        scroll=new MotionScrollView(host,Tile.ROW_HZ,false);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFocusable(false);
        scroll.setOverScrollMode(OVER_SCROLL_NEVER);
        viewport.addView(scroll,new FrameLayout.LayoutParams(-1,-1));
        grid=new GridLayout(host){
            @Override protected void onMeasure(int widthSpec,int heightSpec){
                int usable=MeasureSpec.getSize(widthSpec)-getPaddingLeft()-getPaddingRight();
                for(int i=0;i<getChildCount();i++){
                    int col=i%COLUMNS;
                    // Preserve five equal slots even when the entire catalog fits in a partial row.
                    getChildAt(i).getLayoutParams().width=usable*(col+1)/COLUMNS-usable*col/COLUMNS;
                }
                super.onMeasure(widthSpec,heightSpec);
            }
        };
        grid.setColumnCount(COLUMNS);
        grid.setClipChildren(false);
        grid.setClipToPadding(false);
        grid.setFocusable(false);
        grid.setPadding(px(29),px(16),px(29),px(8));
        scroll.addView(grid,new ScrollView.LayoutParams(-1,-2));
        status=text("正在读取应用…",30,0xFFE6ECF1);
        status.setGravity(Gravity.CENTER);
        viewport.addView(status,new FrameLayout.LayoutParams(-1,-1));

        LinearLayout footer=new LinearLayout(host);
        footer.setGravity(Gravity.CENTER_VERTICAL);
        footer.setPadding(px(16),0,px(8),0);
        TextView help=text("确定打开   ·   长按管理",23,0xFFE6EDF2);
        help.setShadowLayer(px(4),0,px(2),0xC0000000);
        footer.addView(help,new LayoutParams(0,-2,1));
        filterButton=action(footer,"筛选 · "+FILTERS[0],this::showFilters);
        action(footer,"查找其他入口",()->host.library.show());
        action(footer,"返回",()->host.panelWindow().onBackPressed());
        addView(footer,new LayoutParams(-1,px(84)));
    }

    private TextView text(String value,int size,int color){
        TextView v=new TextView(host);
        v.setText(value);v.setTextColor(color);
        v.setTextSize(TypedValue.COMPLEX_UNIT_PX,px(size));
        v.setIncludeFontPadding(false);
        return v;
    }

    private TextView action(LinearLayout row,String label,Runnable callback){
        TextView button=text(label,22,0xFFFFFFFF);
        button.setGravity(Gravity.CENTER);
        button.setPadding(px(24),0,px(24),0);
        button.setId(View.generateViewId());
        button.setFocusable(true);
        button.setOnClickListener(v->callback.run());
        StateListDrawable states=new StateListDrawable();
        states.addState(new int[]{android.R.attr.state_focused},TvDialog.background(0xFF446576,px(27)));
        states.addState(new int[]{},TvDialog.background(0x700D1721,px(27)));
        button.setBackground(states);
        LayoutParams lp=new LayoutParams(-2,px(52));lp.leftMargin=px(14);
        row.addView(button,lp);
        return button;
    }

    void syncFocusedCard(){
        View current=grid.findFocus();
        if(current instanceof DrawerCard)((DrawerCard)current).applyMotion();
    }

    void failed(){
        if(catalog==null)status.setText("应用读取失败，请返回后重新打开。");
    }

    private void showFilters(){
        host.showDialog(new TvDialog.Builder(host).setPageId("all_apps_filter").setTitle("筛选应用")
                .setSingleChoiceItems(FILTERS,filter,(d,index)->{
                    filter=index;
                    managedId=null;
                    managedIndex=0;
                    dirty=true;
                    host.dialogs.popTo("all_apps");
                }).setNegativeButton("返回",null).create());
    }

    void loaded(List<AllAppsDrawer.Entry> entries){
        catalog=entries;
        dirty=true;
        refreshManagement();
    }

    void managementChanged(){
        dirty=true;
    }

    void refreshManagement(){
        if(catalog==null||!host.isPage("all_apps"))return;
        if(!dirty){
            managedId=null;
            managedIndex=0;
            return;
        }
        dirty=false;
        View focused=findFocus();
        String target=managedId;
        int index=managedIndex;
        if(focused instanceof DrawerCard){
            target=(String)focused.getTag();
            index=grid.indexOfChild(focused);
        }
        managedId=null;
        managedIndex=0;
        List<AllAppsDrawer.Entry> entries=new ArrayList<>();
        for(AllAppsDrawer.Entry entry:catalog){
            boolean system=(entry.flags&ApplicationInfo.FLAG_SYSTEM)!=0;
            if(filter==1 && system && (entry.flags&ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)==0)continue;
            if(filter==2 && !host.cards.contains("hidden",entry.id))continue;
            if(filter==3 && !system)continue;
            entries.add(entry);
        }
        boolean focusGrid=focused==null||focused==filterButton||focused instanceof DrawerCard||target!=null;
        grid.removeAllViews();
        filterButton.setText("筛选 · "+FILTERS[filter]);
        count.setText(entries.size()+" 个应用");
        if(entries.isEmpty()){
            status.setVisibility(VISIBLE);
            status.setText(filter==0?"没有可启动的应用，可选择「查找其他入口」。":"没有符合此筛选条件的应用");
            if(focusGrid)filterButton.requestFocus();
            return;
        }
        status.setVisibility(GONE);
        int[] ids=new int[entries.size()];
        for(int i=0;i<ids.length;i++)ids[i]=View.generateViewId();
        for(int i=0;i<ids.length;i++){
            AllAppsDrawer.Entry entry=entries.get(i);
            DrawerCard cell=new DrawerCard(host,entry,unit);
            cell.setId(ids[i]);
            GridLayout.LayoutParams lp=new GridLayout.LayoutParams(GridLayout.spec(i/COLUMNS),GridLayout.spec(i%COLUMNS));
            lp.height=LayoutParams.WRAP_CONTENT;
            grid.addView(cell,lp);
            int row=i/COLUMNS, col=i%COLUMNS;
            cell.setNextFocusLeftId(col>0?ids[i-1]:ids[i]);
            cell.setNextFocusRightId(col<COLUMNS-1&&i+1<ids.length?ids[i+1]:ids[i]);
            cell.setNextFocusUpId(row>0?ids[i-COLUMNS]:ids[i]);
            int nextRow=(row+1)*COLUMNS;
            cell.setNextFocusDownId(nextRow<ids.length?ids[Math.min(i+COLUMNS,ids.length-1)]:filterButton.getId());
            cell.setOnClickListener(v->{
                Tile tile=new Tile();tile.id=entry.id;tile.label=entry.label;tile.intent=entry.intent;
                host.launch(tile);
            });
            cell.setOnLongClickListener(v->{
                managedId=entry.id;
                managedIndex=grid.indexOfChild(v);
                host.navigator.managePackage(entry.id,entry.label,entry.intent);
                return true;
            });
        }
        if(focusGrid){
            View match=target==null?null:grid.findViewWithTag(target);
            View next=match!=null?match:grid.getChildAt(Math.min(index,entries.size()-1));
            if(isShown()&&next.requestFocus())host.dialogs.active().rememberFocus();
        }
    }

    @Override protected void onLayout(boolean changed,int l,int t,int r,int b){
        super.onLayout(changed,l,t,r,b);
        glass.set(viewport.getLeft(),viewport.getTop(),viewport.getRight(),viewport.getBottom());
        mask.reset();mask.addRoundRect(glass,px(48),px(48),Path.Direction.CW);
        glaze=new LinearGradient(glass.left,glass.top,glass.right,glass.bottom,
                new int[]{0x42FFFFFF,0x22C9D9E8,0x460F1F31},null,Shader.TileMode.CLAMP);
    }

    @Override protected void onDraw(Canvas c){
        super.onDraw(c);
        int w=getWidth(),h=getHeight();
        Bitmap wall=host.home.wallpaper;
        c.drawColor(0xFF172431);
        if(wall!=null&&!wall.isRecycled()){
            float fit=Math.max(w/(float)wall.getWidth(),h/(float)wall.getHeight());
            float x=(w-wall.getWidth()*fit)/2,y=(h-wall.getHeight()*fit)/2;
            image.set(x,y,w-x,h-y);
            paint.setColor(Color.WHITE);c.drawBitmap(wall,null,image,paint);
        }
        c.drawColor(0x38080E18);
        host.home.overviewRenderer.drawGlassMask(c,mask,w,h);
        paint.setColor(Color.WHITE);
        paint.setShader(glaze);c.drawPath(mask,paint);paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);paint.setStrokeWidth(Math.max(1f,unit*1.5f));
        paint.setColor(0x68F2F9FF);c.drawPath(mask,paint);paint.setStyle(Paint.Style.FILL);
    }
}
