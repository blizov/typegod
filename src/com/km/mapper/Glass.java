package com.km.mapper;

import android.content.Context;
import android.graphics.*;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.widget.TextView;
import android.widget.ScrollView;
import android.widget.FrameLayout;
import android.view.Window;
import android.view.ViewOutlineProvider;
import android.view.ViewGroup;
import android.view.Gravity;
import android.graphics.drawable.ColorDrawable;
import android.app.Dialog;
import android.view.Choreographer;
import android.view.ViewTreeObserver;
import com.qmdeve.liquidglass.Config;
import com.qmdeve.liquidglass.impl.Impl;
import com.qmdeve.liquidglass.impl.LiquidGlassimpl;
import android.view.MotionEvent;
import android.view.View;
import android.widget.Button;
import android.widget.LinearLayout;

/**
 * Стиль liquid glass: преломление и дисперсия из QmDeve/AndroidLiquidGlassView (MIT),
 * нажатие (пружина, растяжение, свечение) повторяет LiquidGlassView и LiquidTracker оттуда же.
 */
final class Glass {
    // ---------- выбор дизайна ----------

    static final int GLASS = 0, MATERIAL = 1, ONEUI = 2;
    static final String[] THEMES = {"Liquid Glass", "Material 3 Expressive", "One UI"};
    static int theme = MATERIAL;

    static void load(Context c) {
        theme = c.getSharedPreferences("ui", Context.MODE_PRIVATE).getInt("theme", MATERIAL);
        theme = MATERIAL;
    }

    static void choose(Context c, int value) {
        theme = value;
        c.getSharedPreferences("ui", Context.MODE_PRIVATE).edit().putInt("theme", value).apply();
    }

    /** Material 3 и One UI рисуются плоскими цветами, без линз. Оба в тёмном варианте. */
    static boolean flat() { return theme != GLASS; }

    private static int pick(int glass, int material, int oneui) {
        return theme == MATERIAL ? material : theme == ONEUI ? oneui : glass;
    }

    static int bg()        { return pick(0xFF0B1026, 0xFF141218, 0xFF000000); }
    static int surface()   { return pick(0x80060A1E, 0xFF211F26, 0xFF17171A); }
    static int control()   { return pick(0x22FFFFFF, 0xFF4A4458, 0xFF2D2D31); }
    static int accent()    { return pick(0xFF80E8FF, 0xFFD0BCFF, 0xFF3E91FF); }
    static int onAccent()  { return pick(0xFF06202A, 0xFF381E72, 0xFFFFFFFF); }
    private static int outline() { return pick(0x66FFFFFF, 0xFF49454F, 0xFF2E2E33); }
    private static float cardRadius() { return theme == MATERIAL ? 28 : 26; }

    /** Плоская заливка со скруглением; радиус можно менять на ходу. */
    static final class Flat extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF b = new RectF();
        private final float line;
        float radius;
        int fill, stroke;

        Flat(float radius, int fill, int stroke, float line) {
            this.radius = radius;
            this.fill = fill;
            this.stroke = stroke;
            this.line = line;
        }

        private float corner(float w, float h) { return Math.min(radius, Math.min(w, h) / 2); }

        @Override public void draw(Canvas c) {
            b.set(getBounds());
            float r = corner(b.width(), b.height());
            p.setStyle(Paint.Style.FILL);
            p.setColor(fill);
            if (fill != 0) c.drawRoundRect(b, r, r, p);
            if (stroke == 0) return;
            b.inset(line / 2, line / 2);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(line);
            p.setColor(stroke);
            c.drawRoundRect(b, r, r, p);
        }
        @Override public void getOutline(Outline o) {
            Rect r = getBounds();
            o.setRoundRect(r, corner(r.width(), r.height()));
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    }

    /** Главная кнопка экрана. В стекле все кнопки равны. */
    static void primary(Button b) {
        if (flat()) paint(b, accent(), onAccent());
    }

    /** Выбранная вкладка или вариант. */
    static void selected(Button b, boolean on) {
        if (flat()) paint(b, on ? accent() : control(), on ? onAccent() : Color.WHITE);
        else b.setAlpha(on ? 1 : 0.5f);
    }

    static void paint(Button b, int fill, int text) {
        if (!(b.getBackground() instanceof Flat)) return;
        ((Flat) b.getBackground()).fill = fill;
        b.setTextColor(text);
        b.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(text));
        b.invalidate();
    }

    static int dp(Context c, float v) {
        return Math.round(v * c.getResources().getDisplayMetrics().density);
    }

    /** Полупрозрачное стекло с бликом и светящейся кромкой. radius < 0 — круг. */
    static Drawable drawable(Context c, float radius, int tint) {
        if (!flat()) return drawable(c, radius, tint, true);
        // едва заметный стеклянный оттенок на плоском фоне не виден: берём цвет кнопки
        int fill = Color.alpha(tint) < 0x60 ? control() : tint;
        return new Flat(radius < 0 ? 10000 : dp(c, radius), fill, outline(), dp(c, 1));
    }

    private static Drawable drawable(Context c, float radius, int tint, boolean shine) {
        final float r = radius < 0 ? 10000 : dp(c, radius), line = dp(c, 1);
        return new Drawable() {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            private final RectF b = new RectF();
            private Shader sheen, rim;          // создаются один раз на размер

            @Override protected void onBoundsChange(Rect bounds) {
                b.set(bounds);
                b.inset(line, line);
                sheen = new LinearGradient(0, b.top, 0, b.bottom,
                        new int[]{0x44FFFFFF, 0x08FFFFFF, 0x00FFFFFF, 0x1AFFFFFF},
                        new float[]{0, 0.45f, 0.7f, 1}, Shader.TileMode.CLAMP);
                rim = new LinearGradient(b.left, b.top, b.right, b.bottom,
                        new int[]{0xCCFFFFFF, 0x6680E8FF, 0x11FFFFFF, 0x66FF8AD0, 0xAAFFFFFF},
                        new float[]{0, 0.25f, 0.5f, 0.75f, 1}, Shader.TileMode.CLAMP);
            }

            @Override public void draw(Canvas canvas) {
                if (b.width() <= 0 || b.height() <= 0) return;
                float rr = Math.min(r, Math.min(b.width(), b.height()) / 2);
                p.setStyle(Paint.Style.FILL);
                p.setShader(null);
                p.setColor(tint);
                canvas.drawRoundRect(b, rr, rr, p);
                p.setColor(Color.WHITE);
                if (shine) {
                    p.setShader(sheen);
                    canvas.drawRoundRect(b, rr, rr, p);
                }
                p.setStyle(Paint.Style.STROKE);
                p.setStrokeWidth(line);
                p.setShader(rim);
                canvas.drawRoundRect(b, rr, rr, p);
            }
            @Override public void getOutline(Outline o) {      // по нему обрезается свечение
                o.setRoundRect(getBounds(), Math.min(r, getBounds().height() / 2f));
            }
            @Override public void setAlpha(int a) { p.setAlpha(a); }
            @Override public void setColorFilter(ColorFilter f) { p.setColorFilter(f); }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };
    }

    static void style(Button b, int tint) {
        if (flat()) flatButton(b);
        else setup(b, drawable(b.getContext(), 18, tint));
    }

    /** Простой фон без преломления: (основа, поверх которой ставится линза). */
    static void styleLite(Button b) {
        if (flat()) {
            flatButton(b);
            return;
        }
        Context c = b.getContext();
        GradientDrawable d = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{0x55FFFFFF, 0x26FFFFFF});
        d.setCornerRadius(dp(c, 12));
        d.setStroke(dp(c, 1), 0x66FFFFFF);
        setup(b, d);
    }

    /**
     * Material 3 Expressive: пилюля, при нажатии пружинно меняет форму на прямоугольник.
     * One UI: мягкий прямоугольник, при нажатии чуть проседает.
     */
    private static void flatButton(Button b) {
        Context c = b.getContext();
        boolean material = theme == MATERIAL;
        Flat background = new Flat(dp(c, material ? 100 : 18), control(), 0, 0);
        setup(b, background);
        b.setForeground(null);
        b.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        b.setOnTouchListener(new Morph(b, background, material));
    }

    private static final class Morph implements View.OnTouchListener, Choreographer.FrameCallback {
        private final View view;
        private final Flat shape;
        private final boolean material;
        private float value, speed, target;     // 0 — отпущена, 1 — нажата
        private long last;
        private boolean running;

        Morph(View view, Flat shape, boolean material) {
            this.view = view;
            this.shape = shape;
            this.material = material;
        }

        @Override public boolean onTouch(View v, MotionEvent e) {
            int action = e.getActionMasked();
            target = action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL ? 0 : 1;
            if (!running) {
                running = true;
                last = 0;
                Choreographer.getInstance().postFrameCallback(this);
            }
            return false;
        }

        @Override public void doFrame(long nanos) {
            float dt = last == 0 ? 1 / 60f : Math.min(1 / 30f, (nanos - last) / 1e9f);
            last = nanos;
            // у Material пружина с отскоком, у One UI без него
            float stiffness = material ? 500 : 320;
            float damping = (material ? 0.55f : 1f) * 2 * (float) Math.sqrt(stiffness);
            speed += (stiffness * (target - value) - damping * speed) * dt;
            value += speed * dt;
            boolean done = !view.isAttachedToWindow()
                    || Math.abs(value - target) < 0.005f && Math.abs(speed) < 0.05f;
            if (done) {
                value = target;
                speed = 0;
                running = false;
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
            float scale = 1 - value * (material ? 0.02f : 0.05f);
            view.setScaleX(scale);
            view.setScaleY(scale);
            if (material) {
                float round = view.getHeight() / 2f, square = dp(view.getContext(), 10);
                shape.radius = Math.max(square / 2, round + (square - round) * value);
                view.invalidateOutline();
                view.invalidate();
            }
        }
    }

    private static void setup(Button b, Drawable background) {
        Context c = b.getContext();
        b.setBackground(background);
        b.setTextColor(Color.WHITE);
        b.setAllCaps(false);
        b.setStateListAnimator(null);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        Press press = new Press(b);
        b.setForeground(press.glow);
        b.setClipToOutline(true);
        b.setOnTouchListener(press);
    }

    /** Отклик на касание: пружина, растяжение вслед за пальцем и свечение под ним. */
    private static final class Press implements View.OnTouchListener, Choreographer.FrameCallback {
        private static final float STIFFNESS = 180, DAMPING = 2 * 0.35f * (float) Math.sqrt(180);
        private final View view;
        private float toX = 1, toY = 1, speedX, speedY, lastX, lastY, glowX, glowY;
        private long lastEvent, lastFrame;
        private boolean running, touching;

        final Drawable glow = new Drawable() {
            private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            @Override public void draw(Canvas canvas) {
                if (!touching) return;
                Rect b = getBounds();
                p.setShader(new RadialGradient(glowX, glowY,
                        Math.max(1, Math.max(b.width(), b.height()) * 0.8f),
                        0x3CFFFFFF, 0x00FFFFFF, Shader.TileMode.CLAMP));
                canvas.drawRect(b, p);
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(ColorFilter f) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        };

        Press(View view) { this.view = view; }

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            int action = e.getActionMasked();
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                touching = false;
                toX = toY = 1;
            } else {
                touching = true;
                glowX = e.getX();
                glowY = e.getY();
                toX = toY = 1.02f;
                long dt = e.getEventTime() - lastEvent;
                if (action == MotionEvent.ACTION_MOVE && dt > 0) {
                    float vx = Math.abs(e.getRawX() - lastX) / dt, vy = Math.abs(e.getRawY() - lastY) / dt;
                    // тянется вдоль движения и поджимается поперёк
                    float along = Math.max(vx, vy) * 0.25f;
                    toX = clamp(1.02f + (vx > vy ? along : -along / 2));
                    toY = clamp(1.02f + (vx > vy ? -along / 2 : along));
                }
                lastEvent = e.getEventTime();
                lastX = e.getRawX();
                lastY = e.getRawY();
            }
            view.invalidate();
            if (!running) {
                running = true;
                lastFrame = 0;
                Choreographer.getInstance().postFrameCallback(this);
            }
            return false;
        }

        private static float clamp(float v) { return Math.max(0.85f, Math.min(v, 1.15f)); }

        @Override
        public void doFrame(long nanos) {
            float dt = lastFrame == 0 ? 1 / 60f : Math.min(1 / 30f, (nanos - lastFrame) / 1e9f);
            lastFrame = nanos;
            float x = view.getScaleX(), y = view.getScaleY();
            speedX += (STIFFNESS * (toX - x) - DAMPING * speedX) * dt;
            speedY += (STIFFNESS * (toY - y) - DAMPING * speedY) * dt;
            x += speedX * dt;
            y += speedY * dt;
            boolean done = !view.isAttachedToWindow() || !touching
                    && Math.abs(x - 1) < 0.002f && Math.abs(y - 1) < 0.002f
                    && Math.abs(speedX) < 0.02f && Math.abs(speedY) < 0.02f;
            if (done) {
                x = y = 1;
                speedX = speedY = 0;
                running = false;
            } else {
                Choreographer.getInstance().postFrameCallback(this);
            }
            view.setScaleX(x);
            view.setScaleY(y);
        }
    }

    private static Impl createImpl(View host, View backdrop, Config config) {
        if (Build.VERSION.SDK_INT < 33) return null;
        try {
            return new LiquidGlassimpl(host, backdrop, config);
        } catch (RuntimeException e) {          // шейдер не собрался: остаётся простое стекло
            android.util.Log.e("TypeGod", "shader", e);
            return null;
        }
    }

    /**
     * Делает фон view линзой, которая преломляет backdrop (отдельный view под всем экраном
     * того же окна). Работает на Android 13+, на старых остаётся простое стекло.
     * Чужое приложение под плавающим окном так не преломить: его пиксели недоступны.
     */
    static void lens(View host, View backdrop, float radius, float blur, int tint,
                     float height, float offset) {
        Context c = host.getContext();
        if (flat()) {
            if (host instanceof Button) return;          // кнопку уже оформил style()
            boolean card = host instanceof Card;
            host.setBackground(new Flat(dp(c, card ? cardRadius() : radius),
                    card ? surface() : control(), 0, 0));
            host.setClipToOutline(true);
            return;
        }
        Drawable surface = drawable(c, radius, tint);
        Config config = new Config();
        config.configure(new Config.Overrides().noFilter()     // настройки LiquidGlassView
                .dispersion(0.5f)
                .blurRadius(blur <= 0 ? 0.01f : dp(c, blur))
                .refractionHeight(dp(c, height))
                .refractionOffset(-dp(c, offset)));
        final Impl impl = createImpl(host, backdrop, config);
        final float corner = dp(c, radius);

        host.setBackground(new Drawable() {
            @Override public void draw(Canvas canvas) {
                if (impl != null) impl.draw(canvas);
                surface.setBounds(getBounds());
                surface.draw(canvas);
            }
            @Override public void getOutline(Outline o) {
                o.setRoundRect(getBounds(), Math.min(corner, getBounds().height() / 2f));
            }
            @Override public void setAlpha(int a) { }
            @Override public void setColorFilter(ColorFilter f) { }
            @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
        });
        host.setClipToOutline(true);
        if (impl == null) return;

        host.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (r - l == config.WIDTH && b - t == config.HEIGHT) return;
            config.WIDTH = r - l;
            config.HEIGHT = b - t;
            config.CORNER_RADIUS_PX = Math.min(corner, (b - t) / 2f);
            impl.onSizeChanged(r - l, b - t);
        });
        // перед каждым кадром заново снимаем кусок фона под стеклом: прокрутка, растяжение
        ViewTreeObserver.OnPreDrawListener follow = () -> {
            if (host.isShown() && config.WIDTH > 0) impl.onPreDraw();
            return true;
        };
        host.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                v.getViewTreeObserver().addOnPreDrawListener(follow);
            }
            @Override public void onViewDetachedFromWindow(View v) {
                v.getViewTreeObserver().removeOnPreDrawListener(follow);
            }
        });
        if (host.isAttachedToWindow()) host.getViewTreeObserver().addOnPreDrawListener(follow);
    }

    /** Цветной фон главного экрана, который преломляют карточки. */
    static final class Wallpaper extends Drawable {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        @Override public void draw(Canvas canvas) {
            float w = getBounds().width(), h = getBounds().height();
            if (flat()) {
                canvas.drawColor(bg());
                return;
            }
            canvas.drawColor(0xFF0B1026);
            blob(canvas, w * 0.1f, h * 0.12f, w * 0.75f, 0xFF4F7CFF);
            blob(canvas, w * 0.95f, h * 0.35f, w * 0.65f, 0xFFFF4FA3);
            blob(canvas, w * 0.2f, h * 0.7f, w * 0.7f, 0xFF21D4C2);
            blob(canvas, w * 0.85f, h * 0.95f, w * 0.6f, 0xFFFFA63D);
            // чёткие края нужны, чтобы преломление стекла было видно
            p.setShader(null);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(w * 0.035f);
            p.setColor(0x66FFFFFF);
            canvas.drawCircle(w * 0.82f, h * 0.16f, w * 0.2f, p);
            canvas.drawCircle(w * 0.08f, h * 0.5f, w * 0.26f, p);
            canvas.drawCircle(w * 0.75f, h * 0.78f, w * 0.3f, p);
            p.setColor(0x558FF5FF);
            for (int i = -2; i < 9; i++)
                canvas.drawLine(0, h * i * 0.14f, w, h * i * 0.14f + w * 0.6f, p);
            p.setStyle(Paint.Style.FILL);
        }
        private void blob(Canvas c, float x, float y, float r, int color) {
            p.setShader(new RadialGradient(x, y, r, color, color & 0x00FFFFFF, Shader.TileMode.CLAMP));
            c.drawCircle(x, y, r, p);
        }
        @Override public void setAlpha(int a) { }
        @Override public void setColorFilter(ColorFilter f) { }
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
    }

    /**
     * Стеклянная панель для плавающих окон и диалогов: свой цветной фон (backdrop), который
     * преломляют кнопки внутри, поверх него содержимое и кромка. Размер задаёт содержимое.
     */
    static final class Panel extends FrameLayout {
        final View backdrop;
        private final View content;

        Panel(Context c, View content, float radius) {
            super(c);
            this.content = content;
            backdrop = new View(c);
            if (flat()) backdrop.setBackgroundColor(surface());
            else backdrop.setBackground(new Wallpaper());
            content.setBackgroundColor(flat() ? 0 : surface());   // притемнение, чтобы читался текст
            addView(backdrop);
            addView(content, new LayoutParams(-2, -2));
            final float corner = dp(c, flat() ? cardRadius() : radius);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    o.setRoundRect(0, 0, v.getWidth(), v.getHeight(),
                            Math.min(corner, v.getHeight() / 2f));
                }
            });
            setClipToOutline(true);
            setForeground(flat() ? new Flat(corner, 0, outline(), dp(c, 1))
                    : drawable(c, radius, 0, false));
        }

        @Override
        protected void onMeasure(int width, int height) {
            content.measure(MeasureSpec.getMode(width) == MeasureSpec.EXACTLY ? width
                            : getChildMeasureSpec(width, 0, -2),
                    getChildMeasureSpec(height, 0, -2));
            int w = content.getMeasuredWidth(), h = content.getMeasuredHeight();
            backdrop.measure(MeasureSpec.makeMeasureSpec(w, MeasureSpec.EXACTLY),
                    MeasureSpec.makeMeasureSpec(h, MeasureSpec.EXACTLY));
            setMeasuredDimension(w, h);
        }
    }

    /** Надпись на стекле для всплывающих сообщений. */
    static TextView message(Context c, String text) {
        TextView t = new TextView(c);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(14);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(c, 20), dp(c, 12), dp(c, 20), dp(c, 12));
        return t;
    }

    /**
     * Окно в стиле приложения вместо системного AlertDialog. no == null: одна кнопка.
     * body может быть null.
     */
    static Dialog dialog(Context c, String title, View body, String yes, Runnable onYes, String no) {
        Dialog dialog = new Dialog(c);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 20), dp(c, 18), dp(c, 20), dp(c, 16));
        Panel panel = new Panel(c, box, 28);
        if (title != null) {
            TextView head = message(c, title);
            head.setTextSize(19);
            head.setGravity(Gravity.START);
            head.setPadding(0, 0, 0, dp(c, 10));
            box.addView(head);
        }
        if (body != null) {
            final int limit = c.getResources().getDisplayMetrics().heightPixels * 55 / 100;
            ScrollView scroll = new ScrollView(c) {
                @Override protected void onMeasure(int w, int h) {
                    super.onMeasure(w, MeasureSpec.makeMeasureSpec(limit, MeasureSpec.AT_MOST));
                }
            };
            scroll.addView(body);
            box.addView(scroll, new LinearLayout.LayoutParams(-1, -2));
        }
        LinearLayout buttons = new LinearLayout(c);
        buttons.setPadding(0, dp(c, 14), 0, 0);
        if (no != null) dialogButton(buttons, panel.backdrop, no, dialog, null);
        primary(dialogButton(buttons, panel.backdrop, yes, dialog, onYes));
        box.addView(buttons, new LinearLayout.LayoutParams(-1, -2));

        int width = Math.min(c.getResources().getDisplayMetrics().widthPixels - dp(c, 32), dp(c, 420));
        dialog.setContentView(panel, new ViewGroup.LayoutParams(width, -2));
        Window window = dialog.getWindow();
        window.setBackgroundDrawable(new ColorDrawable(0));
        window.setLayout(width, -2);
        return dialog;
    }

    private static Button dialogButton(LinearLayout row, View backdrop, String text,
                                     Dialog dialog, Runnable action) {
        Context c = row.getContext();
        Button b = new Button(c);
        b.setText(text);
        style(b, 0x22FFFFFF);
        lens(b, backdrop, 22, 0, 0x22FFFFFF, 12, 22);
        b.setOnClickListener(v -> {
            dialog.dismiss();
            if (action != null) action.run();
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, dp(c, 44), 1);
        p.setMargins(dp(c, 4), 0, dp(c, 4), 0);
        row.addView(b, p);
        return b;
    }

    /** Карточка-линза: чуть размыта и притемнена, чтобы читался текст. */
    static final class Card extends LinearLayout {
        Card(Context c, View backdrop) {
            super(c);
            setOrientation(VERTICAL);
            setPadding(dp(c, 16), dp(c, 14), dp(c, 16), dp(c, 14));
            lens(this, backdrop, 32, 3, 0x40000820, 20, 50);
        }
    }
}
