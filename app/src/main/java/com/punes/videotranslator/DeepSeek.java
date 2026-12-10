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

    /** Returns {original, translation}. */
    static String[] translate(String key, String model, String target, byte[] pcm, int rate, String context) throws Exception {
        String original = asr(key, Gemini.wav(pcm, rate));
        if (original.isEmpty()) return new String[]{"", ""};
        String sys = "You translate video subtitles into " + target + ". "
                + "Reply with the translation only, natural and short, no quotes or notes."
                + (context.isEmpty() ? "" : " Earlier lines, for context only: \"" + context + "\"");
        String translation = chat(key, model, sys, original);
        return new String[]{original, translation};
    }

    static String test(String key, String model) throws Exception {
        return chat(key, model, "You are a test.", "Reply with exactly: OK");
    }

    static String asr(String key, byte[] wav) throws Exception {
        String boundary = "----vt" + System.nanoTime();
        HttpURLConnection c = open(BASE + "/v1/tools/asr", key);
        c.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream os = c.getOutputStream()) {
            os.write(("--" + boundary + "\r\n"
                    + "Content-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\n"
                    + "Content-Type: audio/wav\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            os.write(wav);
            os.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        JSONObject res = finish(c, "DeepSeek 음성인식");
        return res.optString("text", "").trim();
    }

    static String chat(String key, String model, String system, String user) throws Exception {
        JSONObject body = new JSONObject()
                .put("model", model)
                .put("temperature", 0.2)
                .put("max_tokens", 400)
                .put("stream", false)
                .put("messages", new JSONArray()
                        .put(new JSONObject().put("role", "system").put("content", system))
                        .put(new JSONObject().put("role", "user").put("content", user)));
        HttpURLConnection c = open(BASE + "/chat/completions", key);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        JSONObject res = finish(c, "DeepSeek 번역");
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

    private static JSONObject finish(HttpURLConnection c, String what) throws Exception {
        int code = c.getResponseCode();
        String resp = read(code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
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
