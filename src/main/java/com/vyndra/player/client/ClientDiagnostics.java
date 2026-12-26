package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import com.vyndra.player.diagnostics.DiagnosticReport;
import com.vyndra.player.diagnostics.FfmpegDiagnostics;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.slf4j.Logger;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Client-only entry point, loaded reflectively from the S2C payload handler. */
public final class ClientDiagnostics {
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final ExecutorService DIAGNOSTIC_EXECUTOR = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "vyndra-ffmpeg-diagnostics");
        thread.setDaemon(true);
        return thread;
    });

    private ClientDiagnostics() {}

    public static void start() {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.execute(() -> sendToChat(minecraft, "[VYNDRA] Starting local FFmpeg diagnostics (10-second timeout per process)..."));

        CompletableFuture.supplyAsync(FfmpegDiagnostics::run, DIAGNOSTIC_EXECUTOR)
            .whenComplete((report, throwable) -> minecraft.execute(() -> {
                if (throwable != null) {
                    String failure = "[FAIL] Unexpected client diagnostic error: " + throwable;
                    LOGGER.error("{}", failure, throwable);
                    sendToChat(minecraft, failure);
                    return;
                }
                publishReport(minecraft, report);
            }));
    }

    private static void publishReport(Minecraft minecraft, DiagnosticReport report) {
        for (String line : report.lines()) {
            if (line.startsWith("[FAIL]")) {
                LOGGER.error("{}", line);
            } else {
                LOGGER.info("{}", line);
            }
            sendToChat(minecraft, line);
        }

        String summary = report.hasFailures()
            ? "[VYNDRA] LOCAL DIAG RESULT: FAIL — see this chat and logs/latest.log."
            : "[VYNDRA] LOCAL DIAG RESULT: PASS — FFmpeg and required decoder checks passed.";
        LOGGER.info("{}", summary);
        sendToChat(minecraft, summary);
    }

    private static void sendToChat(Minecraft minecraft, String text) {
        if (minecraft.player != null) {
            minecraft.player.displayClientMessage(Component.literal(text), false);
        } else {
            LOGGER.info("{}", text);
        }
    }
}
