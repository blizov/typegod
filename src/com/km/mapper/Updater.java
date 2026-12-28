package com.km.mapper;

import android.app.PendingIntent;
import android.content.*;
import android.content.pm.PackageInstaller;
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

    static String notes(Context c) {
        try {
            int id = c.getResources().getIdentifier("notes", "raw", c.getPackageName());
            String text = new String(read(c.getResources().openRawResource(id)), "UTF-8").trim();
            if (verifiedPatch(c) != null) text += "\nПатч: " + meta(c).optString("notes", "не указано");
            return text;
        } catch (Exception e) { return "не указано"; }
    }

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

    static volatile JSONObject patchOffer;
    static volatile String apkOffer;      // имя новой версии
    static volatile String size = "?", news = "";
    private static int seen;              // самая новая версия, которую уже показал сервер

    static boolean blocked(Context c) {
        return c.getSharedPreferences("upd", 0).getInt("min", 0) > code(c);
    }

    static void check(Context context, Consumer<String> done) {
        Context c = context.getApplicationContext();
        run(done, () -> {
            synchronized (Updater.class) {
                String branch = channel(c).equals("beta") ? "beta" : "main";
                // ?t= обходит кэш GitHub, из-за которого приходил старый файл
                JSONObject v = new JSONObject(new String(download(
                        "https://raw.githubusercontent.com/blizov/typegod/" + branch
                        + "/version.json?t=" + System.currentTimeMillis()), "UTF-8"));
                int latest = v.getInt("versionCode");
                if (latest < seen) return status;      // устаревший ответ не затирает новый
                seen = latest;
                int min = v.optInt("minCode", 0);
                c.getSharedPreferences("upd", 0).edit().putInt("min", min <= latest ? min : 0).apply();
                apkOffer = latest > code(c) ? v.getString("versionName") : null;
                patchOffer = null;
                if (apkOffer != null) {
                    news = v.optString("notes", "не указано");
                    size = weigh(REPO + "/releases/download/v" + apkOffer
                            + (branch.equals("beta") ? "-beta" : "") + "/TypeGod-" + channel(c) + ".apk");
                }
                if (apkOffer != null) return "Доступно обновление " + apkOffer
                        + "\nЧто нового: " + v.optString("notes", "не указано");
                JSONObject p = v.optJSONObject("patch");
                if (p != null && p.getInt("baseCode") == code(c) && p.getInt("number") > installed(c)) {
                    patchOffer = p;
                    news = p.optString("notes", "не указано");
                    size = weigh(p.getString("url"));
                    return "Доступен патч " + p.getInt("number")
                            + "\nЧто нового: " + p.optString("notes", "не указано");
                }
                if (p == null && latest == code(c) && file(c, "patch.jar").delete())
                    return "Патч откатан. Перезапустите кеймаппер";
                return "Установлена актуальная версия";
            }
        });
    }

    private static String weigh(String url) {
        try {
            HttpURLConnection h = (HttpURLConnection) new URL(url).openConnection();
            h.setRequestMethod("HEAD");
            h.setRequestProperty("Accept-Encoding", "identity");
            h.setConnectTimeout(8000);
            h.setReadTimeout(8000);
            long n = h.getResponseCode() == 200 ? h.getContentLengthLong() : -1;
            if (n < 0) return "неизвестен";
            return n < 1 << 20 ? String.format("%.1f КБ", n / 1024.0)
                    : String.format("%.1f МБ", n / 1048576.0);
        } catch (IOException e) { return "неизвестен"; }
    }

    static String version(Context c) {
        try {
            return c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
        } catch (Exception e) { return "?"; }
    }

    static void downloadPatch(Context context, Consumer<String> done) {
        Context c = context.getApplicationContext();
        JSONObject p = patchOffer;
        if (p == null) return;
        run(done, () -> {
            int files = Math.max(1, p.optInt("files", 1));
            report(0, files);
            byte[] data = download(p.getString("url"));
            if (!valid(c, p, data)) throw new SecurityException("неверная подпись патча");
            write(file(c, "patch.jar"), data);
            write(file(c, "patch.json"), p.toString().getBytes("UTF-8"));
            patchOffer = null;
            report(100, files);
            return "Патч " + p.getInt("number") + " установлен. Перезапустите кеймаппер";
        });
    }

    /** Скачивает APK из релиза и отдаёт системному установщику. Подпись проверяет Android. */
    static void installApk(Context context, Consumer<String> done) {
        Context c = context.getApplicationContext();
        String version = apkOffer;
        if (version == null) return;
        String tag = "v" + version + (channel(c).equals("beta") ? "-beta" : "");
        run(done, () -> {
            HttpURLConnection h = (HttpURLConnection) new URL(REPO + "/releases/download/" + tag
                    + "/TypeGod-" + channel(c) + ".apk").openConnection();
            h.setConnectTimeout(10000);
            h.setReadTimeout(30000);
            if (h.getResponseCode() != 200)
                throw new IOException("релиз ещё не готов, HTTP " + h.getResponseCode());
            PackageInstaller installer = c.getPackageManager().getPackageInstaller();
            PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                    PackageInstaller.SessionParams.MODE_FULL_INSTALL);
            params.setAppPackageName(c.getPackageName());
            if (android.os.Build.VERSION.SDK_INT >= 31) params.setRequireUserAction(
                    PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED);
            int id = installer.createSession(params);
            try (PackageInstaller.Session session = installer.openSession(id)) {
                long total = h.getContentLength(), got = 0;
                try (InputStream in = h.getInputStream();
                     OutputStream out = session.openWrite("apk", 0, total)) {
                    byte[] buffer = new byte[65536];
                    int shown = -1;
                    for (int n; (n = in.read(buffer)) > 0; ) {
                        out.write(buffer, 0, n);
                        got += n;
                        int percent = total > 0 ? (int) (got * 100 / total) : 0;
                        if (percent != shown) report(shown = percent, 0);
                    }
                    session.fsync(out);
                }
                String action = c.getPackageName() + ".INSTALL";
                c.registerReceiver(new BroadcastReceiver() {
                    @Override public void onReceive(Context x, Intent i) {
                        int result = i.getIntExtra(PackageInstaller.EXTRA_STATUS, -1);
                        if (result == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                            Intent ask = i.getParcelableExtra(Intent.EXTRA_INTENT);
                            c.startActivity(ask.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                            return;
                        }
                        if (result != PackageInstaller.STATUS_SUCCESS) status = "Не установилось: "
                                + i.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                        c.unregisterReceiver(this);
                    }
                }, new IntentFilter(action), Context.RECEIVER_NOT_EXPORTED);
                session.commit(PendingIntent.getBroadcast(c, id,
                        new Intent(action).setPackage(c.getPackageName()),
                        PendingIntent.FLAG_MUTABLE).getIntentSender());
            }
            return "Подтвердите установку " + version;
        });
    }

    private interface Job { String run() throws Exception; }

    private static void run(Consumer<String> done, Job job) {
        new Thread(() -> {
            try {
                status = job.run();
            } catch (Exception e) {
                status = "Не получилось: " + e.getMessage();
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
