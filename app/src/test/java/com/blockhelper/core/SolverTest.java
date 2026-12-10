package com.blockhelper.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class SolverTest {
    @Test
    public void clearsRowAndColumnTogether() {
        long b = Bits.parse(
                "#######.",
                ".......#",
                ".......#",
                ".......#",
                ".......#",
                ".......#",
                ".......#",
                ".......#");
        int[] lines = new int[1];
        long after = Solver.place(b, Piece.of("#"), 0, 7, lines);
        assertEquals(2, lines[0]);
        assertEquals(0L, after);
    }

    @Test
    public void prefersCompletingLine() {
        long b = Bits.parse("####.###");
        Solver.Plan p = new Solver(new Evaluator()).solve(b, new Piece[]{Piece.of("#"), null, null});
        assertEquals(1, p.moves.size());
        assertEquals(0, p.moves.get(0).row);
        assertEquals(4, p.moves.get(0).col);
        assertEquals(1, p.moves.get(0).lines);
    }

    @Test
    public void ordersPiecesSoAllFit() {
        // Почти заполненное поле: решатель должен найти порядок, при котором встают все три фигуры.
        long b = Bits.parse(
                "##.#####",
                "##.#####",
                "#######.",
                "#######.",
                "##..####",
                "##..####",
                "#.######",
                "######..");
        Piece[] tray = {Piece.of("##", "##"), Piece.of("##"), Piece.of("#", "#")};
        Solver.Plan p = new Solver(new Evaluator()).solve(b, tray);
        assertTrue(p.complete());
        long cur = b;
        for (Solver.Move m : p.moves) {
            assertTrue(Solver.canPlace(cur, m.piece, m.row, m.col));
            cur = Solver.place(cur, m.piece, m.row, m.col, null);
            assertEquals(cur, m.after);
        }
    }

    @Test
    public void reportsImpossible() {
        long b = ~0L & ~1L; // свободна одна клетка
        Solver.Plan p = new Solver(new Evaluator()).solve(b, new Piece[]{Piece.of("##"), null, null});
        assertFalse(p.complete());
        assertEquals(0, p.moves.size());
    }

    @Test
    public void landingDetectionHandlesClears() {
        long before = Bits.parse("######..");
        Piece p = Piece.of("##");
        long after = Solver.place(before, p, 0, 6, null);
        int[] land = BotLogic.findLanding(before, p, after, 3, 3);
        assertNotNull(land);
        assertEquals(0, land[0]);
        assertEquals(6, land[1]);
    }

    @Test
    public void variantsOfLShape() {
        assertEquals(8, Piece.of("###", "#..").variants().size());
        assertEquals(1, Piece.of("##", "##").variants().size());
        assertEquals(2, Piece.of("####").variants().size());
    }
}
