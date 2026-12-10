package com.blockhelper;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Плавающая панель управления: перетаскивается за «⠿». */
final class Panel extends LinearLayout {
    interface Listener {
        void onHint();

        void onLive();

        void onAuto();

        void onClose();

        void onMoved(int x, int y);
    }

    final TextView hint, live, auto, close, status;
    private final Listener listener;
    WindowManager wm;
    WindowManager.LayoutParams lp;

    @SuppressLint("ClickableViewAccessibility")
    Panel(Context c, Listener l) {
        super(c);
        listener = l;
        setOrientation(VERTICAL);
        int pad = dp(6);
        setPadding(pad, pad, pad, pad);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xE6222433);
        bg.setCornerRadius(dp(18));
        setBackground(bg);

        LinearLayout row = new LinearLayout(c);
        row.setOrientation(HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView handle = button("⠿", 0x00000000);
        handle.setTextColor(0xAAFFFFFF);
        hint = button("💡", 0xFF3A3D55);
        live = button("👁", 0xFF3A3D55);
        auto = button("▶", 0xFF3A3D55);
        close = button("✕", 0xFF3A3D55);
        row.addView(handle);
        row.addView(hint);
        row.addView(live);
        row.addView(auto);
        row.addView(close);
        addView(row);

        status = new TextView(c);
        status.setTextColor(0xFFE0E0E0);
        status.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        status.setMaxLines(3);
        status.setEllipsize(TextUtils.TruncateAt.END);
        status.setMaxWidth(dp(230));
        status.setPadding(dp(4), dp(4), dp(4), 0);
        status.setText("Готов. 💡 — подсказка, 👁 — постоянно, ▶ — играть самому");
        addView(status);

        hint.setOnClickListener(v -> listener.onHint());
        live.setOnClickListener(v -> listener.onLive());
        auto.setOnClickListener(v -> listener.onAuto());
        close.setOnClickListener(v -> listener.onClose());

        handle.setOnTouchListener(new OnTouchListener() {
            float sx, sy;
            int px, py;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (lp == null || wm == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        px = lp.x;
                        py = lp.y;
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        lp.x = px + Math.round(e.getRawX() - sx);
                        lp.y = py + Math.round(e.getRawY() - sy);
                        wm.updateViewLayout(Panel.this, lp);
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        listener.onMoved(lp.x, lp.y);
                        return true;
                }
                return false;
            }
        });
    }

    private TextView button(String text, int color) {
        TextView b = new TextView(getContext());
        b.setText(text);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setTextColor(Color.WHITE);
        b.setGravity(Gravity.CENTER);
        int s = dp(44);
        LayoutParams lp = new LayoutParams(s, s);
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(color);
        b.setBackground(d);
        return b;
    }

    void setActive(TextView b, boolean on) {
        GradientDrawable d = (GradientDrawable) b.getBackground();
        d.setColor(on ? 0xFF00A152 : 0xFF3A3D55);
    }

    void setStatus(CharSequence s) {
        status.setText(s);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
