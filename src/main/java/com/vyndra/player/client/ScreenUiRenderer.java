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
        float front = ScreenRenderer.frontOffset();
        float ox = 0.5f - facing.getStepX() * front - right.getStepX() * 0.5f + up.getStepX() * 0.5f;
        float oy = 0.5f - facing.getStepY() * front - right.getStepY() * 0.5f + up.getStepY() * 0.5f;
        float oz = 0.5f - facing.getStepZ() * front - right.getStepZ() * 0.5f + up.getStepZ() * 0.5f;

        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(RenderType.text(WHITE));

        boolean video = ClientPlayback.active() && !ClientPlayback.isStill();
        double dur = ClientPlayback.duration();
        double pos = ClientPlayback.positionSeconds();
        boolean paused = ClientPlayback.isPaused();

        // light dim everywhere, darker bands at the top and bottom (like the YouTube player)
        quad(vc, pose, ox, oy, oz, right, up, facing, k, 0, 0, cw, ch, 0x28000000, 0.001f);
        quad(vc, pose, ox, oy, oz, right, up, facing, k, 0, 0, cw, 30, 0x80000000, 0.0015f);
        quad(vc, pose, ox, oy, oz, right, up, facing, k, 0, 116, cw, ch - 116, 0x80000000, 0.0015f);

        double hx = ScreenUi.hoverX(), hy = ScreenUi.hoverY();
        java.util.List<ScreenUi.Btn> buttons = ScreenUi.layout(cw);
        for (ScreenUi.Btn b : buttons) {
            if (b.action() == ScreenUi.Action.SEEK) continue;
            boolean hover = hx >= b.x() && hx <= b.x() + b.w() && hy >= b.y() && hy <= b.y() + b.h();
            boolean big = b.action() == ScreenUi.Action.PLAY_PAUSE;
            int color = hover ? 0xE05068C8 : big ? 0xB0000000 : 0xA034344A;
            quad(vc, pose, ox, oy, oz, right, up, facing, k, b.x(), b.y(), b.w(), b.h(), color, 0.002f);
            if (big) {
                float cx = b.x() + b.w() / 2f, cy = b.y() + b.h() / 2f;
                if (paused) { // play triangle
                    for (int i = 0; i < 8; i++) {
                        float hh = 18f - i * 2.2f;
                        quad(vc, pose, ox, oy, oz, right, up, facing, k, cx - 7f + i * 2f, cy - hh / 2f, 2f, hh, 0xFFFFFFFF, 0.0025f);
                    }
                } else { // pause bars
                    quad(vc, pose, ox, oy, oz, right, up, facing, k, cx - 7f, cy - 9f, 5f, 18f, 0xFFFFFFFF, 0.0025f);
                    quad(vc, pose, ox, oy, oz, right, up, facing, k, cx + 2f, cy - 9f, 5f, 18f, 0xFFFFFFFF, 0.0025f);
                }
            }
        }

        // progress bar
        float bx = ScreenUi.M, bw = cw - 2 * ScreenUi.M;
        quad(vc, pose, ox, oy, oz, right, up, facing, k, bx, ScreenUi.BAR_Y, bw, 3f, 0xA0FFFFFF, 0.002f);
        if (video && dur > 0) {
            float frac = (float) Math.max(0.0, Math.min(1.0, pos / dur));
            quad(vc, pose, ox, oy, oz, right, up, facing, k, bx, ScreenUi.BAR_Y, bw * frac, 3f, 0xFFFF0000, 0.0025f);
            quad(vc, pose, ox, oy, oz, right, up, facing, k, bx + bw * frac - 4f, ScreenUi.BAR_Y - 2.5f, 8f, 8f, 0xFFFF2020, 0.003f);
            // preview marker where the pointer is on the bar
            if (hy >= ScreenUi.BAR_Y - 6 && hy <= ScreenUi.BAR_Y + 10 && hx >= bx && hx <= bx + bw) {
                quad(vc, pose, ox, oy, oz, right, up, facing, k, (float) hx - 1f, ScreenUi.BAR_Y - 3f, 2f, 9f, 0xFFFFFFFF, 0.0028f);
            }
        } else if (video) {
            // length unknown: a thin moving marker instead of a bar
            quad(vc, pose, ox, oy, oz, right, up, facing, k, bx, ScreenUi.BAR_Y, bw * 0.02f, 3f, 0xFFFF0000, 0.0025f);
        }

        // text: x right, y down (like a sign), z toward the viewer
        Font font = Minecraft.getInstance().font;
        Matrix4f m = new Matrix4f(
                right.getStepX() * k, right.getStepY() * k, right.getStepZ() * k, 0f,
                -up.getStepX() * k, -up.getStepY() * k, -up.getStepZ() * k, 0f,
                facing.getStepX() * k, facing.getStepY() * k, facing.getStepZ() * k, 0f,
                ox + facing.getStepX() * 0.0035f * ScreenRenderer.depthScale, oy + facing.getStepY() * 0.0035f * ScreenRenderer.depthScale,
                oz + facing.getStepZ() * 0.0035f * ScreenRenderer.depthScale, 1f);
        poseStack.pushPose();
        poseStack.mulPose(m);
        Matrix4f pm = poseStack.last().pose();
        for (ScreenUi.Btn b : buttons) {
            if (b.label().isEmpty()) continue;
            text(font, b.label(), b.x() + b.w() / 2f, b.y() + (b.h() - 8f) / 2f + 1f, 0xFFFFFFFF, pm, buffers, true);
        }
        // title (the file / link) and channel (= the screen owner), right aligned like the YouTube player
        int maxChars = Math.max(8, (int) ((cw - 2 * ScreenUi.M - 112f) / 6f));
        String title = ScreenUi.shortSource(maxChars);
        String owner = be.ownerName().isEmpty() ? "VYNDRA" : be.ownerName();
        float rightEdge = cw - ScreenUi.M - 22f;
        text(font, title, rightEdge - font.width(title), 6f, 0xFFFFFFFF, pm, buffers, false);
        text(font, owner, rightEdge - font.width(owner), 17f, 0xFFB8C0E0, pm, buffers, false);
        if (video) {
            String time = ScreenUi.clock(pos) + (dur > 0 ? " / " + ScreenUi.clock(dur) : "");
            text(font, time, ScreenUi.M, 146f, 0xFFFFFFFF, pm, buffers, false);
            text(font, paused ? "Paused" : "Playing", cw - ScreenUi.M - font.width(paused ? "Paused" : "Playing"), 146f, 0xFFA8D8A8, pm, buffers, false);
        } else {
            text(font, ScreenUi.status(), ScreenUi.M, 146f, 0xFFA8D8A8, pm, buffers, false);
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
        lift *= ScreenRenderer.depthScale;
        for (float[] c : corners) {
            float vx = ox + right.getStepX() * k * c[0] - up.getStepX() * k * c[1] + n.getStepX() * lift;
            float vy = oy + right.getStepY() * k * c[0] - up.getStepY() * k * c[1] + n.getStepY() * lift;
            float vz = oz + right.getStepZ() * k * c[0] - up.getStepZ() * k * c[1] + n.getStepZ() * lift;
            vc.addVertex(pose, vx, vy, vz).setColor(r, g, b, a).setUv(0.5f, 0.5f).setLight(LightTexture.FULL_BRIGHT);
        }
    }
}
