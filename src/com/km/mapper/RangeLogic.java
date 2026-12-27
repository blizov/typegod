package com.km.mapper;

import java.util.*;

/**
 * Проверки тестового полигона: по касаниям определяет, что в раскладке уже сработало.
 * Без классов Android, чтобы проверять на компьютере.
 */
final class RangeLogic {
    static final int WALK = 0, LOOK = 1, BUTTON = 2;

    static final class Pointer {
        float x, y, startX, startY;
        long down, moved;
        int kind = LOOK;
        boolean steers;             // крутит камеру (обзор или «держать + камера»)
        boolean judged;             // стоящая ходьба уже учтена
        Config.Item walk;
        final List<int[]> steps = new ArrayList<>();    // возможные {макрос, шаг}
    }

    static final class Check {
        final String text;
        final boolean ok;
        Check(String text, boolean ok) { this.text = text; this.ok = ok; }
    }

    Config cfg;
    int width, height;
    float hit = 60;                 // насколько мимо может попасть настоящий палец, px
    final Map<Integer, Pointer> pointers = new LinkedHashMap<>();
    final Set<Config.Item> pressed = new HashSet<>(), macros = new HashSet<>();
    final Map<Config.Item, Integer> progress = new HashMap<>();
    final boolean[] full = new boolean[8], quiet = new boolean[8];
    float camX, camY;               // насколько «повернулась камера»
    float camAll, camHeld, camWalk;
    boolean walkWithButton;
    int cancels;

    RangeLogic(Config cfg) { this.cfg = cfg; }

    private float dist(float x, float y, float fx, float fy) {
        return (float) Math.hypot(x - fx * width, y - fy * height);
    }

    void down(int id, float x, float y, long time) {
        Pointer p = new Pointer();
        p.x = p.startX = x;
        p.y = p.startY = y;
        p.down = p.moved = time;
        pointers.put(id, p);

        // касания сервера приходят точно в точку, поэтому сначала ищем точное совпадение
        Config.Item best = null;
        float nearest = 4;
        for (int pass = 0; pass < 2 && best == null; pass++, nearest = hit) {
            for (Config.Item i : cfg.items) {
                if (i.type.equals("macro")) continue;
                float d = dist(x, y, i.x, i.y);
                if (d <= nearest) {
                    best = i;
                    nearest = d;
                }
            }
            for (int m = 0; m < cfg.items.size(); m++) {
                Config.Item i = cfg.items.get(m);
                if (!i.type.equals("macro") || i.steps.isEmpty()) continue;
                int next = progress.getOrDefault(i, 0) % i.steps.size();
                Config.Step s = i.steps.get(next);
                if (dist(x, y, s.x1, s.y1) <= (pass == 0 ? 4 : hit)) p.steps.add(new int[]{m, next});
            }
            if (!p.steps.isEmpty()) break;
        }
        if (best != null && (best.type.equals("walk") || best.type.equals("joy"))) {
            p.kind = WALK;
            p.walk = best;
        } else if (best != null && best.type.equals("tap")) {
            p.kind = BUTTON;
            p.steers = best.mode == Config.Item.DRAG;
            pressed.add(best);
        } else if (best == null && !p.steps.isEmpty()) {
            p.kind = BUTTON;
        } else {
            p.steers = true;
        }
    }

    void move(int id, float x, float y, long time) {
        Pointer p = pointers.get(id);
        if (p == null || p.x == x && p.y == y) return;
        float dx = x - p.x, dy = y - p.y;
        p.x = x;
        p.y = y;
        p.moved = time;
        p.judged = false;
        if (!p.steers) return;
        camX += dx;
        camY += dy;
        float way = (float) Math.hypot(dx, dy);
        camAll += way;
        boolean button = false, walking = false;
        for (Pointer other : pointers.values()) {
            if (other == p) continue;
            if (other.kind == BUTTON) button = true;
            if (other.kind == WALK) walking = true;
        }
        if (button || p.kind == BUTTON) camHeld += way;   // «держать + камера» тоже считается
        if (walking) camWalk += way;
    }

    void up(int id, long time) {
        Pointer p = pointers.remove(id);
        if (p == null || p.steps.isEmpty()) return;
        Config.Item done = null;
        int step = 0;
        float best = Float.MAX_VALUE;
        for (int[] candidate : p.steps) {
            Config.Item i = cfg.items.get(candidate[0]);
            Config.Step s = i.steps.get(candidate[1]);
            boolean swipe = s.type == Config.Step.SWIPE;
            float off = dist(p.x, p.y, swipe ? s.x2 : s.x1, swipe ? s.y2 : s.y1);
            float allowed = swipe
                    ? Math.max(8, 0.3f * (float) Math.hypot((s.x2 - s.x1) * width, (s.y2 - s.y1) * height))
                    : hit;
            // короткое нажатие вместо зажатия не засчитывается
            if (s.type == Config.Step.HOLD && time - p.down < s.hold * 0.7f) continue;
            if (off <= allowed && off < best) {
                best = off;
                done = i;
                step = candidate[1];
            }
        }
        if (done == null) return;
        int next = step + 1;
        if (next >= done.steps.size()) {
            macros.add(done);
            next = 0;
        }
        progress.put(done, next);
    }

    void cancel() {
        cancels++;
        pointers.clear();
    }

    /** Забыть пальцы на экране (поворот): результаты остаются. */
    void release() { pointers.clear(); }

    /** Ходьба засчитывается, когда палец остановился: по пути он проходит и короткие точки. */
    void settle(long time) {
        boolean walking = false, button = false;
        for (Pointer p : pointers.values()) {
            if (p.kind == BUTTON) button = true;
            if (p.kind != WALK) continue;
            walking = true;
            if (p.judged || time - p.moved < 120) continue;
            p.judged = true;
            Config.Item i = p.walk;
            float dx = p.x - i.x * width, dy = p.y - i.y * height;
            float part = (float) Math.hypot(dx, dy) / (i.size * height);
            int k = ((int) Math.round(Math.atan2(dy, dx) / (Math.PI / 4)) + 8) % 8;
            float asFull = Math.abs(part - 1);
            float asQuiet = i.type.equals("walk") ? Math.abs(part - i.slow) : Float.MAX_VALUE;
            if (asQuiet < asFull && asQuiet < 0.08f) quiet[k] = true;
            else if (asFull < 0.1f) full[k] = true;
        }
        if (walking && button) walkWithButton = true;
    }

    private static int count(boolean[] flags) {
        int n = 0;
        for (boolean f : flags) if (f) n++;
        return n;
    }

    /** Только то, что в этой раскладке вообще можно проверить. */
    List<Check> checks() {
        int taps = 0, hits = 0, all = 0, ran = 0;
        boolean look = false, walk = false, joy = false;
        for (Config.Item i : cfg.items) {
            if (i.type.equals("tap")) {
                taps++;
                if (pressed.contains(i)) hits++;
            } else if (i.type.equals("macro")) {
                all++;
                if (macros.contains(i)) ran++;
            } else if (i.type.equals("look")) look = true;
            else if (i.type.equals("walk")) walk = true;
            else if (i.type.equals("joy")) joy = true;
        }
        List<Check> out = new ArrayList<>();
        if (taps > 0) out.add(new Check("Кнопки: " + hits + " из " + taps, hits == taps));
        if (all > 0) out.add(new Check("Макросы: " + ran + " из " + all, ran == all));
        if (walk || joy)
            out.add(new Check((walk ? "Ходьба" : "Стик") + ": направления " + count(full) + " из 8",
                    count(full) == 8));
        if (walk) out.add(new Check("Тихий шаг", count(quiet) > 0));
        if (look) out.add(new Check("Камера крутится", camAll > 60));
        if (look && (taps > 0 || all > 0))
            out.add(new Check("Камера при зажатой кнопке", camHeld > 80));
        if (look && (walk || joy)) out.add(new Check("Камера на ходу", camWalk > 80));
        if ((walk || joy) && taps > 0) out.add(new Check("Ходьба вместе с кнопкой", walkWithButton));
        out.add(new Check("Отменено системой касаний: " + cancels, cancels == 0));
        return out;
    }

    /** Ошибки самой раскладки на экране такого размера. near: минимум между кнопками, px. */
    static List<String> problems(Config cfg, int width, int height, float near) {
        List<String> out = new ArrayList<>();
        if (cfg.items.isEmpty()) {
            out.add("Раскладка пустая");
            return out;
        }
        Map<Integer, List<String>> keys = new LinkedHashMap<>();
        keys.computeIfAbsent(cfg.toggleKey, k -> new ArrayList<>()).add("вкл/выкл маппера");
        boolean look = false;
        List<Config.Item> taps = new ArrayList<>();
        for (Config.Item i : cfg.items) {
            if (i.type.equals("tap") || i.type.equals("macro")) {
                String what = i.type.equals("tap") ? "кнопка" : "макрос";
                if (i.key == 0) out.add("Не назначена клавиша: " + what);
                else keys.computeIfAbsent(i.key, k -> new ArrayList<>()).add(what);
                if (i.type.equals("tap")) taps.add(i);
                else if (i.steps.isEmpty())
                    out.add("Макрос " + Config.keyName(i.key) + " без шагов");
            } else if (i.type.equals("walk") || i.type.equals("joy")) {
                String what = i.type.equals("walk") ? "ходьба" : "стик";
                for (int d : i.dirs) keys.computeIfAbsent(d, k -> new ArrayList<>()).add(what);
                if (i.type.equals("walk"))
                    keys.computeIfAbsent(i.slowKey(), k -> new ArrayList<>()).add("тихий шаг");
                float r = i.size * height, x = i.x * width, y = i.y * height;
                if (x - r < 0 || x + r > width || y - r < 0 || y + r > height)
                    out.add((i.type.equals("walk") ? "Ходьба" : "Стик") + " выходит за край экрана");
            } else if (i.type.equals("look")) {
                look = true;
                if (i.x < 0.15f || i.x > 0.85f || i.y < 0.15f || i.y > 0.85f)
                    out.add("Обзор у края: камере мало места");
            }
        }
        if (!look) out.add("Нет «Обзора»: мышь не будет крутить камеру");
        for (Map.Entry<Integer, List<String>> e : keys.entrySet())
            if (e.getValue().size() > 1)
                out.add("Клавиша " + Config.keyName(e.getKey()) + " занята несколько раз: "
                        + String.join(", ", e.getValue()));
        for (int a = 0; a < taps.size(); a++)
            for (int b = a + 1; b < taps.size(); b++) {
                Config.Item one = taps.get(a), two = taps.get(b);
                if (Math.hypot((one.x - two.x) * width, (one.y - two.y) * height) < near)
                    out.add("Кнопки " + Config.keyName(one.key) + " и " + Config.keyName(two.key)
                            + " слишком близко");
            }
        return out;
    }
}
