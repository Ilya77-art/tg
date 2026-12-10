package com.blockhelper.core;

import static com.blockhelper.core.Bits.fromDown;
import static com.blockhelper.core.Bits.fromLeft;
import static com.blockhelper.core.Bits.fromRight;
import static com.blockhelper.core.Bits.fromUp;

/**
 * Оценка позиции: чем больше, тем лучше. Главная цель — выживание (поле должно
 * оставаться «удобным» для любых будущих фигур) плюс награда за сожжённые линии.
 */
public final class Evaluator {
    /** Свободная клетка. */
    public double wEmpty = 1.6;
    /** Изолированная пустая клетка (все 4 соседа заняты или стена). */
    public double wHole = 0.0;
    /** Пустая клетка, у которой лишь один пустой сосед (тупик). */
    public double wDeadEnd = 0.9;
    /** Граница «занято/пусто» внутри поля. */
    public double wEdge = 1.536;
    /** Граница «пусто/стена»: штраф за пустые клетки у края (поощряет заполнять края). */
    public double wWallEdge = 0.15;
    /** Нет места под квадрат 3x3. */
    public double wNo3x3 = 28.8;
    /** Нет места под линию 1x5 (горизонтальную/вертикальную). */
    public double wNoLine5 = 14.4;
    /** Нет места под линию 1x4. */
    public double wNoLine4 = 6.0;
    /** Нет места под квадрат 2x2. */
    public double wNo2x2 = 14.0;
    /** Нет места под большой уголок 3x3 (за каждую ориентацию). */
    public double wNoBigL = 4.0;
    /** Небольшая награда за количество мест под 3x3 (логарифмическая). */
    public double wRoom = 1.92;
    /** Награда за каждую линию (подбором выяснилось, что выживанию она не помогает: линии и так дают свободные клетки). */
    public double wLine = 0.0;
    /** Дополнительная награда за одновременное сжигание нескольких линий (за каждую сверх первой). */
    public double wMulti = 0.0;

    public Evaluator copy() {
        Evaluator e = new Evaluator();
        e.wEmpty = wEmpty;
        e.wHole = wHole;
        e.wDeadEnd = wDeadEnd;
        e.wEdge = wEdge;
        e.wWallEdge = wWallEdge;
        e.wNo3x3 = wNo3x3;
        e.wNoLine5 = wNoLine5;
        e.wNoLine4 = wNoLine4;
        e.wNo2x2 = wNo2x2;
        e.wNoBigL = wNoBigL;
        e.wRoom = wRoom;
        e.wLine = wLine;
        e.wMulti = wMulti;
        return e;
    }

    public double lineReward(int lines) {
        if (lines <= 0) return 0;
        return wLine * lines + wMulti * lines * (lines - 1) / 2.0;
    }

    public double eval(long b) {
        long e = ~b;
        int empty = Long.bitCount(e);

        long l = fromLeft(e), r = fromRight(e), u = fromUp(e), d = fromDown(e);
        // число пустых соседей не считаем точно — только 0 или 1
        long any = l | r | u | d;
        long holes = e & ~any;
        // ровно один пустой сосед: any и нет двух
        long two = (l & r) | (l & u) | (l & d) | (r & u) | (r & d) | (u & d);
        long deadEnds = e & any & ~two;

        int edges = Long.bitCount((b ^ (b >>> 1)) & Bits.NOT_COL7) + Long.bitCount((b ^ (b >>> 8)) & 0x00FFFFFFFFFFFFFFL);
        long border = Bits.ROW[0] | Bits.ROW[7] | Bits.COL[0] | Bits.COL[7];
        int wallEdges = Long.bitCount(e & border) + Long.bitCount(e & (Bits.ROW[0] & Bits.COL[0] | Bits.ROW[0] & Bits.COL[7] | Bits.ROW[7] & Bits.COL[0] | Bits.ROW[7] & Bits.COL[7]));

        // горизонтальные отрезки пустых клеток длиной 2..5 (бит (r,c) — начало отрезка)
        long h2 = e & fromRight(e);
        long h3 = h2 & fromRight(fromRight(e));
        long h4 = h3 & fromRight(fromRight(fromRight(e)));
        long h5 = h4 & fromRight(fromRight(fromRight(fromRight(e))));
        long v2 = e & fromDown(e);
        long v4 = v2 & fromDown(fromDown(v2));
        long v5 = v4 & fromDown(fromDown(fromDown(fromDown(e))));
        long sq2 = h2 & fromDown(h2);
        long sq3 = h3 & fromDown(h3) & fromDown(fromDown(h3));
        int n3 = Long.bitCount(sq3);

        double s = wEmpty * empty
                - wHole * Long.bitCount(holes)
                - wDeadEnd * Long.bitCount(deadEnds)
                - wEdge * edges
                - wWallEdge * wallEdges;
        if (n3 == 0) s -= wNo3x3;
        else s += wRoom * Math.log(1 + n3);
        if (h5 == 0) s -= wNoLine5;
        if (v5 == 0) s -= wNoLine5;
        if (h4 == 0) s -= wNoLine4;
        if (v4 == 0) s -= wNoLine4;
        if (sq2 == 0) s -= wNo2x2;
        if (n3 == 0) {
            // большие уголки 3x3 (5 клеток): проверяем, только если 3x3 не помещается
            long top = h3, left = v3(e);
            long bigL1 = top & left;                                  // ┌
            long bigL2 = top & fromRight(fromRight(left));            // ┐
            long bigL3 = left & fromDown(fromDown(top));              // └
            long bigL4 = fromRight(fromRight(left)) & fromDown(fromDown(top)); // ┘
            if (bigL1 == 0) s -= wNoBigL;
            if (bigL2 == 0) s -= wNoBigL;
            if (bigL3 == 0) s -= wNoBigL;
            if (bigL4 == 0) s -= wNoBigL;
        }
        return s;
    }

    private static long v3(long e) {
        return e & fromDown(e) & fromDown(fromDown(e));
    }
}
