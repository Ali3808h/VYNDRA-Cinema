package com.vyndra.player.client;

import com.vyndra.player.VyndraPlayer;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.InputEvent;
import net.neoforged.neoforge.client.event.RegisterClientCommandsEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;

@EventBusSubscriber(modid = VyndraPlayer.MOD_ID, value = Dist.CLIENT)
public final class ClientEvents {
    private ClientEvents() {}

    /** True while the attack key is still held after a screen used the press (a held key must not repeat the action). */
    private static boolean consumedScreenAttack;

    /** /vyffmpeg status|install : check or (Windows) download FFmpeg. */
    @SubscribeEvent
    public static void onClientCommands(RegisterClientCommandsEvent event) {
        event.getDispatcher().register(
                net.minecraft.commands.Commands.literal("vyffmpeg")
                        .executes(ctx -> { FfmpegInstaller.status(); return 1; })
                        .then(net.minecraft.commands.Commands.literal("status")
                                .executes(ctx -> { FfmpegInstaller.status(); return 1; }))
                        .then(net.minecraft.commands.Commands.literal("install")
                                .executes(ctx -> { FfmpegInstaller.install(); return 1; })));
    }

    @SubscribeEvent
    public static void onLogout(ClientPlayerNetworkEvent.LoggingOut event) {
        ScreenUi.close();
        BuildMode.cancel(false);
        ClientPlayback.stop();
        com.vyndra.player.block.ScreenGroups.clear();
        com.vyndra.player.block.ScreenRegistry.clear();
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Post event) {
        ScreenWatch.tick(net.minecraft.client.Minecraft.getInstance());
        BuildMode.tick();
        if (!net.minecraft.client.Minecraft.getInstance().options.keyAttack.isDown()) consumedScreenAttack = false;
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
        if (event.isUseItem()) {
            onUseKey(event);
            return;
        }
        if (!event.isAttack()) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null) return;
        if (consumedScreenAttack) { // the key is still held from a press a screen already used
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
        if (BuildMode.isActive() && BuildMode.holdingScreens(mc.player)) { // attack cancels the corner selection
            BuildMode.cancel(true);
            event.setCanceled(true);
            event.setSwingHand(false);
            return;
        }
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
            consumedScreenAttack = true;
            event.setCanceled(true);
            event.setSwingHand(false);
        }
    }

    /** The remote's red dot is the pointer: hide the normal crosshair while the remote is aimed at a screen. */
    @SubscribeEvent
    public static void onCrosshair(net.neoforged.neoforge.client.event.RenderGuiLayerEvent.Pre event) {
        if (!event.getName().equals(net.neoforged.neoforge.client.gui.VanillaGuiLayers.CROSSHAIR)) return;
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player != null && RemotePointer.holding(mc.player) && RemotePointer.current() != null) {
            event.setCanceled(true);
        }
    }

    /** Use key with screens in hand: Shift + right-click sets the first corner, right-click then builds. */
    private static void onUseKey(InputEvent.InteractionKeyMappingTriggered event) {
        net.minecraft.client.Minecraft mc = net.minecraft.client.Minecraft.getInstance();
        if (mc.player == null || mc.level == null || mc.screen != null || !BuildMode.holdingScreens(mc.player)) return;
        boolean sneaking = mc.options.keyShift.isDown();
        net.minecraft.world.phys.HitResult hr = mc.hitResult;
        boolean onBlock = hr instanceof net.minecraft.world.phys.BlockHitResult && hr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK;
        if (sneaking && onBlock) {
            BuildMode.begin((net.minecraft.world.phys.BlockHitResult) hr, mc.level);
        } else if (BuildMode.isActive()) {
            BuildMode.confirm();
        } else {
            return; // normal placing of a single panel
        }
        event.setCanceled(true);
        event.setSwingHand(false);
    }

    @SubscribeEvent
    public static void onRenderLevel(net.neoforged.neoforge.client.event.RenderLevelStageEvent event) {
        if (event.getStage() != net.neoforged.neoforge.client.event.RenderLevelStageEvent.Stage.AFTER_TRANSLUCENT_BLOCKS) return;
        BuildMode.render(event.getPoseStack(), event.getCamera().getPosition());
    }
}
