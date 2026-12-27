package com.km.mapper;

import android.app.ActivityManager;
import android.app.ApplicationExitInfo;
import android.content.Context;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Date;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Сохраняет причину падения, чтобы показать её при следующем запуске. */
final class CrashLog {
    private static boolean installed;

    static File file(Context c) {
        return new File(c.getExternalFilesDir(null), "crash.txt");
    }

    static void install(Context c) {
        if (installed) return;
        installed = true;
        final File f = file(c);
        final Thread.UncaughtExceptionHandler next = Thread.getDefaultUncaughtExceptionHandler();
        Thread.setDefaultUncaughtExceptionHandler((thread, error) -> {
            try (PrintWriter w = new PrintWriter(f, "UTF-8")) {
                error.printStackTrace(w);
            } catch (IOException ignored) {
                // записать некуда, системный обработчик всё равно сработает
            }
            if (next != null) next.uncaughtException(thread, error);
        });
    }

    /** Java-исключение плюс то, что Android сам помнит о последних смертях процесса. */
    static String report(Context c) {
        StringBuilder out = new StringBuilder();
        String java = read(c);
        if (!java.isEmpty()) out.append("=== Java ===\n").append(java);
        ActivityManager am = c.getSystemService(ActivityManager.class);
        for (ApplicationExitInfo info : am.getHistoricalProcessExitReasons(null, 0, 3)) {
            out.append("\n=== ").append(new Date(info.getTimestamp()))
                    .append("\nreason=").append(reason(info.getReason()))
                    .append(" status=").append(info.getStatus())
                    .append("\n").append(info.getDescription()).append('\n');
            if (info.getReason() == ApplicationExitInfo.REASON_CRASH_NATIVE
                    || info.getReason() == ApplicationExitInfo.REASON_ANR)
                out.append(trace(info));
        }
        return out.toString();
    }

    private static String reason(int r) {
        switch (r) {
            case ApplicationExitInfo.REASON_CRASH: return "CRASH (Java)";
            case ApplicationExitInfo.REASON_CRASH_NATIVE: return "CRASH_NATIVE";
            case ApplicationExitInfo.REASON_ANR: return "ANR (зависание)";
            case ApplicationExitInfo.REASON_LOW_MEMORY: return "LOW_MEMORY";
            case ApplicationExitInfo.REASON_SIGNALED: return "SIGNALED";
            case ApplicationExitInfo.REASON_USER_REQUESTED: return "USER_REQUESTED";
            default: return String.valueOf(r);
        }
    }

    /** Нативный отчёт двоичный, поэтому берём из него только говорящие строки. */
    private static String trace(ApplicationExitInfo info) {
        try (InputStream in = info.getTraceInputStream()) {
            if (in == null) return "";
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            for (int n; (n = in.read(buf)) > 0 && bytes.size() < 4_000_000; ) bytes.write(buf, 0, n);
            Set<String> found = new LinkedHashSet<>();
            Matcher m = Pattern.compile("[\\x20-\\x7e]{4,}")
                    .matcher(new String(bytes.toByteArray(), StandardCharsets.ISO_8859_1));
            int length = 0;
            while (m.find() && length < 6000) {
                String s = m.group();
                if (s.matches(".*(SIG[A-Z]{3}|[Aa]bort|[Ff]atal|hwui|skia|Render|\\.so|km\\.mapper).*")
                        && found.add(s)) length += s.length();
            }
            return String.join("\n", found) + "\n";
        } catch (IOException e) {
            return "трасса не прочиталась: " + e + "\n";
        }
    }

    static String read(Context c) {
        try {
            return new String(Files.readAllBytes(file(c).toPath()), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return "";
        }
    }
}
