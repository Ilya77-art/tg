package com.blockhelper.core;

import java.util.Arrays;

/**
 * Распознавание экрана игры по пикселям ARGB (как у Bitmap.getPixels / BufferedImage.getRGB).
 * <p>
 * Поле ищется как большой квадрат, строки которого заметно отличаются от фона у левого края экрана
 * (фон — вертикальный градиент, поэтому фон берётся отдельно для каждой строки). Лоток с тремя
 * фигурами — следующая такая же полоса под полем.
 */
public final class Recognizer {

    /** Размер клетки фигуры в лотке относительно клетки поля (измерено по скриншотам игры). */
    public static final double DEFAULT_TRAY_RATIO = 0.3736;

    public static final class Layout {
        /** Границы поля (включительно), пиксели экрана. */
        public final int x0, y0, x1, y1;
        /** Вертикальные границы лотка. */
        public final int trayY0, trayY1;
        public final int screenW, screenH;

        public Layout(int x0, int y0, int x1, int y1, int trayY0, int trayY1, int screenW, int screenH) {
            this.x0 = x0;
            this.y0 = y0;
            this.x1 = x1;
            this.y1 = y1;
            this.trayY0 = trayY0;
            this.trayY1 = trayY1;
            this.screenW = screenW;
            this.screenH = screenH;
        }

        public double cellW() {
            return (x1 - x0 + 1) / (double) Bits.N;
        }

        public double cellH() {
            return (y1 - y0 + 1) / (double) Bits.N;
        }

        public double cell() {
            return (cellW() + cellH()) / 2;
        }

        public double cellX(double col) {
            return x0 + col * cellW();
        }

        public double cellY(double row) {
            return y0 + row * cellH();
        }

        @Override
        public String toString() {
            return "board[" + x0 + "," + y0 + " - " + x1 + "," + y1 + "] tray[" + trayY0 + " - " + trayY1 + "]";
        }
    }

    /** Фигура в слоте лотка. */
    public static final class Slot {
        public final Piece piece;
        /** Габариты фигуры в лотке. */
        public final int bx0, by0, bx1, by1;
        /** Центр клетки фигуры, ближайшей к центру габаритов (точно попадает в саму фигуру). */
        public final float grabX, grabY;

        Slot(Piece piece, int bx0, int by0, int bx1, int by1, float grabX, float grabY) {
            this.piece = piece;
            this.bx0 = bx0;
            this.by0 = by0;
            this.bx1 = bx1;
            this.by1 = by1;
            this.grabX = grabX;
            this.grabY = grabY;
        }

        /** Центр габаритов фигуры в лотке. */
        public float centerX() {
            return (bx0 + bx1) / 2f;
        }

        public float centerY() {
            return (by0 + by1) / 2f;
        }
    }

    public static final class Frame {
        public final Layout layout;
        public final long board;
        /** По слоту; null — слот пуст. */
        public final Slot[] slots;

        Frame(Layout layout, long board, Slot[] slots) {
            this.layout = layout;
            this.board = board;
            this.slots = slots;
        }

        public Piece[] pieces() {
            Piece[] p = new Piece[slots.length];
            for (int i = 0; i < slots.length; i++) p[i] = slots[i] == null ? null : slots[i].piece;
            return p;
        }

        public int pieceCount() {
            int n = 0;
            for (Slot s : slots) if (s != null) n++;
            return n;
        }

        public boolean sameAs(Frame o) {
            if (o == null || o.board != board) return false;
            for (int i = 0; i < slots.length; i++) {
                Piece a = slots[i] == null ? null : slots[i].piece;
                Piece b = o.slots[i] == null ? null : o.slots[i].piece;
                if (a == null ? b != null : !a.sameShape(b)) return false;
            }
            return true;
        }

        @Override
        public String toString() {
            StringBuilder sb = new StringBuilder(Bits.toString(board));
            for (int i = 0; i < slots.length; i++) {
                sb.append("slot ").append(i + 1).append(": ").append(slots[i] == null ? "-" : slots[i].piece.toString()).append('\n');
            }
            return sb.toString();
        }
    }

    public double trayRatio = DEFAULT_TRAY_RATIO;
    /** Порог «насыщенности» цветной клетки. */
    public int satThreshold = 55;
    /** Клетка темнее этого считается занятой даже без цвета (серые/тёмные блоки). */
    public int darkThreshold = 150;

    // ---------- пиксели ----------

    private static int red(int p) {
        return (p >> 16) & 255;
    }

    private static int green(int p) {
        return (p >> 8) & 255;
    }

    private static int blue(int p) {
        return p & 255;
    }

    private static int sat(int p) {
        int r = red(p), g = green(p), b = blue(p);
        return Math.max(r, Math.max(g, b)) - Math.min(r, Math.min(g, b));
    }

    private static int lum(int p) {
        return (red(p) + green(p) + blue(p)) / 3;
    }

    private static int dist(int p, int r, int g, int b) {
        return Math.abs(red(p) - r) + Math.abs(green(p) - g) + Math.abs(blue(p) - b);
    }

    // ---------- поиск поля ----------

    /** Ищет поле и лоток. null — поле не найдено (не тот экран). */
    public Layout detect(int[] px, int w, int h) {
        int margin = Math.max(3, Math.round(w * 0.015f));
        int stepX = w >= 600 ? 2 : 1;
        // фон строки: цвета у левого и правого края (у игры фон — диагональный градиент)
        int[] lR = new int[h], lG = new int[h], lB = new int[h], rR = new int[h], rG = new int[h], rB = new int[h];
        boolean[] rowOn = new boolean[h];
        for (int y = 0; y < h; y++) {
            int base = y * w;
            int[] lc = avg(px, base + 1, margin), rc = avg(px, base + w - 1 - margin, margin);
            lR[y] = lc[0];
            lG[y] = lc[1];
            lB[y] = lc[2];
            rR[y] = rc[0];
            rG[y] = rc[1];
            rB[y] = rc[2];
            int on = 0, tot = 0;
            for (int x = 0; x < w; x += stepX) {
                if (bgDist(px[base + x], x, w, lc[0], lc[1], lc[2], rc[0], rc[1], rc[2]) > 24) on++;
                tot++;
            }
            rowOn[y] = on > tot * 0.6;
        }
        int gap = Math.max(4, Math.round(w * 0.012f));
        int[][] runs = runs(rowOn, gap);
        Layout best = null;
        int bestW = 0;
        for (int i = 0; i < runs.length; i++) {
            int ya = runs[i][0], yb = runs[i][1];
            int height = yb - ya + 1;
            if (height < w * 0.4) continue;
            // столбцы, которые в этой полосе отличаются от фона
            int rows = 0;
            int[] cnt = new int[w];
            for (int y = ya; y <= yb; y += 2) {
                rows++;
                int base = y * w;
                for (int x = 0; x < w; x++) {
                    if (bgDist(px[base + x], x, w, lR[y], lG[y], lB[y], rR[y], rG[y], rB[y]) > 24) cnt[x]++;
                }
            }
            boolean[] colOn = new boolean[w];
            for (int x = 0; x < w; x++) colOn[x] = cnt[x] > rows * 0.5;
            int[][] cr = runs(colOn, gap);
            for (int[] c : cr) {
                int width = c[1] - c[0] + 1;
                if (Math.abs(width - height) > 0.04 * width || width < w * 0.4) continue;
                if (width > bestW) {
                    bestW = width;
                    int ty0 = -1, ty1 = -1;
                    for (int j = i + 1; j < runs.length; j++) {
                        int th = runs[j][1] - runs[j][0] + 1;
                        if (runs[j][0] - yb > 0.25 * width) break;
                        if (th >= 0.1 * width && th <= 0.5 * width) {
                            ty0 = runs[j][0];
                            ty1 = runs[j][1];
                            break;
                        }
                    }
                    if (ty0 < 0) {
                        ty0 = yb + Math.round(0.04f * width);
                        ty1 = Math.min(h - 1, yb + Math.round(0.32f * width));
                    }
                    best = new Layout(c[0], ya, c[1], yb, ty0, ty1, w, h);
                }
            }
        }
        return best;
    }

    private static int[] avg(int[] px, int from, int n) {
        int sr = 0, sg = 0, sb = 0;
        for (int i = 0; i < n; i++) {
            int p = px[from + i];
            sr += red(p);
            sg += green(p);
            sb += blue(p);
        }
        return new int[]{sr / n, sg / n, sb / n};
    }

    /** Отличие пикселя от фона, линейно интерполированного между левым и правым краем строки. */
    private static int bgDist(int p, int x, int w, int lr, int lg, int lb, int rr, int rg, int rb) {
        int r = lr + (rr - lr) * x / w, g = lg + (rg - lg) * x / w, b = lb + (rb - lb) * x / w;
        return dist(p, r, g, b);
    }

    /** Непрерывные участки true; разрывы не длиннее gap склеиваются. */
    private static int[][] runs(boolean[] on, int gap) {
        int[][] tmp = new int[on.length / 2 + 2][];
        int n = 0;
        int start = -1, lastOn = -1;
        for (int i = 0; i < on.length; i++) {
            if (on[i]) {
                if (start < 0) start = i;
                else if (i - lastOn - 1 > gap) {
                    tmp[n++] = new int[]{start, lastOn};
                    start = i;
                }
                lastOn = i;
            }
        }
        if (start >= 0) tmp[n++] = new int[]{start, lastOn};
        return Arrays.copyOf(tmp, n);
    }

    // ---------- разбор кадра ----------

    public Frame parse(int[] px, int w, int h, Layout L) {
        long board = 0;
        double cw = L.cellW(), ch = L.cellH();
        int rad = Math.max(1, (int) (0.17 * Math.min(cw, ch)));
        int st = Math.max(1, rad / 4);
        for (int r = 0; r < Bits.N; r++) {
            for (int c = 0; c < Bits.N; c++) {
                int cx = (int) Math.round(L.x0 + (c + 0.5) * cw);
                int cy = (int) Math.round(L.y0 + (r + 0.5) * ch);
                long ss = 0, sl = 0;
                int n = 0;
                for (int y = cy - rad; y <= cy + rad; y += st) {
                    if (y < 0 || y >= h) continue;
                    for (int x = cx - rad; x <= cx + rad; x += st) {
                        if (x < 0 || x >= w) continue;
                        int p = px[y * w + x];
                        ss += sat(p);
                        sl += lum(p);
                        n++;
                    }
                }
                if (n == 0) continue;
                if (ss / n > satThreshold || sl / n < darkThreshold) board = Bits.set(board, r, c);
            }
        }
        return new Frame(L, board, parseTray(px, w, h, L));
    }

    private Slot[] parseTray(int[] px, int w, int h, Layout L) {
        Slot[] slots = new Slot[3];
        double bw = L.x1 - L.x0 + 1;
        int inset = (int) Math.round(bw * 0.012);
        int ty0 = Math.max(0, L.trayY0 + inset), ty1 = Math.min(h - 1, L.trayY1 - inset);
        int tx0 = L.x0 + inset, tx1 = L.x1 - inset;
        if (ty1 <= ty0) return slots;

        // цвет фона лотка — медиана выборки
        int[] rs = new int[400], gs = new int[400], bs = new int[400];
        int k = 0;
        for (int i = 0; i < 20; i++) {
            for (int j = 0; j < 20; j++) {
                int x = tx0 + (int) ((tx1 - tx0) * (j + 0.5) / 20);
                int y = ty0 + (int) ((ty1 - ty0) * (i + 0.5) / 20);
                int p = px[y * w + x];
                rs[k] = red(p);
                gs[k] = green(p);
                bs[k] = blue(p);
                k++;
            }
        }
        Arrays.sort(rs);
        Arrays.sort(gs);
        Arrays.sort(bs);
        int br = rs[200], bg = gs[200], bb = bs[200];

        double pitch = trayRatio * L.cell();
        double slotW = (tx1 - tx0 + 1) / 3.0;
        for (int s = 0; s < 3; s++) {
            int sx0 = (int) Math.round(tx0 + s * slotW), sx1 = (int) Math.round(tx0 + (s + 1) * slotW) - 1;
            int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, maxX = -1, maxY = -1, cnt = 0;
            for (int y = ty0; y <= ty1; y++) {
                int base = y * w;
                for (int x = sx0; x <= sx1; x++) {
                    int p = px[base + x];
                    if (isTrayFg(p, br, bg, bb)) {
                        cnt++;
                        if (x < minX) minX = x;
                        if (x > maxX) maxX = x;
                        if (y < minY) minY = y;
                        if (y > maxY) maxY = y;
                    }
                }
            }
            if (cnt < 0.35 * pitch * pitch) continue;
            double bwid = maxX - minX + 1, bhei = maxY - minY + 1;
            int nx = clamp((int) Math.round((bwid + 0.03 * pitch) / pitch), 1, 5);
            int ny = clamp((int) Math.round((bhei + 0.03 * pitch) / pitch), 1, 5);
            double mcw = bwid / nx, mch = bhei / ny;
            int mr = Math.max(1, (int) (0.22 * Math.min(mcw, mch)));
            boolean[][] g = new boolean[ny][nx];
            double gcx = (minX + maxX) / 2.0, gcy = (minY + maxY) / 2.0;
            float grabX = 0, grabY = 0;
            double bestD = Double.MAX_VALUE;
            for (int i = 0; i < ny; i++) {
                for (int j = 0; j < nx; j++) {
                    int cx = (int) Math.round(minX + (j + 0.5) * mcw);
                    int cy = (int) Math.round(minY + (i + 0.5) * mch);
                    int on = 0, tot = 0;
                    for (int y = cy - mr; y <= cy + mr; y++) {
                        for (int x = cx - mr; x <= cx + mr; x++) {
                            if (x < 0 || y < 0 || x >= w || y >= h) continue;
                            tot++;
                            if (isTrayFg(px[y * w + x], br, bg, bb)) on++;
                        }
                    }
                    g[i][j] = tot > 0 && on > tot * 0.45;
                    if (g[i][j]) {
                        double d = Math.hypot(cx - gcx, cy - gcy);
                        if (d < bestD) {
                            bestD = d;
                            grabX = cx;
                            grabY = cy;
                        }
                    }
                }
            }
            Piece p = Piece.fromGrid(g);
            if (p == null) continue;
            slots[s] = new Slot(p, minX, minY, maxX, maxY, grabX, grabY);
        }
        return slots;
    }

    private static boolean isTrayFg(int p, int br, int bg, int bb) {
        return sat(p) > 60 || dist(p, br, bg, bb) > 70;
    }

    private static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
