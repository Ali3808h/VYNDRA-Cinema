package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.block.ScreenBlock;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGeometry;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/** The VYNDRA Remote: aims at a screen from far away (red dot) and presses its on-screen buttons. */
final class RemotePointer {
    static final double RANGE = 64.0;

    private static BlockHitResult hit;
    private static long frameKey = Long.MIN_VALUE;

    private RemotePointer() {}

    static boolean holding(Player player) {
        return player != null && (player.getMainHandItem().is(ModRegistry.REMOTE.get())
                || player.getOffhandItem().is(ModRegistry.REMOTE.get()));
    }

    static BlockHitResult current() {
        return hit;
    }

    static boolean isAt(BlockPos pos) {
        return hit != null && hit.getBlockPos().equals(pos);
    }

    /** Ray from the camera; only a screen's front face counts, and only if nothing else is in the way. */
    private static BlockHitResult compute(Level level, Player player) {
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        Vec3 from = camera.getPosition();
        Vector3f look = camera.getLookVector();
        Vec3 to = from.add(look.x() * RANGE, look.y() * RANGE, look.z() * RANGE);
        BlockHitResult result = level.clip(new ClipContext(from, to, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
        if (result.getType() != HitResult.Type.BLOCK) return null;
        BlockState state = level.getBlockState(result.getBlockPos());
        if (!state.is(ModRegistry.SCREEN.get())) return null;
        if (state.getValue(ScreenBlock.FACING) != result.getDirection()) return null;
        return result;
    }

    /** Called by the panels while rendering; works out the aim once per frame. */
    static void update(Level level, float partialTick) {
        Player player = Minecraft.getInstance().player;
        if (!holding(player)) {
            hit = null;
            return;
        }
        long key = level.getGameTime() * 1_000_003L + Float.floatToIntBits(partialTick);
        if (key == frameKey) return;
        frameKey = key;
        hit = compute(level, player);
    }

    static void click(Level level) {
        Player player = Minecraft.getInstance().player;
        if (!holding(player)) return;
        BlockHitResult result = compute(level, player);
        if (result == null) return;
        ScreenUi.use(level, result.getBlockPos(), level.getBlockState(result.getBlockPos()), result, true);
    }

    /** Red dot (white rim) on the picture where the remote points. */
    static void drawDot(ScreenBlockEntity be, Direction facing, PoseStack poseStack, MultiBufferSource buffers) {
        BlockHitResult r = hit;
        if (r == null) return;
        Camera camera = Minecraft.getInstance().gameRenderer.getMainCamera();
        double dist = camera.getPosition().distanceTo(r.getLocation());
        float half = (float) Math.max(0.025, Math.min(0.25, dist * 0.004));
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        BlockPos pos = be.getBlockPos();
        float px = (float) (r.getLocation().x - pos.getX());
        float py = (float) (r.getLocation().y - pos.getY());
        float pz = (float) (r.getLocation().z - pos.getZ());
        VertexConsumer vc = buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE));
        PoseStack.Pose pose = poseStack.last();
        dot(vc, pose, px, py, pz, right, up, facing, half * 1.45f, 0xFFFFFFFF, 0.004f);
        dot(vc, pose, px, py, pz, right, up, facing, half, 0xFFE02020, 0.0055f);
    }

    private static void dot(VertexConsumer vc, PoseStack.Pose pose, float px, float py, float pz,
                            Direction right, Direction up, Direction n, float s, int argb, float lift) {
        lift *= ScreenRenderer.depthScale;
        int a = (argb >>> 24) & 0xFF, r = (argb >>> 16) & 0xFF, g = (argb >>> 8) & 0xFF, b = argb & 0xFF;
        float[][] c = {{-s, -s}, {s, -s}, {s, s}, {-s, s}}; // CCW seen from the front
        for (float[] k : c) {
            float x = px + right.getStepX() * k[0] + up.getStepX() * k[1] + n.getStepX() * lift;
            float y = py + right.getStepY() * k[0] + up.getStepY() * k[1] + n.getStepY() * lift;
            float z = pz + right.getStepZ() * k[0] + up.getStepZ() * k[1] + n.getStepZ() * lift;
            vc.addVertex(pose, x, y, z).setColor(r, g, b, a).setUv(0.5f, 0.5f).setLight(LightTexture.FULL_BRIGHT);
        }
    }
}
