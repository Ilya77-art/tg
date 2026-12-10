package com.blockhelper.core;

import static org.junit.Assert.assertTrue;

import org.junit.Test;

import java.util.Random;

/**
 * Симуляция игры, которая рисует фигуру со смещением от пальца: бот должен откалиброваться
 * за первые ходы и дальше ставить фигуры точно.
 */
public class DragModelTest {
    private static final Recognizer.Layout L = new Recognizer.Layout(40, 357, 857, 1174, 1215, 1422, 898, 2000);

    /** Куда встанет фигура, если отпустить палец в (fx, fy), при истинном смещении (dx, dy) клеток. */
    private static int[] land(Piece p, double fx, double fy, double dx, double dy) {
        double cx = fx + dx * L.cellW(), cy = fy + dy * L.cellH();
        int c = (int) Math.round((cx - L.x0) / L.cellW() - p.w / 2.0);
        int r = (int) Math.round((cy - L.y0) / L.cellH() - p.h / 2.0);
        return new int[]{r, c};
    }

    @Test
    public void convergesForManyOffsets() {
        Random rnd = new Random(1);
        Solver solver = new Solver(new Evaluator());
        int totalMisses = 0, totalMoves = 0;
        for (int trial = 0; trial < 60; trial++) {
            double dx = rnd.nextDouble() * 1.6 - 0.8;
            double dy = -rnd.nextDouble() * 3.0 + 0.4; // от +0.4 до -2.6 клетки (над пальцем)
            DragModel dm = new DragModel();
            long board = 0;
            int misses = 0;
            for (int turn = 0; turn < 40; turn++) {
                Piece[] tray = {randomPiece(rnd), randomPiece(rnd), randomPiece(rnd)};
                for (int k = 0; k < 3; k++) {
                    Solver.Plan plan = solver.solve(board, tray);
                    if (plan.moves.isEmpty()) break;
                    Solver.Move m = dm.calibrated() ? plan.moves.get(0) : BotLogic.safeMove(board, tray);
                    double ex = dm.estX(), ey = dm.estY();
                    double[] f = DragModel.finger(L, m.piece, m.row, m.col, ex, ey);
                    int[] at = land(m.piece, f[0], f[1], dx, dy);
                    totalMoves++;
                    if (!Solver.canPlace(board, m.piece, at[0], at[1])) {
                        dm.failed();
                        misses++;
                        k--;
                        if (misses > 20) break;
                        continue;
                    }
                    if (at[0] != m.row || at[1] != m.col) misses++;
                    board = Solver.place(board, m.piece, at[0], at[1], null);
                    dm.observe(m.row, m.col, at[0], at[1], ex, ey);
                    tray[m.slot] = null;
                }
                if (misses > 20) break;
            }
            assertTrue("dx=" + dx + " dy=" + dy + " misses=" + misses, misses <= 2);
            totalMisses += misses;
        }
        System.out.println("moves=" + totalMoves + " misses=" + totalMisses);
    }

    private static final Piece[] SET = {
            Piece.of("#"), Piece.of("##"), Piece.of("#", "#"), Piece.of("###"), Piece.of("##", "##"),
            Piece.of("###", ".#."), Piece.of("##", "#.", "#."), Piece.of(".##", "##."), Piece.of("..#", "###"),
            Piece.of("####"), Piece.of("#", "#", "#", "#")};

    private static Piece randomPiece(Random r) {
        return SET[r.nextInt(SET.length)];
    }
}
