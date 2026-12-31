package vn.viethoa.hl4;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;

import wipi.Wipi;

/** File save. Ghi ra file tạm rồi mới đổi tên để không hỏng save khi máy tắt giữa chừng. */
final class Files implements Wipi.FS {
    private final File dir;

    Files(File dir) { this.dir = dir; dir.mkdirs(); }

    private File at(String name) {
        if (name.startsWith("./")) name = name.substring(2);
        return new File(dir, "n_" + name.replaceAll("[^A-Za-z0-9._-]", "_"));
    }

    static byte[] all(InputStream in) throws java.io.IOException {
        try {
            ByteArrayOutputStream o = new ByteArrayOutputStream(Math.max(1024, in.available()));
            byte[] b = new byte[16384];
            for (int n; (n = in.read(b)) > 0; ) o.write(b, 0, n);
            return o.toByteArray();
        } finally { in.close(); }
    }

    @Override public byte[] read(String name) {
        File f = at(name);
        if (!f.isFile()) return null;
        try { return all(new FileInputStream(f)); } catch (Exception e) { return null; }
    }

    @Override public void write(String name, byte[] data) {
        File f = at(name), t = new File(dir, f.getName() + ".tmp");
        try {
            FileOutputStream o = new FileOutputStream(t);
            try { o.write(data); o.getFD().sync(); } finally { o.close(); }
            if (!t.renameTo(f)) { f.delete(); t.renameTo(f); }
        } catch (Exception e) { android.util.Log.e("HL4", "Khong ghi duoc save " + name, e); }
    }
}
