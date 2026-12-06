package com.example.blinktv;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.view.KeyEvent;
import android.view.View;
import java.util.Random;

/** Remote-only mini-games for a 5-year-old: no reading needed. A random one is picked each time. Back key = parents' skip. */
final class Games {
    private static final Random R = new Random();

    static final String[] NAMES = {"Apples", "Arrows", "Colors", "Stars", "Chicken"};
    static final String[] ICONS = {"\uD83C\uDF4E", "\u2B06", "\uD83C\uDFA8", "\u2B50", "\uD83D\uDC14"};

    static G make(Context c, int i) {
        switch (i) {
            case 0: return new Catch(c);
            case 1: return new Arrows(c);
            case 2: return new Colors(c);
            case 3: return new Stars(c);
            default: return new Chicken(c);
        }
    }

    /** Shows a "pick a game" menu (left/right + OK); the chosen game replaces it in the same container. Back = parents' skip. */
    static View choose(Context c, Runnable done, Runnable back) {
        android.widget.FrameLayout f = new android.widget.FrameLayout(c);
        f.addView(new Menu(c, back, i -> {
            G g = make(c, i); g.done = done; g.back = back;
            f.removeAllViews(); f.addView(g); g.requestFocus();
        }));
        return f;
    }

    static class Menu extends View {
        final Runnable back; final java.util.function.IntConsumer pick; int sel = 4;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        Menu(Context c, Runnable back, java.util.function.IntConsumer pick) {
            super(c); this.back = back; this.pick = pick; setFocusable(true); setBackgroundColor(0xFF1A237E); p.setTextAlign(Paint.Align.CENTER);
        }
        @Override public boolean onKeyDown(int k, KeyEvent e) {
            if (k == KeyEvent.KEYCODE_BACK) { back.run(); return true; }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) sel = Math.max(0, sel - 1);
            else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) sel = Math.min(NAMES.length - 1, sel + 1);
            else if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) pick.accept(sel);
            invalidate(); return true;
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight(), tw = w * 0.17f, gap = w * 0.02f, x0 = (w - (NAMES.length * tw + (NAMES.length - 1) * gap)) / 2;
            p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFFFFF); p.setTextSize(72); c.drawText("Pick a game to play!", w / 2, h * 0.2f, p);
            for (int i = 0; i < NAMES.length; i++) {
                float l = x0 + i * (tw + gap), t = h * 0.35f;
                p.setStyle(Paint.Style.FILL); p.setColor(i == sel ? 0xFFFFD600 : 0x44FFFFFF);
                c.drawRoundRect(new RectF(l, t, l + tw, t + tw * 1.2f), 30, 30, p);
                p.setColor(0xFF000000); p.setTextSize(tw * 0.5f); c.drawText(ICONS[i], l + tw / 2, t + tw * 0.62f, p);
                p.setColor(i == sel ? 0xFF1A237E : 0xFFFFFFFF); p.setTextSize(tw * 0.17f); c.drawText(NAMES[i], l + tw / 2, t + tw * 1.02f, p);
            }
            p.setColor(0xAAFFFFFF); p.setTextSize(26); p.setTextAlign(Paint.Align.LEFT);
            c.drawText("Parents: press Back to skip", 30, h - 30, p);
            p.setTextAlign(Paint.Align.CENTER);
        }
    }

    /** Happy Mrs Chicken (after the clicker game "Ultimate Happy Mrs. Chicken"): press any button to lay eggs, 3 rounds of 10 s;
     *  at the end of each round every egg hatches into a chick that lays more eggs. Round count = progress dots. */
    static class Chicken extends G {
        static final float ROUND_S = 10f;
        int chickens = 1, eggsLaid, hatched, round = 1; float roundStart, bannerAt = -9; boolean over;
        final java.util.ArrayList<float[]> hens = new java.util.ArrayList<>(); // x, y, vx (fractions of screen)
        final java.util.ArrayList<float[]> eggs = new java.util.ArrayList<>(); // x, y, ground y
        long last;
        Chicken(Context c) { super(c, 3); setBackgroundColor(0xFF1FA9FF); hens.add(new float[]{0.3f, 0.2f, 0.06f}); roundStart = now(); }
        float now() { return System.nanoTime() / 1e9f; }
        void key(int k) {
            if (k == KeyEvent.KEYCODE_BACK || over) return;
            eggsLaid += chickens;
            for (float[] hn : hens) if (eggs.size() < 80) eggs.add(new float[]{hn[0], hn[1] + 0.1f, 0.55f + 0.35f * R.nextFloat()});
        }
        void endRound() {
            hatched += eggsLaid; chickens += eggsLaid; eggsLaid = 0; eggs.clear();
            while (hens.size() < Math.min(chickens, 24)) hens.add(new float[]{R.nextFloat(), 0.12f + 0.2f * R.nextFloat(), (R.nextBoolean() ? 1 : -1) * (0.04f + 0.06f * R.nextFloat())});
            bannerAt = now();
            if (round < 3) { round++; roundStart = now(); win(); }
            else { over = true; postDelayed(this::win, 3000); }
        }
        void draw(Canvas c, float w, float h) {
            float t = now(), dt = last == 0 ? 0 : Math.min(0.1f, (System.nanoTime() - last) / 1e9f); last = System.nanoTime();
            if (!over && t - roundStart >= ROUND_S) endRound();
            for (float[] hn : hens) { hn[0] += hn[2] * dt; if (hn[0] < 0.06f || hn[0] > 0.94f) hn[2] = -hn[2]; }
            for (float[] e : eggs) if (e[1] < e[2]) e[1] = Math.min(e[2], e[1] + 0.9f * dt);
            p.setTextAlign(Paint.Align.LEFT); p.setColor(0xFFFFFFFF); p.setTextSize(48);
            c.drawText("Eggs: " + eggsLaid + "   Chickens: " + chickens, 30, 60, p);
            p.setTextAlign(Paint.Align.RIGHT);
            c.drawText(over ? "All done!" : "Round " + round + "/3   " + (int) Math.ceil(ROUND_S - (t - roundStart)) + "s", w - 30, 60, p);
            p.setTextAlign(Paint.Align.CENTER); p.setTextSize(44);
            c.drawText(over ? "You hatched " + hatched + " eggs!" : "Press any button to lay eggs!", w / 2, h - 130, p);
            for (float[] e : eggs) {
                p.setStyle(Paint.Style.FILL); p.setColor(0xFFFFFFC0); RectF r = new RectF(e[0] * w - 22, e[1] * h - 30, e[0] * w + 22, e[1] * h + 30);
                c.drawOval(r, p); outline(c, r);
            }
            for (float[] hn : hens) chick(c, hn[0] * w, hn[1] * h, hens.size() > 6 ? 0.55f : 0.9f, hn[2] < 0);
            if (t - bannerAt < 2.5f) { p.setColor(0xFFFFEB3B); p.setTextSize(90); c.drawText("Eggs hatched! " + chickens + " chickens!", w / 2, h * 0.5f, p); }
            postInvalidateOnAnimation();
        }
        void outline(Canvas c, RectF r) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(8); p.setColor(0xFF000000); c.drawOval(r, p); p.setStyle(Paint.Style.FILL); }
        void chick(Canvas c, float x, float y, float s, boolean left) {
            float d = left ? 1 : -1;
            p.setStyle(Paint.Style.FILL);
            p.setColor(0xFFE0123C); c.drawRoundRect(new RectF(x - 25 * s, y - 100 * s, x + 25 * s, y - 55 * s), 10, 10, p); // comb
            p.setColor(0xFFFFFF00); RectF b = new RectF(x - 65 * s, y - 70 * s, x + 65 * s, y + 60 * s); c.drawOval(b, p); outline(c, b); // body
            p.setColor(0xFFFFF59D); Path beak = new Path(); beak.moveTo(x + d * 60 * s, y - 25 * s); beak.lineTo(x + d * 105 * s, y - 5 * s); beak.lineTo(x + d * 60 * s, y + 15 * s); beak.close(); c.drawPath(beak, p);
            p.setColor(0xFF000000); c.drawCircle(x + d * 28 * s, y - 25 * s, 8 * s, p); // eye
            p.setColor(0xFFFFFF00); c.drawOval(new RectF(x - d * 90 * s - 20 * s, y - 10 * s, x - d * 90 * s + 20 * s, y + 30 * s), p); // wing
            p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(7); p.setColor(0xFF000000);
            c.drawLine(x - 25 * s, y + 60 * s, x - 25 * s, y + 85 * s, p); c.drawLine(x + 25 * s, y + 60 * s, x + 25 * s, y + 85 * s, p);
            p.setStyle(Paint.Style.FILL);
        }
    }

    abstract static class G extends View {
        Runnable done, back;
        final int goal; int got; boolean finished;
        final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        G(Context c, int goal) { super(c); this.goal = goal; setFocusable(true); setBackgroundColor(0xFF1A237E); p.setTextAlign(Paint.Align.CENTER); }
        abstract void key(int k);
        abstract void draw(Canvas c, float w, float h);
        void win() { if (++got >= goal && !finished) { finished = true; post(done); } }
        void title(Canvas c, float w, String s) { p.setColor(0xFFFFFFFF); p.setTextSize(64); c.drawText(s, w / 2, 90, p); }
        @Override public boolean onKeyDown(int k, KeyEvent e) {
            if (k == KeyEvent.KEYCODE_BACK) { back.run(); return true; }
            key(k); invalidate(); return true;
        }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            draw(c, w, h);
            for (int i = 0; i < goal; i++) { // progress dots
                p.setColor(i < got ? 0xFFFFD600 : 0x55FFFFFF);
                c.drawCircle(w / 2 + (i - (goal - 1) / 2f) * 90, h - 70, 30, p);
            }
            p.setColor(0xAAFFFFFF); p.setTextSize(26); p.setTextAlign(Paint.Align.LEFT);
            c.drawText("Parents: press Back to skip", 30, h - 30, p);
            p.setTextAlign(Paint.Align.CENTER);
        }
    }

    /** Move the basket with left/right to catch 5 apples. */
    static class Catch extends G {
        float bx = 0.5f, ax, ay; long last;
        Catch(Context c) { super(c, 5); reset(); }
        void reset() { ax = 0.1f + 0.8f * R.nextFloat(); ay = -40; }
        void key(int k) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) bx = Math.max(0.08f, bx - 0.07f);
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT) bx = Math.min(0.92f, bx + 0.07f);
        }
        void draw(Canvas c, float w, float h) {
            long now = System.nanoTime();
            float dt = last == 0 ? 0 : Math.min(0.1f, (now - last) / 1e9f);
            last = now;
            ay += h * 0.3f * dt;
            float by = h - 220, bw = w * 0.08f;
            if (ay + 40 >= by && ay < by + 60 && Math.abs(ax - bx) * w < bw + 30) { win(); reset(); }
            else if (ay > h - 120) reset();
            title(c, w, "Catch the apples!");
            p.setColor(0xFFE53935); c.drawCircle(ax * w, ay, 40, p);
            p.setColor(0xFF43A047); c.drawOval(new RectF(ax * w, ay - 62, ax * w + 30, ay - 40), p);
            p.setColor(0xFF8D6E63); c.drawRoundRect(new RectF(bx * w - bw, by, bx * w + bw, by + 70), 20, 20, p);
            postInvalidateOnAnimation();
        }
    }

    /** Press the arrow key the big arrow points to, 5 times. */
    static class Arrows extends G {
        int dir = R.nextInt(4); // 0 up, 1 right, 2 down, 3 left
        Arrows(Context c) { super(c, 5); }
        void key(int k) {
            int d = k == KeyEvent.KEYCODE_DPAD_UP ? 0 : k == KeyEvent.KEYCODE_DPAD_RIGHT ? 1 : k == KeyEvent.KEYCODE_DPAD_DOWN ? 2 : k == KeyEvent.KEYCODE_DPAD_LEFT ? 3 : -1;
            if (d != dir) return;
            win();
            dir = (dir + 1 + R.nextInt(3)) % 4; // always a different direction
        }
        void draw(Canvas c, float w, float h) {
            title(c, w, "Press the same arrow!");
            Path a = new Path();
            a.moveTo(0, -260); a.lineTo(220, 0); a.lineTo(90, 0); a.lineTo(90, 240); a.lineTo(-90, 240); a.lineTo(-90, 0); a.lineTo(-220, 0); a.close();
            c.save(); c.translate(w / 2, h / 2 - 20); c.rotate(dir * 90);
            p.setColor(0xFFFFD600); c.drawPath(a, p);
            c.restore();
        }
    }

    /** Move to the square with the same color as the big one and press OK, 3 times. */
    static class Colors extends G {
        static final int[] COL = {0xFFE53935, 0xFF43A047, 0xFF1E88E5, 0xFFFDD835, 0xFFFB8C00, 0xFF8E24AA};
        int target, sel = 1; final int[] opt = new int[3];
        Colors(Context c) { super(c, 3); round(); }
        void round() {
            target = R.nextInt(COL.length);
            int slot = R.nextInt(3), o = (target + 1 + R.nextInt(COL.length - 1)) % COL.length;
            for (int i = 0; i < 3; i++) {
                if (i == slot) opt[i] = target;
                else { opt[i] = o; o = (o + 1) % COL.length; if (o == target) o = (o + 1) % COL.length; }
            }
        }
        void key(int k) {
            if (k == KeyEvent.KEYCODE_DPAD_LEFT) sel = Math.max(0, sel - 1);
            else if (k == KeyEvent.KEYCODE_DPAD_RIGHT) sel = Math.min(2, sel + 1);
            else if ((k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) && opt[sel] == target) { win(); round(); }
        }
        void draw(Canvas c, float w, float h) {
            title(c, w, "Find the same color!");
            p.setColor(COL[target]); c.drawRoundRect(new RectF(w / 2 - 170, 140, w / 2 + 170, 480), 30, 30, p);
            for (int i = 0; i < 3; i++) {
                float cx = w / 2 + (i - 1) * 320, cy = h * 0.72f;
                p.setStyle(Paint.Style.FILL); p.setColor(COL[opt[i]]);
                c.drawRoundRect(new RectF(cx - 110, cy - 110, cx + 110, cy + 110), 24, 24, p);
                if (i == sel) { p.setStyle(Paint.Style.STROKE); p.setStrokeWidth(14); p.setColor(0xFFFFFFFF);
                    c.drawRoundRect(new RectF(cx - 130, cy - 130, cx + 130, cy + 130), 30, 30, p); p.setStyle(Paint.Style.FILL); }
            }
        }
    }

    /** Press OK 5 times while a big star jumps around. */
    static class Stars extends G {
        int pos;
        Stars(Context c) { super(c, 5); }
        void key(int k) { if (k == KeyEvent.KEYCODE_DPAD_CENTER || k == KeyEvent.KEYCODE_ENTER) { win(); pos = (pos + 1) % 5; } }
        void draw(Canvas c, float w, float h) {
            title(c, w, "Press OK on the remote!");
            float[][] xy = {{0.5f, 0.5f}, {0.2f, 0.3f}, {0.8f, 0.7f}, {0.8f, 0.3f}, {0.2f, 0.7f}};
            p.setColor(0xFFFFD600); p.setTextSize(300);
            c.drawText("★", xy[pos][0] * w, xy[pos][1] * h + 100, p);
        }
    }
}
