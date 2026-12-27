package com.vyndra.player.client;

import com.vyndra.player.VyndraPlayer;
import com.vyndra.player.block.ModRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = VyndraPlayer.MOD_ID, bus = EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModRegistry.SCREEN_BE.get(), ScreenRenderer::new);
        com.vyndra.player.block.ScreenUiHook.set(ScreenUi::isOpen);
    }
}
