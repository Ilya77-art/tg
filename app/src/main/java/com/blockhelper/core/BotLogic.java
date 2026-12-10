package com.blockhelper.core;

/** Вспомогательная логика автоигры, не зависящая от Android. */
public final class BotLogic {
    private BotLogic() {
    }

    /**
     * Куда встала фигура: ищем позицию, после постановки в которую (и сгорания линий) поле
     * совпадает с наблюдаемым. Если вариантов несколько — ближайший к (prefRow, prefCol).
     *
     * @return {row, col} или null
     */
    public static int[] findLanding(long before, Piece p, long after, int prefRow, int prefCol) {
        int[] best = null;
        int bestD = Integer.MAX_VALUE;
        for (int k = 0; k < p.placeMask.length; k++) {
            long pm = p.placeMask[k];
            if ((before & pm) != 0) continue;
            long nb = before | pm;
            long res = nb & ~Bits.fullLines(nb);
            if (res != after) continue;
            int r = p.placeRow[k], c = p.placeCol[k];
            int d = Math.abs(r - prefRow) + Math.abs(c - prefCol);
            if (d < bestD) {
                bestD = d;
                best = new int[]{r, c};
            }
        }
        return best;
    }

    /**
     * Ход для калибровки: такая постановка, рядом с которой (сдвиги до ±2 клеток) фигура
     * тоже помещается — тогда даже при неверной оценке смещения фигура встанет на поле.
     */
    public static Solver.Move safeMove(long board, Piece[] slots) {
        Solver.Move best = null;
        double bestScore = Double.NEGATIVE_INFINITY;
        for (int s = 0; s < slots.length; s++) {
            Piece p = slots[s];
            if (p == null) continue;
            for (int k = 0; k < p.placeMask.length; k++) {
                if ((board & p.placeMask[k]) != 0) continue;
                int r = p.placeRow[k], c = p.placeCol[k];
                int tol = 0;
                for (int dr = -2; dr <= 2; dr++) {
                    for (int dc = -2; dc <= 2; dc++) {
                        if ((dr != 0 || dc != 0) && Solver.canPlace(board, p, r + dr, c + dc)) tol++;
                    }
                }
                double cr = r + p.h / 2.0 - 4, cc = c + p.w / 2.0 - 4;
                double score = tol * 10 - Math.hypot(cr, cc) - p.cells * 0.5;
                if (score > bestScore) {
                    bestScore = score;
                    int[] lines = new int[1];
                    long after = Solver.place(board, p, r, c, lines);
                    best = new Solver.Move(s, p, r, c, board, after, lines[0]);
                }
            }
        }
        return best;
    }
}
