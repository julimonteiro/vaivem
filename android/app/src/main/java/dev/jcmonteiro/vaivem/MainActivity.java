package dev.jcmonteiro.vaivem;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.io.IOException;
import org.json.JSONArray;
import org.json.JSONObject;

public class MainActivity extends Activity {
    private static final String DEFAULT_URL = BuildConfig.SERVER_URL;
    private LinearLayout page;
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (p, k) -> runOnUiThread(this::draw);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        scroll.addView(page);
        setContentView(scroll);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, 1);
    }

    @Override protected void onResume() {
        super.onResume();
        Prefs.of(this).registerOnSharedPreferenceChangeListener(changed);
        SyncService.start(this);
        draw();
    }

    @Override protected void onPause() {
        Prefs.of(this).unregisterOnSharedPreferenceChangeListener(changed);
        super.onPause();
    }

    private <T extends View> T add(T v) {
        page.addView(v, new LinearLayout.LayoutParams(-1, -2));
        return v;
    }

    private TextView label(String s, int size) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setPadding(0, 12, 0, 12);
        return add(t);
    }

    private Button button(String s, Runnable r) {
        Button b = new Button(this);
        b.setText(s);
        b.setOnClickListener(v -> r.run());
        return add(b);
    }

    private void draw() {
        // keep what is being typed on the pairing form
        if (!Prefs.paired(this) && page.findViewWithTag("form") != null) return;
        page.removeAllViews();
        if (Prefs.paired(this)) history();
        else form();
    }

    private void form() {
        label("Parear com o Mac", 22).setTag("form");
        label("No Mac, clique no ícone do Vaivém e escolha “Parear celular…”.", 15);
        EditText url = add(new EditText(this));
        url.setText(Prefs.of(this).getString("url", DEFAULT_URL));
        url.setHint("https://seu-endereco");
        url.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        EditText code = add(new EditText(this));
        code.setHint("Código");
        code.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        Button go = button("Parear", () -> {});
        go.setOnClickListener(v -> {
            String address = url.getText().toString(), typed = code.getText().toString();
            go.setEnabled(false);
            new Thread(() -> {
                String error = null;
                try {
                    String key = Api.pair(address, typed);
                    Prefs.of(this).edit().putString("url", address.trim()).putString("key", key).commit();
                } catch (IllegalArgumentException e) {
                    error = "O endereço precisa começar com https://";
                } catch (Api.Failed e) {
                    error = "Código errado ou vencido. Gere outro no Mac.";
                } catch (IOException e) {
                    error = "Não consegui falar com o Mac.";
                }
                String shown = error;
                runOnUiThread(() -> {
                    go.setEnabled(true);
                    if (shown != null) Toast.makeText(this, shown, Toast.LENGTH_LONG).show();
                    else {
                        SyncService.start(this);
                        page.removeAllViews();
                        draw();
                    }
                });
            }).start();
        });
    }

    /** What has not reached the Mac yet, with a way out for each. */
    private void waiting() {
        Queue queue = Prefs.queue(this);
        for (Queue.Job j : queue.all()) {
            String title = j.file != null ? j.name : j.text.substring(0, Math.min(60, j.text.length()));
            label((j.failed ? "Falhou: " : "Na fila: ") + title, 16);
            if (j.failed) button("Tentar de novo", () -> {
                queue.retry(j.id);
                SyncService.queueChanged(this);
                SyncService.start(this);
            });
            button("Remover da fila", () -> {
                queue.done(j.id);
                SyncService.queueChanged(this);
            });
        }
    }

    private void history() {
        label("Para enviar, use “Compartilhar → Vaivém” em qualquer app.", 16);
        button("Manter ligado em segundo plano", () ->
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)));
        waiting();
        JSONArray all = History.all(this);
        if (all.length() == 0) label("Nada trocado ainda.", 15);
        for (int i = 0; i < all.length(); i++) {
            JSONObject o = all.optJSONObject(i);
            boolean in = o.optBoolean("in");
            String title = o.optString("title"), value = o.optString("value"), id = o.optString("id");
            TextView row = label((in ? "↓  " : "↑  ") + title, 16);
            if (o.optString("kind").equals("text")) row.setOnClickListener(v -> startActivity(Notices.copy(this, id)));
            else if (in) row.setOnClickListener(v -> {
                try {
                    startActivity(Notices.view(value, title));
                } catch (RuntimeException e) {
                    Toast.makeText(this, "Abra pela pasta Download/Vaivém", Toast.LENGTH_LONG).show();
                }
            });
        }
        button("Desconectar", () -> {
            stopService(new Intent(this, SyncService.class));
            Prefs.of(this).edit().remove("key").commit();
            draw();
        });
    }
}
