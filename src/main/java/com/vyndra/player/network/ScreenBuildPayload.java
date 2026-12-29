package com.vyndra.player.network;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/**
 * C2S: build a whole screen by two corners (BUILD), resize an existing screen (RESIZE) or remove it (REMOVE).
 * BUILD: pos = first corner, pos2 = second corner, facing = Direction.get3DDataValue.
 * RESIZE / REMOVE: pos = one panel of the screen, u/v = the screen rectangle as the client sees it, newW/newH = the new size.
 */
public record ScreenBuildPayload(int op, BlockPos pos, BlockPos pos2, int facing,
                                 int uMin, int uMax, int vMin, int vMax, int newW, int newH)
        implements CustomPacketPayload {
    public static final Type<ScreenBuildPayload> TYPE = new Type<>(
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "screen_build"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ScreenBuildPayload> STREAM_CODEC = StreamCodec.of(
            (buf, p) -> {
                buf.writeVarInt(p.op());
                buf.writeBlockPos(p.pos());
                buf.writeBlockPos(p.pos2());
                buf.writeVarInt(p.facing());
                buf.writeInt(p.uMin());
                buf.writeInt(p.uMax());
                buf.writeInt(p.vMin());
                buf.writeInt(p.vMax());
                buf.writeVarInt(p.newW());
                buf.writeVarInt(p.newH());
            },
            buf -> new ScreenBuildPayload(buf.readVarInt(), buf.readBlockPos(), buf.readBlockPos(), buf.readVarInt(),
                    buf.readInt(), buf.readInt(), buf.readInt(), buf.readInt(), buf.readVarInt(), buf.readVarInt()));

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
