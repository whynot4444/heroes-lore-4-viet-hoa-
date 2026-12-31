package vn.viethoa.hl4;

/** Các mục gian lận của bản port gốc. Chỉ gọi từ luồng game. */
final class Cheat {
    static final String[] NAMES = {"Hồi đầy HP", "Bất tử: bật/tắt", "Tấn công +500", "Phòng thủ +500", "Chính xác +50",
            "Chí mạng +50", "Né tránh +50", "Đỡ và kháng +50", "Cấp +1"};
    static volatile boolean god;
    private static int hero = -1;

    private static int u16(byte[] m, int i) { return m[i] & 255 | (m[i + 1] & 255) << 8; }
    private static void put(byte[] m, int i, int v) { v = Math.min(v, 32767); m[i] = (byte) v; m[i + 1] = (byte) (v >> 8); }

    private static boolean named(byte[] m, int i, String s) {
        for (int k = 0; k < s.length(); k++) if (m[i + k] != s.charAt(k)) return false;
        return m[i + s.length()] == 0;
    }
    private static boolean at(byte[] m, int i) {
        if (!(m[i] == 'T' && (named(m, i, "Tyr") || named(m, i, "Tir")) || m[i] == 'L' && named(m, i, "Lurein"))) return false;
        int hp = u16(m, i + 15), max = u16(m, i + 19), level = i > 0 ? m[i - 1] & 255 : 0;
        return max > 0 && hp <= max && level >= 1 && level <= 99;
    }
    private static int find(byte[] m) {
        if (hero >= 0 && at(m, hero)) return hero;
        int n = Math.min(m.length - 100, 1 << 20);
        for (int i = 1; i < n; i++) if ((m[i] == 'T' || m[i] == 'L') && at(m, i)) return hero = i;
        return hero = -1;
    }

    static void eachFrame(byte[] m) {
        if (!god || hero < 0 || !at(m, hero)) return;
        put(m, hero + 15, u16(m, hero + 19));
    }

    static String apply(byte[] m, int which) {
        int p = find(m);
        if (p < 0) return "Vào game rồi mới dùng được";
        int[] add;
        switch (which) {
            case 0: put(m, p + 15, u16(m, p + 19)); return "HP " + u16(m, p + 15);
            case 1: god = !god; return god ? "Đã bật bất tử" : "Đã tắt bất tử";
            case 2: add = new int[]{77, 500}; break;
            case 3: add = new int[]{71, 500, 63, 500}; break;
            case 4: add = new int[]{75, 50}; break;
            case 5: add = new int[]{37, 50}; break;
            case 6: add = new int[]{45, 50}; break;
            case 7: add = new int[]{27, 50, 67, 50}; break;
            default: m[p - 1] = (byte) Math.min(99, (m[p - 1] & 255) + 1); return "Cấp " + m[p - 1];
        }
        StringBuilder s = new StringBuilder(NAMES[which]).append(": ");
        for (int i = 0; i < add.length; i += 2) {
            put(m, p + add[i], u16(m, p + add[i]) + add[i + 1]);
            s.append(i > 0 ? " / " : "").append(u16(m, p + add[i]));
        }
        return s.toString();
    }
}
