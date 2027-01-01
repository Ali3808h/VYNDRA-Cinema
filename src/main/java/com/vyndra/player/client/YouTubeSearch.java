package com.vyndra.player.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

/**
 * Lightweight YouTube search helper using the public InnerTube JSON endpoint.
 * Returns plain video metadata (id, title, channel, duration) with no external dependencies.
 */
final class YouTubeSearch {
    record Item(String id, String title, String channel, String duration, String views, String age) {
        String meta() {
            StringBuilder s = new StringBuilder(channel);
            if (!views.isEmpty()) s.append("  •  ").append(views);
            if (!age.isEmpty()) s.append("  •  ").append(age);
            return s.toString();
        }

        String url() {
            return "https://www.youtube.com/watch?v=" + id;
        }
    }

    private static final String ENDPOINT = "https://www.youtube.com/youtubei/v1/search?prettyPrint=false";
    private static final String WEB_VERSION = "2.20250310.01.00";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private YouTubeSearch() {}

    /** One page of results; "next" asks for the following page (null: there is none). */
    record Page(List<Item> items, String next) {}

    static Page search(String query, String continuation) throws IOException {
        String q = query == null ? "" : query.trim();
        if (q.isEmpty() && continuation == null) return new Page(List.of(), null);

        JsonObject client = new JsonObject();
        client.addProperty("clientName", "WEB");
        client.addProperty("clientVersion", WEB_VERSION);
        client.addProperty("hl", "en");
        client.addProperty("gl", "US");

        JsonObject context = new JsonObject();
        context.add("client", client);

        JsonObject body = new JsonObject();
        body.add("context", context);
        if (continuation == null) body.addProperty("query", q);
        else body.addProperty("continuation", continuation);

        HttpURLConnection conn = (HttpURLConnection) new URL(ENDPOINT).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(12000);
            conn.setReadTimeout(15000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json; charset=UTF-8");
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("X-YouTube-Client-Name", "1");
            conn.setRequestProperty("X-YouTube-Client-Version", WEB_VERSION);
            conn.setRequestProperty("Origin", "https://www.youtube.com");
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code / 100 != 2) throw new IOException("YouTube search returned HTTP " + code);

            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] chunk = new byte[16384];
                int n;
                while ((n = in.read(chunk)) > 0) {
                    buffer.write(chunk, 0, n);
                    if (buffer.size() > 6_000_000) throw new IOException("Search response too large");
                }
            }
            JsonElement parsed = JsonParser.parseString(buffer.toString(StandardCharsets.UTF_8));
            if (!parsed.isJsonObject()) throw new IOException("Unexpected search response");

            List<Item> out = new ArrayList<>();
            collectVideos(parsed.getAsJsonObject(), out, 40);
            return new Page(out, token(parsed));
        } finally {
            conn.disconnect();
        }
    }

    private static String token(JsonElement node) {
        if (node.isJsonObject()) {
            JsonObject o = node.getAsJsonObject();
            if (o.has("continuationCommand") && o.get("continuationCommand").isJsonObject()) {
                JsonObject command = o.getAsJsonObject("continuationCommand");
                if (command.has("token")) return command.get("token").getAsString();
            }
            for (String key : o.keySet()) {
                String found = token(o.get(key));
                if (found != null) return found;
            }
        } else if (node.isJsonArray()) {
            for (JsonElement el : node.getAsJsonArray()) {
                String found = token(el);
                if (found != null) return found;
            }
        }
        return null;
    }

    private static void collectVideos(JsonElement node, List<Item> out, int limit) {
        if (out.size() >= limit || node == null) return;
        if (node.isJsonObject()) {
            JsonObject obj = node.getAsJsonObject();
            if (obj.has("videoRenderer") && obj.get("videoRenderer").isJsonObject()) {
                Item item = parseRenderer(obj.getAsJsonObject("videoRenderer"));
                if (item != null && out.stream().noneMatch(e -> e.id().equals(item.id()))) {
                    out.add(item);
                    if (out.size() >= limit) return;
                }
            }
            for (String key : obj.keySet()) {
                collectVideos(obj.get(key), out, limit);
                if (out.size() >= limit) return;
            }
        } else if (node.isJsonArray()) {
            JsonArray arr = node.getAsJsonArray();
            for (JsonElement el : arr) {
                collectVideos(el, out, limit);
                if (out.size() >= limit) return;
            }
        }
    }

    private static Item parseRenderer(JsonObject vr) {
        if (!vr.has("videoId") || !vr.get("videoId").isJsonPrimitive()) return null;
        String id = vr.get("videoId").getAsString();
        if (!id.matches("[A-Za-z0-9_-]{11}")) return null;
        String title = readText(vr, "title");
        if (title.isEmpty()) return null;
        String channel = readText(vr, "ownerText");
        if (channel.isEmpty()) channel = readText(vr, "longBylineText");
        if (channel.isEmpty()) channel = readText(vr, "shortBylineText");
        String duration = readText(vr, "lengthText");
        if (duration.isEmpty()) duration = "LIVE";
        return new Item(id, title, channel, duration, readText(vr, "shortViewCountText"), readText(vr, "publishedTimeText"));
    }

    private static String readText(JsonObject obj, String key) {
        if (!obj.has(key) || !obj.get(key).isJsonObject()) return "";
        JsonObject t = obj.getAsJsonObject(key);
        if (t.has("simpleText") && t.get("simpleText").isJsonPrimitive()) {
            return t.get("simpleText").getAsString();
        }
        if (t.has("runs") && t.get("runs").isJsonArray()) {
            StringBuilder sb = new StringBuilder();
            for (JsonElement run : t.getAsJsonArray("runs")) {
                if (run.isJsonObject() && run.getAsJsonObject().has("text")) {
                    sb.append(run.getAsJsonObject().get("text").getAsString());
                }
            }
            return sb.toString();
        }
        return "";
    }
}
