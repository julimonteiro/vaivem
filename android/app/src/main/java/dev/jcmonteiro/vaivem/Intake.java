package dev.jcmonteiro.vaivem;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import java.io.*;
import java.nio.file.Files;
import java.util.List;

/** Takes a private copy of shared or picked files and queues them. */
final class Intake {
    /** Returns how many could not be taken. */
    static int files(Context c, List<Uri> uris) {
        Queue queue = Prefs.queue(c);
        int bad = 0;
        for (Uri uri : uris) {
            // only content:// — a file:// path could point at this app's own secrets
            if (uri == null || !ContentResolver.SCHEME_CONTENT.equals(uri.getScheme())) {
                bad++;
                continue;
            }
            File copy = queue.newData();
            try (InputStream s = c.getContentResolver().openInputStream(uri)) {
                Files.copy(s, copy.toPath());
                queue.addFile(name(c, uri), copy);
            } catch (IOException | RuntimeException e) {
                copy.delete();
                bad++;
            }
        }
        return bad;
    }

    private static String name(Context c, Uri uri) {
        try (Cursor cursor = c.getContentResolver().query(uri, new String[] {OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst() && cursor.getString(0) != null) return cursor.getString(0);
        }
        String last = uri.getLastPathSegment();
        return last == null ? "arquivo" : last;
    }
}
