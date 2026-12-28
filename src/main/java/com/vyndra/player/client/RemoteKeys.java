package com.vyndra.player.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.vyndra.player.VyndraPlayer;
import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.block.ScreenAccess;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGroups;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.BlockHitResult;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import org.lwjgl.glfw.GLFW;

/**
 * Remote control keys (they appear in Options > Controls > VYNDRA Cinema and can be changed).
 * They work while holding the remote and aiming at one of your screens (or the last one you aimed at).
 * Shift + 1..9 selects a channel.
 */
@EventBusSubscriber(modid = VyndraPlayer.MOD_ID, value = Dist.CLIENT)
public final class RemoteKeys {
    private static final String CAT = "key.categories.vyndra_player";

    private static KeyMapping key(String id, int code) {
        return new KeyMapping("key.vyndra_player." + id, InputConstants.Type.KEYSYM, code, CAT);
    }

    static final KeyMapping PLAY = key("play_pause", GLFW.GLFW_KEY_P);
    static final KeyMapping STOP = key("stop", GLFW.GLFW_KEY_O);
    static final KeyMapping VOL_UP = key("volume_up", GLFW.GLFW_KEY_RIGHT_BRACKET);
    static final KeyMapping VOL_DOWN = key("volume_down", GLFW.GLFW_KEY_LEFT_BRACKET);
    static final KeyMapping MUTE = key("mute", GLFW.GLFW_KEY_M);
    static final KeyMapping LOOP = key("loop", GLFW.GLFW_KEY_K);
    static final KeyMapping NEXT = key("next_channel", GLFW.GLFW_KEY_PERIOD);
    static final KeyMapping PREV = key("prev_channel", GLFW.GLFW_KEY_COMMA);
    static final KeyMapping POWER = key("power", GLFW.GLFW_KEY_R);
    private static final KeyMapping[] ALL = {PLAY, STOP, VOL_UP, VOL_DOWN, MUTE, LOOP, NEXT, PREV, POWER};

    private static BlockPos last;

    private RemoteKeys() {}

    @SubscribeEvent
    public static void register(RegisterKeyMappingsEvent event) {
        for (KeyMapping k : ALL) event.register(k);
    }

    @SubscribeEvent
    public static void onTick(ClientTickEvent.Pre event) {
        Minecraft mc = Minecraft.getInstance();
        boolean active = mc.player != null && mc.level != null && mc.screen == null && RemotePointer.holding(mc.player);
        // Shift + number: channel. Taken before the game turns the number into a hotbar slot change.
        if (active && mc.options.keyShift.isDown()) {
            for (int i = 0; i < 9; i++) {
                while (mc.options.keyHotbarSlots[i].consumeClick()) {
                    int channel = i + 1;
                    if (target(mc) != null) {
                        ScreenEffects.click(1.4f);
                        Channels.play(channel);
                    }
                }
            }
        }
        for (KeyMapping k : ALL) {
            while (k.consumeClick()) {
                if (active) act(mc, k);
            }
        }
    }

    private static void act(Minecraft mc, KeyMapping k) {
        BlockPos t = target(mc);
        if (t == null) return;
        ScreenEffects.click(1.2f);
        if (k == PLAY) {
            if (ClientPlayback.isPaused()) ClientPlayback.resume();
            else if (ClientPlayback.canPause()) ClientPlayback.pause();
            else if (Channels.current > 0) Channels.play(Channels.current);
            else ClientAccess.toast("Nothing is playing. Shift + 1..9 picks a channel.");
        } else if (k == STOP) {
            ClientPlayback.stop();
        } else if (k == VOL_UP || k == VOL_DOWN) {
            float v = Math.round(ScreenContent.volume() * 10) / 10f + (k == VOL_UP ? 0.1f : -0.1f);
            ScreenContent.setVolume(v);
            ScreenContent.setMuted(false);
            ClientAccess.toast("Volume " + Math.round(ScreenContent.volume() * 100) + "%");
        } else if (k == MUTE) {
            ScreenContent.setMuted(!ScreenContent.muted());
            ClientAccess.toast(ScreenContent.muted() ? "Muted" : "Sound on");
        } else if (k == LOOP) {
            ScreenGui.lastLoop = !ScreenGui.lastLoop;
            ClientAccess.toast(ScreenGui.lastLoop ? "Loop: ON (next play)" : "Loop: OFF (next play)");
        } else if (k == NEXT) {
            Channels.step(1);
        } else if (k == PREV) {
            Channels.step(-1);
        } else if (k == POWER) {
            togglePower(mc.level, t);
        }
    }

    /** The screen to control: the one the remote points at, otherwise the last one (if it is still close and yours). */
    private static BlockPos target(Minecraft mc) {
        Level level = mc.level;
        BlockHitResult h = RemotePointer.current();
        if (h != null && level.getBlockEntity(h.getBlockPos()) instanceof ScreenBlockEntity be) {
            if (!ClientAccess.canControl(be)) {
                ClientAccess.denied(be);
                return null;
            }
            last = h.getBlockPos();
            return last;
        }
        if (last != null && level.getBlockState(last).is(ModRegistry.SCREEN.get())
                && level.getBlockEntity(last) instanceof ScreenBlockEntity be && ClientAccess.canControl(be)
                && mc.player.distanceToSqr(last.getX() + 0.5, last.getY() + 0.5, last.getZ() + 0.5) < 96.0 * 96.0) {
            return last;
        }
        if (ClientAccess.toastGap()) ClientAccess.toast("Point the remote at one of your screens first.");
        return null;
    }

    static void togglePower(Level level, BlockPos pos) {
        var state = level.getBlockState(pos);
        if (!state.is(ModRegistry.SCREEN.get())) return;
        ScreenGroups.Rect r = ScreenGroups.rectFor(level, pos, state.getValue(com.vyndra.player.block.ScreenBlock.FACING));
        ScreenBlockEntity be = ClientAccess.entity(level, pos);
        if (be != null && !ClientAccess.canControl(be)) {
            ClientAccess.denied(be);
            return;
        }
        ClientAccess.send(ScreenAccess.ACTION_POWER, "", pos, r);
    }
}
