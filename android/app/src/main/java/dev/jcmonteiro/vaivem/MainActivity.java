package dev.jcmonteiro.vaivem;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.text.InputType;
import android.view.View;
import android.widget.*;
import java.io.IOException;

public class MainActivity extends Activity {
    private static final String DEFAULT_URL = BuildConfig.SERVER_URL;
    private LinearLayout page;
    private Chat chat;
    private final SharedPreferences.OnSharedPreferenceChangeListener changed = (p, k) -> runOnUiThread(this::draw);

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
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
        if (Prefs.paired(this)) {
            if (chat == null) {
                chat = new Chat(this);
                page = null;
                setContentView(chat.view);
            }
            chat.draw();
            return;
        }
        // keep what is being typed on the pairing form
        if (page != null) return;
        chat = null;
        ScrollView scroll = new ScrollView(this);
        page = new LinearLayout(this);
        page.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (20 * getResources().getDisplayMetrics().density);
        page.setPadding(pad, pad, pad, pad);
        scroll.addView(page);
        setContentView(scroll);
        form();
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == Chat.PICK && result == RESULT_OK && data != null && chat != null) chat.picked(data);
    }

    private void form() {
        label("Parear com o Mac", 22);
        // a password manager once filled the wrong address here
        getWindow().getDecorView().setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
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
                        draw();
                    }
                });
            }).start();
        });
    }

}
