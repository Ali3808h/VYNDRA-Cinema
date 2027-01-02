package com.vyndra.player.client;

import net.minecraft.client.Minecraft;

/** Tiny client-only entry point so the common block class does not reference client screens directly. */
public final class ClientGui {
    private ClientGui() {}

    private static long lastUse;

    public static void openScreenControls() {
        ScreenGui.showAllTabs();
        Minecraft.getInstance().setScreen(new ScreenGui());
    }

    /** Opens the menu on an app tab of the smart-TV home: YOUTUBE, VIDEOS, IMAGES or SETTINGS. */
    static void openScreenControls(String tab) {
        if ("YOUTUBE".equalsIgnoreCase(tab)) {
            Minecraft.getInstance().setScreen(new YouTubeGui());
            return;
        }
        ScreenGui.selectTab(tab);
        Minecraft.getInstance().setScreen(new ScreenGui());
    }

    public static void screenUse(net.minecraft.world.level.Level level, net.minecraft.core.BlockPos pos,
                                 net.minecraft.world.level.block.state.BlockState state,
                                 net.minecraft.world.phys.BlockHitResult hit) {
        long now = System.currentTimeMillis();
        boolean held = now - lastUse < 210L; // a held button repeats: do not flicker the controls
        lastUse = now;
        if (ScreenUi.showsPlayer(level, pos, state)) {
            if (!held) ScreenUi.use(level, pos, state, hit, true);
        } else if (ScreenUi.isOpen()) {
            ScreenUi.use(level, pos, state, hit, false);
        } else {
            ScreenUi.hint();
        }
    }

    public static void remoteUse(net.minecraft.world.level.Level level) {
        RemotePointer.click(level);
    }
}
