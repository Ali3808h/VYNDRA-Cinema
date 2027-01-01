package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Limits and options in config/vyndra_cinema.properties (created with defaults on first use). Works on PC and phone. */
public final class ClientConfig {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();

    private static boolean loaded;
    private static long maxDownloadMb = 100;
    private static long maxLocalFileMb = 0;
    private static int maxHeight = 1080;
    private static int cacheDays = 7;
    private static long cacheMaxMb = 1000;
    private static boolean acceptShared = true;
    private static String ffmpegPath = "";
    private static boolean streamDirect = true;

    private ClientConfig() {}

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Path file = Minecraft.getInstance().gameDirectory.toPath().resolve("config").resolve("vyndra_cinema.properties");
        Properties p = new Properties();
        try {
            if (Files.isRegularFile(file)) {
                try (InputStream in = Files.newInputStream(file)) {
                    p.load(new java.io.InputStreamReader(in, StandardCharsets.UTF_8));
                }
            } else {
                Files.createDirectories(file.getParent());
                Properties d = new Properties();
                d.setProperty("maxDownloadMB", "100");
                d.setProperty("maxLocalFileMB", "0");
                d.setProperty("maxHeight", "1080");
                d.setProperty("cacheDays", "7");
                d.setProperty("cacheMaxMB", "1000");
                d.setProperty("acceptShared", "true");
                d.setProperty("ffmpegPath", "");
                d.setProperty("streamDirect", "true");
                try (OutputStream out = Files.newOutputStream(file)) {
                    d.store(new java.io.OutputStreamWriter(out, StandardCharsets.UTF_8),
                            "VYNDRA Cinema limits. maxDownloadMB: biggest video/image taken from a link. "
                                    + "maxLocalFileMB: biggest local file (0 = no limit). maxHeight: highest quality the menu offers (360..1080). "
                                    + "cacheDays / cacheMaxMB: how long and how much downloaded files are kept. "
                                    + "acceptShared: false = ignore videos other players/servers show to everyone. "
                                    + "ffmpegPath: full path of ffmpeg if the mod cannot find it (empty = automatic). "
                                    + "streamDirect: true = play links live without downloading (no size limit); false = download first.");
                }
                p = d;
            }
        } catch (IOException | RuntimeException error) {
            LOGGER.warn("Could not read vyndra_cinema.properties, using defaults", error);
        }
        maxDownloadMb = number(p, "maxDownloadMB", 100, 1, 4000);
        maxLocalFileMb = number(p, "maxLocalFileMB", 0, 0, 100000);
        maxHeight = (int) number(p, "maxHeight", 1080, 360, 1080);
        cacheDays = (int) number(p, "cacheDays", 7, 1, 365);
        cacheMaxMb = number(p, "cacheMaxMB", 1000, 50, 100000);
        acceptShared = Boolean.parseBoolean(p.getProperty("acceptShared", "true"));
        ffmpegPath = p.getProperty("ffmpegPath", "").trim();
        streamDirect = Boolean.parseBoolean(p.getProperty("streamDirect", "true"));
    }

    private static long number(Properties p, String key, long fallback, long min, long max) {
        try {
            return Math.max(min, Math.min(max, Long.parseLong(p.getProperty(key, String.valueOf(fallback)).trim())));
        } catch (NumberFormatException bad) {
            return fallback;
        }
    }

    public static long maxDownloadBytes() { load(); return maxDownloadMb * 1024L * 1024L; }
    public static long maxDownloadMb() { load(); return maxDownloadMb; }
    public static long maxLocalFileBytes() { load(); return maxLocalFileMb * 1024L * 1024L; }
    public static long maxLocalFileMb() { load(); return maxLocalFileMb; }
    public static boolean acceptShared() { load(); return acceptShared; }
    public static boolean streamDirect() { load(); return streamDirect; }
    public static String ffmpegPath() { load(); return ffmpegPath; }
    public static int maxHeight() { load(); return maxHeight; }
    public static int cacheDays() { load(); return cacheDays; }
    public static long cacheMaxBytes() { load(); return cacheMaxMb * 1024L * 1024L; }
}
