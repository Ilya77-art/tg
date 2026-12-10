import com.blockhelper.core.Evaluator;

import java.lang.reflect.Field;

/** Покоординатный подбор весов Evaluator по самоигре (общие сиды для честного сравнения). */
public class Tune {
    public static void main(String[] a) throws Exception {
        int games = a.length > 0 ? Integer.parseInt(a[0]) : 96;
        int cap = a.length > 1 ? Integer.parseInt(a[1]) : 400;
        int rounds = a.length > 2 ? Integer.parseInt(a[2]) : 3;
        Evaluator best = new Evaluator();
        double bestScore = Sim.score(best, games, cap, 5000)[0];
        System.out.printf("start %.2f%n", bestScore);
        Field[] fs = Evaluator.class.getFields();
        double[] mults = {1.6, 0.6, 0.0};
        for (int round = 0; round < rounds; round++) {
            for (Field f : fs) {
                if (f.getType() != double.class) continue;
                for (double m : mults) {
                    Evaluator cand = best.copy();
                    double old = f.getDouble(cand);
                    double nv = m == 0.0 ? 0.0 : (old == 0 ? 1.0 : old * m);
                    if (nv == old) continue;
                    f.setDouble(cand, nv);
                    double sc = Sim.score(cand, games, cap, 5000)[0];
                    if (sc > bestScore * 1.01) {
                        System.out.printf("  %s %.3f -> %.3f : %.2f (was %.2f)%n", f.getName(), old, nv, sc, bestScore);
                        best = cand;
                        bestScore = sc;
                    }
                }
            }
            System.out.printf("round %d best %.2f%n", round, bestScore);
            for (Field f : fs) if (f.getType() == double.class) System.out.printf("    %s = %.3f%n", f.getName(), f.getDouble(best));
        }
        // проверка на других сидах
        double[] check = Sim.score(best, games, cap, 90000);
        double[] base = Sim.score(new Evaluator(), games, cap, 90000);
        System.out.printf("holdout: tuned %.2f vs default %.2f%n", check[0], base[0]);
    }
}
