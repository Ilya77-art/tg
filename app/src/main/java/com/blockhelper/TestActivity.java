package com.blockhelper;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ImageDecoder;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.blockhelper.core.Bits;
import com.blockhelper.core.Evaluator;
import com.blockhelper.core.Recognizer;
import com.blockhelper.core.Solver;

/** Проверка распознавания и решателя на выбранном скриншоте. */
public class TestActivity extends Activity {
    private static final int PICK = 1;
    private TextView info;
    private ImageView image;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF2F3F7);
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = Math.round(12 * getResources().getDisplayMetrics().density);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        Button pick = new Button(this);
        pick.setText("Выбрать скриншот игры");
        pick.setAllCaps(false);
        pick.setOnClickListener(v -> openPicker());
        root.addView(pick);
        info = new TextView(this);
        info.setTypeface(Typeface.MONOSPACE);
        info.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        info.setTextColor(0xFF2B2D42);
        root.addView(info);
        image = new ImageView(this);
        image.setAdjustViewBounds(true);
        root.addView(image);
        setContentView(scroll);
        if (b == null) openPicker();
    }

    private void openPicker() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("image/*");
        startActivityForResult(i, PICK);
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req != PICK || res != RESULT_OK || data == null || data.getData() == null) return;
        Uri uri = data.getData();
        info.setText("Распознаю…");
        new Thread(() -> analyze(uri)).start();
    }

    private void analyze(Uri uri) {
        String text;
        Bitmap bmp = null;
        try {
            bmp = ImageDecoder.decodeBitmap(ImageDecoder.createSource(getContentResolver(), uri), (dec, inf, src) -> {
                dec.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);
                dec.setMutableRequired(true);
            });
            if (bmp.getConfig() != Bitmap.Config.ARGB_8888) bmp = bmp.copy(Bitmap.Config.ARGB_8888, true);
            int w = bmp.getWidth(), h = bmp.getHeight();
            int[] px = new int[w * h];
            bmp.getPixels(px, 0, w, 0, 0, w, h);
            Recognizer rec = new Recognizer();
            long t0 = System.nanoTime();
            Recognizer.Layout L = rec.detect(px, w, h);
            if (L == null) {
                text = "Поле 8×8 не найдено на этом изображении (" + w + "×" + h + ").";
            } else {
                Recognizer.Frame f = rec.parse(px, w, h, L);
                long t1 = System.nanoTime();
                Solver.Plan plan = new Solver(new Evaluator()).solve(f.board, f.pieces());
                long t2 = System.nanoTime();
                Canvas cv = new Canvas(bmp);
                HintPainter hp = new HintPainter();
                hp.drawDebug(cv, f);
                hp.draw(cv, f, plan, 1, 1, 0, 0, false);
                StringBuilder sb = new StringBuilder();
                sb.append("Экран ").append(w).append("×").append(h).append(", ").append(L).append('\n');
                sb.append("Поле (# — занято):\n").append(Bits.toString(f.board));
                for (int i = 0; i < 3; i++) {
                    sb.append("Фигура ").append(i + 1).append(": ")
                            .append(f.slots[i] == null ? "—" : f.slots[i].piece.toString()).append('\n');
                }
                sb.append("\nЛучший план:\n");
                int n = 1;
                for (Solver.Move m : plan.moves) {
                    sb.append(n++).append(") фигура ").append(m.slot + 1).append(" → ряд ").append(m.row + 1)
                            .append(", столбец ").append(m.col + 1);
                    if (m.lines > 0) sb.append(", сгорит линий: ").append(m.lines);
                    sb.append('\n');
                }
                if (!plan.complete()) sb.append("⚠ Все фигуры не помещаются\n");
                sb.append(String.format(java.util.Locale.US, "\nРаспознавание %.0f мс, поиск хода %.0f мс", (t1 - t0) / 1e6, (t2 - t1) / 1e6));
                text = sb.toString();
            }
        } catch (Exception e) {
            text = "Ошибка: " + e;
        }
        final String t = text;
        final Bitmap shown = bmp;
        runOnUiThread(() -> {
            info.setText(t);
            if (shown != null) image.setImageBitmap(shown);
        });
    }
}
