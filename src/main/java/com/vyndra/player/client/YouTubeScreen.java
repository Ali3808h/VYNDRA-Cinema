package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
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

import java.util.ArrayList;
import java.util.List;

/**
 * YouTube search results shown ON the smart-TV screen, with thumbnails, scrolling and a way back home.
 * Typing the search happens in a small GUI (keyboard input does not work on a block), the results come back here.
 */
final class YouTubeScreen {
    private static final float CH = ScreenUi.CH;
    private static final int ROWS = 2;
    private static final float ROW_Y = 29f, ROW_H = 65f, CARD_H = 63f;

    private static boolean view;
    private static boolean searchFromScreen;
    private static boolean busy;
    private static List<YouTubeSearch.Item> items = new ArrayList<>();
    private static String query = "";
    private static String status = "Press Search to find a video";
    private static int scroll;
    private static int columns = 3;

    private YouTubeScreen() {}

    // ---- state (called from the screen, the search screen and the search thread) ----

    static boolean viewOpen() { return view; }

    static boolean searchFromScreen() { return searchFromScreen; }

    /** The YouTube tile on the home screen: show the results page (the last search is kept). */
    static void openView() {
        view = true;
        if (!items.isEmpty() || busy) return;
        busy = true;
        status = "Loading...";
        Thread t = new Thread(() -> {
            try {
                List<YouTubeSearch.Item> found = YouTubeSearch.search("trending", null).items();
                Minecraft.getInstance().execute(() -> {
                    if (!busy || !items.isEmpty()) return;
                    busy = false;
                    items = new ArrayList<>(found);
                    status = "Trending";
                });
            } catch (Exception e) {
                Minecraft.getInstance().execute(() -> setError(e.getMessage()));
            }
        }, "vyndra-yt-home");
        t.setDaemon(true);
        t.start();
    }

    /** Home button: leave YouTube, the screen shows its app tiles again. */
    static void leave() { view = false; }

    static void openSearch() {
        searchFromScreen = true;
        Minecraft mc = Minecraft.getInstance();
        mc.setScreen(new YouTubeGui());
    }

    static void setBusy(String q) {
        busy = true;
        query = q;
        items = new ArrayList<>();
        scroll = 0;
        status = "Searching for \"" + q + "\"...";
        view = true;
    }

    static void setResults(List<YouTubeSearch.Item> found) {
        busy = false;
        items = new ArrayList<>(found);
        scroll = 0;
        status = found.isEmpty() ? "No videos for \"" + query + "\"" : found.size() + " videos for \"" + query + "\"";
        view = true;
        searchFromScreen = false;
    }

    static void setError(String message) {
        busy = false;
        status = "Search failed: " + message;
        view = true;
        searchFromScreen = false;
    }

    private static void scrollBy(int delta) {
        int rows = (items.size() + columns - 1) / columns;
        int max = Math.max(0, rows - ROWS) * columns;
        scroll = Math.max(0, Math.min(max, scroll + delta * columns));
    }

    // ---- layout (shared by drawing and clicking) ----

    private static final class Box {
        final float x, y, w, h;

        Box(float x, float y, float w, float h) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
        }

        boolean hit(double cx, double cy) {
            return cx >= x && cx <= x + w && cy >= y && cy <= y + h;
        }
    }

    private static Box homeBox(float cw) { return new Box(cw - 48f, 5f, 40f, 16f); }
    private static Box searchBox(float cw) { return new Box(cw - 94f, 5f, 40f, 16f); }
    private static Box upBox() { return new Box(6f, CH - 19f, 34f, 15f); }
    private static Box downBox() { return new Box(44f, CH - 19f, 40f, 15f); }

    private static int columns(float cw) { return Math.max(2, Math.min(4, (int) (cw / 90f))); }

    private static Box card(int slot, float cw) {
        float w = (cw - 6f * (columns + 1)) / columns;
        return new Box(6f + (slot % columns) * (w + 6f), ROW_Y + (slot / columns) * ROW_H, w, CARD_H);
    }

    // ---- click ----

    /** A press on the results page; (cx, cy) are canvas units. */
    static void click(double cx, double cy, float cw) {
        columns = columns(cw);
        if (homeBox(cw).hit(cx, cy)) {
            leave();
            return;
        }
        if (searchBox(cw).hit(cx, cy)) {
            openSearch();
            return;
        }
        if (upBox().hit(cx, cy)) {
            scrollBy(-1);
            return;
        }
        if (downBox().hit(cx, cy)) {
            scrollBy(1);
            return;
        }
        for (int slot = 0; slot < ROWS * columns; slot++) {
            if (card(slot, cw).hit(cx, cy)) {
                int idx = scroll + slot;
                if (idx < items.size()) {
                    ClientPlayback.play(items.get(idx).url(), ScreenGui.lastLoop);
                    leave(); // show the video, like opening it on YouTube
                }
                return;
            }
        }
    }

    // ---- drawing ----

    private record Canvas(float ox, float oy, float oz, Direction right, Direction up, Direction facing, float k, float cw) {}

    private static Canvas canvas(Direction facing, ScreenGroups.Rect rect) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        float front = ScreenRenderer.frontOffset();
        float ox = 0.5f - facing.getStepX() * front - right.getStepX() * 0.5f + up.getStepX() * 0.5f;
        float oy = 0.5f - facing.getStepY() * front - right.getStepY() * 0.5f + up.getStepY() * 0.5f;
        float oz = 0.5f - facing.getStepZ() * front - right.getStepZ() * 0.5f + up.getStepZ() * 0.5f;
        return new Canvas(ox, oy, oz, right, up, facing, rect.height() / CH, ScreenUi.canvasWidth(rect));
    }

    private static void q(VertexConsumer vc, PoseStack.Pose pose, Canvas c, float x, float y, float w, float h, int argb, float lift) {
        ScreenUiRenderer.quad(vc, pose, c.ox, c.oy, c.oz, c.right, c.up, c.facing, c.k, x, y, w, h, argb, lift);
    }

    /** A picture filling a rectangle of the canvas (same corner order as the flat quads). */
    private static void image(VertexConsumer vc, PoseStack.Pose pose, Canvas c, float x, float y, float w, float h, float lift) {
        float[][] corners = {{x, y + h, 0f, 1f}, {x + w, y + h, 1f, 1f}, {x + w, y, 1f, 0f}, {x, y, 0f, 0f}};
        float lz = lift * ScreenRenderer.depthScale;
        for (float[] p : corners) {
            float vx = c.ox + c.right.getStepX() * c.k * p[0] - c.up.getStepX() * c.k * p[1] + c.facing.getStepX() * lz;
            float vy = c.oy + c.right.getStepY() * c.k * p[0] - c.up.getStepY() * c.k * p[1] + c.facing.getStepY() * lz;
            float vz = c.oz + c.right.getStepZ() * c.k * p[0] - c.up.getStepZ() * c.k * p[1] + c.facing.getStepZ() * lz;
            vc.addVertex(pose, vx, vy, vz).setColor(255, 255, 255, 255).setUv(p[2], p[3]).setLight(LightTexture.FULL_BRIGHT);
        }
    }

    private static void withText(PoseStack poseStack, Canvas c, Runnable body) {
        Matrix4f m = new Matrix4f(
                c.right.getStepX() * c.k, c.right.getStepY() * c.k, c.right.getStepZ() * c.k, 0f,
                -c.up.getStepX() * c.k, -c.up.getStepY() * c.k, -c.up.getStepZ() * c.k, 0f,
                c.facing.getStepX() * c.k, c.facing.getStepY() * c.k, c.facing.getStepZ() * c.k, 0f,
                c.ox + c.facing.getStepX() * 0.003f * ScreenRenderer.depthScale,
                c.oy + c.facing.getStepY() * 0.003f * ScreenRenderer.depthScale,
                c.oz + c.facing.getStepZ() * 0.003f * ScreenRenderer.depthScale, 1f);
        poseStack.pushPose();
        poseStack.mulPose(m);
        body.run();
        poseStack.popPose();
    }

    private static String trim(Font font, String text, float maxWidth) {
        if (font.width(text) <= maxWidth) return text;
        String dots = "...";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            if (font.width(sb.toString() + text.charAt(i) + dots) > maxWidth) break;
            sb.append(text.charAt(i));
        }
        return sb + dots;
    }

    static void draw(ScreenBlockEntity be, Direction facing, ScreenGroups.Rect rect, PoseStack poseStack,
                     MultiBufferSource buffers, double hoverX, double hoverY) {
        Canvas c = canvas(facing, rect);
        PoseStack.Pose pose = poseStack.last();
        VertexConsumer vc = buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE));
        float cw = c.cw;

        columns = columns(cw);

        // background and buttons
        q(vc, pose, c, 0, 0, cw, CH, 0xFF0F0F0F, 0.001f);
        Box home = homeBox(cw), search = searchBox(cw), up = upBox(), down = downBox();
        for (Box b : new Box[] {home, search, up, down}) {
            q(vc, pose, c, b.x, b.y, b.w, b.h, b.hit(hoverX, hoverY) ? 0xFF4A4A4A : 0xFF272727, 0.002f);
        }
        // red play logo
        q(vc, pose, c, 7, 7, 18, 12, 0xFFFF0033, 0.002f);
        for (int i = 0; i < 4; i++) q(vc, pose, c, 13 + i * 1.8f, 9.5f + i, 1.8f, 7 - i * 2, 0xFFFFFFFF, 0.0025f);

        // video cards: thumbnail with its length, then title and channel
        for (int slot = 0; slot < ROWS * columns; slot++) {
            int idx = scroll + slot;
            if (idx >= items.size()) break;
            YouTubeSearch.Item item = items.get(idx);
            Box card = card(slot, cw);
            if (card.hit(hoverX, hoverY)) q(buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE)), pose, c, card.x - 2, card.y - 2, card.w + 4, card.h + 3, 0xFF272727, 0.0015f);
            float th = Math.min(42f, card.w * 9f / 16f), tw = th * 16f / 9f, tx = card.x + (card.w - tw) / 2f;
            ResourceLocation picture = YouTubeThumbs.get(item.id());
            VertexConsumer target = buffers.getBuffer(RenderType.text(picture == null ? ScreenUiRenderer.WHITE : picture));
            if (picture == null) q(target, pose, c, tx, card.y, tw, th, 0xFF222222, 0.0022f);
            else image(target, pose, c, tx, card.y, tw, th, 0.0022f);
            float dw = Minecraft.getInstance().font.width(item.duration()) + 4;
            q(buffers.getBuffer(RenderType.text(ScreenUiRenderer.WHITE)), pose, c, tx + tw - dw - 1, card.y + th - 10, dw, 9,
                    item.duration().equals("LIVE") ? 0xFFCC0000 : 0xE0000000, 0.0027f);
        }

        // text on top of everything
        int perPage = ROWS * columns;
        withText(poseStack, c, () -> {
            Font font = Minecraft.getInstance().font;
            Matrix4f pm = poseStack.last().pose();
            ScreenUiRenderer.text(font, "VYNDRA Tube", 29f, 9f, 0xFFFFFFFF, pm, buffers, false);
            ScreenUiRenderer.text(font, "Home", home.x + home.w / 2f, home.y + 4f, 0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, "Search", search.x + search.w / 2f, search.y + 4f, 0xFFFFFFFF, pm, buffers, true);
            for (int slot = 0; slot < perPage; slot++) {
                int idx = scroll + slot;
                if (idx >= items.size()) break;
                YouTubeSearch.Item item = items.get(idx);
                Box card = card(slot, cw);
                float th = Math.min(42f, card.w * 9f / 16f), tw = th * 16f / 9f, tx = card.x + (card.w - tw) / 2f;
                float dw = font.width(item.duration()) + 4;
                ScreenUiRenderer.text(font, item.duration(), tx + tw - dw + 1, card.y + th - 9.5f, 0xFFFFFFFF, pm, buffers, false);
                ScreenUiRenderer.text(font, YouTubeThumbs.fit(font, item.title(), (int) card.w), card.x, card.y + 45f, 0xFFF1F1F1, pm, buffers, false);
                ScreenUiRenderer.text(font, YouTubeThumbs.fit(font, item.channel(), (int) card.w), card.x, card.y + 54f, 0xFFAAAAAA, pm, buffers, false);
            }
            ScreenUiRenderer.text(font, "Up", up.x + up.w / 2f, up.y + 3f, 0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, "Down", down.x + down.w / 2f, down.y + 3f, 0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, YouTubeThumbs.fit(font, status, (int) (cw - 100f)), 92f, CH - 16f, 0xFFAAAAAA, pm, buffers, false);
        });
    }
}
