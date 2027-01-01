package com.vyndra.player.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Solves YouTube's "sig" (signature of protected links) and "n" (speed check) puzzles. They change with every
 * YouTube player update, so they are sent to the same decoder service the PipePipe app uses. Returns null when
 * the service or the page does not answer; the caller then keeps the link as it is.
 */
final class YouTubeDecoder {
    private static final String API = "https://api.pipepipe.dev/decoder/decode";
    private static final String API_AGENT = "PipePipe/4.9.0";
    private static final String WEB_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";
    private static final Pattern PLAYER = Pattern.compile("/s/player/([0-9a-fA-F]{8})/");

    private static final Map<String, String> solved = new ConcurrentHashMap<>();
    private static final Map<String, String> players = new ConcurrentHashMap<>();

    private YouTubeDecoder() {}

    /** The 8 character id of the player script YouTube uses for this video, or null. */
    static String playerId(String videoId) {
        String known = players.get(videoId);
        if (known != null) return known;
        try {
            String html = read("https://www.youtube.com/watch?v=" + videoId + "&hl=en", WEB_AGENT, 3_000_000);
            Matcher m = PLAYER.matcher(html);
            if (!m.find()) return null;
            players.put(videoId, m.group(1));
            return m.group(1);
        } catch (Exception e) {
            return null;
        }
    }

    static String decodeN(String player, String value) {
        return decode(player, "n", value);
    }

    static String decodeSig(String player, String value) {
        return decode(player, "sig", value);
    }

    private static String decode(String player, String type, String value) {
        String key = player + ":" + type + ":" + value;
        String cached = solved.get(key);
        if (cached != null) return cached;
        try {
            String url = API + "?player=" + player + "&" + type + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
            JsonObject root = JsonParser.parseString(read(url, API_AGENT, 200_000)).getAsJsonObject();
            if (!"result".equals(text(root, "type"))) return null;
            JsonObject first = root.getAsJsonArray("responses").get(0).getAsJsonObject();
            if (!"result".equals(text(first, "type"))) return null;
            JsonObject data = first.getAsJsonObject("data");
            if (data == null || !data.has(value) || !data.get(value).isJsonPrimitive()) return null;
            String out = data.get(value).getAsString();
            if (out.isEmpty()) return null;
            solved.put(key, out);
            return out;
        } catch (Exception e) {
            return null;
        }
    }

    private static String text(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : "";
    }

    private static String read(String address, String agent, int limit) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        try {
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(12000);
            conn.setRequestProperty("User-Agent", agent);
            if (conn.getResponseCode() / 100 != 2) throw new java.io.IOException("HTTP " + conn.getResponseCode());
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, n);
                    if (buffer.size() > limit) throw new java.io.IOException("too large");
                }
            }
            return buffer.toString(StandardCharsets.UTF_8);
        } finally {
            conn.disconnect();
        }
    }
}
