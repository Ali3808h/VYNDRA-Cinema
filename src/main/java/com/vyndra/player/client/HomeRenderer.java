package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vyndra.player.block.ScreenBlockEntity;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.Direction;
import org.joml.Matrix4f;

import java.util.List;

/** Boot logo ("VYNDRA") and the smart-TV home screen with its app tiles, drawn ON the screen. */
final class HomeRenderer {
    /** How long the logo stays after the switch-on animation (ms); the last part fades out. */
    static final long LOGO_MS = 2300, LOGO_FADE_MS = 500;

    private HomeRenderer() {}

    // pixel art icons, one character per pixel (see PALETTE)
    private static final String[] YOUTUBE = {
            ".RRRRRRRRRR.",
            "RRRRRRRRRRRR",
            "RRRRWRRRRRRR",
            "RRRRWWRRRRRR",
            "RRRRWWWRRRRR",
            "RRRRWWWRRRRR",
            "RRRRWWRRRRRR",
            "RRRRWRRRRRRR",
            "RRRRRRRRRRRR",
            ".RRRRRRRRRR."};
    private static final String[] VIDEOS = {
            "KKKKKKKKKKKK",
            "KWKKKKKKKKWK",
            "KKBBBBBBBBKK",
            "KWBBWBBBBBWK",
            "KKBBWWBBBBKK",
            "KWBBWWWBBBWK",
            "KKBBWWBBBBKK",
            "KWBBWBBBBBWK",
            "KKBBBBBBBBKK",
            "KKKKKKKKKKKK"};
    private static final String[] IMAGES = {
            "WWWWWWWWWWWW",
            "WBBBBBBBBBBW",
            "WBBBBBBYYBBW",
            "WBBBBBBYYBBW",
            "WBBBGBBBBBBW",
            "WBBGGGBBGBBW",
            "WBGGGGBGGGBW",
            "WBGGGGGGGGBW",
            "WBGGGGGGGGBW",
            "WWWWWWWWWWWW"};
    private static final String[] GEAR = {
            "....XXXX....",
            ".XX.XXXX.XX.",
            ".XXXXXXXXXX.",
            "..XXXXXXXX..",
            "XXXXX..XXXXX",
            "XXXX....XXXX",
            "XXXX....XXXX",
            "XXXXX..XXXXX",
            "..XXXXXXXX..",
            ".XXXXXXXXXX.",
            ".XX.XXXX.XX.",
            "....XXXX...."};

    private static int color(char c) {
        return switch (c) {
            case 'R' -> 0xFFE62117;
            case 'W' -> 0xFFFFFFFF;
            case 'K' -> 0xFF2B2B3A;
            case 'B' -> 0xFF3A8DDE;
            case 'Y' -> 0xFFFFD84A;
            case 'G' -> 0xFF4CAF50;
            case 'X' -> 0xFFB8C0E0;
            default -> 0;
        };
    }

    private static String[] icon(ScreenUi.Tile tile) {
        return switch (tile) {
            case YOUTUBE -> YOUTUBE;
            case VIDEOS -> VIDEOS;
            case IMAGES -> IMAGES;
            case SETTINGS -> GEAR;
        };
    }

    /** The common transform: canvas units (x right, y down) to this block's local coordinates. */
    private record Canvas(float ox, float oy, float oz, Direction right, Direction up, Direction facing, float k, float cw) {}

    private static Canvas canvas(Direction facing, com.vyndra.player.block.ScreenGroups.Rect rect) {
        Direction right = com.vyndra.player.block.ScreenGeometry.right(facing);
        Direction up = com.vyndra.player.block.ScreenGeometry.up(facing);
        float front = ScreenRenderer.frontOffset();
        float ox = 0.5f - facing.getStepX() * front - right.getStepX() * 0.5f + up.getStepX() * 0.5f;
        float oy = 0.5f - facing.getStepY() * front - right.getStepY() * 0.5f + up.getStepY() * 0.5f;
        float oz = 0.5f - facing.getStepZ() * front - right.getStepZ() * 0.5f + up.getStepZ() * 0.5f;
        float left = ScreenUi.offsetX(rect), top = ScreenUi.offsetY(rect);
        ox += right.getStepX() * left - up.getStepX() * top;
        oy += right.getStepY() * left - up.getStepY() * top;
        oz += right.getStepZ() * left - up.getStepZ() * top;
        return new Canvas(ox, oy, oz, right, up, facing, ScreenUi.scale(rect), ScreenUi.canvasWidth(rect));
    }

    private static void q(VertexConsumer vc, PoseStack.Pose pose, Canvas c, float x, float y, float w, float h, int argb, float lift) {
        ScreenUiRenderer.quad(vc, pose, c.ox, c.oy, c.oz, c.right, c.up, c.facing, c.k, x, y, w, h, argb, lift);
    }

    private static int alpha(int argb, float a) {
        int base = (argb >>> 24) & 0xFF;
        return (Math.max(0, Math.min(255, Math.round(base * a))) << 24) | (argb & 0xFFFFFF);
    }

    private static void withText(PoseStack poseStack, Canvas c, Runnable body) {
        Matrix4f m = new Matrix4f(
                c.right.getStepX() * c.k, c.right.getStepY() * c.k, c.right.getStepZ() * c.k, 0f,
                -c.up.getStepX() * c.k, -c.up.getStepY() * c.k, -c.up.getStepZ() * c.k, 0f,
                c.facing.getStepX() * c.k, c.facing.getStepY() * c.k, c.facing.getStepZ() * c.k, 0f,
                c.ox + c.facing.getStepX() * 0.003f * ScreenRenderer.depthScale, c.oy + c.facing.getStepY() * 0.003f * ScreenRenderer.depthScale,
                c.oz + c.facing.getStepZ() * 0.003f * ScreenRenderer.depthScale, 1f);
        poseStack.pushPose();
        poseStack.mulPose(m);
        body.run();
        poseStack.popPose();
    }

    private static void bigText(PoseStack poseStack, MultiBufferSource buffers, String s, float cx, float y, float scale, int argb) {
        Font font = Minecraft.getInstance().font;
        poseStack.pushPose();
        poseStack.translate(cx, y, 0f);
        poseStack.scale(scale, scale, 1f);
        Matrix4f pm = poseStack.last().pose();
        font.drawInBatch(s, -font.width(s) / 2f, 0f, argb, false, pm, buffers, Font.DisplayMode.NORMAL, 0,
                net.minecraft.client.renderer.LightTexture.FULL_BRIGHT);
        poseStack.popPose();
    }

    /** Black screen with the "VYNDRA" logo: fades in, a loading bar fills, then it fades away. */
    static void boot(ScreenBlockEntity be, Direction facing, com.vyndra.player.block.ScreenGroups.Rect rect,
                     PoseStack poseStack, MultiBufferSource buffers, long age) {
        Canvas c = canvas(facing, rect);
        float in = Math.min(1f, age / 500f);
        float out = age > LOGO_MS - LOGO_FADE_MS ? Math.max(0f, (LOGO_MS - age) / (float) LOGO_FADE_MS) : 1f;
        float a = in * out;
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE));
        q(vc, pose, c, 0, 0, c.cw, ScreenUi.CH, alpha(0xFF05060C, out), 0.001f);
        float barW = Math.min(c.cw * 0.5f, 150f);
        float bx = (c.cw - barW) / 2f;
        float progress = Math.min(1f, age / (float) (LOGO_MS - LOGO_FADE_MS));
        q(vc, pose, c, bx, 112f, barW, 3f, alpha(0xFF2A2E4A, a), 0.0015f);
        q(vc, pose, c, bx, 112f, barW * progress, 3f, alpha(0xFF6F8BFF, a), 0.002f);
        // gold-ish accent lines left and right of the name
        q(vc, pose, c, c.cw * 0.18f, 83f, c.cw * 0.64f, 1f, alpha(0xFF3B4170, a), 0.0015f);
        withText(poseStack, c, () -> {
            bigText(poseStack, buffers, "VYNDRA", c.cw / 2f, 58f, 4.2f, alpha(0xFFFFFFFF, a));
            bigText(poseStack, buffers, "SMART SCREEN", c.cw / 2f, 92f, 1.2f, alpha(0xFF8FA3FF, a));
        });
    }

    /** The home screen: the four app tiles; the one under the pointer lights up. */
    static void home(ScreenBlockEntity be, Direction facing, com.vyndra.player.block.ScreenGroups.Rect rect,
                     PoseStack poseStack, MultiBufferSource buffers, double hoverX, double hoverY) {
        Canvas c = canvas(facing, rect);
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE));
        // background: deep navy cinema panel with sleek top/bottom bars and subtle accent lines
        q(vc, pose, c, 0, 0, c.cw, ScreenUi.CH, 0xFF0A0B14, 0.001f);
        q(vc, pose, c, 0, 0, c.cw, 26, 0xFF14172C, 0.0015f);
        q(vc, pose, c, 0, 26, c.cw, 1.5f, 0xFF4C63D2, 0.002f);
        q(vc, pose, c, 0, ScreenUi.CH - 22, c.cw, 22, 0xFF0F1120, 0.0015f);
        q(vc, pose, c, 0, ScreenUi.CH - 22, c.cw, 1f, 0x336F8BFF, 0.0018f);

        q(vc, pose, c, ScreenUi.powerX(c.cw), ScreenUi.POWER_Y, ScreenUi.POWER_W, ScreenUi.POWER_H,
                ScreenUi.homePowerHit(hoverX, hoverY, c.cw) ? 0xFFD63232 : 0xFF7A2020, 0.002f);
        List<ScreenUi.HomeTile> tiles = ScreenUi.homeTiles(c.cw);
        for (ScreenUi.HomeTile t : tiles) {
            boolean hover = hoverX >= t.x() && hoverX <= t.x() + t.w() && hoverY >= t.y() && hoverY <= t.y() + t.h();
            float grow = hover ? 3.5f : 0f;
            q(vc, pose, c, t.x() - grow, t.y() - grow, t.w() + 2 * grow, t.h() + 2 * grow,
                    hover ? 0xFF6B85FF : 0xFF282C4A, 0.002f);
            q(vc, pose, c, t.x() - grow + 1, t.y() - grow + 1, t.w() + 2 * grow - 2, t.h() + 2 * grow - 2,
                    hover ? 0xFF28377A : 0xFF15182B, 0.0025f);
            if (hover) {
                q(vc, pose, c, t.x() - grow + 4, t.y() + t.h() + grow - 2.5f, t.w() + 2 * grow - 8, 2f, 0xFF9AB4FF, 0.0028f);
            }
            String[] px = icon(t.tile());
            float size = (t.w() - 16f + 2 * grow) / 12f;
            float x0 = t.x() - grow + (t.w() + 2 * grow - 12 * size) / 2f;
            float y0 = t.y() - grow + 7f - grow * 0.2f + (t.h() - 24f - px.length * size) / 2f + 4f;
            for (int row = 0; row < px.length; row++) {
                String line = px[row];
                for (int col = 0; col < line.length(); col++) {
                    int argb = color(line.charAt(col));
                    if (argb != 0) q(vc, pose, c, x0 + col * size, y0 + row * size, size + 0.15f, size + 0.15f, argb, 0.003f);
                }
            }
        }
        withText(poseStack, c, () -> {
            Font font = Minecraft.getInstance().font;
            Matrix4f pm = poseStack.last().pose();
            ScreenUiRenderer.text(font, "VYNDRA", 10f, 9f, 0xFFFFFFFF, pm, buffers, false);
            ScreenUiRenderer.text(font, "Smart Screen", 10f + font.width("VYNDRA") + 5f, 9f, 0xFF8FA3FF, pm, buffers, false);
            String who = be.title();
            ScreenUiRenderer.text(font, who, c.cw - 10f - font.width(who), 9f, 0xFFAAB0C8, pm, buffers, false);
            for (ScreenUi.HomeTile t : tiles) {
                ScreenUiRenderer.text(font, t.label(), t.x() + t.w() / 2f, t.y() + t.h() - 13f, 0xFFFFFFFF, pm, buffers, true);
            }
            ScreenUiRenderer.text(font, "Off", ScreenUi.powerX(c.cw) + ScreenUi.POWER_W / 2f, ScreenUi.POWER_Y + 4f,
                    0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, "Point and click an app", c.cw / 2f, ScreenUi.CH - 15f, 0xFF77809E, pm, buffers, true);
        });
    }
}
