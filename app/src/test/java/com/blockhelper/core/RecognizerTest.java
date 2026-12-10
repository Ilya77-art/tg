package com.blockhelper.core;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/** Распознавание на реальных скриншотах игры (tools/samples). */
public class RecognizerTest {
    @Test
    public void midTurnScreenshot() throws Exception {
        TestImages.Img s = TestImages.load("game_midturn.jpg");
        Recognizer r = new Recognizer();
        Recognizer.Layout L = r.detect(s.px, s.w, s.h);
        assertNotNull(L);
        assertEquals(40, L.x0, 2);
        assertEquals(857, L.x1, 2);
        assertEquals(357, L.y0, 2);
        assertEquals(1174, L.y1, 2);
        Recognizer.Frame f = r.parse(s.px, s.w, s.h, L);
        long expected = Bits.parse(
                "##......",
                "#.......",
                "#.......",
                "........",
                "........",
                "..###...",
                ".###....",
                "##......");
        assertEquals(Bits.toString(expected), Bits.toString(f.board));
        assertEquals(Piece.of("##", "#.", "#."), f.slots[0].piece);
        assertEquals(Piece.of("..#", "###"), f.slots[1].piece);
        assertEquals(Piece.of(".#", ".#", "##"), f.slots[2].piece);

        Solver.Plan p = new Solver(new Evaluator()).solve(f.board, f.pieces());
        assertTrue(p.complete());
        assertTrue("в этой позиции можно сжечь нижний ряд", p.totalLines() >= 1);
    }

    @Test
    public void startScreenshot() throws Exception {
        TestImages.Img s = TestImages.load("game_start.jpg");
        Recognizer r = new Recognizer();
        Recognizer.Layout L = r.detect(s.px, s.w, s.h);
        assertNotNull(L);
        Recognizer.Frame f = r.parse(s.px, s.w, s.h, L);
        assertEquals(0L, f.board);
        assertEquals(Piece.of("###", ".#."), f.slots[0].piece);
        assertEquals(Piece.of("##", "#.", "#."), f.slots[1].piece);
        assertEquals(Piece.of(".##", "##."), f.slots[2].piece);
    }

    @Test
    public void worksAtPhoneResolution() throws Exception {
        TestImages.Img src = TestImages.load("game_midturn.jpg");
        for (int w : new int[]{720, 1080, 1220, 1440}) {
            TestImages.Img s = TestImages.scale(src, w, Math.round(src.h * (float) w / src.w));
            Recognizer r = new Recognizer();
            Recognizer.Layout L = r.detect(s.px, s.w, s.h);
            assertNotNull("width " + w, L);
            Recognizer.Frame f = r.parse(s.px, s.w, s.h, L);
            assertEquals("width " + w, 12, Long.bitCount(f.board));
            assertEquals("width " + w, 3, f.pieceCount());
            assertEquals("width " + w, Piece.of("..#", "###"), f.slots[1].piece);
        }
    }
}
