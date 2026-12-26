package com.vyndra.player.diagnostics;

public record ProcessResult(
    boolean started,
    boolean timedOut,
    int exitCode,
    String stdout,
    String stderr,
    String launchError
) {
    public boolean succeeded() {
        return started && !timedOut && exitCode == 0;
    }
}
