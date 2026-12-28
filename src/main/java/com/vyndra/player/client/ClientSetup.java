package com.vyndra.player.client;

import com.vyndra.player.VyndraPlayer;
import com.vyndra.player.block.ModRegistry;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;

@EventBusSubscriber(modid = VyndraPlayer.MOD_ID, value = Dist.CLIENT)
public final class ClientSetup {
    private ClientSetup() {}

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerBlockEntityRenderer(ModRegistry.SCREEN_BE.get(), ScreenRenderer::new);
        com.vyndra.player.block.ScreenUiHook.set(ScreenUi::isOpen);
        com.vyndra.player.block.ScreenAccess.clientIsOp = () -> {
            net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
            return mc.player != null && mc.player.hasPermissions(com.vyndra.player.block.ScreenAccess.OP_LEVEL);
        };
    }
}
