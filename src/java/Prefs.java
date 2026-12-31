package vn.viethoa.hl4;

import android.content.Context;
import android.content.SharedPreferences;

/** Mọi tùy chọn của bản port, lưu ngay khi đổi. */
final class Prefs {
    static final float[] SPEEDS = {1, 1.25f, 1.5f, 2, 3, 4, 6, 8, 10, 15, 20};
    static int speed;          // vị trí trong SPEEDS
    static int upscale;        // 0 tắt, 1 nét x2, 2 mượt x3, 3 mượt x4
    static boolean wide;       // khung ngang (nhìn rộng) hay khung dọc gốc; áp dụng khi mở game
    static boolean stretch;    // kéo giãn đầy màn hình
    static int keys;           // 0 tự ẩn khi có tay cầm, 1 luôn hiện, 2 luôn ẩn
    static boolean zoom;       // cho phép phóng to ngắm nhân vật
    static boolean music, effects;
    static boolean sharpText;  // chữ vẽ bằng font thật, tắt thì dùng font pixel
    static boolean centre;     // nhân vật luôn ở giữa màn, tắt thì khung nhìn lệch về phía trước như bản gốc
    static boolean map;        // bản đồ khu vực ở màn hình phụ, mặc định tắt
    static String name;        // tên hiện trên đầu khi chơi chung
    static boolean pvp;        // đồng ý đánh nhau khi chơi chung
    private static SharedPreferences p;

    static void load(Context c) {
        p = c.getSharedPreferences("caidat", 0);
        speed = clamp(p.getInt("speed", 0), SPEEDS.length);
        upscale = clamp(p.getInt("upscale", 3), 4);
        wide = p.getBoolean("wide", true);
        stretch = p.getBoolean("stretch", false);
        keys = clamp(p.getInt("keys", 0), 3);
        zoom = p.getBoolean("zoom", true);
        sharpText = p.getBoolean("sharpText", true);
        map = p.getBoolean("map", false);
        centre = p.getBoolean("centre", true);
        music = p.getBoolean("music", true);
        effects = p.getBoolean("effects", true);
        pvp = p.getBoolean("pvp", false);
        name = p.getString("name", "");
        if (name.isEmpty()) name = android.os.Build.MODEL;
    }

    static void save() {
        p.edit().putInt("speed", speed).putInt("upscale", upscale).putBoolean("stretch", stretch).putBoolean("wide", wide)
                .putInt("keys", keys).putBoolean("zoom", zoom)
                .putBoolean("sharpText", sharpText).putBoolean("map", map).putBoolean("centre", centre).putBoolean("music", music).putBoolean("effects", effects).putBoolean("pvp", pvp).putString("name", name).apply();
    }

    private static int clamp(int v, int n) { return v < 0 || v >= n ? 0 : v; }
}
