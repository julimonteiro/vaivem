package dev.jcmonteiro.vaivem;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.widget.TextView;
import android.widget.Toast;
import java.io.*;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/** "Compartilhar → Vaivém": takes a private copy, queues it and leaves. */
public class ShareActivity extends Activity {
    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Prefs.paired(this)) {
            Toast.makeText(this, "Pareie o celular com o Mac primeiro", Toast.LENGTH_LONG).show();
            startActivity(new Intent(this, MainActivity.class));
            finish();
            return;
        }
        TextView t = new TextView(this);
        t.setText("Preparando para enviar…");
        int pad = (int) (24 * getResources().getDisplayMetrics().density);
        t.setPadding(pad, pad, pad, pad);
        setContentView(t);
        setFinishOnTouchOutside(false);

        Intent in = getIntent();
        List<Uri> uris = new ArrayList<>();
        if (Intent.ACTION_SEND_MULTIPLE.equals(in.getAction())) {
            ArrayList<Uri> many = in.getParcelableArrayListExtra(Intent.EXTRA_STREAM);
            if (many != null) uris.addAll(many);
        } else {
            Uri one = in.getParcelableExtra(Intent.EXTRA_STREAM);
            if (one != null) uris.add(one);
        }
        CharSequence text = in.getCharSequenceExtra(Intent.EXTRA_TEXT);
        new Thread(() -> queue(uris, text)).start();
    }

    private void queue(List<Uri> uris, CharSequence text) {
        Queue queue = Prefs.queue(this);
        int ok = 0, bad = 0;
        for (Uri uri : uris) {
            // only content:// — a file:// path could point at this app's own secrets
            if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                bad++;
                continue;
            }
            File copy = queue.newData();
            try (InputStream s = getContentResolver().openInputStream(uri)) {
                Files.copy(s, copy.toPath());
                queue.addFile(name(uri), copy);
                ok++;
            } catch (IOException | RuntimeException e) {
                copy.delete();
                bad++;
            }
        }
        if (uris.isEmpty() && text != null && text.length() > 0) {
            try {
                queue.addText(text.toString());
                ok++;
            } catch (IOException e) {
                bad++;
            }
        }
        String message = bad > 0 ? "Não consegui preparar " + bad + " item(ns). Há espaço no celular?"
                : ok > 0 ? "Enviando para o Mac" : "Nada para enviar";
        runOnUiThread(() -> {
            SyncService.queueChanged(this);
            SyncService.start(this);
            Toast.makeText(getApplicationContext(), message, Toast.LENGTH_LONG).show();
            finish();
        });
    }

    private String name(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst() && c.getString(0) != null) return c.getString(0);
        }
        String last = uri.getLastPathSegment();
        return last == null ? "arquivo" : last;
    }
}
