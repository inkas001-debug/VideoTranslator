package com.punes.videotranslator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** DeepSeek: speech-to-text (/v1/tools/asr), then text translation (/chat/completions). */
final class DeepSeek {
    private DeepSeek() {}

    static final String BASE = "https://api.deepseek.com";

    interface OnOriginal { void got(String original); }

    /** Returns {original, translation}. onOriginal is called as soon as speech recognition finishes. */
    static String[] translate(String key, String model, String target, byte[] pcm, int rate, String context,
                              OnOriginal onOriginal) throws Exception {
        String original = asrPcm(key, pcm, rate);
        if (original.isEmpty()) return new String[]{"", ""};
        if (onOriginal != null) onOriginal.got(original);
        String lang = english(target);
        String sys = "You translate English or other foreign-language video subtitles into " + lang + ". "
                + "ALWAYS answer in " + lang + " only" + (lang.equals("Chinese") ? "" : " (never Chinese)") + ". "
                + "Reply with the translation only, natural and short, no quotes or notes."
                + (context.isEmpty() ? "" : " Earlier lines, for context only: \"" + context + "\"");
        String translation = chat(key, model, sys, original);
        return new String[]{original, translation};
    }

    /** Checks balance, translation and speech recognition one by one; each result goes to the log. */
    static String english(String target) {
        switch (target) {
            case "한국어": return "Korean";
            case "日本語": return "Japanese";
            case "中文": return "Chinese";
            default: return "English";
        }
    }

    static String test(String key, String model) throws Exception {
        StringBuilder out = new StringBuilder();
        try {
            out.append("잔액: ").append(balance(key));
        } catch (Exception e) { out.append("잔액 확인 실패: ").append(e.getMessage()); }
        try {
            out.append("\n번역(채팅): ✓ ").append(chat(key, model, "You are a test.", "Reply with exactly: OK"));
        } catch (Exception e) { out.append("\n번역(채팅): ✗ ").append(e.getMessage()); }
        try {
            asr(key, Gemini.wav(new byte[16000 * 2], 16000)); // 1 s of silence
            out.append("\n음성인식: ✓");
        } catch (Exception e) { out.append("\n음성인식: ✗ ").append(e.getMessage()); }
        return out.toString();
    }

    static String balance(String key) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + "/user/balance").openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(15000);
        c.setRequestProperty("Authorization", "Bearer " + key);
        Log.d("→ GET /user/balance");
        JSONObject res = finish(c, "DeepSeek 잔액", System.currentTimeMillis());
        StringBuilder b = new StringBuilder(res.optBoolean("is_available") ? "사용 가능" : "사용 불가");
        JSONArray infos = res.optJSONArray("balance_infos");
        if (infos != null) for (int i = 0; i < infos.length(); i++) {
            JSONObject o = infos.getJSONObject(i);
            b.append(" · 총 ").append(o.optString("total_balance")).append(' ').append(o.optString("currency"))
             .append(" (무료 ").append(o.optString("granted_balance"))
             .append(", 충전 ").append(o.optString("topped_up_balance")).append(")");
        }
        return b.toString();
    }

    /** Sends compressed Ogg Opus when the device can make it (much smaller upload), otherwise WAV. */
    static String asrPcm(String key, byte[] pcm, int rate) throws Exception {
        if (!Opus.broken && Opus.cacheDir != null) {
            byte[] ogg = null;
            long t = System.currentTimeMillis();
            try {
                ogg = Opus.encode(pcm, rate);
            } catch (Exception e) {
                Opus.broken = true;
                Log.d("Opus 압축 불가, WAV로 전환: " + e);
            }
            if (ogg != null) {
                Log.d("Opus 압축  " + pcm.length / 1024 + "KB → " + ogg.length / 1024 + "KB  " + (System.currentTimeMillis() - t) + "ms");
                try {
                    return asr(key, ogg, "speech.ogg", "audio/ogg", pcm.length / 32);
                } catch (Exception e) {
                    if (!String.valueOf(e.getMessage()).contains(" 400")) throw e;
                    Opus.broken = true; // server did not accept our Ogg: use WAV from now on
                    Log.d("서버가 Ogg를 거부, WAV로 전환");
                }
            }
        }
        return asr(key, Gemini.wav(pcm, rate), "speech.wav", "audio/wav", pcm.length / 32);
    }

    static String asr(String key, byte[] wav) throws Exception {
        return asr(key, wav, "speech.wav", "audio/wav", (wav.length - 44) / 32);
    }

    static String asr(String key, byte[] wav, String filename, String mime, int ms) throws Exception {
        long t0 = System.currentTimeMillis();
        String boundary = "----vt" + System.nanoTime();
        HttpURLConnection c = open(BASE + "/v1/tools/asr", key);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream os = c.getOutputStream()) {
            os.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"" + filename + "\"\r\n"
                    + "Content-Type: " + mime + "\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.write(wav);
            os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        Log.d("→ POST /v1/tools/asr  " + filename + " " + wav.length / 1024 + "KB (" + ms + "ms)");
        JSONObject res = finish(c, "DeepSeek 음성인식", t0);
        return res.optString("text", "").trim();
    }

    static String chat(String key, String model, String system, String user) throws Exception {
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("temperature", 0.2)
                .put("max_tokens", 400)
                .put("stream", false)
                .put("thinking", new JSONObject().put("type", "disabled")) // no "thinking" step: much faster
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", system))
                        .put(new JSONObject().put("role", "user").put("content", user)));
        long t0 = System.currentTimeMillis();
        HttpURLConnection c = open(BASE + "/chat/completions", key);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        Log.d("→ POST /chat/completions  model=" + model + "  \"" + Log.cut(user, 80) + "\"");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        JSONObject res = finish(c, "DeepSeek 번역", t0);
        JSONArray choices = res.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return "";
        return choices.getJSONObject(0).getJSONObject("message").optString("content", "").trim();
    }

    private static HttpURLConnection open(String url, String key) throws Exception {
        HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("Authorization", "Bearer " + key);
        return c;
    }

    private static JSONObject finish(HttpURLConnection c, String what, long t0) throws Exception {
        int code = c.getResponseCode();
        String resp = read(code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        Log.d("← " + what + "  HTTP " + code + "  " + (System.currentTimeMillis() - t0) + "ms  " + Log.cut(resp, 300));
        if (code >= 400) {
            String msg = resp;
            try {
                JSONObject e = new JSONObject(resp);
                Object err = e.opt("error");
                if (err instanceof JSONObject) msg = ((JSONObject) err).optString("message", resp);
                else if (err != null) msg = err.toString();
                else msg = e.optString("message", resp);
            } catch (Exception ignored) {}
            if (msg.length() > 160) msg = msg.substring(0, 160);
            throw new Exception(what + " " + code + ": " + msg);
        }
        return new JSONObject(resp);
    }

    private static String read(InputStream is) throws Exception {
        if (is == null) return "";
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = is.read(buf)) > 0) b.write(buf, 0, n);
        is.close();
        return b.toString("UTF-8");
    }
}
