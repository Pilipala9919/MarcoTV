# Copyright (C) 2026 Pilipala
# SPDX-License-Identifier: GPL-3.0-only
"""Offline checks for focus-scale anti-clipping guards, Android 6-11 TLS compat, and persistent PhoneManager."""
import subprocess
from build import ROOT, JDK, ANDROID, executable

folder = ROOT / 'build/focus-tls-checks'
folder.mkdir(parents=True, exist_ok=True)

sources = [
    ROOT / 'app/src/main/java/com/pilipala/tvhome/LegacyTlsCompat.java',
    ROOT / 'app/src/main/java/com/pilipala/tvhome/TvFocusGuards.java',
    ROOT / 'scripts/FocusAndTlsChecks.java',
]

subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8',
     '-source', '8', '-target', '8', '-Xlint:-options',
     '-classpath', str(ANDROID), '-d', str(folder), *[str(s) for s in sources]],
    check=True,
)
result = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', f'{folder};{ANDROID}' if ';' in str(ANDROID) or ROOT.drive else f'{folder}:{ANDROID}',
     'com.pilipala.tvhome.FocusAndTlsChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
print(result.stdout, end='')

src_dir = ROOT / 'app/src/main/java/com/pilipala/tvhome'

# Guard 1: Focus-scaling UI containers must NEVER re-enable setClipChildren(true) or setClipToPadding(true).
NO_HARD_CLIP_FILES = [
    'SettingsScreen.java',
    'TvDialog.java',
    'WallpaperCenterDialog.java',
    'AllAppsDrawer.java',
    'AppLockPanel.java',
    'RemoteNoticeManager.java',
    'MotionScrollView.java',
    'ChristmasThanksView.java',
]
for name in NO_HARD_CLIP_FILES:
    content = (src_dir / name).read_text(encoding='utf-8')
    assert 'setClipChildren(true)' not in content, f'{name} must not enable setClipChildren(true)'
    assert 'setClipToPadding(true)' not in content, f'{name} must not enable setClipToPadding(true)'
print('PASS focus_containers_never_enable_hard_clipping')

# Guard 1b: All vertical scroll containers use MotionScrollView with explicit dispatchDraw clipping.
motion_scroll_src = (src_dir / 'MotionScrollView.java').read_text(encoding='utf-8')
assert 'canvas.clipRect(' in motion_scroll_src and 'TvFocusGuards.computeVerticalScrollClipRect(' in motion_scroll_src, \
    'MotionScrollView.dispatchDraw must explicitly clip vertical viewport bounds'
notice_src = (src_dir / 'RemoteNoticeManager.java').read_text(encoding='utf-8')
assert 'new MotionScrollView(' in notice_src and 'TvFocusGuards.configureScrollViewport(' in notice_src, \
    'RemoteNoticeManager must use MotionScrollView with TvFocusGuards.configureScrollViewport'
for java_file in src_dir.glob('*.java'):
    text = java_file.read_text(encoding='utf-8')
    assert 'new ScrollView(' not in text, f'{java_file.name} must not instantiate bare ScrollView'
print('PASS all_scroll_viewports_use_clipped_motion_scroll_view')

# Guard 1c: Real MotionScrollView.dispatchDraw behavioral check against in-memory View/Canvas doubles.
scroll_dir = ROOT / 'build/motion-scroll-checks'
scroll_dir.mkdir(parents=True, exist_ok=True)
scroll_stubs = {
    'android/content/Context.java': 'package android.content; public class Context {}',
    'android/util/DisplayMetrics.java': 'package android.util; public class DisplayMetrics { public float density = 2.0f; }',
    'android/content/res/Resources.java': 'package android.content.res; import android.util.DisplayMetrics; public class Resources { public final DisplayMetrics dm = new DisplayMetrics(); public DisplayMetrics getDisplayMetrics(){ return dm; } }',
    'android/graphics/Rect.java': 'package android.graphics; public class Rect { public int left, top, right, bottom; public Rect(){} public Rect(int l,int t,int r,int b){ set(l,t,r,b); } public void set(int l,int t,int r,int b){ left=l; top=t; right=r; bottom=b; } }',
    'android/graphics/Shader.java': 'package android.graphics; public class Shader { public enum TileMode { CLAMP } }',
    'android/graphics/LinearGradient.java': 'package android.graphics; public class LinearGradient extends Shader { public final float y0, y1; public LinearGradient(float x0,float y0,float x1,float y1,int c0,int c1,TileMode tm){ this.y0=y0; this.y1=y1; } }',
    'android/graphics/Paint.java': 'package android.graphics; public class Paint { public Shader shader; public int alpha = 255; public void setShader(Shader s){ shader = s; } public void setAlpha(int a){ alpha = a; } }',
    'android/graphics/Canvas.java': '''package android.graphics;
import java.util.*;
public class Canvas {
    public static final class DrawOp {
        public final float l, t, r, b, tx, ty;
        public final int alpha;
        public final boolean clipped;
        public DrawOp(float l,float t,float r,float b,float tx,float ty,int alpha,boolean clipped){
            this.l=l; this.t=t; this.r=r; this.b=b; this.tx=tx; this.ty=ty; this.alpha=alpha; this.clipped=clipped;
        }
    }
    private final List<int[]> clipStack = new ArrayList<>();
    private final List<float[]> transStack = new ArrayList<>();
    public int[] activeClip = null;
    public float tx, ty;
    public int saveCount;
    public final List<DrawOp> drawRects = new ArrayList<>();
    public int save() {
        int token = saveCount + 1;
        saveCount = token;
        clipStack.add(activeClip == null ? null : activeClip.clone());
        transStack.add(new float[]{tx, ty});
        return token;
    }
    public boolean clipRect(int l, int t, int r, int b) {
        activeClip = new int[]{l, t, r, b};
        return true;
    }
    public void translate(float dx, float dy) { tx += dx; ty += dy; }
    public void drawRect(float l, float t, float r, float b, Paint p) {
        drawRects.add(new DrawOp(l, t, r, b, tx, ty, p != null ? p.alpha : 255, activeClip != null));
    }
    public void restoreToCount(int target) {
        while (saveCount >= target && !clipStack.isEmpty()) {
            activeClip = clipStack.remove(clipStack.size() - 1);
            float[] tr = transStack.remove(transStack.size() - 1);
            tx = tr[0]; ty = tr[1];
            saveCount--;
        }
    }
}''',
    'android/view/MotionEvent.java': 'package android.view; public class MotionEvent { public static final int ACTION_DOWN=0; public int getActionMasked(){ return 0; } }',
    'android/view/View.java': '''package android.view;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Canvas;
public class View {
    public static final int OVER_SCROLL_NEVER = 2;
    private final Resources res = new Resources();
    public int width, height, scrollX, scrollY, bottom, padL, padT, padR, padB, overScrollMode;
    public boolean laidOut = true;
    public View(Context c) {}
    public Resources getResources() { return res; }
    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getScrollX() { return scrollX; }
    public int getScrollY() { return scrollY; }
    public int getBottom() { return bottom; }
    public int getPaddingLeft() { return padL; }
    public int getPaddingTop() { return padT; }
    public int getPaddingRight() { return padR; }
    public int getPaddingBottom() { return padB; }
    public void setPadding(int l, int t, int r, int b) { padL=l; padT=t; padR=r; padB=b; }
    public void setOverScrollMode(int m) { overScrollMode = m; }
    public void scrollTo(int x, int y) { scrollX = x; scrollY = y; }
    public boolean isLaidOut() { return laidOut; }
    public void invalidate() {}
    protected void onScrollChanged(int l, int t, int oldl, int oldt) {}
    public boolean onTouchEvent(MotionEvent e) { return false; }
}''',
    'android/view/ViewGroup.java': '''package android.view;
import android.content.Context;
import android.graphics.Canvas;
import java.util.*;
public class ViewGroup extends View {
    public boolean clipChildren = true, clipToPadding = true;
    public final List<View> children = new ArrayList<>();
    public int[] clipObservedInDispatchDraw;
    public boolean throwInDispatchDraw;
    public ViewGroup(Context c) { super(c); }
    public void setClipChildren(boolean v) { clipChildren = v; }
    public void setClipToPadding(boolean v) { clipToPadding = v; }
    public int getChildCount() { return children.size(); }
    public View getChildAt(int i) { return children.get(i); }
    public void addView(View v) { children.add(v); }
    protected void dispatchDraw(Canvas canvas) {
        clipObservedInDispatchDraw = canvas.activeClip == null ? null : canvas.activeClip.clone();
        if (throwInDispatchDraw) throw new RuntimeException("child_draw_boom");
    }
    public void requestChildFocus(View c, View f) {}
    public boolean requestChildRectangleOnScreen(View c, android.graphics.Rect r, boolean imm) { return false; }
}''',
    'android/widget/ScrollView.java': '''package android.widget;
import android.content.Context;
import android.graphics.Rect;
import android.view.ViewGroup;
public class ScrollView extends ViewGroup {
    public ScrollView(Context c) { super(c); }
    public void setSmoothScrollingEnabled(boolean v) {}
    protected int computeScrollDeltaToGetChildRectOnScreen(Rect r) { return 0; }
}''',
    'com/pilipala/tvhome/MotionSpring.java': 'package com.pilipala.tvhome; final class MotionSpring { float value; MotionSpring(float v,float f,float t){ value=v; } }',
    'com/pilipala/tvhome/UiMotion.java': 'package com.pilipala.tvhome; import android.view.View; final class UiMotion { interface Update { void apply(float v); } final MotionSpring spring; UiMotion(View o,float init,float freq,Update u){ spring=new MotionSpring(init,freq,0.001f); } void snap(float v){ spring.value=v; } void to(float v){ spring.value=v; } void cancel(){} }',
    'com/pilipala/tvhome/MotionScrollViewChecks.java': '''package com.pilipala.tvhome;
import android.content.Context;
import android.graphics.Canvas;
import android.view.ViewGroup;
public final class MotionScrollViewChecks {
    private static void check(String name, boolean ok) {
        if (!ok) throw new AssertionError("FAILED: " + name);
        System.out.println("PASS " + name);
    }
    public static void main(String[] args) {
        Context ctx = new Context();
        ViewGroup parent = new ViewGroup(ctx);
        TvFocusGuards.allowFocusOverflow(parent);
        MotionScrollView scroll = new MotionScrollView(ctx);
        ViewGroup content = new ViewGroup(ctx);
        TvFocusGuards.configureScrollViewport(scroll, content, 12, 16);
        scroll.addView(content);
        parent.addView(scroll);
        scroll.width = 992;
        scroll.height = 607;
        content.bottom = 1400;
        check("parent_overflow_and_content_padding_configured",
                !parent.clipChildren && !parent.clipToPadding && !scroll.clipToPadding
                && !content.clipChildren && content.getPaddingTop() == 16 && content.getPaddingBottom() == 16);

        // Scrolled mid-list: children strictly clipped to vertical [240, 847] with +-48px horizontal bleed;
        // clip restored before drawing top/bottom fades inside [0, 992].
        scroll.scrollTo(0, 240);
        Canvas midCanvas = new Canvas();
        scroll.dispatchDraw(midCanvas);
        check("scrolled_dispatch_draw_clips_vertical_and_allows_horizontal_bleed",
                scroll.clipObservedInDispatchDraw != null
                && scroll.clipObservedInDispatchDraw[0] == -48
                && scroll.clipObservedInDispatchDraw[1] == 240
                && scroll.clipObservedInDispatchDraw[2] == 1040
                && scroll.clipObservedInDispatchDraw[3] == 847);
        check("clip_restored_before_edge_fades_and_fades_drawn_within_width",
                midCanvas.activeClip == null && midCanvas.saveCount == 0
                && midCanvas.drawRects.size() == 2
                && !midCanvas.drawRects.get(0).clipped && !midCanvas.drawRects.get(1).clipped
                && midCanvas.drawRects.get(0).l == 0f && midCanvas.drawRects.get(0).r == 992f
                && midCanvas.drawRects.get(0).ty == 240f
                && midCanvas.drawRects.get(1).l == 0f && midCanvas.drawRects.get(1).r == 992f
                && midCanvas.drawRects.get(1).ty == 240f);

        // Top rest (scrollY == 0): topFade skipped, vertical clip [0, 607] fits top-padded focused item.
        scroll.scrollTo(0, 0);
        Canvas topCanvas = new Canvas();
        scroll.dispatchDraw(topCanvas);
        check("top_rest_clips_0_to_h_and_omits_top_fade",
                scroll.clipObservedInDispatchDraw[1] == 0 && scroll.clipObservedInDispatchDraw[3] == 607
                && topCanvas.drawRects.size() == 1 && topCanvas.drawRects.get(0).t > 500f);

        // Bottom rest (scrollY == maxScroll): bottomFade skipped, vertical clip [maxScroll, maxScroll + 607].
        int maxScroll = content.bottom - scroll.height;
        scroll.scrollTo(0, maxScroll);
        Canvas botCanvas = new Canvas();
        scroll.dispatchDraw(botCanvas);
        check("bottom_rest_clips_max_to_end_and_omits_bottom_fade",
                scroll.clipObservedInDispatchDraw[1] == maxScroll
                && scroll.clipObservedInDispatchDraw[3] == maxScroll + 607
                && botCanvas.drawRects.size() == 1 && botCanvas.drawRects.get(0).t == 0f);

        // Exception safety: canvas clip stack still restores if child drawing throws.
        scroll.throwInDispatchDraw = true;
        Canvas errCanvas = new Canvas();
        boolean threw = false;
        try {
            scroll.dispatchDraw(errCanvas);
        } catch (RuntimeException expected) {
            threw = "child_draw_boom".equals(expected.getMessage());
        }
        check("clip_restored_even_when_child_draw_throws",
                threw && errCanvas.activeClip == null && errCanvas.saveCount == 0);
    }
}''',
}
scroll_files = []
for rel, text in scroll_stubs.items():
    p = scroll_dir / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding='utf-8')
    scroll_files.append(p)
scroll_files += [
    src_dir / 'TvFocusGuards.java',
    src_dir / 'MotionScrollView.java',
]
subprocess.run(
    [str(executable(JDK / 'bin', 'javac')), '-encoding', 'UTF-8',
     '-source', '8', '-target', '8', '-Xlint:-options',
     '-d', str(scroll_dir), *[str(s) for s in scroll_files]],
    check=True,
)
scroll_res = subprocess.run(
    [str(executable(JDK / 'bin', 'java')), '-cp', str(scroll_dir), 'com.pilipala.tvhome.MotionScrollViewChecks'],
    check=True, capture_output=True, text=True, timeout=30,
)
print(scroll_res.stdout, end='')

# Guard 2: All HTTPS callers route through LegacyTlsCompat.configure(...) for Android 6-11 root CAs.
HTTPS_CALLERS = [
    'WeatherRepository.java',
    'RemoteNoticeManager.java',
    'BingWallpaperStore.java',
    'OnlineWallpaperStore.java',
    'UpdateManager.java',
    'FeedbackManager.java',
    'PhoneManager.java',
]
for name in HTTPS_CALLERS:
    content = (src_dir / name).read_text(encoding='utf-8')
    assert 'LegacyTlsCompat.configure(' in content, f'{name} must configure LegacyTlsCompat'
print('PASS all_https_callers_use_legacy_tls_compat')

# Guard 3: Marco Connect maintains persistent session (no 15-min idle cutoff) and cleans/restarts port cleanly.
phone_src = (src_dir / 'PhoneManager.java').read_text(encoding='utf-8')
idle_src = (src_dir / 'IdleController.java').read_text(encoding='utf-8')
assert '15 分钟未操作自动关闭' not in phone_src, 'PhoneManager must not auto-close after 15 minutes'
assert 'pairUntil' not in phone_src, 'PhoneManager must not passively expire active QR sessions'
assert 'authority="";' in phone_src.replace(' ', ''), 'PhoneManager.stop() must clear stale authority'
assert 'if(closed||server==null||authority.isEmpty())' in phone_src.replace(' ', ''), 'PhoneManager.qr() must auto-restart stopped server'
assert 'busyForIdle()' in phone_src and 'busyForIdle()' in idle_src, 'Persistent PhoneManager must not block TV idle screensaver when idle'
print('PASS persistent_marco_connect_and_idle_harmony')
