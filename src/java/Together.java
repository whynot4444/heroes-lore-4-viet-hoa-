package vn.viethoa.hl4;

import android.app.AlertDialog;
import android.content.Context;
import android.content.DialogInterface;
import android.net.wifi.WifiManager;
import android.text.InputType;
import android.widget.ArrayAdapter;
import android.widget.EditText;
import android.widget.Toast;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.List;

/** Các bảng của phần chơi chung: tìm máy, nối, PvP, trao đổi đồ. Mọi thứ ở đây chạy trên luồng giao diện. */
final class Together implements Link.Events, Coop.Say, Trade.Ui {
    private final Main main;
    private Link link;
    private WifiManager.MulticastLock wifi;
    private List<Link.Peer> peers = new ArrayList<>();
    private String note = "";
    private ArrayAdapter<String> menu, trade;       // bảng đang mở, null là đang đóng
    private final List<Runnable> acts = new ArrayList<>();
    private Trade.View view = new Trade.View();
    private AlertDialog ask;

    Together(Main m) { main = m; Coop.say = this; Trade.ui = this; Coop.pvp = Prefs.pvp; }

    private void ui(Runnable r) { main.runOnUiThread(r); }
    private void game(Runnable r) { main.engine.post(r); }

    private void start() {
        try {
            WifiManager w = (WifiManager) main.getApplicationContext().getSystemService(Context.WIFI_SERVICE);
            wifi = w.createMulticastLock("hl4"); wifi.setReferenceCounted(false); wifi.acquire();
        } catch (RuntimeException e) { wifi = null; }
        note = "Đang tìm máy khác trong cùng wifi...";
        link = new Link(Prefs.name, this);
        link.start();
        Coop.link = link;
    }
    void stop() {
        if (link != null) link.stop();
        link = null; Coop.link = null; peers = new ArrayList<>(); note = "";
        if (wifi != null) { try { wifi.release(); } catch (RuntimeException ignored) { } wifi = null; }
    }

    // ---- từ các luồng khác ----
    @Override public void say(final String s) { ui(new Runnable() { public void run() { Toast.makeText(main, s, Toast.LENGTH_SHORT).show(); refresh(); } }); }
    @Override public void peers(final List<Link.Peer> l) { ui(new Runnable() { public void run() { peers = l; refresh(); } }); }
    @Override public void state(final boolean on, final String s) {
        ui(new Runnable() { public void run() {
            note = s;
            Toast.makeText(main, s, Toast.LENGTH_SHORT).show();
            if (menu != null) main.engine.setPaused(!on);
            refresh();
        } });
    }
    @Override public void asked(final Link.Peer p) {
        ui(new Runnable() { public void run() {
            final Link l = link;
            if (l == null || main.isFinishing()) return;
            main.releaseKeys();
            if (ask != null) ask.dismiss();
            ask = new AlertDialog.Builder(main).setTitle(p.name + " muốn chơi chung").setMessage("Nối với máy " + p.at.getHostAddress() + "?")
                    .setPositiveButton("Đồng ý", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int i) { l.accept(); } })
                    .setNegativeButton("Không", null).create();
            ask.setOnDismissListener(new DialogInterface.OnDismissListener() { public void onDismiss(DialogInterface d) { ask = null; l.refuse(); } });
            ask.show();
        } });
    }
    @Override public void trade(final Trade.View v) {
        ui(new Runnable() { public void run() {
            boolean was = view.open || view.sending;
            view = v;
            if (trade != null) { if (v.open || v.sending) fill(); else if (was) shut(); }
            if (menu != null) refresh();
        } });
    }

    // ---- bảng chơi chung ----
    void menu() {
        trade = null;
        menu = main.open("Chơi chung hai máy", rows(), new Main.Pick() { public void row(int i, ArrayAdapter<String> l) { if (i < acts.size() && acts.get(i) != null) acts.get(i).run(); } },
                new Runnable() { public void run() { menu = null; } });
    }
    private void refresh() {
        if (menu == null) return;
        String[] r = rows();
        menu.setNotifyOnChange(false); menu.clear(); menu.addAll(r); menu.notifyDataSetChanged();
    }
    private String[] rows() {
        List<String> r = new ArrayList<>();
        acts.clear();
        final Link l = link;
        if (l == null) {
            r.add("Bật chơi chung"); acts.add(new Runnable() { public void run() { start(); refresh(); } });
            name(r);
            r.add("Hai máy vào cùng một wifi, hoặc một máy phát hotspot cho máy kia. Bật mục này ở cả hai máy rồi chọn tên bạn."); acts.add(null);
            return r.toArray(new String[0]);
        }
        if (l.connected) {
            r.add("Đang chơi với " + l.friend); acts.add(null);
            r.add(view.asked ? "Trao đổi đồ (" + l.friend + " đang rủ)..." : "Trao đổi đồ..."); acts.add(new Runnable() { public void run() { openTrade(); } });
            r.add("Cho phép đánh nhau: " + (Prefs.pvp ? Coop.mate.pvp ? "Bật" : "Bật, đợi " + l.friend + " bật" : "Tắt")); acts.add(new Runnable() { public void run() { Prefs.pvp = !Prefs.pvp; Coop.pvp = Prefs.pvp; Prefs.save(); refresh(); } });
            name(r);
            r.add("Ngắt kết nối"); acts.add(new Runnable() { public void run() { l.leave(); } });
        } else {
            r.add(note); acts.add(null);
            for (final Link.Peer p : peers) {
                r.add("Nối với " + p.name + " (" + p.at.getHostAddress() + ")");
                acts.add(new Runnable() { public void run() { note = "Đang xin nối, đợi " + p.name + " đồng ý..."; refresh(); l.join(p.at); } });
            }
            name(r);
            String me = Link.address();
            r.add("Không thấy máy kia? Gõ địa chỉ của nó..."); acts.add(new Runnable() { public void run() { address(l); } });
            r.add(me.isEmpty() ? "Máy này chưa vào wifi" : "Địa chỉ máy này: " + me); acts.add(null);
        }
        r.add("Tắt chơi chung"); acts.add(new Runnable() { public void run() { stop(); main.engine.setPaused(true); refresh(); } });
        return r.toArray(new String[0]);
    }
    private void name(List<String> r) {
        r.add("Đổi tên của mình: " + Prefs.name);
        acts.add(new Runnable() { public void run() { prompt("Tên của mình", Prefs.name, InputType.TYPE_CLASS_TEXT, new Text() { public void ok(String s) {
            if (s.isEmpty()) return;
            Prefs.name = s.length() > 16 ? s.substring(0, 16) : s; Prefs.save();
            if (link != null) { link.name = Prefs.name; game(new Runnable() { public void run() { Coop.rename(); } }); }
            refresh();
        } }); } });
    }
    private void address(final Link l) {
        String me = Link.address(), start = me.contains(".") ? me.substring(0, me.lastIndexOf('.') + 1) : "192.168.";
        prompt("Địa chỉ máy kia", start, InputType.TYPE_CLASS_PHONE, new Text() { public void ok(final String s) {
            if (!s.matches("\\d{1,3}(\\.\\d{1,3}){3}")) { say("Địa chỉ có dạng 192.168.1.5"); return; }
            note = "Đang nối tới " + s + "..."; refresh();
            new Thread(new Runnable() { public void run() { try { l.join(InetAddress.getByName(s)); } catch (Exception e) { state(false, "Địa chỉ không đúng"); } } }).start();
        } });
    }

    // ---- bảng trao đổi ----
    private final List<Runnable> picks = new ArrayList<>();
    private void openTrade() {
        menu = null;
        trade = main.open("Trao đổi đồ", new String[]{"Đang mở..."}, new Main.Pick() { public void row(int i, ArrayAdapter<String> l) { if (i < picks.size() && picks.get(i) != null) picks.get(i).run(); } },
                new Runnable() { public void run() { trade = null; game(new Runnable() { public void run() { Trade.close(); } }); } });
        picks.clear();
        game(new Runnable() { public void run() { Trade.start(); } });
    }
    private void shut() { menu(); }
    private void fill() {
        final Trade.View v = view;
        final Link l = link;
        List<String> r = new ArrayList<>();
        picks.clear();
        String who = l == null ? "bạn" : l.friend;
        if (v.sending) { r.add("Đang chuyển đồ..."); picks.add(null); }
        else {
            r.add(v.meLock ? "Đã chốt, đợi " + who + " chốt" : v.theyLock ? "CHỐT (" + who + " đã chốt)" : "CHỐT TRAO ĐỔI");
            picks.add(v.meLock ? null : new Runnable() { public void run() { game(new Runnable() { public void run() { Trade.lock(); } }); } });
            StringBuilder s = new StringBuilder(who).append(" đưa: ");
            for (int i = 0; i < v.theirs.size(); i++) s.append(i > 0 ? ", " : "").append(v.theirs.get(i));
            if (v.theirGold > 0) s.append(v.theirs.isEmpty() ? "" : ", ").append(v.theirGold).append(" tiền");
            if (v.theirs.isEmpty() && v.theirGold == 0) s.append("chưa có gì");
            r.add(s.toString()); picks.add(null);
            r.add("Mình đưa tiền: " + v.myGold + " (đang có " + v.gold + ")");
            picks.add(new Runnable() { public void run() { prompt("Đưa bao nhiêu tiền", "" + v.myGold, InputType.TYPE_CLASS_NUMBER, new Text() { public void ok(String s) {
                int g; try { g = Integer.parseInt(s); } catch (NumberFormatException e) { g = 0; }
                final int n = g; game(new Runnable() { public void run() { Trade.money(n); } });
            } }); } });
            for (final Trade.Item i : v.bag) {
                r.add((i.give > 0 ? "ĐƯA  " : "") + i.name + (i.count > 1 ? i.give > 0 ? "  " + i.give + "/" + i.count : "  x" + i.count : ""));
                picks.add(new Runnable() { public void run() { pick(i); } });
            }
            if (v.bag.isEmpty()) { r.add("Túi không có món nào đưa được. Đồ đang mặc phải tháo ra trước."); picks.add(null); }
        }
        trade.setNotifyOnChange(false); trade.clear(); trade.addAll(r); trade.notifyDataSetChanged();
    }
    private void give(final Trade.Item i, final int n) { game(new Runnable() { public void run() { Trade.pick(i.obj, n); } }); }
    private void pick(final Trade.Item i) {
        if (i.count == 1) { give(i, i.give > 0 ? 0 : 1); return; }
        final List<Integer> n = new ArrayList<>(); List<String> s = new ArrayList<>();
        n.add(0); s.add("Không đưa");
        for (int k : new int[]{1, 2, 5, 10, 20, 50}) if (k < i.count) { n.add(k); s.add("" + k); }
        n.add(i.count); s.add("Hết " + i.count);
        new AlertDialog.Builder(main).setTitle(i.name).setItems(s.toArray(new String[0]), new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int k) { give(i, n.get(k)); } }).show();
    }

    private interface Text { void ok(String s); }
    private void prompt(String title, String old, int type, final Text t) {
        final EditText e = new EditText(main);
        e.setInputType(type); e.setSingleLine(true); e.setText(old); e.setSelection(old.length());
        new AlertDialog.Builder(main).setTitle(title).setView(e).setNegativeButton("Thôi", null)
                .setPositiveButton("OK", new DialogInterface.OnClickListener() { public void onClick(DialogInterface d, int i) { t.ok(e.getText().toString().trim()); } }).show();
    }
}
