package dev.jcmonteiro.vaivem;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** The public API of the Mac server. */
public class Api {
    public static final int CHUNK = 4 << 20;

    public static class Failed extends IOException {
        public final int status;
        Failed(int status) { super("HTTP " + status); this.status = status; }
    }

    /** Sending this again can never work; anything else is worth another try. */
    static boolean hopeless(int status) {
        return status == 400 || status == 413;
    }

    public static class Item {
        public String id, kind, name, text;
        public long size;
    }

    public interface Progress { void at(long sent, long total); }

    private final String base, key;

    public Api(String base, String key) {
        this.base = checkUrl(base);
        this.key = key;
    }

    /** Only HTTPS, except loopback for tests. */
    static String checkUrl(String url) {
        String u = url.trim().replaceAll("/+$", "");
        URI uri = URI.create(u);
        String host = uri.getHost();
        boolean local = "127.0.0.1".equals(host) || "localhost".equals(host);
        if (host == null || !("https".equals(uri.getScheme()) || (local && "http".equals(uri.getScheme()))))
            throw new IllegalArgumentException("o endereço precisa começar com https://");
        return u;
    }

    private HttpURLConnection open(String method, String path) throws IOException {
        HttpURLConnection c = (HttpURLConnection) URI.create(base + path).toURL().openConnection();
        c.setRequestMethod(method);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(70_000);
        c.setInstanceFollowRedirects(false);
        if (key != null) c.setRequestProperty("Authorization", "Bearer " + key);
        return c;
    }

    private static String read(InputStream in) throws IOException {
        if (in == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        copy(in, b);
        return new String(b.toByteArray(), StandardCharsets.UTF_8);
    }

    private static long copy(InputStream in, OutputStream out) throws IOException {
        byte[] buf = new byte[1 << 16];
        long total = 0;
        try (InputStream i = in) {
            for (int n; (n = i.read(buf)) > 0; total += n) out.write(buf, 0, n);
        }
        return total;
    }

    private static String send(HttpURLConnection c, byte[] body, int length) throws IOException {
        if (body != null) {
            c.setDoOutput(true);
            c.setFixedLengthStreamingMode(length);
            try (OutputStream o = c.getOutputStream()) { o.write(body, 0, length); }
        }
        int status = c.getResponseCode();
        if (status >= 300) throw new Failed(status);
        return read(c.getInputStream());
    }

    private String json(String method, String path, JSONObject body) throws IOException {
        HttpURLConnection c = open(method, path);
        byte[] b = body == null ? null : body.toString().getBytes(StandardCharsets.UTF_8);
        if (b != null) c.setRequestProperty("Content-Type", "application/json");
        return send(c, b, b == null ? 0 : b.length);
    }

    private static JSONObject obj(Object... kv) {
        try {
            JSONObject o = new JSONObject();
            for (int i = 0; i < kv.length; i += 2) o.put((String) kv[i], kv[i + 1]);
            return o;
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static String pair(String base, String code) throws IOException {
        try {
            return new JSONObject(new Api(base, null).json("POST", "/v1/pair", obj("code", code.trim()))).getString("key");
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    /** Sends a file, continuing from wherever the Mac already is. */
    public void upload(String id, File file, String name, Progress progress) throws IOException {
        long size = file.length();
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            JSONObject at = new JSONObject(json("POST", "/v1/uploads", obj("id", id, "name", name, "size", size)));
            byte[] buf = null;
            int conflicts = 0;
            while (!at.getBoolean("done")) {
                long offset = at.getLong("offset");
                int n = (int) Math.min(CHUNK, size - offset);
                if (buf == null) buf = new byte[CHUNK];
                f.seek(offset);
                f.readFully(buf, 0, n);
                HttpURLConnection c = open("PUT", "/v1/uploads/" + id + "?offset=" + offset);
                c.setDoOutput(true);
                c.setFixedLengthStreamingMode(n);
                try (OutputStream o = c.getOutputStream()) { o.write(buf, 0, n); }
                int status = c.getResponseCode();
                if (status == 409 && ++conflicts < 5) at = new JSONObject(read(c.getErrorStream()));
                else if (status >= 300) throw new Failed(status);
                else at = new JSONObject(read(c.getInputStream()));
                if (progress != null) progress.at(at.getLong("offset"), size);
            }
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    public void text(String id, String text) throws IOException {
        json("POST", "/v1/text", obj("id", id, "text", text));
    }

    public List<Item> outbox(int waitSeconds) throws IOException {
        try {
            JSONArray a = new JSONArray(json("GET", "/v1/outbox?wait=" + waitSeconds, null));
            List<Item> items = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Item it = new Item();
                it.id = o.getString("id");
                it.kind = o.getString("kind");
                it.name = o.getString("name");
                it.text = o.getString("text");
                it.size = o.getLong("size");
                if (!it.id.matches("[0-9a-f]{32}")) throw new IOException("bad id");
                items.add(it);
            }
            return items;
        } catch (JSONException e) {
            throw new IOException(e);
        }
    }

    public void download(String itemId, OutputStream out, long from) throws IOException {
        HttpURLConnection c = open("GET", "/v1/outbox/" + itemId + "/content");
        if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
        int status = c.getResponseCode();
        if (status != (from > 0 ? 206 : 200)) throw new Failed(status);
        copy(c.getInputStream(), out);
    }

    public void ack(String itemId) throws IOException {
        send(open("POST", "/v1/outbox/" + itemId + "/ack"), new byte[0], 0);
    }
}
