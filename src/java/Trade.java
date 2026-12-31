package vn.viethoa.hl4;

import wipi.Cpu;

import java.io.*;
import java.util.*;

/** Trao đổi đồ và tiền giữa hai máy. Chỉ gọi từ luồng game; giao diện đọc bản chụp View. */
final class Trade {
    /** Bản chụp để vẽ giao diện. */
    static final class View {
        boolean open;                            // hai bên đang trong cuộc trao đổi
        boolean asked;                           // bạn vừa rủ, mình chưa trả lời
        List<Item> bag = new ArrayList<>();      // đồ trong túi có thể đưa
        List<String> theirs = new ArrayList<>();
        int gold, myGold, theirGold, free, picked;
        boolean meLock, theyLock, sending;
    }
    static final class Item { int obj, type, id, count, give; String name; }
    interface Ui { void trade(View v); }

    static final int ASK = 20, OFFER = 21, LOCK = 22, GIVE = 23, GOT = 24, CLOSE = 25;
    private static final int SIZE = 0x268, BODY = 0x20, GOLD = 0x9d4, MAX_GOLD = 999999999;
    static Ui ui = new Ui() { public void trade(View v) { } };
    private static Cpu cpu; private static byte[] m;
    private static int buffer;
    private static View v = new View();
    private static int myVer, theirVer;
    private static final Random ids = new Random();
    // hàng đã rời túi nhưng máy kia chưa báo nhận; rớt mạng quá lâu thì trả lại túi
    private static byte[] pending; private static long pendingId; private static int pendingAt;
    private static final Set<Long> taken = new HashSet<>();

    static void install() { cpu = Hooks.cpu; m = Hooks.m; buffer = 0; pending = null; v = new View(); taken.clear(); }
    private static int call(int off, int a, int b, int c, int d) { return cpu.call(Hooks.IMG + off | 1, a, b, c, d); }
    private static int list() { return call(0x3f780, 0, 0, 0, 0) + 4; }
    private static int hero() { return Hooks.g(0x448); }
    private static int free() { return (byte) call(0x3f7ac, 0, 0, 0, 0); }
    private static int buffer() { if (buffer == 0) buffer = Hooks.wipi.heapAlloc(1024); return buffer; }
    private static boolean inGame() { int h = hero(); return cpu.valid(h, 0xd00) && Coop.mapKey() != 0 && cpu.rd32(h + 0xa8) > 0; }

    private static String name(int item) {
        int b = buffer();
        Arrays.fill(m, Hooks.o(b), Hooks.o(b) + 512, (byte) 0);
        call(0x2958c, item, b, 0, 0);
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 80; i++) { int c = cpu.rd8(b + i); if (c == 0) break; if (Hooks.colour(c) < 0) s.append(Hooks.chars[c]); }
        return s.toString().trim();
    }
    private static List<Item> bag() {
        List<Item> l = new ArrayList<>();
        int n = cpu.rd32(list());
        for (int k = 0; n != 0 && k < 200 && cpu.valid(n, SIZE); k++, n = cpu.rd32(n + 4)) {
            int type = (byte) cpu.rd8(n + 0x20), eq = (byte) cpu.rd8(n + 0x24), count = (byte) cpu.rd8(n + 0x25);
            if (type < 0 || type > 11 || eq >= 0 && eq <= 6 || count <= 0) continue;   // đang mặc hoặc đồ nhiệm vụ thì không đưa
            Item i = new Item(); i.obj = n; i.type = type; i.id = (short) cpu.rd16(n + 0x22); i.count = type <= 7 ? 1 : count; i.name = name(n);
            l.add(i);
        }
        return l;
    }
    private static void show() {
        View o = v, c = new View();
        c.open = o.open; c.asked = o.asked; c.theirs = new ArrayList<>(o.theirs); c.myGold = o.myGold; c.theirGold = o.theirGold; c.meLock = o.meLock; c.theyLock = o.theyLock; c.sending = o.sending;
        c.gold = o.gold; c.free = o.free;
        for (Item i : o.bag) { Item j = new Item(); j.obj = i.obj; j.type = i.type; j.id = i.id; j.count = i.count; j.give = i.give; j.name = i.name; c.bag.add(j); if (i.give > 0) c.picked++; }
        ui.trade(c);
    }
    private static ByteArrayOutputStream bytes;
    private static DataOutputStream begin(int type) throws IOException { bytes = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(bytes); o.writeByte(type); return o; }
    private static void done() { Link l = Coop.link; if (l != null) l.send(bytes.toByteArray()); }

    // ---- giao diện gọi, luôn ở luồng game ----
    static void start() {
        if (!Coop.on()) { Coop.say.say("Chưa nối với máy nào"); return; }
        if (!inGame()) { Coop.say.say("Vào game rồi mới trao đổi được"); return; }
        if (v.open || v.sending) { show(); return; }
        boolean answer = v.asked;
        v = new View(); v.open = true; myVer = ids.nextInt(); theirVer = 0; load();
        try { begin(ASK).writeBoolean(answer); done(); } catch (IOException ignored) { }
        offer();
    }
    private static void load() { v.bag = bag(); v.gold = gold(); v.free = free(); }
    private static int gold() { return cpu.rd32(hero() + GOLD); }
    static void pick(int obj, int count) {
        if (!v.open || v.sending) return;
        for (Item i : v.bag) if (i.obj == obj) i.give = Math.max(0, Math.min(i.count, count));
        offer();
    }
    static void money(int g) { if (!v.open || v.sending) return; v.myGold = Math.max(0, Math.min(gold(), g)); offer(); }
    private static void offer() {
        v.meLock = v.theyLock = false; myVer++;
        try {
            DataOutputStream o = begin(OFFER);
            int n = 0; for (Item i : v.bag) if (i.give > 0) n++;
            o.writeInt(myVer); o.writeInt(v.myGold); o.writeByte(n);
            for (Item i : v.bag) if (i.give > 0) o.writeUTF(i.give > 1 ? i.name + " x" + i.give : i.name);
            done();
        } catch (IOException ignored) { }
        show();
    }
    static void lock() {
        if (!v.open || v.sending || v.meLock) return;
        if (!check()) { load(); offer(); Coop.say.say("Túi đồ vừa đổi, xem lại rồi chốt"); return; }
        int need = v.theirs.size(), have = free();
        for (Item i : v.bag) if (i.give >= i.count) have++;
        if (need > have) { Coop.say.say("Túi không đủ chỗ: cần " + need + " ô"); return; }
        v.meLock = true;
        try { DataOutputStream o = begin(LOCK); o.writeInt(myVer); o.writeInt(theirVer); done(); } catch (IOException ignored) { }
        show();
        both();
    }
    static void close() {
        boolean was = v.open || v.asked;
        if (v.sending) return;
        v = new View();
        if (was) try { begin(CLOSE); done(); } catch (IOException ignored) { }
        show();
    }
    /** Mọi món định đưa vẫn còn nguyên trong túi. */
    private static boolean check() {
        if (v.myGold > gold()) return false;
        List<Item> now = bag();
        for (Item i : v.bag) if (i.give > 0) {
            boolean ok = false;
            for (Item j : now) if (j.obj == i.obj && j.type == i.type && j.id == i.id && j.count >= i.give) ok = true;
            if (!ok) return false;
        }
        return true;
    }
    private static void both() {
        if (!v.meLock || !v.theyLock || v.sending) return;
        if (!check()) { load(); offer(); return; }
        try {
            ByteArrayOutputStream b = new ByteArrayOutputStream(); DataOutputStream o = new DataOutputStream(b);
            int n = 0; for (Item i : v.bag) if (i.give > 0) n++;
            o.writeInt(v.myGold); o.writeByte(n);
            for (Item i : v.bag) if (i.give > 0) {
                byte[] raw = Arrays.copyOfRange(m, Hooks.o(i.obj) + BODY, Hooks.o(i.obj) + SIZE);
                raw[5] = (byte) i.give; raw[4] = -1;
                o.write(raw);
            }
            int L = list();
            for (Item i : v.bag) if (i.give > 0) {
                if (i.give >= i.count) call(0x416e4, L, i.obj, 0, 0); else cpu.wr8(i.obj + 0x25, i.count - i.give);
            }
            cpu.wr32(hero() + GOLD, gold() - v.myGold);
            pending = b.toByteArray(); pendingId = ids.nextLong(); pendingAt = Coop.frame;
            v.open = false; v.sending = true;
            send();
        } catch (IOException ignored) { }
        show();
    }
    private static void send() throws IOException { DataOutputStream o = begin(GIVE); o.writeLong(pendingId); o.write(pending); done(); }
    /** Đưa hàng vào túi; trả về số món không còn chỗ. */
    private static int put(DataInputStream d) throws IOException {
        int g = d.readInt(), n = d.readUnsignedByte(), lost = 0;
        if (g < 0 || g > MAX_GOLD) throw new IOException();
        int h = hero();
        cpu.wr32(h + GOLD, (int) Math.min(MAX_GOLD, (long) cpu.rd32(h + GOLD) + g));
        for (int k = 0; k < n; k++) {
            byte[] raw = new byte[SIZE - BODY]; d.readFully(raw);
            int type = raw[0], id = (short) (raw[2] & 255 | raw[3] << 8), count = raw[5];
            if (type < 0 || type > 11 || count < 1 || count > 99 || id < 0) { lost++; continue; }
            if (type > 7) { if (call(0x401fc, 0, type, id, count) != 1) lost++; continue; }
            int L = list(), before = cpu.rd32(L + 8);
            if (call(0x401fc, 0, type, id, 1) != 1 || cpu.rd32(L + 8) != before + 1) { lost++; continue; }
            int it = cpu.rd32(L); while (cpu.rd32(it + 4) != 0) it = cpu.rd32(it + 4);
            if ((byte) cpu.rd8(it + 0x20) != type || (short) cpu.rd16(it + 0x22) != id) continue;
            raw[4] = -1; raw[5] = 1;
            System.arraycopy(raw, 0, m, Hooks.o(it) + BODY, raw.length);   // giữ nguyên cấp rèn, dòng chỉ số, ngọc khảm
        }
        return lost;
    }

    // ---- tin từ máy kia ----
    static void read(int type, DataInputStream d) throws IOException {
        switch (type) {
            case ASK: { boolean answer = d.readBoolean(); if (!v.open && !v.sending && !answer) { v = new View(); v.asked = true; Coop.say.say(Coop.link.friend + " rủ trao đổi đồ"); show(); } else if (v.open) offer(); break; }
            case OFFER: {
                theirVer = d.readInt(); v.theirGold = Math.max(0, d.readInt()); int n = d.readUnsignedByte();
                v.theirs = new ArrayList<>();
                for (int i = 0; i < n; i++) v.theirs.add(d.readUTF());
                v.meLock = v.theyLock = false;
                show(); break;
            }
            case LOCK: { int his = d.readInt(), mine = d.readInt(); if (v.open && his == theirVer && mine == myVer) { v.theyLock = true; show(); both(); } break; }
            case CLOSE: if (v.sending) break; if (v.open) Coop.say.say(Coop.link.friend + " đã thôi trao đổi"); v = new View(); show(); break;
            case GIVE: {
                long id = d.readLong();
                if (!taken.contains(id)) {
                    if (!inGame()) return;                                     // đang ở màn hình khác: để máy kia gửi lại
                    taken.add(id);
                    int lost = put(d);
                    Coop.say.say(lost == 0 ? "Đã nhận đồ từ " + Coop.link.friend : "Túi đầy, mất " + lost + " món");
                }
                begin(GOT).writeLong(id); done();
                break;
            }
            case GOT: if (pending != null && d.readLong() == pendingId) { pending = null; v = new View(); Coop.say.say("Trao đổi xong. Nhớ lưu game nhé"); show(); } break;
            default:
        }
    }
    static void tick() {
        if (pending == null) return;
        int age = Coop.frame - pendingAt;
        if (Coop.on() && age > 0 && age % 60 == 0) try { send(); } catch (IOException ignored) { }
        if (!Coop.on() && age > 3600 && inGame()) {
            try { put(new DataInputStream(new ByteArrayInputStream(pending))); } catch (IOException ignored) { }
            pending = null; v = new View(); Coop.say.say("Mất kết nối: đồ đã trả lại túi"); show();
        }
    }
    static void lost() { if (v.open || v.asked) { v = new View(); show(); } }
}
