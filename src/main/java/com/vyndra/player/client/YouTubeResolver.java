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
    record Result(String video, String audio, String title, long seconds, boolean live) {}

    /** One way of asking YouTube (the app identity it should believe it is talking to). */
    private record Client(String name, String id, String version, String screen, String platform, String make,
                          String model, String osName, String osVersion, int sdk, String agent,
                          boolean gapis, boolean reel, boolean visitorFromWeb) {}

    private static final String GAPIS = "https://youtubei.googleapis.com/youtubei/v1/";
    private static final String WEB = "https://www.youtube.com/youtubei/v1/";

    /** Tried in this order. The first ones identify as phone / headset apps and need no sign-in token. */
    private static final Client[] CLIENTS = {
            new Client("ANDROID", "3", "21.03.36", "WATCH", "MOBILE", null, null, "Android", "16", 36,
                    "com.google.android.youtube/21.03.36 (Linux; U; Android 15; US) gzip", true, true, false),
            new Client("VISIONOS", "101", "1.04", "WATCH", "MOBILE", "Apple", "RealityDevice17,1", "visionOS",
                    "26.6.0.23O770", -1,
                    "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; US)",
                    true, false, true),
            new Client("ANDROID_VR", "28", "1.65.10", "WATCH", "MOBILE", "Oculus", "Quest 3", "Android", "12L", 32,
                    "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
                    true, false, false),
            new Client("WEB_EMBEDDED", "56", "1.20250310.01.00", "EMBED", "DESKTOP", null, null, null, null, -1,
                    "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36",
                    false, false, false),
    };

    /** The user agent the file download must use: googlevideo links only work with the app that asked for them. */
    private static volatile String downloadAgent = CLIENTS[0].agent();

    static String agent() { return downloadAgent; }

    /** Kept for older callers. */
    static final String ANDROID_VR_AGENT = CLIENTS[2].agent();

    private static final String NONCE_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_";
    private static final java.util.Random RANDOM = new java.util.Random();
    private static volatile int lastGood;
    private static final java.util.Map<String, String> visitors = new java.util.concurrent.ConcurrentHashMap<>();

    private static String randomString(int length) {
        StringBuilder sb = new StringBuilder(length);
        for (int i = 0; i < length; i++) sb.append(NONCE_CHARS.charAt(RANDOM.nextInt(NONCE_CHARS.length())));
        return sb.toString();
    }

    /** Returns direct links for the video (and its sound). Throws IllegalArgumentException with a readable reason. */
    static Result resolve(String url) throws Exception {
        String id = videoId(url);
        if (id == null) throw new IllegalArgumentException("This is not a valid YouTube video link.");
        StringBuilder report = new StringBuilder();
        int first = lastGood;
        for (int i = 0; i < CLIENTS.length; i++) {
            Client client = CLIENTS[(first + i) % CLIENTS.length]; // the one that worked last time goes first
            String cpn = randomString(16);
            try { // one client answering strangely must not stop the others
                JsonObject response = ask(id, client, cpn);
                JsonObject status = response.has("playabilityStatus") && response.get("playabilityStatus").isJsonObject()
                        ? response.getAsJsonObject("playabilityStatus") : null;
                if (status != null && status.has("status") && !"OK".equals(status.get("status").getAsString())) {
                    String reason = status.has("reason") ? status.get("reason").getAsString() : status.get("status").getAsString();
                    report.append(client.name()).append(": ").append(reason).append("; ");
                    continue;
                }
                Result best = pick(response);
                if (best != null) {
                    downloadAgent = client.agent();
                    lastGood = (first + i) % CLIENTS.length;
                    JsonObject details = response.has("videoDetails") && response.get("videoDetails").isJsonObject()
                            ? response.getAsJsonObject("videoDetails") : new JsonObject();
                    String title = details.has("title") ? details.get("title").getAsString() : "";
                    long seconds = details.has("lengthSeconds") ? details.get("lengthSeconds").getAsLong() : 0;
                    if (best.live()) return new Result(best.video(), null, title, 0, true);
                    return new Result(withNonce(best.video(), cpn), best.audio() == null ? null : withNonce(best.audio(), cpn),
                            title, seconds, false);
                }
                report.append(client.name()).append(": ").append(describe(response)).append("; ");
            } catch (Exception problem) {
                report.append(client.name()).append(": ").append(problem.getMessage()).append("; ");
            }
        }
        String why = report.toString().toLowerCase(java.util.Locale.ROOT).contains("not a bot")
                ? " YouTube blocked this internet connection (bot check); a different network or a VPN may help. " : " ";
        throw new IllegalArgumentException("YouTube link could not be opened [" + report + "]." + why + "YouTube support is experimental: "
                + "use a direct video link, or save the video into vyndra_video/videos and play it from there.");
    }

    /** Apps add the playback nonce they sent (cpn) to the file address; YouTube expects it back. */
    private static String withNonce(String url, String cpn) {
        return url.contains("cpn=") ? url : url + (url.contains("?") ? "&" : "?") + "cpn=" + cpn;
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

    private record Found(String url, long score, String cipher) {}

    private static Result pick(JsonObject response) {
        if (!response.has("streamingData") || !response.get("streamingData").isJsonObject()) return null;
        JsonObject data = response.getAsJsonObject("streamingData");
        JsonObject details = response.has("videoDetails") && response.get("videoDetails").isJsonObject()
                ? response.getAsJsonObject("videoDetails") : new JsonObject();
        if (details.has("isLive") && details.get("isLive").getAsBoolean() && data.has("hlsManifestUrl")) {
            return new Result(data.get("hlsManifestUrl").getAsString(), null, "", 0, true);
        }
        // no point fetching a bigger picture than the screen shows
        int limit = Math.max(144, Math.min(Math.min(1080, ClientConfig.maxHeight()), ClientPlayback.height()));
        Found progressive = best(data, "formats", "video/mp4", limit, false, "avc1");
        if (progressive == null) progressive = best(data, "formats", "video/mp4", limit, false, null);
        // separate picture and sound files: sharper (up to the limit), but two downloads; avc1 (h264) decodes everywhere
        Found video = best(data, "adaptiveFormats", "video/mp4", limit, false, "avc1");
        Found audio = best(data, "adaptiveFormats", "audio/mp4", 0, true, null);
        if (video != null && audio != null && (progressive == null || progressive.score() > limit
                || (video.score() <= limit && video.score() > progressive.score()))) {
            String v = finish(video), a = finish(audio);
            if (v != null && a != null) return new Result(v, a, "", 0, false);
        }
        if (progressive != null) {
            String p = finish(progressive);
            if (p != null) return new Result(p, null, "", 0, false);
        }
        return null;
    }

    /**
     * The best link of one kind: the highest quality up to the limit (or highest bitrate for sound). Quality is the
     * shorter side, so an upright Short of 480x854 counts as 480p. If all are above the limit, the smallest one.
     */
    private static Found best(JsonObject data, String key, String mimePrefix, int maxHeight, boolean byBitrate, String codec) {
        if (!data.has(key) || !data.get(key).isJsonArray()) return null;
        JsonArray list = data.getAsJsonArray(key);
        Found found = null, smallestAbove = null;
        for (JsonElement element : list) {
            if (!element.isJsonObject()) continue;
            JsonObject f = element.getAsJsonObject();
            String direct = f.has("url") ? f.get("url").getAsString() : null;
            String cipher = f.has("signatureCipher") ? f.get("signatureCipher").getAsString()
                    : f.has("cipher") ? f.get("cipher").getAsString() : null;
            if (direct == null && cipher == null) continue;
            String mime = f.has("mimeType") ? f.get("mimeType").getAsString() : "";
            if (!mime.startsWith(mimePrefix)) continue;
            if (codec != null && !mime.contains(codec)) continue;
            long score;
            if (byBitrate) {
                score = f.has("bitrate") ? f.get("bitrate").getAsLong() : 0;
            } else {
                int height = f.has("height") ? f.get("height").getAsInt() : 0;
                int width = f.has("width") ? f.get("width").getAsInt() : 0;
                score = width > 0 ? Math.min(width, height) : height;
                if (score > maxHeight) {
                    if (smallestAbove == null || score < smallestAbove.score()) {
                        smallestAbove = new Found(direct, score, direct == null ? cipher : null);
                    }
                    continue;
                }
            }
            if (found == null || score > found.score()) found = new Found(direct, score, direct == null ? cipher : null);
        }
        return found != null ? found : smallestAbove;
    }

    /** Makes a picked format playable: solves its signature (protected links) and its speed parameter n. */
    private static String finish(Found f) {
        if (f == null) return null;
        String url = f.url();
        String player = null; // asked for only when a link really needs decoding
        if (f.cipher() != null) {
            player = YouTubeDecoder.playerId();
            if (player == null) return null;
            String base = null, sig = null, sp = "signature";
            for (String part : f.cipher().split("&")) {
                int eq = part.indexOf('=');
                if (eq <= 0) continue;
                String key = part.substring(0, eq), value = urlDecode(part.substring(eq + 1));
                if (key.equals("url")) base = value;
                else if (key.equals("s")) sig = value;
                else if (key.equals("sp")) sp = value;
            }
            if (base == null || sig == null) return null;
            String solved = YouTubeDecoder.decodeSig(player, sig);
            if (solved == null) return null;
            url = base + (base.contains("?") ? "&" : "?") + sp + "=" + urlEncode(solved);
        }
        if (N_PARAM.matcher(url).find()) {
            if (player == null) player = YouTubeDecoder.playerId();
            if (player != null) url = withDecodedN(url, player);
        }
        return url;
    }

    private static final java.util.regex.Pattern N_PARAM = java.util.regex.Pattern.compile("([?&])n=([^&]+)");

    private static String withDecodedN(String url, String player) {
        java.util.regex.Matcher m = N_PARAM.matcher(url);
        if (!m.find()) return url;
        String solved = YouTubeDecoder.decodeN(player, urlDecode(m.group(2)));
        if (solved == null) return url;
        return url.substring(0, m.start(2)) + urlEncode(solved) + url.substring(m.end(2));
    }

    private static String urlDecode(String s) { return java.net.URLDecoder.decode(s, StandardCharsets.UTF_8); }

    private static String urlEncode(String s) { return java.net.URLEncoder.encode(s, StandardCharsets.UTF_8); }

    private static JsonObject context(Client c, String visitorData) {
        JsonObject client = new JsonObject();
        client.addProperty("clientName", c.name());
        client.addProperty("clientVersion", c.version());
        client.addProperty("clientScreen", c.screen());
        client.addProperty("platform", c.platform());
        if (c.make() != null) client.addProperty("deviceMake", c.make());
        if (c.model() != null) client.addProperty("deviceModel", c.model());
        if (c.osName() != null) client.addProperty("osName", c.osName());
        if (c.osVersion() != null) client.addProperty("osVersion", c.osVersion());
        if (c.sdk() > 0) client.addProperty("androidSdkVersion", c.sdk());
        if (visitorData != null && !visitorData.isEmpty()) client.addProperty("visitorData", visitorData);
        client.addProperty("hl", "en");
        client.addProperty("gl", "US");
        client.addProperty("utcOffsetMinutes", 0);
        JsonObject context = new JsonObject();
        context.add("client", client);
        if (c.name().equals("WEB_EMBEDDED")) {
            JsonObject third = new JsonObject();
            third.addProperty("embedUrl", "https://www.youtube.com/");
            context.add("thirdParty", third);
        }
        JsonObject request = new JsonObject();
        request.add("internalExperimentFlags", new JsonArray());
        request.addProperty("useSsl", true);
        context.add("request", request);
        JsonObject user = new JsonObject();
        user.addProperty("lockedSafetyMode", false);
        context.add("user", user);
        return context;
    }

    /** Apps first ask YouTube for an anonymous visitor id and send it along with every request. */
    private static String visitorData(Client c) {
        try {
            JsonObject body = new JsonObject();
            body.add("context", context(c, null));
            JsonObject answer = post((c.visitorFromWeb() ? WEB : GAPIS) + "visitor_id?prettyPrint=false", c, body);
            if (answer.has("responseContext") && answer.get("responseContext").isJsonObject()) {
                JsonObject rc = answer.getAsJsonObject("responseContext");
                if (rc.has("visitorData")) return rc.get("visitorData").getAsString();
            }
        } catch (Exception ignored) {
            // asking without a visitor id still works sometimes
        }
        return null;
    }

    private static JsonObject ask(String id, Client c, String cpn) throws Exception {
        if (!c.gapis()) { // web embed: the old plain request
            JsonObject body = new JsonObject();
            body.add("context", context(c, null));
            body.addProperty("videoId", id);
            body.addProperty("contentCheckOk", true);
            body.addProperty("racyCheckOk", true);
            return post(WEB + "player?prettyPrint=false", c, body);
        }
        String visitor = visitors.get(c.name());
        if (visitor == null) {
            visitor = visitorData(c);
            if (visitor != null) visitors.put(c.name(), visitor);
        }
        JsonObject body = new JsonObject();
        body.add("context", context(c, visitor));
        String t = "&t=" + randomString(12) + "&id=" + id;
        if (c.reel()) {
            JsonObject player = new JsonObject();
            player.addProperty("videoId", id);
            player.addProperty("cpn", cpn);
            player.addProperty("contentCheckOk", true);
            player.addProperty("racyCheckOk", true);
            body.add("playerRequest", player);
            body.addProperty("disablePlayerResponse", false);
            JsonObject answer = post(GAPIS + "reel/reel_item_watch?prettyPrint=false" + t + "&$fields=playerResponse", c, body);
            return answer.has("playerResponse") && answer.get("playerResponse").isJsonObject()
                    ? answer.getAsJsonObject("playerResponse") : new JsonObject();
        }
        body.addProperty("videoId", id);
        body.addProperty("cpn", cpn);
        body.addProperty("contentCheckOk", true);
        body.addProperty("racyCheckOk", true);
        return post(GAPIS + "player?prettyPrint=false" + t, c, body);
    }

    private static JsonObject post(String address, Client c, JsonObject body) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(address).openConnection();
        try {
            conn.setRequestMethod("POST");
            conn.setConnectTimeout(15000);
            conn.setReadTimeout(20000);
            conn.setDoOutput(true);
            conn.setRequestProperty("Content-Type", "application/json");
            conn.setRequestProperty("User-Agent", c.agent());
            if (c.gapis()) {
                conn.setRequestProperty("X-Goog-Api-Format-Version", "2");
            } else {
                conn.setRequestProperty("X-YouTube-Client-Name", c.id());
                conn.setRequestProperty("X-YouTube-Client-Version", c.version());
                conn.setRequestProperty("Origin", "https://www.youtube.com");
            }
            try (OutputStream out = conn.getOutputStream()) {
                out.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            if (code / 100 != 2) throw new java.io.IOException("HTTP " + code);
            try (InputStream in = conn.getInputStream()) {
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
            conn.disconnect();
        }
    }
}
