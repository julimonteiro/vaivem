package dev.jcmonteiro.vaivem;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.util.LruCache;
import android.util.Size;
import android.widget.ImageView;
import java.io.*;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Small pictures for the conversation. */
final class Thumbs {
    private static final int WIDTH = 600;
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(20);
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor();

    static File file(Context c, String id) {
        return new File(new File(c.getFilesDir(), "thumbs"), id + ".jpg");
    }

    /** The copy of a sent file is deleted afterwards, so its picture is kept now. */
    static void save(Context c, String id, File source) {
        try {
            Bitmap b = decode(ImageDecoder.createSource(source));
            File out = file(c, id);
            out.getParentFile().mkdirs();
            try (OutputStream o = new FileOutputStream(out)) {
                b.compress(Bitmap.CompressFormat.JPEG, 80, o);
            }
        } catch (IOException | RuntimeException e) {
            // no picture, the name is still shown
        }
    }

    private static Bitmap decode(ImageDecoder.Source source) throws IOException {
        return ImageDecoder.decodeBitmap(source, (d, info, s) -> {
            d.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
            int w = info.getSize().getWidth();
            if (w > WIDTH) d.setTargetSize(WIDTH, Math.max(1, info.getSize().getHeight() * WIDTH / w));
        });
    }

    /** When the system makes no thumbnail, the picture itself is read, scaled down. */
    private static void whole(Context c, ImageView view, String id, Uri uri, Runnable missing) {
        try {
            Bitmap b = decode(ImageDecoder.createSource(c.getContentResolver(), uri));
            CACHE.put(id, b);
            view.post(() -> view.setImageBitmap(b));
        } catch (IOException | RuntimeException e) {
            android.util.Log.w("vaivem", "cannot read picture " + id + ": " + e);
            view.post(missing);
        }
    }

    /** Fills the view when the picture is ready: a received file (uri) or a saved thumbnail. */
    static void into(ImageView view, String id, String uri, Runnable missing) {
        Bitmap cached = CACHE.get(id);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        Context c = view.getContext().getApplicationContext();
        WORKER.execute(() -> {
            try {
                Bitmap b = uri != null ? c.getContentResolver().loadThumbnail(Uri.parse(uri), new Size(WIDTH, WIDTH), null)
                        : BitmapFactory.decodeFile(file(c, id).getPath());
                if (b == null) return;
                CACHE.put(id, b);
                view.post(() -> view.setImageBitmap(b));
            } catch (IOException | RuntimeException e) {
                android.util.Log.w("vaivem", "no thumbnail for " + id + ": " + e);
                if (uri != null) whole(c, view, id, Uri.parse(uri), missing);
                else view.post(missing);
            }
        });
    }
}
