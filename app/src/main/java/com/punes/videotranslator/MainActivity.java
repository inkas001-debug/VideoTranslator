package com.punes.videotranslator;

import android.Manifest;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.media.projection.MediaProjectionManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;

public class MainActivity extends Activity {
    static final int REQ_PROJECTION = 1;
    static final int REQ_PERMS = 2;
    static final String[] LANGS = {"한국어", "English", "日本語", "中文"};
    static final int MINT = 0xFF3DD9B3, BG = 0xFF0F1419, CARD = 0xFF1A222B, SUB = 0xFFA9B4BF;

    SharedPreferences prefs;
    EditText keyEt, modelEt;
    Spinner langSp;
    RadioGroup modeRg, provRg;
    TextView keyLabel;
    int provider;
    Button startBtn;
    TextView statusTv;
    float d;

    int dp(float v) { return Math.round(v * d); }

    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        d = getResources().getDisplayMetrics().density;
        prefs = getSharedPreferences("cfg", MODE_PRIVATE);
        getWindow().setStatusBarColor(BG);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(BG);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPadding(dp(20), dp(28), dp(20), dp(28));
        sv.addView(col);

        TextView title = text("영상 통역", 24, Color.WHITE, true);
        col.addView(title);

        statusTv = text("", 14, SUB, false);
        statusTv.setPadding(dp(16), dp(14), dp(16), dp(14));
        statusTv.setBackground(round(CARD, 16));
        col.addView(statusTv, margins(0, 16));

        col.addView(label("번역할 언어 (원어는 자동 감지)"), margins(0, 20));
        langSp = new Spinner(this);
        langSp.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item, LANGS));
        langSp.setSelection(prefs.getInt("lang", 0));
        langSp.setBackground(round(CARD, 14));
        langSp.setMinimumHeight(dp(52));
        col.addView(langSp, margins(0, 8));

        col.addView(label("출력 방식"), margins(0, 20));
        modeRg = new RadioGroup(this);
        modeRg.setOrientation(RadioGroup.HORIZONTAL);
        String[] modes = {"자막", "음성", "자막+음성"};
        for (int i = 0; i < modes.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(100 + i);
            rb.setText(modes[i]);
            rb.setTextColor(Color.WHITE);
            rb.setTextSize(15);
            modeRg.addView(rb, new RadioGroup.LayoutParams(0, -2, 1));
        }
        modeRg.check(100 + prefs.getInt("mode", 0));
        col.addView(modeRg, margins(0, 8));

        // older versions saved the Gemini key as "key"
        if (prefs.contains("key") && !prefs.contains("key_g"))
            prefs.edit().putString("key_g", prefs.getString("key", "")).putString("model_g", prefs.getString("model", "")).apply();
        provider = prefs.getInt("provider", 0);

        col.addView(label("번역 엔진"), margins(0, 20));
        provRg = new RadioGroup(this);
        provRg.setOrientation(RadioGroup.HORIZONTAL);
        String[] provs = {"Gemini", "DeepSeek"};
        for (int i = 0; i < provs.length; i++) {
            RadioButton rb = new RadioButton(this);
            rb.setId(200 + i);
            rb.setText(provs[i]);
            rb.setTextColor(Color.WHITE);
            rb.setTextSize(15);
            provRg.addView(rb, new RadioGroup.LayoutParams(0, -2, 1));
        }
        provRg.check(200 + provider);
        col.addView(provRg, margins(0, 8));

        keyLabel = label("");
        col.addView(keyLabel, margins(0, 16));
        keyEt = edit("", "");
        keyEt.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        col.addView(keyEt, margins(0, 8));

        col.addView(label("모델 이름"), margins(0, 16));
        modelEt = edit("", "");
        col.addView(modelEt, margins(0, 8));
        loadProvider();
        provRg.setOnCheckedChangeListener((g, id) -> {
            save();                 // keep what was typed for the old engine
            provider = id - 200;
            prefs.edit().putInt("provider", provider).apply();
            loadProvider();
        });

        Button testBtn = new Button(this);
        testBtn.setText("키·모델 테스트");
        testBtn.setAllCaps(false);
        testBtn.setTextColor(Color.WHITE);
        testBtn.setBackground(round(CARD, 14));
        testBtn.setOnClickListener(v -> testKey());
        col.addView(testBtn, margins(0, 12));

        Button logBtn = new Button(this);
        logBtn.setText("로그 보기");
        logBtn.setAllCaps(false);
        logBtn.setTextColor(Color.WHITE);
        logBtn.setBackground(round(CARD, 14));
        logBtn.setOnClickListener(v -> startActivity(new Intent(this, LogActivity.class)));
        col.addView(logBtn, margins(0, 8));

        startBtn = new Button(this);
        startBtn.setTextSize(18);
        startBtn.setAllCaps(false);
        startBtn.setTextColor(BG);
        startBtn.setMinimumHeight(dp(64));
        startBtn.setOnClickListener(v -> {
            if (CaptureService.running) {
                stopService(new Intent(this, CaptureService.class));
                refresh();
            } else begin();
        });
        col.addView(startBtn, margins(0, 28));

        TextView help = text("시작 후 YouTube 등 영상 앱으로 가면 자막창이 위에 뜹니다.\n"
                + "· 자막창 윗줄을 끌면 위치 이동, 아래 손잡이를 끌면 크기 조절\n"
                + "· ▲▼ 버튼으로도 크기 조절, ✕ 로 종료\n"
                + "· 넷플릭스 등 저작권 보호(DRM) 앱은 소리를 가져올 수 없습니다", 13, SUB, false);
        help.setLineSpacing(0, 1.3f);
        col.addView(help, margins(0, 16));

        setContentView(sv);
    }

    @Override
    protected void onResume() { super.onResume(); refresh(); }

    void refresh() {
        boolean on = CaptureService.running;
        startBtn.setText(on ? "통역 중지" : "통역 시작");
        startBtn.setBackground(round(on ? 0xFFFF8A5B : MINT, 16));
        statusTv.setText(on ? "● 듣는 중 — 영상 앱으로 이동하세요" : "○ 대기 중 — 시작을 누르면 다른 앱의 소리를 통역해요");
    }

    static String defModel(int p) { return p == 1 ? "deepseek-flash" : "gemini-3.8-flash"; }

    void loadProvider() {
        String sfx = provider == 1 ? "_d" : "_g";
        keyLabel.setText(provider == 1 ? "DeepSeek API 키" : "Gemini API 키");
        keyEt.setHint(provider == 1 ? "sk-로 시작하는 키" : "AQ. 또는 AIza로 시작하는 키");
        keyEt.setText(prefs.getString("key" + sfx, ""));
        String m = prefs.getString("model" + sfx, "");
        modelEt.setText(m.isEmpty() ? defModel(provider) : m);
        modelEt.setHint(defModel(provider));
    }

    void save() {
        String sfx = provider == 1 ? "_d" : "_g";
        prefs.edit()
                .putInt("provider", provider)
                .putString("key" + sfx, keyEt.getText().toString().trim())
                .putString("model" + sfx, modelEt.getText().toString().trim())
                .putInt("lang", langSp.getSelectedItemPosition())
                .putInt("mode", modeRg.getCheckedRadioButtonId() - 100)
                .apply();
    }

    void testKey() {
        save();
        String key = keyEt.getText().toString().trim();
        String model = modelEt.getText().toString().trim();
        if (key.isEmpty()) { toast("API 키를 먼저 입력하세요"); return; }
        int prov = provider;
        statusTv.setText("테스트 중… (" + model + ")");
        new Thread(() -> {
            String msg;
            try {
                String r = prov == 1 ? DeepSeek.test(key, model) : Gemini.test(key, model);
                msg = prov == 1 ? r : "✓ 연결 성공 — 모델 응답: " + (r.isEmpty() ? "(빈 응답)" : r);
            } catch (Exception e) {
                msg = "✗ 실패 — " + e.getMessage();
            }
            String m = msg;
            runOnUiThread(() -> statusTv.setText(m));
        }).start();
    }

    void begin() {
        save();
        if (keyEt.getText().toString().trim().isEmpty()) {
            toast("API 키를 먼저 입력하세요");
            return;
        }
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.RECORD_AUDIO);
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_PERMS);
            return;
        }
        if (!Settings.canDrawOverlays(this)) {
            toast("'다른 앱 위에 표시'를 허용한 뒤 다시 시작을 누르세요");
            startActivity(new Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName())));
            return;
        }
        MediaProjectionManager mpm = (MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE);
        startActivityForResult(mpm.createScreenCaptureIntent(), REQ_PROJECTION);
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] perms, int[] res) {
        if (code != REQ_PERMS) return;
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) begin();
        else toast("소리 캡처에는 오디오 권한이 필요합니다");
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        if (req != REQ_PROJECTION) return;
        if (result != RESULT_OK || data == null) {
            toast("캡처가 취소되었습니다");
            return;
        }
        Intent svc = new Intent(this, CaptureService.class)
                .putExtra("code", result).putExtra("data", data);
        startForegroundService(svc);
        startBtn.postDelayed(this::refresh, 500);
        moveTaskToBack(true);
    }

    // ---------- small UI helpers ----------
    TextView text(String s, float sp, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color);
        if (bold) t.setTypeface(null, android.graphics.Typeface.BOLD);
        return t;
    }

    TextView label(String s) { return text(s, 13, SUB, true); }

    EditText edit(String val, String hint) {
        EditText e = new EditText(this);
        e.setText(val);
        e.setHint(hint);
        e.setHintTextColor(0xFF56616B);
        e.setTextColor(Color.WHITE);
        e.setSingleLine(true);
        e.setPadding(dp(14), dp(12), dp(14), dp(12));
        e.setBackground(round(CARD, 14));
        return e;
    }

    GradientDrawable round(int color, int r) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(r));
        return g;
    }

    LinearLayout.LayoutParams margins(int l, int top) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(top);
        p.gravity = Gravity.FILL_HORIZONTAL;
        return p;
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_LONG).show(); }
}
