package vn.viethoa.hl4;

import wipi.Cpu;
import wipi.Wipi;

/** Thay toàn bộ phần chữ của game: bảng mã một byte tiếng Việt, ngắt dòng theo từ. */
public final class Hooks {
    static final int IMG = 0x10010000, GOT = IMG + 0x89cb8;
    static final int LINE = 13;
    static byte[] glyphs = new byte[0];
    static Cpu cpu;
    static byte[] m;
    // kết quả của line()
    static int end, next, width;
    static float widthF;

    // ---- chữ nét cao: chỉ ghi lại vị trí, phần hiển thị vẽ bằng font thật ở độ phân giải của máy ----
    static volatile boolean HD = true;
    static char[] chars = new char[256];
    static float[] wide = new float[256];
    static final class Rec { int ch, colour, at, gap = 3; float x; int y; short[] want = new short[3], orig = new short[3]; }
    static final java.util.LinkedHashMap<Integer, Rec> recs = new java.util.LinkedHashMap<>();
    static int screen, screenPitch, screenH;         // khung hình đang hiện, địa chỉ trong m
    static Wipi wipi;

    static float adv(int ch, int fixed) { return HD && fixed == 6 ? wide[ch] : fixed; }
    static short px(int a) { return (short) (m[a] & 255 | m[a + 1] << 8); }
    static int mark(int at, int gap, int k) { return at + screenPitch * (gap == 3 ? 2 + 3 * k : 1 + k); }
    static boolean alive(Rec r) {
        int n = 0;                                   // bị vật khác che một phần thì vẫn tính là còn
        for (int k = 0; k < 3; k++) if (px(mark(r.at, r.gap, k)) == r.want[k]) n++;
        return n >= 2;
    }
    static boolean record(int ch, float x, int y, int colour, int r, int b) {
        int gap = ch >= LABEL ? 1 : 3;
        int cx = (int) x + 1;
        if (cx < 0 || cx >= r || y + 1 < 0 || y + 9 >= b) return cx >= r || cx < 0 || y >= b || y + 11 < 0;
        int at = screen + (y + 0) * screenPitch + cx * 2;
        if (y < 0) return false;
        Rec old = recs.get(at), n = new Rec();
        boolean over = old != null && alive(old);
        n.gap = gap; n.ch = ch; n.colour = colour; n.at = at; n.x = x; n.y = y;
        for (int k = 0; k < 3; k++) {
            int a = mark(at, gap, k);
            n.orig[k] = over ? old.orig[k] : px(a);
            n.want[k] = (short) (n.orig[k] ^ 1);
            m[a] = (byte) n.want[k]; m[a + 1] = (byte) (n.want[k] >> 8);
        }
        if (over && (old.ch != ch || old.colour != colour)) wipi.forceFull = true;
        recs.remove(at);
        recs.put(at, n);
        return true;
    }
    /** Chữ còn hiện trên màn: mỗi chữ 4 số {mã, x*16, y, màu 565}. */
    static int[] texts() {
        if (recs.isEmpty()) return NONE;
        int[] o = new int[recs.size() * 4];
        int n = 0;
        for (java.util.Iterator<Rec> it = recs.values().iterator(); it.hasNext(); ) {
            Rec r = it.next();
            if (!alive(r)) { it.remove(); continue; }
            o[n++] = r.ch; o[n++] = Math.round(r.x * 16); o[n++] = r.y; o[n++] = r.colour;
        }
        return n == o.length ? o : java.util.Arrays.copyOf(o, n);
    }
    // Nhãn nút kiểu Xbox thay cho phím số. Số thứ tự: 1 3 5 7 9 0 #; +16 = thanh phím tắt lúc chơi, còn lại là trong menu.
    // Thanh phím tắt đọc từ trái sang phải đúng như nút trên tay cầm: LT LB A X Y RB.
    static final int LABEL = 256;
    static final String[] LABELS = {"LB", "RB", "A", "LT", "RT", "", "X", "", "", "", "", "", "", "", "", "",
            "LT", "LB", "A", "X", "Y", "RB", "RT"};
    static String labelName(int id) { return LABELS[id - LABEL]; }
    /** Đang điều khiển nhân vật: thanh phím tắt hiện đủ và không có menu nào mở. */
    static boolean playing(int[] t) {
        int bar = 0;
        for (int i = 0; i < t.length; i += 4) {
            if (t[i] >= LABEL + 16) bar++;
            else if (t[i] >= LABEL) return false;
        }
        return bar >= 5 && m[o(GOT + 0x10064)] == 0;
    }
    /** Hướng nhân vật đang nhìn: 0 lên, 1 xuống, 2 trái, 3 phải. */
    static int facing() {
        int h = g(0x448);
        return cpu.valid(h, 0x230) ? cpu.rd8(h + 0x226) & 3 : 1;
    }
    static boolean white(int x, int y) {
        if (x < 0 || x >= screenPitch / 2 || y < 0 || y >= screenH) return false;
        int c = px(screen + y * screenPitch + x * 2) & 0xffff;
        return (c >> 11) > 26 && (c & 31) > 26 && (c >> 5 & 63) > 52;
    }
    static boolean lime(int c) { return (c >> 11 & 31) > 22 && (c >> 5 & 63) > 50 && (c & 31) < 12; }
    static int label(int text, int start, int px, int y, boolean tiny) {
        if (m[text + start + 1] != 0 || start != 0) return 0;
        int k = "13579 0#".indexOf(m[text]);
        if (k < 0 || k == 5) return 0;
        int id = k < 2 ? k : k == 2 ? 2 : k == 3 ? 3 : k == 4 ? 4 : k == 6 ? 5 : 6;
        int H = screenH, W = screenPitch / 2;
        if (y == H - 28 && Math.abs(px - W / 2) <= 60 && id != 6 || id == 6 && y == H - 22 && Math.abs(px - W / 2 + 3) <= 4) return LABEL + 16 + id;
        // bảng chọn ô để gán kỹ năng, thuốc: dãy số nằm trên một dải trắng dài
        if (id != 6 && !tiny && white(px - 6, y + 5) && white(px + 11, y + 5)) return LABEL + 16 + id;
        if (id == 2 || id > 4 || y < 1 || px < 1 || y + 6 >= H || px + 4 >= W) return 0;
        // mũi tên đổi trang trong menu: số nằm trên nền trắng
        int c = px(screen + (y + 1) * screenPitch + (px - 1) * 2) & 0xffff;
        if ((c >> 11) > 26 && (c & 31) > 26 && (c >> 5 & 63) > 52) return LABEL + id;
        // 7 và 9 nằm ở hai đầu dải vàng chanh
        if (id < 3 || lime(c)) return 0;
        for (int i = 2; i < 18; i++) {
            int q = id == 3 ? px + i : px - i;
            if (q >= 0 && q < W && lime(px(screen + (y + 4) * screenPitch + q * 2))) return LABEL + id;
        }
        return 0;
    }
    /** Đổi kiểu chữ; chữ đang hiện giữ nguyên tới khi game vẽ lại. */
    static void setSharp(boolean on) { HD = on; if (wipi != null) wipi.forceFull = true; }
    static final int[] NONE = new int[0];
    static int mix(int c, int a, int r, int g, int b) {
        int i = 255 - a, x = (c >> 11 & 31) * i / 255 + (r >> 3) * a / 255, y = (c >> 5 & 63) * i / 255 + (g >> 2) * a / 255, z = (c & 31) * i / 255 + (b >> 3) * a / 255;
        return x << 11 | y << 5 | z;
    }
    /** Game phủ một lớp màu trong suốt: chữ nằm dưới cũng tối theo thay vì biến mất. */
    static void wrapShade() {
        for (int i = 0; i < cpu.icAddrs.length; i++) if (cpu.icAddrs[i] == IMG + 0x9260) {
            final Cpu.Intercept old = cpu.ics[i];
            cpu.ics[i] = new Cpu.Intercept() { public boolean at(Cpu c) {
                if (c.r[14] - IMG == 0x46429) return true;      // nền của nút cửa hàng tiền thật ở góc phải
                if (!HD || recs.isEmpty() || c.r[0] == 0) return old.at(c);
                int sp = c.r[13], x = c.r[1], y = c.r[2], w = c.r[3], h = c.rd32(sp), a = c.rd32(sp + 4) & 255;
                int s = c.rd32(c.r[0]);
                if (a == 255 || a == 0 || o(c.rd32(c.rd32(s + 24))) + 8 != screen) return old.at(c);
                int cr = c.rd32(sp + 8) & 255, cg = c.rd32(sp + 12) & 255, cb = c.rd32(sp + 16) & 255;
                java.util.ArrayList<Rec> in = new java.util.ArrayList<>();
                for (Rec r : recs.values()) {
                    int q = r.at - screen, rx = q % screenPitch / 2, ry = q / screenPitch;
                    if (rx >= x && rx < x + w && ry + 8 >= y && ry + 2 < y + h && alive(r)) in.add(r);
                }
                if (!old.at(c)) return false;
                for (Rec r : in) {
                    r.colour = mix(r.colour, a, cr, cg, cb);
                    for (int k = 0; k < 3; k++) { r.want[k] = px(mark(r.at, r.gap, k)); r.orig[k] = (short) (r.want[k] ^ 1); }
                }
                return true;
            } };
        }
    }

    // Game đẩy khung nhìn lệch 50 điểm về hướng nhân vật đang nhìn; bốn số này về 0 thì nhân vật nằm giữa
    static volatile boolean CENTRE = true;
    private static byte[] lead;
    static void setCentre(boolean on) {
        CENTRE = on;
        if (cpu == null) return;
        int t = o(g(0x424));
        if (lead == null) lead = java.util.Arrays.copyOfRange(m, t, t + 4);
        for (int i = 0; i < 4; i++) m[t + i] = on ? 0 : lead[i];
    }

    static int g(int off) { return cpu.rd32(GOT + off); }
    static int o(int a) { return a - Cpu.MEM_BASE; }

    static int colour(int c) { // chỉ số mã màu, -1 nếu là chữ thường
        int t = o(g(0x254));
        for (int i = 0; i < 10; i++) if ((m[t + i] & 255) == c) return i;
        return -1;
    }

    static boolean hasVi(int text, int from, int to) {
        for (int i = from; i < to && m[text + i] != 0; i++) if (m[text + i] < 0) return true;
        return false;
    }

    /** Một dòng bắt đầu ở start: tính end (đã bỏ dấu cách cuối), next (đầu dòng sau), width. */
    static void line(int text, int start, int limit, int maxw, int adv) {
        float x = 0, brkW = 0, solidW = 0;
        int i = start, brk = -1, brkEnd = 0, solid = start;
        while (true) {
            int c = i < limit ? m[text + i] & 255 : 0;
            if (c == 0 || c == ';') { end = solid; widthF = solidW; next = c == 0 ? i : i + 1; break; }
            if (colour(c) >= 0) { i++; if (solid == i - 1) solid = i; continue; }
            if (c == ' ') {
                if (x > 0) { x += space(adv); brk = i + 1; brkEnd = solid; brkW = solidW; }
                i++; continue;
            }
            float w = c == '=' ? 4 : adv(c, adv);
            if (maxw > 0 && x > 0 && x + w - 1 > maxw) {
                if (brk > 0) { end = brkEnd; widthF = brkW; next = brk; }
                else { end = i; widthF = x; next = i; }
                break;
            }
            x += w; i++; solid = i; solidW = x;
        }
        width = (int) Math.ceil(widthF);
    }
    static float space(int adv) { return HD && adv == 6 ? 3 : 4; }

    static boolean smallText(int text, int from, int small) { return small != 0 && !hasVi(text, from, from + 400); }

    static boolean measure(Cpu c) { // 33f74
        int text = o(c.r[0]), small = c.rd32(c.r[13]);
        if (c.r[2] >= c.r[1]) { c.r[0] = 0; return true; }
        line(text, c.r[2], c.r[1], c.r[3], smallText(text, c.r[2], small) ? 4 : 6);
        c.r[0] = width == 0 ? 0 : width + 1;
        return true;
    }

    static boolean fit(Cpu c) { // 3495c
        int text = o(c.r[0]), limit = c.r[1], start = c.r[2], maxw = c.r[3];
        int lines = c.rd32(c.r[13]), small = c.rd32(c.r[13] + 4);
        if (c.r[14] - IMG >= 0x23d00 && c.r[14] - IMG < 0x23e48) small = 0; // hộp thoại: game đo bằng cỡ chữ nhỏ nhưng vẽ cỡ thường
        int adv = smallText(text, start, small) ? 4 : 6, i = start;
        for (int n = 0; n < lines && i < limit && m[text + i] != 0; n++) { line(text, i, limit, maxw, adv); i = next; }
        c.r[0] = i - start;
        return true;
    }

    static boolean reveal(Cpu c) { // 34a08: hiện dần thêm hai chữ
        int text = o(c.r[0]), limit = c.r[1], start = c.r[2], seen = 0;
        for (int i = start + c.r[3]; i < limit; i++) {
            int ch = m[text + i] & 255;
            if (ch == ' ' || ch == ';' || ch == '=' || colour(ch) >= 0) continue;
            if (++seen == 2) { c.r[0] = i - start + 1; return true; }
        }
        c.r[0] = limit - start;
        return true;
    }

    static int rgb(int i) {
        int t = g(0x258) + i * 12;
        return ((c8(t) >> 3) << 11) | ((c8(t + 4) >> 2) << 5) | (c8(t + 8) >> 3);
    }
    static int c8(int a) { return cpu.rd32(a) & 255; }

    static void setColour(int v) { // như 33dd0
        cpu.wr32(g(0x250), v);
        int p = o(cpu.rd32(cpu.rd32(g(0x24c)))) + 8;
        m[p] = (byte) v; m[p + 1] = (byte) (v >> 8);
    }

    static boolean DBG;
    static java.lang.reflect.Field screenField;
    static void findScreen() {
        screen = 0;
        try {
            int f = screenField.getInt(wipi);
            if (f == 0) return;
            int s = cpu.rd32(f);
            screenPitch = cpu.rd32(s + 16);
            screenH = cpu.rd32(s + 12);
            screen = o(cpu.rd32(cpu.rd32(s + 24))) + 8;
        } catch (Exception e) { HD = false; }
    }
    static boolean draw(Cpu c) { // 3405c
        if (DBG) { int q = o(c.rd32(c.r[13] + 4)), st = c.rd32(c.r[13] + 8); if (st == 0 && m[q + 1] == 0 && m[q] > 32) System.out.println("ONE " + (char) m[q] + " lr " + Integer.toHexString(c.r[14] - IMG) + " x" + c.r[1] + " y" + c.r[2] + " small" + c.rd32(c.r[13]) + " al" + c.rd32(c.r[13] + 20) + " col" + Integer.toHexString(c.rd32(c.r[13] + 24))); }
        int sp = c.r[13];
        int surf = c.r[0], px = c.r[1], y = c.r[2], maxw = c.r[3];
        int small = c.rd32(sp), text = o(c.rd32(sp + 4)), start = c.rd32(sp + 8), skip = c.rd32(sp + 12);
        int limit = c.rd32(sp + 16), align = c.rd32(sp + 20), col = c.rd32(sp + 24);
        if (c.rd8(g(0x270)) == 0) return true;
        if (c.rd8(g(0x248)) == 0 || surf == 0 || cpu.rd32(cpu.rd32(surf) + 8) <= 0) return false;
        int s = c.rd32(surf);
        int pitch = c.rd32(s + 16), clipR = c.rd32(s + 8), clipB = c.rd32(s + 12);
        if (pitch / clipR != 2) return false;
        int fb = o(c.rd32(c.rd32(s + 24))) + 8;
        findScreen(); if (DBG && fb != screen) System.out.println("text off screen " + fb + " " + screen);
        boolean codes = col == -1;
        int cur = codes ? c.rd32(g(0x250)) : col;
        if (codes) for (int i = 0; i < start; i++) { int k = colour(m[text + i] & 255); if (k >= 0) cur = rgb(k); }
        boolean tiny = smallText(text, start, small);
        int adv = tiny ? 4 : 6;
        if (small != 0 && !tiny) y -= 2;
        boolean hd = HD && !tiny && fb == screen && screen != 0;
        if (HD && fb == screen && screen != 0 && limit - start >= 1) {
            int id = label(text, start, px, y, tiny);
            if (id != 0) { record(id, px, y, cur, clipR, clipB); setColour(cur); return true; }
        }
        int big = o(c.rd32(c.rd32(g(0x268)))) + 8 - 352, little = o(c.rd32(c.rd32(g(0x26c)))) + 8 - 256;
        int i = start;
        while (i < limit && m[text + i] != 0) {
            line(text, i, 1 << 20, maxw, adv);
            int stop = Math.min(next, limit), e = end;
            float x = px;
            if (align == 1) x -= widthF / 2; else if (align == 2) x -= widthF;
            if (!hd) x = (int) Math.floor(x);
            boolean lead = true;
            for (; i < stop; i++) {
                int ch = m[text + i] & 255, k = colour(ch);
                if (k >= 0) { if (codes) cur = rgb(k); continue; }
                if (ch == ';' || i >= e) continue;
                if (ch == ' ') { if (!lead) x += space(adv); continue; }
                lead = false;
                if (ch == '=') { x += 4; continue; }
                if (i >= start + skip) {
                    boolean vi = ch >= 128;
                    int xi = (int) x;
                    if (hd && record(ch, x, y, cur, clipR, clipB)) { }
                    else if (tiny) glyph(m, little + ch * 8, 8, xi, y, cur, fb, pitch, clipR, clipB);
                    else if (vi) glyph(glyphs, (ch - 128) * 11, 11, xi, y, cur, fb, pitch, clipR, clipB);
                    else glyph(m, big + ch * 11, 11, xi, y, cur, fb, pitch, clipR, clipB);
                }
                x += adv(ch, adv);
            }
            y += LINE;
        }
        setColour(cur);
        return true;
    }

    static void glyph(byte[] src, int at, int rows, int x, int y, int col, int fb, int pitch, int r, int b) {
        if (at < 0 || at + rows > src.length) return;
        for (int j = 0; j < rows; j++) {
            int bits = src[at + j] & 255;
            if (bits == 0 || y + j < 0 || y + j >= b) continue;
            int p = fb + (y + j) * pitch + x * 2;
            for (int i = 0; i < 6; i++, p += 2)
                if ((bits & (128 >> i)) != 0 && x + i >= 0 && x + i < r) { m[p] = (byte) col; m[p + 1] = (byte) (col >> 8); }
        }
    }

    interface F { boolean at(Cpu c); }
    static void hook(int off, final F f) {
        cpu.addIntercept(IMG + off, new Cpu.Intercept() { public boolean at(Cpu c) { return f.at(c); } });
    }

    public static void install(Wipi w) {
        cpu = w.cpu; m = cpu.mem; wipi = w; recs.clear();
        try { screenField = Wipi.class.getDeclaredField("screenF"); screenField.setAccessible(true); } catch (Exception e) { HD = false; }
        byte[] t = w.env.loadResource("/vi.wid");   // 256 lần {chữ UTF-16, bề rộng x64}
        for (int i = 0; i < 256; i++) {
            chars[i] = (char) ((t[i * 4] & 255) << 8 | t[i * 4 + 1] & 255);
            wide[i] = ((t[i * 4 + 2] & 255) << 8 | t[i * 4 + 3] & 255) / 64f;
        }
        wrapShade();
        lead = null;
        setCentre(CENTRE);
        glyphs = w.env.loadResource("/vi.fnt");
        hook(0x33f74, new F() { public boolean at(Cpu c) { return measure(c); } });
        hook(0x3495c, new F() { public boolean at(Cpu c) { return fit(c); } });
        hook(0x34a08, new F() { public boolean at(Cpu c) { return reveal(c); } });
        hook(0x3405c, new F() { public boolean at(Cpu c) { return draw(c); } });
        Coop.install();
    }
}
