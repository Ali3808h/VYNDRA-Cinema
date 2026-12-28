package com.vyndra.player.block;

import net.minecraft.core.BlockPos;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/** Client side: positions of the screen panels that are currently loaded (used to stop sound when no screen is left). */
public final class ScreenRegistry {
    private static final Set<BlockPos> POSITIONS = ConcurrentHashMap.newKeySet();

    private ScreenRegistry() {}

    public static void add(BlockPos pos) {
        POSITIONS.add(pos.immutable());
    }

    public static void remove(BlockPos pos) {
        POSITIONS.remove(pos);
    }

    public static Set<BlockPos> all() {
        return POSITIONS;
    }

    public static void clear() {
        POSITIONS.clear();
    }
}
