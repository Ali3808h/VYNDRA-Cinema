package com.vyndra.player.diagnostics;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

final class ProcessRunner {
    static final long TIMEOUT_SECONDS = 10;

    private ProcessRunner() {}

    static ProcessResult run(List<String> command, Path executableDirectory) {
        Process process = null;
        StreamCollector stdout = null;
        StreamCollector stderr = null;
        Thread stdoutThread = null;
        Thread stderrThread = null;
        try {
            ProcessBuilder builder = new ProcessBuilder(new ArrayList<>(command));
            builder.redirectErrorStream(false);
            preserveLibrarySearchPath(builder.environment(), executableDirectory);

            process = builder.start();
            stdout = new StreamCollector(process.getInputStream(), "vyndra-ffmpeg-stdout");
            stderr = new StreamCollector(process.getErrorStream(), "vyndra-ffmpeg-stderr");
            stdoutThread = new Thread(stdout, "vyndra-ffmpeg-stdout-reader");
            stderrThread = new Thread(stderr, "vyndra-ffmpeg-stderr-reader");
            stdoutThread.setDaemon(true);
            stderrThread.setDaemon(true);
            stdoutThread.start();
            stderrThread.start();

            boolean finished = process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (!finished) {
                process.destroyForcibly();
                process.waitFor(2, TimeUnit.SECONDS);
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
                joinQuietly(stdoutThread, 1500);
                joinQuietly(stderrThread, 1500);
                return new ProcessResult(
                    true, true, process.isAlive() ? -1 : safeExitCode(process),
                    stdout.text(), stderr.text(), "Process timed out after " + TIMEOUT_SECONDS + " seconds and destroyForcibly() was requested."
                );
            }

            joinQuietly(stdoutThread, 1500);
            joinQuietly(stderrThread, 1500);
            return new ProcessResult(true, false, process.exitValue(), stdout.text(), stderr.text(), "");
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            if (process != null) {
                process.destroyForcibly();
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
            joinQuietly(stdoutThread, 500);
            joinQuietly(stderrThread, 500);
            return new ProcessResult(
                process != null, false, process == null ? -1 : safeExitCode(process),
                stdout == null ? "" : stdout.text(), stderr == null ? "" : stderr.text(),
                "Interrupted while waiting for process: " + interrupted
            );
        } catch (IOException | RuntimeException error) {
            if (process != null) {
                process.destroyForcibly();
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
            joinQuietly(stdoutThread, 500);
            joinQuietly(stderrThread, 500);
            return new ProcessResult(
                false, false, -1,
                stdout == null ? "" : stdout.text(), stderr == null ? "" : stderr.text(),
                error.getClass().getName() + ": " + error.getMessage()
            );
        } catch (Throwable fatal) {
            if (process != null) {
                process.destroyForcibly();
                closeQuietly(process.getInputStream());
                closeQuietly(process.getErrorStream());
            }
            joinQuietly(stdoutThread, 500);
            joinQuietly(stderrThread, 500);
            return new ProcessResult(
                false, false, -1,
                stdout == null ? "" : stdout.text(), stderr == null ? "" : stderr.text(),
                fatal.getClass().getName() + ": " + fatal.getMessage()
            );
        }
    }

    private static void preserveLibrarySearchPath(Map<String, String> environment, Path executableDirectory) {
        if (isWindows()) return;

        String oldValue = environment.getOrDefault("LD_LIBRARY_PATH", "");
        LinkedHashSet<String> entries = new LinkedHashSet<>();
        if (executableDirectory != null) {
            String directory = executableDirectory.toAbsolutePath().normalize().toString();
            if (!directory.isBlank()) entries.add(directory);
        }
        if (!oldValue.isBlank()) {
            for (String item : oldValue.split(java.util.regex.Pattern.quote(java.io.File.pathSeparator))) {
                if (!item.isBlank()) entries.add(item);
            }
        }
        if (!entries.isEmpty()) {
            environment.put("LD_LIBRARY_PATH", String.join(java.io.File.pathSeparator, entries));
        }
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT).contains("win");
    }

    private static int safeExitCode(Process process) {
        try {
            return process.exitValue();
        } catch (IllegalThreadStateException stillRunning) {
            return -1;
        }
    }

    private static void joinQuietly(Thread thread, long millis) {
        if (thread == null) return;
        try {
            thread.join(millis);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static void closeQuietly(InputStream stream) {
        try {
            stream.close();
        } catch (IOException ignored) {
        }
    }

    private static final class StreamCollector implements Runnable {
        private final InputStream stream;
        private final String threadName;
        private final ByteArrayOutputStream output = new ByteArrayOutputStream();
        private volatile String readError = "";

        private StreamCollector(InputStream stream, String threadName) {
            this.stream = stream;
            this.threadName = threadName;
        }

        @Override
        public void run() {
            byte[] buffer = new byte[8192];
            try (InputStream input = stream) {
                int count;
                while ((count = input.read(buffer)) != -1) {
                    synchronized (output) {
                        output.write(buffer, 0, count);
                    }
                }
            } catch (IOException error) {
                readError = threadName + " read failed: " + error;
            }
        }

        private String text() {
            String value;
            synchronized (output) {
                value = output.toString(StandardCharsets.UTF_8);
            }
            if (!readError.isBlank()) value += System.lineSeparator() + readError;
            return value;
        }
    }
}
