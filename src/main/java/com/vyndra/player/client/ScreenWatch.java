package com.vyndra.player.client;

import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.block.ScreenBlock;
import com.vyndra.player.block.ScreenGroups;
import com.vyndra.player.block.ScreenRegistry;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

/**
 * Keeps playback honest: sound and picture stop when no powered screen is left nearby
 * (power cut, screen broken, player walked far away), and pause while the game itself is paused.
 */
final class ScreenWatch {
    private static final double RANGE = 160.0;
    private static int counter;
    private static boolean pausedByGame;
    /** true once the attack button has been let go since the last time it was used on a screen. */
    static boolean attackReleased = true;

    private ScreenWatch() {}

    private static String infoTitle = "";
    private static int infoCd;

    /** Shows "<screen name> - <owner>" when you look at (or point the remote at) a screen. */
    private static void info(Minecraft mc) {
        if (mc.player == null || mc.level == null || ++infoCd < 5) return;
        infoCd = 0;
        net.minecraft.world.phys.HitResult hr = RemotePointer.holding(mc.player) && RemotePointer.current() != null
                ? RemotePointer.current() : mc.hitResult;
        String title = "";
        if (hr instanceof net.minecraft.world.phys.BlockHitResult b && hr.getType() == net.minecraft.world.phys.HitResult.Type.BLOCK
                && mc.level.getBlockEntity(b.getBlockPos()) instanceof com.vyndra.player.block.ScreenBlockEntity be) {
            title = be.title() + (ClientAccess.canControl(be) ? "" : "  (not yours)");
        }
        if (!title.equals(infoTitle)) {
            infoTitle = title;
            if (!title.isEmpty() && !ScreenUi.isOpen()) ClientAccess.toast(title);
        }
    }

    /** True when at least one powered screen is close enough to play on. */
    static boolean powerNear(Minecraft mc) {
        Level level = mc.level;
        if (level == null || mc.player == null) return false;
        double limit = RANGE * RANGE;
        for (BlockPos pos : ScreenRegistry.all()) {
            if (mc.player.distanceToSqr(pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5) > limit) continue;
            BlockState state = level.getBlockState(pos);
            if (!state.is(ModRegistry.SCREEN.get())) {
                ScreenRegistry.remove(pos); // broken or replaced
                continue;
            }
            if (ScreenGroups.rectFor(level, pos, state.getValue(ScreenBlock.FACING)).powered) return true;
        }
        return false;
    }

    static void tick(Minecraft mc) {
        info(mc);
        ScreenUi.tick();
        if (ScreenContent.mode() != ScreenContent.Mode.IDLE && ScreenContent.spatial()) SoundSpot.update(mc);
        if (!mc.options.keyAttack.isDown()) attackReleased = true;
        // single-player pause screen: freeze the video and the sound too
        if (mc.isPaused()) {
            if (!pausedByGame && ClientPlayback.canPause() && !ClientPlayback.isPaused()) {
                ClientPlayback.pause();
                pausedByGame = true;
            }
        } else if (pausedByGame) {
            pausedByGame = false;
            if (!ScreenUi.isOpen()) ClientPlayback.resume();
        }

        if (++counter < 20) return;
        counter = 0;
        if (ScreenContent.mode() == ScreenContent.Mode.IDLE || ClientPlayback.isPaused() || ScreenUi.isOpen()) return;
        if (ClientPlayback.playingForMs() < 4000) return; // give a new playback time to start
        if (mc.level == null || mc.player == null) return;
        if (!powerNear(mc)) {
            ClientPlayback.stop();
            mc.player.displayClientMessage(Component.literal("[VYNDRA] No powered screen nearby - playback stopped."), true);
        }
    }
}
