package com.vyndra.player.diagnostics;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FfmpegDiagnostics {
    private static final Pattern DECODER_ROW = Pattern.compile("^\\s*[A-Za-z.]{6}\\s+(\\S+)\\b.*$");

    /** Set by the client: ffmpeg path from the config file, and the folder the mod installs FFmpeg into. */
    public static volatile String configuredPath = "";
    public static volatile String installDir = "";

    private FfmpegDiagnostics() {}

    public static DiagnosticReport run() {
        DiagnosticReport report = new DiagnosticReport();
        report.info("========== VYNDRA CINEMA PLAYER / DIAG ==========");
        report.info("Platform: " + System.getProperty("os.name", "unknown") + " / "
            + System.getProperty("os.arch", "unknown") + " / Java " + System.getProperty("java.version", "unknown"));
        report.info("Working directory: " + Path.of(System.getProperty("user.dir", ".")).toAbsolutePath().normalize());
        report.info("Process timeout: " + ProcessRunner.TIMEOUT_SECONDS + " seconds per command");
        report.info("Java process launch mechanism: " + System.getProperty("jdk.lang.Process.launchMechanism", "JDK default"));

        CandidateSelection ffmpegSelection = findWorkingFfmpeg(report);
        if (ffmpegSelection == null) {
            report.fail("FFmpeg executable not found or no candidate passed `-version`. The game was not stopped.");
            return report;
        }

        Candidate ffmpeg = ffmpegSelection.candidate();
        ProcessResult version = ffmpegSelection.versionResult();
        report.ok("FFmpeg executable: " + ffmpeg.command() + " (source: " + ffmpeg.source() + ")");
        if (ffmpeg.parentDirectory() != null) {
            report.info("FFmpeg library directory: " + ffmpeg.parentDirectory().toAbsolutePath().normalize());
        }
        report.ok("ffmpeg -version (exit code 0)");
        String versionLine = firstUsefulLine(version.stdout() + "\n" + version.stderr());
        if (!versionLine.isBlank()) report.info("FFmpeg version: " + versionLine);

        ProcessResult decoders = ProcessRunner.run(List.of(ffmpeg.command(), "-hide_banner", "-decoders"), ffmpeg.parentDirectory());
        if (!decoders.succeeded()) {
            report.fail("ffmpeg -decoders failed.");
            appendFailureDetails(report, "ffmpeg -decoders", decoders);
        } else {
            Set<String> decoderNames = parseDecoderNames(decoders.stdout() + "\n" + decoders.stderr());
            if (decoderNames.contains("h264")) report.ok("H.264 decoder: h264");
            else report.fail("H.264 decoder not listed by `ffmpeg -decoders`.");
            if (decoderNames.contains("aac")) report.ok("AAC decoder: aac");
            else report.fail("AAC decoder not listed by `ffmpeg -decoders`.");
        }

        ProcessResult protocols = ProcessRunner.run(List.of(ffmpeg.command(), "-hide_banner", "-protocols"), ffmpeg.parentDirectory());
        if (protocols.succeeded()) {
            String text = protocols.stdout() + "\n" + protocols.stderr();
            boolean http = hasProtocol(text, "http");
            boolean https = hasProtocol(text, "https");
            if (https) report.ok("Network protocols: http and https supported (URL videos should work)");
            else if (http) report.info("[WARN] Network protocols: http only. https links will fail; use http:// links or local files.");
            else report.info("[WARN] Network protocols: no http/https. URL videos will not work; use local files.");
        } else {
            report.info("[WARN] Could not list ffmpeg protocols.");
        }

        testFfprobeIfSampleExists(report, ffmpeg);
        report.info("========== END DIAGNOSTICS ==========");
        return report;
    }

    /** For the video player: returns {command, libraryDirectory-or-empty} of a working FFmpeg, or null. */
    public static String[] locateWorking() {
        CandidateSelection selection = findWorkingFfmpeg(new DiagnosticReport());
        if (selection == null) return null;
        Candidate c = selection.candidate();
        return new String[] { c.command(), c.parentDirectory() == null ? "" : c.parentDirectory().toAbsolutePath().normalize().toString() };
    }

    /** True when this FFmpeg can open http (or https) links itself, so videos can play live without downloading. */
    public static boolean supportsNetwork(String command, String libDir, boolean https) {
        try {
            Path dir = libDir == null || libDir.isEmpty() ? null : Path.of(libDir);
            ProcessResult r = ProcessRunner.run(List.of(command, "-hide_banner", "-protocols"), dir);
            if (!r.succeeded()) return false;
            String text = r.stdout() + "\n" + r.stderr();
            return https ? hasProtocol(text, "https") : hasProtocol(text, "http");
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static boolean hasProtocol(String text, String name) {
        for (String line : text.split("\\R")) {
            if (line.trim().equals(name)) return true;
        }
        return false;
    }

    private static CandidateSelection findWorkingFfmpeg(DiagnosticReport report) {
        List<Candidate> candidates = ffmpegCandidates();
        Set<String> tried = new LinkedHashSet<>();
        for (Candidate candidate : candidates) {
            String identity = candidate.command();
            if (!tried.add(identity)) continue;
            if (!candidate.pathCommand() && !Files.isRegularFile(Path.of(candidate.command()))) {
                report.fail("Candidate missing: " + candidate.command() + " (source: " + candidate.source() + ")");
                ProcessResult missing = ProcessRunner.run(List.of(candidate.command(), "-version"), candidate.parentDirectory());
                appendFailureDetails(report, candidate.command() + " -version", missing);
                continue;
            }
            ProcessResult result = ProcessRunner.run(List.of(candidate.command(), "-version"), candidate.parentDirectory());
            if (result.succeeded()) {
                return new CandidateSelection(candidate, result);
            }
            report.fail("Candidate failed: " + candidate.command() + " (source: " + candidate.source() + ")");
            appendFailureDetails(report, candidate.command() + " -version", result);
        }
        return null;
    }

    private static List<Candidate> ffmpegCandidates() {
        List<Candidate> result = new ArrayList<>();
        addConfigured(result, System.getProperty("mojo.ffmpeg.path"), "system property mojo.ffmpeg.path");
        addConfigured(result, System.getProperty("vyndra.ffmpeg"), "system property vyndra.ffmpeg");
        addPojavEnv(result, false, "environment POJAV_FFMPEG_PATH");
        addConfigured(result, System.getenv("VYNDRA_FFMPEG"), "environment VYNDRA_FFMPEG");
        addConfigured(result, configuredPath, "config ffmpegPath");
        String dir = installDir;
        if (dir != null && !dir.isBlank()) {
            addConfigured(result, dir + File.separator + "ffmpeg.exe", "VYNDRA installed ffmpeg");
            addConfigured(result, dir + File.separator + "ffmpeg", "VYNDRA installed ffmpeg");
            addConfigured(result, dir + File.separator + "bin" + File.separator + "ffmpeg.exe", "VYNDRA installed ffmpeg");
            addConfigured(result, dir + File.separator + "bin" + File.separator + "ffmpeg", "VYNDRA installed ffmpeg");
        }
        result.add(new Candidate("ffmpeg", "PATH fallback", null, true));
        String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
        if (os.contains("win")) {
            addConfigured(result, "C:\\ffmpeg\\bin\\ffmpeg.exe", "common Windows folder");
            addEnvRelative(result, "ProgramFiles", "\\ffmpeg\\bin\\ffmpeg.exe");
            addEnvRelative(result, "LOCALAPPDATA", "\\Microsoft\\WinGet\\Links\\ffmpeg.exe");
            addEnvRelative(result, "USERPROFILE", "\\scoop\\shims\\ffmpeg.exe");
            addEnvRelative(result, "ChocolateyInstall", "\\bin\\ffmpeg.exe");
        } else if (os.contains("mac")) {
            addConfigured(result, "/opt/homebrew/bin/ffmpeg", "Homebrew");
            addConfigured(result, "/usr/local/bin/ffmpeg", "common macOS folder");
        } else {
            addConfigured(result, "/usr/bin/ffmpeg", "common Linux folder");
            addConfigured(result, "/usr/local/bin/ffmpeg", "common Linux folder");
            addConfigured(result, "/snap/bin/ffmpeg", "snap");
        }
        return result;
    }

    private static void addEnvRelative(List<Candidate> target, String envName, String suffix) {
        String base = System.getenv(envName);
        if (base == null || base.isBlank()) return;
        addConfigured(target, base + suffix, "environment " + envName);
    }

    /** Pojav's launcher already exports POJAV_FFMPEG_PATH; accept either the executable or its directory. */
    private static void addPojavEnv(List<Candidate> target, boolean probe, String source) {
        String raw = System.getenv("POJAV_FFMPEG_PATH");
        if (raw == null || raw.isBlank()) return;
        try {
            Path p = Path.of(raw.trim()).toAbsolutePath().normalize();
            String name = probe ? "libffprobe.so" : "libffmpeg.so";
            if (java.nio.file.Files.isDirectory(p)) {
                p = p.resolve(name);
            } else if (probe) {
                p = p.resolveSibling(name);
            }
            addConfigured(target, p.toString(), source);
        } catch (RuntimeException ignored) {
            // invalid path syntax: leave other candidates to be tried
        }
    }

    private static void addConfigured(List<Candidate> target, String raw, String source) {
        if (raw == null || raw.isBlank()) return;
        String value = raw.trim();
        Path path;
        try {
            path = Path.of(value).toAbsolutePath().normalize();
        } catch (RuntimeException invalidPath) {
            target.add(new Candidate(value, source + " (invalid path syntax)", null, true));
            return;
        }
        target.add(new Candidate(path.toString(), source, path.getParent(), false));
    }

    private static void testFfprobeIfSampleExists(DiagnosticReport report, Candidate ffmpeg) {
        Path sample = findSampleFile();
        if (sample == null) {
            report.skip("FFprobe sample test: no sample file found. Place one at ./vyndra_video/diag-sample.mp4 or set -Dvyndra.diag.sample=<path>.");
            return;
        }

        CandidateSelection selection = findWorkingFfprobe(report, ffmpeg);
        if (selection == null) {
            report.fail("A diagnostic sample exists, but no FFprobe executable passed `-version`.");
            return;
        }

        Candidate ffprobe = selection.candidate();
        report.ok("FFprobe executable: " + ffprobe.command() + " (source: " + ffprobe.source() + ")");
        report.ok("ffprobe -version (exit code 0)");
        ProcessResult probe = ProcessRunner.run(
            List.of(ffprobe.command(), "-v", "error", "-show_entries", "format=duration:stream=codec_name,width,height",
                "-of", "default=noprint_wrappers=1", sample.toAbsolutePath().toString()),
            ffprobe.parentDirectory()
        );
        if (probe.succeeded()) {
            report.ok("ffprobe sample inspection passed: " + sample.toAbsolutePath());
            for (String line : usefulLines(probe.stdout())) report.info("ffprobe: " + line);
        } else {
            report.fail("ffprobe could not inspect sample: " + sample.toAbsolutePath());
            appendFailureDetails(report, "ffprobe sample inspection", probe);
        }
    }

    private static CandidateSelection findWorkingFfprobe(DiagnosticReport report, Candidate ffmpeg) {
        List<Candidate> candidates = new ArrayList<>();
        addConfigured(candidates, System.getProperty("mojo.ffprobe.path"), "system property mojo.ffprobe.path");
        addConfigured(candidates, System.getProperty("vyndra.ffprobe"), "system property vyndra.ffprobe");
        addPojavEnv(candidates, true, "environment POJAV_FFMPEG_PATH (sibling libffprobe.so)");
        addConfigured(candidates, System.getenv("VYNDRA_FFPROBE"), "environment VYNDRA_FFPROBE");

        Path parent = ffmpeg.parentDirectory();
        if (parent != null) {
            addSiblingIfPresent(candidates, parent.resolve("libffprobe.so"), "sibling of FFmpeg");
            addSiblingIfPresent(candidates, parent.resolve("ffprobe"), "sibling of FFmpeg");
            addSiblingIfPresent(candidates, parent.resolve("ffprobe.exe"), "sibling of FFmpeg");
        }
        candidates.add(new Candidate("ffprobe", "PATH fallback", null, true));

        Set<String> tried = new LinkedHashSet<>();
        for (Candidate candidate : candidates) {
            if (!tried.add(candidate.command())) continue;
            if (!candidate.pathCommand() && !Files.isRegularFile(Path.of(candidate.command()))) {
                report.fail("FFprobe candidate missing: " + candidate.command() + " (source: " + candidate.source() + ")");
                ProcessResult missing = ProcessRunner.run(List.of(candidate.command(), "-version"), candidate.parentDirectory());
                appendFailureDetails(report, candidate.command() + " -version", missing);
                continue;
            }
            ProcessResult result = ProcessRunner.run(List.of(candidate.command(), "-version"), candidate.parentDirectory());
            if (result.succeeded()) return new CandidateSelection(candidate, result);
            report.fail("FFprobe candidate failed: " + candidate.command() + " (source: " + candidate.source() + ")");
            appendFailureDetails(report, candidate.command() + " -version", result);
        }
        return null;
    }

    private static void addSiblingIfPresent(List<Candidate> target, Path path, String source) {
        if (Files.isRegularFile(path)) {
            target.add(new Candidate(path.toAbsolutePath().normalize().toString(), source, path.getParent(), false));
        }
    }

    private static Path findSampleFile() {
        String configured = System.getProperty("vyndra.diag.sample");
        if (configured != null && !configured.isBlank()) {
            try {
                Path path = Path.of(configured).toAbsolutePath().normalize();
                return Files.isRegularFile(path) ? path : null;
            } catch (RuntimeException invalidPath) {
                return null;
            }
        }
        Path defaultPath = Path.of(System.getProperty("user.dir", "."), "vyndra_video", "diag-sample.mp4")
            .toAbsolutePath().normalize();
        return Files.isRegularFile(defaultPath) ? defaultPath : null;
    }

    private static Set<String> parseDecoderNames(String output) {
        Set<String> names = new LinkedHashSet<>();
        for (String line : output.split("\\R")) {
            Matcher matcher = DECODER_ROW.matcher(line);
            if (matcher.matches()) names.add(matcher.group(1).toLowerCase(Locale.ROOT));
        }
        return names;
    }

    private static void appendFailureDetails(DiagnosticReport report, String label, ProcessResult result) {
        report.info("  Details for " + label + ":");
        if (result.timedOut()) report.info("  timeout: true (" + ProcessRunner.TIMEOUT_SECONDS + " seconds); destroyForcibly requested");
        report.info("  started: " + result.started() + ", exit code: " + result.exitCode());
        if (result.launchError() != null && !result.launchError().isBlank()) {
            for (String line : result.launchError().split("\\R", -1)) report.info("  launch error: " + line);
        }
        if (result.stdout() != null && !result.stdout().isBlank()) {
            report.info("  stdout:");
            for (String line : result.stdout().split("\\R", -1)) report.info("    " + line);
        }
        if (result.stderr() != null && !result.stderr().isBlank()) {
            report.info("  stderr:");
            for (String line : result.stderr().split("\\R", -1)) report.info("    " + line);
        } else {
            report.info("  stderr: <empty>");
        }
    }

    private static String firstUsefulLine(String text) {
        if (text == null) return "";
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) return line.trim();
        }
        return "";
    }

    private static List<String> usefulLines(String text) {
        List<String> result = new ArrayList<>();
        if (text == null) return result;
        for (String line : text.split("\\R")) if (!line.isBlank()) result.add(line.trim());
        return result;
    }

    private record Candidate(String command, String source, Path parentDirectory, boolean pathCommand) {}
    private record CandidateSelection(Candidate candidate, ProcessResult versionResult) {}
}
