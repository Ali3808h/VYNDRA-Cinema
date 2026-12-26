package com.vyndra.player.diagnostics;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class DiagnosticReport {
    private final List<String> lines = new ArrayList<>();
    private boolean hasFailures;

    public void info(String message) {
        lines.add(message);
    }

    public void ok(String message) {
        lines.add("[OK] " + message);
    }

    public void fail(String message) {
        hasFailures = true;
        lines.add("[FAIL] " + message);
    }

    public void skip(String message) {
        lines.add("[SKIP] " + message);
    }

    public boolean hasFailures() {
        return hasFailures;
    }

    public List<String> lines() {
        return Collections.unmodifiableList(lines);
    }
}
