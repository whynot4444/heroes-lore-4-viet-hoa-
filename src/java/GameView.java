package vn.viethoa.hl4;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.Build;
import android.os.SystemClock;
import android.util.SparseIntArray;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;

import java.util.Collections;

/** Khung hình game, chữ nét cao và phím ảo xếp như tay cầm Xbox. */
final class GameView extends View {
    interface Keys { void button(boolean down, int button); }

    // 0..3 là bốn hướng của cần trái
    static final int A = 4, B = 5, X = 6, Y = 7, LB = 8, RB = 9, LT = 10, RT = 11, VIEW = 12, MENU = 13, MAP = 14;
    private static final String[] NAME = {"", "", "", "", "A", "B", "X", "Y", "LB", "RB", "LT", "RT", "", "", ""};
    /** Dòng chữ nhỏ dưới tên nút: lúc chơi và lúc ở menu. */
    private static final String[] PLAY = {"", "", "", "", "Đánh", "Né", "", "", "", "", "", "Đổi hàng", "", "", ""},
            CHOOSE = {"", "", "", "", "OK", "Lùi", "Xem, qua", "", "Trang", "Trang", "Mục", "Mục", "", "", ""};
    private static final int[] TINT = {0, 0, 0, 0, 0xff7ccf4a, 0xfff0605a, 0xff5aa8f5, 0xfff5c542, -1, -1, -1, -1, -1, -1, -1};
    private static final float TEXT = 9.5f, BASE = 8.6f;     // cỡ chữ và đường chân chữ, theo điểm ảnh của game

    private final Keys keys;
    private final Screen screen;
    private final Paint blit = new Paint(Paint.FILTER_BITMAP_FLAG), ui = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.SUBPIXEL_TEXT_FLAG);
    private final RectF[] pads = new RectF[NAME.length];
    private final RectF game = new RectF(), tmp = new RectF();
    private float stickX, stickY, stickR;
    private final Rect src = new Rect();
    private final SparseIntArray fingers = new SparseIntArray();   // ngón tay -> phím
    private int stickFinger = -1;
    private float thumbX, thumbY;
    private long lastTouch = SystemClock.uptimeMillis();
    private boolean touchedKeys;                 // vừa chạm thì hiện lại phím dù có tay cầm
    private float zoom = 1, zoomDir;
    private long zoomAt;
    String error;

    GameView(Context c, Screen s, Keys k) {
        super(c);
        screen = s;
        keys = k;
        for (int i = 0; i < pads.length; i++) pads[i] = new RectF();
        Typeface face;
        try { face = Typeface.createFromAsset(c.getAssets(), "chu.ttf"); } catch (Exception e) { face = Typeface.DEFAULT_BOLD; }
        text.setTypeface(face);
        ui.setTypeface(face);
        setFocusable(true);
        setFocusableInTouchMode(true);
        setKeepScreenOn(true);
    }

    static boolean gamepad() {
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d == null || d.isVirtual()) continue;
            int s = d.getSources();
            if ((s & InputDevice.SOURCE_GAMEPAD) == InputDevice.SOURCE_GAMEPAD
                    || (s & InputDevice.SOURCE_JOYSTICK) == InputDevice.SOURCE_JOYSTICK) return true;
        }
        return false;
    }
    private boolean hasPad = gamepad();
    private volatile boolean playing;
    void setPlaying(boolean on) { playing = on; postInvalidate(); }
    void devicesChanged() { hasPad = gamepad(); layout(); invalidate(); }
    void padUsed() { hasPad = true; if (touchedKeys) { touchedKeys = false; layout(); invalidate(); } }

    private boolean keysShown() { return Prefs.keys == 1 || Prefs.keys == 0 && (!hasPad || touchedKeys); }
    private boolean gearShown() { return keysShown() || SystemClock.uptimeMillis() - lastTouch < 5000; }

    void layout() {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float k = Math.min(w / screen.W, h / screen.H), gw = screen.W * k, gh = screen.H * k;
        boolean landscape = w > h;
        if (Prefs.stretch) game.set(0, 0, w, h);
        else if (landscape || !keysShown()) game.set((w - gw) / 2, (h - gh) / 2, (w + gw) / 2, (h + gh) / 2);
        else game.set((w - gw) / 2, 0, (w + gw) / 2, gh);
        float u = Math.min(w, h) / 100f, edge = 3 * u;
        // cần trái
        stickR = 19 * u;
        stickX = edge + stickR + u;
        stickY = h - edge - stickR - u;
        // cụm A B X Y hình thoi
        float d = 15.5f * u, r = 14 * u, cx = w - edge - r - d / 2, cy = h - edge - r - d / 2;
        cell(A, cx, cy + r, d); cell(B, cx + r, cy, d); cell(X, cx - r, cy, d); cell(Y, cx, cy - r, d);
        // vai: nằm ngay trên mỗi cụm cho vừa tầm ngón cái
        float sw = 18 * u, sh = 9.5f * u, gap = 1.8f * u;
        float ly = stickY - stickR - gap - sh, ry = cy - r - d / 2 - gap - sh;
        pads[LT].set(edge, ly, edge + sw, ly + sh);
        pads[LB].set(edge + sw + gap, ly, edge + 2 * sw + gap, ly + sh);
        pads[RT].set(w - edge - sw, ry, w - edge, ry + sh);
        pads[RB].set(w - edge - 2 * sw - gap, ry, w - edge - sw - gap, ry + sh);
        // cài đặt, menu, bản đồ nhỏ ở giữa phía trên
        float t = 8.5f * u, top = landscape || !keysShown() ? 1.5f * u : ly - sh;
        cell(VIEW, w / 2 - t * 1.4f, top + t / 2, t);
        cell(MENU, w / 2, top + t / 2, t);
        cell(MAP, w / 2 + t * 1.4f, top + t / 2, t);
        if (Build.VERSION.SDK_INT >= 29) setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, (int) (h * 0.6f), (int) w, (int) h)));
    }
    private void cell(int i, float x, float y, float s) { pads[i].set(x - s / 2, y - s / 2, x + s / 2, y + s / 2); }

    @Override protected void onSizeChanged(int w, int h, int ow, int oh) { layout(); }

    // ---- phóng to ----
    /** Cần phải lên/xuống: -1 thu, 0 dừng, 1 phóng. */
    void zoom(float dir) {
        if (!Prefs.zoom) dir = 0;
        if (zoomDir == 0 && dir != 0) zoomAt = SystemClock.uptimeMillis();
        zoomDir = dir;
        if (dir != 0) invalidate();
    }
    void resetZoom() { zoom = 1; zoomDir = 0; invalidate(); }

    // ---- vẽ ----
    @Override protected void onDraw(Canvas c) {
        c.drawColor(Color.BLACK);
        long now = SystemClock.uptimeMillis();
        if (zoomDir != 0) {
            zoom = (float) Math.max(1, Math.min(4, zoom * Math.exp(zoomDir * Math.min(100, now - zoomAt) / 700f)));
            zoomAt = now;
            postInvalidateOnAnimation();
        }
        Screen.Frame f = screen.current();
        if (f != null) {
            Bitmap b = f.picture;
            int w = b.getWidth(), h = b.getHeight(), vw = Math.round(w / zoom), vh = Math.round(h / zoom);
            src.set((w - vw) / 2, (h - vh) / 2, (w + vw) / 2, (h + vh) / 2);
            c.drawBitmap(b, src, game, blit);
            if (f.texts.length > 0) texts(c, f.texts, w / (float) screen.W);
        }
        if (error != null) {
            ui.setColor(Color.WHITE);
            ui.setTextAlign(Paint.Align.LEFT);
            ui.setTextSize(getWidth() / 40f);
            float y = 60;
            for (String s : error.split("\n")) { c.drawText(s, 20, y, ui); y += ui.getTextSize() * 1.3f; }
        }
        if (keysShown()) {
            stick(c);
            for (int i = A; i <= MAP; i++) if (i != VIEW) button(c, i);
        }
        if (gearShown()) {
            button(c, VIEW);
            if (!keysShown()) postInvalidateDelayed(Math.max(50, 5050 - (now - lastTouch)));
        }
    }

    /** t: {mã, x*16, y, màu 565} theo điểm ảnh của game; vẽ thẳng ở độ phân giải của máy nên luôn nét. */
    private void texts(Canvas c, int[] t, float factor) {
        float kx = game.width() * factor / src.width(), ky = game.height() * factor / src.height();
        float ox = game.left - src.left * game.width() / src.width(), oy = game.top - src.top * game.height() / src.height();
        c.save();
        c.clipRect(game);
        float stretch = kx / ky;
        text.setTextScaleX(stretch);
        text.setTextAlign(Paint.Align.LEFT);
        for (int pass = 0; pass < 2; pass++) for (int i = 0; i + 3 < t.length; i += 4) {
            int ch = t[i], v = t[i + 3];
            if (ch >= Hooks.LABEL != (pass == 1)) continue;
            float x = ox + t[i + 1] / 16f * kx, y = oy + t[i + 2] * ky;
            int color = 0xff000000 | (v >> 11 & 31) * 255 / 31 << 16 | (v >> 5 & 63) * 255 / 63 << 8 | (v & 31) * 255 / 31;
            if (pass == 0) {
                if (i == 0 || text.getTextSize() != TEXT * ky) text.setTextSize(TEXT * ky);
                text.setColor(color);
                c.drawText(Hooks.chars, ch & 255, 1, x, y + BASE * ky, text);
                continue;
            }
            // nhãn nút: X Y A LB RB LT RT
            String s = Hooks.labelName(ch);
            boolean bar = (ch & 16) != 0 && t[i + 2] > screen.H - 40;
            text.setTextSize(7 * ky);
            float w = text.measureText(s), mid = x + 2 * kx;
            if (bar) {
                ui.setStyle(Paint.Style.FILL);
                ui.setColor(Color.BLACK);
                c.drawRect(mid - w / 2 - kx, y - ky, mid + w / 2 + kx, y + 6 * ky, ui);
                color = s.equals("X") ? TINT[X] : s.equals("Y") ? TINT[Y] : s.equals("A") ? TINT[A] : Color.WHITE;
            }
            text.setColor(color);
            c.drawText(s, mid - w / 2, y + (bar ? 5.2f : 7.7f) * ky, text);
        }
        c.restore();
    }

    private void stick(Canvas c) {
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(0x40202020);
        c.drawCircle(stickX, stickY, stickR, ui);
        ui.setStyle(Paint.Style.STROKE);
        ui.setStrokeWidth(Math.max(1.5f, stickR * 0.03f));
        ui.setColor(0x70ffffff);
        c.drawCircle(stickX, stickY, stickR, ui);
        float x = stickX, y = stickY, reach = stickR * 0.5f;
        if (stickFinger >= 0) {
            float dx = thumbX - stickX, dy = thumbY - stickY, len = (float) Math.hypot(dx, dy);
            float k = len > reach ? reach / len : 1;
            x += dx * k; y += dy * k;
        }
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(stickFinger >= 0 ? 0xa0e0e0e0 : 0x60d0d0d0);
        c.drawCircle(x, y, stickR * 0.46f, ui);
    }

    private void button(Canvas c, int i) {
        RectF r = pads[i];
        boolean on = fingers.indexOfValue(i) >= 0, round = i <= Y || i >= VIEW;
        float corner = round ? r.height() / 2 : r.height() * 0.35f;
        ui.setStyle(Paint.Style.FILL);
        ui.setColor(on ? 0xb0909090 : 0x66181818);
        c.drawRoundRect(r, corner, corner, ui);
        ui.setStyle(Paint.Style.STROKE);
        ui.setStrokeWidth(Math.max(1.5f, r.height() * 0.035f));
        ui.setColor(TINT[i] & 0xffffff | 0x90000000);
        c.drawRoundRect(r, corner, corner, ui);
        ui.setColor(TINT[i] & 0xffffff | 0xe0000000);
        float x = r.centerX(), y = r.centerY(), q = r.height() * 0.2f;
        if (i == MENU) { for (int k = -1; k <= 1; k++) c.drawLine(x - q, y + k * q * 0.8f, x + q, y + k * q * 0.8f, ui); return; }
        if (i == VIEW) {                            // bánh răng
            c.drawCircle(x, y, q * 0.75f, ui);
            for (int k = 0; k < 8; k++) {
                float s = (float) Math.sin(k * Math.PI / 4), t = (float) Math.cos(k * Math.PI / 4);
                c.drawLine(x + s * q * 0.9f, y + t * q * 0.9f, x + s * q * 1.35f, y + t * q * 1.35f, ui);
            }
            return;
        }
        if (i == MAP) {                             // tờ bản đồ gấp ba
            for (int k = -1; k <= 2; k++) c.drawLine(x + (k - 0.5f) * q * 0.8f, y - q + (k & 1) * q * 0.4f, x + (k - 0.5f) * q * 0.8f, y + q * 0.7f + (k & 1) * q * 0.4f, ui);
            for (int k = -1; k <= 1; k++) for (int j = 0; j < 2; j++)
                c.drawLine(x + (k - 0.5f) * q * 0.8f, y - q + (k & 1) * q * 0.4f + j * q * 1.7f, x + (k + 0.5f) * q * 0.8f, y - q + (k + 1 & 1) * q * 0.4f + j * q * 1.7f, ui);
            return;
        }
        ui.setStyle(Paint.Style.FILL);
        ui.setTextAlign(Paint.Align.CENTER);
        String note = (playing ? PLAY : CHOOSE)[i];
        float up = note.isEmpty() ? 0 : r.height() * 0.13f;
        ui.setTextSize(r.height() * (note.isEmpty() ? 0.5f : 0.42f));
        c.drawText(NAME[i], x, y - up - (ui.ascent() + ui.descent()) / 2, ui);
        if (up == 0) return;
        ui.setTextSize(r.height() * (round ? 0.2f : 0.28f));
        c.drawText(note, x, r.bottom - r.height() * (round ? 0.2f : 0.1f), ui);
    }

    // ---- chạm ----
    private int hit(float x, float y) {
        if (gearShown() && pads[VIEW].contains(x, y)) return VIEW;
        if (!keysShown()) return -1;
        int best = -1;
        float near = 1;
        for (int i = A; i <= MAP; i++) {
            RectF r = pads[i];
            // chọn nút gần nhất, cho lệch ra ngoài mép một chút
            float d = Math.max(Math.abs(x - r.centerX()) / (r.width() * 0.6f), Math.abs(y - r.centerY()) / (r.height() * 0.6f));
            if (i <= Y) d = (float) Math.hypot(x - r.centerX(), y - r.centerY()) / (r.width() * 0.6f);
            if (d < near) { near = d; best = i; }
        }
        return best;
    }
    private int direction() {
        float dx = thumbX - stickX, dy = thumbY - stickY;
        if (Math.hypot(dx, dy) < stickR * 0.2f) return -1;
        int old = fingers.get(stickFinger, -1);
        float bias = old == 2 || old == 3 ? 1.25f : old == 0 || old == 1 ? 0.8f : 1;   // giữ hướng cũ gần đường chéo
        return Math.abs(dx) * bias > Math.abs(dy) ? dx < 0 ? 2 : 3 : dy < 0 ? 0 : 1;
    }
    private void steer(int finger) {
        int now = direction(), old = fingers.get(finger, -1);
        if (now == old) return;
        if (old >= 0) release(finger, false);
        if (now >= 0) press(finger, now);
    }
    private void press(int finger, int i) {
        boolean already = fingers.indexOfValue(i) >= 0;
        fingers.put(finger, i);
        if (i != VIEW && !already) keys.button(true, i);
    }
    private void release(int finger, boolean run) {
        int at = fingers.indexOfKey(finger);
        if (at < 0) return;
        int i = fingers.valueAt(at);
        fingers.removeAt(at);
        if (i == VIEW) { if (run) keys.button(true, VIEW); }
        else if (fingers.indexOfValue(i) < 0) keys.button(false, i);
    }
    void releaseAll() { while (fingers.size() > 0) release(fingers.keyAt(0), false); stickFinger = -1; invalidate(); }

    @Override public boolean onTouchEvent(MotionEvent e) {
        int a = e.getActionMasked(), p = e.getActionIndex(), id = e.getPointerId(p);
        lastTouch = SystemClock.uptimeMillis();
        if (a == MotionEvent.ACTION_DOWN || a == MotionEvent.ACTION_POINTER_DOWN) {
            float x = e.getX(p), y = e.getY(p);
            if (!touchedKeys && Prefs.keys == 0 && hasPad) { touchedKeys = true; layout(); }  // gọi phím ảo ra, chưa bấm gì
            else if (keysShown() && stickFinger < 0 && Math.hypot(x - stickX, y - stickY) < stickR * 1.2f) {
                stickFinger = id; thumbX = x; thumbY = y;
                steer(id);
            } else { int i = hit(x, y); if (i >= 0) press(id, i); }
        } else if (a == MotionEvent.ACTION_MOVE) {
            int at = stickFinger < 0 ? -1 : e.findPointerIndex(stickFinger);
            if (at >= 0) { thumbX = e.getX(at); thumbY = e.getY(at); steer(stickFinger); }
        } else if (a == MotionEvent.ACTION_UP || a == MotionEvent.ACTION_POINTER_UP) {
            release(id, fingers.get(id, -1) == VIEW && pads[VIEW].contains(e.getX(p), e.getY(p)));
            if (id == stickFinger) stickFinger = -1;
        } else if (a == MotionEvent.ACTION_CANCEL) releaseAll();
        invalidate();
        return true;
    }
}
