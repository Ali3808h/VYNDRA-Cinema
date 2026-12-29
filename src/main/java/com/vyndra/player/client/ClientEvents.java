package com.vyndra.player.client;

import com.vyndra.player.VyndraPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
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
        // The key press itself is handled in onAttackKey; this is only the safety net for held-down attacks.
        if (RemotePointer.holding(mc.player) && mc.options.keyShift.isDown()
                && event.getLevel().getBlockState(event.getPos()).is(com.vyndra.player.block.ModRegistry.SCREEN.get())) {
            event.setCanceled(true);
            return;
        }
        if (ScreenUi.attack(event.getLevel(), event.getPos(), mc.options.keyShift.isDown(), false)) {
            event.setCanceled(true);
        }
    }

    /**
     * The attack key (break / tap). Runs BEFORE the game starts breaking: with the menu open (or Shift held) a tap on a
     * screen presses its button / opens the menu and never breaks it. With the remote + Shift it switches the screen on/off.
     */
    @SubscribeEvent
    public static void onAttackKey(InputEvent.InteractionKeyMappingTriggered event) {
        if (!event.isAttack()) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        boolean remote = RemotePointer.holding(mc.player);
        net.minecraft.world.phys.HitResult hr = remote && RemotePointer.current() != null ? RemotePointer.current() : mc.hitResult;
        if (!(hr instanceof net.minecraft.world.phys.BlockHitResult bhr) || hr.getType() != net.minecraft.world.phys.HitResult.Type.BLOCK) return;
        net.minecraft.world.level.block.state.BlockState state = mc.level.getBlockState(bhr.getBlockPos());
        if (!state.is(com.vyndra.player.block.ModRegistry.SCREEN.get())) return;
        boolean sneaking = mc.options.keyShift.isDown();
        boolean used;
        if (remote && sneaking) {
            RemoteKeys.togglePower(mc.level, bhr.getBlockPos());
            used = true;
        } else {
            used = ScreenUi.attackKey(mc.level, bhr.getBlockPos(), state, bhr, sneaking);
        }
        if (used) {
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }
}
