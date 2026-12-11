package com.punes.videotranslator;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Floating, resizable caption window drawn over other apps.
 * Top half: original speech. Bottom half: translation.
 * New lines are added at the bottom of each half and older ones move up.
 */
final class Overlay {
    static final int MINT = 0xFF3DD9B3;
    static final int MAX_LINES = 40;

    final Context ctx;
    final WindowManager wm;
    final WindowManager.LayoutParams lp;
    final LinearLayout root, origList, transList;
    final ScrollView origSv, transSv;
    final TextView status;
    final float d;
    int screenH, screenW;

    int dp(float v) { return Math.round(v * d); }

    @SuppressLint("ClickableViewAccessibility")
    Overlay(Context c, String label, Runnable onClose) {
        ctx = c;
        wm = c.getSystemService(WindowManager.class);
        d = c.getResources().getDisplayMetrics().density;
        screenH = c.getResources().getDisplayMetrics().heightPixels;
        screenW = c.getResources().getDisplayMetrics().widthPixels;

        root = new LinearLayout(c);
        root.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(0xDB0F1419);
        bg.setCornerRadius(dp(18));
        root.setBackground(bg);

        // header: drag here to move the window
        LinearLayout header = new LinearLayout(c);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(14), dp(2), dp(4), 0);
        status = new TextView(c);
        status.setText(label);
        status.setTextSize(11);
        status.setTextColor(0xFFA9B4BF);
        status.setMaxLines(3);
        status.setMinHeight(dp(44));
        header.addView(status, new LinearLayout.LayoutParams(0, -2, 1));
        status.setGravity(Gravity.CENTER_VERTICAL);
        header.addView(iconButton("▼", Color.WHITE, v -> resize(-dp(80))));
        header.addView(iconButton("▲", Color.WHITE, v -> resize(dp(80))));
        header.addView(iconButton("✕", 0xFFFF8A5B, v -> onClose.run()));
        root.addView(header);

        origList = column();
        origSv = scroller(origList);
        root.addView(origSv, new LinearLayout.LayoutParams(-1, 0, 1));

        View divider = new View(c);
        divider.setBackgroundColor(0x803DD9B3);
        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(-1, Math.max(1, dp(1)));
        dlp.leftMargin = dp(16);
        dlp.rightMargin = dp(16);
        root.addView(divider, dlp);

        transList = column();
        transSv = scroller(transList);
        root.addView(transSv, new LinearLayout.LayoutParams(-1, 0, 1));

        // bottom handle: drag to resize
        FrameLayout handle = new FrameLayout(c);
        View bar = new View(c);
        GradientDrawable hb = new GradientDrawable();
        hb.setColor(0xFF56616B);
        hb.setCornerRadius(dp(2));
        bar.setBackground(hb);
        handle.addView(bar, new FrameLayout.LayoutParams(dp(48), dp(4), Gravity.CENTER));
        TextView grip = new TextView(c);
        grip.setText("◢");
        grip.setTextSize(18);
        grip.setTextColor(MINT);
        grip.setGravity(Gravity.CENTER);
        handle.addView(grip, new FrameLayout.LayoutParams(dp(44), dp(36), Gravity.END | Gravity.BOTTOM));
        root.addView(handle, new LinearLayout.LayoutParams(-1, dp(36)));

        int h = dp(360);
        int w = Math.min(screenW - dp(16), dp(640));
        lp = new WindowManager.LayoutParams(
                w, h,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.TOP | Gravity.START;
        lp.y = Math.max(0, screenH - h - dp(72));
        lp.x = (screenW - w) / 2;

        header.setOnTouchListener(new View.OnTouchListener() {
            float startRawX, startRaw; int startX, startY;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) {
                    startRawX = e.getRawX(); startRaw = e.getRawY(); startX = lp.x; startY = lp.y; return true;
                }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    lp.x = clamp(startX + Math.round(e.getRawX() - startRawX), 0, screenW - lp.width);
                    lp.y = clamp(startY + Math.round(e.getRawY() - startRaw), 0, screenH - lp.height);
                    wm.updateViewLayout(root, lp);
                    return true;
                }
                return false;
            }
        });
        handle.setOnTouchListener(new View.OnTouchListener() {
            float startRaw; int startH;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { startRaw = e.getRawY(); startH = lp.height; return true; }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    setHeight(startH + Math.round(e.getRawY() - startRaw));
                    return true;
                }
                return false;
            }
        });

        grip.setOnTouchListener(new View.OnTouchListener() {
            float sx, sy; int sw, sh;
            @Override public boolean onTouch(View v, MotionEvent e) {
                if (e.getAction() == MotionEvent.ACTION_DOWN) { sx = e.getRawX(); sy = e.getRawY(); sw = lp.width; sh = lp.height; return true; }
                if (e.getAction() == MotionEvent.ACTION_MOVE) {
                    lp.width = clamp(sw + Math.round(e.getRawX() - sx), dp(220), screenW - lp.x);
                    setHeight(sh + Math.round(e.getRawY() - sy));
                    return true;
                }
                return false;
            }
        });

        wm.addView(root, lp);
    }

    void resize(int delta) {
        int newH = lp.height + delta;
        int bottom = lp.y + lp.height;
        setHeight(newH);
        // keep the bottom edge where it was, so ▲ grows the window upward
        lp.y = clamp(bottom - lp.height, 0, screenH - lp.height);
        wm.updateViewLayout(root, lp);
    }

    void setHeight(int h) {
        lp.height = clamp(h, dp(160), (int) (screenH * 0.85f));
        if (lp.y + lp.height > screenH) lp.y = Math.max(0, screenH - lp.height);
        wm.updateViewLayout(root, lp);
        scrollDown();
    }

    void setStatus(String s) { status.setText(s); }

    /** Called after the screen rotates: keep the window inside the new screen. */
    void onRotate() {
        screenH = ctx.getResources().getDisplayMetrics().heightPixels;
        screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        lp.width = clamp(lp.width, dp(220), screenW);
        lp.x = clamp(lp.x, 0, screenW - lp.width);
        lp.height = clamp(lp.height, dp(160), (int) (screenH * 0.85f));
        lp.y = clamp(lp.y, 0, screenH - lp.height);
        try { wm.updateViewLayout(root, lp); } catch (Exception ignored) {}
        scrollDown();
    }

    // lines are kept in piece order (seq), even if answers arrive out of order
    final java.util.TreeMap<Integer, TextView[]> rows = new java.util.TreeMap<>();

    /** Adds or updates sentence #seq. translation == null means "still translating"; preview = not final yet. */
    void put(int seq, String original, String translation, boolean preview) {
        TextView[] row = rows.get(seq);
        if (row == null) {
            int index = rows.headMap(seq).size();
            row = new TextView[]{
                    line(14, false),
                    line(18, true)};
            origList.addView(row[0], index);
            transList.addView(row[1], index);
            rows.put(seq, row);
            while (rows.size() > MAX_LINES) {
                TextView[] old = rows.remove(rows.firstKey());
                origList.removeView(old[0]);
                transList.removeView(old[1]);
            }
        }
        row[0].setTypeface(null, preview ? Typeface.ITALIC : Typeface.NORMAL);
        row[1].setTypeface(null, preview ? Typeface.BOLD_ITALIC : Typeface.BOLD);
        if (original != null) row[0].setText(original);
        if (translation != null) row[1].setText(translation.isEmpty() ? "·" : translation);
        else if (row[1].getText().length() == 0) row[1].setText("…");
        int last = rows.lastKey();
        for (java.util.Map.Entry<Integer, TextView[]> e : rows.entrySet()) {
            boolean newest = e.getKey() == last;
            e.getValue()[0].setTextColor(newest ? 0xFFD5DCE2 : 0xFF6B7782);
            e.getValue()[1].setTextColor(newest ? Color.WHITE : 0xFF8A949E);
        }
        scrollDown();
    }

    TextView line(float sp, boolean bold) {
        TextView t = new TextView(ctx);
        t.setTextSize(sp);
        t.setLineSpacing(0, 1.15f);
        if (bold) t.setTypeface(null, Typeface.BOLD);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(6);
        t.setLayoutParams(p);
        return t;
    }

    void scrollDown() {
        origSv.post(() -> origSv.fullScroll(View.FOCUS_DOWN));
        transSv.post(() -> transSv.fullScroll(View.FOCUS_DOWN));
    }

    void remove() {
        try { wm.removeView(root); } catch (Exception ignored) {}
    }

    // ---------- helpers ----------
    LinearLayout column() {
        LinearLayout l = new LinearLayout(ctx);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setGravity(Gravity.BOTTOM); // short content sits at the bottom, new lines push old ones up
        l.setPadding(dp(16), dp(4), dp(16), dp(8));
        return l;
    }

    ScrollView scroller(LinearLayout child) {
        ScrollView sv = new ScrollView(ctx);
        sv.setFillViewport(true);
        sv.setVerticalScrollBarEnabled(false);
        sv.addView(child, new FrameLayout.LayoutParams(-1, -1));
        return sv;
    }

    Button iconButton(String s, int color, View.OnClickListener l) {
        Button b = new Button(ctx);
        b.setText(s);
        b.setTextSize(16);
        b.setTextColor(color);
        b.setBackgroundColor(Color.TRANSPARENT);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setPadding(0, 0, 0, 0);
        b.setOnClickListener(l);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(44), dp(44)));
        return b;
    }

    static int clamp(int v, int lo, int hi) { return Math.max(lo, Math.min(hi, Math.max(lo, v))); }
}
