package com.blockhelper.core;

/** Операции над полем 8x8, упакованным в long: бит row*8+col = клетка занята. */
public final class Bits {
    public static final int N = 8;
    public static final long COL0 = 0x0101010101010101L;
    public static final long COL7 = COL0 << 7;
    public static final long NOT_COL0 = ~COL0;
    public static final long NOT_COL7 = ~COL7;
    public static final long ROW0 = 0xFFL;
    public static final long[] ROW = new long[N];
    public static final long[] COL = new long[N];

    static {
        for (int i = 0; i < N; i++) {
            ROW[i] = ROW0 << (i * N);
            COL[i] = COL0 << i;
        }
    }

    private Bits() {
    }

    /** Маска всех заполненных рядов и столбцов. */
    public static long fullLines(long b) {
        long m = 0;
        for (int i = 0; i < N; i++) {
            if ((b & ROW[i]) == ROW[i]) m |= ROW[i];
            if ((b & COL[i]) == COL[i]) m |= COL[i];
        }
        return m;
    }

    /** Количество заполненных рядов+столбцов. */
    public static int countLines(long b) {
        int n = 0;
        for (int i = 0; i < N; i++) {
            if ((b & ROW[i]) == ROW[i]) n++;
            if ((b & COL[i]) == COL[i]) n++;
        }
        return n;
    }

    public static boolean get(long b, int r, int c) {
        return ((b >>> (r * N + c)) & 1L) != 0;
    }

    public static long set(long b, int r, int c) {
        return b | (1L << (r * N + c));
    }

    /** Бит (r,c) установлен, если в x установлен сосед слева (r,c-1). */
    public static long fromLeft(long x) {
        return (x << 1) & NOT_COL0;
    }

    /** Бит (r,c) установлен, если в x установлен сосед справа (r,c+1). */
    public static long fromRight(long x) {
        return (x >>> 1) & NOT_COL7;
    }

    /** Сосед сверху (r-1,c). */
    public static long fromUp(long x) {
        return x << N;
    }

    /** Сосед снизу (r+1,c). */
    public static long fromDown(long x) {
        return x >>> N;
    }

    public static String toString(long b) {
        StringBuilder sb = new StringBuilder();
        for (int r = 0; r < N; r++) {
            for (int c = 0; c < N; c++) sb.append(get(b, r, c) ? '#' : '.');
            sb.append('\n');
        }
        return sb.toString();
    }

    public static long parse(String... rows) {
        long b = 0;
        for (int r = 0; r < rows.length; r++) {
            for (int c = 0; c < rows[r].length() && c < N; c++) {
                if (rows[r].charAt(c) == '#') b = set(b, r, c);
            }
        }
        return b;
    }
}
