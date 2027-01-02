package com.vyndra.player.client;

import com.mojang.logging.LogUtils;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundSource;
import net.neoforged.fml.ModList;
import org.lwjgl.openal.AL10;

import java.lang.reflect.Method;

/**
 * Optional link with the mod Sound Physics Remastered: the screen's sound gets the same echo and muffling through
 * walls as game sounds. Everything goes through reflection, so nothing of that mod is needed to build or run this one.
 */
final class SoundPhysicsBridge {
    private static final org.slf4j.Logger LOGGER = LogUtils.getLogger();
    private static final ResourceLocation SOUND = ResourceLocation.fromNamespaceAndPath("vyndra_player", "screen");
    private static Method process;
    private static boolean looked;

    private SoundPhysicsBridge() {}

    private static synchronized Method method() {
        if (looked) return process;
        looked = true;
        try {
            if (ModList.get().isLoaded("sound_physics_remastered")) {
                process = Class.forName("com.sonicether.soundphysics.SoundPhysics").getMethod("processSound",
                        int.class, double.class, double.class, double.class, SoundSource.class, ResourceLocation.class);
                LOGGER.info("VYNDRA audio: Sound Physics Remastered found, screen sound uses it");
            }
        } catch (Throwable error) {
            LOGGER.warn("VYNDRA audio: this Sound Physics version cannot be used", error);
            process = null;
        }
        return process;
    }

    /** Lets the physics mod shape one mono source that plays from (x, y, z) in the world. */
    static void apply(int source, double x, double y, double z) {
        Method m = method();
        if (m == null) return;
        try {
            // that mod skips sources placed relative to the listener, so give it the real place for a moment
            AL10.alSource3f(source, AL10.AL_POSITION, (float) x, (float) y, (float) z);
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_FALSE);
            m.invoke(null, source, x, y, z, SoundSource.BLOCKS, SOUND);
        } catch (Throwable error) {
            LOGGER.warn("VYNDRA audio: Sound Physics failed, it is switched off for this session", error);
            synchronized (SoundPhysicsBridge.class) {
                process = null;
            }
        } finally {
            AL10.alSourcei(source, AL10.AL_SOURCE_RELATIVE, AL10.AL_TRUE);
            AL10.alGetError();
        }
    }
}
