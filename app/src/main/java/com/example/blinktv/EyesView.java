package com.example.blinktv;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.view.View;

/** Big cartoon eyes that blink fast and look side to side. */
public class EyesView extends View {
    private final Paint white = new Paint(Paint.ANTI_ALIAS_FLAG), pupil = new Paint(Paint.ANTI_ALIAS_FLAG),
            line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float open = 1f, look = 0f;
    private final ValueAnimator blink = ValueAnimator.ofFloat(1f, 1f, 0.03f, 1f), glance = ValueAnimator.ofFloat(-1f, 1f);

    public EyesView(Context c) {
        super(c);
        white.setColor(0xFFFFFFFF); pupil.setColor(0xFF111111);
        line.setColor(0xFF111111); line.setStyle(Paint.Style.STROKE); line.setStrokeWidth(12);
        blink.setDuration(900); blink.setRepeatCount(ValueAnimator.INFINITE);
        blink.addUpdateListener(a -> { open = (float) a.getAnimatedValue(); invalidate(); });
        glance.setDuration(1100); glance.setRepeatCount(ValueAnimator.INFINITE); glance.setRepeatMode(ValueAnimator.REVERSE);
        glance.addUpdateListener(a -> look = (float) a.getAnimatedValue());
    }
    @Override protected void onAttachedToWindow() { super.onAttachedToWindow(); blink.start(); glance.start(); }
    @Override protected void onDetachedFromWindow() { blink.cancel(); glance.cancel(); super.onDetachedFromWindow(); }
    @Override protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight(), rx = w * 0.21f, ry = h * 0.48f * open, cy = h / 2;
        for (float cx : new float[]{w * 0.27f, w * 0.73f}) {
            c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, white);
            c.drawOval(cx - rx, cy - ry, cx + rx, cy + ry, line);
            float pr = Math.min(rx * 0.45f, ry * 0.85f);
            c.drawCircle(cx + look * rx * 0.35f, cy, pr, pupil);
        }
    }
}
