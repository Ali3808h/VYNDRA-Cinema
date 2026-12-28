package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** C2S: claim / rename / switch on-off a screen. pos = one panel of it, u/v = the screen rectangle as the client sees it. */
public record ScreenActionPayload(BlockPos pos, int action, String text, int uMin, int uMax, int vMin, int vMax)
        implements CustomPacketPayload {
    public static final Type<ScreenActionPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "screen_action"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ScreenActionPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeBlockPos(p.pos());
                buf.writeVarInt(p.action());
                buf.writeUtf(p.text(), 64);
                buf.writeInt(p.uMin());
                buf.writeInt(p.uMax());
                buf.writeInt(p.vMin());
                buf.writeInt(p.vMax());
            },
            buf -> new ScreenActionPayload(buf.readBlockPos(), buf.readVarInt(), buf.readUtf(64),
                    buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
