package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** S2C: stop whatever this client is playing. */
public record StopVideoPayload() implements CustomPacketPayload {
    public static final StopVideoPayload INSTANCE = new StopVideoPayload();

    public static final Type<StopVideoPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "stop_video"));

    public static final StreamCodec<RegistryFriendlyByteBuf, StopVideoPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
