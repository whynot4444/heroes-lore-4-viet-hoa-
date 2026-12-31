package vn.viethoa.hl4;

import wipi.Cpu;

import java.io.*;
import java.util.*;
import java.util.zip.*;

/** Phần chơi chung chạm vào bộ nhớ game: vị trí, hình nhân vật, quái, PvP. Chỉ gọi từ luồng game. */
final class Coop {
    interface Say { void say(String text); }

    private static final int STATE = 1, SPRITE = 2, MON = 3, HIT = 4, PVP = 5, LOSE = 6, WANT = 7, NAME = 8;
    private static Cpu cpu;
    private static byte[] m;
    static volatile Link link;
    static Say say = new Say() { public void say(String t) { } };
    static volatile boolean pvp;                 // mình có đồng ý đánh nhau không; hai máy cùng bật thì mới có tác dụng
    static int frame;

    // ---- bạn chơi ----
    static final class Mate {
        int scene, side, map, x, y, key, hp, max, level, state, alive;   // alive: khung hình gần nhất còn tin
        boolean pvp, busy;
        float sx, sy;                            // vị trí đang vẽ, đi mượt tới x, y
    }
    static final Mate mate = new Mate();
    static final class Pic { int key, ox, oy, w, h; short[] rgb; byte[] a; int hash, at; }
    private static final int CACHE = 400;
    private static Map<Integer, Pic> cache() {
        return new LinkedHashMap<Integer, Pic>(64, .75f, true) { protected boolean removeEldestEntry(Map.Entry<Integer, Pic> e) { return size() > CACHE; } };
    }
    private static Map<Integer, Pic> pics = cache(), mine = cache();
    private static Pic lastPic;
    private static Link seen;

    private static int g(int off) { return cpu.rd32(Hooks.GOT + off); }
    private static int s8(int a) { return (byte) cpu.rd8(a); }
    private static int call(int off, int a, int b, int c, int d, int... more) { return cpu.callN(Hooks.IMG + off | 1, a, b, c, d, more.length == 0 ? null : more); }
    private static int hero() { return g(0x448); }

    static void install() {
        cpu = Hooks.cpu; m = Hooks.m; drawing = applying = false; lastArea = 0; mons.clear(); mate.alive = -1000; frame = 0; Trade.install();
        hook(0x36168, new Hooks.F() { public boolean at(Cpu c) { heroDraw(c); return false; } });
        hook(0x69f7c, new Hooks.F() { public boolean at(Cpu c) { if (!drawing && together()) { if (!shown) drawMate(); if (fresh) tag(); } shown = fresh = false; return false; } });
        hook(0x5afb0, new Hooks.F() { public boolean at(Cpu c) { before(c.rd32(c.r[0] + 12), c.r[1], c.r[2]); return false; } });
        hook(0x5a568, new Hooks.F() { public boolean at(Cpu c) { return steer(c.r[0], true); } });
        hook(0x5c0b0, new Hooks.F() { public boolean at(Cpu c) { return steer(c.r[0], false); } });
        hook(0x5a9e4, new Hooks.F() { public boolean at(Cpu c) { hurt(c); return false; } });
        hook(0x385dc, new Hooks.F() { public boolean at(Cpu c) { int l = c.r[14] - Hooks.IMG; if (l >= 0x3a020 && l < 0x3a900 && c.r[0] == hero()) swing = c.r[2]; return false; } });
        hook(0x41690, new Hooks.F() { public boolean at(Cpu c) { if (swing != 0) { int s = swing; swing = 0; strike(s); } return false; } });
        hook(0x3a140, new Hooks.F() { public boolean at(Cpu c) { strike(c.r[1]); return false; } });
    }
    static int faults;
    /** Lỗi ở phần chơi chung chỉ làm mất phần đó, không làm dừng game. */
    private static void hook(int off, final Hooks.F f) {
        Hooks.hook(off, new Hooks.F() { public boolean at(Cpu c) {
            if (faults > 20) return false;
            try { return f.at(c); } catch (RuntimeException e) { faults++; if (DBG) e.printStackTrace(); return false; }
        } });
    }
    static boolean on() { Link l = link; return l != null && l.connected; }
    /** Bạn đang ở cùng bản đồ và còn gửi tin. */
    static boolean together() { return on() && frame - mate.alive < 60 && mate.map == mapKey() && mate.map != 0; }
    private static boolean sameScene() { return together() && mate.scene == scene() && mate.side == side(); }

    private static int scene() { return cpu.rd32(g(0x18) + 0x2dc); }
    private static int side() { int h = hero(); return cpu.valid(h, 0x200) ? cpu.rd8(h + 0x167) / 2 : -1; }
    /** Cùng tên khu và cùng kích thước thì coi là cùng một bản đồ, dù đang chơi Tyr hay Lurein. */
    static int mapKey() {
        int a = g(0x18);
        if (!cpu.valid(a, 0x360)) return 0;
        int h = cpu.rd32(a + 0x84) * 31 + cpu.rd32(a + 0x88);
        for (int k = 0x288; k <= 0x28c; k += 4) {
            int s = cpu.rd32(a + k);
            for (int i = 0; i < 60 && cpu.valid(s + i, 1); i++) { int c = cpu.rd8(s + i); if (c == 0) break; h = h * 31 + c; }
        }
        return h == 0 ? 1 : h;
    }
    /** Chữ thường sang bảng mã của game; chữ không có thì bỏ. */
    static int[] code(String s) {
        int[] o = new int[s.length()]; int n = 0;
        for (int i = 0; i < s.length(); i++) for (int k = 32; k < 256; k++) if (Hooks.chars[k] == s.charAt(i)) { o[n++] = k; break; }
        return Arrays.copyOf(o, n);
    }

    // ---- mỗi khung hình ----
    static void tick() {
        try { tick0(); } catch (RuntimeException e) { faults++; if (DBG) e.printStackTrace(); }
    }
    private static void tick0() {
        frame++;
        Link l = link;
        if (l == null) { Trade.tick(); return; }
        if (l != seen) { seen = l; reset(); }
        for (byte[] b; (b = l.inbox.poll()) != null; ) try { read(b); } catch (IOException | RuntimeException e) { /* gói hỏng: bỏ */ }
        if (!l.connected) { if (linked) { linked = false; reset(); Trade.lost(); } Trade.tick(); return; }
        if (!linked) { linked = true; reset(); }
        Trade.tick();
        int h = hero(), a = g(0x18);
        if (!cpu.valid(h, 0xd00) || !cpu.valid(a, 0x360)) return;
        int area = scene() * 4 + side();
        if (area != lastArea) { lastArea = area; mons.clear(); mate.sx = mate.x; mate.sy = mate.y; }
        mate.sx += (mate.x - mate.sx) * .45f; mate.sy += (mate.y - mate.sy) * .45f;
        if (Math.abs(mate.x - mate.sx) + Math.abs(mate.y - mate.sy) > 90) { mate.sx = mate.x; mate.sy = mate.y; }
        if ((frame & 1) == 0) sendState(h);
        collect();
        if (sameScene()) { judge(); if ((frame & 1) == 1) sendMons(); }
        if (beaten > 0 && --beaten == 0) { cpu.wr32(h + 0xa4, Math.max(cpu.rd32(h + 0xa4), cpu.rd32(h + 0xa8) / 2)); }
    }
    /** Báo cho máy kia biết mình vừa đổi tên. */
    static void rename() { if (on()) try { begin(NAME).writeUTF(link.name); done(); } catch (IOException ignored) { } }
    private static boolean linked;
    private static int lastArea, beaten;
    private static void reset() { pics = cache(); mine = cache(); lastPic = null; mons.clear(); mate.alive = -1000; mate.pvp = false; beaten = 0; asked.clear(); faults = 0; }

    private static DataOutputStream out; private static ByteArrayOutputStream bytes;
    private static DataOutputStream begin(int type) throws IOException { bytes = new ByteArrayOutputStream(64); out = new DataOutputStream(bytes); out.writeByte(type); return out; }
    private static void done() { Link l = link; if (l != null) l.send(bytes.toByteArray()); }

    private static void sendState(int h) {
        try {
            DataOutputStream o = begin(STATE);
            boolean inMap = cpu.rd32(h + 8) > 0 || cpu.rd32(h + 12) > 0;
            o.writeInt(scene()); o.writeByte(side()); o.writeInt(inMap ? mapKey() : 0);
            o.writeShort(cpu.rd32(h + 8)); o.writeShort(cpu.rd32(h + 12)); o.writeInt(key(h));
            o.writeInt(cpu.rd32(h + 0xa4)); o.writeInt(cpu.rd32(h + 0xa8)); o.writeByte(cpu.rd8(h + 0x94)); o.writeByte(cpu.rd8(h + 0x162));
            o.writeBoolean(pvp && beaten == 0); o.writeBoolean(frame - moved > 8);
            done();
        } catch (IOException ignored) { }
    }
    private static int moved;                    // khung hình gần nhất game có tính quái; mở menu thì đứng yên
    private static int key(int h) { return cpu.rd8(h + 0x163) << 16 | cpu.rd8(h + 0x164) << 8 | cpu.rd8(h + 0x8e); }

    private static void read(byte[] b) throws IOException {
        DataInputStream d = new DataInputStream(new ByteArrayInputStream(b));
        int type = d.readByte();
        if (type >= Trade.ASK) { Trade.read(type, d); return; }
        switch (type) {
            case STATE: {
                boolean had = together();
                Mate q = mate;
                q.scene = d.readInt(); q.side = d.readByte(); int map = d.readInt();
                q.x = d.readShort(); q.y = d.readShort(); q.key = d.readInt(); q.hp = d.readInt(); q.max = Math.max(1, d.readInt()); q.level = d.readUnsignedByte(); q.state = d.readByte();
                q.pvp = d.readBoolean(); q.busy = d.readBoolean(); q.map = map; q.alive = frame;
                if (!had) { q.sx = q.x; q.sy = q.y; if (together()) say.say(link.friend + (sameScene() ? " đang ở cùng khu" : " ở cùng khu nhưng khác đoạn truyện, quái của ai nấy đánh")); }
                if (!pics.containsKey(q.key) && together()) want(q.key);
                break;
            }
            case NAME: {
                String n = d.readUTF().trim();
                if (n.isEmpty() || n.equals(link.friend)) break;
                String old = link.friend;
                link.friend = n.length() > 16 ? n.substring(0, 16) : n;
                say.say(old + " đổi tên thành " + link.friend);
                break;
            }
            case WANT: { mine.remove(d.readInt()); break; }
            case SPRITE: {
                Pic p = new Pic();
                p.key = d.readInt(); p.ox = d.readShort(); p.oy = d.readShort(); p.w = d.readUnsignedByte(); p.h = d.readUnsignedByte();
                int n = p.w * p.h; if (n == 0) return;
                byte[] raw = new byte[n * 3];
                DataInputStream z = new DataInputStream(new InflaterInputStream(d)); z.readFully(raw);
                p.rgb = new short[n]; p.a = new byte[n];
                for (int i = 0; i < n; i++) { p.a[i] = raw[i]; p.rgb[i] = (short) (raw[n + i] & 255 | raw[2 * n + i] << 8); }
                pics.put(p.key, p); asked.remove(p.key);
                break;
            }
            case MON: readMons(d); break;
            case HIT: {
                int scene = d.readInt(), side = d.readByte(), i = d.readUnsignedByte(), dmg = d.readInt();
                if (scene == scene() && side == side() && dmg > 0) harm(mons.get(i), dmg);
                break;
            }
            case PVP: {
                int atk = d.readInt(), h = hero(), def = cpu.rd16(h + 0xdc) + cpu.rd16(h + 0xd4), hp = cpu.rd32(h + 0xa4);
                if (!pvp || !mate.pvp || beaten > 0 || hp <= 0 || !together() || atk <= 0 || atk > 100000) break;
                int dmg = Math.max(1, (int) ((long) atk * atk / (atk + def) * (85 + dice.nextInt(31)) / 100));
                boolean lose = dmg >= hp - 1;
                if (lose) dmg = hp - 1;
                if (dmg > 0) call(0x7458, -dmg, 0, 0, 0);
                call(0x5108, h, 4, 0, dmg);
                if (lose) { beaten = 150; begin(LOSE); done(); say.say("Bạn thua " + link.friend); }
                break;
            }
            case LOSE: say.say("Bạn thắng " + link.friend + "!"); break;
            default:
        }
    }
    private static final Random dice = new Random();
    private static final Map<Integer, Integer> asked = new HashMap<>();
    private static void want(int key) throws IOException {
        Integer t = asked.get(key);
        if (t != null && frame - t < 40) return;
        asked.put(key, frame); begin(WANT).writeInt(key); done();
    }

    // ---- hình nhân vật ----
    private static boolean drawing, shown, fresh;
    private static int camX, camY;
    private static void heroDraw(Cpu c) {
        if (drawing || !on() || c.r[0] != hero()) return;
        camX = c.r[1]; camY = c.r[2];
        Hooks.findScreen();
        if (Hooks.screen == 0) return;
        int h = c.r[0], k = key(h);
        if (together() || frame - mate.alive < 60) {
            Pic p = mine.get(k);
            if (p == null || frame - p.at > 400) grab(h, k, p);
        }
        if (!together()) return;
        before(cpu.rd32(h + 12), camX, camY);
        fresh = true;
    }
    /** Game vẽ từ xa tới gần: bạn được vẽ ngay trước vật đầu tiên đứng thấp hơn. */
    private static void before(int y, int cx, int cy) {
        if (shown || drawing || y <= mate.sy || !together()) return;
        Hooks.findScreen();
        if (Hooks.screen == 0) return;
        camX = cx; camY = cy;
        drawMate();
    }
    private static final int RX = 84, UP = 104, DOWN = 68;
    /** Vẽ nhân vật hai lần lên nền đen và nền trắng để tách riêng hình và độ trong suốt. */
    private static void grab(int h, int k, Pic old) {
        int W = Hooks.screenPitch / 2, H = Hooks.screenH, cx = cpu.rd32(h + 8) + camX, cy = cpu.rd32(h + 12) + camY;
        int x0 = Math.max(0, cx - RX), x1 = Math.min(W, cx + RX), y0 = Math.max(0, cy - UP), y1 = Math.min(H, cy + DOWN), w = x1 - x0, n = y1 - y0;
        if (w < 40 || n < 40) return;
        byte[] keep = new byte[w * 2 * n], self = Arrays.copyOfRange(m, Hooks.o(h), Hooks.o(h) + 0xd00);
        short[] dark = new short[w * n], light = new short[w * n];
        for (int y = 0; y < n; y++) System.arraycopy(m, Hooks.screen + (y0 + y) * Hooks.screenPitch + x0 * 2, keep, y * w * 2, w * 2);
        drawing = true;
        try {
            for (int pass = 0; pass < 2; pass++) {
                for (int y = 0; y < n; y++) { int p = Hooks.screen + (y0 + y) * Hooks.screenPitch + x0 * 2; Arrays.fill(m, p, p + w * 2, (byte) -pass); }
                call(0x36168, h, camX, camY, 0);
                System.arraycopy(self, 0, m, Hooks.o(h), self.length);
                short[] to = pass == 0 ? dark : light;
                for (int y = 0; y < n; y++) for (int x = 0; x < w; x++) to[y * w + x] = Hooks.px(Hooks.screen + (y0 + y) * Hooks.screenPitch + (x0 + x) * 2);
            }
        } finally {
            drawing = false;
            for (int y = 0; y < n; y++) System.arraycopy(keep, y * w * 2, m, Hooks.screen + (y0 + y) * Hooks.screenPitch + x0 * 2, w * 2);
        }
        int l = w, r = -1, t = n, b = -1;
        for (int y = 0; y < n; y++) for (int x = 0; x < w; x++) { int i = y * w + x; if (dark[i] != 0 || light[i] != -1) { l = Math.min(l, x); r = Math.max(r, x); t = Math.min(t, y); b = Math.max(b, y); } }
        if (r < 0) return;
        Pic p = new Pic();
        p.key = k; p.w = r - l + 1; p.h = b - t + 1; p.ox = x0 + l - cx; p.oy = y0 + t - cy;
        // sát mép màn hình thì hình có thể bị cụt: chụp lại sớm hơn
        p.at = cx - RX < 0 || cx + RX > W || cy - UP < 0 || cy + DOWN > H ? frame - 340 : frame;
        int q = p.w * p.h;
        byte[] raw = new byte[q * 3];
        for (int y = 0, i = 0; y < p.h; y++) for (int x = 0; x < p.w; x++, i++) {
            int s = (y + t) * w + x + l, d = dark[s], see = (light[s] >> 5 & 63) - (d >> 5 & 63);
            raw[i] = (byte) Math.max(0, Math.min(63, 63 - see)); raw[q + i] = (byte) d; raw[2 * q + i] = (byte) (d >> 8);
        }
        p.hash = Arrays.hashCode(raw) * 31 + p.ox * 1000 + p.oy;
        mine.put(k, p);
        if (old != null && old.hash == p.hash) return;
        try {
            DataOutputStream o = begin(SPRITE);
            o.writeInt(k); o.writeShort(p.ox); o.writeShort(p.oy); o.writeByte(p.w); o.writeByte(p.h);
            DeflaterOutputStream z = new DeflaterOutputStream(o); z.write(raw); z.finish();
            done();
        } catch (IOException ignored) { }
    }
    private static void drawMate() {
        shown = true;
        Pic p = pics.get(mate.key);
        if (p == null) p = lastPic; else lastPic = p;
        if (p != null) blit(p, Math.round(mate.sx) + camX + p.ox, Math.round(mate.sy) + camY + p.oy);
    }
    private static void tag() {
        int x = Math.round(mate.sx) + camX, y = Math.round(mate.sy) + camY, top = y - 50, W = Hooks.screenPitch / 2;
        if (top < 30) top = y + 18;              // sát mép trên thì bị thanh máu quái che: đưa xuống dưới chân
        // thanh máu
        int full = 26, fill = Math.max(0, Math.min(full, (int) ((long) mate.hp * full / mate.max)));
        for (int j = -1; j <= 2; j++) for (int i = -1; i <= full; i++) {
            boolean in = j >= 0 && j < 2 && i >= 0 && i < full;
            dot(x - full / 2 + i, top + j, !in ? 0 : i < fill ? mate.pvp && pvp ? 0xfa8a : 0x4fea : 0x39e7);
        }
        // tên
        int[] s = code(link.friend);
        float w = 0; for (int c : s) w += c == 32 ? 3 : Hooks.adv(c, 6);
        float at = x - w / 2;
        if (Hooks.HD && x > 20 && x < W - 20 && top > 14 && top < Hooks.screenH - 20) for (int c : s) { if (c != 32) Hooks.record(c, at, top - 13, mate.pvp && pvp ? 0xfd8c : 0xcff9, W, Hooks.screenH); at += c == 32 ? 3 : Hooks.adv(c, 6); }
    }
    private static void dot(int x, int y, int c) {
        if (x < 0 || y < 0 || x >= Hooks.screenPitch / 2 || y >= Hooks.screenH) return;
        int p = Hooks.screen + y * Hooks.screenPitch + x * 2; m[p] = (byte) c; m[p + 1] = (byte) (c >> 8);
    }
    private static void blit(Pic p, int x0, int y0) {
        int W = Hooks.screenPitch / 2, H = Hooks.screenH;
        for (int y = Math.max(0, -y0); y < p.h && y0 + y < H; y++) {
            int q = Hooks.screen + (y0 + y) * Hooks.screenPitch + (x0 + Math.max(0, -x0)) * 2, i = y * p.w + Math.max(0, -x0);
            for (int x = Math.max(0, -x0); x < p.w && x0 + x < W; x++, i++, q += 2) {
                int a = p.a[i], c = p.rgb[i];
                if (a == 0 && c == 0) continue;
                if (a < 63) {
                    int d = Hooks.px(q), k = 63 - a;
                    int r = Math.min(31, (c >> 11 & 31) + (d >> 11 & 31) * k / 63), g = Math.min(63, (c >> 5 & 63) + (d >> 5 & 63) * k / 63), b = Math.min(31, (c & 31) + (d & 31) * k / 63);
                    c = r << 11 | g << 5 | b;
                }
                m[q] = (byte) c; m[q + 1] = (byte) (c >> 8);
            }
        }
    }

    // ---- quái ----
    /** Chủ phòng giữ máu của mọi con. Ai đứng gần con nào thì máy đó điều khiển nó, máy kia chỉ vẽ theo. */
    static final class Mon {
        int obj, i, seen;
        boolean theirs;                          // máy kia đang điều khiển
        int x, y, state, anim, dir, pic, got = -1000;
        float sx, sy;
        int hp = -1, hitAt = -1000, diedAt;              // máu theo chủ phòng, lần cuối chính máy này đánh trúng
        boolean known, live;                     // chủ phòng báo còn sống
    }
    static final Map<Integer, Mon> mons = new HashMap<>();
    private static final Map<Integer, Mon> byObj = new HashMap<>();
    private static boolean applying;
    private static boolean dead(int o) { return cpu.rd32(o + 0xa4) <= 0 || s8(o + 0x162) == 4; }

    private static void collect() {
        byObj.clear();
        int n = cpu.rd32(g(0x2c));
        for (int k = 0; n != 0 && k < 300 && cpu.valid(n, 24); k++, n = cpu.rd32(n + 4)) {
            if (s8(n + 0x14) != 3) continue;
            int o = cpu.rd32(n + 16);
            if (!cpu.valid(o, 0x410) || (short) cpu.rd16(o + 0x15c) == 0xff) continue;
            int i = cpu.rd8(o + 0x168);
            Mon q = mons.get(i);
            if (q == null) { q = new Mon(); q.i = i; mons.put(i, q); }
            if (q.obj != o) { q.obj = o; q.theirs = false; q.got = -1000; }
            q.seen = frame; byObj.put(o, q);
        }
    }
    private static boolean friendRuns() { return !mate.busy; }
    private static void judge() {
        int h = hero(), hx = cpu.rd32(h + 8), hy = cpu.rd32(h + 12);
        boolean host = link.host;
        for (Mon q : mons.values()) {
            if (q.seen != frame) continue;
            int o = q.obj, x = cpu.rd32(o + 8), y = cpu.rd32(o + 12);
            if (host) {
                int me = Math.abs(x - hx) + Math.abs(y - hy), they = Math.abs(x - mate.x) + Math.abs(y - mate.y);
                if (q.theirs ? me + 24 < they : they + 24 < me) q.theirs = !q.theirs;
                if (!friendRuns()) q.theirs = false; else if (frame - moved > 8) q.theirs = true;
            } else if (!friendRuns()) q.theirs = false;
            boolean gone = dead(o);
            if (!gone || q.diedAt == 0) q.diedAt = gone ? frame : 0;
            if (!host && q.known) {
                if (q.live && !gone && frame - q.hitAt > 12 && q.hp > 0 && cpu.rd32(o + 0xa4) != q.hp) cpu.wr32(o + 0xa4, Math.min(q.hp, cpu.rd32(o + 0xa8)));
                int wait = cpu.rd16(o + 0x1e0);
                if (gone && s8(o + 0x162) == 4) {
                    if (!q.live && wait > 0 && wait < 3) cpu.wr16(o + 0x1e0, 3);               // đợi chủ phòng cho sống lại
                    else if (q.live && frame - q.diedAt > 60 && wait > 2) cpu.wr16(o + 0x1e0, 2);
                }
            }
        }
    }
    private static void sendMons() {
        try {
            DataOutputStream o = begin(MON);
            o.writeInt(scene()); o.writeByte(side());
            boolean host = link.host;
            for (Mon q : mons.values()) {
                if (q.seen != frame || !host && q.theirs) continue;
                int p = q.obj;
                o.writeByte(q.i); o.writeByte((q.theirs ? 1 : 0) | (dead(p) ? 2 : 0));
                o.writeShort(cpu.rd32(p + 8)); o.writeShort(cpu.rd32(p + 12)); o.writeInt(cpu.rd32(p + 0xa4));
                o.writeByte(cpu.rd8(p + 0x162)); o.writeByte(cpu.rd8(p + 0x163)); o.writeByte(cpu.rd8(p + 0x164)); o.writeByte(cpu.rd8(p + 0x8e));
            }
            done();
        } catch (IOException ignored) { }
    }
    private static void readMons(DataInputStream d) throws IOException {
        if (d.readInt() != scene() || d.readByte() != side()) return;
        boolean host = link.host;
        while (d.available() >= 14) {
            int i = d.readUnsignedByte(), f = d.readByte(), x = d.readShort(), y = d.readShort(), hp = d.readInt(), st = d.readByte(), an = d.readUnsignedByte(), dir = d.readUnsignedByte(), pic = d.readUnsignedByte();
            Mon q = mons.get(i);
            if (q == null || frame - q.seen > 3) continue;
            boolean live = (f & 2) == 0;
            if (!host) {
                q.theirs = (f & 1) == 0;
                boolean died = q.known && q.live && !live;
                q.hp = hp; q.known = true; q.live = live;
                if (died && !dead(q.obj)) harm(q, 1 << 28);
            } else if (!q.theirs) continue;
            if (frame - q.got > 30) { q.sx = x; q.sy = y; }
            q.x = x; q.y = y; q.state = st; q.anim = an; q.dir = dir; q.pic = pic; q.got = frame;
        }
    }
    /** Trả true: con này do máy kia điều khiển, game bỏ qua phần tính của nó. */
    private static boolean steer(int o, boolean first) {
        moved = frame;
        if (!sameScene()) return false;
        Mon q = byObj.get(o);
        if (q == null || !q.theirs || frame - q.got > 20 || dead(o)) return false;
        if (q.state == 4) return true;
        if (first) {
            q.sx += (q.x - q.sx) * .5f; q.sy += (q.y - q.sy) * .5f;
            if (Math.abs(q.x - q.sx) + Math.abs(q.y - q.sy) > 80) { q.sx = q.x; q.sy = q.y; }
            cpu.wr32(o + 8, Math.round(q.sx)); cpu.wr32(o + 12, Math.round(q.sy));
            m[Hooks.o(o) + 0x162] = (byte) (q.state == 2 ? 0 : q.state);
            m[Hooks.o(o) + 0x163] = (byte) q.anim; m[Hooks.o(o) + 0x164] = (byte) q.dir; m[Hooks.o(o) + 0x8e] = (byte) q.pic;
        }
        return true;
    }
    /** Máy này vừa đánh trúng quái: báo cho máy kia trừ cùng số máu. */
    private static void hurt(Cpu c) {
        if (applying || !sameScene() || c.r[1] >= 0) return;
        Mon q = byObj.get(c.r[0]);
        if (q == null) return;
        int hp = cpu.rd32(q.obj + 0xa4);
        if (hp <= 0) return;
        q.hitAt = frame;
        try { DataOutputStream o = begin(HIT); o.writeInt(scene()); o.writeByte(side()); o.writeByte(q.i); o.writeInt(-c.r[1]); done(); } catch (IOException ignored) { }
    }
    private static void harm(Mon q, int dmg) {
        if (q == null || frame - q.seen > 3 || dead(q.obj)) return;
        int hp = cpu.rd32(q.obj + 0xa4);
        applying = true;
        try {
            if (dmg < 1 << 28) call(0x5108, q.obj, 0, 0, dmg);
            call(0x5a9e4, q.obj, -Math.min(dmg, hp), -1, 0, 0);
        } finally { applying = false; }
    }

    // ---- đánh nhau ----
    static boolean DBG;
    private static int swing, struck = -100;
    private static void strike(int r) {
        if (!pvp || !mate.pvp || !together() || beaten > 0 || !cpu.valid(r, 16)) return;
        int x = cpu.rd32(r), y = cpu.rd32(r + 4), w = cpu.rd32(r + 8), h = cpu.rd32(r + 12);
        if (DBG) System.out.println("STRIKE f" + frame + " rect " + x + "," + y + " " + w + "x" + h + " mate " + mate.x + "," + mate.y + " lr " + Integer.toHexString(cpu.r[14] - Hooks.IMG));
        if (w <= 0 || h <= 0 || w > 500 || h > 500) return;
        int me = hero(), bx = mate.x + cpu.rd32(me + 0x28), by = mate.y + cpu.rd32(me + 0x2c), bw = Math.max(16, cpu.rd32(me + 0x30)), bh = Math.max(16, cpu.rd32(me + 0x34));   // khung thân như game dùng cho mình
        if (x > bx + bw || x + w < bx || y > by + bh || y + h < by) return;
        if (frame - struck < 8) return;
        struck = frame;
        try { begin(PVP).writeInt(cpu.rd16(hero() + 0xe2)); done(); } catch (IOException ignored) { }
    }
}
