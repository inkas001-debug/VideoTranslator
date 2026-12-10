package com.punes.videotranslator;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/** Shows the in-app log, refreshing every second. */
public class LogActivity extends Activity {
    TextView tv;
    ScrollView sv;
    final Handler h = new Handler(Looper.getMainLooper());
    String last = "";

    final Runnable refresh = new Runnable() {
        @Override public void run() {
            String s = Log.all();
            if (!s.equals(last)) {
                last = s;
                tv.setText(s.isEmpty() ? "(아직 로그가 없습니다. 테스트나 통역을 해 보세요.)" : s);
                sv.post(() -> sv.fullScroll(ScrollView.FOCUS_DOWN));
            }
            h.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        float d = getResources().getDisplayMetrics().density;
        getWindow().setStatusBarColor(0xFF0F1419);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setBackgroundColor(0xFF0F1419);
        col.setPadding((int) (12 * d), (int) (16 * d), (int) (12 * d), (int) (12 * d));

        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.addView(button("복사", v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("log", Log.all()));
            Toast.makeText(this, "로그를 복사했습니다", Toast.LENGTH_SHORT).show();
        }), new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(button("지우기", v -> { Log.clear(); last = "x"; }), new LinearLayout.LayoutParams(0, -2, 1));
        bar.addView(button("닫기", v -> finish()), new LinearLayout.LayoutParams(0, -2, 1));
        col.addView(bar);

        sv = new ScrollView(this);
        tv = new TextView(this);
        tv.setTextColor(0xFFD5DCE2);
        tv.setTextSize(11);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setTextIsSelectable(true);
        tv.setPadding(0, (int) (8 * d), 0, 0);
        sv.addView(tv);
        col.addView(sv, new LinearLayout.LayoutParams(-1, 0, 1));
        setContentView(col);
    }

    Button button(String s, android.view.View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(s);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setBackgroundColor(0xFF1A222B);
        b.setOnClickListener(l);
        return b;
    }

    @Override protected void onResume() { super.onResume(); h.post(refresh); }
    @Override protected void onPause() { super.onPause(); h.removeCallbacks(refresh); }
}
