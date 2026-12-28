package com.km.mapper;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.util.ArrayDeque;
import java.util.function.Consumer;
import java.util.function.IntConsumer;
import rikka.shizuku.Shizuku;

/** Запускает Server с правами shell через Shizuku, без Termux. */
final class ServerRunner {
    private static Process process;
    static volatile Consumer<String> cursor;  // "x y" или "off"
    private static volatile String state;     // последняя строка STATE от сервера
    private static final ArrayDeque<String> lines = new ArrayDeque<>();

    static boolean shizukuRunning() { return Shizuku.pingBinder(); }

    static boolean permitted() {
        return shizukuRunning()
                && Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
    }

    static synchronized void start(Context c) {
        if (Updater.blocked(c)) { add("Нужно критическое обновление"); return; }
        if (process != null || !permitted()) return;
        ApplicationInfo app = c.getApplicationInfo();
        // cp: помощник ввода должен лежать там, откуда shell может его запускать
        synchronized (lines) { lines.clear(); }
        state = null;
        // exec 2>&1 в начале: ошибки cp и chmod тоже попадут в журнал
        String helper = c.getPackageName().endsWith(".beta") ? "kmbeta" : "kminput";
        String remote = "/data/local/tmp/" + helper + "-patch.jar";
        byte[] patch = Updater.verifiedPatch(c);    // null, если патча нет или подпись неверна
        String command = "exec 2>&1; echo 'Запуск сервера'; "
                + "pkill -x " + helper + "; rm -f /data/local/tmp/" + helper + "; "
                + "cp '" + app.nativeLibraryDir + "/libkminput.so' /data/local/tmp/" + helper + " && "
                + "chmod 700 /data/local/tmp/" + helper + " && "
                + (patch == null ? "" : "rm -f " + remote + "; head -c " + patch.length
                        + " > " + remote + " && chmod 400 " + remote + " && ")
                + "CLASSPATH='" + (patch == null ? "" : remote + ":") + app.sourceDir + "' "
                + "exec app_process /system/bin com.km.mapper.Server " + c.getPackageName();
        try {
            process = shell(command, "");
            final Process started = process;
            if (patch != null) {
                process.getOutputStream().write(patch);
                process.getOutputStream().flush();
            }
            new Thread(() -> read(started)).start();
        } catch (Exception e) {
            add("Не удалось запустить сервер: " + e);
        }
    }

    private static Process shell(String command, String arg) throws Exception {
        // метод закрыт в API 13; версия библиотеки в build.sh зафиксирована
        Method m = Shizuku.class.getDeclaredMethod("newProcess",
                String[].class, String[].class, String.class);
        m.setAccessible(true);
        return (Process) m.invoke(null, new String[]{"sh", "-c", command, "km", arg}, null, null);
    }

    static final String REPORT = "/sdcard/Download/TypeGod-diag.txt";

    /** Собирает отчёт об устройствах ввода; done получает 0, если файл записан. */
    static void diagnose(Context c, IntConsumer done) {
        String lib = c.getApplicationInfo().nativeLibraryDir + "/libkminput.so";
        String command = "exec > " + REPORT + " 2>&1 || exit 9; "
                + "echo '== TypeGod: проверка'; date; "
                + "getprop ro.product.model; getprop ro.build.version.release; "
                + "echo '== Журнал сервера'; printf '%s\\n' \"$1\"; "
                + "cp '" + lib + "' /data/local/tmp/kmdiag && chmod 700 /data/local/tmp/kmdiag && "
                + "/data/local/tmp/kmdiag diag; "
                + "echo '== /dev/input'; ls -l /dev/input; "
                + "echo '== USB'; lsusb; "
                + "echo '== Android'; dumpsys input | head -n 400";
        String log = log();
        new Thread(() -> {
            int code = -1;
            try {
                Process p = shell(command, log);
                code = p.waitFor();
            } catch (Exception e) {
                add("Проверка не удалась: " + e);
            }
            done.accept(code);
        }).start();
    }

    static synchronized boolean running() { return process != null; }

    /** "работает клавиатуры мыши сбои" или null, пока сервер не отозвался. */
    static String state() { return state; }

    /** "on" или "off"; строка дождётся в канале, даже если сервер ещё запускается. */
    static synchronized void send(String command) {
        if (process == null) return;
        try {
            process.getOutputStream().write((command + "\n").getBytes());
            process.getOutputStream().flush();
        } catch (IOException | RuntimeException e) {
            add("Команда не дошла до сервера: " + e);
        }
    }

    static synchronized void stop() {
        cursor("off");
        if (process == null) return;
        try {
            process.destroy();
        } catch (RuntimeException e) {
            add("Сервер уже остановлен: " + e);     // Shizuku мог быть выключен раньше
        }
        process = null;
        state = null;
    }

    /** Вывод нужно вычитывать всегда, иначе сервер встанет на заполненном канале. */
    private static void read(Process p) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream()))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.startsWith("CURSOR ")) cursor(line.substring(7));
                else if (!line.startsWith("STATE ")) add(line);
                else synchronized (ServerRunner.class) {
                    if (process == p) state = line.substring(6);
                }
            }
        } catch (Exception e) {
            add("Связь с сервером прервана: " + e);
        }
        try {
            add("Сервер остановился, код " + p.waitFor());
        } catch (InterruptedException | RuntimeException e) {
            add("Сервер остановился");
        }
        synchronized (ServerRunner.class) {
            if (process == p) {
                cursor("off");
                process = null;
                state = null;
            }
        }
    }

    private static void cursor(String where) {
        Consumer<String> to = cursor;
        if (to != null) to.accept(where);
    }

    private static void add(String line) {
        synchronized (lines) {
            lines.add(line);
            while (lines.size() > 60) lines.remove();
        }
    }

    static String log() {
        synchronized (lines) {
            return String.join("\n", lines);
        }
    }
}
