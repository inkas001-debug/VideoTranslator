package com.punes.videotranslator;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.Locale;

/** Small in-app log shown on the log screen. Never logs API keys. */
final class Log {
    private Log() {}

    private static final int MAX = 400;
    private static final ArrayDeque<String> lines = new ArrayDeque<>();
    private static final SimpleDateFormat fmt = new SimpleDateFormat("HH:mm:ss.SSS", Locale.US);

    static void d(String msg) {
        String line = fmt.format(new Date()) + "  " + msg;
        synchronized (lines) {
            lines.addLast(line);
            while (lines.size() > MAX) lines.removeFirst();
        }
        android.util.Log.d("VideoTranslator", msg);
    }

    static String all() {
        synchronized (lines) {
            StringBuilder b = new StringBuilder();
            for (String l : lines) b.append(l).append('\n');
            return b.toString();
        }
    }

    static void clear() {
        synchronized (lines) { lines.clear(); }
    }

    static String cut(String s, int n) {
        if (s == null) return "null";
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n) + "…" : s;
    }
}
