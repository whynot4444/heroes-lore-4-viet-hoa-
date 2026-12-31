package vn.viethoa.hl4;

import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** Nối hai máy trong cùng mạng: dò nhau bằng UDP, nói chuyện bằng một kết nối TCP. Không chạm tới bộ nhớ game. */
final class Link {
    static final int PORT = 47514, PROTOCOL = 1, MAX = 1 << 18;
    static final byte[] MAGIC = {'H', 'L', '4', 'V', PROTOCOL};

    interface Events {
        void peers(List<Peer> found);          // danh sách máy tìm thấy vừa đổi
        void asked(Peer from);                 // máy kia xin nối, trả lời bằng accept()/refuse()
        void state(boolean connected, String note);
    }
    static final class Peer {
        final String id, name; final InetAddress at; long seen;
        Peer(String i, String n, InetAddress a) { id = i; name = n; at = a; }
    }

    final String id = Long.toHexString(new Random().nextLong() | 1L << 63);
    volatile String name;
    private final Events events;
    final ConcurrentLinkedQueue<byte[]> inbox = new ConcurrentLinkedQueue<>();
    private final LinkedBlockingQueue<byte[]> outbox = new LinkedBlockingQueue<>(4000);
    private final Map<String, Peer> found = new LinkedHashMap<>();
    private volatile boolean open = true;
    volatile boolean connected, host;
    volatile String friend = "";
    private ServerSocket server;
    private DatagramSocket radio;
    private volatile Socket live, waiting;
    private volatile String friendId = "", waitingName = "", waitingId = "";
    private final int port;
    int to;                                      // cổng của máy kia, chỉ khác khi thử hai bản trên cùng một máy

    Link(String name, Events e) { this(name, e, PORT); }
    Link(String name, Events e, int port) { this.name = name.length() > 16 ? name.substring(0, 16) : name; events = e; this.port = to = port; }

    private static void run(String n, Runnable r) { Thread t = new Thread(r, n); t.setDaemon(true); t.start(); }

    void start() {
        run("lan-nghe", new Runnable() { public void run() { listen(); } });
        run("lan-do", new Runnable() { public void run() { hear(); } });
        run("lan-goi", new Runnable() { public void run() { shout(); } });
    }
    void stop() {
        open = false; connected = false;
        shut(server); if (radio != null) radio.close();
        shut(live); shut(waiting); outbox.clear(); inbox.clear();
    }
    private static void shut(Closeable c) { if (c != null) try { c.close(); } catch (IOException ignored) { } }

    // ---- dò tìm ----
    private byte[] card() throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        DataOutputStream o = new DataOutputStream(b);
        o.write(MAGIC); o.writeUTF(id); o.writeUTF(name);
        return b.toByteArray();
    }
    private void hear() {
        try {
            DatagramSocket s = new DatagramSocket(null);
            s.setReuseAddress(true); s.setBroadcast(true); s.bind(new InetSocketAddress(port));
            radio = s;
            byte[] buf = new byte[256];
            while (open) {
                DatagramPacket p = new DatagramPacket(buf, buf.length);
                s.receive(p);
                Peer q = read(buf, p.getLength(), p.getAddress());
                if (q != null) seen(q);
            }
        } catch (IOException e) { if (open) events.state(connected, "Không dò được mạng: " + e.getMessage()); }
    }
    private Peer read(byte[] b, int n, InetAddress at) {
        try {
            DataInputStream d = new DataInputStream(new ByteArrayInputStream(b, 0, n));
            for (byte k : MAGIC) if (d.readByte() != k) return null;
            String i = d.readUTF(), nm = d.readUTF();
            if (i.equals(id) || i.length() > 20 || nm.length() > 40) return null;
            return new Peer(i, nm, at);
        } catch (IOException e) { return null; }
    }
    private void seen(Peer q) {
        List<Peer> l = null;
        synchronized (found) {
            q.seen = System.currentTimeMillis();
            Peer old = found.put(q.id, q);
            if (old == null || !old.name.equals(q.name) || !old.at.equals(q.at)) l = new ArrayList<>(found.values());
        }
        if (l != null) events.peers(l);
    }
    private void shout() {
        while (open) {
            try {
                DatagramSocket s = radio;
                if (s != null && !connected) {
                    byte[] c = card();
                    for (InetAddress a : targets()) try { s.send(new DatagramPacket(c, c.length, a, port)); } catch (IOException ignored) { }
                }
                List<Peer> l = null;
                synchronized (found) {
                    long now = System.currentTimeMillis(); boolean cut = false;
                    for (Iterator<Peer> it = found.values().iterator(); it.hasNext(); ) if (now - it.next().seen > 6000) { it.remove(); cut = true; }
                    if (cut) l = new ArrayList<>(found.values());
                }
                if (l != null && !connected) events.peers(l);
                if (connected) send(new byte[]{0});
                Thread.sleep(1000);
            } catch (Exception e) { if (!open) return; try { Thread.sleep(1000); } catch (InterruptedException x) { return; } }
        }
    }
    private static Set<InetAddress> targets() {
        Set<InetAddress> a = new LinkedHashSet<>();
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InterfaceAddress i : n.getInterfaceAddresses()) if (i.getBroadcast() != null) a.add(i.getBroadcast());
            }
            a.add(InetAddress.getByName("255.255.255.255"));
        } catch (IOException ignored) { }
        return a;
    }
    /** Địa chỉ của máy này để máy kia gõ tay khi không tự thấy nhau. */
    static String address() {
        String best = "";
        try {
            for (NetworkInterface n : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                if (!n.isUp() || n.isLoopback()) continue;
                for (InetAddress i : Collections.list(n.getInetAddresses()))
                    if (i instanceof Inet4Address && i.isSiteLocalAddress() && (best.isEmpty() || n.getName().matches("(wlan|ap|swlan).*"))) best = i.getHostAddress();
            }
        } catch (IOException ignored) { }
        return best;
    }

    // ---- kết nối ----
    private void listen() {
        try {
            ServerSocket s = new ServerSocket();
            s.setReuseAddress(true); s.bind(new InetSocketAddress(port));
            server = s;
            while (open) {
                final Socket c = s.accept();
                run("lan-khach", new Runnable() { public void run() { greet(c); } });
            }
        } catch (IOException e) { if (open) events.state(false, "Không mở được cổng: " + e.getMessage()); }
    }
    private void greet(Socket c) {
        try {
            c.setSoTimeout(5000);
            Peer p = hello(c);
            if (p == null || connected && !p.id.equals(friendId) || waiting != null) { shut(c); return; }
            if (p.id.equals(friendId)) { c.getOutputStream().write(1); go(c, p, true); return; }   // bạn cũ rớt mạng nối lại
            waiting = c; waitingName = p.name; waitingId = p.id;
            events.asked(p);
        } catch (IOException e) { shut(c); }
    }
    private Peer hello(Socket c) throws IOException {
        byte[] me = card();
        DataOutputStream o = new DataOutputStream(c.getOutputStream());
        o.writeByte(me.length); o.write(me); o.flush();
        DataInputStream d = new DataInputStream(c.getInputStream());
        byte[] b = new byte[d.readUnsignedByte()];
        d.readFully(b);
        return read(b, b.length, c.getInetAddress());
    }
    void accept() {
        final Socket c = waiting; waiting = null;
        if (c == null) return;
        run("lan-dong-y", new Runnable() { public void run() {
            try { c.getOutputStream().write(1); go(c, new Peer(waitingId, waitingName, c.getInetAddress()), true); }
            catch (IOException e) { shut(c); events.state(false, "Máy kia đã thôi chờ"); }
        } });
    }
    void refuse() {
        final Socket c = waiting; waiting = null;
        if (c != null) run("lan-tu-choi", new Runnable() { public void run() { try { c.getOutputStream().write(0); } catch (IOException ignored) { } shut(c); } });
    }
    void join(final InetAddress at) {
        run("lan-xin", new Runnable() { public void run() { String e = tryJoin(at, 60000); if (e != null) events.state(false, e); } });
    }
    private String tryJoin(InetAddress at, int patience) {
        Socket c = new Socket();
        try {
            c.connect(new InetSocketAddress(at, to), 4000);
            c.setSoTimeout(patience);
            Peer p = hello(c);
            if (p == null) { shut(c); return "Máy kia dùng bản game khác"; }
            if (c.getInputStream().read() != 1) { shut(c); return p.name + " chưa đồng ý"; }
            go(c, p, false);
            return null;
        } catch (IOException e) { shut(c); return "Không nối được tới " + at.getHostAddress(); }
    }
    private synchronized void go(final Socket c, final Peer p, boolean asHost) throws IOException {
        shut(live);
        c.setTcpNoDelay(true); c.setSoTimeout(10000);
        live = c; host = asHost; friend = p.name; friendId = p.id; outbox.clear(); inbox.clear(); connected = true;
        run("lan-gui", new Runnable() { public void run() { pump(c); } });
        run("lan-nhan", new Runnable() { public void run() { drain(c, p); } });
        events.state(true, "Đã nối với " + p.name);
    }
    private void pump(Socket c) {
        try {
            DataOutputStream o = new DataOutputStream(new BufferedOutputStream(c.getOutputStream(), 16384));
            while (open && live == c) {
                byte[] b = outbox.poll(2, TimeUnit.SECONDS);
                if (b == null) continue;
                do { o.writeInt(b.length); o.write(b); b = outbox.poll(); } while (b != null);
                o.flush();
            }
        } catch (Exception e) { shut(c); }
    }
    private void drain(Socket c, Peer p) {
        try {
            DataInputStream d = new DataInputStream(new BufferedInputStream(c.getInputStream(), 16384));
            while (open && live == c) {
                int n = d.readInt();
                if (n < 1 || n > MAX) throw new IOException("gói lạ");
                byte[] b = new byte[n];
                d.readFully(b);
                if (inbox.size() < 20000) inbox.add(b);
            }
        } catch (IOException e) { /* rớt */ }
        shut(c);
        synchronized (this) { if (live != c) return; live = null; connected = false; }
        if (!open || friendId.isEmpty()) return;
        events.state(false, "Mất kết nối với " + p.name);
        if (!host) for (int i = 0; i < 20 && open && !connected && !friendId.isEmpty(); i++) {
            if (tryJoin(p.at, 5000) == null) return;
            try { Thread.sleep(1500); } catch (InterruptedException x) { return; }
        }
    }
    void leave() { friendId = ""; Socket c = live; live = null; connected = false; shut(c); events.state(false, "Đã ngắt"); }
    void send(byte[] b) { if (connected && !outbox.offer(b)) shut(live); }
}
