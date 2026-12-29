package com.wholesale.pos;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.*;
import android.view.View;
import java.util.Random;

/** Slowly changing light colour background with falling snow. */
public class SnowView extends View {
    public static final String[] THEMES = {"Rainbow", "Ocean", "Sunset", "Mint", "Lavender", "Plain white"};
    private final Paint sky = new Paint(), flake = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final float[][] flakes = new float[200][3];
    private int theme, count, speed;
    private float hue;

    public SnowView(Context c) {
        super(c);
        Random r = new Random();
        for (float[] f : flakes) { f[0] = r.nextFloat(); f[1] = r.nextFloat(); f[2] = 0.4f + r.nextFloat(); }
    }

    public void apply(SharedPreferences p) {
        theme = p.getInt("theme", 0);
        count = p.getBoolean("snow", true) ? p.getInt("flakes", 80) : 0;
        speed = p.getInt("speed", 5);
        invalidate();
    }

    private static int colour(float h, float saturation) {
        return Color.HSVToColor(new float[]{(h % 360 + 360) % 360, saturation, 1f});
    }

    @Override protected void onDraw(Canvas c) {
        int w = getWidth(), h = getHeight();
        if (theme == 5) c.drawColor(Color.WHITE);
        else {
            float[] base = {0, 205, 20, 150, 265};
            float start = theme == 0 ? hue : base[theme] + (float) Math.sin(Math.toRadians(hue)) * 20;
            float spread = theme == 0 ? 100 : 30;
            sky.setShader(new LinearGradient(0, 0, w, h,
                    new int[]{colour(start, .22f), colour(start + spread, .16f), colour(start + 2 * spread, .24f)},
                    null, Shader.TileMode.CLAMP));
            c.drawRect(0, 0, w, h, sky);
        }
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < Math.min(count, flakes.length); i++) {
            float[] f = flakes[i];
            f[1] += f[2] * speed * 0.0006f;
            if (f[1] > 1) f[1] = 0;
            float x = f[0] * w + (float) Math.sin(f[1] * 12 + i) * 8 * density;
            flake.setColor(theme == 5 ? Color.rgb(170, 205, 240) : Color.argb(230, 255, 255, 255));
            c.drawCircle(x, f[1] * h, f[2] * 2.6f * density, flake);
        }
        hue = (hue + speed * 0.08f) % 360;
        if (speed > 0 && isShown()) postInvalidateDelayed(40);
    }
}
