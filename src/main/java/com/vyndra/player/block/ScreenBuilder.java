package com.vyndra.player.block;

import com.vyndra.player.network.ScreenBuildPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

/**
 * Server side of building a whole screen by two corners, resizing it and removing it.
 * Everything is checked here (count, free space, size limit, permission); the client only shows a preview.
 * Survival: every new panel costs one screen item and removed panels give one back. Creative: free.
 */
public final class ScreenBuilder {
    public static final int OP_BUILD = 0, OP_RESIZE = 1, OP_REMOVE = 2;
    /** Biggest side and biggest number of panels of one screen made with these tools. */
    public static final int MAX_SIDE = 32, MAX_CELLS = 600;

    private ScreenBuilder() {}

    public static void handle(ServerPlayer player, ScreenBuildPayload p) {
        if (!(player.level() instanceof ServerLevel level)) return;
        // adventure and spectator players may not change blocks, not even through these tools
        if (player.isSpectator() || !player.getAbilities().mayBuild) return;
        switch (p.op()) {
            case OP_BUILD -> build(player, level, p);
            case OP_RESIZE -> change(player, level, p, false);
            case OP_REMOVE -> change(player, level, p, true);
            default -> { }
        }
    }

    // ---- items ----

    private static boolean free(Player player) {
        return player.getAbilities().instabuild;
    }

    public static int countItems(Player player) {
        int n = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.is(ModRegistry.SCREEN_ITEM.get())) n += s.getCount();
        }
        return n;
    }

    private static void take(Player player, int amount) {
        for (int i = 0; i < player.getInventory().getContainerSize() && amount > 0; i++) {
            ItemStack s = player.getInventory().getItem(i);
            if (s.is(ModRegistry.SCREEN_ITEM.get())) {
                int used = Math.min(amount, s.getCount());
                s.shrink(used);
                amount -= used;
            }
        }
    }

    private static void give(Player player, int amount) {
        while (amount > 0) {
            ItemStack stack = new ItemStack(ModRegistry.SCREEN_ITEM.get(), Math.min(64, amount));
            amount -= stack.getCount();
            player.getInventory().add(stack);
            if (!stack.isEmpty()) player.drop(stack, false);
        }
    }

    private static void say(ServerPlayer player, String text) {
        player.displayClientMessage(Component.literal("[VYNDRA] " + text), true);
    }

    // ---- shared checks ----

    private static boolean canPlaceAt(ServerLevel level, ServerPlayer player, BlockPos cell, Direction facing) {
        if (!level.isInWorldBounds(cell) || !level.getWorldBorder().isWithinBounds(cell) || !level.isLoaded(cell)) return false;
        if (!level.mayInteract(player, cell)) return false;
        BlockState s = level.getBlockState(cell);
        return s.canBeReplaced();
    }

    private static boolean isPanel(ServerLevel level, BlockPos cell, Direction facing) {
        BlockState s = level.getBlockState(cell);
        return s.is(ModRegistry.SCREEN.get()) && s.getValue(ScreenBlock.FACING) == facing;
    }

    private static void placePanel(ServerLevel level, ServerPlayer player, BlockPos cell, Direction facing, String nameHint, boolean off) {
        BlockState state = ModRegistry.SCREEN.get().defaultBlockState()
                .setValue(ScreenBlock.FACING, facing)
                .setValue(ScreenBlock.POWERED, level.hasNeighborSignal(cell));
        level.setBlock(cell, state, 3);
        if (level.getBlockEntity(cell) instanceof ScreenBlockEntity be) {
            be.setOwner(player.getUUID(), player.getGameProfile().getName());
            be.setName(nameHint == null ? "" : nameHint);
            if (off) be.setForcedOff(true);
        }
    }

    private static void placedSound(ServerLevel level, BlockPos at) {
        level.playSound(null, at, SoundType.METAL.getPlaceSound(), SoundSource.BLOCKS, 1.0f, 0.9f);
    }

    // ---- build by two corners ----

    private static void build(ServerPlayer player, ServerLevel level, ScreenBuildPayload p) {
        if (p.facing() < 0 || p.facing() > 5) return;
        Direction facing = Direction.from3DDataValue(p.facing());
        BlockPos a = p.pos(), b = p.pos2();
        if (!player.getMainHandItem().is(ModRegistry.SCREEN_ITEM.get()) && !player.getOffhandItem().is(ModRegistry.SCREEN_ITEM.get())) return;
        double limit = 80.0 * 80.0;
        if (player.distanceToSqr(a.getX() + 0.5, a.getY() + 0.5, a.getZ() + 0.5) > limit
                || player.distanceToSqr(b.getX() + 0.5, b.getY() + 0.5, b.getZ() + 0.5) > limit) return;

        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        int du = ScreenGeometry.coord(b, right) - ScreenGeometry.coord(a, right);
        int dv = ScreenGeometry.coord(b, up) - ScreenGeometry.coord(a, up);
        int w = Math.abs(du) + 1, h = Math.abs(dv) + 1;
        if (w > MAX_SIDE || h > MAX_SIDE || w * h > MAX_CELLS) {
            say(player, "Too big: the limit is " + MAX_SIDE + " x " + MAX_SIDE + " (" + MAX_CELLS + " panels).");
            return;
        }
        List<BlockPos> fresh = new ArrayList<>();
        for (int i = Math.min(0, du); i <= Math.max(0, du); i++) {
            for (int j = Math.min(0, dv); j <= Math.max(0, dv); j++) {
                BlockPos cell = a.relative(right, i).relative(up, j);
                if (!level.isLoaded(cell)) {
                    say(player, "Part of that area is not loaded.");
                    return;
                }
                if (isPanel(level, cell, facing)) continue;
                if (!canPlaceAt(level, player, cell, facing)) {
                    say(player, "Something is in the way at " + cell.getX() + " " + cell.getY() + " " + cell.getZ() + ".");
                    return;
                }
                fresh.add(cell);
            }
        }
        if (fresh.isEmpty()) {
            say(player, "That area is already a screen.");
            return;
        }
        if (!free(player) && countItems(player) < fresh.size()) {
            say(player, "You need " + fresh.size() + " screens, you have " + countItems(player) + ".");
            return;
        }
        if (!free(player)) take(player, fresh.size());
        for (BlockPos cell : fresh) {
            String[] hint = neighbourHint(level, cell, facing, player.getUUID());
            placePanel(level, player, cell, facing, hint[0], "1".equals(hint[1]));
        }
        placedSound(level, a);
        ScreenGroups.invalidate();
        say(player, "Built a " + w + " x " + h + " screen (" + fresh.size() + " panels).");
    }

    /** Name and switch state of a screen of the same owner next to this cell (so the new panels join its picture). */
    private static String[] neighbourHint(ServerLevel level, BlockPos cell, Direction facing, UUID owner) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        Direction[] around = {right, right.getOpposite(), up, up.getOpposite()};
        for (Direction d : around) {
            BlockPos np = cell.relative(d);
            if (isPanel(level, np, facing) && level.getBlockEntity(np) instanceof ScreenBlockEntity other
                    && owner.equals(other.owner())) {
                return new String[] {other.name(), other.isForcedOff() ? "1" : "0"};
            }
        }
        return new String[] {"", "0"};
    }

    // ---- resize / remove ----

    private static boolean mayModify(ServerPlayer player, ScreenBlockEntity be) {
        UUID owner = be.owner();
        return owner == null || owner.equals(player.getUUID()) || player.hasPermissions(ScreenAccess.OP_LEVEL);
    }

    private static void change(ServerPlayer player, ServerLevel level, ScreenBuildPayload p, boolean remove) {
        BlockPos pos = p.pos();
        if (!level.isLoaded(pos) || player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > 100.0 * 100.0) return;
        BlockState state = level.getBlockState(pos);
        if (!state.is(ModRegistry.SCREEN.get()) || !(level.getBlockEntity(pos) instanceof ScreenBlockEntity aimed)) return;
        Direction facing = state.getValue(ScreenBlock.FACING);
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        int u0 = ScreenGeometry.coord(pos, right);
        int v0 = ScreenGeometry.coord(pos, up);
        int w = p.uMax() - p.uMin() + 1, h = p.vMax() - p.vMin() + 1;
        if (w < 1 || h < 1 || w > 128 || h > 128 || (long) w * h > 4096) return;
        if (u0 < p.uMin() || u0 > p.uMax() || v0 < p.vMin() || v0 > p.vMax()) return;
        if (!mayModify(player, aimed)) {
            say(player, "Only the owner of this screen can do that.");
            return;
        }
        UUID owner = aimed.owner();
        String name = aimed.name();
        boolean off = aimed.isForcedOff();
        // the whole rectangle must really be panels of this one screen
        List<BlockPos> old = new ArrayList<>();
        for (int i = 0; i < w; i++) {
            for (int j = 0; j < h; j++) {
                BlockPos cell = pos.relative(right, p.uMin() - u0 + i).relative(up, p.vMin() - v0 + j);
                if (!level.isLoaded(cell) || !isPanel(level, cell, facing)
                        || !(level.getBlockEntity(cell) instanceof ScreenBlockEntity be)
                        || !Objects.equals(be.owner(), owner) || !be.name().equals(name)) {
                    say(player, "This screen is not a plain rectangle any more. Open its menu again.");
                    return;
                }
                old.add(cell);
            }
        }

        if (owner == null) { // an old screen nobody owns yet: it becomes yours first, so the panels stay one screen
            for (BlockPos cell : old) {
                if (level.getBlockEntity(cell) instanceof ScreenBlockEntity be) be.setOwner(player.getUUID(), player.getGameProfile().getName());
            }
            owner = player.getUUID();
        }

        if (remove) {
            for (BlockPos cell : old) {
                if (!level.mayInteract(player, cell)) {
                    say(player, "This area is protected.");
                    return;
                }
            }
            for (BlockPos cell : old) level.destroyBlock(cell, false);
            if (!free(player)) give(player, old.size());
            ScreenGroups.invalidate();
            say(player, "Screen removed" + (free(player) ? "." : ": " + old.size() + " screens returned to you."));
            return;
        }

        int nw = p.newW(), nh = p.newH();
        if (nw < 1 || nh < 1 || nw > MAX_SIDE || nh > MAX_SIDE || nw * nh > MAX_CELLS) {
            say(player, "Size must be between 1 and " + MAX_SIDE + " (at most " + MAX_CELLS + " panels).");
            return;
        }
        if (nw == w && nh == h) return;
        // anchor (0..3): bit 0 = keep the RIGHT side instead of the left, bit 1 = keep the TOP instead of the bottom
        int anchor = Math.max(0, Math.min(3, p.facing()));
        int nuMin = (anchor & 1) == 0 ? p.uMin() : p.uMax() - nw + 1;
        int nuMax = nuMin + nw - 1;
        int nvMin = (anchor & 2) == 0 ? p.vMin() : p.vMax() - nh + 1;
        int nvMax = nvMin + nh - 1;
        List<BlockPos> drop = new ArrayList<>();
        List<BlockPos> add = new ArrayList<>();
        for (int u = Math.min(p.uMin(), nuMin); u <= Math.max(p.uMax(), nuMax); u++) {
            for (int v = Math.min(p.vMin(), nvMin); v <= Math.max(p.vMax(), nvMax); v++) {
                boolean inOld = u >= p.uMin() && u <= p.uMax() && v >= p.vMin() && v <= p.vMax();
                boolean inNew = u >= nuMin && u <= nuMax && v >= nvMin && v <= nvMax;
                BlockPos cell = pos.relative(right, u - u0).relative(up, v - v0);
                if (inOld && !inNew) {
                    if (!level.mayInteract(player, cell)) {
                        say(player, "This area is protected.");
                        return;
                    }
                    drop.add(cell);
                }
                if (!inOld && inNew) {
                    if (!canPlaceAt(level, player, cell, facing)) {
                        say(player, "Something is in the way at " + cell.getX() + " " + cell.getY() + " " + cell.getZ() + ".");
                        return;
                    }
                    add.add(cell);
                }
            }
        }
        if (!free(player) && countItems(player) + drop.size() < add.size()) {
            say(player, "You need " + add.size() + " more screens, you have " + (countItems(player) + drop.size()) + ".");
            return;
        }
        for (BlockPos cell : drop) level.destroyBlock(cell, false);
        if (!free(player)) {
            give(player, drop.size());
            take(player, add.size());
        }
        for (BlockPos cell : add) placePanel(level, player, cell, facing, name, off);
        if (level.getBlockEntity(pos) instanceof ScreenBlockEntity) {
            // keep the owner of the new panels the same as the original owner
            if (owner != null) {
                for (BlockPos cell : add) {
                    if (level.getBlockEntity(cell) instanceof ScreenBlockEntity be) be.setOwner(owner, aimed.ownerName());
                }
            }
        }
        if (!add.isEmpty()) placedSound(level, add.get(0));
        ScreenGroups.invalidate();
        say(player, "Screen is now " + nw + " x " + nh + ".");
    }
}
