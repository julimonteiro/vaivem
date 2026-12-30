package dev.jcmonteiro.vaivem;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Set;
import org.json.JSONException;
import org.json.JSONObject;

/** What still has to reach the Mac: one JSON file per job, oldest first. */
public class Queue {
    public static class Job {
        public String id, name, text;
        public File file; // null for text
        public boolean failed; // kept, but only sent again if asked
    }

    private static long last;
    private final File dir;

    public Queue(File dir) {
        this.dir = dir;
        new File(dir, "data").mkdirs();
    }

    private static String newId() {
        byte[] b = new byte[16];
        new SecureRandom().nextBytes(b);
        StringBuilder s = new StringBuilder();
        for (byte x : b) s.append(String.format("%02x", x & 0xff));
        return s.toString();
    }

    /** A place for the copy of a shared file, to be handed to addFile. */
    public File newData() {
        return new File(new File(dir, "data"), newId());
    }

    public String addText(String text) throws IOException {
        return add("text", text);
    }

    public String addFile(String name, File data) throws IOException {
        return add("name", name, "data", data.getName());
    }

    private synchronized String add(String... kv) throws IOException {
        String id = newId();
        try {
            JSONObject o = new JSONObject().put("id", id);
            for (int i = 0; i < kv.length; i += 2) o.put(kv[i], kv[i + 1]);
            synchronized (Queue.class) { last = Math.max(last + 1, System.currentTimeMillis()); }
            File tmp = new File(dir, id + ".tmp");
            Files.write(tmp.toPath(), o.toString().getBytes(StandardCharsets.UTF_8));
            Files.move(tmp.toPath(), new File(dir, String.format("%015d-%s.json", last, id)).toPath(), StandardCopyOption.ATOMIC_MOVE);
        } catch (JSONException e) {
            throw new IOException(e);
        }
        return id;
    }

    private File[] jobs() {
        File[] f = dir.listFiles((d, n) -> n.endsWith(".json"));
        if (f == null) return new File[0];
        Arrays.sort(f);
        return f;
    }

    private static Job load(File f) {
        try {
            JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
            Job j = new Job();
            j.id = o.getString("id");
            j.name = o.optString("name", "");
            j.text = o.optString("text", "");
            j.failed = o.optBoolean("failed");
            if (o.has("data")) j.file = new File(new File(f.getParentFile(), "data"), o.getString("data"));
            return j;
        } catch (IOException | JSONException e) {
            return null;
        }
    }

    public synchronized List<Job> all() {
        List<Job> list = new ArrayList<>();
        for (File f : jobs()) {
            Job j = load(f);
            if (j != null) list.add(j);
            else f.delete();
        }
        return list;
    }

    /** The oldest job worth trying, leaving aside the ones in skip. */
    public synchronized Job next(Set<String> skip) {
        for (Job j : all()) if (!j.failed && !skip.contains(j.id)) return j;
        return null;
    }

    public Job peek() {
        return next(Collections.emptySet());
    }

    public void fail(String id) { mark(id, true); }

    public void retry(String id) { mark(id, false); }

    private synchronized void mark(String id, boolean failed) {
        for (File f : jobs()) {
            if (!f.getName().endsWith("-" + id + ".json")) continue;
            try {
                JSONObject o = new JSONObject(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
                File tmp = new File(dir, id + ".tmp");
                Files.write(tmp.toPath(), o.put("failed", failed).toString().getBytes(StandardCharsets.UTF_8));
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException | JSONException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    public synchronized void done(String id) {
        for (File f : jobs()) {
            if (!f.getName().endsWith("-" + id + ".json")) continue;
            Job j = load(f);
            if (j != null && j.file != null) j.file.delete();
            f.delete();
        }
    }
}
