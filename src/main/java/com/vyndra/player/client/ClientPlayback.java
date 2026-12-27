package com.vyndra.player.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.vyndra.player.VyndraPlayer;
import com.vyndra.player.diagnostics.FfmpegDiagnostics;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.system.MemoryUtil;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/**
 * Client-side video playback: FFmpeg runs as an external process, decodes to raw RGBA frames on a pipe,
 * and the latest frame is uploaded into one DynamicTexture that every screen panel draws from.
 * Stage B: picture only (no audio yet).
 */
public final class ClientPlayback {
    private static final int DEF_W = clampEven(Integer.getInteger("vyndra.video.width", 854), 160, 1920);
    private static final int DEF_H = clampEven(Integer.getInteger("vyndra.video.height", 480), 90, 1080);
    /** Resolution used by the NEXT playback (the menu changes it). */
    private static volatile int width = DEF_W;
    private static volatile int height = DEF_H;

    public static int width() { return width; }
    public static int height() { return height; }

    public static void setResolution(int w, int h) {
        width = clampEven(w, 160, 1920);
        height = clampEven(h, 90, 1080);
    }

    public static final int FPS = Math.max(5, Math.min(60, Integer.getInteger("vyndra.video.fps", 24)));

    private static int clampEven(int value, int min, int max) {
        return Math.max(min, Math.min(max, value)) & ~1;
    }

    private static final ResourceLocation ID =
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "video_frame");

    private static DynamicTexture texture;
    private static volatile Session session;
    private static boolean hookInstalled;
    private static volatile String[] cachedFfmpeg;

    private ClientPlayback() {}

    // ---- entry points (called reflectively from the network handlers, on the client main thread) ----

    /** Called for sources that arrive from a server: only http(s) links, "pattern" or a plain file name in the videos folder. */
    public static void playFromServer(String source, boolean loop) {
        String s = source == null ? "" : source.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        boolean ok = lower.equals("pattern") || lower.startsWith("http://") || lower.startsWith("https://")
                || (!s.isEmpty() && s.indexOf('/') < 0 && s.indexOf('\\') < 0 && !s.contains("..") && !s.contains(":"));
        if (!ok) {
            chat("[VYNDRA] The server asked for a video source that is not allowed (use a link or a file name in vyndra_video/videos).");
            return;
        }
        play(s, loop);
    }

    public static void play(String source, boolean loop) {
        stop();
        String trimmed = source == null ? "" : source.trim();
        if (trimmed.equalsIgnoreCase("pattern")) {
            ScreenContent.setMode(ScreenContent.Mode.PATTERN);
            return;
        }
        installHook();
        Session s = new Session(trimmed, loop);
        session = s;
        ScreenContent.setMode(ScreenContent.Mode.VIDEO);
        s.start();
    }

    public static void stop() {
        Session s = session;
        session = null;
        if (s != null) s.stop();
        ScreenContent.setMode(ScreenContent.Mode.IDLE);
    }

    public static float aspect() {
        Session s = session;
        return s != null ? (float) s.w / (float) s.h : (float) width / (float) height;
    }

    /** Render thread: uploads the newest frame (if any) and returns the texture to draw. */
    public static ResourceLocation texture() {
        Session s = session;
        int w = s != null ? s.w : width;
        int h = s != null ? s.h : height;
        if (texture == null || texW != w || texH != h) {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, w, h, true);
            DynamicTexture created = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(ID, created); // releases the old texture
            created.setFilter(true, false);
            texture = created;
            texW = w;
            texH = h;
        }
        if (s != null && s.newFrame) {
            NativeImage pixels = texture.getPixels();
            if (pixels != null) {
                synchronized (s.lock) {
                    long ptr = pixelPointer(pixels);
                    if (ptr != 0L) {
                        ByteBuffer destination = MemoryUtil.memByteBuffer(ptr, w * h * 4);
                        destination.put(s.front, 0, s.front.length);
                    } else {
                        // slow fallback: pixel by pixel (RGBA bytes read little-endian = ABGR int)
                        java.nio.IntBuffer ints = ByteBuffer.wrap(s.front).order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
                        for (int y = 0; y < h; y++) {
                            for (int x = 0; x < w; x++) pixels.setPixelRGBA(x, y, ints.get(y * w + x));
                        }
                    }
                    s.newFrame = false;
                }
                texture.upload();
            }
        }
        return ID;
    }

    private static int texW, texH;

    private static java.lang.reflect.Field pixelsField;
    private static boolean pixelsFieldLooked;

    /** NativeImage has no public pointer getter in 1.21.1, so read its private "pixels" address once via reflection. */
    private static long pixelPointer(NativeImage image) {
        try {
            if (!pixelsFieldLooked) {
                pixelsFieldLooked = true;
                try {
                    java.lang.reflect.Field f = NativeImage.class.getDeclaredField("pixels");
                    f.setAccessible(true);
                    if (f.getType() == long.class) pixelsField = f;
                } catch (ReflectiveOperationException | RuntimeException e) {
                    com.mojang.logging.LogUtils.getLogger().warn("NativeImage.pixels not accessible, using slow upload", e);
                }
            }
            return pixelsField == null ? 0L : pixelsField.getLong(image);
        } catch (IllegalAccessException | RuntimeException e) {
            return 0L;
        }
    }

    private static synchronized void installHook() {
        if (hookInstalled) return;
        hookInstalled = true;
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            Session s = session;
            if (s != null) s.stop();
        }, "vyndra-video-shutdown"));
    }

    private static void chat(String text) {
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> {
            if (mc.player != null) mc.player.displayClientMessage(Component.literal(text), false);
        });
    }

    // ---- one playback ----

    private static final class Session {
        final String source;
        final boolean loop;
        final Object lock = new Object();
        final int w = width;
        final int h = height;
        final boolean image;
        byte[] front = new byte[w * h * 4];
        byte[] back = new byte[w * h * 4];
        volatile boolean newFrame;
        volatile boolean stopped;
        volatile boolean holdImage;
        volatile Process process;

        Session(String source, boolean loop) {
            this.image = isImage(source);
            this.source = source;
            this.loop = loop;
        }

        void start() {
            Thread thread = new Thread(this::run, "vyndra-video-reader");
            thread.setDaemon(true);
            thread.start();
        }

        void stop() {
            stopped = true;
            Process p = process;
            if (p != null) p.destroyForcibly();
        }

        private void run() {
            boolean failed = false;
            try {
                String[] ffmpeg = cachedFfmpeg;
                if (ffmpeg == null) {
                    ffmpeg = FfmpegDiagnostics.locateWorking();
                    cachedFfmpeg = ffmpeg;
                }
                if (ffmpeg == null) {
                    chat("[VYNDRA] No working FFmpeg found. Run /vyvideo diag for details.");
                    failed = true;
                    return;
                }
                String resolved = resolveSource(source);
                List<String> command = buildCommand(ffmpeg[0], resolved, w, h, image);

                do {
                    ProcessBuilder builder = new ProcessBuilder(command);
                    prepareEnvironment(builder.environment(), ffmpeg[1]);
                    Process p = builder.start();
                    process = p;
                    if (stopped) {
                        p.destroyForcibly();
                        return;
                    }

                    List<String> errorTail = Collections.synchronizedList(new ArrayList<>());
                    Thread errors = new Thread(() -> drainErrors(p, errorTail), "vyndra-video-stderr");
                    errors.setDaemon(true);
                    errors.start();

                    long frames = 0;
                    InputStream in = p.getInputStream();
                    while (!stopped) {
                        int read = in.readNBytes(back, 0, back.length);
                        if (read < back.length) break;
                        synchronized (lock) {
                            byte[] swap = front;
                            front = back;
                            back = swap;
                            newFrame = true;
                        }
                        frames++;
                    }
                    p.destroyForcibly();
                    p.waitFor(2, TimeUnit.SECONDS);
                    if (stopped) return;

                    if (frames == 0) {
                        StringBuilder message = new StringBuilder("[VYNDRA] Video failed to start.");
                        synchronized (errorTail) {
                            int from = Math.max(0, errorTail.size() - 3);
                            for (int i = from; i < errorTail.size(); i++) message.append(' ').append(errorTail.get(i));
                        }
                        chat(message.toString());
                        failed = true;
                        return;
                    }
                    if (image) {
                        holdImage = true; // a still picture stays on the screen until Stop
                        return;
                    }
                } while (loop && !stopped);
            } catch (IllegalArgumentException bad) {
                chat("[VYNDRA] " + bad.getMessage());
                failed = true;
            } catch (Throwable error) {
                if (!stopped) {
                    chat("[VYNDRA] Video error: " + error);
                    failed = true;
                }
            } finally {
                if (!stopped && !holdImage) {
                    Minecraft.getInstance().execute(() -> {
                        if (session == this) ClientPlayback.stop();
                    });
                }
            }
        }

        private static void drainErrors(Process p, List<String> tail) {
            try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    if (line.isBlank()) continue;
                    synchronized (tail) {
                        tail.add(line.trim());
                        if (tail.size() > 8) tail.remove(0);
                    }
                }
            } catch (Exception ignored) {
                // process ended
            }
        }
    }

    // ---- helpers ----

    private static String resolveSource(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty() || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0 || s.startsWith("-")) {
            throw new IllegalArgumentException("Invalid video source.");
        }
        String lower = s.toLowerCase(Locale.ROOT);
        if (lower.startsWith("http://") || lower.startsWith("https://")) return s;
        if (s.contains("://") || lower.startsWith("file:") || lower.startsWith("pipe:") || lower.startsWith("concat:")) {
            throw new IllegalArgumentException("Only http(s) links and local files are allowed.");
        }
        Path path;
        try {
            Path given = Path.of(s);
            path = given.isAbsolute()
                    ? given
                    : Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video").resolve("videos").resolve(s);
            path = path.toAbsolutePath().normalize();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid file path: " + s);
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("File not found: " + path);
        }
        return path.toString();
    }

    private static boolean isImage(String source) {
        String lower = source.toLowerCase(Locale.ROOT);
        int cut = lower.indexOf('?');
        if (cut >= 0) lower = lower.substring(0, cut);
        for (String ext : new String[] {".png", ".jpg", ".jpeg", ".webp", ".bmp"}) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    private static List<String> buildCommand(String ffmpeg, String source, int W, int H, boolean image) {
        boolean network = source.toLowerCase(Locale.ROOT).startsWith("http");
        String filter = "fps=" + FPS + ",scale=" + W + ":" + H
                + ":force_original_aspect_ratio=decrease:flags=fast_bilinear,"
                + "pad=" + W + ":" + H + ":(ow-iw)/2:(oh-ih)/2:black";
        List<String> command = new ArrayList<>(List.of(
                ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin"));
        if (!image) command.add("-re");
        command.addAll(List.of(
                "-protocol_whitelist", network ? "http,https,tcp,tls,crypto" : "file"));
        if (network) {
            command.addAll(List.of("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
        }
        command.addAll(List.of("-i", source, "-an", "-vf", filter));
        if (image) command.addAll(List.of("-frames:v", "1"));
        command.addAll(List.of("-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"));
        return command;
    }

    private static void prepareEnvironment(Map<String, String> environment, String libraryDirectory) {
        if (libraryDirectory == null || libraryDirectory.isEmpty()) return;
        String old = environment.getOrDefault("LD_LIBRARY_PATH", "");
        environment.put("LD_LIBRARY_PATH", old.isEmpty() ? libraryDirectory : libraryDirectory + ":" + old);
    }
}
