package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * S2C: ask this client to start playing a video (local file name or http(s) URL) on the screens.
 * offsetMs: start this far into the video (late joiners). shared: true when it is a "show to everyone" broadcast.
 */
public record PlayVideoPayload(String source, boolean loop, long offsetMs, boolean shared) implements CustomPacketPayload {
    public static final Type<PlayVideoPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "play_video"));

    public static final StreamCodec<RegistryFriendlyByteBuf, PlayVideoPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, PlayVideoPayload::source,
            ByteBufCodecs.BOOL, PlayVideoPayload::loop,
            ByteBufCodecs.VAR_LONG, PlayVideoPayload::offsetMs,
            ByteBufCodecs.BOOL, PlayVideoPayload::shared,
            PlayVideoPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
