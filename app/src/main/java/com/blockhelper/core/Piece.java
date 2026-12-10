package com.blockhelper.core;

import java.util.ArrayList;
import java.util.List;

/**
 * Фигура на поле 8x8. Клетки хранятся битовой маской, привязанной к (0,0):
 * бит с индексом row*8+col.
 */
public final class Piece {
    public final int h, w;
    /** Маска фигуры с верхним левым углом в (0,0). */
    public final long mask;
    public final int cells;
    /** Все допустимые положения на пустом поле: маска и координаты верхнего левого угла. */
    public final long[] placeMask;
    public final int[] placeRow, placeCol;

    private Piece(int h, int w, long mask) {
        this.h = h;
        this.w = w;
        this.mask = mask;
        this.cells = Long.bitCount(mask);
        int n = (Bits.N - h + 1) * (Bits.N - w + 1);
        placeMask = new long[n];
        placeRow = new int[n];
        placeCol = new int[n];
        int i = 0;
        for (int r = 0; r + h <= Bits.N; r++) {
            for (int c = 0; c + w <= Bits.N; c++) {
                placeMask[i] = mask << (r * Bits.N + c);
                placeRow[i] = r;
                placeCol[i] = c;
                i++;
            }
        }
    }

    /** Фигура из строк вида "##.", где '#' — клетка фигуры. */
    public static Piece of(String... rows) {
        boolean[][] g = new boolean[rows.length][];
        for (int r = 0; r < rows.length; r++) {
            g[r] = new boolean[rows[r].length()];
            for (int c = 0; c < rows[r].length(); c++) g[r][c] = rows[r].charAt(c) == '#';
        }
        return fromGrid(g);
    }

    /** Фигура из булевой сетки; пустые края обрезаются. null, если клеток нет или фигура больше 8x8. */
    public static Piece fromGrid(boolean[][] g) {
        int minR = Integer.MAX_VALUE, minC = Integer.MAX_VALUE, maxR = -1, maxC = -1;
        for (int r = 0; r < g.length; r++) {
            for (int c = 0; c < g[r].length; c++) {
                if (g[r][c]) {
                    minR = Math.min(minR, r);
                    maxR = Math.max(maxR, r);
                    minC = Math.min(minC, c);
                    maxC = Math.max(maxC, c);
                }
            }
        }
        if (maxR < 0) return null;
        int h = maxR - minR + 1, w = maxC - minC + 1;
        if (h > Bits.N || w > Bits.N) return null;
        long m = 0;
        for (int r = minR; r <= maxR; r++) {
            for (int c = minC; c <= maxC; c++) {
                if (c < g[r].length && g[r][c]) m |= 1L << ((r - minR) * Bits.N + (c - minC));
            }
        }
        return new Piece(h, w, m);
    }

    public boolean has(int r, int c) {
        return r >= 0 && c >= 0 && r < h && c < w && ((mask >>> (r * Bits.N + c)) & 1L) != 0;
    }

    /** Маска фигуры, поставленной верхним левым углом в (r,c). Координаты должны быть допустимыми. */
    public long at(int r, int c) {
        return mask << (r * Bits.N + c);
    }

    public boolean fits(int r, int c) {
        return r >= 0 && c >= 0 && r + h <= Bits.N && c + w <= Bits.N;
    }

    public boolean sameShape(Piece o) {
        return o != null && o.h == h && o.w == w && o.mask == mask;
    }

    public String[] rows() {
        String[] out = new String[h];
        for (int r = 0; r < h; r++) {
            StringBuilder sb = new StringBuilder();
            for (int c = 0; c < w; c++) sb.append(has(r, c) ? '#' : '.');
            out[r] = sb.toString();
        }
        return out;
    }

    @Override
    public String toString() {
        return String.join("/", rows());
    }

    @Override
    public boolean equals(Object o) {
        return o instanceof Piece && sameShape((Piece) o);
    }

    @Override
    public int hashCode() {
        return Long.hashCode(mask) * 31 + h * 7 + w;
    }

    /** Все повороты/отражения (без повторов) — для симуляций. */
    public List<Piece> variants() {
        List<Piece> out = new ArrayList<>();
        boolean[][] g = new boolean[h][w];
        for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) g[r][c] = has(r, c);
        for (int flip = 0; flip < 2; flip++) {
            boolean[][] cur = flip == 0 ? g : mirror(g);
            for (int rot = 0; rot < 4; rot++) {
                Piece p = fromGrid(cur);
                if (!out.contains(p)) out.add(p);
                cur = rotate(cur);
            }
        }
        return out;
    }

    private static boolean[][] rotate(boolean[][] g) {
        int h = g.length, w = g[0].length;
        boolean[][] o = new boolean[w][h];
        for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) o[c][h - 1 - r] = g[r][c];
        return o;
    }

    private static boolean[][] mirror(boolean[][] g) {
        int h = g.length, w = g[0].length;
        boolean[][] o = new boolean[h][w];
        for (int r = 0; r < h; r++) for (int c = 0; c < w; c++) o[r][w - 1 - c] = g[r][c];
        return o;
    }
}
