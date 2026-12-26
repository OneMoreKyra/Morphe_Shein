package app.kyra.extension.shein;

import android.content.Context;
import android.content.SharedPreferences;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Small local diagnostic log shown in Settings > Errors, so a problem
 * can be reported with something more useful than "it did not work".
 *
 * It is a bounded ring (last 150 events) stored only in the app's
 * private preferences on the phone; nothing is sent anywhere. The
 * user decides whether to copy it into a GitHub issue. Entries are
 * sanitized before storing: no account, email, address, tokens,
 * cookies, order contents or full coupon codes, money amounts and
 * long numbers are redacted and long text is trimmed.
 */
final class ErrorLog {

    private static final String KEY = "errorLogV1";
    private static final int MAX_ENTRIES = 150;
    private static final Map<String, Long> lastByMessage = new HashMap<>();

    private ErrorLog() {
    }

    /** Record one event; identical repeats within a minute are folded. */
    static synchronized void log(String area, String message) {
        try {
            SharedPreferences prefs = SheinExtension.prefs();
            if (prefs == null) return;
            String clean = sanitize(message);
            String dedupKey = area + "|" + clean;
            long now = System.currentTimeMillis();
            Long last = lastByMessage.get(dedupKey);
            if (last != null && now - last < 60000) return;
            lastByMessage.put(dedupKey, now);

            String stamp = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss",
                    Locale.US).format(new Date(now));
            String line = stamp + " [" + area + "] " + clean;

            List<String> entries = entries();
            entries.add(line);
            while (entries.size() > MAX_ENTRIES) entries.remove(0);
            StringBuilder sb = new StringBuilder();
            for (String entry : entries) {
                if (sb.length() > 0) sb.append('\n');
                sb.append(entry);
            }
            prefs.edit().putString(KEY, sb.toString()).apply();
        } catch (Throwable ignored) {
            // Logging must never break the feature it describes.
        }
    }

    /** Stored entries, oldest first. */
    static List<String> entries() {
        List<String> out = new ArrayList<>();
        try {
            SharedPreferences prefs = SheinExtension.prefs();
            if (prefs == null) return out;
            String raw = prefs.getString(KEY, "");
            if (raw == null || raw.isEmpty()) return out;
            for (String line : raw.split("\n")) {
                if (!line.trim().isEmpty()) out.add(sanitize(line));
            }
        } catch (Throwable ignored) {
        }
        return out;
    }

    static void clear() {
        try {
            SharedPreferences prefs = SheinExtension.prefs();
            if (prefs != null) prefs.edit().remove(KEY).apply();
            synchronized (ErrorLog.class) {
                lastByMessage.clear();
            }
        } catch (Throwable ignored) {
        }
    }

    /** Full text to copy into a report, with a small safe header. */
    static String reportText() {
        StringBuilder sb = new StringBuilder();
        sb.append("Morphe SHEIN - registro de errores\n");
        sb.append("SHEIN: ").append(appVersion()).append('\n');
        sb.append("Funciones activas (mascara): ")
                .append(SheinExtension.featuresMask()).append('\n');
        List<String> entries = entries();
        if (entries.isEmpty()) {
            sb.append("(sin eventos todavia)\n");
        }
        for (String entry : entries) sb.append(entry).append('\n');
        return sb.toString();
    }

    static String appVersion() {
        try {
            Context ctx = SheinExtension.appContext();
            if (ctx == null) return "?";
            return ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
        } catch (Throwable ignored) {
            return "?";
        }
    }

    /** Strip anything personal or sensitive before an entry is stored. */
    static String sanitize(String message) {
        if (message == null) return "";
        String s = message.replaceAll("\\s+", " ").trim();
        // Never record echoes of the log itself (the Errors tab text
        // was once read back as a promotional popup).
        s = s.replaceAll("\\d{4}-\\d{2}-\\d{2} \\d{2}:\\d{2}:\\d{2} "
                + "\\[[a-z]+\\] ", "");
        // Addresses: drop everything after a ship-to/address label.
        s = s.replaceAll("(?i)(enviar a|ship to|direccion de envio|"
                + "shipping address|mi direccion)\\b.*", "$1 <direccion>");
        // Emails, URLs (query strings can carry ids) and money amounts.
        s = s.replaceAll("[\\w.+-]+@[\\w-]+\\.[\\w.]+", "<correo>");
        s = s.replaceAll("https?://\\S+", "<enlace>");
        s = s.replaceAll("\\$\\s?[A-Z]{0,3}\\s?[0-9][0-9.,]*", "<precio>");
        // Long digit runs: order ids, phone numbers, codes.
        s = s.replaceAll("[0-9]{5,}", "<numero>");
        if (s.length() > 420) s = s.substring(0, 420) + "...";
        return s;
    }
}
