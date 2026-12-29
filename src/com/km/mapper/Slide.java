package com.km.mapper;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.*;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewOutlineProvider;
import android.view.animation.OvershootInterpolator;
import android.view.animation.PathInterpolator;
import android.widget.FrameLayout;
import java.util.Collections;

/** Полоска у края экрана и превращение панели в неё и обратно. */
final class Slide {
    static final int LINE_W = 6, LINE_H = 64, TOUCH_W = 26, TOUCH_H = 96;    // dp

    /** Свёрнутый вид: полоска с круглыми краями. Анимируется только по действию, не постоянно. */
    static final class Line extends View {
        private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final RectF pill = new RectF();
        private ValueAnimator growing;
        private float grow;
        private boolean right;
        private int edge;
        private int color = Color.WHITE;

        Line(Context c) {
            super(c);
            setContentDescription("Открыть меню");
        }

        void side(boolean right) {
            this.right = right;
            edge = right ? 1 : 0;
            invalidate();
        }

        /** 0 — слева, 1 — справа, 2 — сверху, 3 — снизу. */
        void edge(int value) {
            edge = value;
            invalidate();
        }

        void color(int value) {
            if (color == value) return;
            color = value;
            invalidate();
        }

        /** Под пальцем полоска толстеет. */
        void press(boolean down) {
            if (growing != null) growing.cancel();
            growing = ValueAnimator.ofFloat(grow, down ? 1 : 0).setDuration(160);
            growing.addUpdateListener(a -> {
                grow = (float) a.getAnimatedValue();
                invalidate();
            });
            growing.start();
        }

        /** Появление: вытягивается и пружинит на место. */
        void pop() {
            if (edge >= 2) setScaleX(1.5f);
            else setScaleY(1.5f);
            setAlpha(0.4f);
            animate().scaleX(1).scaleY(1).alpha(1).setDuration(300).setInterpolator(new OvershootInterpolator(3));
        }

        @Override protected void onDraw(Canvas c) {
            float u = getResources().getDisplayMetrics().density;
            float w = LINE_W * u * (1 + 0.8f * grow), h = LINE_H * u * (1 + 0.12f * grow);
            float x = edge == 1 ? getWidth() - w - 3 * u : 3 * u, y = (getHeight() - h) / 2;
            if (edge >= 2) {
                float thick = w;
                w = h;
                h = thick;
                x = (getWidth() - w) / 2;
                y = edge == 2 ? 3 * u : getHeight() - h - 3 * u;
            }
            pill.set(x, y, x + w, y + h);
            float round = Math.min(w, h) / 2;
            p.setStyle(Paint.Style.FILL);
            p.setColor(color);
            c.drawRoundRect(pill, round, round, p);
            p.setStyle(Paint.Style.STROKE);             // видна и на светлом, и на тёмном
            p.setStrokeWidth(u);
            p.setColor(0x88000000);
            c.drawRoundRect(pill, round, round, p);
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            // иначе свайп от края заберёт жест «назад»
            setSystemGestureExclusionRects(Collections.singletonList(new Rect(0, 0, w, h)));
        }
    }

    interface Pull {
        void open();
        default void start() { }
        default void move(float dy) { }
        default void end() { }
    }

    /** Потянуть внутрь экрана или коснуться — открыть; вести вверх-вниз — переставить. */
    static void pull(Line line, java.util.function.BooleanSupplier right, Pull action) {
        line.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy;
            boolean moving, done;
            @Override public boolean onTouch(View v, MotionEvent e) {
                float u = v.getResources().getDisplayMetrics().density;
                float dx = e.getRawX() - sx, dy = e.getRawY() - sy;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        moving = done = false;
                        line.press(true);
                        action.start();
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (done) break;
                        if (!moving && (right.getAsBoolean() ? -dx : dx) > 14 * u
                                && Math.abs(dx) > Math.abs(dy)) {
                            done = true;
                            line.press(false);
                            action.open();
                        } else if (moving || Math.abs(dy) > 12 * u && Math.abs(dy) > Math.abs(dx)) {
                            moving = true;
                            action.move(dy);
                        }
                        break;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        line.press(false);
                        if (e.getActionMasked() == MotionEvent.ACTION_UP && !done && !moving
                                && Math.hypot(dx, dy) < 12 * u) action.open();
                        if (moving) action.end();
                        break;
                    default:
                        break;
                }
                return true;
            }
        });
    }

    /** Обёртка панели: её контур растёт из полоски до полного размера и сжимается обратно. */
    static final class Reveal extends FrameLayout {
        private float t = 1;
        private int edge, pill;                       // край и место горизонтальной палки
        java.util.function.Consumer<Float> step;      // чтобы окно ехало вместе с формой
        private ValueAnimator running;

        Reveal(Context c) {
            super(c);
            setOutlineProvider(new ViewOutlineProvider() {
                @Override public void getOutline(View v, Outline o) {
                    float u = getResources().getDisplayMetrics().density;
                    int w = v.getWidth(), h = v.getHeight();
                    int lw = Math.round(LINE_W * u), lh = Math.min(h, Math.round(LINE_H * u));
                    int top = Math.min(Math.round((TOUCH_H - LINE_H) / 2f * u), h - lh);
                    if (edge >= 2) {
                        int across = Math.min(w, Math.round(LINE_H * u));
                        int pw = Math.round(across + (w - across) * t);
                        int ph = Math.round(lw + (h - lw) * t);
                        int px = Math.round(Math.max(0, Math.min(pill, w - across)) * (1 - t));
                        int py = edge == 2 ? 0 : h - ph;
                        o.setRoundRect(px, py, px + pw, py + ph, lw / 2f + (26 * u - lw / 2f) * t);
                        return;
                    }
                    int cw = Math.round(lw + (w - lw) * t), ch = Math.round(lh + (h - lh) * t);
                    int cy = Math.round(top * (1 - t));
                    int cx = edge == 1 ? w - cw : 0;
                    float radius = lw / 2f + (26 * u - lw / 2f) * t;
                    o.setRoundRect(cx, cy, cx + cw, cy + ch, radius);
                }
            });
        }

        @Override protected void dispatchDraw(Canvas c) {
            super.dispatchDraw(c);
            // в начале это сама полоска, потом сквозь неё проступает панель
            if (t < 1) {
                int alpha = Math.round(255 * (1 - t) * (1 - t));
                c.drawColor(Glass.accent() & 0x00FFFFFF | alpha << 24);
            }
        }

        private void set(float value) {
            t = value;
            setClipToOutline(t < 1);
            invalidateOutline();
            invalidate();
            if (step != null) step.accept(t);
        }

        void animate(boolean open, boolean toRight, Runnable end) {
            morph(open, toRight ? 1 : 0, 0, end);
        }

        void morph(boolean open, int toEdge, int pillX, Runnable end) {
            if (running != null) {
                running.removeAllListeners();
                running.cancel();
            }
            edge = toEdge;
            pill = pillX;
            set(open ? 0 : t);
            running = ValueAnimator.ofFloat(t, open ? 1 : 0).setDuration(open ? 440 : 340);
            running.setInterpolator(open ? new PathInterpolator(0.2f, 0, 0, 1)
                    : new PathInterpolator(0.4f, 0, 0.1f, 1));
            running.addUpdateListener(a -> set((float) a.getAnimatedValue()));
            running.addListener(new AnimatorListenerAdapter() {
                @Override public void onAnimationEnd(Animator a) {
                    running = null;
                    if (end != null) end.run();
                }
            });
            running.start();
        }

        /** Сразу показать целиком (без анимации). */
        void whole() {
            if (running != null) {
                running.removeAllListeners();
                running.cancel();
                running = null;
            }
            set(1);
        }

        /** Строки меню выезжают по очереди со стороны края. */
        static void stagger(android.view.ViewGroup rows, boolean right) {
            float u = rows.getResources().getDisplayMetrics().density;
            for (int i = 0, shown = 0; i < rows.getChildCount(); i++) {
                View row = rows.getChildAt(i);
                if (row.getVisibility() != VISIBLE) continue;
                row.animate().cancel();
                row.setAlpha(0);
                row.setTranslationX((right ? 28 : -28) * u);
                row.animate().alpha(1).translationX(0).setStartDelay(60 + 35L * shown++)
                        .setDuration(260).setInterpolator(new OvershootInterpolator(1.2f));
            }
        }
    }
}
