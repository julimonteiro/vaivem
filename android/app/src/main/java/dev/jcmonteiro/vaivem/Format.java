package dev.jcmonteiro.vaivem;

import java.util.Calendar;
import java.util.Locale;

/** The words the conversation screen shows. */
final class Format {
    private static final Locale PT = new Locale("pt", "BR");

    static String day(long at, long now) {
        if (at <= 0) return "Antes"; // saved by the first version, which kept no time
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        Calendar d = Calendar.getInstance();
        d.setTimeInMillis(now);
        if (same(c, d)) return "Hoje";
        d.add(Calendar.DAY_OF_MONTH, -1);
        if (same(c, d)) return "Ontem";
        return String.format(PT, "%td/%<tm", c);
    }

    private static boolean same(Calendar a, Calendar b) {
        return a.get(Calendar.YEAR) == b.get(Calendar.YEAR) && a.get(Calendar.DAY_OF_YEAR) == b.get(Calendar.DAY_OF_YEAR);
    }

    static String time(long at) {
        return at <= 0 ? "" : String.format(PT, "%tR", at);
    }

    static String size(long b) {
        if (b <= 0) return "";
        if (b < 1000) return b + " B";
        if (b < 1_000_000) return b / 1000 + " KB";
        if (b < 1_000_000_000) return String.format(PT, "%.1f MB", b / 1e6);
        return String.format(PT, "%.1f GB", b / 1e9);
    }

    static boolean isPicture(String name) {
        return name.toLowerCase(Locale.ROOT).matches(".+\\.(jpe?g|png|gif|webp|heic|heif|bmp)");
    }
}
