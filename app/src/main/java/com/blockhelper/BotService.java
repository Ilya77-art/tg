package com.blockhelper;

import android.accessibilityservice.AccessibilityService;
import android.accessibilityservice.GestureDescription;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Point;
import android.hardware.HardwareBuffer;
import android.hardware.display.DisplayManager;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Display;
import android.view.Gravity;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.view.accessibility.AccessibilityEvent;

import com.blockhelper.core.BotLogic;
import com.blockhelper.core.DragModel;
import com.blockhelper.core.Evaluator;
import com.blockhelper.core.Piece;
import com.blockhelper.core.Recognizer;
import com.blockhelper.core.Solver;

import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Служба специальных возможностей: снимает экран (takeScreenshot), показывает панель и подсказки
 * поверх игры, а в режиме автоигры перетаскивает фигуры жестами (dispatchGesture).
 */
public class BotService extends AccessibilityService implements Panel.Listener {
    private static volatile BotService instance;

    static BotService get() {
        return instance;
    }

    private static final int IDLE = 0, LIVE = 1, AUTO = 2;

    private Handler main;
    private ExecutorService worker;
    private ExecutorService shotExec;
    private WindowManager wm;
    private Panel panel;
    private HintView hintView;
    private Prefs prefs;

    private final Recognizer rec = new Recognizer();
    private final Solver solver = new Solver(new Evaluator());
    private final DragModel drag = new DragModel();
    private final AtomicInteger session = new AtomicInteger();
    private volatile int mode = IDLE;
    private volatile Recognizer.Layout layout;
    private long lastShotAt;
    private int[] pxBuf;
    private boolean simpleDrag;
    /** Брать фигуру за клетку, а не за центр габаритов (переключается, если фигура не берётся). */
    private boolean grabByCell;
    private int movesDone, linesDone;

    // ---------------- жизненный цикл ----------------

    @Override
    protected void onServiceConnected() {
        super.onServiceConnected();
        instance = this;
        main = new Handler(Looper.getMainLooper());
        worker = Executors.newSingleThreadExecutor();
        shotExec = Executors.newSingleThreadExecutor();
        prefs = new Prefs(this);
        prefs.loadDrag(drag);
        wm = (WindowManager) getSystemService(WINDOW_SERVICE);
        showPanel();
    }

    @Override
    public void onAccessibilityEvent(AccessibilityEvent event) {
        // события не нужны: всё делается по снимкам экрана
    }

    @Override
    public void onInterrupt() {
        stopAll(null);
    }

    @Override
    public boolean onUnbind(Intent intent) {
        shutdown();
        return super.onUnbind(intent);
    }

    @Override
    public void onDestroy() {
        shutdown();
        super.onDestroy();
    }

    private void shutdown() {
        if (instance == this) instance = null;
        session.incrementAndGet();
        mode = IDLE;
        removeOverlays();
        if (worker != null) worker.shutdownNow();
        if (shotExec != null) shotExec.shutdownNow();
    }

    /** Вызывается из приложения: перечитать настройки (калибровку). */
    void reloadPrefs() {
        main.post(() -> {
            if (mode == AUTO) return;
            prefs.loadDrag(drag);
        });
    }

    // ---------------- окна поверх экрана ----------------

    void showPanel() {
        if (panel != null) return;
        Point real = realSize();

        hintView = new HintView(this);
        WindowManager.LayoutParams hp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                        | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        hp.gravity = Gravity.TOP | Gravity.START;
        hp.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS;
        hp.setFitInsetsTypes(0);
        wm.addView(hintView, hp);

        panel = new Panel(this, this);
        WindowManager.LayoutParams pp = new WindowManager.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        pp.gravity = Gravity.TOP | Gravity.START;
        pp.x = prefs.panelX();
        pp.y = prefs.panelY() >= 0 ? prefs.panelY() : Math.round(real.y * 0.75f);
        panel.wm = wm;
        panel.lp = pp;
        wm.addView(panel, pp);
        refreshButtons();
    }

    boolean panelVisible() {
        return panel != null;
    }

    private void removeOverlays() {
        if (wm == null) return;
        try {
            if (panel != null) wm.removeView(panel);
        } catch (RuntimeException ignored) {
        }
        try {
            if (hintView != null) wm.removeView(hintView);
        } catch (RuntimeException ignored) {
        }
        panel = null;
        hintView = null;
    }

    @SuppressWarnings("deprecation")
    private Point realSize() {
        Point p = new Point();
        DisplayManager dm = getSystemService(DisplayManager.class);
        Display d = dm.getDisplay(Display.DEFAULT_DISPLAY);
        d.getRealSize(p);
        return p;
    }

    private void status(String s) {
        main.post(() -> {
            if (panel != null) panel.setStatus(s);
        });
    }

    private void refreshButtons() {
        main.post(() -> {
            if (panel == null) return;
            panel.setActive(panel.live, mode == LIVE);
            panel.setActive(panel.auto, mode == AUTO);
            panel.auto.setText(mode == AUTO ? "⏸" : "▶");
        });
    }

    private void showHint(Recognizer.Frame f, Solver.Plan plan, boolean onlyFirst) {
        main.post(() -> {
            if (hintView == null) return;
            Point real = realSize();
            hintView.scaleX = real.x / (float) f.layout.screenW;
            hintView.scaleY = real.y / (float) f.layout.screenH;
            hintView.show(f, plan, onlyFirst);
        });
    }

    private void clearHint() {
        main.post(() -> {
            if (hintView != null) hintView.clear();
        });
    }

    // ---------------- кнопки панели ----------------

    @Override
    public void onHint() {
        if (mode == AUTO) return;
        if (mode == IDLE && hintView != null && hintView.hasHint()) {
            hintView.clear();
            panel.setStatus("Подсказка скрыта");
            return;
        }
        int s = startSession(IDLE);
        status("Смотрю на поле…");
        worker.execute(() -> {
            try {
                Recognizer.Frame f = grabStable(s, 4);
                if (s != session.get()) return;
                if (f == null) {
                    status("Не вижу поле игры. Откройте игру и нажмите 💡 ещё раз.");
                    return;
                }
                Solver.Plan plan = solver.solve(f.board, f.pieces());
                showHint(f, plan, false);
                status(describe(plan, f));
            } catch (InterruptedException ignored) {
            }
        });
    }

    @Override
    public void onLive() {
        if (mode == LIVE) {
            stopAll("Подсказки выключены");
            return;
        }
        int s = startSession(LIVE);
        status("Подсказки включены: ставьте фигуры, я пересчитаю");
        worker.execute(() -> liveLoop(s));
    }

    @Override
    public void onAuto() {
        if (mode == AUTO) {
            stopAll("Автоигра остановлена");
            return;
        }
        int s = startSession(AUTO);
        movesDone = 0;
        linesDone = 0;
        status(drag.calibrated() ? "Автоигра: начинаю" : "Автоигра: первый ход пробный (калибровка)");
        worker.execute(() -> autoLoop(s));
    }

    @Override
    public void onClose() {
        stopAll(null);
        removeOverlays();
    }

    @Override
    public void onMoved(int x, int y) {
        prefs.panelPos(x, y);
    }

    private int startSession(int newMode) {
        int s = session.incrementAndGet();
        mode = newMode;
        clearHint();
        refreshButtons();
        return s;
    }

    private void stopAll(String msg) {
        session.incrementAndGet();
        mode = IDLE;
        clearHint();
        refreshButtons();
        if (msg != null) status(msg);
    }

    private void finish(int s, String msg) {
        if (s != session.get()) return;
        stopAll(msg);
    }

    private String describe(Solver.Plan plan, Recognizer.Frame f) {
        if (plan.moves.isEmpty()) return "Ни одна фигура не помещается 😢";
        StringBuilder sb = new StringBuilder("Порядок: ");
        for (int i = 0; i < plan.moves.size(); i++) {
            if (i > 0) sb.append(" → ");
            sb.append("фигура ").append(plan.moves.get(i).slot + 1);
        }
        int lines = plan.totalLines();
        if (lines > 0) sb.append("\nСгорит линий: ").append(lines);
        if (!plan.complete()) sb.append("\n⚠ Все фигуры не помещаются");
        return sb.toString();
    }

    // ---------------- снимок экрана ----------------

    private static final class Shot {
        final int[] px;
        final int w, h;

        Shot(int[] px, int w, int h) {
            this.px = px;
            this.w = w;
            this.h = h;
        }
    }

    /** Нужно ли прятать панель на время снимка (если она перекрывает поле или лоток). */
    private boolean panelOverlapsGame() {
        final boolean[] res = {true};
        runOnMain(() -> {
            if (panel == null) {
                res[0] = false;
                return;
            }
            Recognizer.Layout L = layout;
            if (L == null) return;
            int[] loc = new int[2];
            panel.getLocationOnScreen(loc);
            Point real = realSize();
            float sx = real.x / (float) L.screenW, sy = real.y / (float) L.screenH;
            float gx0 = L.x0 * sx, gx1 = L.x1 * sx, gy0 = L.y0 * sy, gy1 = (L.trayY1 + (float) L.cell() * 0.1f) * sy;
            boolean apart = loc[0] > gx1 || loc[0] + panel.getWidth() < gx0 || loc[1] > gy1 || loc[1] + panel.getHeight() < gy0;
            res[0] = !apart;
        });
        return res[0];
    }

    private void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
            return;
        }
        CountDownLatch l = new CountDownLatch(1);
        main.post(() -> {
            try {
                r.run();
            } finally {
                l.countDown();
            }
        });
        try {
            l.await(2, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private Shot capture() throws InterruptedException {
        for (int attempt = 0; attempt < 3; attempt++) {
            long wait = lastShotAt + 360 - SystemClock.uptimeMillis();
            if (wait > 0) Thread.sleep(wait);
            boolean hide = panelOverlapsGame();
            if (hide) {
                runOnMain(() -> {
                    if (panel != null) panel.setAlpha(0f);
                });
                Thread.sleep(90);
            }
            final Shot[] out = new Shot[1];
            final int[] err = {0};
            CountDownLatch latch = new CountDownLatch(1);
            takeScreenshot(Display.DEFAULT_DISPLAY, shotExec, new TakeScreenshotCallback() {
                @Override
                public void onSuccess(ScreenshotResult r) {
                    HardwareBuffer hb = r.getHardwareBuffer();
                    try {
                        Bitmap hw = Bitmap.wrapHardwareBuffer(hb, r.getColorSpace());
                        if (hw != null) {
                            Bitmap sw = hw.copy(Bitmap.Config.ARGB_8888, false);
                            hw.recycle();
                            int w = sw.getWidth(), h = sw.getHeight();
                            int[] px = pxBuf != null && pxBuf.length == w * h ? pxBuf : new int[w * h];
                            pxBuf = px;
                            sw.getPixels(px, 0, w, 0, 0, w, h);
                            sw.recycle();
                            out[0] = new Shot(px, w, h);
                        }
                    } catch (Throwable t) {
                        err[0] = -1;
                    } finally {
                        hb.close();
                        latch.countDown();
                    }
                }

                @Override
                public void onFailure(int errorCode) {
                    err[0] = errorCode;
                    latch.countDown();
                }
            });
            latch.await(4, TimeUnit.SECONDS);
            lastShotAt = SystemClock.uptimeMillis();
            if (hide) {
                runOnMain(() -> {
                    if (panel != null) panel.setAlpha(1f);
                });
            }
            if (out[0] != null) return out[0];
            if (err[0] == ERROR_TAKE_SCREENSHOT_SECURE_WINDOW) {
                status("Игра запрещает снимки экрана (защищённое окно)");
                return null;
            }
            Thread.sleep(300);
        }
        status("Не удалось сделать снимок экрана");
        return null;
    }

    /** Снимок + распознавание. null — поле не найдено. */
    private Recognizer.Frame grab() throws InterruptedException {
        Shot s = capture();
        if (s == null) return null;
        Recognizer.Layout L = rec.detect(s.px, s.w, s.h);
        if (L == null) return null;
        layout = L;
        return rec.parse(s.px, s.w, s.h, L);
    }

    /** Ждём, пока картинка перестанет меняться (анимации), — два одинаковых кадра подряд. */
    private Recognizer.Frame grabStable(int s, int tries) throws InterruptedException {
        Recognizer.Frame prev = grab();
        for (int i = 0; i < tries && s == session.get(); i++) {
            Recognizer.Frame cur = grab();
            if (cur != null && cur.sameAs(prev)) return cur;
            prev = cur;
        }
        return null;
    }

    // ---------------- постоянные подсказки ----------------

    private void liveLoop(int s) {
        Recognizer.Frame prev = null, shown = null;
        int misses = 0;
        try {
            while (s == session.get()) {
                Recognizer.Frame f = grab();
                if (s != session.get()) return;
                if (f == null) {
                    if (++misses == 3) {
                        clearHint();
                        shown = null;
                        status("Не вижу поле игры…");
                    }
                } else {
                    misses = 0;
                    if (prev != null && f.sameAs(prev) && (shown == null || !f.sameAs(shown))) {
                        if (f.pieceCount() > 0) {
                            Solver.Plan plan = solver.solve(f.board, f.pieces());
                            showHint(f, plan, false);
                            status(describe(plan, f));
                        } else {
                            clearHint();
                        }
                        shown = f;
                    }
                }
                prev = f;
                Thread.sleep(150);
            }
        } catch (InterruptedException ignored) {
        }
    }

    // ---------------- автоигра ----------------

    private static final class Pending {
        final Recognizer.Frame frame;
        final Solver.Move move;
        final double ex, ey;

        Pending(Recognizer.Frame frame, Solver.Move move, double ex, double ey) {
            this.frame = frame;
            this.move = move;
            this.ex = ex;
            this.ey = ey;
        }
    }

    private void autoLoop(int s) {
        Pending pending = null;
        int misses = 0, empty = 0;
        try {
            while (s == session.get()) {
                Recognizer.Frame f = grabStable(s, 6);
                if (s != session.get()) return;
                if (f == null) {
                    misses++;
                    status("Не вижу поле игры… (" + misses + ")");
                    if (misses >= 8) {
                        finish(s, "Поле не найдено — автоигра остановлена");
                        return;
                    }
                    Thread.sleep(500);
                    continue;
                }
                misses = 0;
                if (pending != null) {
                    verify(pending, f);
                    pending = null;
                    if (drag.failures >= 6) {
                        finish(s, "Фигуры не перетаскиваются. Попробуйте другую скорость в настройках приложения.");
                        return;
                    }
                }
                Piece[] pieces = f.pieces();
                if (f.pieceCount() == 0) {
                    if (++empty > 12) {
                        finish(s, "В лотке нет фигур — автоигра остановлена");
                        return;
                    }
                    Thread.sleep(300);
                    continue;
                }
                empty = 0;

                Solver.Plan plan = solver.solve(f.board, pieces);
                if (plan.moves.isEmpty()) {
                    finish(s, "Ни одна фигура не помещается — игра окончена. Ходов: " + movesDone + ", линий: " + linesDone);
                    return;
                }
                boolean calibrated = drag.calibrated();
                Solver.Move m = calibrated ? plan.moves.get(0) : BotLogic.safeMove(f.board, pieces);
                double ex = drag.estX(), ey = drag.estY();
                double[] end = DragModel.finger(f.layout, m.piece, m.row, m.col, ex, ey);
                Recognizer.Slot sl = f.slots[m.slot];
                showHint(f, Solver.Plan.of(Collections.singletonList(m), 0, 1), true);
                status(calibrated
                        ? "Ход " + (movesDone + 1) + ": фигура " + (m.slot + 1) + (m.lines > 0 ? " (сгорит " + m.lines + ")" : "")
                        : "Калибровка: пробный ход…");
                int dur = prefs.dragMs() * (drag.failures > 0 ? 2 : 1);
                float gx = grabByCell ? sl.grabX : sl.centerX(), gy = grabByCell ? sl.grabY : sl.centerY();
                boolean ok = performDrag(gx, gy, (float) end[0], (float) end[1], dur, f.layout);
                if (s != session.get()) return;
                if (!ok) status("Система отменила жест — повторяю");
                pending = new Pending(f, m, ex, ey);
                clearHint();
                Thread.sleep(prefs.settleMs());
            }
        } catch (InterruptedException ignored) {
        }
    }

    /** Проверка, куда реально встала фигура, и уточнение калибровки. */
    private void verify(Pending p, Recognizer.Frame now) {
        Recognizer.Slot was = p.frame.slots[p.move.slot];
        Recognizer.Slot cur = now.slots[p.move.slot];
        boolean notPlaced = now.board == p.frame.board && cur != null && cur.piece.sameShape(was.piece);
        if (notPlaced) {
            // возможно, игра берёт фигуру только за саму клетку — пробуем по-другому
            grabByCell = !grabByCell;
            drag.failed();
            prefs.saveDrag(drag);
            status("Фигура не встала — пробую иначе (" + drag.failures + ")");
            return;
        }
        int[] land = BotLogic.findLanding(p.frame.board, p.move.piece, now.board, p.move.row, p.move.col);
        if (land == null) return; // что-то ещё изменилось — пропускаем
        boolean wasCalibrated = drag.calibrated();
        drag.observe(p.move.row, p.move.col, land[0], land[1], p.ex, p.ey);
        prefs.saveDrag(drag);
        movesDone++;
        int[] lines = new int[1];
        Solver.place(p.frame.board, p.move.piece, land[0], land[1], lines);
        linesDone += lines[0];
        if (land[0] != p.move.row || land[1] != p.move.col) {
            status("Фигура встала со сдвигом — поправил калибровку: " + drag);
        } else if (!wasCalibrated && drag.calibrated()) {
            status("Калибровка готова: " + drag);
        }
    }

    // ---------------- жесты ----------------

    private boolean performDrag(float x0, float y0, float x1, float y1, int moveMs, Recognizer.Layout L) throws InterruptedException {
        Point real = realSize();
        float sx = real.x / (float) L.screenW, sy = real.y / (float) L.screenH;
        x0 = clamp(x0 * sx, real.x);
        y0 = clamp(y0 * sy, real.y);
        x1 = clamp(x1 * sx, real.x);
        y1 = clamp(y1 * sy, real.y);
        if (prefs.holdDrag() && !simpleDrag) {
            Path p1 = new Path();
            p1.moveTo(x0, y0);
            p1.lineTo(x0 + 1, y0 + 1);
            GestureDescription.StrokeDescription s1 = new GestureDescription.StrokeDescription(p1, 0, 120, true);
            if (dispatch(s1)) {
                Path p2 = new Path();
                p2.moveTo(x0 + 1, y0 + 1);
                p2.lineTo(x1, y1);
                GestureDescription.StrokeDescription s2 = s1.continueStroke(p2, 0, moveMs, true);
                if (!dispatch(s2)) {
                    releaseAt(s1, x0 + 1, y0 + 1);
                    return false;
                }
                Path p3 = new Path();
                p3.moveTo(x1, y1);
                p3.lineTo(x1 + 1, y1);
                return dispatch(s2.continueStroke(p3, 0, 150, false));
            }
            simpleDrag = true; // устройство не поддерживает составные жесты
        }
        Path p = new Path();
        p.moveTo(x0, y0);
        p.lineTo(x1, y1);
        return dispatch(new GestureDescription.StrokeDescription(p, 0, moveMs + 200, false));
    }

    private void releaseAt(GestureDescription.StrokeDescription prev, float x, float y) throws InterruptedException {
        try {
            Path p = new Path();
            p.moveTo(x, y);
            p.lineTo(x + 1, y);
            dispatch(prev.continueStroke(p, 0, 50, false));
        } catch (RuntimeException ignored) {
        }
    }

    private static float clamp(float v, int max) {
        return Math.max(1, Math.min(max - 2, v));
    }

    private boolean dispatch(GestureDescription.StrokeDescription sd) throws InterruptedException {
        GestureDescription g = new GestureDescription.Builder().addStroke(sd).build();
        CountDownLatch l = new CountDownLatch(1);
        final boolean[] ok = {false};
        boolean accepted = dispatchGesture(g, new GestureResultCallback() {
            @Override
            public void onCompleted(GestureDescription gestureDescription) {
                ok[0] = true;
                l.countDown();
            }

            @Override
            public void onCancelled(GestureDescription gestureDescription) {
                l.countDown();
            }
        }, main);
        if (!accepted) return false;
        l.await(sd.getDuration() + 3000, TimeUnit.MILLISECONDS);
        return ok[0];
    }
}
