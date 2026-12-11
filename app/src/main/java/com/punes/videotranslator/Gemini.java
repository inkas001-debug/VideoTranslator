package com.punes.videotranslator;

import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

final class Gemini {
    private Gemini() {}

    /** Sends a tiny text request to check the key and model. Returns the model's reply. */
    static String test(String key, String model) throws Exception {
        JSONObject body = new JSONObject().put("contents", new JSONArray().put(new JSONObject()
                .put("role", "user")
                .put("parts", new JSONArray().put(new JSONObject().put("text", "Reply with exactly: OK")))));
        return extractText(post(key, model, body));
    }

    static JSONObject post(String key, String model, JSONObject body) throws Exception {
        long t0 = System.currentTimeMillis();
        Log.d("→ Gemini " + model + "  " + body.toString().length() / 1024 + "KB");
        URL url = new URL("https://generativelanguage.googleapis.com/v1beta/models/" + model + ":generateContent");
        HttpURLConnection c = (HttpURLConnection) url.openConnection();
        c.setRequestMethod("POST");
        c.setConnectTimeout(10000);
        c.setReadTimeout(30000);
        c.setDoOutput(true);
        c.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        c.setRequestProperty("x-goog-api-key", key);
        try (OutputStream os = c.getOutputStream()) {
            os.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        int code = c.getResponseCode();
        String resp = read(code < 400 ? c.getInputStream() : c.getErrorStream());
        c.disconnect();
        Log.d("← Gemini  HTTP " + code + "  " + (System.currentTimeMillis() - t0) + "ms  " + Log.cut(resp, 300));
        if (code >= 400) {
            String msg = resp;
            try { msg = new JSONObject(resp).getJSONObject("error").getString("message"); } catch (Exception ignored) {}
            if (msg.length() > 160) msg = msg.substring(0, 160);
            throw new Exception("Gemini " + code + ": " + msg);
        }
        return new JSONObject(resp);
    }

    static String extractText(JSONObject res) throws Exception {
        JSONArray cands = res.optJSONArray("candidates");
        if (cands == null || cands.length() == 0) return "";
        JSONObject content = cands.getJSONObject(0).optJSONObject("content");
        if (content == null) return "";
        JSONArray outParts = content.optJSONArray("parts");
        if (outParts == null) return "";
        for (int i = 0; i < outParts.length(); i++) {
            JSONObject p = outParts.getJSONObject(i);
            if (p.optBoolean("thought", false)) continue;
            if (p.has("text")) return p.getString("text").trim();
        }
        return "";
    }

    /** Returns {original, translation}. */
    static String[] translate(String key, String model, String target, byte[] pcm, int rate, String context) throws Exception {
        String wav = Base64.encodeToString(wav(pcm, rate), Base64.NO_WRAP);
        String prompt = "You receive a short audio clip cut from a video. "
                + "1) Transcribe the spoken words exactly, in their original language. "
                + "2) Translate them naturally into " + DeepSeek.english(target) + ", as subtitles. "
                + "Ignore music and noise. If nobody speaks, return empty strings. "
                + (context.isEmpty() ? "" : "Previous lines, for context only (do not repeat them): \"" + context + "\". ")
                + "Answer only with JSON: {\"original\": \"...\", \"translation\": \"...\"}";

        JSONArray parts = new JSONArray()
                .put(new JSONObject().put("text", prompt))
                .put(new JSONObject().put("inline_data",
                        new JSONObject().put("mime_type", "audio/wav").put("data", wav)));
        JSONObject body = new JSONObject()
                .put("contents", new JSONArray().put(new JSONObject().put("role", "user").put("parts", parts)))
                .put("generationConfig", new JSONObject()
                        .put("responseMimeType", "application/json")
                        .put("temperature", 0.2));

        String text = extractText(post(key, model, body));
        text = text.trim();
        if (text.isEmpty()) return new String[]{"", ""};
        if (text.startsWith("```")) {
            text = text.replaceFirst("^```(json)?", "").replaceFirst("```\\s*$", "").trim();
        }
        JSONObject o = new JSONObject(text);
        return new String[]{o.optString("original", "").trim(), o.optString("translation", "").trim()};
    }

    static byte[] wav(byte[] pcm, int rate) {
        ByteArrayOutputStream out = new ByteArrayOutputStream(pcm.length + 44);
        int byteRate = rate * 2;
        writeStr(out, "RIFF"); writeInt(out, 36 + pcm.length); writeStr(out, "WAVE");
        writeStr(out, "fmt "); writeInt(out, 16); writeShort(out, 1); writeShort(out, 1);
        writeInt(out, rate); writeInt(out, byteRate); writeShort(out, 2); writeShort(out, 16);
        writeStr(out, "data"); writeInt(out, pcm.length);
        out.write(pcm, 0, pcm.length);
        return out.toByteArray();
    }

    private static void writeStr(ByteArrayOutputStream o, String s) { o.write(s.getBytes(StandardCharsets.US_ASCII), 0, 4); }
    private static void writeInt(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); o.write(v >> 16); o.write(v >> 24); }
    private static void writeShort(ByteArrayOutputStream o, int v) { o.write(v); o.write(v >> 8); }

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
