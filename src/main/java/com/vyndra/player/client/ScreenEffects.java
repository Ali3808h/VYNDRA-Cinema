package com.vyndra.player.client;

import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.core.particles.BlockParticleOption;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.sounds.SoundEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

import java.util.HashMap;
import java.util.Map;

/** Sounds, particles and the old-TV "collapse to a line" animation when a screen switches on/off or breaks. */
public final class ScreenEffects {
    private static final long OFF_MS = 450;
    static final long ON_MS = 400;
    /** key -> {isOn (1/0), time of the last change (0 = no animation)} */
    private static final Map<String, long[]> STATE = new HashMap<>();

    private ScreenEffects() {}

    private static SoundEvent se(Object o) {
        return o instanceof Holder<?> h ? (SoundEvent) h.value() : (SoundEvent) o;
    }

    private static void sound(Level level, double x, double y, double z, Object event, float vol, float pitch) {
        level.playLocalSound(x, y, z, se(event), SoundSource.BLOCKS, vol, pitch, false);
    }

    /** Called by the top-left panel of a screen every frame; plays the effects when the power state changes. */
    static void track(String key, boolean on, Level level, double x, double y, double z) {
        long[] s = STATE.get(key);
        if (s == null) {
            if (STATE.size() > 300) STATE.clear();
            STATE.put(key, new long[] {on ? 1 : 0, 0});
            return;
        }
        if ((s[0] == 1) == on) return;
        s[0] = on ? 1 : 0;
        s[1] = System.currentTimeMillis();
        RandomSource r = level.random;
        if (on) {
            sound(level, x, y, z, SoundEvents.BEACON_ACTIVATE, 0.5f, 2.0f);
            sound(level, x, y, z, SoundEvents.UI_BUTTON_CLICK, 0.6f, 0.7f);
            for (int i = 0; i < 4; i++) {
                level.addParticle(ParticleTypes.ELECTRIC_SPARK, x, y, z, r.nextGaussian() * 0.05, r.nextGaussian() * 0.05, r.nextGaussian() * 0.05);
            }
        } else {
            sound(level, x, y, z, SoundEvents.BEACON_DEACTIVATE, 0.5f, 2.0f);
            sound(level, x, y, z, SoundEvents.FIRE_EXTINGUISH, 0.2f, 2.0f);
            for (int i = 0; i < 3; i++) {
                level.addParticle(ParticleTypes.SMOKE, x, y, z, 0, 0.02, 0);
            }
        }
    }

    /** Milliseconds since this screen was switched on (a big number when it has been on for a long time or never changed). */
    static long onSince(String key) {
        long[] s = STATE.get(key);
        if (s == null || s[0] != 1 || s[1] == 0) return Long.MAX_VALUE / 4;
        return System.currentTimeMillis() - s[1];
    }

    /** {width, height} multipliers (0..1) of the picture while the on/off animation runs, or null when there is none. */
    static float[] animation(String key) {
        long[] s = STATE.get(key);
        if (s == null || s[1] == 0) return null;
        boolean on = s[0] == 1;
        long age = System.currentTimeMillis() - s[1];
        long dur = on ? ON_MS : OFF_MS;
        if (age >= dur) return null;
        float t = age / (float) dur;
        float open = on ? t : 1f - t; // 1 = fully open, 0 = closed
        float w, h;
        if (open > 0.4f) {
            w = 1f;
            h = 0.02f + 0.98f * ((open - 0.4f) / 0.6f);
        } else {
            h = 0.02f;
            w = open / 0.4f;
        }
        return new float[] {Math.max(0.001f, w), Math.max(0.001f, h)};
    }

    /** A screen panel was broken by a player: glass, sparks, smoke. */
    public static void broken(Level level, BlockPos pos, BlockState state) {
        Direction f = state.hasProperty(com.vyndra.player.block.ScreenBlock.FACING)
                ? state.getValue(com.vyndra.player.block.ScreenBlock.FACING) : Direction.NORTH;
        double x = pos.getX() + 0.5 - f.getStepX() * 0.35;
        double y = pos.getY() + 0.5 - f.getStepY() * 0.35;
        double z = pos.getZ() + 0.5 - f.getStepZ() * 0.35;
        sound(level, x, y, z, SoundEvents.GLASS_BREAK, 0.9f, 1.15f);
        sound(level, x, y, z, SoundEvents.FIRE_EXTINGUISH, 0.3f, 1.8f);
        RandomSource r = level.random;
        for (int i = 0; i < 12; i++) {
            level.addParticle(ParticleTypes.ELECTRIC_SPARK, x + r.nextGaussian() * 0.25, y + r.nextGaussian() * 0.25,
                    z + r.nextGaussian() * 0.25, r.nextGaussian() * 0.12, r.nextGaussian() * 0.12, r.nextGaussian() * 0.12);
        }
        for (int i = 0; i < 8; i++) {
            level.addParticle(new BlockParticleOption(ParticleTypes.BLOCK, Blocks.GLASS.defaultBlockState()),
                    x + r.nextGaussian() * 0.25, y + r.nextGaussian() * 0.25, z + r.nextGaussian() * 0.25,
                    r.nextGaussian() * 0.08, r.nextDouble() * 0.1, r.nextGaussian() * 0.08);
        }
        for (int i = 0; i < 3; i++) {
            level.addParticle(ParticleTypes.SMOKE, x, y, z, 0, 0.03, 0);
        }
    }

    /** A small click for remote keys. */
    static void click(float pitch) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level != null && mc.player != null) {
            sound(mc.level, mc.player.getX(), mc.player.getEyeY(), mc.player.getZ(), SoundEvents.UI_BUTTON_CLICK, 0.5f, pitch);
        }
    }
}
