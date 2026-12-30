package dev.jcmonteiro.vaivem;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.provider.Settings;
import android.text.InputType;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONObject;

/** The conversation with the Mac: what came on the left, what went on the right. */
final class Chat {
    static final int PICK = 7;

    private final Activity a;
    final LinearLayout view;
    private final TextView state;
    private final LinearLayout list;
    private final ScrollView scroll;
    private int count = -1;

    Chat(Activity activity) {
        a = activity;
        view = column();
        view.setBackgroundColor(a.getColor(R.color.page));

        LinearLayout header = new LinearLayout(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(20), dp(14), dp(8), dp(10));
        LinearLayout names = column();
        names.addView(text("Vaivém", 22, R.color.ink));
        state = text("", 13, R.color.faint);
        names.addView(state);
        header.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = button("⋮", "Opções");
        more.setOnClickListener(this::menu);
        header.addView(more);
        view.addView(header);

        scroll = new ScrollView(a);
        list = column();
        list.setGravity(Gravity.BOTTOM);
        scroll.setFillViewport(true);
        list.setPadding(dp(12), dp(4), dp(12), dp(8));
        scroll.addView(list);
        view.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout composer = new LinearLayout(a);
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setPadding(dp(6), dp(6), dp(6), dp(10));
        TextView attach = button("+", "Enviar arquivo");
        attach.setOnClickListener(v -> a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK));
        composer.addView(attach);
        EditText input = new EditText(a);
        input.setHint("Mandar texto pro Mac");
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setTextColor(a.getColor(R.color.ink));
        input.setHintTextColor(a.getColor(R.color.faint));
        input.setBackground(round(R.color.theirs, 22));
        input.setPadding(dp(16), dp(10), dp(16), dp(10));
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));
        TextView send = button("➤", "Enviar texto");
        send.setOnClickListener(v -> {
            String t = input.getText().toString();
            if (t.trim().isEmpty()) return;
            try {
                Prefs.queue(a).addText(t);
                input.setText("");
                started();
            } catch (IOException e) {
                toast("Não consegui guardar o texto");
            }
        });
        composer.addView(send);
        view.addView(composer);
    }

    void picked(Intent data) {
        List<Uri> uris = new ArrayList<>();
        if (data.getClipData() != null)
            for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
        else if (data.getData() != null) uris.add(data.getData());
        toast("Preparando para enviar…");
        new Thread(() -> {
            int bad = Intake.files(a, uris);
            a.runOnUiThread(() -> {
                if (bad > 0) toast("Não consegui preparar " + bad + " item(ns)");
                started();
            });
        }).start();
    }

    private void started() {
        SyncService.queueChanged(a);
        SyncService.start(a);
        draw();
    }

    void draw() {
        boolean online = Prefs.of(a).getBoolean("online", false);
        state.setText(online ? "● Mac conectado" : "○ Procurando o Mac…");
        state.setTextColor(a.getColor(online ? R.color.ok : R.color.faint));

        // stay at the bottom only if already there, or when something new arrives
        boolean bottom = scroll.getScrollY() + scroll.getHeight() >= list.getHeight() - dp(40);
        list.removeAllViews();
        JSONArray all = History.all(a);
        String day = "";
        long now = System.currentTimeMillis();
        for (int i = all.length() - 1; i >= 0; i--) {
            JSONObject o = all.optJSONObject(i);
            String d = Format.day(o.optLong("at"), now);
            if (!d.equals(day)) {
                day = d;
                TextView t = text(d, 12, R.color.faint);
                t.setGravity(Gravity.CENTER);
                t.setPadding(0, dp(12), 0, dp(6));
                list.addView(t);
            }
            done(o);
        }
        List<Queue.Job> waiting = Prefs.queue(a).all();
        for (Queue.Job j : waiting) pending(j);
        if (all.length() == 0 && waiting.isEmpty()) {
            TextView t = text("Nada por aqui ainda.\nEscreva abaixo, toque em + ou use “Compartilhar → Vaivém”.", 15, R.color.faint);
            t.setGravity(Gravity.CENTER);
            t.setPadding(dp(24), 0, dp(24), dp(80));
            list.addView(t);
        }
        int items = all.length() + waiting.size();
        if (bottom || items != count) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
        count = items;
    }

    private void done(JSONObject o) {
        boolean in = o.optBoolean("in"), isText = o.optString("kind").equals("text");
        String id = o.optString("id"), title = o.optString("title"), value = o.optString("value");
        LinearLayout bubble = bubble(!in);
        if (!isText && Format.isPicture(title) && (in || Thumbs.file(a, id).exists())) picture(bubble, id, in ? value : null);
        TextView body = text(isText ? value : title, 15, R.color.ink);
        body.setMaxLines(8);
        body.setEllipsize(TextUtils.TruncateAt.END);
        bubble.addView(body);
        String meta = join(Format.size(o.optLong("size")), Format.time(o.optLong("at")));
        if (!meta.isEmpty()) bubble.addView(text(meta, 12, R.color.faint));
        if (isText) bubble.setOnClickListener(v -> a.startActivity(Notices.copy(a, id)));
        else if (in) bubble.setOnClickListener(v -> {
            try {
                a.startActivity(Notices.view(value, title));
            } catch (RuntimeException e) {
                toast("Abra pela pasta Download/Vaivém");
            }
        });
    }

    private void pending(Queue.Job j) {
        LinearLayout bubble = bubble(true);
        boolean file = j.file != null;
        TextView body = text(file ? j.name : j.text, 15, R.color.ink);
        body.setMaxLines(8);
        body.setEllipsize(TextUtils.TruncateAt.END);
        bubble.addView(body);
        String[] p = Prefs.of(a).getString("progress", "").split(":");
        boolean sending = !j.failed && p.length == 2 && p[0].equals(j.id);
        if (sending && file) {
            ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            bar.setProgress(Integer.parseInt(p[1]));
            bubble.addView(bar, new LinearLayout.LayoutParams(dp(200), -2));
        }
        bubble.addView(text(j.failed ? "Não foi enviado · toque" : sending && file ? "enviando · " + p[1] + "%" : "na fila · toque para cancelar",
                12, j.failed ? R.color.bad : R.color.faint));
        bubble.setOnClickListener(v -> {
            AlertDialog.Builder d = new AlertDialog.Builder(a).setTitle(file ? j.name : "Texto")
                    .setNegativeButton("Fechar", null)
                    .setPositiveButton("Remover da fila", (x, w) -> {
                        Prefs.queue(a).done(j.id);
                        SyncService.queueChanged(a);
                        draw();
                    });
            if (j.failed) d.setNeutralButton("Tentar de novo", (x, w) -> {
                Prefs.queue(a).retry(j.id);
                started();
            });
            d.show();
        });
    }

    private void menu(View anchor) {
        PopupMenu m = new PopupMenu(a, anchor);
        m.getMenu().add("Manter ligado em segundo plano").setOnMenuItemClickListener(i -> {
            a.startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            return true;
        });
        m.getMenu().add("Desconectar").setOnMenuItemClickListener(i -> {
            new AlertDialog.Builder(a).setMessage("Desconectar do Mac? Será preciso parear de novo.")
                    .setNegativeButton("Cancelar", null)
                    .setPositiveButton("Desconectar", (x, w) -> {
                        a.stopService(new Intent(a, SyncService.class));
                        Prefs.of(a).edit().remove("key").remove("online").commit();
                    }).show();
            return true;
        });
        m.show();
    }

    private LinearLayout bubble(boolean mine) {
        LinearLayout b = column();
        b.setBackground(round(mine ? R.color.mine : R.color.theirs, 18));
        b.setPadding(dp(12), dp(9), dp(12), dp(8));
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams((int) (a.getResources().getDisplayMetrics().widthPixels * 0.72), -2);
        p.gravity = mine ? Gravity.END : Gravity.START;
        p.topMargin = dp(8);
        list.addView(b, p);
        return b;
    }

    private void picture(LinearLayout bubble, String id, String uri) {
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(round(R.color.page, 12));
        img.setClipToOutline(true);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, dp(160));
        p.bottomMargin = dp(6);
        bubble.addView(img, p);
        Thumbs.into(img, id, uri);
    }

    private LinearLayout column() {
        LinearLayout l = new LinearLayout(a);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    private TextView text(String s, int size, int color) {
        TextView t = new TextView(a);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(a.getColor(color));
        return t;
    }

    private TextView button(String glyph, String description) {
        TextView t = text(glyph, 24, R.color.accent);
        t.setContentDescription(description);
        t.setGravity(Gravity.CENTER);
        t.setMinWidth(dp(48));
        t.setMinHeight(dp(48));
        return t;
    }

    private GradientDrawable round(int color, int radius) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(a.getColor(color));
        g.setCornerRadius(dp(radius));
        return g;
    }

    private static String join(String x, String y) {
        return x.isEmpty() ? y : y.isEmpty() ? x : x + " · " + y;
    }

    private void toast(String s) {
        Toast.makeText(a, s, Toast.LENGTH_SHORT).show();
    }

    private int dp(int v) {
        return (int) (v * a.getResources().getDisplayMetrics().density);
    }
}
