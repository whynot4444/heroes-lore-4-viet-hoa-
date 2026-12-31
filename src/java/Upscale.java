package vn.viethoa.hl4;

final class Upscale {
    static boolean ready;
    static {
        try { System.loadLibrary("hl4"); ready = true; } catch (Throwable t) { ready = false; }
    }
    static native void run(int[] in, int w, int h, int factor, boolean crisp, int[] out);
}
