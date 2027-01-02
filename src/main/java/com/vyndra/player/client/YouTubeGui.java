package com.vyndra.player.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.List;

/**
 * YouTube-style page: search pill, category chips, a scrolling grid of thumbnails and a mini player.
 * Works with a mouse and with touch (drag to scroll, tap to play).
 */
final class YouTubeGui extends Screen {
    private static final String[][] CHIPS = {
            {"Home", "trending"}, {"Music", "music"}, {"Gaming", "gaming"}, {"Minecraft", "minecraft"},
            {"Movies", "movie trailers"}, {"عربي", "منوعات عربية"}};

    // kept between openings, so the page comes back as it was left
    private static String lastQuery = "";
    private static String shownQuery = "";
    private static final List<YouTubeSearch.Item> results = new ArrayList<>();
    private static String next;
    private static String status = "";
    private static boolean loading;
    private static int request;
    private static double scroll;

    private EditBox searchBox;
    private int left, panel, columns, cardW, thumbH, cardH;
    private double dragged;
    private int pressed = -1;

    private static final int GAP = 8, LIST_TOP = 52, PLAYER_H = 30;

    YouTubeGui() {
        super(Component.literal("VYNDRA Tube"));
    }

    @Override
    protected void init() {
        panel = Math.min(this.width - 16, 640);
        left = (this.width - panel) / 2;
        columns = Math.max(1, Math.min(5, (panel + GAP) / 115));
        cardW = (panel - (columns - 1) * GAP) / columns;
        thumbH = cardW * 9 / 16;
        cardH = thumbH + 38;

        int boxX = left + 96, boxW = Math.max(60, panel - 96 - 104);
        searchBox = new EditBox(this.font, boxX + 8, 12, boxW - 14, 12, Component.literal("Search"));
        searchBox.setBordered(false);
        searchBox.setMaxLength(512);
        searchBox.setHint(Component.literal("Search or paste a link"));
        searchBox.setValue(lastQuery);
        addRenderableWidget(searchBox);
        setInitialFocus(searchBox);

        if (results.isEmpty() && !loading) load("trending", false, false);
    }

    private int viewBottom() {
        return this.height - (ClientPlayback.active() ? PLAYER_H : 0);
    }

    private double maxScroll() {
        int rows = (results.size() + columns - 1) / columns;
        return Math.max(0, rows * cardH - (viewBottom() - LIST_TOP) + 8);
    }

    private void scrollTo(double value) {
        scroll = Math.max(0, Math.min(maxScroll(), value));
        if (next != null && !loading && scroll >= maxScroll() - cardH) load(shownQuery, true, false);
    }

    /** more: add the next page. publish: the person asked, so the TV screen shows the results too. */
    private void load(String query, boolean more, boolean publish) {
        String token = more ? next : null;
        if (more && token == null) return;
        int mine = ++request;
        loading = true;
        status = "";
        if (!more) {
            results.clear();
            next = null;
            scroll = 0;
            shownQuery = query;
            if (publish) YouTubeScreen.setBusy(query);
        }
        Thread t = new Thread(() -> {
            YouTubeSearch.Page page = null;
            String error = null;
            try {
                page = YouTubeSearch.search(query, token);
            } catch (Exception e) {
                error = e.getMessage() == null ? "Network error" : e.getMessage();
            }
            YouTubeSearch.Page found = page;
            String problem = error;
            this.minecraft.execute(() -> {
                if (mine != request) return; // a newer search replaced this one
                loading = false;
                boolean back = publish && YouTubeScreen.searchFromScreen();
                if (found == null) {
                    status = "Could not load: " + problem + "  (press Search to retry)";
                    if (publish) YouTubeScreen.setError(problem);
                } else {
                    for (YouTubeSearch.Item item : found.items()) {
                        if (results.stream().noneMatch(r -> r.id().equals(item.id()))) results.add(item);
                    }
                    next = found.items().isEmpty() ? null : found.next();
                    status = results.isEmpty() ? "No videos found" : "";
                    if (publish) YouTubeScreen.setResults(results);
                }
                if (back && this.minecraft.screen == this) onClose(); // opened from the TV: show them there
            });
        }, "vyndra-yt-search");
        t.setDaemon(true);
        t.start();
    }

    private void submit() {
        String q = searchBox.getValue().trim();
        if (q.isEmpty()) return;
        lastQuery = q;
        if (q.startsWith("http://") || q.startsWith("https://")) {
            ClientPlayback.play(q, ScreenGui.lastLoop);
            YouTubeScreen.leave();
            onClose();
            return;
        }
        load(q, false, true);
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (keyCode == 257 || keyCode == 335) {
            submit();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        scrollTo(scroll - scrollY * 28);
        return true;
    }

    @Override
    public boolean mouseDragged(double mouseX, double mouseY, int button, double dragX, double dragY) {
        if (mouseY > LIST_TOP && mouseY < viewBottom()) {
            dragged += Math.abs(dragY);
            scrollTo(scroll - dragY);
            return true;
        }
        return super.mouseDragged(mouseX, mouseY, button, dragX, dragY);
    }

    @Override
    public boolean mouseClicked(double mx, double my, int button) {
        dragged = 0;
        pressed = cardAt(mx, my);
        int right = left + panel;
        if (my < 26) {
            if (hit(mx, my, right - 100, 7, 44, 18)) { submit(); return true; }
            if (hit(mx, my, right - 52, 7, 28, 18)) {
                ScreenGui.selectTab("SETTINGS");
                this.minecraft.setScreen(new ScreenGui());
                return true;
            }
            if (hit(mx, my, right - 20, 7, 20, 18)) { onClose(); return true; }
        }
        int x = left;
        for (String[] chip : CHIPS) {
            int w = this.font.width(chip[0]) + 12;
            if (hit(mx, my, x, 31, w, 15)) {
                load(chip[1], false, false);
                return true;
            }
            x += w + 5;
        }
        if (ClientPlayback.active() && my >= viewBottom()) {
            if (hit(mx, my, left, viewBottom() + 8, 44, 18)) ClientPlayback.togglePause();
            else if (hit(mx, my, left + 48, viewBottom() + 8, 34, 18)) ClientPlayback.stop();
            else if (ClientPlayback.duration() > 0 && my < viewBottom() + 9) {
                ClientPlayback.seekTo((mx - left) / panel * ClientPlayback.duration());
            }
            return true;
        }
        return super.mouseClicked(mx, my, button);
    }

    @Override
    public boolean mouseReleased(double mx, double my, int button) {
        int index = cardAt(mx, my);
        if (button == 0 && dragged < 4 && index >= 0 && index == pressed) { // a tap, not a scroll
            ScreenEffects.click(1.1f);
            ClientPlayback.play(results.get(index).url(), ScreenGui.lastLoop);
            YouTubeScreen.remember(results, shownQuery, index);
            YouTubeScreen.leave();
            onClose();
            return true;
        }
        return super.mouseReleased(mx, my, button);
    }

    private int cardAt(double mx, double my) {
        if (my < LIST_TOP || my >= viewBottom() || mx < left) return -1;
        int column = (int) ((mx - left) / (cardW + GAP));
        int row = (int) ((my - LIST_TOP + scroll) / cardH);
        if (column >= columns || mx - left - column * (cardW + GAP) > cardW) return -1;
        int index = row * columns + column;
        return index < results.size() ? index : -1;
    }

    private static boolean hit(double mx, double my, int x, int y, int w, int h) {
        return mx >= x && mx < x + w && my >= y && my < y + h;
    }

    private void button(GuiGraphics g, String label, int x, int y, int w, int h, int color, int textColor, int mx, int my) {
        g.fill(x + 1, y, x + w - 1, y + h, color);
        g.fill(x, y + 1, x + w, y + h - 1, color);
        if (hit(mx, my, x, y, w, h)) g.fill(x, y, x + w, y + h, 0x28FFFFFF);
        g.drawString(this.font, label, x + (w - this.font.width(label)) / 2, y + (h - 8) / 2, textColor, false);
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, 0xFF0F0F0F);
    }

    @Override
    public void render(GuiGraphics g, int mx, int my, float partialTick) {
        super.render(g, mx, my, partialTick); // background and the search text
        int right = left + panel;

        // logo: red play button and name
        g.fill(left + 1, 9, left + 20, 23, 0xFFFF0033);
        g.fill(left, 10, left + 21, 22, 0xFFFF0033);
        for (int i = 0; i < 4; i++) g.fill(left + 8 + i * 2, 12 + i, left + 10 + i * 2, 20 - i, 0xFFFFFFFF);
        g.drawString(this.font, "VYNDRA Tube", left + 25, 12, 0xFFFFFFFF, false);

        int boxX = left + 96, boxW = Math.max(60, panel - 96 - 104);
        g.renderOutline(boxX, 7, boxW, 18, searchBox.isFocused() ? 0xFF3EA6FF : 0xFF303030);
        button(g, "Search", right - 100, 7, 44, 18, 0xFF272727, 0xFFF1F1F1, mx, my);
        button(g, "Set", right - 52, 7, 28, 18, 0xFF272727, 0xFFF1F1F1, mx, my);
        button(g, "X", right - 20, 7, 20, 18, 0xFF272727, 0xFFF1F1F1, mx, my);

        int x = left;
        for (String[] chip : CHIPS) {
            int w = this.font.width(chip[0]) + 12;
            boolean on = shownQuery.equals(chip[1]);
            button(g, YouTubeThumbs.visual(chip[0]), x, 31, w, 15, on ? 0xFFF1F1F1 : 0xFF272727, on ? 0xFF0F0F0F : 0xFFF1F1F1, mx, my);
            x += w + 5;
        }

        scroll = Math.min(scroll, maxScroll());
        g.enableScissor(0, LIST_TOP, this.width, viewBottom());
        int hovered = cardAt(mx, my);
        for (int i = 0; i < results.size(); i++) {
            int cx = left + (i % columns) * (cardW + GAP);
            int cy = LIST_TOP + (i / columns) * cardH - (int) scroll;
            if (cy + cardH < LIST_TOP || cy > viewBottom()) continue;
            YouTubeSearch.Item item = results.get(i);
            if (i == hovered) g.fill(cx - 3, cy - 3, cx + cardW + 3, cy + cardH - 3, 0xFF272727);
            ResourceLocation picture = YouTubeThumbs.get(item.id());
            if (picture == null) g.fill(cx, cy, cx + cardW, cy + thumbH, 0xFF222222);
            else g.blit(picture, cx, cy, cardW, thumbH, 0f, 0f, YouTubeThumbs.W, YouTubeThumbs.H, YouTubeThumbs.W, YouTubeThumbs.H);
            int dw = this.font.width(item.duration()) + 6;
            g.fill(cx + cardW - dw - 3, cy + thumbH - 14, cx + cardW - 3, cy + thumbH - 3,
                    item.duration().equals("LIVE") ? 0xFFCC0000 : 0xD0000000);
            g.drawString(this.font, item.duration(), cx + cardW - dw, cy + thumbH - 12, 0xFFFFFFFF, false);
            int ty = cy + thumbH + 4;
            for (String line : YouTubeThumbs.twoLines(this.font, item.title(), cardW)) {
                g.drawString(this.font, line, cx, ty, 0xFFF1F1F1, false);
                ty += 10;
            }
            g.drawString(this.font, YouTubeThumbs.fit(this.font, item.meta(), cardW), cx, cy + thumbH + 25, 0xFFAAAAAA, false);
        }
        g.disableScissor();

        if (results.isEmpty()) {
            g.drawCenteredString(this.font, loading ? "Loading..." : status, this.width / 2, LIST_TOP + 30, 0xFFAAAAAA);
        }

        if (ClientPlayback.active()) {
            int y = viewBottom();
            g.fill(0, y, this.width, this.height, 0xFF181818);
            double duration = ClientPlayback.duration();
            g.fill(left, y + 2, right, y + 4, 0xFF404040);
            if (duration > 0) {
                int done = (int) (panel * Math.min(1, ClientPlayback.positionSeconds() / duration));
                g.fill(left, y + 2, left + done, y + 4, 0xFFFF0033);
            }
            button(g, ClientPlayback.isPaused() ? "Play" : "Pause", left, y + 8, 44, 18, 0xFF272727, 0xFFFFFFFF, mx, my);
            button(g, "Stop", left + 48, y + 8, 34, 18, 0xFF272727, 0xFFFFFFFF, mx, my);
            String now = ClientPlayback.loading() ? "Loading..." : ClientPlayback.title();
            g.drawString(this.font, YouTubeThumbs.fit(this.font, now, panel - 92), left + 90, y + 13, 0xFFF1F1F1, false);
        }
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
