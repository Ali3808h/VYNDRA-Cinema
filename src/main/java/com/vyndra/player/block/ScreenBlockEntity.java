package com.vyndra.player.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;

/** Holds a cached description of the connected screen group this panel belongs to (client-side use). */
public class ScreenBlockEntity extends BlockEntity {
    private static final int MAX_GROUP_BLOCKS = 4096;
    private static final int REFRESH_TICKS = 10;

    private long stamp = Long.MIN_VALUE;
    private int uMin, uMax, vMin, vMax;

    public ScreenBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.SCREEN_BE.get(), pos, state);
    }

    public Direction facing() {
        return getBlockState().getValue(ScreenBlock.FACING);
    }

    /** Recomputes (at most every few ticks) the bounding rectangle of the connected group. */
    public void ensureGroup(Level level) {
        long now = level.getGameTime() / REFRESH_TICKS;
        if (stamp == now) return;
        stamp = now;

        Direction facing = facing();
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        Direction[] steps = {right, right.getOpposite(), up, up.getOpposite()};

        HashSet<Long> seen = new HashSet<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        BlockPos start = getBlockPos();
        seen.add(start.asLong());
        queue.add(start);

        uMin = uMax = ScreenGeometry.coord(start, right);
        vMin = vMax = ScreenGeometry.coord(start, up);

        while (!queue.isEmpty() && seen.size() < MAX_GROUP_BLOCKS) {
            BlockPos current = queue.poll();
            for (Direction step : steps) {
                BlockPos next = current.relative(step);
                if (!seen.add(next.asLong())) continue;
                BlockState other = level.getBlockState(next);
                if (!other.is(ModRegistry.SCREEN.get()) || other.getValue(ScreenBlock.FACING) != facing) continue;
                queue.add(next);
                int u = ScreenGeometry.coord(next, right);
                int v = ScreenGeometry.coord(next, up);
                if (u < uMin) uMin = u;
                if (u > uMax) uMax = u;
                if (v < vMin) vMin = v;
                if (v > vMax) vMax = v;
            }
        }
    }

    public int groupWidth() { return uMax - uMin + 1; }
    public int groupHeight() { return vMax - vMin + 1; }
    public int uMin() { return uMin; }
    public int vMax() { return vMax; }
}
