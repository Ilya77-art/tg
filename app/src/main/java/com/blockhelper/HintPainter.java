package com.blockhelper;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;

import com.blockhelper.core.Recognizer;
import com.blockhelper.core.Solver;

/**
 * Рисует подсказку: контуры клеток, куда ставить фигуры, и номера по порядку.
 * Контуры рисуются только у краёв клеток, а номера в углу — середина клеток остаётся
 * нетронутой, чтобы подсказка не мешала распознаванию следующих кадров.
 */
final class HintPainter {
    static final int[] COLORS = {0xFF00C853, 0xFFFF6D00, 0xFF2962FF};

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint shadow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint text = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();

    HintPainter() {
        stroke.setStyle(Paint.Style.STROKE);
        shadow.setStyle(Paint.Style.STROKE);
        shadow.setColor(0x99000000);
        fill.setStyle(Paint.Style.FILL);
        text.setColor(0xFFFFFFFF);
        text.setTextAlign(Paint.Align.CENTER);
        text.setFakeBoldText(true);
    }

    /**
     * @param sx,sy масштаб «пиксели скриншота -> пиксели холста»
     * @param ox,oy сдвиг (вычитается после масштабирования)
     * @param onlyFirst рисовать только первый ход (автоигра)
     */
    void draw(Canvas cv, Recognizer.Frame f, Solver.Plan plan, float sx, float sy, float ox, float oy, boolean onlyFirst) {
        if (f == null || plan == null) return;
        Recognizer.Layout L = f.layout;
        float cw = (float) L.cellW() * sx, ch = (float) L.cellH() * sy;
        float cell = Math.min(cw, ch);
        stroke.setStrokeWidth(cell * 0.075f);
        shadow.setStrokeWidth(cell * 0.12f);
        text.setTextSize(cell * 0.19f);
        int n = 0;
        for (Solver.Move m : plan.moves) {
            int color = COLORS[n % COLORS.length];
            stroke.setColor(color);
            fill.setColor(color);
            float bx = L.x0 * sx - ox, by = L.y0 * sy - oy;
            int firstR = -1, firstC = -1;
            for (int r = 0; r < m.piece.h; r++) {
                for (int c = 0; c < m.piece.w; c++) {
                    if (!m.piece.has(r, c)) continue;
                    if (firstR < 0) {
                        firstR = r;
                        firstC = c;
                    }
                    float x = bx + (m.col + c) * cw, y = by + (m.row + r) * ch;
                    rect.set(x + cw * 0.11f, y + ch * 0.11f, x + cw * 0.89f, y + ch * 0.89f);
                    cv.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, shadow);
                    cv.drawRoundRect(rect, cell * 0.14f, cell * 0.14f, stroke);
                }
            }
            // номер в верхнем левом углу первой клетки
            float bxN = bx + (m.col + firstC) * cw + cw * 0.20f, byN = by + (m.row + firstR) * ch + ch * 0.20f;
            badge(cv, bxN, byN, cell * 0.12f, String.valueOf(n + 1), color);

            // номер под фигурой в лотке (ниже лотка, чтобы не мешать распознаванию)
            Recognizer.Slot sl = f.slots[m.slot];
            if (sl != null) {
                float tx = (sl.bx0 + sl.bx1) / 2f * sx - ox;
                float ty = L.trayY1 * sy - oy + cell * 0.32f;
                text.setTextSize(cell * 0.3f);
                badge(cv, tx, ty, cell * 0.22f, String.valueOf(n + 1), color);
                text.setTextSize(cell * 0.19f);
            }
            n++;
            if (onlyFirst) break;
        }
    }

    private void badge(Canvas cv, float cx, float cy, float r, String s, int color) {
        fill.setColor(0x99000000);
        cv.drawCircle(cx, cy, r * 1.15f, fill);
        fill.setColor(color);
        cv.drawCircle(cx, cy, r, fill);
        Paint.FontMetrics fm = text.getFontMetrics();
        cv.drawText(s, cx, cy - (fm.ascent + fm.descent) / 2, text);
    }

    /** Отладочная отрисовка распознанного: рамки поля/лотка и точки в клетках. */
    void drawDebug(Canvas cv, Recognizer.Frame f) {
        Recognizer.Layout L = f.layout;
        Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(2, (float) L.cell() * 0.03f));
        p.setColor(0xFFFF1744);
        cv.drawRect(L.x0, L.y0, L.x1, L.y1, p);
        cv.drawRect(L.x0, L.trayY0, L.x1, L.trayY1, p);
        for (Recognizer.Slot s : f.slots) if (s != null) cv.drawRect(s.bx0, s.by0, s.bx1, s.by1, p);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        float rad = (float) L.cell() * 0.07f;
        for (int r = 0; r < 8; r++) {
            for (int c = 0; c < 8; c++) {
                boolean on = com.blockhelper.core.Bits.get(f.board, r, c);
                dot.setColor(on ? 0xFF000000 : 0xFFFFFFFF);
                cv.drawCircle((float) L.cellX(c + 0.5), (float) L.cellY(r + 0.5), rad, dot);
            }
        }
    }
}
