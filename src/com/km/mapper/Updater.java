package com.km.mapper;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import org.json.JSONObject;
import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.security.*;
import java.security.spec.X509EncodedKeySpec;
import java.util.function.Consumer;

/** Проверка версии и подписанные патчи серверной части (мышь, касания, макросы). */
final class Updater {
    static final String REPO = "https://github.com/blizov/typegod";
    static volatile String status = "Обновления ещё не проверялись";
    static volatile String newApk;
    static volatile java.util.function.BiConsumer<Integer, Integer> progress;

    private static String channel(Context c) {
        return c.getPackageName().endsWith(".beta") ? "beta" : "stable";
    }

    private static int code(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionCode;
        } catch (Exception e) { throw new IllegalStateException(e); }
    }

    private static File file(Context c, String name) { return new File(c.getFilesDir(), name); }

    static String describe(Context c) {
        String name = "?";
        try {
            name = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception ignored) { }
        int patch = 0;
        try {
            if (verifiedPatch(c) != null) patch = meta(c).getInt("number");
        } catch (Exception ignored) { }
        return "TypeGod " + name + " (" + channel(c) + "), патч: " + (patch == 0 ? "нет" : patch);
    }

    static void check(Context context, Consumer<String> done) {
        Context c = context.getApplicationContext();
        new Thread(() -> {
            try {
                String branch = channel(c).equals("beta") ? "beta" : "main";
                JSONObject v = new JSONObject(new String(download(
                        "https://raw.githubusercontent.com/blizov/typegod/" + branch
                        + "/version.json"), "UTF-8"));
                boolean newer = v.getInt("versionCode") > code(c);
                newApk = newer ? v.getString("apk") : null;
                String text = newer ? "Доступна версия " + v.getString("versionName")
                        : "Установлена актуальная версия";
                JSONObject p = v.optJSONObject("patch");
                if (!newer && p != null && p.getInt("baseCode") == code(c)
                        && p.getInt("number") > installed(c)) {
                    int files = Math.max(1, p.optInt("files", 1));
                    report(0, files);
                    byte[] data = download(p.getString("url"));
                    if (!valid(c, p, data)) throw new SecurityException("неверная подпись патча");
                    write(file(c, "patch.jar"), data);
                    write(file(c, "patch.json"), p.toString().getBytes("UTF-8"));
                    report(100, files);
                    text = "Патч " + p.getInt("number")
                            + " скачан. Остановите и снова запустите кеймаппер";
                }
                if (p == null && v.getInt("versionCode") == code(c) && file(c, "patch.jar").delete()) {
                    text = "Патч откатан. Перезапустите кеймаппер";
                }
                status = text;
            } catch (Exception e) {
                status = "Не удалось проверить: " + e.getMessage();
            }
            new Handler(Looper.getMainLooper()).post(() -> done.accept(status));
        }).start();
    }

    private static void report(int percent, int files) {
        java.util.function.BiConsumer<Integer, Integer> listener = progress;
        if (listener != null) new Handler(Looper.getMainLooper())
                .post(() -> listener.accept(percent, files));
    }

    private static JSONObject meta(Context c) throws Exception {
        return new JSONObject(new String(read(new FileInputStream(file(c, "patch.json"))), "UTF-8"));
    }

    private static int installed(Context c) {
        try {
            return verifiedPatch(c) == null ? 0 : meta(c).getInt("number");
        } catch (Exception e) { return 0; }
    }

    /** Подпись проверяется заново перед каждым запуском. */
    static byte[] verifiedPatch(Context c) {
        try {
            byte[] data = read(new FileInputStream(file(c, "patch.jar")));
            return valid(c, meta(c), data) ? data : null;
        } catch (Exception e) { return null; }
    }

    private static boolean valid(Context c, JSONObject p, byte[] data) throws Exception {
        int id = c.getResources().getIdentifier("update_key", "raw", c.getPackageName());
        String key = new String(read(c.getResources().openRawResource(id)), "UTF-8").trim();
        if (key.isEmpty() || p.getInt("baseCode") != code(c)) return false;
        Signature s = Signature.getInstance("SHA256withRSA");
        s.initVerify(KeyFactory.getInstance("RSA").generatePublic(
                new X509EncodedKeySpec(Base64.decode(key, Base64.DEFAULT))));
        // канал и номер тоже подписаны: чужой или переименованный патч не пройдёт
        s.update((channel(c) + ":" + code(c) + ":" + p.getInt("number") + "\n").getBytes("UTF-8"));
        s.update(data);
        return s.verify(Base64.decode(p.getString("signature"), Base64.DEFAULT));
    }

    private static byte[] download(String url) throws Exception {
        if (!url.startsWith("https://")) throw new IOException("нужен https");
        HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
        h.setConnectTimeout(10000);
        h.setReadTimeout(15000);
        h.setUseCaches(false);
        if (h.getResponseCode() != 200) throw new IOException("HTTP " + h.getResponseCode());
        return read(h.getInputStream());
    }

    private static byte[] read(InputStream in) throws IOException {
        try (InputStream i = in; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] b = new byte[8192];
            for (int n; (n = i.read(b)) > 0; ) {
                out.write(b, 0, n);
                if (out.size() > 4_000_000) throw new IOException("файл слишком большой");
            }
            return out.toByteArray();
        }
    }

    private static void write(File f, byte[] data) throws IOException {
        try (FileOutputStream o = new FileOutputStream(f)) { o.write(data); }
    }
}
