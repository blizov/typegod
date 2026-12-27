package com.km.mapper;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.pm.ActivityInfo;
import android.graphics.*;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.*;
import android.widget.*;
import java.io.File;
import java.io.IOException;
import java.util.*;

/**
 * Тестовый полигон: раскладка на весь экран, вертикально и горизонтально, с проверками.
 * Только читает касания, которые приходят окну; баннера тут нет, как и во время игры.
 */
public class RangeActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final RangeLogic[] logic = new RangeLogic[2];       // 0 горизонтально, 1 вертикально
    private Config cfg = new Config();
    private String signature = "", preset;                      // preset: имя пробного или null
    private File presetFile;
    private Field field;
    private TextView list, warnings;
    private Button collapse, rotate;
    private LinearLayout details;
    private Dialog dialog;
    private int ticks;

    private static File layout(Context c) {
        return new File(c.getExternalFilesDir(null), "config.txt");
    }

    private static File backup(Context c) {
        return new File(c.getExternalFilesDir(null), "range-backup.txt");
    }

    /** Вернуть раскладку, которая была до пробного пресета. */
    static void restore(Context c) {
        File kept = backup(c);
        if (!kept.exists()) return;
        Config old = Config.load(kept);
        if (old != null) {
            Config now = Config.load(layout(c));
            if (now != null) {                  // состояние панели не откатываем
                old.paused = now.paused;
                old.pointer = now.pointer;
            }
            try {
                old.save(layout(c));
            } catch (IOException e) {
                return;                         // копия остаётся, попробуем в другой раз
            }
            OverlayService.reload();
        }
        kept.delete();
    }

    private boolean applyPreset() {
        Config next = Config.load(presetFile);
        Config now = Config.load(layout(this));
        if (next == null) return false;
        try {
            if (!backup(this).exists()) (now == null ? new Config() : now).save(backup(this));
            next.paused = now != null && now.paused;
            next.pointer = now == null || now.pointer;
            next.save(layout(this));
        } catch (IOException e) {
            return false;
        }
        OverlayService.reload();
        return true;
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        CrashLog.install(this);
        Glass.load(this);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        WindowManager.LayoutParams attributes = getWindow().getAttributes();
        attributes.layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        getWindow().setAttributes(attributes);
        getWindow().setDecorFitsSystemWindows(false);   // координаты окна = координаты экрана

        field = new Field(this);
        FrameLayout root = new FrameLayout(this);
        root.addView(field);
        root.addView(panel(), new FrameLayout.LayoutParams(-2, -2,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL));
        setContentView(root);
    }

    private View panel() {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        int pad = Glass.dp(this, 8);
        box.setPadding(pad, pad, pad, pad);
        Glass.Panel panel = new Glass.Panel(this, box, 22);

        LinearLayout bar = new LinearLayout(this);
        rotate = button(bar, panel, "⟳ Повернуть", 98, () -> setRequestedOrientation(
                field.getWidth() > field.getHeight()
                        ? ActivityInfo.SCREEN_ORIENTATION_SENSOR_PORTRAIT
                        : ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE));
        button(bar, panel, "Пресет", 64, this::choosePreset);
        button(bar, panel, "Сброс", 56, this::reset);
        collapse = button(bar, panel, "▴", 36, () -> {
            boolean show = details.getVisibility() != View.VISIBLE;
            details.setVisibility(show ? View.VISIBLE : View.GONE);
            collapse.setText(show ? "▴" : "▾");
        });
        button(bar, panel, "✕", 36, this::finish);
        box.addView(bar);

        details = new LinearLayout(this);
        details.setOrientation(LinearLayout.VERTICAL);
        list = label(12);
        warnings = label(11);
        warnings.setTextColor(0xFFFFD23F);
        details.addView(list);
        details.addView(warnings);
        box.addView(details, new LinearLayout.LayoutParams(Glass.dp(this, 305), -2));

        FrameLayout margin = new FrameLayout(this);
        margin.setPadding(pad, pad, pad, pad);
        margin.addView(panel);
        return margin;
    }

    private TextView label(int size) {
        TextView t = new TextView(this);
        t.setTextSize(size);
        t.setTextColor(Color.WHITE);
        t.setPadding(Glass.dp(this, 6), Glass.dp(this, 6), Glass.dp(this, 6), 0);
        return t;
    }

    private Button button(LinearLayout row, Glass.Panel panel, String text, int width, Runnable action) {
        Button b = new Button(this);
        b.setText(text);
        b.setTextSize(12);
        b.setFocusable(false);              // клавиши не должны нажимать кнопки полигона
        Glass.styleLite(b);
        Glass.lens(b, panel.backdrop, 18, 0, 0x22FFFFFF, 10, 18);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(v -> action.run());
        LinearLayout.LayoutParams p =
                new LinearLayout.LayoutParams(Glass.dp(this, width), Glass.dp(this, 38));
        p.leftMargin = Glass.dp(this, 3);
        row.addView(b, p);
        return b;
    }

    private void choosePreset() {
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        List<Object[]> options = new ArrayList<>();
        options.add(new Object[]{null, "Текущая раскладка"});
        for (Profiles.Profile p : new Profiles(new File(getExternalFilesDir(null), "profiles")).list())
            options.add(new Object[]{p.file, p.name});
        for (Object[] option : options) {
            Button b = new Button(this);
            b.setText((String) option[1]);
            Glass.style(b, 0x22FFFFFF);
            b.setOnClickListener(v -> {
                dialog.dismiss();
                use((File) option[0], (String) option[1]);
            });
            LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, Glass.dp(this, 44));
            p.topMargin = Glass.dp(this, 6);
            body.addView(b, p);
        }
        dialog = Glass.dialog(this, "Что проверяем", body, "Отмена", null, null);
        dialog.show();
    }

    private void use(File file, String name) {
        restore(this);
        presetFile = file;
        preset = file == null ? null : name;
        if (file != null) {
            Config c = Config.load(file);
            if (c != null && !Subscription.active(this) && c.macros() > Subscription.FREE_MACROS)
                toast("В пресете больше " + Subscription.FREE_MACROS + " макросов: нужна подписка");
            else if (applyPreset()) {
                signature = "";
                refresh();
                return;
            } else toast("Пресет не открылся");
            presetFile = null;
            preset = null;
        }
        signature = "";
        refresh();
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    /** Перечитать раскладку: её могли поменять через ✎ поверх полигона. */
    private void reload() {
        Config fresh = Config.load(layout(this));
        if (fresh == null) fresh = new Config();
        StringBuilder s = new StringBuilder().append(fresh.toggleKey);
        for (Config.Item i : fresh.items) {
            s.append(';').append(i.type).append(i.x).append(',').append(i.y).append(',')
                    .append(i.size).append(',').append(i.key).append(',').append(i.mode).append(',')
                    .append(i.slow).append(Arrays.toString(i.dirs));
            for (Config.Step step : i.steps)
                s.append('/').append(step.type).append(',').append(step.x1).append(',')
                        .append(step.y1).append(',').append(step.x2).append(',').append(step.y2)
                        .append(',').append(step.hold);
        }
        if (s.toString().equals(signature)) return;
        signature = s.toString();
        cfg = fresh;
        reset();
    }

    private void reset() {
        logic[0] = new RangeLogic(cfg);
        logic[1] = new RangeLogic(cfg);
        field.trails.clear();
        field.size();
    }

    private void refresh() {
        reload();
        RangeLogic now = field.current();
        if (now == null) return;
        boolean wide = field.getWidth() > field.getHeight();
        rotate.setText(wide ? "⟳ Вертикально" : "⟳ Гориз.");

        String state = ServerRunner.state();
        String mapper = state == null ? "панель выключена: включите на главной"
                : state.startsWith("1") ? "работает" : "остановлен: нажмите ▶ Старт";
        StringBuilder text = new StringBuilder("Маппер ").append(mapper)
                .append("\nПроверяем: ").append(preset == null ? "текущую раскладку"
                        : "«" + preset + "» (правки ✎ не сохранятся)");
        RangeLogic other = logic[wide ? 1 : 0];
        text.append('\n').append(wide ? "ГОРИЗОНТАЛЬНО" : "ВЕРТИКАЛЬНО")
                .append(' ').append(score(now)).append("   ·   ")
                .append(wide ? "вертикально " : "горизонтально ").append(score(other));
        for (RangeLogic.Check c : now.checks())
            text.append('\n').append(c.ok ? "✅ " : "⬜ ").append(c.text);
        setText(list, text.toString());

        StringBuilder bad = new StringBuilder();
        for (String line : RangeLogic.problems(cfg, field.getWidth(), field.getHeight(),
                Glass.dp(this, 32)))
            bad.append(bad.length() == 0 ? "" : "\n").append("⚠ ").append(line);
        setText(warnings, bad.toString());
    }

    private static String score(RangeLogic logic) {
        int ok = 0;
        List<RangeLogic.Check> all = logic.checks();
        for (RangeLogic.Check c : all) if (c.ok) ok++;
        return ok + "/" + all.size();
    }

    private static void setText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private final Runnable tick = new Runnable() {
        @Override public void run() {
            RangeLogic now = field.current();
            if (now != null) now.settle(SystemClock.uptimeMillis());
            if (ticks++ % 4 == 0) refresh();
            field.invalidate();
            handler.postDelayed(this, 80);
        }
    };

    /** Все пальцы видны здесь, даже те, что попали на панель полигона. */
    @Override
    public boolean dispatchTouchEvent(MotionEvent e) {
        RangeLogic now = field.current();
        if (now != null) {
            int[] origin = new int[2];
            field.getLocationOnScreen(origin);
            long time = e.getEventTime();
            int action = e.getActionMasked(), index = e.getActionIndex();
            switch (action) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_POINTER_DOWN:
                    now.down(e.getPointerId(index), e.getRawX(index) - origin[0],
                            e.getRawY(index) - origin[1], time);
                    field.trail(e.getPointerId(index), e.getRawX(index) - origin[0],
                            e.getRawY(index) - origin[1], true);
                    break;
                case MotionEvent.ACTION_MOVE:
                    for (int k = 0; k < e.getPointerCount(); k++) {
                        float x = e.getRawX(k) - origin[0], y = e.getRawY(k) - origin[1];
                        now.move(e.getPointerId(k), x, y, time);
                        field.trail(e.getPointerId(k), x, y, false);
                    }
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_POINTER_UP:
                    now.up(e.getPointerId(index), time);
                    field.trails.remove(e.getPointerId(index));
                    break;
                case MotionEvent.ACTION_CANCEL:
                    now.cancel();
                    field.trails.clear();
                    break;
                default:
                    break;
            }
            field.invalidate();
        }
        return super.dispatchTouchEvent(e);
    }

    @Override
    protected void onStart() {
        super.onStart();
        if (presetFile != null && !applyPreset()) {
            presetFile = null;
            preset = null;
        }
    }

    @Override protected void onResume() { super.onResume(); handler.post(tick); }

    @Override protected void onPause() { handler.removeCallbacks(tick); super.onPause(); }

    @Override
    protected void onStop() {
        if (!isChangingConfigurations()) restore(this);     // в игру уходит своя раскладка
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        if (dialog != null) dialog.dismiss();
        super.onDestroy();
    }

    @Override
    public void onWindowFocusChanged(boolean focused) {
        super.onWindowFocusChanged(focused);
        if (!focused) return;
        WindowInsetsController insets = getWindow().getInsetsController();
        if (insets == null) return;
        insets.setSystemBarsBehavior(
                WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
        insets.hide(WindowInsets.Type.systemBars());
    }

    /** Мишени, следы пальцев и сетка, которая едет вместе с камерой. */
    private class Field extends View {
        final Map<Integer, ArrayDeque<float[]>> trails = new HashMap<>();
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final float u;

        Field(Context c) {
            super(c);
            u = c.getResources().getDisplayMetrics().density;
        }

        RangeLogic current() {
            return getWidth() == 0 ? null : logic[getWidth() > getHeight() ? 0 : 1];
        }

        void size() {
            RangeLogic now = current();
            if (now == null) return;
            now.width = getWidth();
            now.height = getHeight();
            now.hit = 28 * u;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            for (RangeLogic l : logic) if (l != null) l.release();
            trails.clear();
            size();
        }

        void trail(int id, float x, float y, boolean fresh) {
            ArrayDeque<float[]> t = fresh ? null : trails.get(id);
            if (t == null) trails.put(id, t = new ArrayDeque<>());
            t.add(new float[]{x, y});
            if (t.size() > 40) t.poll();
        }

        private void circle(Canvas c, float x, float y, float r, int fill, int stroke) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            c.drawCircle(x, y, r, p);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(2 * u);
            p.setColor(stroke);
            c.drawCircle(x, y, r, p);
        }

        private void name(Canvas c, String text, float x, float y, int size) {
            p.setStyle(Paint.Style.FILL);
            p.setColor(Color.WHITE);
            p.setTextSize(size * u);
            p.setTextAlign(Paint.Align.CENTER);
            c.drawText(text, x, y + size * u * 0.35f, p);
        }

        @Override protected void onDraw(Canvas c) {
            c.drawColor(Glass.bg());
            RangeLogic now = current();
            if (now == null) return;
            int w = getWidth(), h = getHeight();

            // «мир за камерой»: сетка и ориентиры сдвигаются так же, как повернулась бы камера
            float cell = 90 * u;
            float ox = ((-now.camX % cell) + cell) % cell, oy = ((-now.camY % cell) + cell) % cell;
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(u);
            p.setColor(0x33FFFFFF);
            for (float x = ox; x < w; x += cell) c.drawLine(x, 0, x, h, p);
            for (float y = oy; y < h; y += cell) c.drawLine(0, y, w, y, p);
            p.setStrokeWidth(2 * u);
            p.setColor(Glass.accent());
            c.drawLine(w / 2f - 10 * u, h / 2f, w / 2f + 10 * u, h / 2f, p);
            c.drawLine(w / 2f, h / 2f - 10 * u, w / 2f, h / 2f + 10 * u, p);

            int done = 0xAA2E9E5B, idle = 0x55808090;
            for (Config.Item i : cfg.items) {
                float x = i.x * w, y = i.y * h;
                if (i.type.equals("walk") || i.type.equals("joy")) {
                    float r = i.size * h;
                    circle(c, x, y, r, 0x22FFFFFF, Color.WHITE);
                    boolean walk = i.type.equals("walk");
                    if (walk) circle(c, x, y, r * i.slow, 0, 0x99FFD23F);
                    for (int k = 0; k < 8; k++) {
                        float ux = (float) Math.cos(k * Math.PI / 4), uy = (float) Math.sin(k * Math.PI / 4);
                        circle(c, x + ux * r, y + uy * r, 7 * u, now.full[k] ? done : 0xFF303040, Color.WHITE);
                        if (walk) circle(c, x + ux * r * i.slow, y + uy * r * i.slow, 4 * u,
                                now.quiet[k] ? done : 0xFF303040, 0xFFFFD23F);
                    }
                    name(c, walk ? "Ход" : "Стик", x, y, 13);
                } else if (i.type.equals("look")) {
                    circle(c, x, y, 22 * u, 0x222090FF, 0xFF66B2FF);
                    name(c, "Обзор", x, y - 32 * u, 12);
                } else if (i.type.equals("tap")) {
                    boolean down = false;
                    for (RangeLogic.Pointer q : now.pointers.values())
                        if (q.kind == RangeLogic.BUTTON
                                && Math.hypot(q.startX - x, q.startY - y) <= now.hit) down = true;
                    circle(c, x, y, (down ? 30 : 23) * u,
                            down ? Glass.accent() : now.pressed.contains(i) ? done : idle, Color.WHITE);
                    name(c, Config.keyName(i.key), x, y, 13);
                } else if (i.type.equals("macro")) {
                    for (int n = 0; n < i.steps.size(); n++) {
                        Config.Step s = i.steps.get(n);
                        float x1 = s.x1 * w, y1 = s.y1 * h, x2 = s.x2 * w, y2 = s.y2 * h;
                        int fill = now.macros.contains(i) ? done : idle;
                        if (s.type == Config.Step.SWIPE) {
                            p.setStyle(Paint.Style.STROKE);
                            p.setStrokeWidth(3 * u);
                            p.setColor(0x99FF6666);
                            c.drawLine(x1, y1, x2, y2, p);
                            circle(c, x2, y2, 12 * u, fill, 0xFFFF6666);
                            name(c, Config.keyName(i.key), x2, y2, 11);
                        }
                        circle(c, x1, y1, 14 * u, fill, 0xFF66FF99);
                        if (s.type != Config.Step.SWIPE) name(c, "М " + Config.keyName(i.key), x1, y1, 11);
                    }
                }
            }

            for (Map.Entry<Integer, ArrayDeque<float[]>> e : trails.entrySet()) {
                float[] last = null;
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(3 * u);
                p.setColor(Glass.accent());
                for (float[] point : e.getValue()) {
                    if (last != null) c.drawLine(last[0], last[1], point[0], point[1], p);
                    last = point;
                }
                // палец обзора может уезжать за край: метка остаётся на границе
                if (last != null) circle(c, Math.max(0, Math.min(last[0], w)),
                        Math.max(0, Math.min(last[1], h)), 16 * u, 0x66FFFFFF, Glass.accent());
            }
        }
    }
}
