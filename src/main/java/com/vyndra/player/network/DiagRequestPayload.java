package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** Empty S2C packet: ask this specific client to run its local diagnostics. */
public record DiagRequestPayload() implements CustomPacketPayload {
    public static final DiagRequestPayload INSTANCE = new DiagRequestPayload();

    public static final Type<DiagRequestPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "diag_request")
    );

    public static final StreamCodec<RegistryFriendlyByteBuf, DiagRequestPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
