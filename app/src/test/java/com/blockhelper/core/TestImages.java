package com.blockhelper.core;

import java.io.File;
import java.lang.reflect.Method;

/**
 * Загрузка картинок в юнит-тестах. В тестах Android-модуля java.awt/javax.imageio нет на этапе
 * компиляции (classpath = android.jar), но они есть в обычной JVM, где тесты запускаются, —
 * поэтому обращаемся к ним через рефлексию.
 */
final class TestImages {
    static final class Img {
        final int[] px;
        final int w, h;

        Img(int[] px, int w, int h) {
            this.px = px;
            this.w = w;
            this.h = h;
        }
    }

    static Img load(String name) throws Exception {
        File f = new File("../tools/samples/" + name);
        if (!f.exists()) f = new File("tools/samples/" + name);
        Class<?> io = Class.forName("javax.imageio.ImageIO");
        Object img = io.getMethod("read", File.class).invoke(null, f);
        Class<?> bi = img.getClass();
        int w = (Integer) bi.getMethod("getWidth").invoke(img);
        int h = (Integer) bi.getMethod("getHeight").invoke(img);
        Method getRGB = bi.getMethod("getRGB", int.class, int.class, int.class, int.class, int[].class, int.class, int.class);
        int[] px = (int[]) getRGB.invoke(img, 0, 0, w, h, null, 0, w);
        return new Img(px, w, h);
    }

    /** Билинейное масштабирование (чтобы проверить другое разрешение экрана). */
    static Img scale(Img s, int nw, int nh) {
        int[] out = new int[nw * nh];
        for (int y = 0; y < nh; y++) {
            double sy = (y + 0.5) * s.h / nh - 0.5;
            int y0 = Math.max(0, (int) Math.floor(sy)), y1 = Math.min(s.h - 1, y0 + 1);
            double fy = Math.max(0, sy - y0);
            for (int x = 0; x < nw; x++) {
                double sx = (x + 0.5) * s.w / nw - 0.5;
                int x0 = Math.max(0, (int) Math.floor(sx)), x1 = Math.min(s.w - 1, x0 + 1);
                double fx = Math.max(0, sx - x0);
                int p00 = s.px[y0 * s.w + x0], p01 = s.px[y0 * s.w + x1], p10 = s.px[y1 * s.w + x0], p11 = s.px[y1 * s.w + x1];
                int v = 0xFF000000;
                for (int sh = 0; sh <= 16; sh += 8) {
                    double a = ((p00 >> sh) & 255) * (1 - fx) + ((p01 >> sh) & 255) * fx;
                    double b = ((p10 >> sh) & 255) * (1 - fx) + ((p11 >> sh) & 255) * fx;
                    v |= ((int) Math.round(a * (1 - fy) + b * fy) & 255) << sh;
                }
                out[y * nw + x] = v;
            }
        }
        return new Img(out, nw, nh);
    }
}
