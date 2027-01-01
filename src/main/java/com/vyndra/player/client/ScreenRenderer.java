package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGroups;
import com.vyndra.player.block.ScreenGeometry;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderer;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;

/**
 * Every panel draws only its own cell of the shared picture, so merged screens of any shape
 * (rectangles, L shapes, with holes) work without a "master" block.
 */
public class ScreenRenderer implements BlockEntityRenderer<ScreenBlockEntity> {
    /** The front face sits 2/16 from the wall: 0.5 - 0.125 = 0.375 away from the block centre, plus a tiny lift. */
    static final float FRONT_OFFSET = 0.375f - 0.002f;

    /**
     * Far away the depth buffer cannot tell the picture from the panel behind it (black speckles), so every layer is
     * lifted further from the panel the farther the camera is. 1 = close up.
     */
    static float depthScale = 1f;

    static float frontOffset() {
        return 0.375f - 0.002f * depthScale;
    }

    public ScreenRenderer(BlockEntityRendererProvider.Context context) {}

    @Override
    public int getViewDistance() {
        return 192;
    }

    @Override
    public void render(ScreenBlockEntity be, float partialTick, PoseStack poseStack,
                       MultiBufferSource buffers, int packedLight, int packedOverlay) {
        Level level = be.getLevel();
        if (level == null) return;
        if (be.isRemoved() || !be.getBlockState().is(com.vyndra.player.block.ModRegistry.SCREEN.get())) return;
        com.vyndra.player.block.ScreenRegistry.add(be.getBlockPos());
        RemotePointer.update(level, partialTick);
        net.minecraft.world.phys.Vec3 camPos = net.minecraft.client.Minecraft.getInstance().gameRenderer.getMainCamera().getPosition();
        double camDist = camPos.distanceTo(net.minecraft.world.phys.Vec3.atCenterOf(be.getBlockPos()));
        depthScale = (float) Math.max(1.0, Math.min(40.0, (camDist / 16.0) * (camDist / 16.0)));
        if (be.powerChanged()) ScreenGroups.invalidate();
        Direction facing = be.facing();
        ScreenGroups.Rect rect = ScreenGroups.rectFor(level, be.getBlockPos(), facing);
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        BlockPos bp = be.getBlockPos();
        String key = facing.ordinal() + ":" + ScreenGeometry.coord(bp, facing) + ":" + rect.uMin + ":" + rect.uMax
                + ":" + rect.vMin + ":" + rect.vMax;
        if (ScreenGeometry.coord(bp, right) == rect.uMin && ScreenGeometry.coord(bp, up) == rect.vMax) {
            // top-left panel: plays the switch-on/off effects once for the whole screen, at its centre
            double cu = (rect.width() - 1) / 2.0, cv = (rect.height() - 1) / 2.0;
            ScreenEffects.track(key, rect.powered, level,
                    bp.getX() + 0.5 + right.getStepX() * cu - up.getStepX() * cv - facing.getStepX() * 0.3,
                    bp.getY() + 0.5 + right.getStepY() * cu - up.getStepY() * cv - facing.getStepY() * 0.3,
                    bp.getZ() + 0.5 + right.getStepZ() * cu - up.getStepZ() * cv - facing.getStepZ() * 0.3);
        }
        float[] anim = ScreenEffects.animation(key);
        if (!rect.powered && anim == null) return; // no power: screen is off (plain dark panel)
        if (rect.powered) {
            if (ScreenUi.isOpen() && ScreenUiRenderer.isMaster(be, facing, rect)) {
                ScreenUi.update(level, rect);
                if (ScreenUi.isOpen()) {
                    // The controls write depth, so panels drawn after them could not paint their part of the video
                    // (black screen). Paint the whole picture under them first.
                    drawPicture(be, facing, rect, anim, poseStack, buffers, true);
                    ScreenUiRenderer.draw(be, facing, rect, poseStack, buffers);
                }
            }
            if (RemotePointer.isAt(be.getBlockPos()) && ClientAccess.canControl(be)) {
                RemotePointer.drawDot(be, facing, poseStack, buffers); // the remote's red dot is its pointer, also over menus
            }
            if (anim == null && ScreenUi.suitable(rect) && ScreenUiRenderer.isTopLeft(be, facing, rect)) {
                long since = ScreenEffects.onSince(key);
                long age = since - ScreenEffects.ON_MS;
                if (age >= 0 && age < HomeRenderer.LOGO_MS) {
                    HomeRenderer.boot(be, facing, rect, poseStack, buffers, age);
                } else if (!ScreenUi.isOpen() && ScreenContent.mode() == ScreenContent.Mode.IDLE) {
                    double[] aim = ScreenUi.aimedCanvas(level, be.getBlockPos(), facing, rect);
                    double hx = aim == null ? -1 : aim[0], hy = aim == null ? -1 : aim[1];
                    if (YouTubeScreen.viewOpen()) {
                        YouTubeScreen.draw(be, facing, rect, poseStack, buffers, hx, hy);
                    } else {
                        HomeRenderer.home(be, facing, rect, poseStack, buffers, hx, hy);
                    }
                }
            }
        }
        drawPicture(be, facing, rect, anim, poseStack, buffers, false);
    }

    /** Draws this panel's cell of the picture, or (whole = true) the picture over the entire screen from this panel. */
    private static void drawPicture(ScreenBlockEntity be, Direction facing, ScreenGroups.Rect rect, float[] anim,
                                    PoseStack poseStack, MultiBufferSource buffers, boolean whole) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        net.minecraft.resources.ResourceLocation picture = ScreenContent.current();
        if (picture == null) return;
        // what you play yourself shows only on screens you may control; a server broadcast shows on all of them
        if (!ClientPlayback.isShared() && !ClientAccess.canControl(be)) return;

        int groupW = rect.width();
        int groupH = rect.height();
        int u = ScreenGeometry.coord(be.getBlockPos(), right);
        int v = ScreenGeometry.coord(be.getBlockPos(), up);

        // this cell, as fractions of the whole screen (x from the left, y from the top)
        float su0 = whole ? 0f : (u - rect.uMin) / (float) groupW;
        float su1 = whole ? 1f : (u - rect.uMin + 1) / (float) groupW;
        float sy0 = whole ? 0f : (rect.vMax - v) / (float) groupH;
        float sy1 = whole ? 1f : (rect.vMax - v + 1) / (float) groupH;

        // fit the picture inside the whole screen without stretching (black bars stay the panel itself)
        float screenAspect = groupW / (float) groupH;
        float videoAspect = ScreenContent.aspect();
        float fx0 = 0, fx1 = 1, fy0 = 0, fy1 = 1;
        if (ScreenContent.fill()) {
            // keep full rectangle
        } else if (screenAspect > videoAspect) {
            float w = videoAspect / screenAspect;
            fx0 = (1 - w) / 2;
            fx1 = 1 - fx0;
        } else {
            float h = screenAspect / videoAspect;
            fy0 = (1 - h) / 2;
            fy1 = 1 - fy0;
        }

        if (anim != null) { // old-TV collapse / expand
            fx0 = 0.5f + (fx0 - 0.5f) * anim[0];
            fx1 = 0.5f + (fx1 - 0.5f) * anim[0];
            fy0 = 0.5f + (fy0 - 0.5f) * anim[1];
            fy1 = 0.5f + (fy1 - 0.5f) * anim[1];
        }

        float ix0 = Math.max(su0, fx0), ix1 = Math.min(su1, fx1);
        float iy0 = Math.max(sy0, fy0), iy1 = Math.min(sy1, fy1);
        if (ix1 <= ix0 || iy1 <= iy0) return;

        float tu0 = (ix0 - fx0) / (fx1 - fx0), tu1 = (ix1 - fx0) / (fx1 - fx0);
        float tv0 = (iy0 - fy0) / (fy1 - fy0), tv1 = (iy1 - fy0) / (fy1 - fy0);

        // position inside this block, along the right axis (a) and the up axis (b), each in [-0.5, 0.5]
        float a0 = (rect.uMin - u) - 0.5f + ix0 * groupW;
        float a1 = (rect.uMin - u) - 0.5f + ix1 * groupW;
        float bTop = (rect.vMax - v) + 0.5f - iy0 * groupH;
        float bBottom = (rect.vMax - v) + 0.5f - iy1 * groupH;

        // centre of the front plane: the panel hugs the opposite wall, so the front face is 0.375 behind the
        // block centre measured along the facing direction (minus a tiny lift to avoid z-fighting)
        float front = frontOffset();
        float cx = 0.5f - facing.getStepX() * front;
        float cy = 0.5f - facing.getStepY() * front;
        float cz = 0.5f - facing.getStepZ() * front;

        VertexConsumer buffer = buffers.getBuffer(RenderType.text(picture));
        PoseStack.Pose pose = poseStack.last();
        int light = LightTexture.FULL_BRIGHT;
        int shade = anim != null ? 255 : Math.round(255f * ScreenContent.brightness());

        // counter-clockwise as seen from the front: bottom-left, bottom-right, top-right, top-left
        vertex(buffer, pose, cx, cy, cz, right, up, a0, bBottom, tu0, tv1, light, shade);
        vertex(buffer, pose, cx, cy, cz, right, up, a1, bBottom, tu1, tv1, light, shade);
        vertex(buffer, pose, cx, cy, cz, right, up, a1, bTop, tu1, tv0, light, shade);
        vertex(buffer, pose, cx, cy, cz, right, up, a0, bTop, tu0, tv0, light, shade);
    }

    private static void vertex(VertexConsumer buffer, PoseStack.Pose pose, float cx, float cy, float cz,
                               Direction right, Direction up, float a, float b,
                               float tu, float tv, int light, int shade) {
        float x = cx + right.getStepX() * a + up.getStepX() * b;
        float y = cy + right.getStepY() * a + up.getStepY() * b;
        float z = cz + right.getStepZ() * a + up.getStepZ() * b;
        buffer.addVertex(pose, x, y, z).setColor(shade, shade, shade, 255).setUv(tu, tv).setLight(light);
    }
}
