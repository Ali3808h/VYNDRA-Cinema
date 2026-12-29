package com.vyndra.player.network;

import com.vyndra.player.client.ContentFilter;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of "show to everyone". The server decides who may share (permission level, default 2 = operators;
 * start the server with -Dvyndra.sharePermission=0 to allow everybody), checks the link with the content filter,
 * remembers what is playing so players who join later start at the right second, and broadcasts it.
 * Only links (or "pattern") can be shared, because a local file of one player does not exist on the others.
 */
public final class SharedPlayback {
    private static final int PERMISSION = Integer.getInteger("vyndra.sharePermission", 2);
    private static final long MIN_GAP_MS = 3000;

    private static boolean active;
    private static String source = "";
    private static boolean loop;
    private static long startedAt;
    private static final Map<UUID, Long> lastRequest = new HashMap<>();

    private SharedPlayback() {}

    /** Returns null on success, otherwise the reason it was refused. */
    public static synchronized String start(String src, boolean loopIt) {
        String s = src == null ? "" : src.trim();
        String lower = s.toLowerCase(Locale.ROOT);
        boolean link = lower.startsWith("http://") || lower.startsWith("https://");
        if (s.isEmpty() || s.length() > 1000 || s.indexOf('\n') >= 0 || s.indexOf('\r') >= 0) return "invalid source";
        if (!link && !lower.equals("pattern")) return "shared playback needs an http(s) link";
        if (link) {
            String reason = ContentFilter.checkSource(s, true);
            if (reason != null) return "blocked by the content filter: " + reason;
        }
        active = true;
        source = s;
        loop = loopIt;
        startedAt = System.currentTimeMillis();
        PacketDistributor.sendToAllPlayers(new PlayVideoPayload(s, loopIt, 0L, true));
        return null;
    }

    public static synchronized void stopAll() {
        active = false;
        PacketDistributor.sendToAllPlayers(StopVideoPayload.INSTANCE);
    }

    public static void request(ServerPlayer player, String src, boolean loopIt) {
        if (!player.hasPermissions(PERMISSION)) {
            player.sendSystemMessage(Component.literal("[VYNDRA] You are not allowed to show videos to everyone on this server."));
            return;
        }
        if (tooFast(player)) return;
        String reason = start(src, loopIt);
        if (reason != null) player.sendSystemMessage(Component.literal("[VYNDRA] Not shared: " + reason + "."));
    }

    public static void requestStop(ServerPlayer player) {
        if (!player.hasPermissions(PERMISSION)) {
            player.sendSystemMessage(Component.literal("[VYNDRA] You are not allowed to stop the shared video."));
            return;
        }
        if (tooFast(player)) return;
        stopAll();
    }

    private static boolean tooFast(ServerPlayer player) {
        long now = System.currentTimeMillis();
        synchronized (lastRequest) {
            Long last = lastRequest.get(player.getUUID());
            if (last != null && now - last < MIN_GAP_MS) {
                player.sendSystemMessage(Component.literal("[VYNDRA] Slow down, wait a few seconds."));
                return true;
            }
            if (lastRequest.size() > 256) lastRequest.clear(); // never grows without limit
            lastRequest.put(player.getUUID(), now);
        }
        return false;
    }

    public static synchronized void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (!active || !(event.getEntity() instanceof ServerPlayer player)) return;
        long elapsed = System.currentTimeMillis() - startedAt;
        if (!loop && elapsed > 6L * 3600 * 1000) {
            active = false;
            return;
        }
        PacketDistributor.sendToPlayer(player, new PlayVideoPayload(source, loop, elapsed, true));
    }

    public static synchronized void onServerStopping(ServerStoppingEvent event) {
        active = false;
        synchronized (lastRequest) {
            lastRequest.clear();
        }
    }
}
