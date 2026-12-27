package com.vyndra.player.client;

import net.minecraft.client.Minecraft;

/** Tiny client-only entry point so the common block class does not reference client screens directly. */
public final class ClientGui {
    private ClientGui() {}

    public static void openScreenControls() {
        Minecraft.getInstance().setScreen(new ScreenGui());
    }
}
