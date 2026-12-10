import com.blockhelper.core.Evaluator;

/** Сравнение вариантов весов на одних и тех же сидах. */
public class Compare {
    public static void main(String[] a) throws Exception {
        int games = Integer.parseInt(a[0]), cap = Integer.parseInt(a[1]);
        double[][] variants = {{0, 0}, {1, 1}, {3, 2}, {6, 4}};
        for (double[] v : variants) {
            Evaluator e = new Evaluator();
            e.wLine = v[0];
            e.wMulti = v[1];
            double[] r = Sim.score(e, games, cap, 777000);
            System.out.printf("wLine=%.0f wMulti=%.0f -> turns %.1f lines %.1f (lines/turn %.3f) median %.0f%n", v[0], v[1], r[0], r[1], r[1] / r[0], r[3]);
        }
    }
}
