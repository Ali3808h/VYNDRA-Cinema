package com.vyndra.player.block;

import java.util.function.BooleanSupplier;

/** Lets common code ask "is the on-screen menu open?" without referencing client classes. */
public final class ScreenUiHook {
    private static volatile BooleanSupplier open = () -> false;

    private ScreenUiHook() {}

    public static void set(BooleanSupplier supplier) {
        open = supplier;
    }

    public static boolean menuOpen() {
        return open.getAsBoolean();
    }
}
