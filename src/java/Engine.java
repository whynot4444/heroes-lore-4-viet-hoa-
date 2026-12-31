package vn.viethoa.hl4;

import java.util.ArrayDeque;

import wipi.Wipi;

/** Chạy phần lõi của game trên một luồng riêng. Mọi truy cập vào bộ nhớ game đều nằm ở luồng này. */
final class Engine implements Runnable, Wipi.Env {
    interface Out {
        void frame(int[] px, int w, int h);
        void ended(Throwable error);
    }
    interface Assets { byte[] load(String name); }

    private static final double FRAME = 33;
    private final Assets assets;
    private final Wipi.FS files;
    private final Wipi.Snd sound;
    private final Out out;
    private final int width, height;
    private final ArrayDeque<Runnable> jobs = new ArrayDeque<>();
    private Wipi w;
    private boolean running = true, paused, wantPaused;
    private volatile float speed = 1;
    // đồng hồ của game: chạy nhanh hơn đồng hồ thật theo tốc độ đã chọn
    private double clock = System.currentTimeMillis();
    private long last = System.nanoTime();

    Engine(int w, int h, Assets a, Wipi.FS f, Wipi.Snd s, Out o) { width = w; height = h; assets = a; files = f; sound = s; out = o; }

    void start() { new Thread(null, this, "game", 4 << 20).start(); }

    /** Xếp việc để luồng game làm. */
    void post(Runnable r) { synchronized (jobs) { jobs.add(r); jobs.notifyAll(); } }

    void key(final boolean down, final int code) {
        post(new Runnable() { public void run() { if (!paused || !down) send(down ? 2 : 3, code); } });
    }

    private int dirHeld;                                             // hướng đang giữ
    private final ArrayDeque<int[]> taps = new ArrayDeque<>();       // {nhấn/nhả, hướng}, mỗi khung hình của game gửi một cái

    private void send(int type, int code) {
        if (code <= -1 && code >= -4) {
            if (type == 2) dirHeld = code; else if (dirHeld == code) dirHeld = 0;
            if (!taps.isEmpty()) return;                             // đang né: bước cuối sẽ tự khớp lại
        }
        w.handleKey(type, code);
    }
    /** Né: game hiểu là nhấn nhanh hai lần về một hướng. */
    void dodge() {
        post(new Runnable() { public void run() {
            if (paused || !taps.isEmpty()) return;
            int d = dirHeld != 0 ? dirHeld : -1 - Hooks.facing();
            if (dirHeld != 0) taps.add(new int[]{3, d});
            taps.add(new int[]{2, d}); taps.add(new int[]{3, d}); taps.add(new int[]{2, d}); taps.add(new int[]{0, d});
        } });
    }
    private void tap() {
        int[] t = taps.poll();
        if (t == null) return;
        if (t[0] != 0) { w.handleKey(t[0], t[1]); return; }
        if (dirHeld == t[1]) return;
        w.handleKey(3, t[1]);
        if (dirHeld != 0) w.handleKey(2, dirHeld);
    }

    void setSpeed(float s) { speed = s; }

    void setPaused(final boolean on) {
        post(new Runnable() { public void run() {
            if (on == paused) return;
            if (on) { w.pauseClet(); w.flushFiles(); paused = true; }
            else { paused = false; last = System.nanoTime(); w.resumeClet(); }
        } });
    }

    void quit() {
        post(new Runnable() { public void run() { w.flushFiles(); running = false; } });
    }

    byte[] mem() { return w.cpu.mem; }

    private void tick() {
        long n = System.nanoTime();
        double d = (n - last) / 1e6;
        last = n;
        if (d > 250) d = 250;
        clock += d * speed;
    }

    @Override public void run() {
        Throwable error = null;
        try {
            w = new Wipi();
            w.bssSize = 387872;
            w.addrStart = 268859725;
            w.addrPause = 268860017;
            w.addrResume = 268860025;
            w.addrKey = 268859929;
            w.SW = width;
            w.SH = height;
            w.game = 4;
            w.fastPaths = true;
            w.env = this;
            w.fs = files;
            w.snd = sound;
            w.boot(assets.load("/client.bin387872"));
            w.init();
            Hooks.install(w);
            w.startClet();
            double lastFire = 0;
            while (running) {
                Runnable job;
                synchronized (jobs) {
                    job = jobs.poll();
                    if (job == null && paused) { jobs.wait(200); continue; }
                }
                if (job != null) { job.run(); continue; }
                tick();
                double wait = lastFire == 0 ? 0 : FRAME - (clock - lastFire);
                if (wait <= 0) {
                    double now = clock;
                    int before = w.timerFires;
                    boolean more = w.fireTimers(false);
                    if (w.timerFires != before) { lastFire = now; tap(); Coop.tick(); continue; }
                    long next = more ? w.nextDelay() : 10;
                    wait = next <= 0 ? 1 : Math.min(next, 10);
                }
                long us = (long) (Math.min(wait, 10 * speed) * 1000 / speed);
                if (us > 0) synchronized (jobs) {
                    if (jobs.isEmpty()) jobs.wait(us / 1000, (int) (us % 1000) * 1000);
                }
            }
        } catch (Throwable t) {
            error = t;
            try { w.flushFiles(); } catch (Throwable ignored) { }
        }
        out.ended(error);
    }

    // ---- Wipi.Env ----
    @Override public void exit() { w.flushFiles(); running = false; }
    @Override public void flush(int[] px, int width, int height) { out.frame(px, width, height); }
    @Override public byte[] loadResource(String name) { return assets.load(name.startsWith("/") ? name : "/" + name); }
    @Override public void log(String s) { }
    @Override public long millis() { tick(); return (long) clock; }
}
