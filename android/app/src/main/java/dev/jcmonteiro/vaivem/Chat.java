package dev.jcmonteiro.vaivem;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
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
import java.util.Locale;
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
        view.setBackgroundResource(R.drawable.page);

        LinearLayout header = new LinearLayout(a);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(8), dp(10), dp(8), dp(6));
        header.addView(new View(a), new LinearLayout.LayoutParams(dp(48), dp(1)));
        LinearLayout names = column();
        names.setGravity(Gravity.CENTER_HORIZONTAL);
        TextView title = text("Vaivém", 17, R.color.ink);
        title.setTypeface(Typeface.SERIF);
        names.addView(title);
        state = text("", 12, R.color.faint);
        names.addView(state);
        header.addView(names, new LinearLayout.LayoutParams(0, -2, 1));
        TextView more = circle("⋮", "Opções", android.R.color.transparent, R.color.ink, 20);
        more.setOnClickListener(this::menu);
        header.addView(more);
        view.addView(header);

        scroll = new ScrollView(a);
        list = column();
        list.setGravity(Gravity.BOTTOM);
        scroll.setFillViewport(true);
        list.setPadding(dp(16), dp(4), dp(16), dp(12));
        scroll.addView(list);
        view.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout composer = column();
        GradientDrawable card = round(R.color.card, 26);
        card.setStroke(dp(1), a.getColor(R.color.line));
        composer.setBackground(card);
        composer.setPadding(dp(8), dp(6), dp(8), dp(8));
        EditText input = new EditText(a);
        input.setHint("Mandar pro Mac…");
        input.setTextSize(16);
        input.setMaxLines(6);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        input.setTextColor(a.getColor(R.color.ink));
        input.setHintTextColor(a.getColor(R.color.faint));
        input.setBackground(null);
        input.setPadding(dp(10), dp(10), dp(10), dp(12));
        composer.addView(input);

        LinearLayout actions = new LinearLayout(a);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        TextView attach = circle("+", "Enviar arquivo", R.color.card, R.color.ink, 22);
        ((GradientDrawable) attach.getBackground()).setStroke(dp(1), a.getColor(R.color.line));
        attach.setOnClickListener(v -> a.startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("*/*").putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true), PICK));
        actions.addView(attach, new LinearLayout.LayoutParams(dp(40), dp(40)));
        actions.addView(new View(a), new LinearLayout.LayoutParams(0, 1, 1));
        TextView send = circle("↑", "Enviar texto", R.color.accent, R.color.on_accent, 22);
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
        GradientDrawable arrows = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[] {0xFF6DB3F8, 0xFFC679C4, 0xFFF26D6D, 0xFFFFA85C});
        arrows.setCornerRadius(dp(24));
        send.setBackground(arrows);
        actions.addView(send, new LinearLayout.LayoutParams(dp(40), dp(40)));
        composer.addView(actions);
        LinearLayout.LayoutParams around = new LinearLayout.LayoutParams(-1, -2);
        around.setMargins(dp(10), dp(4), dp(10), dp(10));
        view.addView(composer, around);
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
            TextView t = text("O que vai pro Mac hoje?", 24, R.color.ink);
            t.setTypeface(Typeface.SERIF);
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
        LinearLayout message = message(!in);
        LinearLayout content = in || !isText ? message : bubble(message);
        boolean pictured = !isText && Format.isPicture(title) && (in || Thumbs.file(a, id).exists());
        if (pictured) picture(content, id, in ? value : null);
        if (isText) content.addView(words(value, in));
        else if (!pictured) content.addView(file(title, Format.size(o.optLong("size"))));
        String meta = join(pictured ? title : "", Format.time(o.optLong("at")));
        if (!meta.isEmpty()) {
            TextView when = text(meta, 12, R.color.faint);
            when.setPadding(dp(4), dp(4), dp(4), 0);
            message.addView(when, new LinearLayout.LayoutParams(-2, -2));
        }
        View.OnClickListener open = null;
        if (isText) open = v -> a.startActivity(Notices.copy(a, id));
        else if (in) open = v -> {
            try {
                a.startActivity(Notices.view(value, title));
            } catch (RuntimeException e) {
                toast("Abra pela pasta Download/Vaivém");
            }
        };
        if (open != null) message.setOnClickListener(open);
    }

    private void pending(Queue.Job j) {
        boolean file = j.file != null;
        LinearLayout message = message(true);
        LinearLayout content = file ? message : bubble(message);
        content.addView(file ? file(j.name, Format.size(j.file.length())) : words(j.text, false));
        String[] p = Prefs.of(a).getString("progress", "").split(":");
        boolean sending = !j.failed && p.length == 2 && p[0].equals(j.id);
        if (sending && file) {
            ProgressBar bar = new ProgressBar(a, null, android.R.attr.progressBarStyleHorizontal);
            bar.setProgress(Integer.parseInt(p[1]));
            bar.setProgressTintList(ColorStateList.valueOf(a.getColor(R.color.accent)));
            content.addView(bar, new LinearLayout.LayoutParams(dp(200), -2));
        }
        TextView status = text(j.failed ? "Não foi enviado · toque" : sending && file ? "enviando · " + p[1] + "%" : "na fila · toque para cancelar",
                12, j.failed ? R.color.bad : R.color.faint);
        status.setPadding(dp(4), dp(4), dp(4), 0);
        message.addView(status, new LinearLayout.LayoutParams(-2, -2));
        message.setOnClickListener(v -> {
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

    /** One entry of the conversation, aligned to its side. */
    private LinearLayout message(boolean mine) {
        LinearLayout m = column();
        m.setGravity(mine ? Gravity.END : Gravity.START);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(18);
        list.addView(m, p);
        return m;
    }

    private LinearLayout bubble(LinearLayout message) {
        LinearLayout b = column();
        b.setBackground(round(R.color.mine, 20));
        b.setPadding(dp(16), dp(11), dp(16), dp(11));
        message.addView(b, new LinearLayout.LayoutParams(-2, -2));
        return b;
    }

    private TextView words(String s, boolean fromMac) {
        TextView t = text(s, fromMac ? 17 : 16, R.color.ink);
        if (fromMac) {
            t.setTypeface(Typeface.SERIF);
            t.setPadding(dp(4), 0, dp(4), 0);
        }
        t.setLineSpacing(0, 1.2f);
        t.setMaxWidth((int) (screen() * (fromMac ? 0.94 : 0.74)));
        t.setMaxLines(14);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    /** A file is an attachment card: name, then type and size. */
    private LinearLayout file(String name, String size) {
        LinearLayout c = column();
        GradientDrawable g = round(R.color.card, 14);
        g.setStroke(dp(1), a.getColor(R.color.line));
        c.setBackground(g);
        c.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView n = text(name, 15, R.color.ink);
        n.setMaxLines(2);
        n.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        c.addView(n);
        int dot = name.lastIndexOf('.');
        c.addView(text(join(dot > 0 ? name.substring(dot + 1).toUpperCase(Locale.ROOT) : "Arquivo", size), 12, R.color.faint));
        c.setMinimumWidth(dp(200));
        c.setLayoutParams(new LinearLayout.LayoutParams((int) (screen() * 0.62), -2));
        return c;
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

    private void picture(LinearLayout parent, String id, String uri) {
        ImageView img = new ImageView(a);
        img.setScaleType(ImageView.ScaleType.CENTER_CROP);
        img.setBackground(round(R.color.card, 14));
        img.setClipToOutline(true);
        parent.addView(img, new LinearLayout.LayoutParams((int) (screen() * 0.62), dp(180)));
        Thumbs.into(img, id, uri, () -> {
            img.setVisibility(View.GONE);
            TextView gone = text("A foto não está mais no celular", 14, R.color.faint);
            GradientDrawable frame = round(R.color.card, 14);
            gone.setBackground(frame);
            gone.setPadding(dp(14), dp(12), dp(14), dp(12));
            parent.addView(gone, parent.indexOfChild(img), new LinearLayout.LayoutParams(-2, -2));
        });
    }

    private int screen() {
        return a.getResources().getDisplayMetrics().widthPixels;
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

    private TextView circle(String glyph, String description, int fill, int ink, int size) {
        TextView t = text(glyph, size, ink);
        t.setContentDescription(description);
        t.setGravity(Gravity.CENTER);
        t.setIncludeFontPadding(false);
        t.setBackground(round(fill, 24));
        t.setMinWidth(dp(48));
        t.setMinHeight(dp(40));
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
