package dev.jcmonteiro.vaivem;

import android.content.Context;
import android.content.SharedPreferences;

final class Prefs {
    static SharedPreferences of(Context c) { return c.getSharedPreferences("vaivem", Context.MODE_PRIVATE); }
    static String key(Context c) { return of(c).getString("key", null); }
    static boolean paired(Context c) { return key(c) != null; }
    static Api api(Context c) { return new Api(of(c).getString("url", ""), key(c)); }
    static Queue queue(Context c) { return new Queue(new java.io.File(c.getFilesDir(), "queue")); }
}
