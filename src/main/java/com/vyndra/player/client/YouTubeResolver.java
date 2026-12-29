package com.vyndra.player.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

/**
 * EXPERIMENTAL: turns a YouTube watch link into a direct video file link (a small mp4 with sound),
 * the same way mobile apps ask YouTube for it. YouTube changes this often, so it can stop working at any time;
 * then a clear message is shown and a normal video link or a local file still works.
 */
final class YouTubeResolver {
    private YouTubeResolver() {}

    static boolean isYouTube(String url) {
        return videoId(url) != null;
    }

    /** The 11 character video id of a watch / youtu.be / shorts / embed / live link, or null. */
    static String videoId(String url) {
        try {
            URI uri = URI.create(url.trim());
            String host = uri.getHost() == null ? "" : uri.getHost().toLowerCase(Locale.ROOT);
            String path = uri.getPath() == null ? "" : uri.getPath();
            String id = null;
            if (host.equals("youtu.be")) {
                id = path.length() > 1 ? path.substring(1) : null;
            } else if (host.equals("youtube.com") || host.endsWith(".youtube.com")) {
                if (path.equals("/watch")) {
                    String q = uri.getRawQuery();
                    if (q != null) {
                        for (String part : q.split("&")) {
                            if (part.startsWith("v=")) id = part.substring(2);
                        }
                    }
                } else {
                    for (String prefix : new String[] {"/shorts/", "/embed/", "/live/", "/v/"}) {
                        if (path.startsWith(prefix)) id = path.substring(prefix.length());
                    }
                }
            }
            if (id == null) return null;
            int slash = id.indexOf('/');
            if (slash >= 0) id = id.substring(0, slash);
            return id.matches("[A-Za-z0-9_-]{11}") ? id : null;
        } catch (RuntimeException invalid) {
            return null;
        }
    }

    /** Returns a direct https link to a progressive mp4 (video + sound). Throws IllegalArgumentException with a readable reason. */
    static String resolve(String url) throws Exception {
        String id = videoId(url);
        if (id == null) throw new IllegalArgumentException("This is not a valid YouTube video link.");
        String lastReason = null;
        for (int client = 0; client < 2; client++) {
            JsonObject response;
            try {
                response = ask(id, client);
            } catch (java.io.IOException network) {
                lastReason = "network problem (" + network.getMessage() + ")";
                continue;
            }
            JsonObject status = response.has("playabilityStatus") && response.get("playabilityStatus").isJsonObject()
                    ? response.getAsJsonObject("playabilityStatus") : null;
            if (status != null && status.has("status") && !"OK".equals(status.get("status").getAsString())) {
                String reason = status.has("reason") ? status.get("reason").getAsString() : status.get("status").getAsString();
                lastReason = reason;
                continue;
            }
            String best = pick(response);
            if (best != null) return best;
            lastReason = "YouTube gave no direct file for this video";
        }
        throw new IllegalArgumentException("YouTube link could not be opened (" + lastReason + "). YouTube support is experimental: "
                + "use a direct video link, or save the video into vyndra_video/videos and play it from there.");
    }

    private static String pick(JsonObject response) {
        if (!response.has("streamingData") || !response.get("streamingData").isJsonObject()) return null;
        JsonObject data = response.getAsJsonObject("streamingData");
        if (!data.has("formats") || !data.get("formats").isJsonArray()) return null;
        JsonArray formats = data.getAsJsonArray("formats");
        String best = null;
        int bestHeight = -1;
        int limit = Math.max(360, ClientConfig.maxHeight());
        for (JsonElement element : formats) {
            if (!element.isJsonObject()) continue;
            JsonObject f = element.getAsJsonObject();
            if (!f.has("url")) continue; // protected (cipher) formats are not supported
            String mime = f.has("mimeType") ? f.get("mimeType").getAsString() : "";
            if (!mime.startsWith("video/mp4")) continue;
            int height = f.has("height") ? f.get("height").getAsInt() : 0;
            if (height > limit) continue;
            if (height > bestHeight) {
                bestHeight = height;
                best = f.get("url").getAsString();
            }
        }
        return best;
    }

    private static JsonObject ask(String id, int client) throws Exception {
        String clientJson;
        String userAgent;
        String clientId;
        String version;
        if (client == 0) {
            version = "1.60.19";
            clientId = "28";
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";
            clientJson = "{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.60.19\",\"deviceMake\":\"Oculus\","
                    + "\"deviceModel\":\"Quest 3\",\"androidSdkVersion\":32,\"osName\":\"Android\",\"osVersion\":\"12L\","
                    + "\"hl\":\"en\",\"gl\":\"US\"}";
        } else {
            version = "20.10.4";
            clientId = "5";
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)";
            clientJson = "{\"clientName\":\"IOS\",\"clientVersion\":\"20.10.4\",\"deviceMake\":\"Apple\","
                    + "\"deviceModel\":\"iPhone16,2\",\"osName\":\"iPhone\",\"osVersion\":\"18.3.2.22D82\","
                    + "\"hl\":\"en\",\"gl\":\"US\"}";
        }
        String body = "{\"context\":{\"client\":" + clientJson + "},\"videoId\":\"" + id
                + "\",\"contentCheckOk\":true,\"racyCheckOk\":true}";
        HttpURLConnection c = (HttpURLConnection) new URL("https://www.youtube.com/youtubei/v1/player?prettyPrint=false").openConnection();
        try {
            c.setRequestMethod("POST");
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setDoOutput(true);
            c.setRequestProperty("Content-Type", "application/json");
            c.setRequestProperty("User-Agent", userAgent);
            c.setRequestProperty("X-YouTube-Client-Name", clientId);
            c.setRequestProperty("X-YouTube-Client-Version", version);
            c.setRequestProperty("Origin", "https://www.youtube.com");
            try (OutputStream out = c.getOutputStream()) {
                out.write(body.getBytes(StandardCharsets.UTF_8));
            }
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = c.getInputStream()) {
                ByteArrayOutputStream buffer = new ByteArrayOutputStream();
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, n);
                    if (buffer.size() > 4_000_000) throw new java.io.IOException("answer too big");
                }
                JsonElement parsed = JsonParser.parseString(buffer.toString(StandardCharsets.UTF_8));
                if (!parsed.isJsonObject()) throw new java.io.IOException("unexpected answer");
                return parsed.getAsJsonObject();
            }
        } finally {
            c.disconnect();
        }
    }
}
