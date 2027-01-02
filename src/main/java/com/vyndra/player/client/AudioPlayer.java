package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import net.minecraft.client.Minecraft;
import net.minecraft.sounds.SoundSource;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;

import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;

/**
 * Plays the sound track of a LOCAL file: a second FFmpeg process decodes it to raw 16-bit stereo PCM
 * and the bytes are streamed to one OpenAL source (the same OpenAL context Minecraft uses).
 * OpenAL's own clock plays the sound at the right speed; the picture is paced by FFmpeg's -re.
 */
final class AudioPlayer {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final int RATE = 44100;
    private static final int CHUNK = 16384;
    private static final int BUFFERS = 6;

    private final boolean spatial = ScreenContent.spatial();
    private final String ffmpeg;
    private final String libDir;
    private final String file;
    private final double startAt;
    private final String agent;
    private volatile boolean stopped;
    private volatile Process process;
    private Thread thread;
    // sound is the master clock: the picture follows what OpenAL has really played
    private volatile boolean released, paused, ready, finished;
    private volatile double clockValue, clockAhead;
    private volatile long clockAt = System.nanoTime();

    AudioPlayer(String ffmpeg, String libDir, String file, double startAt, String agent) {
        this.agent = agent;
        this.ffmpeg = ffmpeg;
        this.libDir = libDir;
        this.file = file;
        this.startAt = startAt;
    }

    void start() {
        thread = new Thread(this::run, "vyndra-audio");
        thread.setDaemon(true);
        thread.start();
    }

    void stop() {
        stopped = true;
        Process p = process;
        if (p != null) p.destroyForcibly();
    }

    boolean ready() { return ready || finished; }

    /** Lets the prepared sound start (called when the first picture is on the screen). */
    void release() { released = true; }

    void setPaused(boolean value) {
        paused = value;
        clockAhead = 0;
    }

    /** Seconds of sound played so far, or -1 when there is no running sound to follow. */
    double clock() {
        if (finished || !released) return -1;
        return clockValue + Math.min((System.nanoTime() - clockAt) / 1e9, clockAhead);
    }

    private void run() {
        int source = 0;
        int[] buffers = new int[0];
        try {
            List<String> command = new java.util.ArrayList<>(List.of(
                    ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-protocol_whitelist",
                    file.toLowerCase(java.util.Locale.ROOT).startsWith("http") ? "http,https,tcp,tls,crypto,file" : "file"));
            if (file.toLowerCase(java.util.Locale.ROOT).startsWith("http")) {
                command.addAll(List.of("-reconnect", "1", "-reconnect_streamed", "1", "-reconnect_delay_max", "5"));
                if (agent != null) command.addAll(List.of("-user_agent", agent));
            }
            if (startAt > 0) {
                command.add("-ss");
                command.add(String.format(java.util.Locale.ROOT, "%.3f", startAt));
            }
            command.addAll(List.of("-threads", "1", "-i", file, "-vn", "-sn", "-ac", spatial ? "1" : "2", "-ar", String.valueOf(RATE), "-f", "s16le", "pipe:1"));
            ProcessBuilder builder = new ProcessBuilder(command);
            if (libDir != null && !libDir.isEmpty()) {
                Map<String, String> env = builder.environment();
                String old = env.getOrDefault("LD_LIBRARY_PATH", "");
                env.put("LD_LIBRARY_PATH", old.isEmpty() ? libDir : libDir + ":" + old);
            }
            builder.redirectError(ProcessBuilder.Redirect.DISCARD);
            Process p = builder.start();
            process = p;
            if (stopped) {
                p.destroyForcibly();
                return;
            }

            AL10.alGetError(); // forget an older error so it is not blamed on this source
            source = AL10.alGenSources();
            if (source == 0 || AL10.alGetError() != AL10.AL_NO_ERROR) {
                LOGGER.warn("VYNDRA audio: OpenAL source not available");
                return;
            }
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alSource3f(source, AL10.AL_POSITION, 0f, 0f, 0f);
            if (spatial) AL10.alSourcef(source, AL10.AL_ROLLOFF_FACTOR, 0f); // distance fade is done by SoundSpot
            buffers = new int[BUFFERS];
            ArrayDeque<Integer> free = new ArrayDeque<>();
            for (int i = 0; i < BUFFERS; i++) {
                int id = AL10.alGenBuffers();
                buffers[i] = id;
                if (id != 0) free.add(id);
            }
            if (free.isEmpty()) {
                LOGGER.warn("VYNDRA audio: OpenAL buffers not available");
                return;
            }

            byte[] chunk = new byte[CHUNK];
            ByteBuffer direct = ByteBuffer.allocateDirect(CHUNK);
            long physicsAt = 0;
            InputStream in = p.getInputStream();
            boolean ended = false;
            int frameBytes = spatial ? 2 : 4;
            ArrayDeque<Integer> sizes = new ArrayDeque<>();
            long doneBytes = 0, queuedBytes = 0;
            while (!stopped) {
                int processed = AL10.alGetSourcei(source, AL10.AL_BUFFERS_PROCESSED);
                while (processed-- > 0) {
                    free.add(AL10.alSourceUnqueueBuffers(source));
                    int size = sizes.isEmpty() ? 0 : sizes.poll();
                    doneBytes += size;
                    queuedBytes -= size;
                }
                int state = AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE);
                if (paused) {
                    if (state == AL10.AL_PLAYING) AL10.alSourcePause(source);
                } else if (released && state != AL10.AL_PLAYING && queuedBytes > 0) {
                    AL10.alSourcePlay(source);
                    state = AL10.AL_PLAYING;
                }
                int offset = AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET);
                double played = (doneBytes / frameBytes + offset) / (double) RATE;
                clockValue = Math.max(clockValue, played);
                clockAhead = state == AL10.AL_PLAYING && !paused
                        ? Math.max(0, (doneBytes + queuedBytes) / frameBytes / (double) RATE - clockValue) : 0;
                clockAt = System.nanoTime();
                float g = gain();
                if (spatial && SoundSpot.valid) {
                    if (System.nanoTime() - physicsAt > 250_000_000L) { // walls change as you walk
                        physicsAt = System.nanoTime();
                        SoundPhysicsBridge.apply(source, SoundSpot.wx, SoundSpot.wy, SoundSpot.wz);
                    }
                    AL10.alSource3f(source, AL10.AL_POSITION, SoundSpot.rx, SoundSpot.ry, SoundSpot.rz);
                    g *= SoundSpot.factor;
                }
                AL10.alSourcef(source, AL10.AL_GAIN, g);

                if (ended) {
                    ready = true;
                    if (released && !paused && queuedBytes <= 0) break;
                    Thread.sleep(20);
                    continue;
                }
                if (free.isEmpty()) {
                    ready = true;
                    Thread.sleep(10);
                    continue;
                }
                int read = in.readNBytes(chunk, 0, CHUNK);
                if (read <= 0) {
                    ended = true;
                    continue;
                }
                read &= spatial ? ~1 : ~3; // whole 16-bit frames only
                if (read == 0) {
                    ended = true;
                    continue;
                }
                direct.clear();
                direct.put(chunk, 0, read);
                direct.flip();
                int buffer = free.poll();
                AL10.alBufferData(buffer, spatial ? AL10.AL_FORMAT_MONO16 : AL10.AL_FORMAT_STEREO16, direct, RATE);
                AL10.alSourceQueueBuffers(source, buffer);
                sizes.add(read);
                queuedBytes += read;
                if (read < CHUNK) ended = true;
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } catch (Throwable error) {
            if (!stopped) LOGGER.warn("VYNDRA audio failed (the picture keeps playing)", error);
        } finally {
            finished = true;
            try {
                if (source != 0) {
                    AL10.alSourceStop(source);
                    AL10.alSourcei(source, AL10.AL_BUFFER, 0);
                    AL10.alDeleteSources(source);
                }
                for (int b : buffers) if (b != 0) AL10.alDeleteBuffers(b);
            } catch (Throwable ignored) {
                // sound engine already closed
            }
            Process p = process;
            if (p != null) p.destroyForcibly();
        }
    }

    private static float gain() {
        float master = 1f;
        float records = 1f;
        try {
            master = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.MASTER);
            records = Minecraft.getInstance().options.getSoundSourceVolume(SoundSource.RECORDS);
        } catch (RuntimeException ignored) {
            // options not ready
        }
        return Math.max(0f, Math.min(1f, ScreenContent.effectiveVolume() * master * records));
    }
}
