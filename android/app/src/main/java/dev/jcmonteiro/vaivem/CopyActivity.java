package dev.jcmonteiro.vaivem;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.widget.Toast;

/** Copies received text (Android only lets a focused window do it) and opens links. */
public class CopyActivity extends Activity {
    private boolean done;

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (!focus || done) return;
        done = true;
        String text = History.value(this, getIntent().getStringExtra("id"));
        if (text != null) {
            getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Vaivém", text));
            String t = text.trim();
            if (t.matches("(?i)https?://\\S+")) {
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(t)));
                } catch (RuntimeException e) {
                    Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show();
                }
            } else Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show();
        }
        finish();
    }
}
