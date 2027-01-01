package com.vyndra.player.client;

import com.mojang.blaze3d.platform.NativeImage;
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
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.core.Direction;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * YouTube search results shown ON the smart-TV screen, with thumbnails, scrolling and a way back home.
 * Typing the search happens in a small GUI (keyboard input does not work on a block), the results come back here.
 */
final class YouTubeScreen {
    private static final float CH = ScreenUi.CH;
    private static final int ROWS = 3;
    private static final float ROW_Y = 30f, ROW_H = 44f, CARD_H = 40f;
    private static final float THUMB_W = 60f, THUMB_H = 34f;
    private static final int MAX_THUMBS = 60;
    private static final String AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36";

    private static boolean view;
    private static boolean searchFromScreen;
    private static boolean busy;
    private static List<YouTubeSearch.Item> items = new ArrayList<>();
    private static String query = "";
    private static String status = "Press Search to find a video";
    private static int scroll;

    private static final Map<String, Thumb> thumbs = new HashMap<>();

    private static final class Thumb {
        final ResourceLocation location;
        volatile boolean ready;
        volatile boolean failed;

        Thumb(ResourceLocation location) {
            this.location = location;
        }
    }

    private YouTubeScreen() {}

    // ---- state (called from the screen, the search screen and the search thread) ----

    static boolean viewOpen() { return view; }

    static boolean searchFromScreen() { return searchFromScreen; }

    /** The YouTube tile on the home screen: show the results page (the last search is kept). */
    static void openView() { view = true; }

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
        int max = Math.max(0, items.size() - ROWS);
        scroll = Math.max(0, Math.min(max, scroll + delta));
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

    private static Box card(int row, float cw) {
        return new Box(6f, ROW_Y + row * ROW_H, cw - 12f, CARD_H);
    }

    // ---- click ----

    /** A press on the results page; (cx, cy) are canvas units. */
    static void click(double cx, double cy, float cw) {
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
        for (int row = 0; row < ROWS; row++) {
            if (card(row, cw).hit(cx, cy)) {
                int idx = scroll + row;
                if (idx < items.size()) {
                    ClientPlayback.play(items.get(idx).url(), ScreenGui.lastLoop);
                }
                return;
            }
        }
    }

    // ---- thumbnails ----

    /** The picture of a video, or null while it is still downloading (a grey box is drawn instead). */
    private static Thumb thumb(String id) {
        Thumb known = thumbs.get(id);
        if (known != null) return known.ready ? known : null;
        if (thumbs.size() >= MAX_THUMBS) return null;
        String safe = id.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_-]", "_");
        ResourceLocation location = ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "yt/" + safe);
        Thumb created = new Thumb(location);
        thumbs.put(id, created);
        Thread t = new Thread(() -> load(id, created), "vyndra-yt-thumb");
        t.setDaemon(true);
        t.start();
        return null;
    }

    private static void load(String id, Thumb target) {
        try {
            HttpURLConnection conn = (HttpURLConnection) new URL("https://i.ytimg.com/vi/" + id + "/mqdefault.jpg").openConnection();
            conn.setConnectTimeout(8000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", AGENT);
            try (InputStream in = conn.getInputStream()) {
                NativeImage image = NativeImage.read(in);
                Minecraft.getInstance().execute(() -> {
                    Minecraft.getInstance().getTextureManager().register(target.location, new DynamicTexture(image));
                    target.ready = true;
                });
            } finally {
                conn.disconnect();
            }
        } catch (Exception e) {
            target.failed = true;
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

        // background, top bar, footer
        q(vc, pose, c, 0, 0, cw, CH, 0xFF0A0B14, 0.001f);
        q(vc, pose, c, 0, 0, cw, 26, 0xFF14172C, 0.0015f);
        q(vc, pose, c, 0, 26, cw, 1.5f, 0xFFE62117, 0.002f);
        q(vc, pose, c, 0, CH - 22, cw, 22, 0xFF0F1120, 0.0015f);

        // top buttons
        Box home = homeBox(cw), search = searchBox(cw);
        boolean homeHover = home.hit(hoverX, hoverY), searchHover = search.hit(hoverX, hoverY);
        q(vc, pose, c, home.x, home.y, home.w, home.h, homeHover ? 0xFF6B85FF : 0xFF282C4A, 0.002f);
        q(vc, pose, c, search.x, search.y, search.w, search.h, searchHover ? 0xFF6B85FF : 0xFF282C4A, 0.002f);
        q(vc, pose, c, search.x + 1, search.y + 1, search.w - 2, search.h - 2, searchHover ? 0xFF28377A : 0xFFB3261E, 0.0025f);
        q(vc, pose, c, home.x + 1, home.y + 1, home.w - 2, home.h - 2, homeHover ? 0xFF28377A : 0xFF15182B, 0.0025f);

        // result cards
        for (int row = 0; row < ROWS; row++) {
            int idx = scroll + row;
            if (idx >= items.size()) break;
            YouTubeSearch.Item item = items.get(idx);
            Box card = card(row, cw);
            boolean hover = card.hit(hoverX, hoverY);
            q(vc, pose, c, card.x, card.y, card.w, card.h, hover ? 0xFF232744 : 0xFF15182B, 0.0015f);
            Thumb t = thumb(item.id());
            float tx = card.x + 4f, ty = card.y + 3f;
            if (t != null) {
                image(buffers.getBuffer(RenderType.text(t.location)), pose, c, tx, ty, THUMB_W, THUMB_H, 0.0025f);
            } else {
                q(vc, pose, c, tx, ty, THUMB_W, THUMB_H, 0xFF2A2E44, 0.0025f);
            }
        }

        // text on top of everything
        withText(poseStack, c, () -> {
            Font font = Minecraft.getInstance().font;
            Matrix4f pm = poseStack.last().pose();
            ScreenUiRenderer.text(font, "VYNDRA Tube", 8f, 9f, 0xFFFFFFFF, pm, buffers, false);
            ScreenUiRenderer.text(font, "Home", home.x + home.w / 2f, home.y + 4f, 0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, "Search", search.x + search.w / 2f, search.y + 4f, 0xFFFFFFFF, pm, buffers, true);
            for (int row = 0; row < ROWS; row++) {
                int idx = scroll + row;
                if (idx >= items.size()) break;
                YouTubeSearch.Item item = items.get(idx);
                Box card = card(row, cw);
                float textX = card.x + THUMB_W + 10f;
                float maxW = card.w - THUMB_W - 16f;
                ScreenUiRenderer.text(font, trim(font, item.title(), maxW), textX, card.y + 5f, 0xFFFFFFFF, pm, buffers, false);
                String meta = item.channel() + "  " + item.duration();
                ScreenUiRenderer.text(font, trim(font, meta, maxW), textX, card.y + 22f, 0xFFAAB4D0, pm, buffers, false);
            }
            Box up = upBox(), down = downBox();
            ScreenUiRenderer.text(font, "Up", up.x + up.w / 2f, up.y + 3f, 0xFFFFFFFF, pm, buffers, true);
            ScreenUiRenderer.text(font, "Down", down.x + down.w / 2f, down.y + 3f, 0xFFFFFFFF, pm, buffers, true);
            String line = busy ? status : trim(font, status, cw - 100f);
            ScreenUiRenderer.text(font, line, 92f, CH - 16f, busy ? 0xFF9AB4FF : 0xFFAAB4D0, pm, buffers, false);
        });
    }
}
