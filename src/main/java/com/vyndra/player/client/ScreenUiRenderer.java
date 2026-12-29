package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vyndra.player.VyndraPlayer;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGeometry;
import com.vyndra.player.block.ScreenGroups;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/** Draws the touch menu over a screen. Only the top-left panel of the screen draws it (spanning the whole rectangle). */
final class ScreenUiRenderer {
    static final ResourceLocation WHITE =
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "textures/misc/white.png");

    private ScreenUiRenderer() {}

    /** True when this panel is the one that draws the menu for this screen. */
    static boolean isMaster(ScreenBlockEntity be, Direction facing, ScreenGroups.Rect rect) {
        if (!ScreenUi.matches(facing, be.getBlockPos(), rect)) return false;
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        return ScreenGeometry.coord(be.getBlockPos(), right) == rect.uMin
                && ScreenGeometry.coord(be.getBlockPos(), up) == rect.vMax;
    }

    /** True for the top-left panel of a screen (it draws the boot logo and the home screen over the whole rectangle). */
    static boolean isTopLeft(ScreenBlockEntity be, Direction facing, ScreenGroups.Rect rect) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        return ScreenGeometry.coord(be.getBlockPos(), right) == rect.uMin
                && ScreenGeometry.coord(be.getBlockPos(), up) == rect.vMax;
    }

    static void draw(ScreenBlockEntity be, Direction facing, ScreenGroups.Rect rect, PoseStack poseStack,
                     MultiBufferSource buffers) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        float ch = ScreenUi.CH;
        float cw = ScreenUi.canvasWidth(rect);
        float k = rect.height() / ch; // blocks per canvas unit

        // top-left corner of the whole screen, in this block's local coordinates
        float front = ScreenRenderer.FRONT_OFFSET;
        float ox = 0.5f - facing.getStepX() * front - right.getStepX() * 0.5f + up.getStepX() * 0.5f;
        float oy = 0.5f - facing.getStepY() * front - right.getStepY() * 0.5f + up.getStepY() * 0.5f;
        float oz = 0.5f - facing.getStepZ() * front - right.getStepZ() * 0.5f + up.getStepZ() * 0.5f;

        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(RenderType.text(WHITE));

        // dim the picture, then a title bar
        quad(vc, pose, ox, oy, oz, right, up, facing, k, 0, 0, cw, ch, 0xB0000000, 0.001f);
        quad(vc, pose, ox, oy, oz, right, up, facing, k, 0, 0, cw, 36, 0xCC1B1B2E, 0.0015f);

        double hx = ScreenUi.hoverX(), hy = ScreenUi.hoverY();
        for (ScreenUi.Btn b : ScreenUi.layout(cw)) {
            boolean clickable = b.action() != ScreenUi.Action.NONE;
            boolean hover = clickable && hx >= b.x() && hx <= b.x() + b.w() && hy >= b.y() && hy <= b.y() + b.h();
            int color = !clickable ? 0xCC20202A : hover ? 0xE05068C8 : 0xDD34344A;
            quad(vc, pose, ox, oy, oz, right, up, facing, k, b.x(), b.y(), b.w(), b.h(), color, 0.002f);
        }
        // pointer dot where the player is aiming
        if (hx >= 0 && hy >= 0) {
            quad(vc, pose, ox, oy, oz, right, up, facing, k, (float) hx - 1.5f, (float) hy - 1.5f, 3f, 3f, 0xFFFFFFFF, 0.0025f);
        }

        // text: x right, y down (like a sign), z toward the viewer
        Font font = Minecraft.getInstance().font;
        Matrix4f m = new Matrix4f(
                right.getStepX() * k, right.getStepY() * k, right.getStepZ() * k, 0f,
                -up.getStepX() * k, -up.getStepY() * k, -up.getStepZ() * k, 0f,
                facing.getStepX() * k, facing.getStepY() * k, facing.getStepZ() * k, 0f,
                ox + facing.getStepX() * 0.003f, oy + facing.getStepY() * 0.003f, oz + facing.getStepZ() * 0.003f, 1f);
        poseStack.pushPose();
        poseStack.mulPose(m);
        Matrix4f pm = poseStack.last().pose();
        text(font, be.title(), cw / 2f, 8f, 0xFFFFFFFF, pm, buffers, true);
        String line = ScreenUi.status() + "  -  " + ScreenUi.shortSource((int) (cw / 6f) - 14);
        text(font, line, cw / 2f, 22f, 0xFFA8D8A8, pm, buffers, true);
        for (ScreenUi.Btn b : ScreenUi.layout(cw)) {
            text(font, b.label(), b.x() + b.w() / 2f, b.y() + (b.h() - 8f) / 2f + 1f, 0xFFFFFFFF, pm, buffers, true);
        }
        poseStack.popPose();
    }

    static void text(Font font, String s, float x, float y, int color, Matrix4f pm,
                             MultiBufferSource buffers, boolean center) {
        float px = center ? x - font.width(s) / 2f : x;
        font.drawInBatch(s, px, y, color, false, pm, buffers, Font.DisplayMode.NORMAL, 0, LightTexture.FULL_BRIGHT);
    }

    /** A flat colored rectangle in canvas units (x right, y down), lifted a little toward the viewer. */
    static void quad(VertexConsumer vc, PoseStack.Pose pose, float ox, float oy, float oz,
                             Direction right, Direction up, Direction n, float k,
                             float x, float y, float w, float h, int argb, float lift) {
        float[][] corners = {{x, y + h}, {x + w, y + h}, {x + w, y}, {x, y}}; // CCW seen from the front
        int a = (argb >>> 24) & 0xFF, r = (argb >>> 16) & 0xFF, g = (argb >>> 8) & 0xFF, b = argb & 0xFF;
        for (float[] c : corners) {
            float vx = ox + right.getStepX() * k * c[0] - up.getStepX() * k * c[1] + n.getStepX() * lift;
            float vy = oy + right.getStepY() * k * c[0] - up.getStepY() * k * c[1] + n.getStepY() * lift;
            float vz = oz + right.getStepZ() * k * c[0] - up.getStepZ() * k * c[1] + n.getStepZ() * lift;
            vc.addVertex(pose, vx, vy, vz).setColor(r, g, b, a).setUv(0.5f, 0.5f).setLight(LightTexture.FULL_BRIGHT);
        }
    }
}
