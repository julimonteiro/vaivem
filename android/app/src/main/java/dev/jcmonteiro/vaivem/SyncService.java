package dev.jcmonteiro.vaivem;

import android.app.Service;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.IBinder;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;
import android.util.Log;
import java.io.*;
import java.nio.file.Files;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** Sends what is queued and waits for what the Mac has for us. */
public class SyncService extends Service {
    private static final long FIRST_WAIT = 5_000, LONGEST_WAIT = 300_000;
    private static final long HOLD = 10 * 60_000;
    private static final Object SENDING = new Object(), RECEIVING = new Object();
    private final Object wake = new Object();
    private PowerManager.WakeLock awake;
    private ConnectivityManager.NetworkCallback network;
    private volatile boolean running;
    private Thread sender, receiver;

    static void start(Context c) {
        if (!Prefs.paired(c)) return;
        try {
            c.startForegroundService(new Intent(c, SyncService.class));
        } catch (RuntimeException e) {
            Log.w("vaivem", "could not start now: " + e); // Android refuses some background starts
        }
    }

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        try {
            if (Build.VERSION.SDK_INT >= 34)
                startForeground(Notices.ONGOING, Notices.ongoing(this, "Aguardando o Mac"), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            else startForeground(Notices.ONGOING, Notices.ongoing(this, "Aguardando o Mac"));
        } catch (RuntimeException e) { // Android refuses some restarts in the background
            Log.w("vaivem", "not allowed to run now: " + e);
            stopSelf();
            return START_NOT_STICKY;
        }
        if (!running) {
            running = true;
            awake = getSystemService(PowerManager.class).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "vaivem:transfer");
            awake.setReferenceCounted(false);
            network = new ConnectivityManager.NetworkCallback() {
                @Override public void onAvailable(Network n) { poke(); }
            };
            getSystemService(ConnectivityManager.class).registerDefaultNetworkCallback(network);
            sender = new Thread(this::sendLoop);
            receiver = new Thread(this::receiveLoop);
            sender.start();
            receiver.start();
        }
        poke();
        return START_STICKY;
    }

    @Override public void onDestroy() {
        running = false;
        if (network != null) getSystemService(ConnectivityManager.class).unregisterNetworkCallback(network);
        if (sender != null) sender.interrupt();
        if (receiver != null) receiver.interrupt();
    }

    private void poke() {
        synchronized (wake) { wake.notifyAll(); }
    }

    private void pause(long ms) {
        synchronized (wake) {
            try {
                wake.wait(ms);
            } catch (InterruptedException ignored) {
            }
        }
    }

    private void status(String text) {
        if (running) Notices.manager(this).notify(Notices.ONGOING, Notices.ongoing(this, text));
    }

    /** A 401 means the Mac no longer knows this phone, unless the key has changed since. */
    private boolean unpaired(IOException e, String used) {
        if (!(e instanceof Api.Failed) || ((Api.Failed) e).status != 401) return false;
        if (!used.equals(Prefs.key(this))) return false;
        Prefs.of(this).edit().remove("key").commit();
        Notices.show(this, 2, "Vaivém desconectado", "Toque para parear de novo", new Intent(this, MainActivity.class));
        running = false;
        stopSelf();
        return true;
    }

    /** Lets the screens know the queue moved. */
    static void queueChanged(Context c) {
        Prefs.of(c).edit().putLong("queue", System.nanoTime()).apply();
    }

    private void online(boolean yes) {
        Prefs.of(this).edit().putBoolean("online", yes).apply();
    }

    private void sendLoop() {
        Queue queue = Prefs.queue(this);
        Map<String, long[]> later = new HashMap<>(); // id -> {not before, delay}
        long offline = FIRST_WAIT;
        while (running) {
            long now = SystemClock.elapsedRealtime(), soonest = 60_000;
            Set<String> skip = new HashSet<>();
            for (Map.Entry<String, long[]> d : later.entrySet())
                if (d.getValue()[0] > now) {
                    skip.add(d.getKey());
                    soonest = Math.min(soonest, d.getValue()[0] - now);
                }
            Queue.Job job;
            synchronized (wake) {
                job = queue.next(skip);
                if (job == null) pause(soonest);
            }
            if (job == null) continue;
            String key = Prefs.key(this);
            if (key == null) return;
            String title = job.file != null ? job.name : preview(job.text);
            // one sender at a time, even while an old service is still winding down
            synchronized (SENDING) {
                if (!running) return;
                try {
                    awake.acquire(HOLD);
                    if (job.file == null) Prefs.api(this).text(job.id, job.text);
                    else {
                        int[] shown = {-1};
                        Queue.Job current = job;
                        String name = job.name;
                        Prefs.api(this).upload(job.id, job.file, name, (sent, total) -> {
                            awake.acquire(HOLD);
                            int pct = (int) (100 * sent / Math.max(total, 1));
                            if (pct != shown[0]) {
                                status("Enviando " + name + " · " + (shown[0] = pct) + "%");
                                Prefs.of(this).edit().putString("progress", current.id + ":" + pct).apply();
                            }
                        });
                    }
                    long size = job.file == null ? 0 : job.file.length();
                    if (job.file != null && Format.isPicture(job.name)) Thumbs.save(this, job.id, job.file);
                    History.add(this, job.id, false, job.file == null ? "text" : "file", title, job.text, size);
                    queue.done(job.id);
                    later.remove(job.id);
                    queueChanged(this);
                    status("Aguardando o Mac");
                    offline = FIRST_WAIT;
                } catch (IOException e) {
                    if (unpaired(e, key)) return;
                    int code = e instanceof Api.Failed ? ((Api.Failed) e).status : 0;
                    if (job.file != null && !job.file.exists()) queue.done(job.id);
                    else if (Api.hopeless(code)) {
                        queue.fail(job.id);
                        queueChanged(this);
                        Notices.show(this, job.id.hashCode(), "Não foi possível enviar", title, new Intent(this, MainActivity.class));
                    } else if (code == 0) { // no contact at all: everything waits
                        status("Sem contato com o Mac, tentando de novo");
                        awake.release();
                        pause(offline);
                        offline = Math.min(offline * 2, LONGEST_WAIT);
                    } else { // the Mac refused this one for now: the others go ahead
                        status(code == 507 ? "Sem espaço no Mac para " + title : "O Mac recusou " + title + ", tentando mais tarde");
                        long[] d = later.get(job.id);
                        long delay = d == null ? FIRST_WAIT : Math.min(d[1] * 2, LONGEST_WAIT);
                        later.put(job.id, new long[] {SystemClock.elapsedRealtime() + delay, delay});
                    }
                } catch (RuntimeException e) {
                    Log.e("vaivem", "send", e);
                    pause(FIRST_WAIT);
                } finally {
                    if (awake.isHeld()) awake.release();
                }
            }
        }
    }

    private void receiveLoop() {
        long wait = FIRST_WAIT;
        boolean connected = false;
        while (running) {
            boolean failed = false;
            String key = Prefs.key(this);
            if (key == null) return;
            try {
                Api api = Prefs.api(this);
                // a first quick question, so the screen learns at once that the Mac answers
                List<Api.Item> items = api.outbox(connected ? 50 : 0);
                connected = true;
                online(true);
                synchronized (RECEIVING) {
                    for (Api.Item item : items) {
                        if (!running) return;
                        try {
                            receive(api, item);
                        } catch (IOException e) {
                            if (unpaired(e, key)) return;
                            // one bad item must not hold back the others
                            if (!(e instanceof Api.Failed && ((Api.Failed) e).status == 410)) failed = true;
                        } catch (RuntimeException e) {
                            Log.e("vaivem", "receive " + item.id, e);
                            failed = true;
                        }
                    }
                }
            } catch (IOException e) {
                if (unpaired(e, key)) return;
                failed = true;
                connected = false;
                online(false);
            } catch (RuntimeException e) {
                Log.e("vaivem", "receive", e);
                failed = true;
            }
            if (failed) {
                status("Sem contato com o Mac ou item pendente");
                pause(wait);
                wait = Math.min(wait * 2, LONGEST_WAIT);
            } else wait = FIRST_WAIT;
        }
    }

    private static String preview(String text) {
        String t = text.replace('\n', ' ');
        return t.length() > 60 ? t.substring(0, 60) + "…" : t;
    }

    private void receive(Api api, Api.Item item) throws IOException {
        int notice = item.id.hashCode();
        if (!History.has(this, item.id)) { // already saved but the ack was lost
            if (item.kind.equals("text")) {
                History.add(this, item.id, true, "text", preview(item.text), item.text, 0);
                Notices.show(this, notice, "Texto do Mac (toque para copiar)", preview(item.text), Notices.copy(this, item.id));
            } else {
                Uri saved = fetch(api, item);
                History.add(this, item.id, true, "file", item.name, saved.toString(), item.size);
                Notices.show(this, notice, "Arquivo do Mac", item.name, Notices.view(saved.toString(), item.name));
                status("Conectado ao Mac");
            }
        }
        api.ack(item.id);
    }

    /** Downloads to private storage (resumable), then publishes to Download/Vaivém. */
    private Uri fetch(Api api, Api.Item item) throws IOException {
        File dir = new File(getFilesDir(), "incoming");
        dir.mkdirs();
        File part = new File(dir, item.id);
        if (part.length() > item.size) part.delete();
        long have = part.length();
        // the file exists twice for a moment: here and in Downloads
        if (dir.getUsableSpace() < 2 * item.size - have + (200L << 20)) {
            Notices.show(this, item.id.hashCode(), "Sem espaço no celular", item.name, null);
            throw new IOException("no space");
        }
        status("Recebendo " + item.name);
        if (have < item.size || !part.exists()) {
            try (OutputStream out = new FileOutputStream(part, true)) {
                awake.acquire(6 * HOLD);
                api.download(item.id, out, have);
            } finally {
                if (awake.isHeld()) awake.release();
            }
        }
        if (part.length() != item.size) throw new IOException("incomplete");

        Uri uri;
        try {
            uri = publish(part, item.name);
        } catch (RuntimeException e) { // e.g. too many files already with this name
            int dot = item.name.lastIndexOf('.');
            if (dot < 0) dot = item.name.length();
            uri = publish(part, item.name.substring(0, dot) + " " + System.currentTimeMillis() + item.name.substring(dot));
        }
        part.delete();
        return uri;
    }

    private Uri publish(File part, String name) throws IOException {
        ContentResolver r = getContentResolver();
        ContentValues v = new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
        v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Vaivém");
        v.put(MediaStore.MediaColumns.IS_PENDING, 1);
        Uri uri = r.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
        if (uri == null) throw new IOException("could not create the file");
        try (OutputStream out = r.openOutputStream(uri)) {
            Files.copy(part.toPath(), out);
            v.clear();
            v.put(MediaStore.MediaColumns.IS_PENDING, 0);
            r.update(uri, v, null, null);
        } catch (IOException | RuntimeException e) {
            r.delete(uri, null, null);
            throw e;
        }
        return uri;
    }
}
