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
import java.io.IOException;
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
 * The sound is the master clock, so picture and sound stay together.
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
        height = clampEven(h, 90, ClientConfig.maxHeight());
    }

    static final int[] QUALITIES = {144, 240, 360, 480, 720, 1080};

    static void setQuality(int lines) {
        setResolution((lines * 16 / 9 + 1) & ~1, lines);
        youtubeLinks.clear(); // the links were picked for the old quality
    }

    /** Reopens the playing video at the same second (after a quality change). */
    static void restartHere() {
        Session s = session;
        if (s == null || s.image || s.h == height) return;
        boolean wasPaused = paused;
        seekTo(positionSeconds());
        if (wasPaused) pause();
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
                || (!s.isEmpty() && s.matches("^((images|videos)/)?[^/\\\\:]+$") && !s.contains(".."));
        if (!ok) {
            chat("[VYNDRA] The server asked for a video source that is not allowed (use a link or a file name in vyndra_video/videos).");
            return;
        }
        play(s, loop, true, 0.0);
    }

    /** Server broadcast / command with an optional start offset. shared = "show to everyone" (players may opt out). */
    public static void playFromServer(String source, boolean loop, long offsetMs, boolean shared) {
        if (shared && !ClientConfig.acceptShared()) {
            chat("[VYNDRA] A shared video was ignored (acceptShared=false in config/vyndra_cinema.properties).");
            return;
        }
        String s = source == null ? "" : source.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        boolean ok = lower.equals("pattern") || lower.startsWith("http://") || lower.startsWith("https://")
                || (!s.isEmpty() && s.matches("^((images|videos)/)?[^/\\\\:]+$") && !s.contains(".."));
        if (!ok) {
            chat("[VYNDRA] The server asked for a video source that is not allowed.");
            return;
        }
        play(s, loop, true, Math.max(0L, offsetMs) / 1000.0);
        sharedContent = shared;
    }

    /** true while what plays came from a server "show to everyone" broadcast: then every screen shows it. */
    private static volatile boolean sharedContent;

    public static boolean isShared() { return sharedContent; }

    public static void play(String source, boolean loop) {
        if (!ScreenWatch.powerNear(Minecraft.getInstance())) {
            chat("[VYNDRA] No powered screen nearby - connect power first.");
            return;
        }
        play(source, loop, false, 0.0);
        sharedContent = false;
    }

    private static void play(String source, boolean loop, boolean fromServer, double startSeconds) {
        stop();
        String trimmed = source == null ? "" : source.trim();
        if (!trimmed.equalsIgnoreCase("pattern")) {
            String reason = ContentFilter.checkSource(trimmed, fromServer);
            if (reason != null) {
                chat("[VYNDRA] Blocked by the content filter: " + reason + ".");
                return;
            }
        }
        startedAt = System.currentTimeMillis();
        title = "";
        if (!trimmed.equals(durationSource)) {
            durationSource = trimmed;
            knownDuration = 0.0;
        }
        if (trimmed.equalsIgnoreCase("pattern")) {
            ScreenContent.setMode(ScreenContent.Mode.PATTERN);
            return;
        }
        installHook();
        Session s = new Session(trimmed, loop, fromServer, startSeconds);
        session = s;
        ScreenContent.setMode(ScreenContent.Mode.VIDEO);
        s.start();
    }

    public static void stop() {
        sharedContent = false;
        Session s = session;
        session = null;
        paused = false;
        if (s != null) {
            s.stopped = true;
            // killing processes and closing network streams can take a moment: never on the game thread
            Thread killer = new Thread(s::stop, "vyndra-video-stop");
            killer.setDaemon(true);
            killer.start();
        }
        ScreenContent.setMode(ScreenContent.Mode.IDLE);
    }

    // ---- pause / resume (the picture freezes on the last frame; resume restarts from the same second) ----

    private static boolean paused;
    private static volatile long startedAt = System.currentTimeMillis();

    /** How long the current playback (or test pattern) has been running. */
    public static long playingForMs() { return System.currentTimeMillis() - startedAt; }
    private static String pausedSource = "";
    private static boolean pausedLoop;
    private static boolean pausedFromServer;
    private static double pausedPosition;
    private static long pausedAt;

    private static volatile String title = "";

    /** The YouTube title of what plays, or "". */
    static String title() { return session == null ? "" : title; }

    /** true while a video was asked for but its first picture has not arrived. */
    static boolean loading() {
        Session s = session;
        return s != null && !s.image && !s.shown;
    }

    public static boolean isPaused() { return paused; }

    public static double pausedSeconds() { return pausedPosition; }

    /** true when a video (not a still picture) is playing and can be paused. */
    public static boolean canPause() {
        Session s = session;
        return s != null && !s.image;
    }

    public static void pause() {
        Session s = session;
        if (s == null || s.image || paused) return;
        pausedSource = s.source;
        pausedLoop = s.loop;
        pausedFromServer = s.fromServer;
        pausedPosition = s.position();
        pausedAt = System.currentTimeMillis();
        paused = true;
        s.setPaused(true); // everything stays open, so resume is instant
    }

    public static void resume() {
        if (!paused) return;
        paused = false;
        Session s = session;
        if (s != null && !s.stopped && System.currentTimeMillis() - pausedAt < 60_000L) {
            s.setPaused(false);
            return;
        }
        boolean shared = sharedContent; // after a long pause the connection may be dead: reopen
        play(pausedSource, pausedLoop, pausedFromServer, pausedPosition);
        sharedContent = shared;
    }

    /** The Loop button also changes the video that is already playing. */
    public static void setLoop(boolean loop) {
        Session s = session;
        if (s != null) s.loop = loop;
        pausedLoop = loop;
    }

    /** Sound switched on while a video plays without an audio process: restart at the same second. */
    public static void soundTurnedOn() {
        Session s = session;
        if (s != null && !s.image && !paused && s.audio == null && s.iterationFrames > 0) seekTo(positionSeconds());
    }

    public static float aspect() {
        Session s = session;
        if (s != null) return (float) s.w / (float) s.h;
        if (texture != null && texH > 0) return (float) texW / (float) texH;
        return (float) width / (float) height;
    }

    /** Render thread: uploads the newest frame (if any) and returns the texture to draw. */
    public static ResourceLocation texture() {
        Session s = session;
        int w = s != null ? s.w : (texture != null ? texW : width);
        int h = s != null ? s.h : (texture != null ? texH : height);
        if (texture == null || texW != w || texH != h) {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, w, h, true);
            DynamicTexture created = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(ID, created); // releases the old texture
            created.setFilter(ScreenContent.smooth(), false);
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

    /** Render thread: applies the smooth / pixelated choice to the video texture. */
    public static void applyFilter() {
        if (texture != null) texture.setFilter(ScreenContent.smooth(), false);
    }

    /** What is being shown right now (for the menu), or "" when nothing plays. */
    public static String currentSource() {
        Session s = session;
        return s == null ? "" : s.source;
    }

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

    static void forgetFfmpeg() { cachedFfmpeg = null; }

    private record Resolved(YouTubeResolver.Result result, long at) {}

    /** YouTube's direct links stay valid for hours: remember them so seeking does not ask again. */
    private static final Map<String, Resolved> youtubeLinks = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.Set<String> liveFailed = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static YouTubeResolver.Result youtube(String page) throws Exception {
        Resolved known = youtubeLinks.get(page);
        YouTubeResolver.Result found;
        if (known != null && System.currentTimeMillis() - known.at() < 30 * 60_000L) {
            found = known.result();
        } else {
            found = YouTubeResolver.resolve(page);
            youtubeLinks.put(page, new Resolved(found, System.currentTimeMillis()));
        }
        if (page.equals(durationSource)) {
            title = found.title();
            if (found.seconds() > 0) knownDuration = found.seconds();
        }
        return found;
    }

    // ---- progress, seeking (the on-screen player bar) ----

    private static volatile double knownDuration;
    private static volatile String durationSource = "";
    private static Boolean httpOk, httpsOk;

    /** Length of the current video in seconds, or 0 when unknown. */
    public static double duration() { return knownDuration; }

    public static double positionSeconds() {
        if (paused) return pausedPosition;
        Session s = session;
        return s == null ? 0.0 : s.position();
    }

    /** A video or picture is on the screens (playing or paused). */
    public static boolean active() { return session != null || paused; }

    public static boolean isStill() {
        Session s = session;
        return s != null && s.image;
    }

    public static void togglePause() {
        if (paused) resume();
        else pause();
    }

    public static void seekTo(double seconds) {
        double max = knownDuration > 2 ? knownDuration - 1 : Double.MAX_VALUE;
        double t = Math.max(0.0, Math.min(max, seconds));
        boolean shared = sharedContent;
        if (paused) {
            paused = false;
            play(pausedSource, pausedLoop, pausedFromServer, t);
            sharedContent = shared;
            return;
        }
        Session s = session;
        if (s == null || s.image) return;
        play(s.source, s.loop, s.fromServer, t);
        sharedContent = shared;
    }

    public static void seekBy(double delta) { seekTo(positionSeconds() + delta); }

    private static boolean networkOk(String[] ffmpeg, String url) {
        boolean https = url.toLowerCase(Locale.ROOT).startsWith("https");
        synchronized (ClientPlayback.class) {
            Boolean known = https ? httpsOk : httpOk;
            if (known != null) return known;
        }
        boolean ok = FfmpegDiagnostics.supportsNetwork(ffmpeg[0], ffmpeg[1], https);
        synchronized (ClientPlayback.class) {
            if (https) httpsOk = ok; else httpOk = ok;
        }
        return ok;
    }

    private static final java.util.regex.Pattern DURATION =
            java.util.regex.Pattern.compile("Duration:\\s*(\\d+):(\\d+):(\\d+(?:\\.\\d+)?)");

    /** Asks FFmpeg for the video length in the background (it prints it when opening a file without an output). */
    private static void probeDuration(String ffmpeg, String libDir, String input, String forSource, String agent) {
        Thread t = new Thread(() -> {
            try {
                boolean net = input.toLowerCase(Locale.ROOT).startsWith("http");
                List<String> cmd = new ArrayList<>(List.of(ffmpeg, "-hide_banner", "-nostdin",
                        "-protocol_whitelist", net ? "http,https,tcp,tls,crypto,file" : "file"));
                if (net && agent != null) cmd.addAll(List.of("-user_agent", agent));
                cmd.addAll(List.of("-i", input));
                ProcessBuilder builder = new ProcessBuilder(cmd);
                prepareEnvironment(builder.environment(), libDir);
                builder.redirectErrorStream(true);
                Process p = builder.start();
                java.util.concurrent.CompletableFuture.delayedExecutor(30, TimeUnit.SECONDS).execute(p::destroyForcibly);
                double found = 0.0;
                try (BufferedReader reader = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = reader.readLine()) != null) {
                        java.util.regex.Matcher m = DURATION.matcher(line);
                        if (m.find()) {
                            found = Integer.parseInt(m.group(1)) * 3600.0 + Integer.parseInt(m.group(2)) * 60.0
                                    + Double.parseDouble(m.group(3));
                            break;
                        }
                    }
                }
                p.destroyForcibly();
                if (found > 0 && forSource.equals(durationSource)) knownDuration = found;
            } catch (Exception ignored) {
                // unknown length: the bar just shows the time
            }
        }, "vyndra-duration-probe");
        t.setDaemon(true);
        t.start();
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
        volatile boolean loop;
        final Object lock = new Object();
        final int w = width;
        final int h = height;
        final boolean image;
        byte[] front = new byte[w * h * 4];
        byte[] back = new byte[w * h * 4];
        volatile boolean newFrame;
        volatile boolean stopped;
        volatile boolean holdImage;
        boolean blockedPicture;
        volatile Process process;
        /** User agent FFmpeg must use for live YouTube links, else null. */
        String agent;

        final boolean fromServer;
        final double startAt;
        volatile long iterationFrames;
        volatile double baseOffset;
        volatile AudioPlayer audio;
        volatile boolean shown, held;
        private volatile double clockBase;
        private volatile long clockNanos;

        void setPaused(boolean value) {
            held = value;
            clockNanos = System.nanoTime();
            AudioPlayer a = audio;
            if (a != null) a.setPaused(value);
        }

        /** Seconds since this pass started: follows the sound, or the system clock when there is none. */
        private double clock() {
            AudioPlayer a = audio;
            double heard = a == null ? -1 : a.clock();
            if (heard >= 0) {
                clockBase = heard;
                clockNanos = System.nanoTime();
                return heard;
            }
            if (held) {
                clockNanos = System.nanoTime();
                return clockBase;
            }
            return clockBase + (System.nanoTime() - clockNanos) / 1e9;
        }

        /** Before the first picture: wait for the sound to be ready, then start both together. */
        private void startTogether() throws InterruptedException {
            AudioPlayer a = audio;
            long limit = System.currentTimeMillis() + 10_000L;
            while (!stopped && a != null && !a.ready() && System.currentTimeMillis() < limit) Thread.sleep(10);
            while (!stopped && held) Thread.sleep(20);
            clockBase = 0;
            clockNanos = System.nanoTime();
            if (a != null) a.release();
        }

        Session(String source, boolean loop, boolean fromServer, double startAt) {
            this.image = isImage(source);
            this.source = source;
            this.loop = loop;
            this.fromServer = fromServer;
            this.startAt = startAt;
            this.baseOffset = startAt;
        }

        /** Seconds into the video (for pause / resume). */
        double position() {
            return baseOffset + iterationFrames / (double) FPS;
        }

        void start() {
            Thread thread = new Thread(this::run, "vyndra-video-reader");
            thread.setDaemon(true);
            thread.start();
        }

        volatile java.io.Closeable download;

        void stop() {
            stopped = true;
            java.io.Closeable d = download;
            if (d != null) {
                try { d.close(); } catch (Exception ignored) { }
            }
            Process p = process;
            if (p != null) p.destroyForcibly();
            AudioPlayer a = audio;
            if (a != null) a.stop();
        }

        private void run() {
            boolean failed = false;
            try {
                String[] ffmpeg = cachedFfmpeg;
                if (ffmpeg == null) {
                    FfmpegInstaller.prepare();
                    ffmpeg = FfmpegDiagnostics.locateWorking();
                    cachedFfmpeg = ffmpeg;
                }
                if (ffmpeg == null) {
                    FfmpegInstaller.announceMissing();
                    failed = true;
                    return;
                }
                String resolved = resolveSource(source);
                String lowerResolved = resolved.toLowerCase(Locale.ROOT);
                String streamUrl = null;
                Path streamTarget = null;
                String soundFile = null; // a separate sound file (YouTube gives picture and sound apart)
                String directLink = null; // set when FFmpeg reads the link itself
                String youtubePage = null;
                boolean liveStream = false;
                int reconnects = 0;
                double resumeAt = -1;
                agent = null;
                if (YouTubeResolver.isYouTube(resolved)) {
                    // YouTube page link: ask for the direct files once, keep cached copies under the page link
                    String page = resolved;
                    Path whole = cacheTarget(page + "&vyndra=whole" + h); // one file with picture and sound
                    Path picture = cacheTarget(page + "&vyndra=picture" + h);
                    Path sound = cacheTarget(page + "&vyndra=audio");
                    if (isUsableCache(picture) && isUsableCache(sound)) {
                        resolved = picture.toString();
                        soundFile = sound.toString();
                    } else if (isUsableCache(whole)) {
                        resolved = whole.toString();
                    } else {
                        youtubePage = page;
                        YouTubeResolver.Result found = youtube(page);
                        if (stopped) return;
                        if (found.live()) {
                            liveStream = true;
                            agent = YouTubeResolver.agent();
                            resolved = found.video();
                        } else if (ClientConfig.streamDirect() && !liveFailed.contains(page)
                                && networkOk(ffmpeg, "http://127.0.0.1/")) {
                            // live: FFmpeg reads YouTube's files itself, introducing itself like the app that asked for them
                            agent = YouTubeResolver.agent();
                            resolved = StreamProxy.register(found.video(), agent);
                            soundFile = found.audio() == null ? null : StreamProxy.register(found.audio(), agent);
                            directLink = found.video();
                        } else {
                            chat("[VYNDRA] Downloading the YouTube video...");
                            String[] files = downloadYouTube(found, page);
                            resolved = files[0];
                            soundFile = files[1];
                        }
                    }
                } else if (lowerResolved.startsWith("http://") || lowerResolved.startsWith("https://")) {
                    // Java handles the network (works with https even if the launcher's FFmpeg has no network support)
                    Path cached = cacheTarget(resolved);
                    if (isUsableCache(cached)) {
                        resolved = cached.toString();
                    } else if (!image && ClientConfig.streamDirect() && networkOk(ffmpeg, resolved)) {
                        // live playback: FFmpeg reads the link itself (no download, no size limit, seeking works)
                        directLink = resolved;
                        resolved = checkDirect(resolved);
                    } else if (image || ScreenContent.sound()) {
                        // pictures are small, and sound needs a real file: download first (cached for next time)
                        resolved = download(resolved);
                    } else {
                        streamUrl = resolved; // play while it downloads
                        streamTarget = cached;
                    }
                }
                boolean streaming = streamUrl != null;
                String inputSpec = streaming ? "pipe:0" : resolved;
                boolean firstPass = true;
                int suspicious = 0; // filter: pictures in a row that looked explicit
                String localFile = streaming ? null : resolved;
                if (!streaming && !image && !liveStream && knownDuration <= 0) probeDuration(ffmpeg[0], ffmpeg[1], resolved, source, agent);

                while (true) {
                    if (streaming && Files.isRegularFile(streamTarget)) {
                        // the first pass saved the whole file: loops continue from the local copy
                        streaming = false;
                        inputSpec = streamTarget.toString();
                        localFile = inputSpec;
                    }
                    double seek = resumeAt >= 0 ? resumeAt : firstPass && !liveStream ? startAt : 0.0;
                    resumeAt = -1;
                    baseOffset = seek;
                    iterationFrames = 0;
                    List<String> command = buildCommand(ffmpeg[0], inputSpec, w, h, image, streaming ? 0.0 : seek, agent);
                    java.net.HttpURLConnection connection = streaming ? openConnection(streamUrl) : null;
                    ProcessBuilder builder = new ProcessBuilder(command);
                    prepareEnvironment(builder.environment(), ffmpeg[1]);
                    Process p;
                    try {
                        p = builder.start();
                    } catch (IOException cannotStart) {
                        if (connection != null) connection.disconnect();
                        throw cannotStart;
                    }
                    process = p;
                    if (stopped) {
                        p.destroyForcibly();
                        if (connection != null) connection.disconnect();
                        return;
                    }
                    if (!image && localFile != null && ScreenContent.sound()) {
                        audio = new AudioPlayer(ffmpeg[0], ffmpeg[1], soundFile != null ? soundFile : localFile, seek, agent);
                        audio.setPaused(held);
                        audio.start();
                        if (stopped) audio.stop();
                    }
                    if (streaming) {
                        final java.net.HttpURLConnection conn = connection;
                        final Path target = streamTarget;
                        Thread feeder = new Thread(() -> feed(p, conn, target), "vyndra-video-feed");
                        feeder.setDaemon(true);
                        feeder.start();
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
                        if ((image || frames % Math.max(1, FPS / 2) == 0) && ContentFilter.scanEnabled()) {
                            suspicious = ContentFilter.looksExplicit(back, w, h) ? suspicious + 1 : 0;
                            // one odd frame is not enough in a video: it has to stay for about three seconds
                            if (suspicious >= (image ? 1 : 6)) {
                                blockedPicture = true;
                                break;
                            }
                        }
                        double due = frames / (double) FPS;
                        boolean late = false;
                        if (frames > 0 && !image) {
                            double now;
                            while (!stopped && (held || due > (now = clock()) + 0.004)) {
                                Thread.sleep(held ? 25 : 5);
                            }
                            late = clock() - due > 0.12 && frames % 6 != 0; // behind the sound: skip pictures
                        }
                        if (!late) {
                            synchronized (lock) {
                                byte[] swap = front;
                                front = back;
                                back = swap;
                                newFrame = true;
                            }
                        }
                        if (frames == 0 && !image) {
                            shown = true;
                            startTogether();
                        }
                        frames++;
                        iterationFrames = frames;
                    }
                    // let the last bit of sound finish
                    AudioPlayer tail = audio;
                    for (int i = 0; i < 50 && !stopped && !image && tail != null && tail.clock() >= 0
                            && tail.clock() < frames / (double) FPS; i++) Thread.sleep(20);
                    p.destroyForcibly();
                    p.waitFor(2, TimeUnit.SECONDS);
                    AudioPlayer finishedAudio = audio;
                    if (finishedAudio != null) finishedAudio.stop();
                    firstPass = false;
                    if (stopped) return;
                    if (blockedPicture) {
                        chat("[VYNDRA] Stopped by the content filter: the picture looks inappropriate.");
                        failed = true;
                        return;
                    }

                    if (frames == 0 && streaming) {
                        // e.g. an mp4 with its index at the end cannot be played from a stream: download it fully instead
                        chat("[VYNDRA] This file cannot be streamed, downloading it first...");
                        String file = download(streamUrl);
                        streaming = false;
                        inputSpec = file;
                        localFile = file;
                        firstPass = true;
                        continue;
                    }
                    if (directLink != null && frames > 0 && knownDuration > 10 && position() < knownDuration - 5
                            && reconnects < 3) {
                        reconnects++; // the connection died in the middle: continue from the same second
                        resumeAt = position();
                        continue;
                    }
                    if (frames == 0 && directLink != null && (seek == 0 || seek < knownDuration - 2)) {
                        // this FFmpeg or this server cannot play it live: use the download way instead
                        chat("[VYNDRA] Live playback failed, downloading the video first...");
                        String file;
                        if (youtubePage != null) {
                            liveFailed.add(youtubePage);
                            youtubeLinks.remove(youtubePage); // the old links may be the problem
                            String[] files = downloadYouTube(youtube(youtubePage), youtubePage);
                            file = files[0];
                            soundFile = files[1];
                            agent = null;
                        } else {
                            file = download(directLink);
                        }
                        directLink = null;
                        inputSpec = file;
                        localFile = file;
                        firstPass = true;
                        continue;
                    }
                    if (frames == 0 && seek > 0) {
                        return; // seeked past the end (late joiner or resume at the very end): nothing left to play
                    }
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
                    if (!loop || stopped) break;
                }
            } catch (IllegalArgumentException bad) {
                if (!stopped) {
                    chat("[VYNDRA] " + bad.getMessage());
                    failed = true;
                }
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


        private String[] downloadYouTube(YouTubeResolver.Result found, String page) throws Exception {
            if (found.audio() == null) return new String[] {download(found.video(), cacheTarget(page + "&vyndra=whole" + h)), null};
            String sound = download(found.audio(), cacheTarget(page + "&vyndra=audio"));
            return new String[] {download(found.video(), cacheTarget(page + "&vyndra=picture" + h)), sound};
        }

        private Path cacheTarget(String url) throws Exception {
            Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video").resolve("cache");
            Files.createDirectories(dir);
            cleanCache(dir);
            String path = url;
            int cut = path.indexOf('?');
            if (cut >= 0) path = path.substring(0, cut);
            String ext = ".mp4";
            int dot = path.lastIndexOf('.');
            if (dot >= 0 && path.length() - dot <= 6 && path.indexOf('/', dot) < 0) ext = path.substring(dot).toLowerCase(Locale.ROOT);
            java.security.MessageDigest sha = java.security.MessageDigest.getInstance("SHA-1");
            StringBuilder name = new StringBuilder();
            for (byte b : sha.digest(url.getBytes(StandardCharsets.UTF_8))) name.append(String.format("%02x", b));
            return dir.resolve(name + ext);
        }

        private static java.net.HttpURLConnection openConnection(String url) throws Exception {
            return openConnection(url, null);
        }

        private static java.net.HttpURLConnection openConnection(String url, String range) throws Exception {
            return openConnection(url, range, true);
        }

        /** Checks that a link is a real media file (not a web page) and returns its final address after redirects. */
        private static String checkDirect(String url) throws Exception {
            java.net.HttpURLConnection c = openConnection(url, "bytes=0-0", false);
            try {
                return c.getURL().toString();
            } finally {
                c.disconnect();
            }
        }

        private static java.net.HttpURLConnection openConnection(String url, String range, boolean limitSize) throws Exception {
            java.net.HttpURLConnection connection = null;
            String current = url;
            for (int hops = 0; hops < 6; hops++) {
                String blockedReason = ContentFilter.checkSource(current, false);
                if (blockedReason != null) {
                    throw new IllegalArgumentException("Blocked by the content filter: " + blockedReason + ".");
                }
                connection = (java.net.HttpURLConnection) java.net.URI.create(current).toURL().openConnection();
                connection.setInstanceFollowRedirects(false); // followed by hand so http -> https works
                connection.setConnectTimeout(15000);
                connection.setReadTimeout(30000);
                connection.setRequestProperty("User-Agent", url.contains("googlevideo.com") ? YouTubeResolver.agent() : "Mozilla/5.0 VYNDRA-Cinema");
                if (range != null) connection.setRequestProperty("Range", range);
                int code;
                try {
                    code = connection.getResponseCode();
                } catch (IOException failed) {
                    connection.disconnect();
                    throw failed;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String location = connection.getHeaderField("Location");
                    connection.disconnect();
                    if (location == null) throw new IllegalArgumentException("Download failed: bad redirect.");
                    current = java.net.URI.create(current).resolve(location).toString();
                    String l = current.toLowerCase(Locale.ROOT);
                    if (!l.startsWith("http://") && !l.startsWith("https://")) {
                        throw new IllegalArgumentException("Download failed: redirect to an unsupported address.");
                    }
                    connection = null;
                    continue;
                }
                if (code / 100 != 2) {
                    connection.disconnect();
                    throw new IllegalArgumentException("Download failed: HTTP " + code);
                }
                String type = connection.getContentType();
                if (type != null && type.toLowerCase(Locale.ROOT).startsWith("text/")) {
                    connection.disconnect();
                    throw new IllegalArgumentException("This link is a web page, not a video file. Use a direct link to an "
                            + "mp4/webm file (or a YouTube link), or put the video in vyndra_video/videos.");
                }
                long size = connection.getContentLengthLong();
                if (limitSize && size > ClientConfig.maxDownloadBytes()) {
                    connection.disconnect();
                    throw new IllegalArgumentException("Video is too big: " + (size / 1048576L) + " MB (limit "
                            + ClientConfig.maxDownloadMb() + " MB). Raise maxDownloadMB in config/vyndra_cinema.properties.");
                }
                return connection;
            }
            throw new IllegalArgumentException("Download failed: too many redirects.");
        }

        /** Streaming: Java reads the link and pushes the bytes into FFmpeg's stdin while also saving a cache copy. */
        private void feed(Process p, java.net.HttpURLConnection connection, Path target) {
            Path part = target.resolveSibling(target.getFileName() + "." + System.nanoTime() + ".part");
            boolean complete = false;
            try (InputStream body = connection.getInputStream();
                 java.io.OutputStream sink = p.getOutputStream();
                 java.io.OutputStream file = Files.newOutputStream(part)) {
                download = body;
                byte[] buffer = new byte[65536];
                long total = 0;
                int n = 0;
                while (!stopped && (n = body.read(buffer)) >= 0) {
                    if (n == 0) continue;
                    try {
                        sink.write(buffer, 0, n);
                        sink.flush();
                    } catch (IOException ffmpegClosed) {
                        break; // FFmpeg stopped reading (finished, failed or was stopped)
                    }
                    file.write(buffer, 0, n);
                    total += n;
                    if (total > ClientConfig.maxDownloadBytes()) {
                        chat("[VYNDRA] The video is bigger than the limit (" + ClientConfig.maxDownloadMb() + " MB) and was cut.");
                        break;
                    }
                }
                complete = !stopped && n < 0 && total <= ClientConfig.maxDownloadBytes();
            } catch (Exception ignored) {
                // connection dropped or stream closed by Stop
            } finally {
                download = null;
                connection.disconnect();
            }
            try {
                if (complete && Files.size(part) > 0) {
                    Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                } else {
                    Files.deleteIfExists(part);
                }
            } catch (Exception ignored) { }
        }

        /** Downloads a link into vyndra_video/cache (reused next time) and returns the local file path. */
        private String download(String url) throws Exception {
            return download(url, cacheTarget(url));
        }

        /** YouTube's servers only answer reliably to ranged requests: fetch the file in pieces of about 9 MB. */
        private void downloadInChunks(String url, Path target) throws Exception {
            Path part = target.resolveSibling(target.getFileName() + "." + System.nanoTime() + ".part");
            long limit = ClientConfig.maxDownloadBytes();
            long chunk = 9L * 1024 * 1024;
            long start = 0;
            long total = Long.MAX_VALUE;
            try (java.io.OutputStream out = Files.newOutputStream(part)) {
                while (start < total && !stopped) {
                    java.net.HttpURLConnection c = openConnection(url, "bytes=" + start + "-" + (start + chunk - 1));
                    try {
                        String contentRange = c.getHeaderField("Content-Range"); // bytes a-b/total
                        if (contentRange != null && contentRange.contains("/")) {
                            try {
                                total = Long.parseLong(contentRange.substring(contentRange.indexOf('/') + 1).trim());
                            } catch (NumberFormatException ignored) {
                                total = start; // unknown size: stop after this piece
                            }
                        } else {
                            total = start; // the server ignored the range: this answer is the whole file
                        }
                        long read = 0;
                        try (InputStream body = c.getInputStream()) {
                            download = body;
                            byte[] buffer = new byte[65536];
                            int n;
                            while (!stopped && (n = body.read(buffer)) > 0) {
                                out.write(buffer, 0, n);
                                read += n;
                                if (start + read > limit) {
                                    throw new IllegalArgumentException("Video is too big (over " + ClientConfig.maxDownloadMb()
                                            + " MB). Raise maxDownloadMB in config/vyndra_cinema.properties.");
                                }
                            }
                        } finally {
                            download = null;
                        }
                        if (read == 0) break;
                        start += read;
                        if (total == start - read) total = start; // single whole answer
                    } finally {
                        c.disconnect();
                    }
                }
            } catch (Throwable error) {
                Files.deleteIfExists(part);
                throw error;
            }
            if (stopped) {
                Files.deleteIfExists(part);
                throw new IllegalArgumentException("stopped");
            }
            if (Files.size(part) == 0 || (total != Long.MAX_VALUE && start < total)) {
                Files.deleteIfExists(part);
                throw new IllegalArgumentException("Download failed: the file is incomplete, try again.");
            }
            Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }

        /** A cached copy counts only if it is not empty and is not a web page that an older version saved by mistake. */
        private static boolean isUsableCache(Path file) {
            try {
                if (!Files.isRegularFile(file) || Files.size(file) == 0) return false;
                byte[] head = new byte[64];
                int n;
                try (InputStream in = Files.newInputStream(file)) {
                    n = in.read(head);
                }
                String start = new String(head, 0, Math.max(0, n), StandardCharsets.ISO_8859_1).trim().toLowerCase(Locale.ROOT);
                if (start.startsWith("<!doctype") || start.startsWith("<html") || start.startsWith("<?xml")) {
                    Files.deleteIfExists(file);
                    return false;
                }
                try {
                    Files.setLastModifiedTime(file, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
                } catch (IOException ignored) { }
                return true;
            } catch (IOException unreadable) {
                return false;
            }
        }

        /** Downloads a link into the given cache file (reused next time) and returns the local file path. */
        private String download(String url, Path target) throws Exception {
            if (isUsableCache(target)) return target.toString();
            if (url.contains("googlevideo.com")) {
                downloadInChunks(url, target);
                return target.toString();
            }
            chat("[VYNDRA] Downloading video...");
            java.net.HttpURLConnection connection = openConnection(url);
            Path dir = target.getParent();
            String name = target.getFileName().toString();
            long limit = ClientConfig.maxDownloadBytes();
            Path part = dir.resolve(name + "." + System.nanoTime() + ".part");
            try (InputStream body = connection.getInputStream(); java.io.OutputStream out = Files.newOutputStream(part)) {
                download = body;
                byte[] buffer = new byte[65536];
                long total = 0;
                int n;
                while (!stopped && (n = body.read(buffer)) > 0) {
                    out.write(buffer, 0, n);
                    total += n;
                    if (total > limit) throw new IllegalArgumentException("Video is too big (over " + ClientConfig.maxDownloadMb() + " MB). Raise maxDownloadMB in config/vyndra_cinema.properties.");
                }
                long expected = connection.getContentLengthLong();
                if (!stopped && expected > 0 && total < expected) {
                    throw new IllegalArgumentException("Download failed: the connection was cut, try again.");
                }
            } catch (Throwable error) {
                Files.deleteIfExists(part);
                throw error;
            } finally {
                download = null;
                connection.disconnect();
            }
            if (stopped) {
                Files.deleteIfExists(part);
                throw new IllegalArgumentException("stopped");
            }
            if (Files.size(part) == 0) {
                Files.deleteIfExists(part);
                throw new IllegalArgumentException("Download failed: empty file.");
            }
            Files.move(part, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return target.toString();
        }

        private static void cleanCache(Path dir) {
            long cutoff = System.currentTimeMillis() - ClientConfig.cacheDays() * 24L * 3600 * 1000;
            List<Path> kept = new ArrayList<>();
            try (java.util.stream.Stream<Path> files = Files.list(dir)) {
                files.filter(Files::isRegularFile).forEach(f -> {
                    try {
                        if (Files.getLastModifiedTime(f).toMillis() < cutoff) Files.deleteIfExists(f);
                        else kept.add(f);
                    } catch (Exception ignored) { }
                });
            } catch (Exception ignored) { }
            try {
                kept.sort(java.util.Comparator.comparingLong(f -> {
                    try { return Files.getLastModifiedTime(f).toMillis(); } catch (Exception e) { return 0L; }
                }));
                long total = 0;
                for (Path f : kept) total += Files.size(f);
                for (Path f : kept) { // oldest first until the cache fits
                    if (total <= ClientConfig.cacheMaxBytes()) break;
                    if (f.toString().endsWith(".part")
                            && System.currentTimeMillis() - Files.getLastModifiedTime(f).toMillis() < 3600_000L) continue;
                    long size = Files.size(f);
                    Files.deleteIfExists(f);
                    total -= size;
                }
            } catch (Exception ignored) { }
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
            Path base = Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video");
            if (given.isAbsolute()) {
                path = given;
            } else if (s.startsWith("images/") || s.startsWith("videos/")) {
                path = base.resolve(s);
            } else {
                path = base.resolve("videos").resolve(s);
                if (!Files.isRegularFile(path.toAbsolutePath().normalize())) path = base.resolve("images").resolve(s);
            }
            path = path.toAbsolutePath().normalize();
        } catch (RuntimeException invalid) {
            throw new IllegalArgumentException("Invalid file path: " + s);
        }
        if (!Files.isRegularFile(path)) {
            throw new IllegalArgumentException("File not found: " + path);
        }
        long localLimit = ClientConfig.maxLocalFileBytes();
        try {
            if (localLimit > 0 && Files.size(path) > localLimit) {
                throw new IllegalArgumentException("File is too big: " + (Files.size(path) / 1048576L) + " MB (limit "
                        + ClientConfig.maxLocalFileMb() + " MB).");
            }
        } catch (IOException unreadable) {
            throw new IllegalArgumentException("Cannot read the file: " + path);
        }
        return path.toString();
    }

    private static final String[] IMAGE_EXTENSIONS = {".png", ".jpg", ".jpeg", ".webp", ".bmp"};

    private static boolean isImage(String source) {
        String lower = source.toLowerCase(Locale.ROOT);
        int cut = lower.indexOf('?');
        if (cut >= 0) lower = lower.substring(0, cut);
        for (String ext : IMAGE_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    private static List<String> buildCommand(String ffmpeg, String source, int W, int H, boolean image, double seek, String agent) {
        boolean network = source.toLowerCase(Locale.ROOT).startsWith("http");
        String filter = "fps=" + FPS + ",scale=" + W + ":" + H
                + ":force_original_aspect_ratio=decrease:flags=fast_bilinear,"
                + "pad=" + W + ":" + H + ":(ow-iw)/2:(oh-ih)/2:black";
        List<String> command = new ArrayList<>(List.of(
                ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin"));
        command.addAll(List.of(
                "-protocol_whitelist", network ? "http,https,tcp,tls,crypto" : "file,pipe"));
        if (network) {
            command.addAll(List.of("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
            if (agent != null) command.addAll(List.of("-user_agent", agent));
        }
        if (seek > 0 && !image) command.addAll(List.of("-ss", String.format(Locale.ROOT, "%.3f", seek)));
        // leave processor cores for the game: without this a seek decodes on all of them at once and it freezes
        command.addAll(List.of("-threads", String.valueOf(decoderThreads(H)), "-i", source, "-an", "-vf", filter));
        if (image) command.addAll(List.of("-frames:v", "1"));
        command.addAll(List.of("-pix_fmt", "rgba", "-f", "rawvideo", "pipe:1"));
        return command;
    }

    private static int decoderThreads(int lines) {
        int most = lines >= 720 ? 4 : 2; // HD cannot keep up on two cores
        return Math.max(1, Math.min(most, Runtime.getRuntime().availableProcessors() - 2));
    }

    private static void prepareEnvironment(Map<String, String> environment, String libraryDirectory) {
        if (libraryDirectory == null || libraryDirectory.isEmpty()) return;
        String old = environment.getOrDefault("LD_LIBRARY_PATH", "");
        environment.put("LD_LIBRARY_PATH", old.isEmpty() ? libraryDirectory : libraryDirectory + ":" + old);
    }
}
