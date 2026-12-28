package com.vyndra.player.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Works out which rectangle each screen panel belongs to.
 *
 * Like a television made of connected blocks, a screen is always a full RECTANGLE. If the connected
 * panels form a T or L shape, the group is split greedily into rectangles (the biggest first), so a
 * stray column or an extra block never shrinks or distorts the main picture.
 *
 * The result is cached per panel and only recomputed when a panel is placed/removed (VERSION) or,
 * as a safety net for chunk loading, every few seconds (staggered by position, never all at once).
 */
public final class ScreenGroups {
    public static final class Rect {
        public final int uMin, uMax, vMin, vMax;
        /** True when at least one panel of this rectangle is powered (or power is not required). */
        public boolean powered = true;

        Rect(int uMin, int uMax, int vMin, int vMax) {
            this.uMin = uMin;
            this.uMax = uMax;
            this.vMin = vMin;
            this.vMax = vMax;
        }

        public int width() { return uMax - uMin + 1; }
        public int height() { return vMax - vMin + 1; }
    }

    private record Entry(Rect rect, int version, long time, Level level) {}

    private static final int MAX_COMPONENT = 4096;
    private static final int MAX_SIDE = 128;
    private static final AtomicInteger VERSION = new AtomicInteger();
    private static final Map<Long, Entry> CACHE = new HashMap<>();

    private ScreenGroups() {}

    /** Forget everything (leaving a world). */
    public static void clear() {
        VERSION.incrementAndGet();
        CACHE.clear();
    }

    /** Called whenever a screen panel is placed or removed. */
    public static void invalidate() {
        VERSION.incrementAndGet();
    }

    /** Render-thread only. */
    public static Rect rectFor(Level level, BlockPos pos, Direction facing) {
        long key = pos.asLong();
        long now = level.getGameTime();
        int version = VERSION.get();
        Entry entry = CACHE.get(key);
        if (entry != null && entry.level() == level && entry.version() == version
                && now - entry.time() < 100 + (key & 31)) {
            return entry.rect();
        }
        if (CACHE.size() > 20000) CACHE.clear(); // safety cap: stale entries of far-away screens
        compute(level, pos, facing, version, now);
        entry = CACHE.get(key);
        if (entry == null) {
            int u = ScreenGeometry.coord(pos, ScreenGeometry.right(facing));
            int v = ScreenGeometry.coord(pos, ScreenGeometry.up(facing));
            Rect single = new Rect(u, u, v, v);
            single.powered = ScreenBlock.panelOn(level, pos, level.getBlockState(pos));
            return single;
        }
        return entry.rect();
    }

    private static void compute(Level level, BlockPos start, Direction facing, int version, long now) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        Direction[] steps = {right, right.getOpposite(), up, up.getOpposite()};

        // 1) find the connected component (only panels with the same owner and the same name belong together)
        String groupKey = groupKey(level, start);
        Map<Long, BlockPos> members = new HashMap<>();
        ArrayDeque<BlockPos> queue = new ArrayDeque<>();
        members.put(start.asLong(), start);
        queue.add(start);
        while (!queue.isEmpty() && members.size() < MAX_COMPONENT) {
            BlockPos current = queue.poll();
            for (Direction step : steps) {
                BlockPos next = current.relative(step);
                long k = next.asLong();
                if (members.containsKey(k)) continue;
                BlockState other = level.getBlockState(next);
                if (!other.is(ModRegistry.SCREEN.get()) || other.getValue(ScreenBlock.FACING) != facing) continue;
                if (!groupKey(level, next).equals(groupKey)) continue;
                members.put(k, next);
                queue.add(next);
            }
        }

        int uMin = Integer.MAX_VALUE, uMax = Integer.MIN_VALUE, vMin = Integer.MAX_VALUE, vMax = Integer.MIN_VALUE;
        for (BlockPos p : members.values()) {
            int u = ScreenGeometry.coord(p, right);
            int v = ScreenGeometry.coord(p, up);
            if (u < uMin) uMin = u;
            if (u > uMax) uMax = u;
            if (v < vMin) vMin = v;
            if (v > vMax) vMax = v;
        }
        int w = uMax - uMin + 1;
        int h = vMax - vMin + 1;

        if (w > MAX_SIDE || h > MAX_SIDE) {
            // absurdly big or stringy: every panel is its own 1x1 screen rather than risking a huge grid
            for (BlockPos p : members.values()) {
                int u = ScreenGeometry.coord(p, right);
                int v = ScreenGeometry.coord(p, up);
                Rect one = new Rect(u, u, v, v);
                one.powered = ScreenBlock.panelOn(level, p, level.getBlockState(p));
                CACHE.put(p.asLong(), new Entry(one, version, now, level));
            }
            return;
        }

        // 2) grid of filled cells, row = v - vMin, column = u - uMin
        boolean[][] grid = new boolean[h][w];
        BlockPos[][] cellPos = new BlockPos[h][w];
        for (BlockPos p : members.values()) {
            int c = ScreenGeometry.coord(p, right) - uMin;
            int r = ScreenGeometry.coord(p, up) - vMin;
            grid[r][c] = true;
            cellPos[r][c] = p;
        }

        // 3) greedy partition into rectangles, biggest first (deterministic: every panel gets the same answer)
        int remaining = members.size();
        while (remaining > 0) {
            int[] best = largestRectangle(grid, h, w); // area, c0, c1, r0, r1
            if (best[0] <= 0) break;
            Rect rect = new Rect(uMin + best[1], uMin + best[2], vMin + best[3], vMin + best[4]);
            boolean anyPowered = false;
            for (int r = best[3]; r <= best[4]; r++) {
                for (int c = best[1]; c <= best[2]; c++) {
                    if (ScreenBlock.panelOn(level, cellPos[r][c], level.getBlockState(cellPos[r][c]))) anyPowered = true;
                }
            }
            rect.powered = anyPowered;
            for (int r = best[3]; r <= best[4]; r++) {
                for (int c = best[1]; c <= best[2]; c++) {
                    grid[r][c] = false;
                    CACHE.put(cellPos[r][c].asLong(), new Entry(rect, version, now, level));
                    remaining--;
                }
            }
        }
    }

    private static String groupKey(Level level, BlockPos pos) {
        if (level.getBlockEntity(pos) instanceof ScreenBlockEntity be) {
            return (be.owner() == null ? "-" : be.owner().toString()) + "|" + be.name();
        }
        return "-|";
    }

    /** Largest all-true rectangle (histogram method). Returns {area, colMin, colMax, rowMin, rowMax}. */
    private static int[] largestRectangle(boolean[][] grid, int h, int w) {
        int[] heights = new int[w];
        int[] best = {0, 0, 0, 0, 0};
        int[] stack = new int[w + 1];
        for (int r = 0; r < h; r++) {
            for (int c = 0; c < w; c++) heights[c] = grid[r][c] ? heights[c] + 1 : 0;
            int top = 0;
            for (int c = 0; c <= w; c++) {
                int current = (c == w) ? 0 : heights[c];
                while (top > 0 && heights[stack[top - 1]] >= current) {
                    int height = heights[stack[--top]];
                    int left = (top == 0) ? 0 : stack[top - 1] + 1;
                    int area = height * (c - left);
                    if (area > best[0]) {
                        best[0] = area;
                        best[1] = left;
                        best[2] = c - 1;
                        best[3] = r - height + 1;
                        best[4] = r;
                    }
                }
                if (c < w) stack[top++] = c;
            }
        }
        return best;
    }

    /** Unused helper kept for diagnostics: lists the rectangles of the group that contains pos. */
    static List<Rect> debugRects(Level level, BlockPos pos, Direction facing) {
        List<Rect> result = new ArrayList<>();
        result.add(rectFor(level, pos, facing));
        return result;
    }
}
