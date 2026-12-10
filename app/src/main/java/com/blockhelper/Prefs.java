package com.blockhelper;

import android.content.Context;
import android.content.SharedPreferences;

import com.blockhelper.core.DragModel;

/** Настройки и сохранённая калибровка. */
final class Prefs {
    private final SharedPreferences sp;

    Prefs(Context c) {
        sp = c.getSharedPreferences("bot", Context.MODE_PRIVATE);
    }

    /** Длительность перемещения фигуры, мс. */
    int dragMs() {
        return sp.getInt("dragMs", 450);
    }

    void dragMs(int v) {
        sp.edit().putInt("dragMs", v).apply();
    }

    /** Пауза после хода (анимации игры), мс. */
    int settleMs() {
        return sp.getInt("settleMs", 500);
    }

    void settleMs(int v) {
        sp.edit().putInt("settleMs", v).apply();
    }

    /** Перетаскивание с удержанием в начале и в конце (совместимее с играми). */
    boolean holdDrag() {
        return sp.getBoolean("holdDrag", true);
    }

    void holdDrag(boolean v) {
        sp.edit().putBoolean("holdDrag", v).apply();
    }

    int panelX() {
        return sp.getInt("panelX", 24);
    }

    int panelY() {
        return sp.getInt("panelY", -1);
    }

    void panelPos(int x, int y) {
        sp.edit().putInt("panelX", x).putInt("panelY", y).apply();
    }

    void loadDrag(DragModel d) {
        if (!sp.contains("d_loX")) {
            d.reset();
            return;
        }
        d.set(sp.getFloat("d_loX", 0), sp.getFloat("d_hiX", 0), sp.getFloat("d_loY", 0), sp.getFloat("d_hiY", 0), sp.getInt("d_obs", 0));
    }

    void saveDrag(DragModel d) {
        sp.edit()
                .putFloat("d_loX", (float) d.loX).putFloat("d_hiX", (float) d.hiX)
                .putFloat("d_loY", (float) d.loY).putFloat("d_hiY", (float) d.hiY)
                .putInt("d_obs", d.observations)
                .apply();
    }

    void resetDrag() {
        sp.edit().remove("d_loX").remove("d_hiX").remove("d_loY").remove("d_hiY").remove("d_obs").apply();
    }

    /** Сдвинуть калибровку вручную (в клетках). */
    void nudgeDrag(double dx, double dy) {
        DragModel d = new DragModel();
        loadDrag(d);
        d.set(d.loX + dx, d.hiX + dx, d.loY + dy, d.hiY + dy, d.observations);
        saveDrag(d);
    }

    String dragText() {
        DragModel d = new DragModel();
        loadDrag(d);
        return d.toString();
    }
}
