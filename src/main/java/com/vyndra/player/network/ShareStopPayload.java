package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: a player asks the server to stop the shared video for everybody. */
public record ShareStopPayload() implements CustomPacketPayload {
    public static final ShareStopPayload INSTANCE = new ShareStopPayload();

    public static final Type<ShareStopPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "share_stop"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShareStopPayload> STREAM_CODEC =
            StreamCodec.unit(INSTANCE);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
