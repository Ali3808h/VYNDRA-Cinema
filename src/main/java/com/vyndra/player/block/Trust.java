package com.vyndra.player.block;

import com.vyndra.player.network.TrustSyncPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.network.PacketDistributor;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/** "Trusted players" of each owner, saved in the world folder (vyndra_trust.txt: owner=uuid,uuid). */
public final class Trust {
    private static final Map<UUID, Set<UUID>> MAP = new HashMap<>();
    private static Path file;
    private static volatile MinecraftServer server;

    private Trust() {}

    public static synchronized boolean isTrusted(UUID owner, UUID player) {
        Set<UUID> set = MAP.get(owner);
        return set != null && set.contains(player);
    }

    public static synchronized boolean add(UUID owner, UUID other) {
        boolean changed = MAP.computeIfAbsent(owner, k -> new HashSet<>()).add(other);
        if (changed) save();
        return changed;
    }

    public static synchronized boolean remove(UUID owner, UUID other) {
        Set<UUID> set = MAP.get(owner);
        boolean changed = set != null && set.remove(other);
        if (changed) save();
        return changed;
    }

    public static synchronized List<UUID> trustedOf(UUID owner) {
        Set<UUID> set = MAP.get(owner);
        return set == null ? new ArrayList<>() : new ArrayList<>(set);
    }

    private static synchronized String ownersTrusting(UUID player) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<UUID, Set<UUID>> e : MAP.entrySet()) {
            if (e.getValue().contains(player)) {
                if (sb.length() > 0) sb.append(',');
                sb.append(e.getKey());
            }
        }
        return sb.toString();
    }

    /** Tell one player (if online) which owners trust them. */
    public static void sync(ServerPlayer player) {
        PacketDistributor.sendToPlayer(player, new TrustSyncPayload(ownersTrusting(player.getUUID())));
    }

    public static void syncById(UUID id) {
        if (server == null) return;
        ServerPlayer p = server.getPlayerList().getPlayer(id);
        if (p != null) sync(p);
    }

    public static void onLogin(PlayerEvent.PlayerLoggedInEvent event) {
        if (event.getEntity() instanceof ServerPlayer p) sync(p);
    }

    public static synchronized void onServerStarted(ServerStartedEvent event) {
        server = event.getServer();
        MAP.clear();
        file = server.getWorldPath(LevelResource.ROOT).resolve("vyndra_trust.txt");
        try {
            if (Files.isRegularFile(file)) {
                for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                    int eq = line.indexOf('=');
                    if (eq <= 0) continue;
                    try {
                        UUID owner = UUID.fromString(line.substring(0, eq).trim());
                        Set<UUID> set = new HashSet<>();
                        for (String part : line.substring(eq + 1).split(",")) {
                            if (!part.isBlank()) set.add(UUID.fromString(part.trim()));
                        }
                        MAP.put(owner, set);
                    } catch (IllegalArgumentException ignored) {
                        // skip a broken line
                    }
                }
            }
        } catch (IOException | RuntimeException error) {
            System.err.println("[VYNDRA] Could not read trust list: " + error);
        }
    }

    public static synchronized void onServerStopping(ServerStoppingEvent event) {
        save();
        MAP.clear();
        server = null;
    }

    private static void save() {
        if (file == null) return;
        List<String> lines = new ArrayList<>();
        for (Map.Entry<UUID, Set<UUID>> e : MAP.entrySet()) {
            if (e.getValue().isEmpty()) continue;
            StringBuilder sb = new StringBuilder(e.getKey().toString()).append('=');
            boolean first = true;
            for (UUID u : e.getValue()) {
                if (!first) sb.append(',');
                sb.append(u);
                first = false;
            }
            lines.add(sb.toString());
        }
        try {
            Files.write(file, lines, StandardCharsets.UTF_8);
        } catch (IOException | RuntimeException error) {
            System.err.println("[VYNDRA] Could not save trust list: " + error);
        }
    }
}
