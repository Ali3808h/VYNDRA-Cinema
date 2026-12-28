package com.vyndra.player.client;

import net.minecraft.client.Minecraft;

/** Tiny client-only entry point so the common block class does not reference client screens directly. */
public final class ClientGui {
    private ClientGui() {}

    public static void openScreenControls() {
        Minecraft.getInstance().setScreen(new ScreenGui());
    }

    public static void screenUse(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos,
                                 net.minecraft.world.level.block.state.BlockState state,
                                 net.minecraft.world.phys.BlockHitResult hit) {
        if (ScreenUi.isOpen()) ScreenUi.use(level, pos, state, hit, false);
        else ScreenUi.hint();
    }

    public static void remoteUse(net.minecraft.world.level.Level level) {
        RemotePointer.click(level);
    }
}
