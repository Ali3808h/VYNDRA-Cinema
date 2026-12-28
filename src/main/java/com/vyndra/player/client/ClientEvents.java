package com.vyndra.player.client;

import com.vyndra.player.VyndraPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(modid = VyndraPlayer.MOD_ID, value = Dist.CLIENT)
public final class ClientEvents {
    private ClientEvents() {}

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ScreenUi.close();
        ClientPlayback.stop();
        com.vyndra.player.block.ScreenGroups.clear();
        com.vyndra.player.block.ScreenRegistry.clear();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        ScreenWatch.tick(net.minecraft.client.Minecraft.getInstance());
    }

    /** Sneak + attack on a screen opens its settings instead of breaking it; breaking works normally when not sneaking. */
    @SubscribeEvent
    public static void onAttack(PlayerInteractEvent.LeftClickBlock event) {
        if (!event.getLevel().isClientSide()) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || event.getEntity() != mc.player) return;
        boolean fresh = ScreenWatch.attackReleased;
        if (fresh) ScreenWatch.attackReleased = false;
        if (RemotePointer.holding(mc.player) && mc.options.keyShift.isDown()
                && event.getLevel().getBlockState(event.getPos()).is(com.vyndra.player.block.ModRegistry.SCREEN.get())) {
            // remote in hand + Shift + attack: switch the screen on/off
            if (fresh) RemoteKeys.togglePower(event.getLevel(), event.getPos());
            event.setCanceled(true);
            return;
        }
        if (ScreenUi.attack(event.getLevel(), event.getPos(), mc.player.isShiftKeyDown(), fresh)) {
            event.setCanceled(true);
        }
    }
}
