package com.vyndra.player;

import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.command.VyndraCommands;
import com.vyndra.player.network.VyndraNetwork;
import net.minecraft.world.item.CreativeModeTabs;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent;

@Mod(VyndraPlayer.MOD_ID)
public final class VyndraPlayer {
    public static final String MOD_ID = "vyndra_player";

    public VyndraPlayer(IEventBus modEventBus) {
        ModRegistry.register(modEventBus);
        modEventBus.addListener(VyndraNetwork::registerPayloads);
        modEventBus.addListener(VyndraPlayer::buildCreativeTabs);
        NeoForge.EVENT_BUS.addListener(VyndraCommands::registerCommands);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.network.SharedPlayback::onLogin);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.network.SharedPlayback::onServerStopping);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.block.Trust::onServerStarted);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.block.Trust::onServerStopping);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.block.Trust::onLogin);
        NeoForge.EVENT_BUS.addListener(com.vyndra.player.block.ScreenAccess::onBreak);
    }

    private static void buildCreativeTabs(BuildCreativeModeTabContentsEvent event) {
        if (event.getTabKey() == CreativeModeTabs.FUNCTIONAL_BLOCKS) {
            event.accept(ModRegistry.SCREEN_ITEM.get());
            event.accept(ModRegistry.REMOTE.get());
        }
    }
}
