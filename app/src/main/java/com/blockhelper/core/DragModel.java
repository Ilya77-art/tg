package com.blockhelper.core;

/**
 * Модель перетаскивания: при перетаскивании игра рисует фигуру со смещением относительно пальца
 * (обычно чуть выше). Считаем, что центр фигуры = палец + (dx, dy) * размер клетки.
 * Смещение неизвестно заранее, поэтому храним интервалы допустимых значений (в клетках) и
 * сужаем их по наблюдениям: куда целились и куда фигура реально встала.
 */
public final class DragModel {
    public static final double[] GUESS_Y = {-1.0, 0.5, -2.5, 1.5, -3.5};

    public double loX, hiX, loY, hiY;
    public int observations;
    /** Сколько раз подряд перетаскивание ни к чему не привело. */
    public int failures;

    public DragModel() {
        reset();
    }

    public void reset() {
        setGuess(0, GUESS_Y[0]);
        observations = 0;
        failures = 0;
    }

    private void setGuess(double x, double y) {
        loX = x - 1.5;
        hiX = x + 1.5;
        loY = y - 1.5;
        hiY = y + 1.5;
    }

    public void set(double loX, double hiX, double loY, double hiY, int observations) {
        this.loX = loX;
        this.hiX = hiX;
        this.loY = loY;
        this.hiY = hiY;
        this.observations = observations;
    }

    /** Смещение известно с точностью до полуклетки — можно попадать в любую клетку. */
    public boolean calibrated() {
        return hiX - loX <= 1.0001 && hiY - loY <= 1.0001;
    }

    public double estX() {
        return (loX + hiX) / 2;
    }

    public double estY() {
        return (loY + hiY) / 2;
    }

    /** Точка экрана, куда отпустить палец, чтобы фигура встала верхним левым углом в (row,col). */
    public double[] finger(Recognizer.Layout L, Piece p, int row, int col) {
        return finger(L, p, row, col, estX(), estY());
    }

    public static double[] finger(Recognizer.Layout L, Piece p, int row, int col, double ex, double ey) {
        double cx = L.cellX(col + p.w / 2.0), cy = L.cellY(row + p.h / 2.0);
        return new double[]{cx - ex * L.cellW(), cy - ey * L.cellH()};
    }

    /**
     * Фигура, которую ставили в (aimRow, aimCol) с оценкой смещения (usedX, usedY),
     * встала в (landRow, landCol).
     */
    public void observe(int aimRow, int aimCol, int landRow, int landCol, double usedX, double usedY) {
        int kx = landCol - aimCol, ky = landRow - aimRow;
        double[] x = intersect(loX, hiX, usedX + kx - 0.5, usedX + kx + 0.5);
        double[] y = intersect(loY, hiY, usedY + ky - 0.5, usedY + ky + 0.5);
        loX = x[0];
        hiX = x[1];
        loY = y[0];
        hiY = y[1];
        observations++;
        failures = 0;
    }

    private static double[] intersect(double lo, double hi, double nlo, double nhi) {
        double a = Math.max(lo, nlo), b = Math.min(hi, nhi);
        if (a > b - 1e-6) return new double[]{nlo, nhi}; // противоречие — верим новому наблюдению
        return new double[]{a, b};
    }

    /** Перетаскивание не сработало (фигура вернулась в лоток). */
    public void failed() {
        failures++;
        if (!calibrated()) {
            setGuess(0, GUESS_Y[failures % GUESS_Y.length]);
        } else if (failures >= 2) {
            // откалиброванная модель дважды промахнулась — расширяем интервалы
            double x = estX(), y = estY();
            loX = x - 1.5;
            hiX = x + 1.5;
            loY = y - 1.5;
            hiY = y + 1.5;
        }
    }

    @Override
    public String toString() {
        return String.format(java.util.Locale.US, "dx=%.2f dy=%.2f %s", estX(), estY(), calibrated() ? "(откалибровано)" : "(не откалибровано)");
    }
}
