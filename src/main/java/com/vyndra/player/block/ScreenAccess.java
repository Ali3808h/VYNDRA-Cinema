package com.vyndra.player.block;

import com.vyndra.player.network.ScreenActionPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.level.BlockEvent;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.function.BooleanSupplier;

/** Who may control a screen (owner, trusted players, operators) and the server side of screen actions. */
public final class ScreenAccess {
    public static final int OP_LEVEL = 2;
    public static final int ACTION_CLAIM = 0;
    public static final int ACTION_RENAME = 1;
    public static final int ACTION_POWER = 2;

    private static final boolean PROTECT_BREAK = Boolean.parseBoolean(System.getProperty("vyndra.protectBreak", "true"));

    /** Owners who trust the local player (synced from the server). */
    private static volatile Set<UUID> clientTrustedBy = new HashSet<>();
    /** Set by client code: is the local player an operator? */
    public static volatile BooleanSupplier clientIsOp = () -> false;

    private ScreenAccess() {}

    public static void setClientTrust(String csv) {
        Set<UUID> set = new HashSet<>();
        if (csv != null) {
            for (String part : csv.split(",")) {
                try {
                    if (!part.isBlank()) set.add(UUID.fromString(part.trim()));
                } catch (IllegalArgumentException ignored) {
                    // skip a broken entry
                }
            }
        }
        clientTrustedBy = set;
    }

    public static boolean canControl(Player player, ScreenBlockEntity be) {
        if (player == null) return false;
        UUID owner = be.owner();
        if (owner == null) return true; // old screen without owner: the first one who uses it claims it
        if (owner.equals(player.getUUID())) return true;
        if (player instanceof ServerPlayer sp) return sp.hasPermissions(OP_LEVEL) || Trust.isTrusted(owner, sp.getUUID());
        return clientIsOp.getAsBoolean() || clientTrustedBy.contains(owner);
    }

    // ---- breaking is protected too (server side; works in creative as well) ----

    public static void onBreak(BlockEvent.BreakEvent event) {
        if (!PROTECT_BREAK || event.getPlayer() == null) return;
        if (!event.getState().is(ModRegistry.SCREEN.get())) return;
        if (event.getPlayer().isShiftKeyDown()) { // Shift + attack opens the menu, it never breaks the screen
            event.setCanceled(true);
            return;
        }
        if (event.getLevel().getBlockEntity(event.getPos()) instanceof ScreenBlockEntity be
                && !canControl(event.getPlayer(), be)) {
            event.setCanceled(true);
            event.getPlayer().displayClientMessage(Component.literal(
                    "[VYNDRA] This screen belongs to " + be.ownerName() + "."), true);
        }
    }

    // ---- actions sent by clients ----

    public static void handleAction(ServerPlayer player, ScreenActionPayload p) {
        if (!(player.level() instanceof ServerLevel level)) return;
        BlockPos pos = p.pos();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 100.0 * 100.0) return;
        BlockState state = level.getBlockState(pos);
        if (!state.is(ModRegistry.SCREEN.get()) || !(level.getBlockEntity(pos) instanceof ScreenBlockEntity aimed)) return;

        int w = p.uMax() - p.uMin() + 1;
        int h = p.vMax() - p.vMin() + 1;
        if (w < 1 || h < 1 || w > 128 || h > 128 || (long) w * h > 4096) return;
        Direction facing = state.getValue(ScreenBlock.FACING);
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        int u0 = ScreenGeometry.coord(pos, right);
        int v0 = ScreenGeometry.coord(pos, up);
        if (u0 < p.uMin() || u0 > p.uMax() || v0 < p.vMin() || v0 > p.vMax()) return;

        boolean allowed = switch (p.action()) {
            case ACTION_CLAIM -> aimed.owner() == null || player.hasPermissions(OP_LEVEL);
            case ACTION_RENAME, ACTION_POWER -> canControl(player, aimed);
            default -> false;
        };
        if (!allowed) {
            player.displayClientMessage(Component.literal("[VYNDRA] This screen belongs to "
                    + (aimed.ownerName().isEmpty() ? "someone else" : aimed.ownerName()) + "."), true);
            return;
        }

        UUID owner = aimed.owner();
        String name = aimed.name();
        List<ScreenBlockEntity> panels = new ArrayList<>();
        for (int du = p.uMin() - u0; du <= p.uMax() - u0; du++) {
            for (int dv = p.vMin() - v0; dv <= p.vMax() - v0; dv++) {
                BlockPos bp = pos.relative(right, du).relative(up, dv);
                if (!level.isLoaded(bp)) continue;
                BlockState s = level.getBlockState(bp);
                if (!s.is(ModRegistry.SCREEN.get()) || s.getValue(ScreenBlock.FACING) != facing) continue;
                if (level.getBlockEntity(bp) instanceof ScreenBlockEntity be
                        && Objects.equals(be.owner(), owner) && be.name().equals(name)) {
                    panels.add(be);
                }
            }
        }

        switch (p.action()) {
            case ACTION_CLAIM -> {
                for (ScreenBlockEntity be : panels) be.setOwner(player.getUUID(), player.getGameProfile().getName());
                player.displayClientMessage(Component.literal("[VYNDRA] This screen is now yours."), true);
            }
            case ACTION_RENAME -> {
                String clean = cleanName(p.text());
                for (ScreenBlockEntity be : panels) be.setName(clean);
                player.displayClientMessage(Component.literal("[VYNDRA] Screen name: "
                        + (clean.isEmpty() ? "(default)" : clean)), true);
            }
            case ACTION_POWER -> {
                boolean off = !aimed.isForcedOff();
                for (ScreenBlockEntity be : panels) be.setForcedOff(off);
                player.displayClientMessage(Component.literal(off
                        ? "[VYNDRA] Screen switched OFF with the remote."
                        : "[VYNDRA] Screen switched ON with the remote (it still needs redstone power)."), true);
            }
            default -> { }
        }
        ScreenGroups.invalidate();
    }

    private static String cleanName(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : text.trim().toCharArray()) {
            if (c >= 32 && c != 127 && c != '\u00a7') sb.append(c);
            if (sb.length() >= 24) break;
        }
        return sb.toString().trim();
    }
}
