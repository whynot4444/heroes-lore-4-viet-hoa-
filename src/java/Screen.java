package vn.viethoa.hl4;

import android.graphics.Bitmap;

/** Nhận ảnh từ game, nâng nét ở luồng riêng rồi đưa cho màn hình. */
final class Screen implements Runnable {
    final int W, H;
    private final Runnable changed;
    private final int[] next, work;
    private int[] big = new int[0];
    private boolean fresh, stop;
    private final Bitmap[] ring = new Bitmap[3];
    private int at;
    static final class Frame { Bitmap picture; int[] texts; }
    private int[] nextTexts = new int[0];
    private volatile Frame shown;

    Screen(int w, int h, Runnable changed) {
        W = w; H = h;
        next = new int[w * h];
        work = new int[w * h];
        this.changed = changed;
        new Thread(this, "screen").start();
    }

    Frame current() { return shown; }

    void submit(int[] px, int w, int h, int[] texts) {
        if (w != W || h != H) return;
        synchronized (this) { System.arraycopy(px, 0, next, 0, W * H); nextTexts = texts; fresh = true; notify(); }
    }

    synchronized void redo() { fresh = true; notify(); }
    synchronized void close() { stop = true; notify(); }

    @Override public void run() {
        while (true) {
            int[] texts;
            synchronized (this) {
                while (!fresh && !stop) try { wait(); } catch (InterruptedException e) { return; }
                if (stop) return;
                fresh = false;
                System.arraycopy(next, 0, work, 0, work.length);
                texts = nextTexts;
            }
            for (int i = 0; i < work.length; i++) work[i] |= 0xff000000;
            int f = Upscale.ready && Prefs.upscale > 0 ? Prefs.upscale + 1 : 1;
            int[] px = work;
            if (f > 1) {
                if (big.length != W * H * f * f) big = new int[W * H * f * f];
                Upscale.run(work, W, H, f, f == 2, big);
                px = big;
            }
            at = (at + 1) % ring.length;
            Bitmap b = ring[at];
            if (b == null || b.getWidth() != W * f)
                b = ring[at] = Bitmap.createBitmap(W * f, H * f, Bitmap.Config.ARGB_8888);
            b.setPixels(px, 0, W * f, 0, 0, W * f, H * f);
            Frame f2 = new Frame();
            f2.picture = b;
            f2.texts = texts;
            shown = f2;
            changed.run();
        }
    }
}
