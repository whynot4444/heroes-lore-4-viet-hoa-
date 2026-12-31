package vn.viethoa.hl4;

import android.app.Activity;
import android.app.AlertDialog;
import android.hardware.input.InputManager;
import android.content.DialogInterface;
import android.os.Build;
import android.os.Bundle;
import android.view.InputDevice;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.ListView;
import android.widget.Toast;

import java.io.File;
import java.util.HashSet;

public class Main extends Activity implements Engine.Out, GameView.Keys, InputManager.InputDeviceListener {
    Engine engine;
    private Together play;
    private Sound sound;
    private Screen screen;
    private GameView view;
    private AlertDialog dialog;
    private boolean ended;
    private final HashSet<Integer> held = new HashSet<>();   // phím tay cầm đang giữ
    private volatile boolean playing;                        // đang điều khiển nhân vật, false là ở menu hay hội thoại
    private final int[] sent = new int[GameView.MAP + 1];    // mã đã gửi cho từng nút, để lúc nhả gửi đúng mã đó
    private int hat, stick;                                  // hướng đang giữ trên d-pad kiểu hat và cần trái

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
        if (Build.VERSION.SDK_INT >= 28) {
            WindowManager.LayoutParams p = getWindow().getAttributes();
            p.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES;
            getWindow().setAttributes(p);
        }
        Prefs.load(this);
        android.graphics.Point p = new android.graphics.Point();
        getWindowManager().getDefaultDisplay().getRealSize(p);
        int gw = 240, gh = 320;
        if (Prefs.wide) {
            setRequestedOrientation(android.content.pm.ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
            float ratio = (float) Math.max(p.x, p.y) / Math.max(1, Math.min(p.x, p.y));
            gh = 240;
            gw = Math.max(320, Math.min(480, (int) (gh * ratio) & ~1));
        }
        screen = new Screen(gw, gh, new Runnable() { public void run() { GameView v = view; if (v != null) v.postInvalidate(); } });
        view = new GameView(this, screen, this);
        setContentView(view);
        immersive();
        sound = new Sound(this);
        Hooks.HD = Prefs.sharpText;
        Hooks.CENTRE = Prefs.centre;
        engine = new Engine(gw, gh, new Engine.Assets() {
            public byte[] load(String name) {
                while (name.startsWith("/")) name = name.substring(1);
                try { return Files.all(getAssets().open(name)); } catch (Exception e) { return null; }
            }
        }, new Files(new File(getFilesDir(), "save")), sound, this);
        engine.setSpeed(Prefs.SPEEDS[Prefs.speed]);
        engine.start();
        play = new Together(this);
        ((InputManager) getSystemService(INPUT_SERVICE)).registerInputDeviceListener(this, null);
    }

    private void immersive() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_LAYOUT_STABLE | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
    }
    @Override public void onWindowFocusChanged(boolean on) {
        super.onWindowFocusChanged(on);
        if (on) immersive(); else releaseKeys();
    }
    @Override protected void onResume() {
        super.onResume();
        immersive();
        sound.setPaused(false);
        if (dialog == null) engine.setPaused(false);
        SecondMap.gameVisible(this);
    }
    @Override protected void onPause() {
        releaseKeys();
        engine.setPaused(true);
        sound.setPaused(true);
        super.onPause();
    }
    @Override protected void onStop() { SecondMap.gameHidden(this); super.onStop(); }
    @Override protected void onDestroy() {
        ((InputManager) getSystemService(INPUT_SERVICE)).unregisterInputDeviceListener(this);
        if (dialog != null) { AlertDialog d = dialog; dialog = null; d.dismiss(); }
        play.stop();
        engine.quit();
        sound.release();
        screen.close();
        super.onDestroy();
    }

    // ---- từ luồng game ----
    private long mapAt;
    @Override public void frame(int[] px, int w, int h) {
        Cheat.eachFrame(engine.mem());
        int[] texts = Hooks.texts();
        boolean now2 = Hooks.playing(texts);
        if (now2 != playing) { playing = now2; view.setPlaying(now2); }
        screen.submit(px, w, h, texts);
        long now = android.os.SystemClock.uptimeMillis();
        if (Prefs.map && SecondMap.showing() && now - mapAt > 150) { mapAt = now; SecondMap.publish(MapPeek.read()); }
    }
    @Override public void ended(final Throwable error) {
        runOnUiThread(new Runnable() { public void run() {
            ended = true;
            if (error == null) { finish(); return; }
            android.util.Log.e("HL4", "Game dung", error);
            StringBuilder s = new StringBuilder("Game gặp lỗi và đã dừng. Save đã được giữ lại.\n").append(error);
            for (int i = 0; i < Math.min(8, error.getStackTrace().length); i++) s.append('\n').append(error.getStackTrace()[i]);
            view.error = s.toString();
            view.invalidate();
        } });
    }

    // ---- phím ----
    // Mã phím của game: 5 vừa đánh vừa OK, -16 menu/quay lại, * bản đồ nhỏ, # đổi hàng phím tắt hoặc xem/bỏ qua.
    // Trong menu của game 1 3 là đổi trang, 7 9 là đổi mục con.
    //                                 lên trái..      A    B    X    Y   LB   RB   LT   RT  cài đặt menu  bản đồ
    private static final int[] PLAY = {-1, -2, -3, -4, '5', 0, '7', '9', '3', '0', '1', '#', 0, -16, '*'};
    private static final int[] MENU = {-1, -2, -3, -4, '5', -16, '#', 0, '1', '3', '7', '9', 0, -16, '*'};

    @Override public void button(boolean down, int b) {
        if (b == GameView.VIEW) { if (down) settings(); return; }
        if (!down) { if (sent[b] != 0) { engine.key(false, sent[b]); sent[b] = 0; } return; }
        if (sent[b] != 0) return;
        boolean play = playing;
        if (play && b == GameView.B) { engine.dodge(); return; }
        int code = (play ? PLAY : MENU)[b];
        if (code != 0) { sent[b] = code; engine.key(true, code); }
    }
    private void key(boolean down, int code) { engine.key(down, code); }

    private static int button(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_BUTTON_A: return GameView.A;
            case KeyEvent.KEYCODE_BUTTON_B: return GameView.B;
            case KeyEvent.KEYCODE_BUTTON_X: return GameView.X;
            case KeyEvent.KEYCODE_BUTTON_Y: return GameView.Y;
            case KeyEvent.KEYCODE_BUTTON_L1: return GameView.LB;
            case KeyEvent.KEYCODE_BUTTON_R1: return GameView.RB;
            case KeyEvent.KEYCODE_BUTTON_L2: return GameView.LT;
            case KeyEvent.KEYCODE_BUTTON_R2: return GameView.RT;
            case KeyEvent.KEYCODE_BUTTON_START: return GameView.MENU;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return GameView.VIEW;
            case KeyEvent.KEYCODE_BUTTON_THUMBL: return GameView.MAP;
        }
        return -1;
    }

    private static int map(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: return -1;
            case KeyEvent.KEYCODE_DPAD_DOWN: return -2;
            case KeyEvent.KEYCODE_DPAD_LEFT: return -3;
            case KeyEvent.KEYCODE_DPAD_RIGHT: return -4;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: return '5';   // đánh và OK
            case KeyEvent.KEYCODE_BACK: case KeyEvent.KEYCODE_ESCAPE: case KeyEvent.KEYCODE_MENU: return -16;
            case KeyEvent.KEYCODE_STAR: return '*';
            case KeyEvent.KEYCODE_POUND: return '#';
        }
        return k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9 ? '0' + k - KeyEvent.KEYCODE_0 : 0;
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (KeyEvent.isGamepadButton(k)) view.padUsed();
        int b = button(k);
        if (b >= 0) {
            if (e.getAction() == KeyEvent.ACTION_MULTIPLE || down && e.getRepeatCount() > 0) return true;
            button(down, b);
            return true;
        }
        if (k == KeyEvent.KEYCODE_BUTTON_THUMBR) { if (down) view.resetZoom(); return true; }
        int code = map(k);
        if (code == 0 || e.getAction() == KeyEvent.ACTION_MULTIPLE) return super.dispatchKeyEvent(e);
        if (down) { if (held.add(k)) key(true, code); }
        else if (held.remove(k)) key(false, code);
        return true;
    }

    private static int direction(float x, float y, float dead, int old) {
        if (Math.max(Math.abs(x), Math.abs(y)) < dead) return 0;
        // giữ hướng cũ khi cần nằm gần đường chéo để nhân vật không giật qua lại
        float bias = old == -3 || old == -4 ? 1.25f : old == 0 ? 1 : 0.8f;
        return Math.abs(x) * bias >= Math.abs(y) ? x < 0 ? -3 : -4 : y < 0 ? -1 : -2;
    }
    private void change(int old, int now) {
        if (old == now) return;
        if (old != 0) key(false, old);
        if (now != 0) key(true, now);
    }
    @Override public boolean dispatchGenericMotionEvent(MotionEvent e) {
        if ((e.getSource() & InputDevice.SOURCE_JOYSTICK) != InputDevice.SOURCE_JOYSTICK || e.getAction() != MotionEvent.ACTION_MOVE)
            return super.dispatchGenericMotionEvent(e);
        int h = direction(e.getAxisValue(MotionEvent.AXIS_HAT_X), e.getAxisValue(MotionEvent.AXIS_HAT_Y), 0.5f, hat);
        int s = direction(e.getAxisValue(MotionEvent.AXIS_X), e.getAxisValue(MotionEvent.AXIS_Y), stick == 0 ? 0.45f : 0.35f, stick);
        if (h != 0 || s != 0) view.padUsed();
        int old = hat != 0 ? hat : stick, now = h != 0 ? h : s;
        hat = h; stick = s;
        change(old, now);
        float z = e.getAxisValue(MotionEvent.AXIS_RZ);
        view.zoom(Math.abs(z) < 0.3f ? 0 : -z);
        return true;
    }
    void releaseKeys() {
        for (int k : held) key(false, map(k));
        held.clear();
        for (int b = GameView.A; b < sent.length; b++) button(false, b);
        int d = hat != 0 ? hat : stick;
        if (d != 0) key(false, d);
        hat = stick = 0;
        view.zoom(0);
        view.releaseAll();
    }

    @Override public void onInputDeviceAdded(int id) { view.devicesChanged(); }
    @Override public void onInputDeviceRemoved(int id) { view.devicesChanged(); }
    @Override public void onInputDeviceChanged(int id) { view.devicesChanged(); }

    // ---- cài đặt ----
    private static String on(boolean b) { return b ? "Bật" : "Tắt"; }
    private String[] rows() {
        float s = Prefs.SPEEDS[Prefs.speed];
        return new String[]{
                Coop.on() ? "Chơi chung với " + Coop.link.friend + "..." : "Chơi chung hai máy...",
                "Tốc độ game: " + (s == (int) s ? "" + (int) s : "" + s) + "x",
                "Nâng nét đồ họa: " + new String[]{"Tắt", "Nét 2x", "Mượt 3x", "Mượt 4x"}[Prefs.upscale],
                "Kiểu màn: " + (Prefs.wide ? "Ngang, nhìn rộng" : "Dọc như bản gốc"),
                "Khung hình: " + (Prefs.stretch ? "Kéo giãn đầy màn hình" : "Đúng tỉ lệ gốc"),
                "Kiểu chữ: " + (Prefs.sharpText ? "Nét cao" : "Pixel như bản gốc"),
                "Bản đồ ở màn hình phụ: " + on(Prefs.map),
                "Phím ảo: " + new String[]{"Tự ẩn khi có tay cầm", "Luôn hiện", "Luôn ẩn"}[Prefs.keys],
                "Phóng to bằng cần phải: " + on(Prefs.zoom),
                "Nhạc nền: " + on(Prefs.music),
                "Hiệu ứng âm thanh: " + on(Prefs.effects),
                "Camera: " + (Prefs.centre ? "Nhân vật ở giữa" : "Nhìn lệch về phía trước như bản gốc"),
                "Gian lận...",
                "Phím tay cầm...",
                "Thoát game"};
    }
    private void change(int row, ArrayAdapter<String> list) {
        if (row == 0) { play.menu(); return; }
        switch (row - 1) {
            case 0: Prefs.speed = (Prefs.speed + 1) % Prefs.SPEEDS.length; engine.setSpeed(Prefs.SPEEDS[Prefs.speed]); break;
            case 1: Prefs.upscale = (Prefs.upscale + 1) % 4; screen.redo(); break;
            case 2: Prefs.wide = !Prefs.wide; Toast.makeText(this, "Lưu game rồi thoát ra mở lại để đổi kiểu màn", Toast.LENGTH_LONG).show(); break;
            case 3: Prefs.stretch = !Prefs.stretch; view.layout(); break;
            case 4:
                Prefs.sharpText = !Prefs.sharpText;
                final boolean sharp = Prefs.sharpText;
                engine.post(new Runnable() { public void run() { Hooks.setSharp(sharp); } });
                break;
            case 5:
                Prefs.map = !Prefs.map;
                if (Prefs.map && SecondMap.other(this) == null) {
                    Prefs.map = false;
                    Toast.makeText(this, "Máy này không có màn hình phụ đang bật", Toast.LENGTH_LONG).show();
                }
                SecondMap.changed();
                break;
            case 6: Prefs.keys = (Prefs.keys + 1) % 3; view.layout(); break;
            case 7: Prefs.zoom = !Prefs.zoom; if (!Prefs.zoom) view.resetZoom(); break;
            case 8: Prefs.music = !Prefs.music; sound.refresh(); break;
            case 9: Prefs.effects = !Prefs.effects; break;
            case 10:
                Prefs.centre = !Prefs.centre;
                final boolean centre = Prefs.centre;
                engine.post(new Runnable() { public void run() { Hooks.setCentre(centre); } });
                break;
            case 11: cheats(); return;
            case 12: open("Phím tay cầm", new String[]{
                    "KHI ĐANG CHƠI", "D-pad, cần trái: di chuyển", "A: đánh, nói chuyện", "B: né (lăn hoặc dịch chuyển)",
                    "LT  LB  X  Y  RB: kỹ năng và thuốc, xếp đúng thứ tự trên thanh dưới màn hình", "RT: đổi sang hàng phím tắt thứ hai",
                    "TRONG MENU, HỘI THOẠI", "A: chọn, OK", "B: quay lại", "LB, RB: đổi trang", "LT, RT: đổi mục con", "X: xem, xóa, bỏ qua",
                    "LÚC NÀO CŨNG ĐƯỢC", "Start: menu của game", "Select: cài đặt này", "Nhấn cần trái: bật/tắt bản đồ nhỏ",
                    "Cần phải lên/xuống: phóng to, thu nhỏ", "Nhấn cần phải: về cỡ thường"}, null); return;
            case 13: engine.quit(); if (ended) finish(); return;
        }
        Prefs.save();
        view.invalidate();
        list.clear();
        list.addAll(rows());
    }

    interface Pick { void row(int i, ArrayAdapter<String> list); }
    /** Đang nối với máy kia thì game không dừng lại khi mở bảng. */
    private void open(String title, String[] items, Pick pick) { open(title, items, pick, null); }
    ArrayAdapter<String> open(String title, String[] items, final Pick pick, final Runnable closed) {
        if (dialog != null) { AlertDialog d = dialog; dialog = null; d.dismiss(); }
        releaseKeys();
        engine.setPaused(!Coop.on());
        final ArrayAdapter<String> list = new ArrayAdapter<>(this, android.R.layout.simple_list_item_1, new java.util.ArrayList<>(java.util.Arrays.asList(items)));
        ListView v = new ListView(this);
        v.setAdapter(list);
        v.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> a, View x, int i, long id) { if (pick != null) pick.row(i, list); }
        });
        final AlertDialog d = new AlertDialog.Builder(this).setTitle(title).setView(v).setPositiveButton("Đóng", null).create();
        d.setOnKeyListener(new DialogInterface.OnKeyListener() {
            public boolean onKey(DialogInterface x, int k, KeyEvent e) {
                boolean close = k == KeyEvent.KEYCODE_BUTTON_B || k == KeyEvent.KEYCODE_BUTTON_START || k == KeyEvent.KEYCODE_BUTTON_SELECT;
                if (close && e.getAction() == KeyEvent.ACTION_UP) d.dismiss();
                return close;
            }
        });
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface x) {
                if (dialog != d) return;
                dialog = null;
                if (closed != null) closed.run();
                immersive();
                engine.setPaused(false);
            }
        });
        dialog = d;
        d.show();
        v.requestFocus();
        return list;
    }
    private void settings() {
        if (dialog != null) return;
        open("Cài đặt", rows(), new Pick() { public void row(int i, ArrayAdapter<String> l) { change(i, l); } });
    }
    private void cheats() {
        open("Gian lận", Cheat.NAMES, new Pick() { public void row(final int i, ArrayAdapter<String> l) {
            engine.post(new Runnable() { public void run() {
                final String s = Cheat.apply(engine.mem(), i);
                runOnUiThread(new Runnable() { public void run() { Toast.makeText(Main.this, s, Toast.LENGTH_SHORT).show(); } });
            } });
        } });
    }
}
