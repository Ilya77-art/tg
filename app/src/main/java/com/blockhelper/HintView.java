package com.blockhelper;

import android.content.Context;
import android.graphics.Canvas;
import android.view.View;

import com.blockhelper.core.Recognizer;
import com.blockhelper.core.Solver;

/** Прозрачный слой во весь экран с подсказкой. Не перехватывает касания. */
final class HintView extends View {
    private final HintPainter painter = new HintPainter();
    private final int[] loc = new int[2];
    private Recognizer.Frame frame;
    private Solver.Plan plan;
    private boolean onlyFirst;
    /** Масштаб «скриншот -> экран» (обычно 1). */
    float scaleX = 1f, scaleY = 1f;

    HintView(Context c) {
        super(c);
    }

    void show(Recognizer.Frame f, Solver.Plan p, boolean onlyFirst) {
        frame = f;
        plan = p;
        this.onlyFirst = onlyFirst;
        invalidate();
    }

    void clear() {
        frame = null;
        plan = null;
        invalidate();
    }

    boolean hasHint() {
        return plan != null;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        if (frame == null || plan == null) return;
        getLocationOnScreen(loc);
        painter.draw(canvas, frame, plan, scaleX, scaleY, loc[0], loc[1], onlyFirst);
    }
}
