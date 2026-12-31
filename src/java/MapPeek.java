package vn.viethoa.hl4;

import wipi.Cpu;

/** Đọc bản đồ khu hiện tại từ bộ nhớ game. Chỉ gọi từ luồng game. */
public final class MapPeek {
    int w, h;            // số ô
    byte[] cells;        // 1 đi được, 2 vật cản sát lối đi, 0 trống
    int[] marks;         // {loại, x, y} tính bằng điểm ảnh; 0 mình, 1 NPC, 2 lối đi, 3 quái, 4 bạn chơi chung
    String title = "";
    boolean lurein;
    String mate;         // tên bạn chơi chung đang ở cùng khu

    private static int g(int off) { return Hooks.g(off); }
    private static int r(int a) { return Hooks.cpu.rd32(a); }
    private static int s8(int a) { return (byte) Hooks.cpu.rd8(a); }
    private static int s16(int a) { return (short) Hooks.cpu.rd16(a); }
    private static boolean ok(int a, int n) { return Hooks.cpu.valid(a, n); }

    static MapPeek read() { try { return read0(); } catch (RuntimeException e) { return null; } }

    private static MapPeek read0() {
        int m = g(0x18);
        if (!ok(m, 0x360)) return null;
        int tw = s8(m + 0x7e), th = s8(m + 0x7f), grid = r(m + 0x2cc), hero = g(0x448);
        if (tw <= 0 || th <= 0) return null;
        MapPeek p = new MapPeek();
        int pw = r(m + 0x84), ph = r(m + 0x88);
        p.w = pw / tw; p.h = ph / th;
        if (p.w < 5 || p.h < 5 || p.w > 400 || p.h > 400 || !ok(grid, p.w * p.h)) return null;
        // Trong cảnh kể chuyện nhân vật có thể chưa được đặt vào bản đồ: vẫn vẽ bản đồ, chỉ bỏ dấu "mình"
        boolean has = ok(hero, 0x98);
        int hx = has ? r(hero + 8) : -1, hy = has ? r(hero + 12) : -1;
        if (hx < 0 || hy < 0 || hx >= pw || hy >= ph || hx == 0 && hy == 0) has = false;
        byte[] c = p.cells = new byte[p.w * p.h];
        int at = Hooks.o(grid), free = 0;
        for (int i = 0; i < c.length; i++) {
            int v = (Hooks.m[at + i] & 255) >> 4;           // như hàm kiểm tra lối đi của game
            if (v == 0 || v >= 7 && v <= 10) { c[i] = 1; free++; }
        }
        if (free == 0) return null;
        boolean onMap = has;
        for (int y = 0; y < p.h; y++) for (int x = 0; x < p.w; x++) {
            int i = y * p.w + x;
            if (c[i] != 0) continue;
            if (x > 0 && c[i - 1] == 1 || x + 1 < p.w && c[i + 1] == 1 || y > 0 && c[i - p.w] == 1 || y + 1 < p.h && c[i + p.w] == 1) c[i] = 2;
        }
        if (onMap && c[Math.min(p.h - 1, hy / th) * p.w + Math.min(p.w - 1, hx / tw)] == 0) onMap = false;   // nằm ngoài lối đi: chưa vào cảnh
        int[] a = new int[600];
        int n = 0;
        if (onMap) { a[n++] = 0; a[n++] = hx; a[n++] = hy; }
        if (Coop.together()) { a[n++] = 4; a[n++] = Coop.mate.x; a[n++] = Coop.mate.y; p.mate = Coop.link.friend; }
        int npc = g(0x1c), count = s8(npc + 8);
        for (int i = 1; i < count && n < 300; i++) {
            int e = npc + 12 + 12 * i, x = s16(e), y = s16(e + 2), type = Hooks.cpu.rd8(e + 4), kind = Hooks.cpu.rd8(e + 7);
            if (x == 0 && y == 0 || x < 0 || y < 0 || x >= pw || y >= ph) continue;
            if (type == 5 && kind != 7) a[n++] = 2;
            else if (type > 5 && Hooks.cpu.rd8(e + 5) != 255) a[n++] = 1;
            else continue;
            a[n++] = x; a[n++] = y;
        }
        int node = r(g(0x2c));
        for (int guard = 0; node != 0 && ok(node, 24) && guard < 200 && n < 590; guard++, node = r(node + 4)) {
            if (s8(node + 0x14) != 3) continue;
            int o = r(node + 16);
            if (!ok(o, 0x170) || s16(o + 0x15c) == 0xff) continue;
            int x = r(o + 8), y = r(o + 12);
            if (x <= 0 || y <= 0 || x >= pw || y >= ph) continue;
            a[n++] = 3; a[n++] = x; a[n++] = y;
        }
        p.marks = java.util.Arrays.copyOf(a, n);
        for (int i = 0; i < n; i += 3) { p.marks[i + 1] = p.marks[i + 1] * 16 / tw; p.marks[i + 2] = p.marks[i + 2] * 16 / th; }
        String zone = text(r(m + 0x288)), area = text(r(m + 0x28c));
        p.lurein = ok(hero, 0x98) && Hooks.cpu.rd8(hero + 0x95) == 'L';
        p.title = zone.isEmpty() || area.isEmpty() ? zone + area : zone + " - " + area;
        return p;
    }
    private static String text(int a) {
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 60 && ok(a + i, 1); i++) {
            int c = Hooks.cpu.rd8(a + i);
            if (c == 0) break;
            s.append(Hooks.chars[c]);
        }
        return s.toString().trim();
    }
}
