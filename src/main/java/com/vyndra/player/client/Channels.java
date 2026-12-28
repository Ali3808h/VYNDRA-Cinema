package com.vyndra.player.client;

import net.neoforged.fml.loading.FMLPaths;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

/** Channels 1-9 (Shift + number with the remote): each one remembers a video, image or link. Saved in config/vyndra_cinema_channels.properties. */
final class Channels {
    private static final String[] SLOTS = new String[9];
    private static boolean loaded;
    static int current = 0;

    private Channels() {}

    private static Path file() {
        return FMLPaths.CONFIGDIR.get().resolve("vyndra_cinema_channels.properties");
    }

    private static synchronized void load() {
        if (loaded) return;
        loaded = true;
        Path f = file();
        if (!Files.isRegularFile(f)) return;
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(f)) {
            p.load(in);
        } catch (IOException | RuntimeException ignored) {
            return;
        }
        for (int i = 0; i < 9; i++) SLOTS[i] = p.getProperty(String.valueOf(i + 1), "").trim();
    }

    static synchronized String get(int n) {
        load();
        if (n < 1 || n > 9) return "";
        String v = SLOTS[n - 1];
        return v == null ? "" : v;
    }

    static synchronized void set(int n, String source) {
        load();
        if (n < 1 || n > 9) return;
        SLOTS[n - 1] = source == null ? "" : source.trim();
        Properties p = new Properties();
        for (int i = 0; i < 9; i++) if (SLOTS[i] != null && !SLOTS[i].isEmpty()) p.setProperty(String.valueOf(i + 1), SLOTS[i]);
        try (OutputStream out = Files.newOutputStream(file())) {
            p.store(out, "VYNDRA Cinema channels: Shift + 1..9 with the remote");
        } catch (IOException | RuntimeException ignored) {
            // not saved: still works until the game closes
        }
    }

    static String label(String source) {
        int slash = Math.max(source.lastIndexOf('/'), source.lastIndexOf('\\'));
        String name = slash >= 0 && slash < source.length() - 1 ? source.substring(slash + 1) : source;
        return name.length() > 40 ? name.substring(0, 37) + "..." : name;
    }

    static void play(int n) {
        String src = get(n);
        if (src.isEmpty()) {
            ClientAccess.toast("Channel " + n + " is empty. Open the screen menu, pick a file, then press its channel button.");
            return;
        }
        current = n;
        ClientAccess.toast("Channel " + n + ": " + label(src));
        ClientPlayback.play(src, ScreenGui.lastLoop);
    }

    /** next (+1) or previous (-1) channel that has something on it. */
    static void step(int dir) {
        load();
        int start = current == 0 ? (dir > 0 ? 0 : 1) : current;
        for (int i = 1; i <= 9; i++) {
            int n = ((start - 1 + dir * i) % 9 + 9) % 9 + 1;
            if (!get(n).isEmpty()) {
                play(n);
                return;
            }
        }
        ClientAccess.toast("No channels saved yet.");
    }
}
