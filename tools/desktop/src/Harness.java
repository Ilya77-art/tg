import com.blockhelper.core.*;

import javax.imageio.ImageIO;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.File;

/** Распознаёт скриншоты, решает и рисует подсказку в PNG: java Harness in.jpg [out.png] */
public class Harness {
    static final Color[] COLORS = {new Color(0, 200, 83), new Color(255, 145, 0), new Color(41, 98, 255)};

    public static void main(String[] a) throws Exception {
        for (int i = 0; i < a.length; i++) {
            String in = a[i];
            if (in.endsWith(".png") && in.contains("_hint")) continue;
            run(in, in.replaceAll("\\.[a-z]+$", "") + "_hint.png");
        }
    }

    static void run(String in, String out) throws Exception {
        BufferedImage img = ImageIO.read(new File(in));
        int w = img.getWidth(), h = img.getHeight();
        int[] px = img.getRGB(0, 0, w, h, null, 0, w);
        Recognizer rec = new Recognizer();
        long t0 = System.nanoTime();
        Recognizer.Layout L = rec.detect(px, w, h);
        long t1 = System.nanoTime();
        System.out.println("== " + in + "  " + w + "x" + h);
        if (L == null) {
            System.out.println("board not found");
            return;
        }
        Recognizer.Frame f = rec.parse(px, w, h, L);
        long t2 = System.nanoTime();
        System.out.println(L);
        System.out.print(f);
        Solver s = new Solver(new Evaluator());
        Solver.Plan plan = s.solve(f.board, f.pieces());
        long t3 = System.nanoTime();
        System.out.printf("detect %.1fms parse %.1fms solve %.1fms%n", (t1 - t0) / 1e6, (t2 - t1) / 1e6, (t3 - t2) / 1e6);
        System.out.println("plan: " + plan.moves + " complete=" + plan.complete() + " value=" + plan.value);

        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        double cw = L.cellW(), ch = L.cellH();
        g.setStroke(new BasicStroke(2));
        g.setColor(Color.RED);
        g.drawRect(L.x0, L.y0, L.x1 - L.x0, L.y1 - L.y0);
        g.drawRect(L.x0, L.trayY0, L.x1 - L.x0, L.trayY1 - L.trayY0);
        for (int r = 0; r < 8; r++)
            for (int c = 0; c < 8; c++) {
                int cx = (int) (L.x0 + (c + 0.5) * cw), cy = (int) (L.y0 + (r + 0.5) * ch);
                g.setColor(Bits.get(f.board, r, c) ? Color.BLACK : Color.WHITE);
                g.fillOval(cx - 6, cy - 6, 12, 12);
            }
        for (Recognizer.Slot sl : f.slots) {
            if (sl == null) continue;
            g.setColor(Color.RED);
            g.drawRect(sl.bx0, sl.by0, sl.bx1 - sl.bx0, sl.by1 - sl.by0);
            g.fillOval((int) sl.grabX - 5, (int) sl.grabY - 5, 10, 10);
        }
        int n = 1;
        g.setFont(new Font("SansSerif", Font.BOLD, (int) (cw * 0.45)));
        for (Solver.Move m : plan.moves) {
            Color col = COLORS[(n - 1) % 3];
            g.setStroke(new BasicStroke((float) (cw * 0.08)));
            for (int r = 0; r < m.piece.h; r++)
                for (int c = 0; c < m.piece.w; c++) {
                    if (!m.piece.has(r, c)) continue;
                    int x = (int) (L.x0 + (m.col + c) * cw + cw * 0.12), y = (int) (L.y0 + (m.row + r) * ch + ch * 0.12);
                    g.setColor(col);
                    g.drawRoundRect(x, y, (int) (cw * 0.76), (int) (ch * 0.76), 14, 14);
                }
            int lx = (int) (L.x0 + m.col * cw + 4), ly = (int) (L.y0 + m.row * ch + cw * 0.42);
            g.setColor(col);
            g.drawString(String.valueOf(n), lx, ly);
            Recognizer.Slot sl = f.slots[m.slot];
            g.drawString(String.valueOf(n), (sl.bx0 + sl.bx1) / 2 - 8, L.trayY1 + (int) (cw * 0.5));
            n++;
        }
        g.dispose();
        ImageIO.write(img, "png", new File(out));
        System.out.println("wrote " + out);
    }
}
