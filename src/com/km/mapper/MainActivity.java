package com.km.mapper;

import android.app.Activity;
import android.app.Dialog;
import android.content.*;
import android.content.pm.PackageManager;
import android.graphics.drawable.Drawable;
import android.text.InputFilter;
import android.view.View;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.view.InputDevice;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.util.List;
import rikka.shizuku.Shizuku;

public class MainActivity extends Activity {
    private static final String SHIZUKU = "moe.shizuku.privileged.api";
    private static final String GUIDE =
            "ОДИН РАЗ\n"
            + "1. Установите Shizuku.\n"
            + "2. Разрешите TypeGod показ поверх окон и уведомления. Если переключатель серый: "
            + "Настройки > Приложения > TypeGod > меню ⋮ > «Разрешить ограниченные настройки».\n\n"
            + "SHIZUKU (Android 15, без компьютера)\n"
            + "1. Включите режим разработчика: 7 раз нажмите «Номер сборки».\n"
            + "2. Подключитесь к Wi-Fi, включите «Беспроводную отладку».\n"
            + "3. В Shizuku выберите сопряжение, введите код и нажмите «Запустить».\n"
            + "4. После перезагрузки телефона Shizuku нужно запустить снова.\n\n"
            + "КАЖДЫЙ ЗАПУСК\n"
            + "1. Подключите клавиатуру и мышь через OTG (для двух устройств нужен хаб).\n"
            + "2. Нажмите «Включить панель». Shizuku спросит разрешение, выберите «Разрешать всегда».\n"
            + "3. Откройте игру и нажмите «▶ Старт» в плавающем меню (или клавишу L).\n\n"
            + "ПЛАВАЮЩЕЕ МЕНЮ\n"
            + "▶ Старт / ■ Стоп включают и выключают маппер. ✎ редактор раскладки, ⓘ журнал, "
            + "— в полоску. Ставьте меню подальше от кнопок игры: оно само принимает касания.\n\n"
            + "НАСТРОЙКА В ИГРЕ (✎)\n"
            + "1. Нажмите +Кнопка, +Стик, +Ходьба, +Обзор или +Макрос.\n"
            + "2. Коснитесь экрана в нужном месте.\n"
            + "3. Выберите клавишу. Кружки и панель можно перетаскивать.\n"
            + "Ходьба: пока клавиши зажаты, палец плавно ведёт в их сторону и держится там "
            + "(W+D: вверх-вправо). Ставится вместо стика.\n"
            + "Тихий шаг: пока зажат Shift, палец тянет короче; клавиша и длина настраиваются.\n"
            + "Кнопка: режим задаёт, держать палец, тапнуть или тянуть его мышью.\n"
            + "Макрос: несколько шагов. В каждом выберите нажатие, зажатие или свайп из А в Б и время.\n\n"
            + "МЕНЮ\n"
            + "Кнопка «—» убирает меню в полоску у края. Потяните её внутрь экрана (или коснитесь), "
            + "чтобы открыть; ведите вверх-вниз, чтобы переставить. В редакторе «—» так же убирает "
            + "панель, чтобы не мешала.\n\n"
            + "ПОЛИГОН\n"
            + "Кнопка «Тестовый полигон»: проверка раскладки и сохранённых пресетов вертикально и "
            + "горизонтально. Включите панель, нажмите ▶ Старт и пройдите пункты списка.\n\n"
            + "КОНФИГИ\n"
            + "Вкладка «Конфиги»: сохранить раскладку под именем, применить, перезаписать, "
            + "переименовать, удалить.\n\n"
            + "КУРСОР\n"
            + "Старт или L захватывают мышь и клавиатуру (мелькнёт зелёная точка), "
            + "Стоп или L отпускают. Пока маппер остановлен, мышь двигает свой курсор: "
            + "левая кнопка касается экрана, правая «назад» (выключается в меню под ⓘ).\n\n"
            + "Внимание: правила игры запрещают сторонний софт, дающий преимущество. "
            + "Аккаунт могут забанить.";

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView status, headline;
    private ScrollView scroll;
    private View backdrop;              // фон, который преломляют стеклянные элементы
    private LinearLayout home, configs;
    private Button homeTab, configsTab;
    private LinearLayout settings;
    private View settingsTab;
    private int tab;
    private Dialog dialog;
    private FrameLayout root;
    private View note;                  // всплывающее сообщение
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            int missing = report(false).split("\n", -1).length - 1;
            headline.setText(missing == 0 ? "Всё готово" : "Осталось пунктов: " + missing);
            headline.setTextColor(missing == 0 ? 0xFF6EF3A5 : 0xFFFFD23F);
            status.setText(report(true));
            handler.postDelayed(this, 1500);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        CrashLog.install(this);
        Shizuku.addRequestPermissionResultListener(granted);
        getExternalFilesDir(null);          // папка нужна серверу
        backdrop = new View(this);
        backdrop.setBackground(new Glass.Wallpaper());
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        FrameLayout pages = new FrameLayout(this);
        home = page();
        configs = page();
        pages.addView(home);
        pages.addView(configs);
        settings = page();
        pages.addView(settings);
        scroll.addView(pages);
        buildHome();

        LinearLayout tabs = new LinearLayout(this);
        int gap = Glass.dp(this, 8);
        tabs.setPadding(gap, gap, gap, gap);
        homeTab = button(tabs, "Главная", "ic_home", () -> openTab(0));
        configsTab = button(tabs, "Конфиги", "ic_folder", () -> openTab(1));
        settingsTab = button(tabs, "Настройки", "ic_edit", () -> openTab(2));

        LinearLayout screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setFitsSystemWindows(true);
        screen.addView(tabs);
        screen.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        root = new FrameLayout(this);
        root.addView(backdrop);
        root.addView(screen);
        setContentView(root);
        openTab(state != null ? state.getInt("tab") : 0);
        Updater.progress = this::installing;

        // при каждом запуске: если чего-то не хватает, показываем что именно и всю инструкцию
        String missing = report(false);
        if (state == null && "com.km.mapper.IMPORT".equals(getIntent().getAction())) receive(getIntent());
        else if (!missing.isEmpty()) show("Не всё готово", missing + "\n" + GUIDE);
    }

    /** Ответ на окно разрешения Shizuku. */
    private final Shizuku.OnRequestPermissionResultListener granted = (request, result) -> {
        if (result == PackageManager.PERMISSION_GRANTED) startPanel();
    };

    private void startPanel() {
        startForegroundService(new Intent(this, OverlayService.class));
        ServerRunner.start(getApplicationContext());    // если панель уже была включена
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("tab", tab);
    }

    private LinearLayout page() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Glass.dp(this, 16);
        box.setPadding(pad, pad, pad, pad);
        return box;
    }

    private void openTab(int which) {
        tab = which;
        if (which == 1) buildConfigs();
        if (which == 2) buildSettings();
        View[] all = {home, configs, settings};
        View[] buttons = {homeTab, configsTab, settingsTab};
        for (int i = 0; i < 3; i++) {
            all[i].setVisibility(i == which ? View.VISIBLE : View.GONE);
            buttons[i].setAlpha(i == which ? 1 : 0.5f);
        }
        scroll.scrollTo(0, 0);
        all[which].setAlpha(0);
        all[which].animate().alpha(1).setDuration(180);
    }

    private void buildHome() {
        // шапка: значок и имя; в One UI она высокая, чтобы кнопки были ближе к пальцу
        LinearLayout header = new LinearLayout(this);
        header.setGravity(android.view.Gravity.CENTER_VERTICAL);
        header.setPadding(Glass.dp(this, 4), Glass.dp(this, Glass.theme == Glass.ONEUI ? 56 : 4),
                0, Glass.dp(this, 2));
        ImageView icon = new ImageView(this);
        icon.setImageResource(getResources().getIdentifier("ic_launcher", "mipmap", getPackageName()));
        header.addView(icon, new LinearLayout.LayoutParams(Glass.dp(this, 56), Glass.dp(this, 56)));
        LinearLayout names = new LinearLayout(this);
        names.setOrientation(LinearLayout.VERTICAL);
        names.setPadding(Glass.dp(this, 14), 0, 0, 0);
        TextView title = text("TypeGod", Glass.flat() ? 36 : 32);
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        if (Glass.theme == Glass.MATERIAL) title.setTextColor(Glass.accent());
        names.addView(title);
        TextView sub = text("Клавиатура и мышь в играх", 13);
        sub.setAlpha(0.7f);
        names.addView(sub);
        header.addView(names);
        home.addView(header);

        LinearLayout card = card(home);
        headline = text("", 20);
        headline.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        card.addView(headline);
        status = text("", 14);
        status.setLineSpacing(0, 1.25f);
        status.setPadding(0, Glass.dp(this, 6), 0, 0);
        card.addView(status);

        card = card(home);
        Glass.primary(button(card, "Включить панель", "ic_play", () -> {
            if (!Settings.canDrawOverlays(this)) askOverlay();
            else if (!ServerRunner.shizukuRunning())
                toast("Сначала запустите Shizuku");
            else if (!ServerRunner.permitted()) Shizuku.requestPermission(1);
            else startPanel();
        }));
        button(card, "Выбрать конфиг", "ic_folder", this::pickConfig);
        button(card, "Тестовый полигон", "ic_target",
                () -> startActivity(new Intent(this, RangeActivity.class)));
        button(card, "Выключить панель", "ic_stop",
                () -> stopService(new Intent(this, OverlayService.class)));
    }

    // ---------- вкладка настроек ----------

    private void buildSettings() {
        settings.removeAllViews();
        LinearLayout card = card(settings);
        card.addView(text("Версия", 20));
        card.addView(text(Updater.describe(this) + "\nЧто нового: " + Updater.notes(this), 15));
        TextView result = text(Updater.status, 15);
        card.addView(result);
        button(card, "Проверить обновления", "ic_check", () -> {
            result.setText("Проверяю…");
            Updater.check(this, value -> { refresh(); gate(); });
        });
        if (Updater.apkOffer != null) button(card, "Обновить приложение", "ic_save", this::update);
        if (Updater.patchOffer != null) button(card, "Скачать патч", "ic_save",
                () -> Updater.downloadPatch(this, value -> refresh()));
        boolean auto = getSharedPreferences("upd", 0).getBoolean("auto", true);
        button(card, "Окно об обновлении: " + (auto ? "вкл" : "выкл"), "ic_check", () -> {
            getSharedPreferences("upd", 0).edit().putBoolean("auto", !auto).apply();
            buildSettings();
        });
        card = card(settings);
        card.addView(text("Настройка", 20));
        button(card, "Разрешить поверх окон", "ic_layers", this::askOverlay);
        button(card, "Разрешить уведомления", "ic_bell", () ->
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1));
        button(card, "Открыть Shizuku", "ic_open", () -> open(SHIZUKU));
        button(card, "Полная инструкция", "ic_help", () -> show("Инструкция", GUIDE));
        button(card, "Скопировать лог краша", "ic_log", () -> {
            String log = CrashLog.report(this);
            if (log.isEmpty()) toast("Крашей не записано");
            else copy(log);
        });
        button(card, "Скопировать диагностику", "ic_save", () -> copy(report(true)));
        card = card(settings);
        card.addView(text("Связь", 20));
        button(card, "Репозиторий на GitHub", "ic_open", () -> browse(Updater.REPO));
        button(card, "Поддержка", "ic_open", () -> browse("https://t.me/blizov"));
        button(card, "Канал TypeGod", "ic_open", () -> browse("https://t.me/typegod_app"));
    }

    private void refresh() {
        if (!isDestroyed() && tab == 2) buildSettings();
    }

    private boolean waitingPermission;

    private void offer() {
        if (isFinishing() || isDestroyed()) return;
        boolean apk = Updater.apkOffer != null;
        if (!apk && Updater.patchOffer == null) return;
        String suffix = getPackageName().endsWith(".beta") ? "-Beta" : "";
        String old = Updater.version(this) + suffix;
        String next = apk ? Updater.apkOffer + suffix
                : old + " патч " + Updater.patchOffer.optInt("number");
        android.text.SpannableString head = new android.text.SpannableString("Версия " + old
                + " → " + next + "\nВес: " + Updater.size + "\n\nЧто нового:");
        int at = head.toString().indexOf("→ ") + 2;
        head.setSpan(new android.text.style.ForegroundColorSpan(0xFF6DD58C), at, at + next.length(), 0);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView top = text("", 16);
        top.setText(head);
        box.addView(top);
        TextView notes = text(Updater.news, 15);
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.addView(notes);
        scroller.setVerticalFadingEdgeEnabled(true);
        scroller.setFadingEdgeLength(Glass.dp(this, 48));
        // затемнение только пока не начали листать
        scroller.setOnScrollChangeListener((v, x, y, ox, oy) -> v.setVerticalFadingEdgeEnabled(y == 0));
        box.addView(scroller);
        notes.post(() -> {
            if (notes.getLineCount() > 8) {
                scroller.getLayoutParams().height = notes.getLineHeight() * 8;
                scroller.requestLayout();
            }
        });
        present(apk ? "Вышло обновление!" : "Вышел патч!", box, "Установить", () -> {
            if (apk) update();
            else Updater.downloadPatch(this, value -> { toast(value); refresh(); });
        }, "Позже");
    }

    @Override protected void onStart() {
        super.onStart();
        if (waitingPermission && getPackageManager().canRequestPackageInstalls()) {
            waitingPermission = false;
            update();
            return;
        }
        Updater.check(this, result -> {
            if (getSharedPreferences("upd", 0).getBoolean("auto", true)
                    && !"com.km.mapper.IMPORT".equals(getIntent().getAction())) offer();
            refresh();
            gate();
        });
    }

    private void update() {
        if (!getPackageManager().canRequestPackageInstalls()) {
            waitingPermission = true;
            toast("Разрешите установку, дальше всё пойдёт само");
            startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    android.net.Uri.parse("package:" + getPackageName())));
            return;
        }
        Updater.installApk(this, value -> { toast(value); refresh(); });
    }

    /** Критическое обновление: окно нельзя закрыть, сервер не запускается. */
    private void gate() {
        if (isFinishing() || isDestroyed() || !Updater.blocked(this)) return;
        ServerRunner.stop();
        present("Критическое обновление", body("Эта версия больше не работает. Обновите приложение."),
                "Обновить", () -> {
                    if (Updater.apkOffer != null) update();
                    else Updater.check(this, value -> update());
                    new android.os.Handler(getMainLooper()).post(this::gate);
                }, null);
        dialog.setCancelable(false);
    }

    private android.app.Dialog installDialog;
    private android.widget.ProgressBar installBar;
    private TextView installCount;

    private void installing(int percent, int files) {
        if (isFinishing() || isDestroyed()) return;
        if (installDialog == null || !installDialog.isShowing()) {
            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            installCount = text("", 16);
            installBar = new android.widget.ProgressBar(this, null,
                    android.R.attr.progressBarStyleHorizontal);
            installBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Glass.accent()));
            installBar.setScaleY(2.5f);
            box.addView(installCount);
            box.addView(installBar, new LinearLayout.LayoutParams(-1, Glass.dp(this, 24)));
            installDialog = Glass.dialog(this, "Установка", box, "Скрыть", () -> { }, null);
            installDialog.show();
        }
        // файлы лежат в одном пакете и устанавливаются разом
        installCount.setText(files == 0 ? "Загрузка " + percent + "%"
                : (percent == 100 ? files : 0) + "/" + files + " файлов");
        installBar.setProgress(percent);
    }

    private String other() {
        return getPackageName().endsWith(".beta") ? "com.km.mapper" : "com.km.mapper.beta";
    }

    private void send(Profiles.Profile p) {
        try {
            startActivity(new Intent("com.km.mapper.IMPORT")
                    .setClassName(other(), "com.km.mapper.MainActivity")
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TASK)
                    .putExtra("name", p.name)
                    .putExtra("text", java.nio.file.Files.readAllBytes(p.file.toPath())));
        } catch (Exception e) {
            toast("Не получилось перенести: вторая версия не установлена?");
        }
    }

    private void receive(Intent intent) {
        if (!"com.km.mapper.IMPORT".equals(intent.getAction())) return;
        String name = intent.getStringExtra("name");
        byte[] data = intent.getByteArrayExtra("text");
        if (name == null || data == null || data.length > 500_000) return;
        confirm("Импортировать конфиг «" + name + "»?", "Импортировать", () -> {
            try {
                profiles().add(name, data);
                openTab(1);
            } catch (java.io.IOException e) {
                toast("Не удалось сохранить конфиг");
            }
        });
    }

    private void browse(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)));
        } catch (android.content.ActivityNotFoundException e) {
            toast("Нет браузера");
        }
    }

    // ---------- вкладка конфигов ----------

    private File layoutFile() {
        return new File(getExternalFilesDir(null), "config.txt");
    }

    private Profiles profiles() {
        return new Profiles(new File(getExternalFilesDir(null), "profiles"));
    }

    private void buildConfigs() {
        configs.removeAllViews();
        Profiles store = profiles();
        List<Profiles.Profile> saved = store.list();

        LinearLayout card = card(configs);
        card.addView(text("Сохранено: " + saved.size(), 20));
        card.addView(text("Раскладка настраивается в игре через кружок ⌨, а здесь "
                + "сохраняется под своим именем.", 14));
        button(card, "Сохранить текущую раскладку", "ic_save", () -> {
            Config now = currentLayout();
            if (now != null) askName("Новый конфиг", "", name -> {
                store.create(name, now);
                toast("Сохранено");
            });
        });

        button(card, "Новый пустой конфиг", "ic_folder", () -> askName("Новый конфиг", "",
                name -> store.create(name, new Config())));

        for (Profiles.Profile p : saved) {
            Config c = Config.load(p.file);
            card = card(configs);
            card.addView(text(p.name, 20));
            card.addView(text(c == null ? "Файл повреждён"
                    : "Элементов: " + c.items.size() + ", макросов: " + c.macros(), 14));
            draggable(card, p);
            LinearLayout row = new LinearLayout(this);
            card.addView(row);
            button(row, "Применить", "ic_check", () -> apply(p));
            button(row, "Настроить", "ic_edit", () -> tune(p));
        }
    }

    /** Всё редкое и личные настройки конфига — в отдельном окне. */
    private void pickConfig() {
        java.util.List<Profiles.Profile> all = profiles().list();
        if (all.isEmpty()) { openTab(1); return; }
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        for (Profiles.Profile p : all) button(box, p.name, "ic_check", () -> apply(p));
        android.widget.ScrollView list = new android.widget.ScrollView(this);
        list.addView(box);
        present("Выбор конфига", list, "Закрыть", null, null);
    }

    /** Долгое нажатие на название поднимает карточку, отпускание ставит на место. */
    private void draggable(LinearLayout card, Profiles.Profile p) {
        TextView name = (TextView) card.getChildAt(0);
        name.setText("☰  " + p.name);
        name.setOnLongClickListener(v -> card.startDragAndDrop(null,
                new View.DragShadowBuilder(card), p.file.getName(), 0));
        card.setOnDragListener((v, e) -> {
            if (e.getAction() == android.view.DragEvent.ACTION_DRAG_LOCATION) {
                int[] at = new int[2];
                v.getLocationOnScreen(at);
                float y = at[1] + e.getY();
                if (y < Glass.dp(this, 180)) scroll.scrollBy(0, -Glass.dp(this, 12));
                if (y > root.getHeight() - Glass.dp(this, 100)) scroll.scrollBy(0, Glass.dp(this, 12));
            }
            if (e.getAction() == android.view.DragEvent.ACTION_DROP) {
                profiles().move((String) e.getLocalState(), p.file.getName());
                v.post(this::buildConfigs);
            }
            return true;
        });
    }

    private void tune(Profiles.Profile p) {
        Profiles store = profiles();
        Config c = Config.load(p.file);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        if (c != null) {
            button(box, "Курсор на паузе: " + (c.pointer ? "вкл" : "выкл"), "ic_check",
                    () -> { c.pointer = !c.pointer; store(p, c); });
            button(box, "Отдельный палец обзора: " + (c.fixedLook ? "вкл" : "выкл"), "ic_check",
                    () -> { c.fixedLook = !c.fixedLook; store(p, c); });
        }
        button(box, "Перезаписать текущей раскладкой", "ic_overwrite", () -> {
            Config now = currentLayout();
            if (now != null) confirm("Перезаписать «" + p.name + "»?", "Перезаписать",
                    () -> now.save(p.file));
        });
        button(box, "Переименовать", "ic_edit",
                () -> askName("Переименовать", p.name, name -> store.rename(p.file, name)));
        button(box, other().endsWith(".beta") ? "Перенести в Beta" : "Перенести в Stable",
                "ic_open", () -> send(p));
        button(box, "Удалить", "ic_delete", () -> confirm("Удалить «" + p.name + "»?",
                "Удалить", () -> store.delete(p.file)));
        android.widget.ScrollView scroller = new android.widget.ScrollView(this);
        scroller.addView(box);
        present(p.name, scroller, "Закрыть", null, null);
    }

    private void store(Profiles.Profile p, Config c) {
        attempt(() -> c.save(p.file));
        tune(p);
    }

    private Config currentLayout() {
        Config c = Config.load(layoutFile());
        if (c == null || c.items.isEmpty()) {
            toast("Раскладка пустая: сначала настройте её в игре");
            return null;
        }
        return c;
    }

    private void apply(Profiles.Profile p) {
        Config next = Config.load(p.file);
        if (next == null) {
            toast("Файл конфига повреждён");
            return;
        }
        Config now = Config.load(layoutFile());
        next.paused = now != null && now.paused;    // состояние панели не меняется
        try {
            next.save(layoutFile());
            OverlayService.reload();
            toast("Применён «" + p.name + "»");
        } catch (IOException e) {
            toast("Не получилось: " + e);
        }
    }

    // ---------- окна ----------

    private interface FileAction { void run() throws IOException; }
    private interface NameAction { void run(String name) throws IOException; }

    private void attempt(FileAction action) {
        try {
            action.run();
        } catch (IOException e) {
            toast("Не получилось: " + e);
        }
        buildConfigs();
    }

    private void confirm(String question, String yes, FileAction action) {
        present(null, body(question), yes, () -> attempt(action), "Отмена");
    }

    private void askName(String title, String old, NameAction action) {
        EditText field = field("Название конфига", old, 30);
        present(title, field, "Сохранить", () -> {
            String name = field.getText().toString().trim();
            if (name.isEmpty()) toast("Введите название");
            else attempt(() -> action.run(name));
        }, "Отмена");
    }

    private EditText field(String hint, String value, int max) {
        EditText f = new EditText(this);
        f.setHint(hint);
        f.setText(value);
        f.setSingleLine(true);
        f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(max)});
        f.setSelectAllOnFocus(true);
        f.setTextColor(android.graphics.Color.WHITE);
        f.setHintTextColor(0x99FFFFFF);
        f.setBackground(Glass.drawable(this, 14, 0x55000000));
        int pad = Glass.dp(this, 12);
        f.setPadding(pad, pad, pad, pad);
        return f;
    }

    private TextView body(String value) {
        TextView t = text(value, 15);
        t.setLineSpacing(0, 1.2f);
        return t;
    }

    private void present(String title, View body, String yes, Runnable onYes, String no) {
        if (dialog != null) dialog.dismiss();
        dialog = Glass.dialog(this, title, body, yes, onYes, no);
        dialog.show();
    }

    private void toast(String message) {
        if (note != null) root.removeView(note);
        TextView t = Glass.message(this, message);
        Glass.lens(t, backdrop, 24, 3, 0x88101430, 12, 24);
        FrameLayout.LayoutParams p = new FrameLayout.LayoutParams(-2, -2,
                android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        p.bottomMargin = Glass.dp(this, 90);
        root.addView(t, p);
        note = t;
        t.setAlpha(0);
        t.animate().alpha(1).setDuration(160);
        handler.postDelayed(() -> {
            if (note == t) {
                root.removeView(t);
                note = null;
            }
        }, 2500);
    }

    @Override protected void onResume() {
        super.onResume();
        gate();
        RangeActivity.restore(this);        // пробный пресет полигона не должен остаться
        handler.post(tick);
    }

    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }

    @Override
    protected void onDestroy() {
        Shizuku.removeRequestPermissionResultListener(granted);
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    /** all=true — все пункты со значками, иначе только то, чего не хватает. */
    private String report(boolean all) {
        StringBuilder s = new StringBuilder();
        line(s, all, Settings.canDrawOverlays(this), "Показ поверх окон");
        line(s, all, checkSelfPermission("android.permission.POST_NOTIFICATIONS")
                == PackageManager.PERMISSION_GRANTED, "Уведомления");
        line(s, all, installed(SHIZUKU), "Shizuku установлен");
        line(s, all, ServerRunner.shizukuRunning(), "Shizuku запущен");
        line(s, all, ServerRunner.permitted(), "Разрешение Shizuku");
        boolean keyboard = false, mouse = false;
        java.util.Set<String> mice = new java.util.HashSet<>();
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual() && d.supportsSource(InputDevice.SOURCE_MOUSE)) {
                mouse = true;
                mice.add(d.getVendorId() + ":" + d.getProductId());
            }
        }
        for (int id : InputDevice.getDeviceIds()) {
            InputDevice d = InputDevice.getDevice(id);
            if (d != null && !d.isVirtual()
                    && d.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC) keyboard = true;
        }
        line(s, all, keyboard, "Клавиатура подключена");
        line(s, all, mouse, "Мышь подключена");
        line(s, all, ServerRunner.state() != null, "Сервер запущен");
        if (all && !ServerRunner.log().isEmpty())
            s.append("\n").append(ServerRunner.log()).append('\n');
        return s.toString();
    }

    private void line(StringBuilder s, boolean all, boolean ok, String name) {
        if (all || !ok) s.append(ok ? "✅ " : "❌ ").append(name).append('\n');
    }

    private boolean installed(String pkg) {
        return getPackageManager().getLaunchIntentForPackage(pkg) != null;
    }

    private void open(String pkg) {
        Intent i = getPackageManager().getLaunchIntentForPackage(pkg);
        if (i != null) startActivity(i);
        else toast("Не установлено");
    }

    private void askOverlay() {
        startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:" + getPackageName())));
    }

    private void copy(String text) {
        getSystemService(ClipboardManager.class)
                .setPrimaryClip(ClipData.newPlainText("km", text));
        toast("Скопировано");
    }

    private void show(String title, String text) {
        present(title, body(text), "Понятно", null, null);
    }

    private TextView text(String value, int size) {
        TextView t = new TextView(this);
        t.setText(value);
        t.setTextSize(size);
        t.setTextColor(android.graphics.Color.WHITE);
        return t;
    }

    private LinearLayout card(LinearLayout box) {
        Glass.Card c = new Glass.Card(this, backdrop);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = Glass.dp(this, 14);
        box.addView(c, p);
        return c;
    }

    /** Кнопка со значком; в горизонтальном ряду кнопки делят ширину поровну. */
    private Button button(LinearLayout box, String text, String icon, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        Glass.style(b, 0x22FFFFFF);
        Glass.lens(b, backdrop, 24, 0, 0x14FFFFFF, 12, 24);
        Drawable image = getDrawable(getResources().getIdentifier(icon, "drawable", getPackageName()));
        int size = Glass.dp(this, 20);
        image.setBounds(0, 0, size, size);
        b.setOnClickListener(v -> action.run());
        boolean row = box.getOrientation() == LinearLayout.HORIZONTAL;
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                row ? 0 : -1, Glass.dp(this, row ? 64 : 56), row ? 1 : 0);
        b.setAllCaps(false);
        b.setTextSize(row ? 13 : 16);
        b.setMaxLines(row ? 1 : 2);
        b.setGravity(row ? android.view.Gravity.CENTER : android.view.Gravity.CENTER_VERTICAL);
        b.setPadding(Glass.dp(this, row ? 4 : 24), Glass.dp(this, 6), Glass.dp(this, row ? 4 : 24), Glass.dp(this, 6));
        b.setCompoundDrawablesRelative(row ? null : image, row ? image : null, null, null);
        b.setCompoundDrawablePadding(Glass.dp(this, row ? 2 : 16));
        p.topMargin = Glass.dp(this, 8);
        if (row) p.setMargins(Glass.dp(this, 3), p.topMargin, Glass.dp(this, 3), 0);
        box.addView(b, p);
        return b;
    }
}
