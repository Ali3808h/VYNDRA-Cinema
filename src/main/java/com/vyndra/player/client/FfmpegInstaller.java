package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import com.vyndra.player.diagnostics.FfmpegDiagnostics;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.ChatFormatting;

import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/** PC helper: finds FFmpeg or (Windows, on the player's request) downloads it into vyndra_video/ffmpeg. */
public final class FfmpegInstaller {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final String WIN_URL =
            "https://github.com/BtbN/FFmpeg-Builds/releases/download/latest/ffmpeg-master-latest-win64-gpl.zip";
    private static final AtomicBoolean RUNNING = new AtomicBoolean();

    private FfmpegInstaller() {}

    static Path dir() {
        return Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video").resolve("ffmpeg");
    }

    /** Tell the diagnostics where to look (config path + our install folder). Cheap; call before locating. */
    public static void prepare() {
        try {
            FfmpegDiagnostics.configuredPath = ClientConfig.ffmpegPath();
            FfmpegDiagnostics.installDir = dir().toString();
        } catch (RuntimeException ignored) {
            // game directory not ready: PATH lookup still works
        }
    }

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("win");
    }

    private static boolean isWin64() {
        String arch = System.getProperty("os.arch", "").toLowerCase(Locale.ROOT);
        return isWindows() && (arch.contains("amd64") || arch.contains("x86_64"));
    }

    static void say(Component c) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.displayClientMessage(c, false);
        });
    }

    static void say(String text) { say(Component.literal(text)); }

    /** The friendly "no FFmpeg" message shown when playback cannot start. */
    public static void announceMissing() {
        say(Component.literal("[VYNDRA] FFmpeg is needed to play videos and was not found on this computer.")
                .withStyle(ChatFormatting.RED));
        if (isWin64()) {
            say(Component.literal("[VYNDRA] Click here to download it automatically (about 130 MB, one time): ")
                    .append(Component.literal("[Install FFmpeg]").withStyle(Style.EMPTY
                            .withColor(ChatFormatting.GREEN).withUnderlined(true)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/vyffmpeg install"))))
                    .append(Component.literal("  or run in a terminal: winget install ffmpeg")));
        } else if (System.getProperty("os.name", "").toLowerCase(Locale.ROOT).contains("mac")) {
            say("[VYNDRA] Install it with Homebrew:  brew install ffmpeg  (then restart the game).");
        } else {
            say("[VYNDRA] Install it with your package manager, e.g.  sudo apt install ffmpeg  (then restart the game).");
        }
        say("[VYNDRA] Or put the full path in config/vyndra_cinema.properties (ffmpegPath=...). Details: /vyvideo diag");
    }

    public static void status() {
        prepare();
        new Thread(() -> {
            String[] f = FfmpegDiagnostics.locateWorking();
            if (f == null) say(Component.literal("[VYNDRA] FFmpeg: NOT found.").withStyle(ChatFormatting.RED));
            else say(Component.literal("[VYNDRA] FFmpeg: OK (" + f[0] + ")").withStyle(ChatFormatting.GREEN));
        }, "vyndra-ffmpeg-status").start();
    }

    /** Download and unpack FFmpeg (Windows x64 only), in the background. */
    public static void install() {
        if (!isWin64()) {
            say("[VYNDRA] Automatic download is only for Windows 64-bit. On Mac/Linux install FFmpeg with brew / your package manager.");
            return;
        }
        if (!RUNNING.compareAndSet(false, true)) {
            say("[VYNDRA] FFmpeg download is already running...");
            return;
        }
        Thread t = new Thread(() -> {
            try {
                say("[VYNDRA] Downloading FFmpeg (about 130 MB)... keep the game open.");
                doInstall();
                prepare();
                String[] f = FfmpegDiagnostics.locateWorking();
                if (f == null) {
                    say(Component.literal("[VYNDRA] FFmpeg was unpacked but does not run. Try: winget install ffmpeg").withStyle(ChatFormatting.RED));
                } else {
                    ClientPlayback.forgetFfmpeg();
                    say(Component.literal("[VYNDRA] FFmpeg installed. You can play videos now.").withStyle(ChatFormatting.GREEN));
                }
            } catch (Exception error) {
                LOGGER.warn("FFmpeg install failed", error);
                say(Component.literal("[VYNDRA] FFmpeg download failed: " + error.getMessage()
                        + "  (try: winget install ffmpeg)").withStyle(ChatFormatting.RED));
            } finally {
                RUNNING.set(false);
            }
        }, "vyndra-ffmpeg-install");
        t.setDaemon(true);
        t.start();
    }

    private static void doInstall() throws Exception {
        Path target = dir();
        Files.createDirectories(target);
        HttpURLConnection c = (HttpURLConnection) URI.create(WIN_URL).toURL().openConnection();
        c.setInstanceFollowRedirects(true);
        c.setConnectTimeout(15000);
        c.setReadTimeout(30000);
        c.setRequestProperty("User-Agent", "VYNDRA-Cinema");
        try {
            int code = c.getResponseCode();
            if (code / 100 != 2) throw new java.io.IOException("server answered " + code);
            boolean gotFfmpeg = false;
            try (InputStream raw = c.getInputStream(); ZipInputStream zip = new ZipInputStream(new java.io.BufferedInputStream(raw, 1 << 16))) {
                ZipEntry e;
                while ((e = zip.getNextEntry()) != null) {
                    String name = e.getName().replace('\\', '/');
                    if (e.isDirectory() || !name.contains("/bin/")) continue;
                    String leaf = name.substring(name.lastIndexOf('/') + 1);
                    if (!leaf.equals("ffmpeg.exe") && !leaf.equals("ffprobe.exe")) continue;
                    Path out = target.resolve(leaf);
                    Path tmp = target.resolve(leaf + ".part");
                    try (OutputStream os = Files.newOutputStream(tmp)) {
                        zip.transferTo(os);
                    }
                    Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
                    if (leaf.equals("ffmpeg.exe")) gotFfmpeg = true;
                }
            }
            if (!gotFfmpeg) throw new java.io.IOException("ffmpeg.exe was not inside the download");
        } finally {
            c.disconnect();
        }
    }
}
