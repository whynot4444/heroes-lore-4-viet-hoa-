package vn.viethoa.hl4;

import android.app.Activity;
import android.app.ActivityManager;
import android.app.ActivityOptions;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.hardware.display.DisplayManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Display;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;

/** Bản đồ khu vực trên màn hình còn lại của máy hai màn hình. Chạm để ẩn/hiện bản đồ. */
public class SecondMap extends Activity {
    private static final Handler ui = new Handler(Looper.getMainLooper());
    private static Activity game;                 // màn game đang hiện, null khi game bị ẩn
    private static long lastLaunch, lastRefocus;
    private static SecondMap current;
    private static int misplaced;                 // số lần bị mở đè lên màn hình của game
    private static volatile MapPeek data;
    private static boolean shown = true;
    private MapView view;

    /** Từ luồng game: bản đồ mới, null là chưa vào khu nào. */
    static void publish(MapPeek p) {
        data = p;
        SecondMap a = current;
        if (a != null && a.view != null) a.view.postInvalidate();
    }
    static boolean showing() { return current != null; }

    static void gameVisible(Activity a) { game = a; refresh(); }
    static void gameHidden(Activity a) { if (game == a) game = null; refresh(); }
    static void changed() { misplaced = 0; refresh(); }

    @SuppressWarnings("deprecation")
    private static int displayId(Activity a) { return a.getWindowManager().getDefaultDisplay().getDisplayId(); }

    static Display other(Activity game) {
        DisplayManager dm = (DisplayManager) game.getSystemService(Context.DISPLAY_SERVICE);
        if (dm == null) return null;
        int me = displayId(game);
        Display first = null;
        for (Display d : dm.getDisplays()) {
            if (d.getDisplayId() == me || !d.isValid() || (d.getFlags() & Display.FLAG_PRIVATE) != 0) continue;
            if (d.getState() == Display.STATE_OFF) continue;
            if (d.getDisplayId() == Display.DEFAULT_DISPLAY) return d;
            if (first == null) first = d;
        }
        return first;
    }

    private static final Runnable again = new Runnable() { public void run() { refresh(); } };

    private static void refresh() {
        ui.removeCallbacks(again);
        if (!Prefs.map || game == null) {
            SecondMap open = current;
            current = null;
            if (open != null) open.finish();
            return;
        }
        if (current != null || Build.VERSION.SDK_INT < 26 || misplaced >= 3) return;
        long now = SystemClock.uptimeMillis();
        if (now - lastLaunch < 1500) { ui.postDelayed(again, 1500 - (now - lastLaunch)); return; }
        Display target = other(game);
        if (target == null) return;
        lastLaunch = now;
        try {
            Intent i = new Intent(game, SecondMap.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_NO_ANIMATION);
            game.startActivity(i, ActivityOptions.makeBasic().setLaunchDisplayId(target.getDisplayId()).toBundle());
        } catch (Exception e) { Log.e("HL4", "Khong mo duoc ban do tren man hinh phu", e); }
    }

    /** Máy một màn hình, hoặc màn hình phụ vừa bị rút: Android có thể đặt màn này đè lên game. Khi đó tự đóng. */
    private boolean onGameDisplay() {
        if (game == null || displayId(this) != displayId(game)) return false;
        if (current == this) current = null;
        finish();
        misplaced = other(game) == null ? 3 : misplaced + 1;
        if (misplaced < 3) ui.postDelayed(again, 1600);
        return true;
    }

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (game == null || !Prefs.map) { finish(); return; }   // hệ thống tự mở lại khi không có game
        if (onGameDisplay()) return;
        current = this;
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        view = new MapView(this);
        setContentView(view);
        immersive();
    }
    @Override protected void onResume() { super.onResume(); onGameDisplay(); }
    @Override public void onConfigurationChanged(android.content.res.Configuration c) { super.onConfigurationChanged(c); onGameDisplay(); }
    @Override protected void onDestroy() { if (current == this) current = null; super.onDestroy(); }

    @SuppressWarnings("deprecation")
    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION);
    }
    @Override public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on && !isFinishing() && !onGameDisplay()) { immersive(); refocus(); }
    }

    /** Trả focus cho game để tay cầm luôn điều khiển game. */
    private void refocus() {
        Activity g = game;
        long now = SystemClock.uptimeMillis();
        if (g == null || g.isFinishing() || now - lastRefocus < 300) return;
        lastRefocus = now;
        try { ((ActivityManager) getSystemService(ACTIVITY_SERVICE)).moveTaskToFront(g.getTaskId(), 0); }
        catch (Exception e) { Log.w("HL4", "refocus", e); }
    }
    // Phím và cần analog lỡ tới màn này được chuyển nguyên sang game.
    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        refocus();
        return game != null ? game.dispatchKeyEvent(e) : super.dispatchKeyEvent(e);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        refocus();
        return game != null ? game.dispatchGenericMotionEvent(e) : super.dispatchGenericMotionEvent(e);
    }

    private static final class MapView extends View {
        private static final int BACK = 0xff0b0f18, SOFT = 0xff8494ac;
        private static final int[] TINT = {0xff188c5a, 0xffffbe46, 0xff5acdff, 0xfff05454, 0xff62f07a};
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG), pixel = new Paint(), smooth = new Paint(Paint.FILTER_BITMAP_FLAG);
        private final Bitmap tyr, lurein;
        private Bitmap ground;
        private byte[] drawn;
        private final Rect used = new Rect();

        MapView(Context c) {
            super(c);
            setBackgroundColor(BACK);
            pixel.setFilterBitmap(false);
            tyr = BitmapFactory.decodeResource(getResources(), id(c, "mat_tyr"));
            lurein = BitmapFactory.decodeResource(getResources(), id(c, "mat_lurein"));
            try { paint.setTypeface(Typeface.createFromAsset(c.getAssets(), "chu.ttf")); } catch (Exception ignored) { }
        }
        private static int id(Context c, String n) { return c.getResources().getIdentifier(n, "drawable", c.getPackageName()); }

        @Override public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP) { shown = !shown; invalidate(); }
            return true;
        }

        private void center(Canvas c, String s, float y, float size, int color) {
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(size);
            float room = getWidth() * 0.94f, w = paint.measureText(s);
            if (w > room) paint.setTextSize(size * room / w);
            paint.setColor(color);
            c.drawText(s, getWidth() / 2f, y, paint);
        }

        private void prepare(MapPeek p) {
            if (ground != null && drawn != null && ground.getWidth() == p.w && ground.getHeight() == p.h && java.util.Arrays.equals(drawn, p.cells)) return;
            int[] px = new int[p.w * p.h];
            int x0 = p.w, y0 = p.h, x1 = -1, y1 = -1;
            for (int i = 0; i < px.length; i++) {
                int v = p.cells[i];
                px[i] = v == 1 ? 0xff34445e : v == 2 ? 0xffa8bad6 : 0;
                if (v == 0) continue;
                int x = i % p.w, y = i / p.w;
                x0 = Math.min(x0, x); x1 = Math.max(x1, x); y0 = Math.min(y0, y); y1 = Math.max(y1, y);
            }
            ground = Bitmap.createBitmap(px, p.w, p.h, Bitmap.Config.ARGB_8888);
            drawn = p.cells;
            used.set(x0, y0, x1 + 1, y1 + 1);          // chỉ lấy phần có lối đi để bản đồ to nhất có thể
        }

        @Override protected void onDraw(Canvas c) {
            MapPeek p = data;
            float unit = Math.min(getWidth(), getHeight()) / 100f;
            if (!shown) { center(c, "Chạm để hiện bản đồ", getHeight() / 2f, unit * 5, 0xff465266); return; }
            if (p == null) { center(c, "Chưa có bản đồ ở đây", getHeight() / 2f, unit * 5, SOFT); return; }
            prepare(p);
            float top = unit * 11, bottom = getHeight() - unit * 9, side = unit * 4;
            float scale = Math.min((getWidth() - side * 2) / used.width(), (bottom - top) / used.height());
            float left = (getWidth() - used.width() * scale) / 2, up = top + (bottom - top - used.height() * scale) / 2;
            c.drawBitmap(ground, used, new RectF(left, up, left + used.width() * scale, up + used.height() * scale), pixel);
            float r = Math.max(unit * 1.1f, scale * 0.6f);
            for (int pass = 0; pass < 2; pass++) for (int i = 0; i + 2 < p.marks.length; i += 3) {
                int kind = p.marks[i];
                if ((kind == 0 || kind == 4) != (pass == 1)) continue;   // nhân vật luôn nằm trên các chấm khác
                float x = left + (p.marks[i + 1] / 16f - used.left) * scale, y = up + (p.marks[i + 2] / 16f - used.top) * scale;
                paint.setColor(TINT[kind]);
                if (kind == 0) hero(c, p, x, y, unit * 4.2f);
                else if (kind == 4) { paint.setColor(BACK); c.drawCircle(x, y, unit * 2.6f, paint); paint.setColor(TINT[4]); c.drawCircle(x, y, unit * 2.1f, paint); }
                else if (kind == 2) c.drawRect(x - r, y - r, x + r, y + r, paint);
                else c.drawCircle(x, y, kind == 3 ? r * 0.8f : r, paint);
            }
            center(c, p.title, unit * 7.5f, unit * 5, Color.WHITE);
            legend(c, p, unit);
        }

        private void hero(Canvas c, MapPeek p, float x, float y, float r) {
            paint.setColor(BACK);
            c.drawCircle(x, y, r * 1.12f, paint);
            Bitmap b = p.lurein ? lurein : tyr;
            if (b != null) c.drawBitmap(b, null, new RectF(x - r, y - r, x + r, y + r), smooth);
            else { paint.setColor(TINT[0]); c.drawCircle(x, y, r * 0.6f, paint); }
        }

        private void legend(Canvas c, MapPeek p, float unit) {
            String[] names = {p.lurein ? "Lurein" : "Tyr", "NPC", "Lối đi", "Quái", p.mate};
            if (p.mate == null) names = java.util.Arrays.copyOf(names, 4);
            paint.setTextAlign(Paint.Align.LEFT);
            paint.setTextSize(unit * 3.4f);
            float total = 0;
            for (String s : names) total += paint.measureText(s) + unit * 8;
            float x = (getWidth() - total + unit * 4) / 2, y = getHeight() - unit * 3;
            for (int i = 0; i < names.length; i++) {
                if (i == 0) hero(c, p, x, y - unit * 1.2f, unit * 2);
                else { paint.setColor(TINT[i]); c.drawCircle(x, y - unit * 1.2f, unit * 1.1f, paint); }
                paint.setColor(SOFT);
                c.drawText(names[i], x + unit * (i == 0 ? 2.8f : 2.2f), y, paint);
                x += paint.measureText(names[i]) + unit * 8;
            }
        }
    }
}
