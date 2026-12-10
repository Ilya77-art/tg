package com.blockhelper;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.View;
import android.view.WindowInsets;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

/** Экран настройки: включение службы, параметры автоигры, проверка по скриншоту. */
public class MainActivity extends Activity {
    private Prefs prefs;
    private LinearLayout root;
    private TextView serviceState, calibState;
    private Button panelBtn;

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = new Prefs(this);
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(0xFFF2F3F7);
        root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(16);
        root.setPadding(pad, pad, pad, pad);
        scroll.addView(root);
        scroll.setOnApplyWindowInsetsListener((v, ins) -> {
            Insets i = ins.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            v.setPadding(i.left, i.top, i.right, i.bottom);
            return WindowInsets.CONSUMED;
        });
        setContentView(scroll);

        TextView title = text("Блок Помощник", 26, true);
        title.setTextColor(0xFF2B2D42);
        root.addView(title);
        root.addView(text("Подсказывает лучшие ходы в игре с блоками 8×8 и умеет играть сам.", 15, false));

        // --- шаг 1
        LinearLayout c1 = card("1. Включите службу");
        serviceState = text("", 15, true);
        c1.addView(serviceState);
        c1.addView(text("Настройки → Специальные возможности → Установленные приложения (или «Скачанные приложения») → «Блок Помощник» → включить.\n\nСлужба нужна, чтобы видеть экран игры и перетаскивать фигуры. Приложение ничего не отправляет в интернет.", 14, false));
        c1.addView(button("Открыть спец. возможности", v -> startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))));
        c1.addView(text("Если переключатель серый и пишет «Ограниченная настройка» (Android 13+): откройте «О приложении» → меню ⋮ в правом верхнем углу → «Разрешить ограниченные настройки», затем включите службу снова.", 13, false));
        c1.addView(button("Открыть «О приложении»", v -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + getPackageName())))));

        // --- шаг 2
        LinearLayout c2 = card("2. Откройте игру");
        c2.addView(text("Поверх экрана появится панель:\n"
                + "💡 — показать лучший ход: цветные рамки показывают, куда ставить фигуры, а цифры 1-2-3 — порядок (номер также появится под фигурой в лотке). Повторное нажатие скрывает подсказку.\n"
                + "👁 — подсказки обновляются сами после каждого вашего хода.\n"
                + "▶ — бот играет сам (⏸ — остановить).\n"
                + "✕ — закрыть панель.\n"
                + "⠿ — потяните, чтобы передвинуть панель (лучше держать её ниже лотка с фигурами).", 14, false));
        panelBtn = button("Показать панель", v -> {
            BotService s = BotService.get();
            if (s == null) {
                Toast.makeText(this, "Сначала включите службу (шаг 1)", Toast.LENGTH_LONG).show();
            } else {
                s.showPanel();
                Toast.makeText(this, "Панель показана — переключитесь в игру", Toast.LENGTH_SHORT).show();
            }
        });
        c2.addView(panelBtn);

        // --- автоигра
        LinearLayout c3 = card("Автоигра — настройки");
        c3.addView(seek("Скорость перетаскивания", 150, 1500, prefs.dragMs(), " мс", prefs::dragMs));
        c3.addView(seek("Пауза после хода (ждать анимацию)", 200, 2000, prefs.settleMs(), " мс", prefs::settleMs));
        CheckBox hold = new CheckBox(this);
        hold.setText("Удерживать палец в начале и в конце перетаскивания");
        hold.setChecked(prefs.holdDrag());
        hold.setOnCheckedChangeListener((v, on) -> prefs.holdDrag(on));
        c3.addView(hold);
        c3.addView(text("Игры обычно рисуют перетаскиваемую фигуру чуть выше пальца. Бот сам это измеряет: первый ход автоигры он делает «пробным» в свободное место и смотрит, куда встала фигура. Калибровка сохраняется.", 13, false));
        calibState = text("", 14, true);
        c3.addView(calibState);
        LinearLayout nudges = new LinearLayout(this);
        nudges.setOrientation(LinearLayout.HORIZONTAL);
        nudges.addView(small("↑", v -> nudge(0, 0.25)));
        nudges.addView(small("↓", v -> nudge(0, -0.25)));
        nudges.addView(small("←", v -> nudge(0.25, 0)));
        nudges.addView(small("→", v -> nudge(-0.25, 0)));
        c3.addView(text("Если фигуры стабильно встают не туда — сдвиньте точку броска (на ¼ клетки) или сбросьте калибровку:", 13, false));
        c3.addView(nudges);
        c3.addView(button("Сбросить калибровку", v -> {
            prefs.resetDrag();
            BotService s = BotService.get();
            if (s != null) s.reloadPrefs();
            refresh();
        }));

        // --- проверка
        LinearLayout c4 = card("Проверка по скриншоту");
        c4.addView(text("Выберите скриншот игры — приложение покажет, как оно распознало поле и фигуры, и какой ход лучший. Работает без службы.", 14, false));
        c4.addView(button("Выбрать скриншот", v -> startActivity(new Intent(this, TestActivity.class))));

        LinearLayout c5 = card("Если что-то не работает");
        c5.addView(text("• Служба сама выключается (Xiaomi, Huawei, Samsung): в настройках батареи для «Блок Помощник» выберите «Без ограничений», на Xiaomi также включите «Автозапуск».\n"
                + "• Поле не находится: в игре должен быть виден весь квадрат 8×8 и лоток с фигурами; панель не должна закрывать поле.\n"
                + "• Фигуры встают со сдвигом: бот сам поправляется после каждого хода; если не помогает — увеличьте «Скорость перетаскивания» или включите/выключите удержание.", 13, false));
    }

    @Override
    protected void onResume() {
        super.onResume();
        refresh();
    }

    private void refresh() {
        boolean on = serviceEnabled();
        serviceState.setText(on ? "Служба: ✅ включена" : "Служба: ❌ выключена");
        serviceState.setTextColor(on ? 0xFF00897B : 0xFFD32F2F);
        panelBtn.setEnabled(on);
        calibState.setText("Калибровка: " + prefs.dragText());
    }

    private void nudge(double dx, double dy) {
        prefs.nudgeDrag(dx, dy);
        BotService s = BotService.get();
        if (s != null) s.reloadPrefs();
        refresh();
    }

    private boolean serviceEnabled() {
        String s = Settings.Secure.getString(getContentResolver(), Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES);
        return s != null && s.contains(getPackageName() + "/") || BotService.get() != null;
    }

    // ---------- простые элементы интерфейса ----------

    interface IntSink {
        void set(int v);
    }

    private View seek(String label, int min, int max, int value, String unit, IntSink sink) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        TextView t = text(label + ": " + value + unit, 14, false);
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(value - min);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override
            public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                t.setText(label + ": " + (p + min) + unit);
            }

            @Override
            public void onStartTrackingTouch(SeekBar s) {
            }

            @Override
            public void onStopTrackingTouch(SeekBar s) {
                sink.set(s.getProgress() + min);
            }
        });
        box.addView(t);
        box.addView(sb);
        return box;
    }

    private LinearLayout card(String title) {
        LinearLayout c = new LinearLayout(this);
        c.setOrientation(LinearLayout.VERTICAL);
        int p = dp(14);
        c.setPadding(p, p, p, p);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(16));
        c.setBackground(bg);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(14);
        c.setLayoutParams(lp);
        TextView t = text(title, 18, true);
        t.setTextColor(0xFF2B2D42);
        c.addView(t);
        root.addView(c);
        return c;
    }

    private TextView text(String s, int sp, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(0xFF3D3F52);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    private Button button(String s, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setOnClickListener(l);
        return b;
    }

    private Button small(String s, View.OnClickListener l) {
        Button b = button(s, l);
        b.setLayoutParams(new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        return b;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
