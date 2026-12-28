package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** S2C: comma separated UUIDs of the owners who trust this player. */
public record TrustSyncPayload(String owners) implements CustomPacketPayload {
    public static final Type<TrustSyncPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "trust_sync"));

    public static final StreamCodec<RegistryFriendlyByteBuf, TrustSyncPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> buf.writeUtf(p.owners(), 32767),
            buf -> new TrustSyncPayload(buf.readUtf(32767)));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
