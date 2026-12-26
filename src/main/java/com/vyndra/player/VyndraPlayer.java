package com.vyndra.player;

import com.vyndra.player.command.VyndraCommands;
import com.vyndra.player.network.VyndraNetwork;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

@Mod(VyndraPlayer.MOD_ID)
public final class VyndraPlayer {
    public static final String MOD_ID = "vyndra_player";

    public VyndraPlayer(IEventBus modEventBus) {
        modEventBus.addListener(VyndraNetwork::registerPayloads);
        NeoForge.EVENT_BUS.addListener(VyndraCommands::registerCommands);
    }
}
