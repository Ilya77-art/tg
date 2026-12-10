import com.blockhelper.core.*;

import java.util.*;
import java.util.concurrent.*;

/** Самоигра на случайных фигурах — для подбора весов оценки. */
public class Sim {
    static final List<List<Piece>> CLASSES = new ArrayList<>();

    static {
        String[][] shapes = {
                {"#"}, {"##"}, {"###"}, {"####"}, {"#####"},
                {"##", "##"}, {"###", "###", "###"}, {"###", "###"},
                {"##", "#."}, {"###", "#..", "#.."},
                {"###", "#.."}, {"###", ".#."}, {"##.", ".##"},
        };
        for (String[] s : shapes) CLASSES.add(Piece.of(s).variants());
    }

    static Piece randomPiece(Random rnd) {
        List<Piece> cls = CLASSES.get(rnd.nextInt(CLASSES.size()));
        return cls.get(rnd.nextInt(cls.size()));
    }

    static int[] play(Evaluator ev, long seed, int maxTurns) {
        Random rnd = new Random(seed);
        Solver s = new Solver(ev);
        long b = 0;
        int turns = 0, lines = 0;
        while (turns < maxTurns) {
            Piece[] tray = {randomPiece(rnd), randomPiece(rnd), randomPiece(rnd)};
            Solver.Plan p = s.solve(b, tray);
            for (Solver.Move m : p.moves) lines += m.lines;
            if (!p.complete()) break;
            b = p.moves.get(p.moves.size() - 1).after;
            turns++;
        }
        return new int[]{turns, lines};
    }

    public static double[] score(Evaluator ev, int games, int maxTurns, long seed0) throws Exception {
        ExecutorService ex = Executors.newFixedThreadPool(Runtime.getRuntime().availableProcessors());
        List<Future<int[]>> fs = new ArrayList<>();
        for (int g = 0; g < games; g++) {
            final long sd = seed0 + g;
            fs.add(ex.submit(() -> play(ev.copy(), sd, maxTurns)));
        }
        double t = 0, l = 0;
        int full = 0;
        List<Integer> all = new ArrayList<>();
        for (Future<int[]> f : fs) {
            int[] r = f.get();
            t += r[0];
            l += r[1];
            all.add(r[0]);
            if (r[0] >= maxTurns) full++;
        }
        ex.shutdown();
        Collections.sort(all);
        return new double[]{t / games, l / games, full, all.get(all.size() / 2)};
    }

    public static void main(String[] a) throws Exception {
        int games = a.length > 0 ? Integer.parseInt(a[0]) : 20;
        int maxTurns = a.length > 1 ? Integer.parseInt(a[1]) : 300;
        long t0 = System.currentTimeMillis();
        double[] r = score(new Evaluator(), games, maxTurns, 1000);
        System.out.printf("avgTurns=%.1f avgLines=%.1f survivedAll=%.0f median=%.0f  (%.1fs)%n", r[0], r[1], r[2], r[3], (System.currentTimeMillis() - t0) / 1000.0);
    }
}
