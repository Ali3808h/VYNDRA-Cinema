package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Locale;
import java.util.Properties;
import java.util.Set;

/**
 * Layered content filter for what can be shown on a screen. It is a SAFETY NET, not a guarantee:
 *  1. blocked hosts and blocked words in the link / file name,
 *  2. optional allow-list of hosts (empty = any host),
 *  3. optional "server sources must come from the allow-list" mode,
 *  4. a pixel scan of the picture (skin-tone ratio) that stops playback when a frame looks explicit.
 * All settings live in config/vyndra_cinema_filter.properties (created with defaults on first use).
 */
public final class ContentFilter {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();

    private static final String DEFAULT_HOSTS = "pornhub.com,xvideos.com,xnxx.com,xhamster.com,redtube.com,youporn.com,"
            + "spankbang.com,tube8.com,eporner.com,tnaflix.com,xtube.com,beeg.com,porn.com,drtuber.com,nuvid.com,"
            + "keezmovies.com,thumbzilla.com,hclips.com,4tube.com,porntrex.com,sunporno.com,"
            + "onlyfans.com,fansly.com,manyvids.com,mofos.com,bangbros.com,realitykings.com,brazzers.com,"
            + "naughtyamerica.com,teamskeet.com,chaturbate.com,stripchat.com,livejasmin.com,bongacams.com,"
            + "camsoda.com,myfreecams.com,cam4.com,imlive.com,nhentai.net,e-hentai.org,hentaihaven.xxx,hanime.tv,"
            + "rule34.xxx,gelbooru.com,xbooru.com,realbooru.com,hentaifox.com,hentai2read.com,e621.net,"
            + "danbooru.donmai.us,erome.com,motherless.com";
    private static final String DEFAULT_SUBSTRINGS = "porn,hentai,xxx,nsfw,nude,naked,erotic,onlyfans,xvideos,xnxx,sexcam,camgirl";
    private static final String DEFAULT_TOKENS = "sex,sexy,nsfw,nudes,boobs,tits,pussy,dick,cock,fuck,fucking,milf,anal,"
            + "bdsm,fetish,lewd,ecchi,porno,"
            + "\u0633\u0643\u0633,\u0627\u0628\u0627\u062d\u064a,\u0625\u0628\u0627\u062d\u064a,\u0627\u0628\u0627\u062d\u064a\u0629,"
            + "\u0625\u0628\u0627\u062d\u064a\u0629,\u0646\u064a\u0643,\u0639\u0627\u0631\u064a\u0629,\u0639\u0627\u0631\u064a,\u0634\u0631\u0645\u0648\u0637\u0629";

    private static final java.util.regex.Pattern NON_ALNUM = java.util.regex.Pattern.compile("[^\\p{L}\\p{N}]+");
    private static volatile boolean loaded;
    private static boolean enabled = true;
    private static boolean scanPictures = true;
    private static boolean strictServer = false;
    private static double skinThreshold = 0.60;
    private static final Set<String> blockedHosts = new HashSet<>();
    private static final Set<String> allowedHosts = new HashSet<>();
    private static final Set<String> substrings = new HashSet<>();
    private static final Set<String> tokens = new HashSet<>();
    /** Sorted 64-bit hashes of the domains in vyndra_video/filter/blocked_domains.txt (8 bytes per domain). */
    private static long[] bigList = new long[0];

    private ContentFilter() {}

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Properties p = new Properties();
        Path file = FMLPaths.GAMEDIR.get().resolve("config").resolve("vyndra_cinema_filter.properties");
        try {
            if (Files.isRegularFile(file)) {
                try (InputStream in = Files.newInputStream(file)) {
                    p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
                }
            } else {
                Files.createDirectories(file.getParent());
                Properties defaults = new Properties();
                defaults.setProperty("enabled", "true");
                defaults.setProperty("scanPictures", "true");
                defaults.setProperty("skinThreshold", "0.60");
                defaults.setProperty("strictServer", "false");
                defaults.setProperty("allowedHosts", "");
                defaults.setProperty("blockedHosts", DEFAULT_HOSTS);
                defaults.setProperty("blockedSubstrings", DEFAULT_SUBSTRINGS);
                defaults.setProperty("blockedWords", DEFAULT_TOKENS);
                try (OutputStream out = Files.newOutputStream(file)) {
                    defaults.store(new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8),
                            "VYNDRA Cinema content filter. allowedHosts: comma list, empty = any host. "
                                    + "strictServer=true: links sent by a server/datapack must be on allowedHosts. "
                                    + "skinThreshold: 0.3 (very strict, more false alarms) .. 0.9 (relaxed).");
                }
                p = defaults;
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not read the content filter config, using defaults", error);
        }
        enabled = Boolean.parseBoolean(p.getProperty("enabled", "true"));
        scanPictures = Boolean.parseBoolean(p.getProperty("scanPictures", "true"));
        strictServer = Boolean.parseBoolean(p.getProperty("strictServer", "false"));
        try {
            skinThreshold = Math.max(0.2, Math.min(0.95, Double.parseDouble(p.getProperty("skinThreshold", "0.60"))));
        } catch (NumberFormatException ignored) {
            skinThreshold = 0.60;
        }
        fill(blockedHosts, p.getProperty("blockedHosts", DEFAULT_HOSTS));
        fill(allowedHosts, p.getProperty("allowedHosts", ""));
        fill(substrings, p.getProperty("blockedSubstrings", DEFAULT_SUBSTRINGS));
        fill(tokens, p.getProperty("blockedWords", DEFAULT_TOKENS));
        loadExtraFiles();
    }

    private static long hash(String text) {
        long h = 0xcbf29ce484222325L; // FNV-1a
        for (int i = 0; i < text.length(); i++) {
            h ^= text.charAt(i);
            h *= 0x100000001b3L;
        }
        return h;
    }

    /** Optional data files: a huge domain list and extra words, kept out of the .properties file. */
    private static void loadExtraFiles() {
        Path dir = FMLPaths.GAMEDIR.get().resolve("vyndra_video").resolve("filter");
        Path domains = dir.resolve("blocked_domains.txt");
        if (Files.isRegularFile(domains)) {
            long[] hashes = new long[1 << 16];
            int count = 0;
            try (java.io.BufferedReader reader = Files.newBufferedReader(domains, StandardCharsets.UTF_8)) {
                String line;
                while ((line = reader.readLine()) != null && count < 3_000_000) {
                    line = line.trim();
                    if (line.isEmpty() || line.startsWith("#") || line.startsWith("!")) continue;
                    int space = Math.max(line.lastIndexOf(' '), line.lastIndexOf('\t'));
                    if (space >= 0) line = line.substring(space + 1); // hosts-file format: "0.0.0.0 domain"
                    if (line.startsWith("||")) line = line.substring(2);
                    if (line.startsWith("*.")) line = line.substring(2);
                    if (line.endsWith("^")) line = line.substring(0, line.length() - 1);
                    line = line.toLowerCase(Locale.ROOT);
                    if (line.indexOf('.') < 0 || line.equals("localhost")) continue;
                    if (count == hashes.length) hashes = java.util.Arrays.copyOf(hashes, hashes.length * 2);
                    hashes[count++] = hash(line);
                }
            } catch (IOException | RuntimeException error) {
                LOGGER.warn("Could not read {}", domains, error);
            }
            hashes = java.util.Arrays.copyOf(hashes, count);
            java.util.Arrays.sort(hashes);
            bigList = hashes;
            LOGGER.info("VYNDRA content filter: {} blocked domains loaded", count);
        }
        Path words = dir.resolve("blocked_words.txt");
        if (Files.isRegularFile(words)) {
            try {
                for (String line : Files.readAllLines(words, StandardCharsets.UTF_8)) {
                    String t = line.trim().toLowerCase(Locale.ROOT);
                    if (!t.isEmpty() && !t.startsWith("#") && t.indexOf(' ') < 0) tokens.add(t);
                }
            } catch (IOException | RuntimeException error) {
                LOGGER.warn("Could not read {}", words, error);
            }
        }
    }

    private static boolean inBigList(String host) {
        if (bigList.length == 0 || host.isEmpty()) return false;
        String h = host;
        while (h.indexOf('.') >= 0) {
            if (java.util.Arrays.binarySearch(bigList, hash(h)) >= 0) return true;
            h = h.substring(h.indexOf('.') + 1); // also check every parent domain
        }
        return false;
    }

    private static void fill(Set<String> target, String csv) {
        target.clear();
        for (String part : csv.split(",")) {
            String t = part.trim().toLowerCase(Locale.ROOT);
            if (!t.isEmpty()) target.add(t);
        }
    }

    /** Returns a reason when the source must be refused, otherwise null. */
    public static String checkSource(String source, boolean fromServer) {
        load();
        if (!enabled) return null;
        String text = source == null ? "" : source;
        try {
            text = URLDecoder.decode(text, StandardCharsets.UTF_8);
        } catch (IllegalArgumentException ignored) {
            // keep the raw text
        }
        String lower = text.toLowerCase(Locale.ROOT);

        boolean isUrl = lower.startsWith("http://") || lower.startsWith("https://");
        if (isUrl) {
            String host = "";
            try {
                String h = URI.create(source.trim()).getHost();
                if (h != null) host = h.toLowerCase(Locale.ROOT);
            } catch (RuntimeException ignored) {
                return "the link is not valid";
            }
            for (String blocked : blockedHosts) {
                if (host.equals(blocked) || host.endsWith("." + blocked)) return "this website is blocked";
            }
            if (inBigList(host)) return "this website is in the blocked domain list";
            boolean onList = false;
            for (String allowed : allowedHosts) {
                if (host.equals(allowed) || host.endsWith("." + allowed)) onList = true;
            }
            if (!allowedHosts.isEmpty() && !onList) return "this website is not on the allowed list";
            if (fromServer && strictServer && !onList) return "links from the server must be on the allowed list";
        }

        for (String s : substrings) {
            if (lower.contains(s)) return "the link or file name contains a blocked word";
        }
        for (String token : NON_ALNUM.split(lower)) {
            if (!token.isEmpty() && tokens.contains(token)) return "the link or file name contains a blocked word";
        }
        return null;
    }

    public static boolean scanEnabled() {
        load();
        return enabled && scanPictures;
    }

    /** Skin-tone ratio scan of an RGBA frame. Heuristic: can miss things and can raise false alarms. */
    public static boolean looksExplicit(byte[] rgba, int w, int h) {
        if (rgba == null || w <= 0 || h <= 0 || rgba.length < (long) w * h * 4L) return false;
        load();
        int step = 3;
        long total = 0;
        long skin = 0;
        for (int y = 0; y < h; y += step) {
            int row = y * w * 4;
            for (int x = 0; x < w; x += step) {
                int i = row + x * 4;
                int r = rgba[i] & 0xFF;
                int g = rgba[i + 1] & 0xFF;
                int b = rgba[i + 2] & 0xFF;
                total++;
                int max = Math.max(r, Math.max(g, b));
                int min = Math.min(r, Math.min(g, b));
                if (r > 95 && g > 40 && b > 20 && max - min > 15 && Math.abs(r - g) > 15 && r > g && r > b) {
                    // second test on the colour alone: drops much of the sand, wood and orange light
                    double cb = 128 - 0.1687 * r - 0.3313 * g + 0.5 * b;
                    double cr = 128 + 0.5 * r - 0.4187 * g - 0.0813 * b;
                    if (cb >= 77 && cb <= 127 && cr >= 133 && cr <= 173) skin++;
                }
            }
        }
        return total > 0 && (double) skin / (double) total > skinThreshold;
    }
}
