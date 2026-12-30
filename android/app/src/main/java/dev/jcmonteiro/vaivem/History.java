package dev.jcmonteiro.vaivem;

import android.content.Context;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The last things exchanged, newest first. */
final class History {
    private static final int LIMIT = 50;

    static synchronized JSONArray all(Context c) {
        try {
            return new JSONArray(Prefs.of(c).getString("history", "[]"));
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    static synchronized void add(Context c, String id, boolean in, String kind, String title, String value, long size) {
        try {
            JSONArray old = all(c), now = new JSONArray();
            now.put(new JSONObject().put("id", id).put("in", in).put("kind", kind).put("title", title).put("value", value)
                    .put("size", size).put("at", System.currentTimeMillis()));
            for (int i = 0; i < old.length() && now.length() < LIMIT; i++) now.put(old.get(i));
            Prefs.of(c).edit().putString("history", now.toString()).commit();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    static String value(Context c, String id) {
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++)
            if (a.optJSONObject(i).optString("id").equals(id)) return a.optJSONObject(i).optString("value");
        return null;
    }

    static boolean has(Context c, String id) {
        JSONArray a = all(c);
        for (int i = 0; i < a.length(); i++)
            if (id.equals(a.optJSONObject(i).optString("id"))) return true;
        return false;
    }
}
