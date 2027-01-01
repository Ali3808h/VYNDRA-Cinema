package com.vyndra.player.client;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Full YouTube-style search and playback screen opened from the Smart TV home screen's YouTube tile.
 * Touch-friendly for Android (PojavLauncher) and PC. All drawing is original Minecraft UI.
 */
final class YouTubeGui extends Screen {
    private static String lastQuery = "";
    private static List<YouTubeSearch.Item> cachedResults = new ArrayList<>();

    private EditBox searchBox;
    private Button searchBtn;
    private Button retryBtn;
    private final List<Button> rowButtons = new ArrayList<>();

    private List<YouTubeSearch.Item> results = new ArrayList<>(cachedResults);
    private boolean loading;
    private String status = "";
    private int scroll;
    private int visibleRows = 5;

    YouTubeGui() {
        super(Component.literal("VYNDRA YouTube"));
    }

    @Override
    protected void init() {
        rowButtons.clear();
        int pad = 16;
        int panelW = Math.min(this.width - pad * 2, 460);
        int x0 = (this.width - panelW) / 2;
        int top = 18;

        // Top navigation
        addRenderableWidget(Button.builder(Component.literal("Settings"), b -> {
            ScreenGui.selectTab("SETTINGS");
            if (this.minecraft != null) this.minecraft.setScreen(new ScreenGui());
        }).bounds(x0 + panelW - 92, top, 66, 20).build());

        addRenderableWidget(Button.builder(Component.literal("X"), b -> onClose())
                .bounds(x0 + panelW - 22, top, 22, 20).build());

        // Search bar + button
        int barY = top + 28;
        int btnW = 74;
        searchBox = new EditBox(this.font, x0, barY, panelW - btnW - 6, 22, Component.literal("Search YouTube or paste URL"));
        searchBox.setMaxLength(512);
        searchBox.setHint(Component.literal("Search YouTube or paste a link..."));
        searchBox.setValue(lastQuery);
        addRenderableWidget(searchBox);

        searchBtn = Button.builder(Component.literal("Search"), b -> runSearchOrPlay())
                .bounds(x0 + panelW - btnW, barY, btnW, 22).build();
        addRenderableWidget(searchBtn);

        retryBtn = Button.builder(Component.literal("Retry"), b -> runSearchOrPlay())
                .bounds(x0 + panelW / 2 - 40, barY + 64, 80, 22).build();
        retryBtn.visible = false;
        addRenderableWidget(retryBtn);

        // Calculate how many result rows fit cleanly
        int listTop = barY + 34;
        int availH = this.height - listTop - 32;
        int rowH = 34;
        visibleRows = Math.max(2, Math.min(8, availH / rowH));

        for (int i = 0; i < visibleRows; i++) {
            final int slot = i;
            int ry = listTop + i * rowH;
            Button playBtn = Button.builder(Component.literal("Play"), b -> playSlot(slot))
                    .bounds(x0 + panelW - 54, ry + 5, 50, 22).build();
            playBtn.visible = false;
            rowButtons.add(playBtn);
            addRenderableWidget(playBtn);
        }

        // Scroll buttons (touch-friendly for Android)
        int footY = this.height - 26;
        addRenderableWidget(Button.builder(Component.literal("Up"), b -> scrollBy(-1))
                .bounds(x0, footY, 44, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Down"), b -> scrollBy(1))
                .bounds(x0 + 48, footY, 48, 20).build());

        setInitialFocus(searchBox);
        refreshRowButtons();
    }

    private void scrollBy(int delta) {
        int maxScroll = Math.max(0, results.size() - visibleRows);
        scroll = Math.max(0, Math.min(maxScroll, scroll + delta));
        refreshRowButtons();
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (scrollY > 0) scrollBy(-1);
        else if (scrollY < 0) scrollBy(1);
        return true;
    }

    @Override
    public boolean keyPressed(int keyCode, int scanCode, int modifiers) {
        if (searchBox != null && searchBox.isFocused() && (keyCode == 257 || keyCode == 335)) { // Enter / Numpad Enter
            runSearchOrPlay();
            return true;
        }
        return super.keyPressed(keyCode, scanCode, modifiers);
    }

    private void runSearchOrPlay() {
        String q = searchBox.getValue().trim();
        if (q.isEmpty()) {
            status = "Type a video name or paste a YouTube link.";
            retryBtn.visible = false;
            return;
        }
        lastQuery = q;
        // Direct link pasted: play immediately
        if (q.startsWith("http://") || q.startsWith("https://")) {
            ClientPlayback.play(q, ScreenGui.lastLoop);
            onClose();
            return;
        }
        loading = true;
        retryBtn.visible = false;
        status = "Searching YouTube...";
        YouTubeScreen.setBusy(q);
        results = new ArrayList<>();
        scroll = 0;
        refreshRowButtons();

        Thread t = new Thread(() -> {
            try {
                List<YouTubeSearch.Item> found = YouTubeSearch.search(q, 16);
                if (this.minecraft != null) {
                    this.minecraft.execute(() -> {
                        loading = false;
                        results = found;
                        cachedResults = new ArrayList<>(found);
                        boolean back = YouTubeScreen.searchFromScreen();
                        YouTubeScreen.setResults(found);
                        if (back) onClose(); // the results are on the screen now
                        scroll = 0;
                        status = found.isEmpty() ? "No videos found for \"" + q + "\"." : found.size() + " videos found";
                        retryBtn.visible = found.isEmpty();
                        refreshRowButtons();
                    });
                }
            } catch (Exception err) {
                String msg = err.getMessage() == null ? "Network error" : err.getMessage();
                if (this.minecraft != null) {
                    this.minecraft.execute(() -> {
                        loading = false;
                        boolean back = YouTubeScreen.searchFromScreen();
                        YouTubeScreen.setError(msg);
                        if (back) onClose();
                        status = "Search failed: " + msg;
                        retryBtn.visible = true;
                        refreshRowButtons();
                    });
                }
            }
        }, "vyndra-yt-search");
        t.setDaemon(true);
        t.start();
    }

    private void playSlot(int slot) {
        int idx = scroll + slot;
        if (idx < 0 || idx >= results.size()) return;
        YouTubeSearch.Item item = results.get(idx);
        ScreenEffects.click(1.1f);
        ClientPlayback.play(item.url(), ScreenGui.lastLoop);
        onClose();
    }

    private void refreshRowButtons() {
        for (int i = 0; i < rowButtons.size(); i++) {
            int idx = scroll + i;
            rowButtons.get(i).visible = !loading && idx < results.size();
        }
    }

    @Override
    public void renderBackground(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        g.fill(0, 0, this.width, this.height, 0xE60B0C14);
    }

    @Override
    public void render(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
        renderBackground(g, mouseX, mouseY, partialTick);
        int pad = 16;
        int panelW = Math.min(this.width - pad * 2, 460);
        int x0 = (this.width - panelW) / 2;
        int top = 18;
        int barY = top + 28;
        int listTop = barY + 34;
        int rowH = 34;

        // Brand badge (original pixel play mark)
        g.fill(x0, top + 2, x0 + 22, top + 18, 0xFFE62117);
        g.drawCenteredString(this.font, ">", x0 + 11, top + 6, 0xFFFFFFFF);
        g.drawString(this.font, "VYNDRA Tube", x0 + 28, top + 6, 0xFFFFFFFF, false);

        // Status line
        if (!status.isEmpty() && results.isEmpty()) {
            g.drawCenteredString(this.font, status, this.width / 2, barY + 46, loading ? 0xFF9AB4FF : 0xFFFFB080);
        }

        // Result rows
        for (int i = 0; i < visibleRows; i++) {
            int idx = scroll + i;
            if (idx >= results.size()) break;
            YouTubeSearch.Item item = results.get(idx);
            int ry = listTop + i * rowH;
            boolean hover = mouseX >= x0 && mouseX <= x0 + panelW && mouseY >= ry && mouseY <= ry + rowH - 3;
            g.fill(x0, ry, x0 + panelW, ry + rowH - 3, hover ? 0xFF232744 : 0xFF161829);
            g.fill(x0, ry, x0 + 3, ry + rowH - 3, hover ? 0xFFE62117 : 0xFF3A4068);

            int maxTitleW = panelW - 72;
            String title = trim(item.title(), maxTitleW);
            String meta = trim(item.channel() + "  •  " + item.duration(), maxTitleW);
            g.drawString(this.font, title, x0 + 9, ry + 6, 0xFFFFFFFF, false);
            g.drawString(this.font, meta, x0 + 9, ry + 18, 0xFFAAB4D0, false);
        }

        // Footer counter
        if (!results.isEmpty()) {
            String info = "Showing " + (scroll + 1) + "-" + Math.min(results.size(), scroll + visibleRows)
                    + " of " + results.size();
            g.drawString(this.font, info, x0 + panelW - this.font.width(info), this.height - 20, 0xFF909AB8, false);
        }

        super.render(g, mouseX, mouseY, partialTick);
    }

    private String trim(String text, int maxWidth) {
        if (this.font.width(text) <= maxWidth) return text;
        String dots = "...";
        int limit = maxWidth - this.font.width(dots);
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (this.font.width(sb.toString() + c) > limit) break;
            sb.append(c);
        }
        return sb + dots;
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }
}
