package com.blockhelper.core;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Полный перебор: все порядки выставления оставшихся фигур и все их позиции,
 * с учётом сгорания рядов/столбцов после каждой фигуры. Итог оценивается {@link Evaluator}.
 */
public final class Solver {
    /** Штраф за каждую фигуру, которую не удалось поставить (почти проигрыш). */
    public static final double UNPLACED = 10000;

    public static final class Move {
        /** Номер слота в лотке (0..2). */
        public final int slot;
        public final Piece piece;
        /** Верхний левый угол фигуры на поле. */
        public final int row, col;
        public final long before, after;
        /** Сколько линий сгорело этим ходом. */
        public final int lines;

        Move(int slot, Piece piece, int row, int col, long before, long after, int lines) {
            this.slot = slot;
            this.piece = piece;
            this.row = row;
            this.col = col;
            this.before = before;
            this.after = after;
            this.lines = lines;
        }

        @Override
        public String toString() {
            return "slot " + (slot + 1) + " -> (" + row + "," + col + ")" + (lines > 0 ? " lines=" + lines : "");
        }
    }

    public static final class Plan {
        public final List<Move> moves;
        public final double value;
        /** Сколько фигур удалось поставить и сколько было. */
        public final int placed, total;

        Plan(List<Move> moves, double value, int total) {
            this.moves = Collections.unmodifiableList(moves);
            this.value = value;
            this.placed = moves.size();
            this.total = total;
        }

        public boolean complete() {
            return placed == total;
        }

        /** План из готовых ходов (например, один пробный ход автоигры). */
        public static Plan of(List<Move> moves, double value, int total) {
            return new Plan(new ArrayList<>(moves), value, total);
        }

        public int totalLines() {
            int n = 0;
            for (Move m : moves) n += m.lines;
            return n;
        }
    }

    private final Evaluator ev;
    private Piece[] slots;
    private final LongDoubleMap[] memo = new LongDoubleMap[8];
    private final LongDoubleMap evalCache = new LongDoubleMap(1 << 14);

    public Solver(Evaluator ev) {
        this.ev = ev;
        for (int i = 0; i < memo.length; i++) memo[i] = new LongDoubleMap(1 << 10);
    }

    public Evaluator evaluator() {
        return ev;
    }

    /**
     * @param board занятые клетки
     * @param slotPieces фигуры в лотке по слотам (null — слот пуст), до 3 штук
     */
    public synchronized Plan solve(long board, Piece[] slotPieces) {
        slots = new Piece[3];
        int remaining = 0;
        int total = 0;
        for (int i = 0; i < 3 && i < slotPieces.length; i++) {
            slots[i] = slotPieces[i];
            if (slotPieces[i] != null) {
                remaining |= 1 << i;
                total++;
            }
        }
        for (LongDoubleMap m : memo) m.clear();
        evalCache.clear();

        List<Move> moves = new ArrayList<>();
        double value = best(board, remaining);
        long b = board;
        int rem = remaining;
        // восстановление лучшей последовательности по таблице
        while (true) {
            Move bestMove = null;
            double bestVal = Double.NEGATIVE_INFINITY;
            int bestSlot = -1;
            for (int i = 0; i < 3; i++) {
                if ((rem & (1 << i)) == 0 || duplicateBlocked(i, rem)) continue;
                Piece p = slots[i];
                for (int k = 0; k < p.placeMask.length; k++) {
                    long pm = p.placeMask[k];
                    if ((b & pm) != 0) continue;
                    long nb = b | pm;
                    long full = Bits.fullLines(nb);
                    int lines = full == 0 ? 0 : Bits.countLines(nb);
                    long after = nb & ~full;
                    double v = ev.lineReward(lines) + best(after, rem & ~(1 << i));
                    if (v > bestVal + 1e-9) {
                        bestVal = v;
                        bestSlot = i;
                        bestMove = new Move(i, p, p.placeRow[k], p.placeCol[k], b, after, lines);
                    }
                }
            }
            if (bestMove == null) break;
            moves.add(bestMove);
            b = bestMove.after;
            rem &= ~(1 << bestSlot);
        }
        return new Plan(moves, value, total);
    }

    /** Одинаковые фигуры переставлять между собой бессмысленно: ставим сначала меньший слот. */
    private boolean duplicateBlocked(int i, int rem) {
        for (int j = 0; j < i; j++) {
            if ((rem & (1 << j)) != 0 && slots[j].sameShape(slots[i])) return true;
        }
        return false;
    }

    private double best(long b, int rem) {
        if (rem == 0) return evalCached(b);
        LongDoubleMap m = memo[rem];
        double cached = m.get(b);
        if (!Double.isNaN(cached)) return cached;
        double bestVal = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 3; i++) {
            if ((rem & (1 << i)) == 0 || duplicateBlocked(i, rem)) continue;
            Piece p = slots[i];
            int nrem = rem & ~(1 << i);
            for (int k = 0; k < p.placeMask.length; k++) {
                long pm = p.placeMask[k];
                if ((b & pm) != 0) continue;
                long nb = b | pm;
                long full = Bits.fullLines(nb);
                double v;
                if (full == 0) {
                    v = best(nb, nrem);
                } else {
                    v = ev.lineReward(Bits.countLines(nb)) + best(nb & ~full, nrem);
                }
                if (v > bestVal) bestVal = v;
            }
        }
        if (bestVal == Double.NEGATIVE_INFINITY) {
            // ни одна из оставшихся фигур не помещается
            bestVal = evalCached(b) - UNPLACED * Integer.bitCount(rem);
        }
        m.put(b, bestVal);
        return bestVal;
    }

    private double evalCached(long b) {
        double v = evalCache.get(b);
        if (Double.isNaN(v)) {
            v = ev.eval(b);
            evalCache.put(b, v);
        }
        return v;
    }

    /** Результат постановки фигуры (с очисткой линий) или -1L-флаг через массив. */
    public static long place(long board, Piece p, int r, int c, int[] linesOut) {
        long pm = p.at(r, c);
        long nb = board | pm;
        long full = Bits.fullLines(nb);
        if (linesOut != null) linesOut[0] = full == 0 ? 0 : Bits.countLines(nb);
        return nb & ~full;
    }

    public static boolean canPlace(long board, Piece p, int r, int c) {
        return p.fits(r, c) && (board & p.at(r, c)) == 0;
    }

    public static boolean canPlaceAnywhere(long board, Piece p) {
        for (long pm : p.placeMask) if ((board & pm) == 0) return true;
        return false;
    }
}
