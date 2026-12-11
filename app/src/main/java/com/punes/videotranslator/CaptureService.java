package com.punes.videotranslator;

import android.annotation.SuppressLint;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.res.Configuration;
import android.content.pm.ServiceInfo;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioPlaybackCaptureConfiguration;
import android.media.AudioRecord;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionManager;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Process;
import android.speech.tts.TextToSpeech;

import java.io.ByteArrayOutputStream;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class CaptureService extends Service {
    static volatile boolean running = false;
    static final int RATE = 16000;
    static final String CH = "capture";

    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService net = Executors.newFixedThreadPool(8); // several pieces in flight at once
    final AtomicInteger seqGen = new AtomicInteger();
    final AtomicInteger pending = new AtomicInteger();
    final ArrayDeque<String> context = new ArrayDeque<>();

    MediaProjection projection;
    AudioRecord rec;
    Thread worker;
    volatile boolean loop;
    Overlay overlay;
    TextToSpeech tts;
    boolean ttsReady;
    String apiKey, model, target;
    int mode; // 0 subtitles, 1 voice, 2 both
    int provider; // 0 Gemini, 1 DeepSeek
    volatile long pauseUntil; // after a 429 (too many requests), wait before sending again
    volatile double level;            // latest audio loudness
    volatile int sent, answered, empty;
    volatile String lastError = "";

    final Runnable tick = new Runnable() {
        @Override public void run() {
            if (overlay == null) return;
            int bars = (int) Math.min(5, level / 300);
            StringBuilder b = new StringBuilder("소리 ");
            for (int i = 0; i < 5; i++) b.append(i < bars ? '●' : '○');
            b.append(" · 보냄 ").append(sent).append(" · 받음 ").append(answered);
            if (empty > 0) b.append(" (말 없음 ").append(empty).append(")");
            long wait = pauseUntil - System.currentTimeMillis();
            if (wait > 0) b.append(" · 한도 초과, ").append(wait / 1000 + 1).append("초 쉬는 중");
            if (!lastError.isEmpty()) b.append(" · ⚠ ").append(lastError);
            overlay.setStatus(b.toString());
            main.postDelayed(this, 500);
        }
    };

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        if (overlay != null) overlay.onRotate();
    }

    @Override
    public IBinder onBind(Intent i) { return null; }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent == null || "STOP".equals(intent.getAction())) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;

        NotificationManager nm = getSystemService(NotificationManager.class);
        nm.createNotificationChannel(new NotificationChannel(CH, "통역 실행 중", NotificationManager.IMPORTANCE_LOW));
        PendingIntent stopPi = PendingIntent.getService(this, 0,
                new Intent(this, CaptureService.class).setAction("STOP"), PendingIntent.FLAG_IMMUTABLE);
        PendingIntent openPi = PendingIntent.getActivity(this, 1,
                new Intent(this, MainActivity.class), PendingIntent.FLAG_IMMUTABLE);
        Notification n = new Notification.Builder(this, CH)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("영상 통역 중")
                .setContentText("다른 앱의 소리를 듣고 있어요")
                .setContentIntent(openPi)
                .addAction(new Notification.Action.Builder(null, "종료", stopPi).build())
                .setOngoing(true)
                .build();
        startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION);

        SharedPreferences p = getSharedPreferences("cfg", MODE_PRIVATE);
        provider = p.getInt("provider", 0);
        String sfx = provider == 1 ? "_d" : "_g";
        apiKey = p.getString("key" + sfx, "");
        model = p.getString("model" + sfx, "");
        if (model.isEmpty()) model = MainActivity.defModel(provider);
        target = MainActivity.LANGS[p.getInt("lang", 0)];
        mode = p.getInt("mode", 0);

        int code = intent.getIntExtra("code", 0);
        Intent data = intent.getParcelableExtra("data");
        MediaProjectionManager mpm = getSystemService(MediaProjectionManager.class);
        try {
            projection = mpm.getMediaProjection(code, data);
        } catch (Exception e) {
            projection = null;
        }
        if (projection == null) {
            stopSelf();
            return START_NOT_STICKY;
        }
        projection.registerCallback(new MediaProjection.Callback() {
            @Override public void onStop() { main.post(CaptureService.this::stopSelf); }
        }, main);

        Opus.cacheDir = getCacheDir();
        overlay = new Overlay(this, "원어 → " + target, this::stopSelf);
        if (mode >= 1) initTts();
        running = true;
        startCapture();
        return START_NOT_STICKY;
    }

    void initTts() {
        tts = new TextToSpeech(this, status -> {
            if (status != TextToSpeech.SUCCESS) return;
            Locale loc = Locale.KOREAN;
            if (target.equals("English")) loc = Locale.US;
            else if (target.equals("日本語")) loc = Locale.JAPANESE;
            else if (target.equals("中文")) loc = Locale.CHINESE;
            tts.setLanguage(loc);
            // assistant usage is not matched by our capture, so we don't re-translate our own voice
            tts.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANT)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build());
            ttsReady = true;
        });
    }

    @SuppressLint("MissingPermission")
    void startCapture() {
        try {
            AudioPlaybackCaptureConfiguration cfg = new AudioPlaybackCaptureConfiguration.Builder(projection)
                    .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                    .addMatchingUsage(AudioAttributes.USAGE_GAME)
                    .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                    .build();
            AudioFormat fmt = new AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(RATE)
                    .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                    .build();
            int min = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            rec = new AudioRecord.Builder()
                    .setAudioFormat(fmt)
                    .setBufferSizeInBytes(Math.max(min * 4, RATE * 2))
                    .setAudioPlaybackCaptureConfig(cfg)
                    .build();
            rec.startRecording();
            Log.d("캡처 시작  state=" + rec.getRecordingState() + "  엔진=" + (provider == 1 ? "DeepSeek" : "Gemini") + "  모델=" + model + "  번역=" + target);
        } catch (Exception e) {
            Log.d("캡처 실패: " + e);
            overlay.setStatus("소리 캡처 실패: " + e.getMessage());
            return;
        }
        loop = true;
        worker = new Thread(this::captureLoop, "capture");
        worker.start();
        main.post(tick);
    }

    // "Growing window" pseudo-streaming:
    // while someone is talking, every second the audio of the current sentence SO FAR is sent again,
    // so a rough subtitle appears quickly and is corrected as more words arrive (like streaming).
    // At a pause (or after 8 s) the whole sentence is sent once more as the final version.
    static final int PARTIAL_EVERY = 7;   // frames of 100 ms = 0.7 s
    static final int PREVIEWS_IN_FLIGHT = 2; // previews of one sentence that may run at the same time
    final java.util.Map<Integer, Integer> partialBusy = new java.util.concurrent.ConcurrentHashMap<>();

    int busy(int seq) { Integer b = partialBusy.get(seq); return b == null ? 0 : b; }
    final java.util.Map<Integer, Integer> appliedRev = new java.util.concurrent.ConcurrentHashMap<>();

    void captureLoop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO);
        short[] frame = new short[RATE / 10]; // 100 ms
        ByteArrayOutputStream seg = new ByteArrayOutputStream();
        int segFrames = 0, silentRun = 0, sinceSnap = 0, seq = 0, rev = 0;
        boolean voiced = false;
        while (loop) {
            int n = rec.read(frame, 0, frame.length);
            if (n <= 0) continue;
            long sum = 0;
            for (int i = 0; i < n; i++) sum += (long) frame[i] * frame[i];
            double rms = Math.sqrt(sum / (double) n);
            level = rms;
            boolean speech = rms > 250;
            if (speech) { voiced = true; silentRun = 0; } else silentRun++;
            if (!voiced) continue; // skip leading silence
            if (seq == 0) { seq = seqGen.incrementAndGet(); rev = 0; }
            for (int i = 0; i < n; i++) {
                seg.write(frame[i] & 0xff);
                seg.write((frame[i] >> 8) & 0xff);
            }
            segFrames++;
            sinceSnap++;
            boolean cut = segFrames >= 60 || (segFrames >= 10 && silentRun >= 3) || silentRun >= 10;
            if (cut) {
                if (segFrames - silentRun >= 5) send(seq, ++rev, seg.toByteArray(), true);
                seg.reset();
                segFrames = 0;
                silentRun = 0;
                sinceSnap = 0;
                voiced = false;
                seq = 0;
            } else if (sinceSnap >= PARTIAL_EVERY && segFrames - silentRun >= 6 && busy(seq) < PREVIEWS_IN_FLIGHT) {
                sinceSnap = 0;
                send(seq, ++rev, seg.toByteArray(), false);
            }
        }
    }

    void send(int seq, int rev, byte[] pcm, boolean fin) {
        if (System.currentTimeMillis() < pauseUntil) { Log.d("건너뜀: 한도 초과 대기 중"); return; }
        if (!fin && pending.get() >= 8) return; // too busy: skip this preview, the final one still goes
        Log.d("#" + seq + "." + rev + (fin ? " 최종" : " 미리보기") + " 전송  " + pcm.length / 32 + "ms");
        if (!fin) partialBusy.merge(seq, 1, Integer::sum);
        pending.incrementAndGet();
        sent++;
        final String ctx;
        synchronized (context) { ctx = String.join(" ", context); }
        net.execute(() -> {
            try {
                String[] r = provider == 1
                        ? DeepSeek.translate(apiKey, model, target, pcm, RATE, ctx,
                            orig -> main.post(() -> show(seq, rev, orig, null, fin)))
                        : Gemini.translate(apiKey, model, target, pcm, RATE, ctx);
                answered++;
                lastError = "";
                Log.d("결과 #" + seq + "." + rev + (fin ? " 최종" : "") + "  원문=\"" + Log.cut(r[0], 80) + "\"  번역=\"" + Log.cut(r[1], 80) + "\"");
                if (r[0].isEmpty() && r[1].isEmpty()) { empty++; return; }
                if (fin) synchronized (context) {
                    context.addLast(r[0]);
                    while (context.size() > 3) context.removeFirst();
                }
                main.post(() -> {
                    boolean shown = show(seq, rev, r[0], r[1], fin);
                    if (shown && fin && mode >= 1 && ttsReady && !r[1].isEmpty())
                        tts.speak(r[1], TextToSpeech.QUEUE_ADD, null, "t" + System.nanoTime());
                });
            } catch (Exception e) {
                String msg = String.valueOf(e.getMessage());
                Log.d("오류: " + msg);
                if (msg.contains(" 429")) pauseUntil = System.currentTimeMillis() + 20000;
                lastError = msg;
            } finally {
                if (!fin) partialBusy.computeIfPresent(seq, (k, v) -> v <= 1 ? null : v - 1);
                pending.decrementAndGet();
            }
        });
    }

    /** Shows a result unless a newer version of the same sentence is already on screen. Main thread only. */
    boolean show(int seq, int rev, String orig, String trans, boolean fin) {
        Integer cur = appliedRev.get(seq);
        if (cur != null && cur > rev) return false;
        appliedRev.put(seq, rev);
        if (appliedRev.size() > 200) appliedRev.clear();
        if (overlay != null) overlay.put(seq, orig, trans, !fin);
        return true;
    }

    @Override
    public void onDestroy() {
        Log.d("통역 종료  보냄=" + sent + " 받음=" + answered);
        running = false;
        main.removeCallbacks(tick);
        loop = false;
        try { if (worker != null) worker.join(500); } catch (InterruptedException ignored) {}
        if (rec != null) { try { rec.stop(); } catch (Exception ignored) {} rec.release(); rec = null; }
        if (projection != null) { projection.stop(); projection = null; }
        if (overlay != null) { overlay.remove(); overlay = null; }
        if (tts != null) { tts.shutdown(); tts = null; }
        net.shutdownNow();
        stopForeground(STOP_FOREGROUND_REMOVE);
        super.onDestroy();
    }
}
