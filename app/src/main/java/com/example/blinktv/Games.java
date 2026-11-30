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

    static View random(Context c, Runnable done, Runnable back) {
        G g;
        switch (R.nextInt(4)) {
            case 0: g = new Catch(c); break;
            case 1: g = new Arrows(c); break;
            case 2: g = new Colors(c); break;
            default: g = new Stars(c);
        }
        g.done = done; g.back = back;
        return g;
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
