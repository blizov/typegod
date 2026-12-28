package com.km.mapper;

import android.os.SystemClock;
import android.view.InputDevice;
import android.view.InputEvent;
import android.view.KeyEvent;
import android.view.MotionEvent;
import java.io.*;
import java.lang.reflect.Method;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.*;

/**
 * Запускается с правами shell через Shizuku (rish): читает клавиатуру/мышь, шлёт касания.
 * Под LOCK нельзя обращаться к файлам и печатать: это задерживает ввод.
 */
public class Server {
    static File CONFIG = new File("/sdcard/Android/data/com.km.mapper/files/config.txt");
    static final Object LOCK = new Object();

    static final int RECORD = 16;           // см. struct record в input.c
    static final int LOOK_IDLE_MS = 4000;   // когда отпускать палец обзора: чем реже, тем меньше рывков
    static final int LOOK_REST_MS = 150;    // пауза, в которую ушедший далеко палец возвращают в центр
    static final int LOOK_ID = 0, JOY_ID = 1, TAP_ID = 2;
    static final int LOOK_ID_2 = 30;        // обзор чередует два пальца
    static final int FRAME_MS = 17;         // один кадр игры: пауза после касания и отрыва
    static final int STEP_MS = 8;           // камера шлёт касания не чаще 125 раз в секунду
    static final int CURSOR_ID = 31;        // палец своего курсора
    static final float CURSOR_SPEED = 1.2f;
    static final int CURSOR_HIDE_MS = 8000;
    static final int CHECK_MS = 100;        // как часто проверять, не отменил ли Android касания
    static final int MACRO_ID = 20;         // пальцы 20..29 для макросов
    static final int FINGERS = 32;

    static volatile Config cfg = new Config();
    static long cfgTime;
    static volatile boolean enabled;        // переключается клавишей L
    static volatile String message;         // печатает фоновый поток
    static final boolean[] held = new boolean[768];
    static OutputStream helperIn;
    static volatile int keyboards, mice, grabFailed;    // отчёт помощника ввода
    static volatile int lastKey;            // для проверки в меню, что клавиатура доходит

    static Object injector;
    static Method inject, getInfo;
    static Object displays;
    static int width, height;

    // активные пальцы; массивы созданы заранее, чтобы не будить сборщик мусора
    static final int[] order = new int[FINGERS];
    static int count;
    static final boolean[] isDown = new boolean[FINGERS];
    static final float[] fx = new float[FINGERS], fy = new float[FINGERS];
    static final MotionEvent.PointerProperties[] props = new MotionEvent.PointerProperties[FINGERS];
    static final MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[FINGERS];
    // 0 = не ждать (движение); 1 = узнать, принял ли Android касание (только нажатие пальца)
    static final Object[] injectArgs = {null, 0};
    static long rejected;

    static long downTime, lastMouse;
    static final Map<Integer, Config.Item> running = new HashMap<>();
    static int generation;                  // растёт при отмене всех макросов
    static int walkSeq;                     // растёт, когда меняется направление ходьбы
    static float mouseX, mouseY;
    static int lookId = LOOK_ID;
    static float waitX, waitY;              // движение, накопленное пока палец переставляется
    static long lookReady, lastStep, lastCheck;
    static float px = -1, py;               // свой курсор
    static long pointerSeen;
    static boolean suspended;               // идёт проверка устройств: ничего не захватываем
    static final boolean[] drag = new boolean[FINGERS];         // кнопка, которую тянет мышь
    static final float[] homeX = new float[FINGERS], homeY = new float[FINGERS];
    static final long[] tapFree = new long[FINGERS];            // когда палец снова свободен для тапа
    static final boolean[] holding = new boolean[FINGERS];      // зажатая кнопка лежит на экране
    static long mouseStamp;
    static long recentres, restarts;        // для отчёта после остановки

    // замер: от события ядра до отправленного касания, мкс
    static long latencySum, latencyMax, latencyCount, sent;
    static boolean injectFailed;

    public static void main(String[] args) throws Exception {
        String pkg = args.length > 0 ? args[0] : "com.km.mapper";
        CONFIG = new File("/sdcard/Android/data/" + pkg + "/files/config.txt");
        initReflection();
        try {
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_URGENT_DISPLAY);
        } catch (RuntimeException e) {
            System.out.println("Повышенный приоритет недоступен, работаем с обычным");
        }
        Process helper = new ProcessBuilder(pkg.endsWith(".beta") ? "/data/local/tmp/kmbeta" : "/data/local/tmp/kminput")
                .redirectError(ProcessBuilder.Redirect.INHERIT).start();
        helperIn = helper.getOutputStream();
        updateSize();
        Thread watcher = new Thread(Server::watch);
        watcher.setDaemon(true);
        watcher.start();
        System.out.println("Сервер запущен. L (или ваша клавиша) захватывает и отпускает курсор.");

        Thread commands = new Thread(() -> commands(System.in));
        commands.setDaemon(true);
        commands.start();

        Thread ticker = new Thread(Server::ticker);
        ticker.setDaemon(true);
        ticker.start();

        InputStream in = helper.getInputStream();
        byte[] bytes = new byte[4096];
        ByteBuffer records = ByteBuffer.wrap(bytes).order(ByteOrder.nativeOrder());
        int have = 0, n;
        while ((n = in.read(bytes, have, bytes.length - have)) > 0) {
            have += n;
            int whole = have - have % RECORD;
            synchronized (LOCK) { process(records, whole); }
            System.arraycopy(bytes, whole, bytes, 0, have - whole);
            have -= whole;
        }
        synchronized (LOCK) { releaseAll(); }
    }

    /** Движения мыши, накопившиеся в одной пачке, уходят одним касанием. */
    static void process(ByteBuffer records, int length) {
        for (int at = 0; at < length; at += RECORD) {
            int type = records.getShort(at) & 0xffff;
            int code = records.getShort(at + 2) & 0xffff;
            int value = records.getInt(at + 4);
            long usec = records.getLong(at + 8);
            if (type == 100) {                  // состояние устройств
                keyboards = code;
                mice = value;
                grabFailed = (int) usec;
            } else if (type == 2) {             // мышь: 0 = X, 1 = Y, 8 = колесо
                if (active()) {
                    if (code == 0) mouseX += value;
                    else if (code == 1) mouseY += value;
                    if (mouseStamp == 0) mouseStamp = usec;
                } else if (pointerMode()) {
                    pointer(code, value);
                }
            } else if (type == 1) {             // клавиши и кнопки
                if (code >= 272 && code < 280 && pointerMode()) {
                    pointerButton(code, value);
                    continue;
                }
                flushMouse();                   // порядок важен: сначала навестись, потом стрелять
                if (active()) camera(true);
                long before = sent;
                key(code, value);
                if (sent != before) measure(usec);
            }
        }
        flushMouse();
    }

    static void flushMouse() {
        if (mouseX == 0 && mouseY == 0) return;
        long before = sent;
        look(mouseX, mouseY);
        mouseX = mouseY = 0;
        if (sent != before) measure(mouseStamp);
        mouseStamp = 0;
    }

    static void measure(long usec) {
        if (usec <= 0) return;
        long d = System.nanoTime() / 1000 - usec;
        if (d < 0 || d > 10_000_000) return;
        latencySum += d;
        latencyCount++;
        latencyMax = Math.max(latencyMax, d);
    }

    static void initReflection() throws Exception {
        Class<?> im;
        try {
            im = Class.forName("android.hardware.input.InputManagerGlobal");
        } catch (ClassNotFoundException e) {
            im = Class.forName("android.hardware.input.InputManager");
        }
        injector = im.getDeclaredMethod("getInstance").invoke(null);
        inject = im.getMethod("injectInputEvent", InputEvent.class, int.class);
        Class<?> dm = Class.forName("android.hardware.display.DisplayManagerGlobal");
        displays = dm.getDeclaredMethod("getInstance").invoke(null);
        getInfo = dm.getMethod("getDisplayInfo", int.class);
    }

    static void updateSize() {
        try {
            Object info = getInfo.invoke(displays, 0);
            int w = info.getClass().getField("logicalWidth").getInt(info);
            int h = info.getClass().getField("logicalHeight").getInt(info);
            if (w == width && h == height) return;
            synchronized (LOCK) {           // игра повернула экран: старые пальцы недействительны
                releaseAll();
                width = w;
                height = h;
            }
            message = "Экран: " + w + "x" + h;
        } catch (Exception e) {
            message = "Не удалось узнать размер экрана: " + e;
        }
    }

    /** "работает клавиатуры мыши сбои_захвата" — это читает плавающее меню. */
    static String state() {
        return (active() ? "1 " : "0 ") + keyboards + " " + mice + " " + grabFailed + " " + lastKey;
    }


    /** Всё медленное (файлы, печать) живёт здесь, вне пути ввода. */
    static void watch() {
        String shown = "";
        int ticks = 0;
        while (true) {
            if (++ticks % 6 == 0) updateSize();     // примерно раз в 0,3 с
            long t = CONFIG.lastModified();
            if (t != cfgTime) {
                Config c = Config.load(CONFIG);
                if (c != null) {
                    updateSize();
                    synchronized (LOCK) {
                        releaseAll();
                        cfg = c;
                        applyGrab();
                    }
                    cfgTime = t;
                    System.out.println("Настройки загружены: " + c.items.size() + " элементов");
                }
            }
            String now = state();
            if (!now.equals(shown)) {               // приложение читает это из вывода сервера
                System.out.println("STATE " + now);
                shown = now;
            }
            String text = message;
            if (text != null) {
                message = null;
                System.out.println(text);
            }
            System.out.flush();
            SystemClock.sleep(50);
        }
    }

    /** Лежит ли на экране что-то кроме пальцев обзора и ходьбы. */
    static boolean buttonDown() {
        for (int k = 0; k < count; k++) {
            int id = order[k];
            if (id != LOOK_ID && id != LOOK_ID_2 && id != JOY_ID) return true;
        }
        return false;
    }

    static boolean active() { return enabled && !cfg.paused; }

    static void applyGrab() {
        try {
            helperIn.write(active() ? 'g' : pointerMode() ? 'm' : 'u');
            helperIn.flush();
        } catch (IOException e) {
            message = "Помощник ввода не отвечает: " + e;
        }
    }

    /** Кнопка «Старт/Стоп» в меню присылает "on" и "off". */
    static void commands(InputStream in) {
        try (BufferedReader r = new BufferedReader(new InputStreamReader(in))) {
            String line;
            while ((line = r.readLine()) != null) {
                synchronized (LOCK) {
                    // "free": остановить и отпустить всё, включая мышь курсора
                    suspended = line.equals("free");
                    if (line.equals("on")) setEnabled(true);
                    else setEnabled(false);
                    applyGrab();
                }
            }
        } catch (IOException e) {
            message = "Команды от приложения не читаются: " + e;
        }
    }

    static void setEnabled(boolean value) {
        if (value == enabled) return;
        releaseAll();
        enabled = value;
        if (value) lastKey = 0;
        updateSize();
        applyGrab();
        String text = enabled ? "Управление ВКЛ" : "Управление ВЫКЛ";
        if (!enabled && latencyCount > 0)
            text += String.format("\nЗадержка сервера: средняя %.1f мс, макс. %.1f мс (%d событий)",
                    latencySum / 1000.0 / latencyCount, latencyMax / 1000.0, latencyCount);
        if (!enabled)
            text += "\nКасаний принято: " + sent + ", отклонено: " + rejected
                    + ", экран " + width + "x" + height
                    + "\nКамера: перестановок " + recentres + ", восстановлений " + restarts;
        sent = rejected = recentres = restarts = 0;
        latencySum = latencyMax = latencyCount = 0;
        injectFailed = false;
        message = text;
    }

    static void key(int code, int value) {
        // пока остановлено, запоминаем только клавишу запуска
        if (value == 1 && code < 256 && (active() || code == cfg.toggleKey)) lastKey = code;
        if (code == cfg.toggleKey) {
            if (value == 0 && !cfg.paused) setEnabled(!enabled);    // по отпусканию, чтобы не залипало
            return;
        }
        if (!active() || code >= held.length) return;
        held[code] = value == 1;
        int tapIndex = 0;
        for (Config.Item i : cfg.items) {
            if (i.type.equals("tap")) {
                int id = TAP_ID + tapIndex++;
                if (i.key == code && id < MACRO_ID) {
                    button(i, id, value == 1);
                }
            } else if (i.type.equals("macro")) {
                if (i.key == code && value == 1) startMacro(i);
            } else if (i.type.equals("walk")) {
                if (code == i.slowKey()) walk(i);          // зажали или отпустили тихий шаг на ходу
                else for (int d : i.dirs) if (d == code) { walk(i); break; }
            } else if (i.type.equals("joy")) {
                for (int d : i.dirs) if (d == code) { joystick(i); break; }
            }
        }
    }

    static void button(Config.Item i, int id, boolean pressed) {
        float x = i.x * width, y = i.y * height;
        if (i.mode == Config.Item.TAP) {
            if (pressed) pulse(id, x, y);
        } else if (i.mode == Config.Item.TAP_TAP) {
            pulse(id, x, y);                    // и при нажатии, и при отпускании
        } else if (!pressed) {
            up(id);
        } else {
            if (i.mode == Config.Item.DRAG && !cfg.fixedLook) {
                if (isDown[lookId]) up(lookId);     // камерой теперь управляет эта кнопка
                lookReady = SystemClock.uptimeMillis() + FRAME_MS;
                drag[id] = true;
            } else {
                lookFirst();                        // камера должна коснуться раньше кнопки
                holding[id] = true;
            }
            down(id, x, y);
        }
    }

    /**
     * Многие игры отдают камеру тому пальцу, который лёг раньше. Поэтому перед зажатой кнопкой
     * кладём палец обзора: тогда мышь крутит камеру, а кнопка остаётся нажатой.
     */
    static void lookFirst() {
        for (Config.Item i : cfg.items) {
            if (!i.type.equals("look")) continue;
            long now = SystemClock.uptimeMillis();
            lastMouse = now;
            if (!isDown[lookId]) {
                down(lookId, i.x * width, i.y * height);
                lookReady = now + FRAME_MS;
            }
            return;
        }
    }

    static boolean anyHolding() {
        for (int k = 0; k < count; k++)
            if (holding[order[k]]) return true;
        return false;
    }

    /** Короткое касание: палец не остаётся на экране и не мешает обзору. */
    static void pulse(int id, float x, float y) {
        long now = SystemClock.uptimeMillis();
        long start = Math.max(now, tapFree[id]);    // быстрый щелчок: второй тап ждёт первого
        tapFree[id] = start + 100;
        final int gen = generation;
        new Thread(() -> {
            SystemClock.sleep(start - now);
            synchronized (LOCK) {
                if (gen != generation) return;
                lookFirst();
                down(id, x, y);
            }
            SystemClock.sleep(50);
            synchronized (LOCK) {
                if (gen == generation) up(id);
            }
        }).start();
    }

    /** Самая давняя из зажатых кнопок, которые тянет мышь, или -1. */
    static int dragFinger() {
        for (int k = 0; k < count; k++)
            if (drag[order[k]]) return order[k];
        return -1;
    }

    static void startMacro(Config.Item item) {
        if (running.containsValue(item)) return;    // уже выполняется
        for (int id = MACRO_ID; id < MACRO_ID + 10; id++) {
            if (running.containsKey(id)) continue;
            running.put(id, item);
            final int finger = id, gen = generation;
            new Thread(() -> runMacro(item, finger, gen)).start();
            return;
        }
    }

    static void runMacro(Config.Item item, int id, int gen) {
        for (int n = 0; n < item.steps.size(); n++) {
            Config.Step s = item.steps.get(n);
            if (n > 0) SystemClock.sleep(50);       // чтобы игра увидела отпускание даже при 30 кадрах
            SystemClock.sleep(s.delay);
            synchronized (LOCK) {
                if (gen != generation) return;
                lookFirst();
                down(id, s.x1 * width, s.y1 * height);
            }
            boolean swipe = s.type == Config.Step.SWIPE;
            // перед свайпом палец должен полежать хотя бы кадр, иначе игра не увидит начало
            SystemClock.sleep(swipe ? Math.max(30, s.hold) : s.hold);
            if (swipe) {
                // положение считается по часам, поэтому опоздания sleep не растягивают свайп
                long start = SystemClock.uptimeMillis();
                float t = 0;
                while (t < 1) {
                    SystemClock.sleep(8);
                    t = Math.min(1, (SystemClock.uptimeMillis() - start) / (float) Math.max(1, s.move));
                    synchronized (LOCK) {
                        if (gen != generation) return;
                        move(id, (s.x1 + (s.x2 - s.x1) * t) * width,
                                 (s.y1 + (s.y2 - s.y1) * t) * height);
                    }
                }
                SystemClock.sleep(30);              // игра должна увидеть конечную точку
            }
            synchronized (LOCK) {
                if (gen != generation) return;
                up(id);
            }
        }
        synchronized (LOCK) {
            if (gen == generation) running.remove(id);
        }
    }

    static void joystick(Config.Item i) {
        float dx = (held[i.dirs[3]] ? 1 : 0) - (held[i.dirs[2]] ? 1 : 0);
        float dy = (held[i.dirs[1]] ? 1 : 0) - (held[i.dirs[0]] ? 1 : 0);
        if (dx == 0 && dy == 0) { up(JOY_ID); return; }
        float len = (float) Math.hypot(dx, dy), radius = i.size * height;
        float cx = i.x * width, cy = i.y * height;
        if (!isDown[JOY_ID]) down(JOY_ID, cx, cy);
        move(JOY_ID, cx + dx / len * radius, cy + dy / len * radius);
    }

    /** Палец ложится в центр, плавно ведёт в сторону зажатых клавиш и держится там. */
    static void walk(Config.Item i) {
        float dx = (held[i.dirs[3]] ? 1 : 0) - (held[i.dirs[2]] ? 1 : 0);
        float dy = (held[i.dirs[1]] ? 1 : 0) - (held[i.dirs[0]] ? 1 : 0);
        final int seq = ++walkSeq;          // прежний свайп прекращается
        if (dx == 0 && dy == 0) { up(JOY_ID); return; }
        float len = (float) Math.hypot(dx, dy), radius = i.size * height;
        if (held[i.slowKey()]) radius *= i.slow;
        float cx = i.x * width, cy = i.y * height;
        if (!isDown[JOY_ID]) down(JOY_ID, cx, cy);
        // при смене направления свайп идёт из текущей точки, палец не отрывается
        float fromX = fx[JOY_ID], fromY = fy[JOY_ID];
        float toX = cx + dx / len * radius, toY = cy + dy / len * radius;
        float time = Math.max(16, i.sens);
        new Thread(() -> glide(seq, fromX, fromY, toX, toY, time)).start();
    }

    static void glide(int seq, float x1, float y1, float x2, float y2, float time) {
        long start = SystemClock.uptimeMillis();
        float t = 0;
        while (t < 1) {
            SystemClock.sleep(8);
            t = Math.min(1, (SystemClock.uptimeMillis() - start) / time);
            synchronized (LOCK) {
                if (seq != walkSeq) return;
                move(JOY_ID, x1 + (x2 - x1) * t, y1 + (y2 - y1) * t);
            }
        }
    }

    // ---------- камера ----------

    /** Движение мыши только копится; касания по нему шлёт camera() с ровной частотой. */
    static void look(float dx, float dy) {
        waitX += dx;
        waitY += dy;
        lastMouse = SystemClock.uptimeMillis();
        camera(false);
    }

    static Config.Item lookItem() {
        for (Config.Item i : cfg.items)
            if (i.type.equals("look")) return i;
        return null;
    }

    /**
     * Один шаг камеры. Вызывается из потока ввода (без задержки для редких событий) и из
     * ticker() (чтобы накопленное не застревало, когда мышь уже остановилась).
     * now: перед нажатием кнопки, не дожидаясь такта.
     */
    static void camera(boolean now) {
        Config.Item i = lookItem();
        if (i == null || i.sens <= 0) {
            waitX = waitY = 0;
            return;
        }
        long time = SystemClock.uptimeMillis();
        if (waitX == 0 && waitY == 0) {
            rest(time);
            return;
        }
        if (time < lookReady || !now && time - lastStep < STEP_MS) return;

        int button = dragFinger();
        if (button >= 0) {                      // режим «держать + камера»
            if (isDown[lookId]) up(lookId);
            move(button, fx[button] + waitX * i.sens, fy[button] + waitY * i.sens);
            waitX = waitY = 0;
            lastStep = time;
            return;
        }
        if (!isDown[lookId]) {
            down(lookId, i.x * width, i.y * height);
            lookReady = time + FRAME_MS;
            return;
        }
        float x = fx[lookId] + waitX * i.sens, y = fy[lookId] + waitY * i.sens;
        // пока на экране кнопка, палец не переставляем (можно и за край): заново положенный
        // оказался бы позже кнопки и потерял камеру
        if (!buttonDown()) {
            // пока держали кнопку, палец мог уйти за край: везти его обратно нельзя (камера
            // дёрнулась бы назад), поэтому отрываем и кладём заново в точке обзора
            if (fx[lookId] < 0 || fx[lookId] > width || fy[lookId] < 0 || fy[lookId] > height) {
                recentres++;
                liftLook(time);
                return;
            }
            float inX = Math.max(2, Math.min(x, width - 2)), inY = Math.max(2, Math.min(y, height - 2));
            if (inX != x || inY != y) {
                if (inX != fx[lookId] || inY != fy[lookId]) {
                    // доходим до края, остаток доиграем из центра: движение не теряется
                    float max = width / i.sens;
                    waitX = Math.max(-max, Math.min((x - inX) / i.sens, max));
                    waitY = Math.max(-max, Math.min((y - inY) / i.sens, max));
                    move(lookId, inX, inY);
                    lastStep = time;
                } else if (fx[lookId] == homeX[lookId] && fy[lookId] == homeY[lookId]) {
                    waitX = waitY = 0;          // сама точка обзора стоит у края
                } else {
                    recentres++;
                    liftLook(time);
                }
                return;
            }
        }
        waitX = waitY = 0;
        move(lookId, x, y);
        lastStep = time;
    }

    /** Следующее касание будет другим номером пальца и не раньше чем через кадр. */
    static void liftLook(long time) {
        up(lookId);
        lookId = lookId == LOOK_ID ? LOOK_ID_2 : LOOK_ID;
        lookReady = time + FRAME_MS;
    }

    /**
     * Мышь стоит. Палец не отрываем: после нового касания игры «съедают» первые пиксели.
     * Отпускаем после долгой паузы или если он подошёл близко к краю.
     */
    static void rest(long time) {
        if (!isDown[lookId]) {
            if (cfg.fixedLook && time >= lookReady) lookFirst();   // палец обзора всегда на экране
            return;
        }
        if (anyHolding()) return;
        float x = fx[lookId], y = fy[lookId], hx = homeX[lookId], hy = homeY[lookId];
        boolean nearEdge = Math.abs(x - hx) > 0.7f * (x > hx ? width - hx : hx)
                || Math.abs(y - hy) > 0.7f * (y > hy ? height - hy : hy);
        long idle = time - lastMouse;
        if (idle > LOOK_IDLE_MS && !cfg.fixedLook || idle > LOOK_REST_MS && nearEdge && !buttonDown())
            liftLook(time);
    }

    /** Такт камеры и вывод положения своего курсора для приложения. */
    static void ticker() {
        String shown = "off";
        long printed = 0;
        while (true) {
            String cursor;
            boolean fast;
            synchronized (LOCK) {
                long time = SystemClock.uptimeMillis();
                if (active()) camera(false);
                boolean visible = pointerMode() && px >= 0 && time - pointerSeen < CURSOR_HIDE_MS;
                cursor = visible ? (int) px + " " + (int) py : "off";
                fast = active() || visible;
            }
            long time = SystemClock.uptimeMillis();
            if (!cursor.equals(shown) && time - printed >= 16) {
                System.out.println("CURSOR " + cursor);
                System.out.flush();
                shown = cursor;
                printed = time;
            }
            SystemClock.sleep(fast ? STEP_MS : 30);
        }
    }

    // ---------- свой курсор, пока маппер остановлен ----------

    static boolean pointerMode() {
        return !enabled && !suspended && !cfg.paused && cfg.pointer;
    }

    static void pointerStart() {
        if (px < 0 || px >= width || py >= height) {
            px = width / 2f;
            py = height / 2f;
        }
        pointerSeen = SystemClock.uptimeMillis();
    }

    static void pointer(int code, int value) {
        pointerStart();
        if (code == 0) px = Math.max(0, Math.min(px + value * CURSOR_SPEED, width - 1));
        else if (code == 1) py = Math.max(0, Math.min(py + value * CURSOR_SPEED, height - 1));
        else if (code == 8) scroll(value);
        if (code != 8 && isDown[CURSOR_ID]) move(CURSOR_ID, px, py);
    }

    /** Левая кнопка касается экрана под курсором, правая — «назад». */
    static void pointerButton(int code, int value) {
        pointerStart();
        if (code == 272) {
            if (value == 1) down(CURSOR_ID, px, py);
            else up(CURSOR_ID);
        } else if (code == 273 && value == 0) {
            back();
        }
    }

    static void back() {
        long time = SystemClock.uptimeMillis();
        for (int action = KeyEvent.ACTION_DOWN; action <= KeyEvent.ACTION_UP; action++) {
            try {
                injectArgs[0] = new KeyEvent(time, time, action, KeyEvent.KEYCODE_BACK, 0, 0,
                        -1, 0, 0, InputDevice.SOURCE_KEYBOARD);
                injectArgs[1] = 0;
                inject.invoke(injector, injectArgs);
            } catch (Exception e) {
                message = "Кнопка «назад» не отправилась: " + e;
            }
        }
    }

    /** Щелчок колеса: короткое перетаскивание под курсором. */
    static void scroll(int clicks) {
        if (isDown[CURSOR_ID]) return;
        final float x = px, from = py, to = Math.max(1, Math.min(py + clicks * height * 0.15f, height - 2));
        final int gen = generation;
        down(CURSOR_ID, x, from);
        new Thread(() -> {
            for (int n = 1; n <= 8; n++) {
                SystemClock.sleep(10);
                synchronized (LOCK) {
                    if (gen != generation) return;
                    move(CURSOR_ID, x, from + (to - from) * n / 8);
                }
            }
            SystemClock.sleep(60);              // пауза, чтобы список не улетел по инерции
            synchronized (LOCK) {
                if (gen == generation) up(CURSOR_ID);
            }
        }).start();
    }

    static void down(int id, float x, float y) {
        if (isDown[id]) return;
        if (count == 0) downTime = SystemClock.uptimeMillis();
        isDown[id] = true;
        fx[id] = homeX[id] = x;
        fy[id] = homeY[id] = y;
        order[count++] = id;
        boolean accepted = send(count == 1 ? MotionEvent.ACTION_DOWN
                : pointerAction(MotionEvent.ACTION_POINTER_DOWN, count - 1), 1);
        if (!accepted) restart();
    }

    static void move(int id, float x, float y) {
        if (!isDown[id]) return;
        fx[id] = x;
        fy[id] = y;
        long now = SystemClock.uptimeMillis();
        if (now - lastCheck < CHECK_MS) {
            send(MotionEvent.ACTION_MOVE, 0);
        } else {
            // иногда ждём ответ: после отмены жеста Android молча выбрасывает движения
            lastCheck = now;
            if (!send(MotionEvent.ACTION_MOVE, 1)) restart();
        }
    }

    /**
     * Android отменил наш жест (например, настоящий палец коснулся экрана):
     * ставим все удерживаемые пальцы заново на их места.
     */
    static void restart() {
        int held = count;
        restarts++;
        for (int k = 0; k < held; k++) {
            int id = order[k];          // уехавший за край палец ставим обратно на кнопку
            if (fx[id] < 0 || fx[id] > width || fy[id] < 0 || fy[id] > height) {
                fx[id] = homeX[id];
                fy[id] = homeY[id];
            }
        }
        downTime = SystemClock.uptimeMillis();
        for (count = 1; count <= held; count++)
            send(count == 1 ? MotionEvent.ACTION_DOWN
                    : pointerAction(MotionEvent.ACTION_POINTER_DOWN, count - 1), 1);
        count = held;
    }

    static void up(int id) {
        if (!isDown[id]) return;
        int index = 0;
        while (order[index] != id) index++;
        send(count == 1 ? MotionEvent.ACTION_UP
                : pointerAction(MotionEvent.ACTION_POINTER_UP, index), 0);
        System.arraycopy(order, index + 1, order, index, count - index - 1);
        count--;
        isDown[id] = false;
        drag[id] = false;
        holding[id] = false;
    }

    static void releaseAll() {
        while (count > 0) up(order[count - 1]);
        Arrays.fill(held, false);
        running.clear();
        generation++;
        walkSeq++;
        mouseX = mouseY = waitX = waitY = 0;
        lookReady = mouseStamp = 0;
    }

    static int pointerAction(int action, int index) {
        return action | (index << MotionEvent.ACTION_POINTER_INDEX_SHIFT);
    }

    static boolean send(int action, int mode) {
        for (int k = 0; k < count; k++) {
            if (props[k] == null) {
                props[k] = new MotionEvent.PointerProperties();
                props[k].toolType = MotionEvent.TOOL_TYPE_FINGER;
                coords[k] = new MotionEvent.PointerCoords();
                coords[k].pressure = 1;
                coords[k].size = 1;
            }
            props[k].id = order[k];
            coords[k].x = fx[order[k]];
            coords[k].y = fy[order[k]];
        }
        MotionEvent ev = MotionEvent.obtain(downTime, SystemClock.uptimeMillis(), action, count,
                props, coords, 0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        boolean accepted = false;
        try {
            injectArgs[0] = ev;
            injectArgs[1] = mode;
            accepted = !Boolean.FALSE.equals(inject.invoke(injector, injectArgs));
            if (accepted) sent++; else rejected++;
        } catch (Exception e) {
            if (!injectFailed) message = "Ошибка касания: " + e;   // один раз, без потока в консоль
            injectFailed = true;
        }
        ev.recycle();
        return accepted;
    }
}
