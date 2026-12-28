package com.vyndra.player.client;

import com.vyndra.player.block.ScreenAccess;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGroups;
import com.vyndra.player.network.ScreenActionPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.world.level.Level;
import net.neoforged.neoforge.network.PacketDistributor;

/** Client helpers: may I control this screen, tell the player, and send screen actions to the server. */
final class ClientAccess {
    private static long lastDeniedMs;
    private static long lastToastMs;

    /** The screen the settings menu belongs to (set whenever a menu opens or the remote is aimed). */
    static BlockPos targetPos;
    static int tuMin, tuMax, tvMin, tvMax;

    private ClientAccess() {}

    static boolean canControl(ScreenBlockEntity be) {
        Minecraft mc = Minecraft.getInstance();
        return mc.player != null && ScreenAccess.canControl(mc.player, be);
    }

    static ScreenBlockEntity entity(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof ScreenBlockEntity be ? be : null;
    }

    static void toast(String text) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[VYNDRA] " + text), true);
    }

    static void denied(ScreenBlockEntity be) {
        long now = System.currentTimeMillis();
        if (now - lastDeniedMs < 1200) return;
        lastDeniedMs = now;
        toast("This screen belongs to " + (be.ownerName().isEmpty() ? "someone else" : be.ownerName())
                + ". Ask them to use /vytrust add " + Minecraft.getInstance().player.getGameProfile().getName());
    }

    static void setTarget(BlockPos pos, ScreenGroups.Rect r) {
        targetPos = pos;
        tuMin = r.uMin;
        tuMax = r.uMax;
        tvMin = r.vMin;
        tvMax = r.vMax;
    }

    static void send(int action, String text, BlockPos pos, ScreenGroups.Rect r) {
        PacketDistributor.sendToServer(new ScreenActionPayload(pos, action, text, r.uMin, r.uMax, r.vMin, r.vMax));
    }

    static void sendTarget(int action, String text) {
        if (targetPos == null) {
            toast("Open the menu from a screen first.");
            return;
        }
        PacketDistributor.sendToServer(new ScreenActionPayload(targetPos, action, text, tuMin, tuMax, tvMin, tvMax));
    }

    /** Old screens without an owner become yours the first time you use them. */
    static void claimIfFree(Level level, BlockPos pos, ScreenGroups.Rect r) {
        ScreenBlockEntity be = entity(level, pos);
        if (be != null && be.owner() == null) send(ScreenAccess.ACTION_CLAIM, "", pos, r);
    }

    /** Only used by the remote keys: rate limited so a held key does not spam the server. */
    static boolean toastGap() {
        long now = System.currentTimeMillis();
        if (now - lastToastMs < 250) return false;
        lastToastMs = now;
        return true;
    }
}
