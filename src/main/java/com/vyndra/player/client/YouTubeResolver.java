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

    /** video = direct link to a picture file; audio = direct link to a separate sound file, or null when the video has sound. */
    record Result(String video, String audio) {}

    /** Per yt-dlp's PO-token guide only these need no PO token: android_vr and web_embedded (embeddable videos only). */
    private static final String[] CLIENT_NAMES = {"ANDROID_VR", "WEB_EMBEDDED"};

    /** The user agent the android_vr links expect (the file download uses it too). */
    static final String ANDROID_VR_AGENT = "com.google.android.apps.youtube.vr.oculus/1.60.19 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip";

    /** Returns direct links for the video (and its sound). Throws IllegalArgumentException with a readable reason. */
    static Result resolve(String url) throws Exception {
        String id = videoId(url);
        if (id == null) throw new IllegalArgumentException("This is not a valid YouTube video link.");
        StringBuilder report = new StringBuilder();
        for (int client = 0; client < CLIENT_NAMES.length; client++) {
            JsonObject response;
            try {
                response = ask(id, client);
            } catch (java.io.IOException network) {
                report.append(CLIENT_NAMES[client]).append(": ").append(network.getMessage()).append("; ");
                continue;
            }
            JsonObject status = response.has("playabilityStatus") && response.get("playabilityStatus").isJsonObject()
                    ? response.getAsJsonObject("playabilityStatus") : null;
            if (status != null && status.has("status") && !"OK".equals(status.get("status").getAsString())) {
                String reason = status.has("reason") ? status.get("reason").getAsString() : status.get("status").getAsString();
                report.append(CLIENT_NAMES[client]).append(": ").append(reason).append("; ");
                continue;
            }
            Result best = pick(response);
            if (best != null) return best;
            report.append(CLIENT_NAMES[client]).append(": ").append(describe(response)).append("; ");
        }
        throw new IllegalArgumentException("YouTube link could not be opened [" + report + "]. YouTube support is experimental: "
                + "use a direct video link, or save the video into vyndra_video/videos and play it from there.");
    }

    private static String describe(JsonObject response) {
        if (!response.has("streamingData") || !response.get("streamingData").isJsonObject()) return "no streamingData";
        JsonObject data = response.getAsJsonObject("streamingData");
        int formats = data.has("formats") && data.get("formats").isJsonArray() ? data.getAsJsonArray("formats").size() : 0;
        int adaptive = data.has("adaptiveFormats") && data.get("adaptiveFormats").isJsonArray() ? data.getAsJsonArray("adaptiveFormats").size() : 0;
        int withUrl = 0;
        for (String key : new String[] {"formats", "adaptiveFormats"}) {
            if (!data.has(key) || !data.get(key).isJsonArray()) continue;
            for (JsonElement e : data.getAsJsonArray(key)) if (e.isJsonObject() && e.getAsJsonObject().has("url")) withUrl++;
        }
        return formats + " progressive, " + adaptive + " adaptive, " + withUrl + " with a link";
    }

    private record Found(String url, long score) {}

    private static Result pick(JsonObject response) {
        if (!response.has("streamingData") || !response.get("streamingData").isJsonObject()) return null;
        JsonObject data = response.getAsJsonObject("streamingData");
        int limit = Math.max(360, Math.min(720, ClientConfig.maxHeight()));
        Found progressive = best(data, "formats", "video/mp4", limit, false, "avc1");
        if (progressive == null) progressive = best(data, "formats", "video/mp4", limit, false, null);
        // separate picture and sound files: sharper (up to the limit), but two downloads; avc1 (h264) decodes everywhere
        Found video = best(data, "adaptiveFormats", "video/mp4", limit, false, "avc1");
        Found audio = best(data, "adaptiveFormats", "audio/mp4", 0, true, null);
        if (video != null && audio != null && (progressive == null || video.score() > progressive.score())) {
            return new Result(video.url(), audio.url());
        }
        if (progressive != null) return new Result(progressive.url(), null);
        return null;
    }

    /** The best link of one kind: highest picture height (or highest bitrate for sound) with a direct url. */
    private static Found best(JsonObject data, String key, String mimePrefix, int maxHeight, boolean byBitrate, String codec) {
        if (!data.has(key) || !data.get(key).isJsonArray()) return null;
        JsonArray list = data.getAsJsonArray(key);
        Found found = null;
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject f = element.getAsJsonObject();
            if (!f.has("url")) continue; // protected (cipher) formats are not supported
            String mime = f.has("mimeType") ? f.get("mimeType").getAsString() : "";
            if (!mime.startsWith(mimePrefix)) continue;
            if (codec != null && !mime.contains(codec)) continue;
            long score;
            if (byBitrate) {
                score = f.has("bitrate") ? f.get("bitrate").getAsLong() : 0;
            } else {
                int height = f.has("height") ? f.get("height").getAsInt() : 0;
                if (height > maxHeight) continue;
                score = height;
            }
            if (found == null || score > found.score()) found = new Found(f.get("url").getAsString(), score);
        }
        return found;
    }

    private static JsonObject ask(String id, int client) throws Exception {
        String clientJson;
        String userAgent;
        String clientId;
        String version;
        String extra = "";
        if (client == 0) {
            version = "1.60.19";
            clientId = "28";
            userAgent = ANDROID_VR_AGENT;
            clientJson = "{\"clientName\":\"ANDROID_VR\",\"clientVersion\":\"1.60.19\",\"deviceMake\":\"Oculus\","
                    + "\"deviceModel\":\"Quest 3\",\"androidSdkVersion\":32,\"osName\":\"Android\",\"osVersion\":\"12L\","
                    + "\"hl\":\"en\",\"gl\":\"US\"}";
        } else {
            version = "1.20250310.01.00";
            clientId = "56";
            userAgent = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36";
            clientJson = "{\"clientName\":\"WEB_EMBEDDED_PLAYER\",\"clientVersion\":\"1.20250310.01.00\",\"hl\":\"en\",\"gl\":\"US\"}";
            extra = ",\"thirdParty\":{\"embedUrl\":\"https://www.youtube.com/\"}";
        }
        String body = "{\"context\":{\"client\":" + clientJson + extra + "},\"videoId\":\"" + id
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
