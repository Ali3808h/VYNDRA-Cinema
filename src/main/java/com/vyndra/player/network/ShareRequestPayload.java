package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: a player asks the server to show a link to everybody. The server checks permission and content. */
public record ShareRequestPayload(String source, boolean loop) implements CustomPacketPayload {
    public static final Type<ShareRequestPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "share_request"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ShareRequestPayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, ShareRequestPayload::source,
            ByteBufCodecs.BOOL, ShareRequestPayload::loop,
            ShareRequestPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
