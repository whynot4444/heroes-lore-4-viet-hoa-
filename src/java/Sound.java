package vn.viethoa.hl4;

import android.content.Context;
import android.content.res.AssetFileDescriptor;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.SoundPool;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.VibrationEffect;
import android.os.Vibrator;

import java.util.HashMap;

import wipi.Wipi;

/** Nhạc nền phát từ MIDI, hiệu ứng phát từ WAV (giải mã sẵn từ dữ liệu gốc của game). */
final class Sound implements Wipi.Snd {
    private final Context ctx;
    private final Handler h;
    private final SoundPool pool;
    private final HashMap<String, Integer> ids = new HashMap<>(), playing = new HashMap<>();
    private MediaPlayer bgm;
    private String bgmName;
    private int bgmVol = 80;
    private boolean bgmLoop, paused;

    Sound(Context c) {
        ctx = c;
        HandlerThread t = new HandlerThread("sound");
        t.start();
        h = new Handler(t.getLooper());
        AudioAttributes a = new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
        pool = new SoundPool.Builder().setMaxStreams(6).setAudioAttributes(a).build();
        h.post(new Runnable() { public void run() {
            for (int i = 0; i <= 20; i++) {
                String n = String.format(java.util.Locale.US, "EFF_%02d", i);
                try (AssetFileDescriptor f = ctx.getAssets().openFd("SND/" + n + ".wav")) { ids.put(n, pool.load(f, 1)); }
                catch (Exception ignored) { }
            }
        } });
    }

    private static String base(String s) {
        s = s.substring(s.lastIndexOf('/') + 1);
        return s.toUpperCase(java.util.Locale.US).endsWith("_MMF") ? s.substring(0, s.length() - 4) : s;
    }
    private static boolean isBgm(String n) { return n.toUpperCase(java.util.Locale.US).startsWith("BGM"); }

    @Override public void play(final String name, final boolean loop, final int vol, int x) {
        h.post(new Runnable() { public void run() {
            String n = base(name);
            if (isBgm(n)) music(n, loop, vol);
            else if (Prefs.effects && !paused) {
                Integer id = ids.get(n);
                if (id == null) return;
                float v = Math.max(0, Math.min(100, vol)) / 100f;
                Integer old = playing.get(n);
                if (old != null) pool.stop(old);
                playing.put(n, pool.play(id, v, v, 1, loop ? -1 : 0, 1));
            }
        } });
    }

    private void music(String n, boolean loop, int vol) {
        if (vol >= 0) bgmVol = Math.min(vol, 100);
        if (bgm != null && n.equals(bgmName) && loop && bgmLoop) { volume(); return; }
        close();
        bgmName = n;
        bgmLoop = loop;
        open();
    }

    private void open() {
        if (bgmName == null || !Prefs.music || paused) return;
        try (AssetFileDescriptor f = ctx.getAssets().openFd("SND/" + bgmName + ".mid")) {
            MediaPlayer m = new MediaPlayer();
            bgm = m;
            m.setAudioAttributes(new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
            m.setDataSource(f.getFileDescriptor(), f.getStartOffset(), f.getLength());
            m.setLooping(bgmLoop);
            m.prepare();
            volume();
            m.start();
        } catch (Exception e) { android.util.Log.w("HL4", "Khong phat duoc " + bgmName, e); close(); }
    }

    private void volume() {
        float v = bgmVol / 100f;
        try { bgm.setVolume(v, v); } catch (Exception ignored) { }
    }

    private void close() {
        if (bgm != null) { try { bgm.release(); } catch (Exception ignored) { } bgm = null; }
    }

    @Override public void stop(final String name, int x) {
        h.post(new Runnable() { public void run() {
            String n = base(name);
            if (isBgm(n)) { if (n.equals(bgmName)) { close(); bgmName = null; } }
            else { Integer id = playing.remove(n); if (id != null) pool.stop(id); }
        } });
    }

    /** Áp dụng khi đổi tùy chọn nhạc. */
    void refresh() {
        h.post(new Runnable() { public void run() {
            if (!Prefs.music) close(); else if (bgm == null) open();
        } });
    }

    void setPaused(final boolean on) {
        h.post(new Runnable() { public void run() {
            paused = on;
            if (on) {
                pool.autoPause();
                try { if (bgm != null) bgm.pause(); } catch (Exception ignored) { }
            } else {
                pool.autoResume();
                try { if (bgm != null) bgm.start(); else if (bgmLoop) open(); } catch (Exception ignored) { }
            }
        } });
    }

    void release() {
        h.post(new Runnable() { public void run() { close(); pool.release(); h.getLooper().quitSafely(); } });
    }

    @Override public void vibrate(int level, int ms) {
        if (level <= 0 || ms <= 0) return;
        try {
            Vibrator v = (Vibrator) ctx.getSystemService(Context.VIBRATOR_SERVICE);
            if (v == null) return;
            ms = Math.min(ms, 1000);
            if (android.os.Build.VERSION.SDK_INT >= 26) v.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
            else v.vibrate(ms);
        } catch (Throwable ignored) { }
    }
}
