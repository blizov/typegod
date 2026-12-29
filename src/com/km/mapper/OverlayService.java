package com.km.mapper;

import android.app.*;
import android.graphics.Path;
import android.graphics.Paint;
import android.graphics.Canvas;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.Editable;
import android.text.InputFilter;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.*;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.*;
import java.io.*;
import java.util.*;
import java.util.function.BiConsumer;
import java.util.function.IntConsumer;
import rikka.shizuku.Shizuku;

/** Плавающая кнопка, редактор раскладки и метка захвата курсора. */
public class OverlayService extends Service {
    private static OverlayService current;
    private WindowManager wm;
    private File file;
    private Config cfg;
    private FrameLayout menu;              // меню со «Старт/Стоп» или полоска у края
    private WindowManager.LayoutParams menuParams;
    private Slide.Line line;
    private Slide.Reveal shell;
    private LinearLayout bar;
    private boolean menuOpen = true, menuRight;
    private int menuY = -1;
    private Boolean startShown;
    private Button startButton, diagButton, pointerButton, lookButton;
    private View pointer;                   // свой курсор, пока маппер остановлен
    private WindowManager.LayoutParams pointerParams;
    private View note;                      // всплывающее сообщение
    private View menuBackdrop;
    private TextView statusLine, logView;
    private boolean serverUp;
    private long diagUntil;                // идёт проверка устройств
    private String diagNote = "";
    private int keyboards, mice, grabFailed, lastKey;
    private View dot;
    private Editor editor;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean locked;
    private float panelX = -1, panelY = -1;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override
    public void onCreate() {
        super.onCreate();
        current = this;
        CrashLog.install(this);
        Glass.load(this);
        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel("km", "TypeGod",
                NotificationManager.IMPORTANCE_LOW));
        notification();
        wm = getSystemService(WindowManager.class);
        file = new File(getExternalFilesDir(null), "config.txt");
        cfg = Config.load(file);
        if (cfg == null) cfg = new Config();
        cfg.paused = false;
        save();
        showMenu();
        showPointer();
        showDot();
        handler.post(poll);
        // сервер стартует вместе с панелью, как только Shizuku отдаст соединение
        Shizuku.addBinderReceivedListenerSticky(starter);
    }

    private int id(String name, String type) {
        return getResources().getIdentifier(name, type, getPackageName());
    }

    /** Уведомление в цветах выбранного дизайна. */
    private void notification() {
        RemoteViews view = new RemoteViews(getPackageName(), id("notification", "layout"));
        view.setInt(id("root", "id"), "setBackgroundResource",
                id(new String[]{"bg_glass", "bg_m3", "bg_oneui"}[Glass.theme], "drawable"));
        startForeground(1, new Notification.Builder(this, "km")
                .setSmallIcon(id("ic_typegod", "drawable"))
                .setStyle(new Notification.DecoratedCustomViewStyle())
                .setCustomContentView(view)
                .setContentTitle("TypeGod работает").build());
    }

    /** В приложении выбрали другой дизайн: окна собираются заново. */
    static void restyle() {
        OverlayService s = current;
        if (s == null || s.editor != null) return;
        s.removeNote();
        s.wm.removeView(s.menu);
        s.wm.removeView(s.pointer);
        s.wm.removeView(s.dot);
        s.showMenu();
        s.showPointer();
        s.showDot();
        if (s.locked) s.applyLock();
        s.notification();
    }

    @Override
    public void onDestroy() {
        current = null;
        handler.removeCallbacksAndMessages(null);
        removeNote();
        ServerRunner.cursor = null;
        if (pointer != null) wm.removeView(pointer);
        Shizuku.removeBinderReceivedListener(starter);
        ServerRunner.stop();
        if (editor != null) {
            editor.closing = true;
            editor.animate().cancel();
            wm.removeView(editor);
            editor = null;
        }
        if (menu != null) wm.removeView(menu);
        if (trash != null) wm.removeView(trash);
        if (dot != null) wm.removeView(dot);
        cfg.paused = true;      // сервер отпустит клавиатуру и мышь
        save();
        super.onDestroy();
    }

    private final Shizuku.OnBinderReceivedListener starter = () -> ServerRunner.start(this);

    /** Главное меню подменило config.txt: забыть старую раскладку, иначе она его перезапишет. */
    static void reload() {
        if (current == null) return;
        Config fresh = Config.load(current.file);
        if (fresh != null) current.cfg = fresh;
    }

    /** Состояние сервера приходит через его вывод, меню его показывает. */
    private final Runnable poll = new Runnable() {
        @Override public void run() {
            String line = ServerRunner.state();
            String[] state = line == null ? new String[0] : line.split(" ");
            serverUp = state.length == 5;
            boolean now = serverUp && state[0].equals("1");
            if (serverUp) {
                keyboards = Integer.parseInt(state[1]);
                mice = Integer.parseInt(state[2]);
                grabFailed = Integer.parseInt(state[3]);
                lastKey = Integer.parseInt(state[4]);
            }
            if (now != locked) {
                locked = now;
                applyLock();
            }
            updateMenu();
            handler.postDelayed(this, 150);
        }
    };

    /** Кнопка и строка состояния: по ним видно, на каком шаге всё встало. */
    private void updateMenu() {
        setText(startButton, locked ? "■ Стоп" : "▶ Старт");
        if (startShown == null || startShown != locked) {
            startShown = locked;
            if (Glass.flat()) Glass.paint(startButton, locked ? 0xFFB3261E : Glass.accent(),
                    locked ? Color.WHITE : Glass.onAccent());
        }
        line.color(locked ? 0xFF33FFB0 : Glass.accent());      // зелёная: маппер работает
        String text;
        if (!ServerRunner.running()) text = "Сервер не запущен";
        else if (!serverUp) text = "Сервер запускается… Если долго, нажмите ⓘ";
        else if (keyboards == 0 && mice == 0) text = "Не вижу клавиатуру и мышь";
        else if (grabFailed > 0) text = "Android не дал захватить ввод, нажмите ⓘ";
        else {
            text = (locked ? "Работает" : "Остановлен")
                    + " · клав. " + (keyboards > 0 ? "✓" : "✗")
                    + " · мышь " + (mice > 0 ? "✓" : "✗");
            if (lastKey > 0) text += "\nПоследняя клавиша: " + keyName(lastKey);
            else if (locked) text += "\nНажмите клавишу, она должна появиться тут";
            if (cfg.items.isEmpty()) text += "\nРаскладка пустая: нажмите ✎";
            else if (mice > 0 && !has("look")) text += "\nНет «Обзора»: мышь не крутит камеру";
        }
        if (diagUntil > 0) {
            long left = Math.max(0, (diagUntil - System.currentTimeMillis()) / 1000);
            text = "ПРОВЕРКА, осталось " + left + " с:\nнажимайте W A S D и пробел, подвигайте мышь";
        } else text += diagNote;
        setText(statusLine, text);
        setText(pointerButton, "🖱 Курсор на паузе: " + (cfg.pointer ? "вкл" : "выкл"));
        setText(lookButton, "🎯 Отдельный палец обзора: " + (cfg.fixedLook ? "вкл" : "выкл"));
        if (logView.getVisibility() == View.VISIBLE) {
            String log = ServerRunner.log();
            // новые строки сверху: иначе они не помещаются в окошко
            List<String> newest = Arrays.asList(log.split("\n"));
            Collections.reverse(newest);
            setText(logView, log.isEmpty() ? "Журнал пуст"
                    : "Коснитесь, чтобы скопировать. Новое сверху:\n" + String.join("\n", newest));
        }
    }

    private void diagnose() {
        if (diagUntil > 0) return;
        if (!ServerRunner.permitted()) { toast("Нужны запущенный Shizuku и разрешение"); return; }
        ServerRunner.send("free");          // захваченные устройства проверять нельзя
        diagUntil = System.currentTimeMillis() + 16000;
        diagNote = "";
        ServerRunner.diagnose(this, code -> handler.post(() -> {
            ServerRunner.send("off");
            diagUntil = 0;
            diagNote = code == 0 ? "\nОтчёт: Download/TypeGod-diag.txt" : "\nОтчёт не записан, код " + code;
        }));
    }

    private boolean has(String type) {
        for (Config.Item i : cfg.items) if (i.type.equals(type)) return true;
        return false;
    }

    /** Без этой проверки окно перерисовывалось бы 6 раз в секунду впустую. */
    private static void setText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void startOrStop() {
        if (diagUntil > 0) {
            toast("Дождитесь конца проверки");
        } else if (locked) {
            ServerRunner.send("off");
        } else if (!ServerRunner.shizukuRunning()) {
            toast("Сначала запустите Shizuku");
        } else if (!ServerRunner.permitted()) {
            toast("Нет разрешения Shizuku: откройте TypeGod и нажмите «Включить панель»");
        } else {
            ServerRunner.start(this);
            ServerRunner.send("on");
        }
    }

    private void toast(String text) {
        removeNote();
        Glass.Panel panel = new Glass.Panel(this, Glass.message(this, text), 24);
        WindowManager.LayoutParams p = params(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(40);
        p.alpha = 0.8f;         // плотнее Android не пропустит касания сквозь окно
        wm.addView(panel, p);
        note = panel;
        handler.postDelayed(hideNote, 3000);
    }

    private final Runnable hideNote = this::removeNote;

    private void removeNote() {
        handler.removeCallbacks(hideNote);
        if (note != null) wm.removeView(note);
        note = null;
    }

    /** В игре не держим лишних окон поверх неё: каждое добавляет работу при выводе кадра. */
    private void applyLock() {
        handler.removeCallbacks(hideDot);
        dot.animate().cancel();
        if (locked) {
            dot.setVisibility(View.VISIBLE);
            dot.setAlpha(1);
            dot.setScaleX(3);
            dot.setScaleY(3);
            dot.animate().scaleX(1).scaleY(1).setDuration(250);
            handler.postDelayed(hideDot, 1200);
        } else {
            dot.setVisibility(View.GONE);
        }
    }

    private final Runnable hideDot = () -> dot.setVisibility(View.GONE);

    private void save() {
        try { cfg.save(file); }
        catch (IOException e) { toast("Не сохранилось: " + e); }
    }

    private int dp(float v) { return Glass.dp(this, v); }

    private WindowManager.LayoutParams params(int w, int h, int flags) {
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                flags | WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,   // нужно линзам
                PixelFormat.TRANSLUCENT);
        p.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        p.setFitInsetsTypes(0);
        p.gravity = Gravity.TOP | Gravity.LEFT;
        return p;
    }

    private void showPointer() {
        final Path arrow = new Path();
        float u = dp(1);
        arrow.moveTo(u, u);
        arrow.lineTo(u, 18 * u);
        arrow.lineTo(5 * u, 14 * u);
        arrow.lineTo(8 * u, 21 * u);
        arrow.lineTo(11 * u, 20 * u);
        arrow.lineTo(8 * u, 13 * u);
        arrow.lineTo(14 * u, 13 * u);
        arrow.close();
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        pointer = new View(this) {
            @Override protected void onDraw(Canvas c) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(Color.WHITE);
                c.drawPath(arrow, paint);
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(1.5f));
                paint.setColor(Color.BLACK);
                c.drawPath(arrow, paint);
            }
        };
        pointer.setVisibility(View.GONE);
        pointerParams = params(dp(16), dp(23), WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS);
        pointerParams.alpha = 0.8f;     // плотнее Android не пропустит касания сквозь окно
        wm.addView(pointer, pointerParams);
        ServerRunner.cursor = where -> handler.post(() -> movePointer(where));
    }

    private void movePointer(String where) {
        if (pointer == null || ServerRunner.cursor == null) return;
        int space = where.indexOf(' ');
        if (space < 0) {
            pointer.setVisibility(View.GONE);
            return;
        }
        pointerParams.x = Integer.parseInt(where.substring(0, space));
        pointerParams.y = Integer.parseInt(where.substring(space + 1));
        wm.updateViewLayout(pointer, pointerParams);
        pointer.setVisibility(View.VISIBLE);
    }

    private void showDot() {
        dot = new View(this);
        dot.setBackground(Glass.drawable(this, -1, 0xCC33FFB0));
        dot.setVisibility(View.GONE);
        WindowManager.LayoutParams p = params(dp(12), dp(12),
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        p.gravity = Gravity.CENTER;
        p.alpha = 0.7f;         // чтобы окно не блокировало касания под собой
        wm.addView(dot, p);
    }

    private void showMenu() {
        android.content.SharedPreferences ui = getSharedPreferences("ui", MODE_PRIVATE);
        menuEdge = ui.getInt("edge", ui.getBoolean("menuRight", false) ? 1 : 0);
        menuPos = ui.getInt("pos", ui.getInt("menuY", dp(40)));
        menuRight = menuEdge == 1;
        if (menuY < 0) menuY = ui.getInt("menuY", dp(40));
        startShown = null;
        menu = new FrameLayout(this);
        menuParams = params(WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE);  // клавиши идут в игру

        bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.VERTICAL);
        Glass.Panel barPanel = new Glass.Panel(this, bar, 26);
        menuBackdrop = barPanel.backdrop;
        bar.setPadding(dp(8), dp(4), dp(8), dp(10));

        // шапка: за неё панель таскают, справа сворачивание в полоску
        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = menuText(16);
        title.setText("⠿  TypeGod");
        title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER_VERTICAL);
        title.setPadding(dp(6), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0, dp(40), 1));
        menuButton(head, "⋯", 44, () -> {
            boolean show = logView.getVisibility() != View.VISIBLE;
            logView.setVisibility(show ? View.VISIBLE : View.GONE);
            diagButton.setVisibility(logView.getVisibility());
            pointerButton.setVisibility(logView.getVisibility());
            lookButton.setVisibility(logView.getVisibility());
            updateMenu();
        });
        menuButton(head, "—", 44, this::closeMenu);
        bar.addView(head, new LinearLayout.LayoutParams(dp(254), -2));

        LinearLayout startRow = new LinearLayout(this);
        startButton = menuButton(startRow, "▶ Старт", 250, this::startOrStop);
        startButton.setTextSize(16);
        ((LinearLayout.LayoutParams) startButton.getLayoutParams()).height = dp(48);
        bar.addView(startRow);

        LinearLayout tools = new LinearLayout(this);
        tools.setPadding(0, dp(6), 0, 0);
        menuButton(tools, "✎ Раскладка", 123, this::openEditor);
        LinearLayout configList = new LinearLayout(this);
        configList.setOrientation(LinearLayout.VERTICAL);
        menuButton(tools, "📁 Конфиг ▾", 123, () -> {
            boolean open = configList.getChildCount() == 0;
            configList.removeAllViews();
            if (!open) return;
            java.util.List<Profiles.Profile> all =
                    new Profiles(new java.io.File(getExternalFilesDir(null), "profiles")).list();
            if (all.isEmpty()) toast("Сохранённых конфигов нет");
            for (Profiles.Profile p : all) {
                LinearLayout r = new LinearLayout(this);
                r.setPadding(0, dp(4), 0, 0);
                menuButton(r, p.name, 250, () -> {
                    useConfig(p);
                    configList.removeAllViews();
                });
                configList.addView(r);
            }
        });
        bar.addView(tools);
        bar.addView(configList);

        statusLine = menuText(11);
        bar.addView(statusLine, new LinearLayout.LayoutParams(dp(254), -2));
        LinearLayout diagRow = new LinearLayout(this);
        diagButton = menuButton(diagRow, "🔍 Проверить клавиатуру (15 с)", 250, this::diagnose);
        diagButton.setVisibility(View.GONE);
        bar.addView(diagRow);
        LinearLayout pointerRow = new LinearLayout(this);
        pointerRow.setPadding(0, dp(4), 0, 0);
        pointerButton = menuButton(pointerRow, "", 250, () -> {
            cfg.pointer = !cfg.pointer;
            save();
            updateMenu();
        });
        pointerButton.setVisibility(View.GONE);
        bar.addView(pointerRow);
        LinearLayout lookRow = new LinearLayout(this);
        lookRow.setPadding(0, dp(4), 0, 0);
        lookButton = menuButton(lookRow, "", 250, () -> {
            cfg.fixedLook = !cfg.fixedLook;
            save();
            updateMenu();
        });
        lookButton.setVisibility(View.GONE);
        bar.addView(lookRow);
        logView = menuText(10);
        // на лежачем экране длинный журнал не помещается
        logView.setMaxLines(getResources().getDisplayMetrics().heightPixels < dp(500) ? 5 : 14);
        logView.setVisibility(View.GONE);
        logView.setOnClickListener(v -> {
            getSystemService(ClipboardManager.class)
                    .setPrimaryClip(ClipData.newPlainText("km", ServerRunner.log()));
            toast("Журнал скопирован");
        });
        bar.addView(logView, new LinearLayout.LayoutParams(dp(254), -2));

        shell = new Slide.Reveal(this);
        shell.addView(barPanel, new FrameLayout.LayoutParams(-2, -2));
        line = new Slide.Line(this);
        menu.addView(shell, new FrameLayout.LayoutParams(-2, -2));
        menu.addView(line, new FrameLayout.LayoutParams(dp(Slide.TOUCH_W), dp(Slide.TOUCH_H)));
        dragHandle();
        dragWindow(title);
        place(menuOpen);
        updateMenu();
        wm.addView(menu, menuParams);
    }

    private int menuEdge, menuPos;
    private boolean moved;
    private View trash;

    @Override public void onConfigurationChanged(android.content.res.Configuration c) {
        super.onConfigurationChanged(c);
        if (menu == null || menuOpen || !menu.isAttachedToWindow()) return;
        place(false);
        wm.updateViewLayout(menu, menuParams);
    }

    private boolean wide() {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        return m.widthPixels > m.heightPixels;
    }

    /** Отступ сверху, чтобы палка не пряталась под строкой состояния. */
    private int statusBar() {
        int id = getResources().getIdentifier("status_bar_height", "dimen", "android");
        return id > 0 ? getResources().getDimensionPixelSize(id) : dp(32);
    }

    /** Вертикально палка живёт только по бокам. */
    private void keepOnSide() {
        if (wide() || menuEdge < 2) return;
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int edge = menuPos + dp(Slide.TOUCH_H) / 2 > m.widthPixels / 2 ? 1 : 0;
        menuPos = menuEdge == 2 ? statusBar() + dp(40) : m.heightPixels * 2 / 3;
        menuEdge = edge;
        menuRight = edge == 1;
        rememberMenu();
    }

    /** Размер и место окна меню: панель или полоска, прижатая к своему краю. */
    private void place(boolean open) {
        shell.setVisibility(open ? View.VISIBLE : View.GONE);
        line.setVisibility(open ? View.GONE : View.VISIBLE);
        if (open) {
            menuParams.gravity = Gravity.TOP | (menuRight ? Gravity.RIGHT : Gravity.LEFT);
            menuParams.x = dp(6);
            menuParams.y = menuY;
            return;
        }
        keepOnSide();
        boolean flat = menuEdge >= 2;
        int w = dp(flat ? Slide.TOUCH_H : Slide.TOUCH_W), h = dp(flat ? Slide.TOUCH_W : Slide.TOUCH_H);
        line.setLayoutParams(new FrameLayout.LayoutParams(w, h));
        line.edge(menuEdge);
        int limit = flat ? getResources().getDisplayMetrics().widthPixels - w
                : getResources().getDisplayMetrics().heightPixels - h;
        int at = Math.max(0, Math.min(menuPos, limit));
        menuParams.gravity = (menuEdge == 3 ? Gravity.BOTTOM : Gravity.TOP)
                | (menuEdge == 1 ? Gravity.RIGHT : Gravity.LEFT);
        menuParams.x = flat ? at : 0;
        menuParams.y = flat ? (menuEdge == 2 ? statusBar() : 0) : at;
    }

    private void openMenu() {
        if (menuOpen) return;
        menuOpen = true;
        moved = false;
        morph(true);
        updateMenu();
        Slide.Reveal.stagger(bar, menuRight);
    }

    private void closeMenu() {
        if (!menuOpen) return;
        menuOpen = false;
        if (moved) {                    // панель перетаскивали: палка уйдёт к ближнему боку
            int[] at = new int[2];
            menu.getLocationOnScreen(at);
            menuEdge = at[0] + menu.getWidth() / 2
                    > getResources().getDisplayMetrics().widthPixels / 2 ? 1 : 0;
            menuPos = menuY = Math.max(0, at[1]);
            menuRight = menuEdge == 1;          // отступ считаем уже от нового края
            menuParams.x = menuRight ? Math.max(0,
                    getResources().getDisplayMetrics().widthPixels - at[0] - menu.getWidth()) : at[0];
            rememberMenu();
        }
        morph(false);
    }

    /** Панель вырастает из палки и сжимается в неё, а окно едет вместе с формой. */
    private void morph(boolean open) {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int any = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED);
        keepOnSide();
        shell.setVisibility(View.VISIBLE);
        shell.measure(any, any);
        int pw = shell.getMeasuredWidth(), ph = shell.getMeasuredHeight();
        boolean flat = menuEdge >= 2;
        int half = dp(Slide.TOUCH_H) / 2;
        int handle = Math.max(0, Math.min(menuPos, (flat ? m.widthPixels : m.heightPixels) - 2 * half));
        int x = Math.max(0, Math.min(handle + half - pw / 2, m.widthPixels - pw));
        int fromX = flat ? x : dp(3), fromY = flat ? dp(3) + (menuEdge == 2 ? statusBar() : 0) : handle;
        if (open) {
            menuRight = menuEdge == 1 || flat && handle + half > m.widthPixels / 2;
            menuY = Math.max(0, Math.min(handle, m.heightPixels - ph));
        }
        // после перетаскивания панель стоит не там, где открылась: стартуем оттуда
        int toX = flat ? x : moved ? menuParams.x : dp(6);
        int toY = flat ? dp(6) + (menuEdge == 2 ? statusBar() : 0) : menuY;
        line.setVisibility(View.GONE);
        menuParams.gravity = (menuEdge == 3 ? Gravity.BOTTOM : Gravity.TOP)
                | (menuEdge == 1 ? Gravity.RIGHT : Gravity.LEFT);
        shell.step = t -> {
            if (!menu.isAttachedToWindow()) return;
            bar.setAlpha(Math.max(0, (t - 0.3f) / 0.7f));   // содержимое гаснет раньше формы
            menuParams.x = Math.round(fromX + (toX - fromX) * t);
            menuParams.y = Math.round(fromY + (toY - fromY) * t);
            wm.updateViewLayout(menu, menuParams);
        };
        Slide.Reveal moving = shell;
        moving.morph(open, menuEdge, handle + half - x - half, () -> {
            moving.step = null;
            if (menuOpen != open || moving != shell || !menu.isAttachedToWindow()) return;
            if (open) return;
            place(false);
            wm.updateViewLayout(menu, menuParams);
        });
    }

    private void rememberMenu() {
        getSharedPreferences("ui", MODE_PRIVATE).edit()
                .putInt("edge", menuEdge).putInt("pos", menuPos).apply();
    }

    /** Полоска: касание открывает, ведение таскает по экрану, корзина выключает панель. */
    private void dragHandle() {
        line.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy;
            boolean dragging, over, wasOver;
            @Override public boolean onTouch(View v, MotionEvent e) {
                float x = e.getRawX(), y = e.getRawY();
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = x;
                        sy = y;
                        dragging = over = wasOver = false;
                        line.press(true);
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (!dragging && Math.hypot(x - sx, y - sy) < dp(10)) break;
                        if (!dragging) {
                            dragging = true;
                            showTrash();
                        }
                        menuParams.gravity = Gravity.TOP | Gravity.LEFT;
                        menuParams.x = Math.max(0, (int) x - v.getWidth() / 2);
                        menuParams.y = Math.max(0, (int) y - v.getHeight() / 2);
                        wm.updateViewLayout(menu, menuParams);
                        int[] at = new int[2];
                        trash.getLocationOnScreen(at);
                        over = Math.hypot(x - at[0] - dp(36), y - at[1] - dp(36)) < dp(70);
                        if (over != wasOver) {
                            wasOver = over;
                            trash.animate().scaleX(over ? 1.35f : 1).scaleY(over ? 1.35f : 1)
                                    .setDuration(180).setInterpolator(new OvershootInterpolator(2));
                            line.press(true);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        line.press(false);
                        boolean released = e.getActionMasked() == MotionEvent.ACTION_UP;
                        if (!dragging) {
                            if (released) openMenu();
                            break;
                        }
                        wm.removeView(trash);
                        trash = null;
                        if (over && released) stopSelf();
                        else snap(v.getWidth(), v.getHeight());
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
    }

    private void showTrash() {
        trash = circle("🗑", 0xE6B3261E);
        ((TextView) trash).setTextSize(28);
        WindowManager.LayoutParams p = params(dp(72), dp(72),
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.x = 0;
        p.y = dp(48);
        wm.addView(trash, p);
        pop(trash);
    }

    /** Плавно доезжает до ближайшего края. */
    private void snap(int width, int height) {
        android.util.DisplayMetrics m = getResources().getDisplayMetrics();
        int x = menuParams.x, y = menuParams.y;
        int[] gap = {x, m.widthPixels - x - width, y, m.heightPixels - y - height};
        int best = 0;
        for (int i = 1; i < (wide() ? 4 : 2); i++) if (gap[i] < gap[best]) best = i;
        final int edge = best;
        // горизонтальная полоска шире вертикальной, поэтому берём центр
        int cx = x + width / 2, cy = y + height / 2;
        int tx = edge == 0 ? 0 : edge == 1 ? m.widthPixels - width : x;
        int ty = edge == 2 ? statusBar() : edge == 3 ? m.heightPixels - height : y;
        android.animation.ValueAnimator go = android.animation.ValueAnimator.ofFloat(0, 1);
        go.addUpdateListener(a -> {
            if (!menu.isAttachedToWindow() || menuOpen) return;
            float t = (float) a.getAnimatedValue();
            menuParams.x = Math.round(x + (tx - x) * t);
            menuParams.y = Math.round(y + (ty - y) * t);
            wm.updateViewLayout(menu, menuParams);
        });
        go.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(android.animation.Animator a) {
                if (!menu.isAttachedToWindow() || menuOpen) return;
                menuEdge = edge;
                menuPos = edge >= 2 ? Math.max(0, cx - dp(Slide.TOUCH_H) / 2)
                        : Math.max(0, cy - dp(Slide.TOUCH_H) / 2);
                rememberMenu();
                place(false);
                wm.updateViewLayout(menu, menuParams);
                line.pop();
            }
        });
        go.setInterpolator(new OvershootInterpolator(0.9f));
        go.setDuration(360).start();
    }

    private Button menuButton(LinearLayout row, String text, int width, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(13);
        b.setFocusable(false);
        Glass.styleLite(b);
        Glass.lens(b, menuBackdrop, 20, 0, 0x22FFFFFF, 10, 18);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(dp(width), dp(40));
        p.leftMargin = dp(4);
        row.addView(b, p);
        return b;
    }

    private TextView menuText(int size) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(Color.WHITE);
        t.setPadding(dp(4), dp(4), dp(4), 0);
        return t;
    }

    /** Тащит всю панель за шапку. */
    private void dragWindow(View handle) {
        handle.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int ox, oy;
            public boolean onTouch(View v, MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                    int[] at = new int[2];
                    menu.getLocationOnScreen(at);       // система могла сдвинуть окно в экран
                    sx = e.getRawX(); sy = e.getRawY(); ox = menuParams.x; oy = at[1];
                } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                    int dx = (int) (e.getRawX() - sx);
                    menuParams.x = Math.max(0, ox + (menuRight ? -dx : dx));
                    menuParams.y = menuY = Math.max(0, oy + (int) (e.getRawY() - sy));
                    wm.updateViewLayout(menu, menuParams);
                }
                return true;
            }
        });
    }

    private static void pop(View v) {
        v.setScaleX(0.4f);
        v.setScaleY(0.4f);
        v.setAlpha(0);
        v.animate().scaleX(1).scaleY(1).alpha(1).setDuration(260)
                .setInterpolator(new OvershootInterpolator());
    }

    private TextView circle(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(12);
        t.setGravity(Gravity.CENTER);
        t.setBackground(Glass.drawable(this, -1, color));
        t.setShadowLayer(4, 0, 1, Color.BLACK);
        return t;
    }

    private void useConfig(Profiles.Profile p) {
        Config next = Config.load(p.file);
        if (next == null) { toast("Конфиг повреждён"); return; }
        next.paused = cfg.paused;
        cfg = next;
        save();
        updateMenu();
        toast("Конфиг: " + p.name);
    }

    private void openEditor() {
        if (editor != null) return;
        cfg.paused = true;
        save();
        menu.setVisibility(View.GONE);
        editor = new Editor();
        WindowManager.LayoutParams p =
                params(-1, -1, WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);
        // клавиатура не должна менять размер окна: иначе кружки сместятся
        p.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
        wm.addView(editor, p);
        editor.requestFocus();
        editor.setAlpha(0);
        editor.animate().alpha(1).setDuration(180);
    }

    private void closeEditor() {
        Editor closing = editor;
        if (closing == null || closing.closing) return;
        closing.closing = true;
        cfg.paused = false;
        save();
        closing.animate().alpha(0).setDuration(160).withEndAction(() -> {
            if (editor != closing) return;      // уже убран в onDestroy
            wm.removeView(closing);
            editor = null;
            menu.setVisibility(View.VISIBLE);
        });
    }

    private static String keyName(int code) { return Config.keyName(code); }

    private static boolean moves(Config.Item i) {
        return i.type.equals("joy") || i.type.equals("walk");
    }

    private class Editor extends FrameLayout {
        boolean closing;
        private final FrameLayout layer;
        private final LinearLayout column, body;
        private final Glass.Panel panel;
        private final ScrollView scroll;
        private final TextView title, hint;
        private Config.Item selected, fresh;
        private String placing;             // тип элемента, для которого ждём касание
        private String message = "";
        private int waiting = -1;           // 0 — клавиша, 1..4 — W S A D, 5 — курсор
        private int stepIndex;
        private boolean seconds;            // единицы времени в полях макроса
        private final Slide.Reveal holder;      // панель целиком, с анимацией
        private final Slide.Line tab;           // полоска, пока панель убрана
        private boolean hidden, tabRight;
        private final Runnable renderTask = () -> {
            if (!closing && isAttachedToWindow()) render();
        };

        /** Перерисовка после текущего касания, не больше одной в очереди. */
        private void scheduleRender() {
            removeCallbacks(renderTask);
            post(renderTask);
        }

        /** Останавливает анимации и касания у потомков и только потом удаляет их. */
        private void clear(ViewGroup group) {
            for (int i = group.getChildCount() - 1; i >= 0; i--) {
                View child = group.getChildAt(i);
                child.animate().cancel();
                child.setOnTouchListener(null);
                if (child instanceof ViewGroup) clear((ViewGroup) child);
            }
            group.removeAllViews();
        }

        @Override
        protected void onDetachedFromWindow() {
            removeCallbacks(renderTask);
            super.onDetachedFromWindow();
        }

        Editor() {
            super(OverlayService.this);
            setBackgroundColor(0x44000000);
            setFocusableInTouchMode(true);
            layer = new FrameLayout(getContext());
            addView(layer, new LayoutParams(-1, -1));

            column = column();
            panel = new Glass.Panel(getContext(), column, 24);
            column.setPadding(dp(8), dp(6), dp(8), dp(8));
            panel.setClickable(true);       // касания по панели не ставят кнопки

            LinearLayout header = new LinearLayout(getContext());
            title = label("⠿  Раскладка", 15);
            title.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
            title.setGravity(Gravity.CENTER_VERTICAL);
            header.addView(title, new LinearLayout.LayoutParams(0, dp(36), 1));
            header.addView(button("—", this::hidePanel),
                    new LinearLayout.LayoutParams(dp(44), dp(36)));
            LinearLayout.LayoutParams close = new LinearLayout.LayoutParams(dp(44), dp(36));
            close.leftMargin = dp(6);
            header.addView(button("✕", OverlayService.this::closeEditor), close);
            column.addView(header);
            dragPanel(title);

            hint = label("", 12);
            column.addView(hint);
            body = column();
            scroll = new ScrollView(getContext()) {
                @Override protected void onMeasure(int w, int h) {
                    int max = Math.max(dp(120), Editor.this.getHeight() - dp(110));
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(max, MeasureSpec.AT_MOST));
                }
            };
            scroll.addView(body);
            column.addView(scroll);
            holder = new Slide.Reveal(getContext());
            holder.addView(panel, new LayoutParams(-1, -2));
            addView(holder, new LayoutParams(dp(320), -2));
            tab = new Slide.Line(getContext());
            tab.color(Glass.accent());
            tab.setVisibility(GONE);
            addView(tab, new LayoutParams(dp(Slide.TOUCH_W), dp(Slide.TOUCH_H)));
            Slide.pull(tab, () -> tabRight, new Slide.Pull() {
                float from;
                @Override public void open() { showPanel(); }
                @Override public void start() { from = tab.getTranslationY(); }
                @Override public void move(float dy) {
                    tab.setTranslationY(Math.max(0, Math.min(from + dy,
                            Editor.this.getHeight() - tab.getHeight())));
                }
                @Override public void end() { panelY = tab.getTranslationY(); }
            });
            holder.animate(true, false, null);
        }

        private void hidePanel() {
            if (hidden) return;
            hidden = true;
            finishInput();
            tabRight = panelX + holder.getWidth() / 2f > getWidth() / 2f;
            holder.animate(false, tabRight, () -> {
                if (!hidden || !isAttachedToWindow()) return;
                holder.setVisibility(INVISIBLE);
                tab.side(tabRight);
                tab.setTranslationX(tabRight ? getWidth() - dp(Slide.TOUCH_W) : 0);
                tab.setTranslationY(panelY);
                tab.setVisibility(VISIBLE);
                tab.pop();
            });
        }

        private void showPanel() {
            if (!hidden) return;
            hidden = false;
            tab.setVisibility(GONE);
            holder.setVisibility(VISIBLE);
            movePanel(panelX, panelY);
            holder.animate(true, tabRight, null);
        }

        @Override
        protected void onSizeChanged(int w, int h, int ow, int oh) {
            post(() -> {
                LayoutParams lp = (LayoutParams) holder.getLayoutParams();
                lp.width = Math.min(dp(320), w - dp(16));
                holder.setLayoutParams(lp);
                if (panelX < 0 || ow > 0) {
                    panelX = (w - lp.width) / 2f;
                    panelY = dp(24);
                }
                movePanel(panelX, panelY);
                render();
            });
        }

        private void movePanel(float x, float y) {
            panelX = Math.max(0, Math.min(x, getWidth() - holder.getLayoutParams().width));
            panelY = Math.max(0, Math.min(y, getHeight() - dp(56)));
            holder.setX(panelX);
            holder.setY(panelY);
        }

        private void dragPanel(View handle) {
            handle.setOnTouchListener(new OnTouchListener() {
                float dx, dy;
                public boolean onTouch(View v, MotionEvent e) {
                    if (e.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        dx = e.getRawX() - panelX;
                        dy = e.getRawY() - panelY;
                        panel.animate().scaleX(1.03f).scaleY(1.03f).setDuration(100);
                    } else if (e.getActionMasked() == MotionEvent.ACTION_MOVE) {
                        movePanel(e.getRawX() - dx, e.getRawY() - dy);
                    } else {
                        panel.animate().scaleX(1).scaleY(1).setDuration(150);
                    }
                    return true;
                }
            });
        }

        /** Касание пустого места ставит новый элемент. */
        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (e.getActionMasked() == MotionEvent.ACTION_UP && placing != null) {
                Config.Item item = new Config.Item(placing,
                        e.getX() / getWidth(), e.getY() / getHeight());
                if (placing.equals("macro")) {
                    Config.Step s = new Config.Step();
                    s.x1 = s.x2 = item.x;
                    s.y1 = s.y2 = item.y;
                    item.steps.add(s);
                }
                if (placing.equals("walk") || placing.equals("joy")) {
                    cfg.items.removeIf(i -> i.type.equals("joy") || i.type.equals("walk"));
                }
                if (placing.equals("walk")) {
                    item.size = 0.15f;
                    item.sens = 80;
                }
                cfg.items.add(item);
                selected = fresh = item;
                stepIndex = 0;
                waiting = placing.equals("tap") || placing.equals("macro") ? 0 : -1;
                message = waiting == 0 ? "Выберите клавишу" : "Добавлено";
                placing = null;
                save();
                if (waiting == 0) showPanel();      // иначе выбор клавиши не видно
                scheduleRender();
            }
            return true;
        }

        private LinearLayout column() {
            LinearLayout l = new LinearLayout(getContext());
            l.setOrientation(LinearLayout.VERTICAL);
            return l;
        }

        private TextView label(String s, int size) {
            TextView t = new TextView(getContext());
            t.setText(s);
            t.setTextSize(size);
            t.setTextColor(Color.WHITE);
            t.setPadding(dp(4), 0, dp(4), 0);
            return t;
        }

        private Button button(String text, Runnable action) {
            Button b = new Button(getContext());
            b.setText(text);
            b.setTextSize(11);
            b.setFocusable(false);
            Glass.styleLite(b);
            Glass.lens(b, panel.backdrop, 14, 0, 0x26FFFFFF, 8, 14);
            b.setPadding(dp(2), 0, dp(2), 0);
            b.setOnClickListener(v -> action.run());
            return b;
        }

        /** Ряд кнопок равной ширины. */
        private LinearLayout row(View... views) {
            LinearLayout r = new LinearLayout(getContext());
            r.setGravity(Gravity.CENTER_VERTICAL);
            for (View v : views) {
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(38), 1);
                p.setMargins(dp(2), dp(2), dp(2), dp(2));
                r.addView(v, p);
            }
            body.addView(r);
            return r;
        }

        private void place(String type) {
            if (type.equals("joy") || type.equals("walk") || type.equals("look"))
                for (Config.Item i : cfg.items)
                    if (i.type.equals(type)) {
                        selected = i;
                        message = "Уже добавлено, просто перетащите";
                        render();
                        return;
                    }
            placing = type;
            selected = null;
            waiting = -1;
            render();
        }

        private void assign() {
            waiting = moves(selected) ? 1 : 0;
            message = "";
            render();
        }

        private void pick(int code) {
            if (waiting == 5) {
                cfg.toggleKey = code;
                waiting = -1;
            } else if (waiting == 6 && selected != null) {
                selected.key = code;
                waiting = -1;
            } else if (waiting == 0 && selected != null) {
                selected.key = code;
                waiting = -1;
            } else if (waiting >= 1 && selected != null) {
                selected.dirs[waiting - 1] = code;
                waiting = waiting < 4 ? waiting + 1 : -1;
            }
            message = waiting < 0 ? "Назначено: " + keyName(code) : "";
            save();
            render();
        }

        private void change(int sign) {
            if (selected.type.equals("look")) {
                selected.sens = Math.max(0.1f, selected.sens + sign * 0.1f);
                message = String.format("Чувствительность: %.1f", selected.sens);
            } else {
                selected.size = Math.max(0.04f, selected.size + sign * 0.01f);
                message = selected.type.equals("walk") ? "Длина свайпа изменена"
                        : "Радиус джойстика изменён";
            }
            render();
        }

        @Override
        public boolean dispatchKeyEvent(KeyEvent e) {
            // жест «назад» закрывает редактор
            if (e.getScanCode() == 0) {
                if (e.getKeyCode() == KeyEvent.KEYCODE_BACK) {
                    if (e.getAction() == KeyEvent.ACTION_UP) closeEditor();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
            if (findFocus() instanceof EditText) return super.dispatchKeyEvent(e);
            if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0 && waiting >= 0)
                pick(e.getScanCode());
            return true;
        }

        private void render() {
            if (getWidth() == 0) return;
            finishInput();
            clear(body);
            if (placing != null) {
                hint.setText("Коснитесь экрана там, где кнопка в игре");
                row(button("Отмена", () -> { placing = null; render(); }));
            } else if (waiting >= 0) {
                renderPicker();
            } else {
                renderMain();
            }
            renderMarkers();
        }

        private void renderPicker() {
            String[] dirs = {"ВВЕРХ", "ВНИЗ", "ВЛЕВО", "ВПРАВО"};
            hint.setText(waiting >= 1 && waiting <= 4 ? "Клавиша " + dirs[waiting - 1]
                    : waiting == 5 ? "Клавиша захвата курсора"
                    : waiting == 6 ? "Клавиша тихого шага" : "Клавиша для этой кнопки");
            String[] names = {"Мышь", "Буквы", "Цифры", "Другие"};
            int[][][] groups = {
                    {{272, 273, 274}},
                    {{16, 17, 18, 19, 20, 21, 22, 23, 24, 25}, {30, 31, 32, 33, 34, 35, 36, 37, 38},
                            {44, 45, 46, 47, 48, 49, 50}},
                    {{2, 3, 4, 5, 6}, {7, 8, 9, 10, 11}},
                    {{42, 29, 56, 57}, {15, 58, 1, 41}, {59, 60, 61, 62, 63, 64}}};
            if (waiting == 5 && group == 0) group = 1;     // мышью курсор не переключают
            View[] tabs = new View[names.length];
            for (int g = 0; g < names.length; g++) {
                final int which = g;
                tabs[g] = button(names[g], () -> { group = which; render(); });
                if (g == group) Glass.primary((Button) tabs[g]);
                if (g == 0 && waiting == 5) tabs[g].setVisibility(View.GONE);
            }
            row(tabs);
            for (int[] codes : groups[group]) {
                View[] views = new View[codes.length];
                for (int i = 0; i < codes.length; i++) views[i] = key(codes[i]);
                row(views);
            }
            row(button("Отмена", () -> { waiting = -1; render(); }));
        }

        private Button key(int code) {
            return button(keyName(code), () -> pick(code));
        }

        private void renderMain() {
            hint.setText(!message.isEmpty() ? message
                    : "Добавьте элемент или коснитесь кружка");
            if (adding) {
                row(button("Кнопка", () -> add("tap")), button("Стик", () -> add("joy")),
                        button("Ходьба", () -> add("walk")));
                row(button("Обзор", () -> add("look")), button("Макрос", () -> add("macro")));
            }
            if (selected != null) {
                Config.Item item = selected;
                Runnable delete = () -> {
                    cfg.items.remove(item);
                    selected = null;
                    message = "Удалено";
                    save();
                    render();
                };
                if (item.type.equals("look"))
                    row(button("Чувств. −", () -> change(-1)), button("Чувств. +", () -> change(1)),
                            button("Удалить", delete));
                else if (item.type.equals("walk")) {
                    row(button("Клавиши", this::assign), button("Длина −", () -> change(-1)),
                            button("Длина +", () -> change(1)), button("Удалить", delete));
                    row(button("−20", () -> { item.sens = Math.max(20, item.sens - 20); render(); }),
                            label("Свайп: " + (int) item.sens + " мс", 12),
                            button("+20", () -> { item.sens = Math.min(500, item.sens + 20); render(); }));
                    row(button("Тихий шаг: " + keyName(item.slowKey()),
                            () -> { waiting = 6; message = ""; render(); }));
                    row(button("−5%", () -> slower(item, -0.05f)),
                            label("Тянет на " + Math.round(item.slow * 100) + "%", 12),
                            button("+5%", () -> slower(item, 0.05f)));
                    body.addView(label("Белые точки: обычный шаг. Жёлтые: с клавишей тихого шага", 11));
                } else if (item.type.equals("joy"))
                    row(button("Клавиши", this::assign), button("Радиус −", () -> change(-1)),
                            button("Радиус +", () -> change(1)), button("Удалить", delete));
                else
                    row(button("Клавиша: " + keyName(item.key), this::assign),
                            button("Удалить", delete));
                if (item.type.equals("tap")) renderModes(item);
                if (item.type.equals("macro")) renderSteps(item);
            }
            Button done = button("Готово", OverlayService.this::closeEditor);
            Glass.primary(done);
            row(button(adding ? "× Закрыть" : "+ Добавить", () -> { adding = !adding; render(); }),
                    button("Курсор: " + keyName(cfg.toggleKey), () -> { waiting = 5; render(); }),
                    done);
        }

        private boolean adding;
        private int group = 1;

        private void add(String type) {
            adding = false;
            place(type);
        }

        private void renderModes(Config.Item item) {
            String[] names = {"Держать", "Тап", "Тап туда-обратно", "Держать + камера"};
            String[] help = {
                    "Палец лежит, пока клавиша зажата",
                    "Одно касание на нажатие: щелчок включил, щелчок выключил",
                    "Касание при нажатии и ещё одно при отпускании",
                    "Палец лежит, а мышь тянет его и крутит камеру"};
            View[] views = new View[names.length];
            for (int m = 0; m < names.length; m++) {
                final int mode = m;
                views[m] = button((item.mode == m ? "● " : "") + names[m], () -> {
                    item.mode = mode;
                    save();
                    render();
                });
                if (item.mode == m) Glass.primary((Button) views[m]);
            }
            row(views[0], views[1]);
            row(views[2], views[3]);
            body.addView(label(help[Math.max(0, Math.min(item.mode, 3))], 11));
        }

        private void slower(Config.Item item, float delta) {
            item.slow = Math.max(0.2f, Math.min(0.95f, item.slow + delta));
            save();
            render();
        }

        private void renderSteps(Config.Item m) {
            stepIndex = Math.max(0, Math.min(stepIndex, m.steps.size() - 1));
            row(button("◀", () -> { stepIndex--; render(); }),
                    label(m.steps.isEmpty() ? "Нет шагов"
                            : "Шаг " + (stepIndex + 1) + "/" + m.steps.size(), 12),
                    button("▶", () -> { stepIndex++; render(); }),
                    button("+Шаг", () -> {
                        Config.Step s = new Config.Step();
                        s.x1 = s.x2 = m.x;
                        s.y1 = s.y2 = m.y;
                        m.steps.add(s);
                        stepIndex = m.steps.size() - 1;
                        save();
                        render();
                    }),
                    button("−Шаг", () -> {
                        if (!m.steps.isEmpty()) m.steps.remove(stepIndex);
                        save();
                        render();
                    }));
            if (m.steps.isEmpty()) return;
            Config.Step s = m.steps.get(stepIndex);
            String[] types = {"Нажатие", "Зажатие", "Свайп"};
            View[] choice = new View[types.length];
            for (int t = 0; t < types.length; t++) {
                final int type = t;
                choice[t] = button((s.type == t ? "● " : "") + types[t], () -> setType(s, type));
                if (s.type == t) Glass.primary((Button) choice[t]);
            }
            row(choice);
            body.addView(label(s.type == Config.Step.SWIPE
                    ? "Перетащите А (откуда) и Б (куда)" : "Перетащите А туда, где нажимать", 11));
            timing("Пауза до", s.delay, 0, v -> s.delay = v);
            if (s.type == Config.Step.SWIPE) {
                timing("Держать в А", s.hold, 0, v -> s.hold = v);
                timing("Свайп", s.move, 10, v -> s.move = v);
            } else {
                timing(types[s.type], s.hold, 10, v -> s.hold = v);
            }
            row(button("Время в: " + (seconds ? "секундах" : "миллисекундах"), () -> {
                seconds = !seconds;
                render();
            }));
        }

        private void setType(Config.Step s, int type) {
            if (s.type == type) return;
            s.type = type;
            s.hold = type == Config.Step.HOLD ? 500 : 50;
            if (type != Config.Step.SWIPE) {
                s.x2 = s.x1;
                s.y2 = s.y1;
            } else if (s.x1 == s.x2 && s.y1 == s.y2) {
                s.y2 = s.y1 > 0.3f ? s.y1 - 0.2f : s.y1 + 0.2f;     // чтобы Б не пряталась под А
            }
            save();
            render();
        }

        /** Строка времени: меньше, поле для точного значения, больше. */
        private void timing(String name, int value, int min, IntConsumer set) {
            EditText field = numberField(value, min, set);
            int delta = seconds ? 100 : 50;
            String text = seconds ? "0.1" : "50";
            row(label(name + (seconds ? ", с" : ", мс"), 12),
                    button("−" + text, () -> step(field, -delta, min, set)),
                    field,
                    button("+" + text, () -> step(field, delta, min, set)));
        }

        private String format(int ms) {
            if (!seconds) return String.valueOf(ms);
            return ms % 1000 == 0 ? String.valueOf(ms / 1000) : String.valueOf(ms / 1000f);
        }

        /** Миллисекунды из текста поля; fallback, если там не число. */
        private int parse(CharSequence text, int fallback) {
            try {
                float v = Float.parseFloat(text.toString().replace(',', '.'));
                return Math.round(seconds ? v * 1000 : v);
            } catch (NumberFormatException e) {
                return fallback;
            }
        }

        private void step(EditText field, int delta, int min, IntConsumer set) {
            int next = clamp(parse(field.getText(), min) + delta, min);
            set.accept(next);
            field.setText(format(next));
            field.setSelection(field.length());
        }

        private int clamp(int v, int min) {
            return Math.max(min, Math.min(v, 60000));
        }

        private EditText numberField(int value, int min, IntConsumer set) {
            EditText f = new EditText(getContext());
            f.setText(format(value));
            f.setTextSize(13);
            f.setTextColor(Color.WHITE);
            f.setGravity(Gravity.CENTER);
            f.setSingleLine(true);
            f.setPadding(0, 0, 0, 0);
            f.setBackground(Glass.drawable(getContext(), 10, 0x55000000));
            f.setInputType(seconds ? InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL
                    : InputType.TYPE_CLASS_NUMBER);
            f.setImeOptions(EditorInfo.IME_ACTION_DONE);
            f.setFilters(new InputFilter[]{new InputFilter.LengthFilter(6)});
            f.setSelectAllOnFocus(true);    // новое число сразу заменяет старое
            // меню копирования в окне поверх игры не нужно и на части прошивок падает
            f.setLongClickable(false);
            f.addTextChangedListener(new TextWatcher() {
                @Override public void beforeTextChanged(CharSequence c, int a, int b, int d) {}
                @Override public void onTextChanged(CharSequence c, int a, int b, int d) {}
                @Override public void afterTextChanged(Editable text) {
                    int ms = parse(text, -1);       // пустое поле или одна точка: ждём дальше
                    if (ms >= 0) set.accept(clamp(ms, min));
                }
            });
            f.setOnFocusChangeListener((v, focused) -> {
                if (focused) movePanel(panelX, 0);      // выше, чтобы не закрыла клавиатура
            });
            f.setOnEditorActionListener((v, action, event) -> {
                finishInput();
                save();
                scheduleRender();           // показать значение с учётом границ
                return true;
            });
            return f;
        }

        /** Прячет экранную клавиатуру и возвращает фокус редактору. */
        private void finishInput() {
            if (!(findFocus() instanceof EditText)) return;
            getContext().getSystemService(InputMethodManager.class)
                    .hideSoftInputFromWindow(getWindowToken(), 0);
            requestFocus();
        }

        /** Восемь направлений свайпа: обычная длина и с тихим шагом. */
        private View walkPreview(Config.Item item) {
            return new View(getContext()) {
                private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
                @Override protected void onDraw(Canvas c) {
                    float cx = item.x * getWidth(), cy = item.y * getHeight();
                    float full = item.size * getHeight();
                    p.setStrokeWidth(dp(2));
                    for (int k = 0; k < 8; k++) {
                        float ux = (float) Math.cos(k * Math.PI / 4), uy = (float) Math.sin(k * Math.PI / 4);
                        p.setColor(0x99FFFFFF);
                        c.drawLine(cx, cy, cx + ux * full, cy + uy * full, p);
                        p.setColor(Color.WHITE);
                        c.drawCircle(cx + ux * full, cy + uy * full, dp(6), p);
                        p.setColor(0xFFFFD23F);
                        c.drawLine(cx, cy, cx + ux * full * item.slow, cy + uy * full * item.slow, p);
                        c.drawCircle(cx + ux * full * item.slow, cy + uy * full * item.slow, dp(5), p);
                    }
                }
            };
        }

        private void renderMarkers() {
            clear(layer);
            View preview = selected != null && selected.type.equals("walk")
                    ? walkPreview(selected) : null;
            int h = getHeight();
            for (Config.Item item : cfg.items) {
                int size = moves(item) ? (int) (item.size * h * 2) : dp(46);
                String text = item.type.equals("tap") ? keyName(item.key)
                        : item.type.equals("macro") ? "М " + keyName(item.key)
                        : item.type.equals("look") ? "Обзор"
                        : (item.type.equals("walk") ? "Ход\n" : "") + keyName(item.dirs[0]) + "\n" + keyName(item.dirs[2]) + " "
                          + keyName(item.dirs[1]) + " " + keyName(item.dirs[3]);
                TextView v = circle(text, item == selected ? 0xCCFF8800 : 0x883366FF);
                drag(v, size, item.x, item.y, () -> {
                    if (selected != item) {
                        stepIndex = 0;
                        waiting = -1;
                        message = "";
                    }
                    selected = item;
                    placing = null;
                }, (x, y) -> {
                    item.x = x;
                    item.y = y;
                    if (preview != null) preview.invalidate();
                }, () -> {
                    // касание без перетаскивания: сразу выбор клавиши
                    if (item.type.equals("tap") || item.type.equals("macro")) {
                        waiting = 0;
                        showPanel();
                    }
                });
                if (item == fresh) { pop(v); fresh = null; }
            }
            // поверх кружков; касания проходят сквозь него к маркеру
            if (preview != null) layer.addView(preview, new LayoutParams(-1, -1));
            if (selected == null || !selected.type.equals("macro") || selected.steps.isEmpty()) return;
            Config.Step s = selected.steps.get(Math.min(stepIndex, selected.steps.size() - 1));
            if (s.type == Config.Step.SWIPE) {      // Б рисуется первой, чтобы А была сверху
                TextView end = circle("Б", 0xCCDD2222);
                drag(end, dp(32), s.x2, s.y2, () -> {}, (x, y) -> { s.x2 = x; s.y2 = y; }, () -> {});
            }
            TextView start = circle("А", 0xCC22AA22);
            drag(start, dp(32), s.x1, s.y1, () -> {}, (x, y) -> {
                s.x1 = x;
                s.y1 = y;
                if (s.type != Config.Step.SWIPE) {
                    s.x2 = x;
                    s.y2 = y;
                }
            }, () -> {});
        }

        private void drag(View v, int size, float x, float y, Runnable pressed,
                          BiConsumer<Float, Float> moved, Runnable tapped) {
            float[] down = new float[2];
            boolean[] dragging = new boolean[1];
            int w = getWidth(), h = getHeight();
            v.setX(x * w - size / 2f);
            v.setY(y * h - size / 2f);
            v.setOnTouchListener((view, e) -> {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        pressed.run();
                        down[0] = e.getRawX();
                        down[1] = e.getRawY();
                        dragging[0] = false;
                        view.animate().cancel();
                        view.animate().alpha(1).scaleX(1.25f).scaleY(1.25f).setDuration(120)
                                .setInterpolator(new DecelerateInterpolator());
                        break;
                    case MotionEvent.ACTION_MOVE:
                        // дрожание пальца не считается перетаскиванием
                        if (Math.hypot(e.getRawX() - down[0], e.getRawY() - down[1]) > dp(8))
                            dragging[0] = true;
                        if (!dragging[0]) break;
                        int[] origin = new int[2];
                        getLocationOnScreen(origin);
                        float nx = Math.min(1, Math.max(0, (e.getRawX() - origin[0]) / w));
                        float ny = Math.min(1, Math.max(0, (e.getRawY() - origin[1]) / h));
                        moved.accept(nx, ny);
                        view.setX(nx * w - size / 2f);
                        view.setY(ny * h - size / 2f);
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        view.animate().cancel();
                        view.setScaleX(1);
                        view.setScaleY(1);
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && !dragging[0])
                            tapped.run();       // отмена жеста не открывает выбор клавиши
                        save();
                        scheduleRender();
                        break;
                    default:
                        break;
                }
                return true;
            });
            layer.addView(v, new LayoutParams(size, size));
        }
    }
}
