package com.vyndra.player.client;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.AbstractSliderButton;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/** Menu of a VYNDRA Screen: Videos / Images / Settings tabs. Fits any GUI size; Settings scrolls (wheel or the arrows). */
public class ScreenGui extends Screen {
    private enum Tab { YOUTUBE, VIDEOS, IMAGES, SETTINGS }

    private static final String[] VIDEO_EXT = {".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".gif"};
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp"};

    private static final int ACCENT = 0xFF4C6BE8, LINE = 0xCC3B4170;
    /** Menu look: 0 = glass (the picture stays visible behind it), 1 = semi, 2 = solid. */
    private static int glass = 0;
    private static final int[] BG_ALPHA = {0x38, 0x90, 0xF0};
    private static final int[] BAR_ALPHA = {0x66, 0xB0, 0xFF};
    private static final float[] BTN_K = {0.55f, 0.85f, 1.0f};

    private static int bg() { return (BG_ALPHA[glass] << 24) | 0x101119; }

    private static int bar() { return (BAR_ALPHA[glass] << 24) | 0x1B1E36; }

    /** A button colour with its alpha scaled for the current menu look. */
    private static int ga(int argb) {
        int a = Math.round(((argb >>> 24) & 0xFF) * BTN_K[glass]);
        return (a << 24) | (argb & 0xFFFFFF);
    }
    private static final int ROW = 24;

    private static Tab tab = Tab.VIDEOS;
    /** true when opened from a home-screen app: only that app's page, without the tabs. */
    private static boolean single;
    private static String lastSource = "";
    static boolean lastLoop = false;
    private static boolean shareMode = false;
    private static int page = 0;
    private static int scroll = 0;
    private static String nameText = null;
    private static int newW = 1, newH = 1;
    private static boolean removeArmed;
    /** Which corner of the screen stays when it is resized: bit 0 = right side, bit 1 = top. 0 = bottom-left. */
    private static int anchor = 0;
    private int previewY = -1, countY = -1;

    private EditBox sourceBox;
    private EditBox nameBox;
    private List<String> files = new ArrayList<>();
    private int panelX, panelY, panelW, panelH, viewTop, viewBottom, pageSize, maxScroll, tabsY;
    private int labelY = -1, chanLabelY = -1;
    /** x, y, width, kind (0 = section title, 1 = info line) and their texts, drawn in render(). */
    private final List<int[]> notePos = new ArrayList<>();
    private final List<String> noteText = new ArrayList<>();

    private final long openedAt = System.currentTimeMillis();

    public ScreenGui() {
        super(Component.literal("VYNDRA Screen"));
        scroll = 0;
        nameText = null;
        removeArmed = false;
        anchor = 0;
        newW = Math.max(1, ClientAccess.tuMax - ClientAccess.tuMin + 1);
        newH = Math.max(1, ClientAccess.tvMax - ClientAccess.tvMin + 1);
    }

    /** Called by the smart-TV home screen: which app tab to show first. */
    static void selectTab(String name) {
        single = true;
        try {
            tab = Tab.valueOf(name);
        } catch (IllegalArgumentException unknown) {
            tab = Tab.VIDEOS;
        }
        page = 0;
        scroll = 0;
    }

    /** Opened from the remote or an unpowered screen: the full menu with every tab. */
    static void showAllTabs() { single = false; }

    @Override
    public void tick() {
        super.tick();
        Minecraft mc = Minecraft.getInstance();
        net.minecraft.core.BlockPos pos = ClientAccess.targetPos;
        if (mc.level == null || pos == null) return;
        net.minecraft.world.level.block.state.BlockState state = mc.level.getBlockState(pos);
        if (!state.is(com.vyndra.player.block.ModRegistry.SCREEN.get())) return;
        if (!com.vyndra.player.block.ScreenGroups.rectFor(mc.level, pos,
                state.getValue(com.vyndra.player.block.ScreenBlock.FACING)).powered) {
            ClientAccess.toast("The screen has no power");
            onClose();
        }
    }

    /** Glass look: the world (and the video on the screen) stays visible behind the menu. */
    @Override
    public void renderBackground(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // intentionally empty: no dark / blurred background
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    // ---- flat button ----

    private static final class FlatButton extends Button {
        boolean selected;

        FlatButton(Component message, OnPress onPress, int x, int y, int w, int h) {
            super(x, y, w, h, message, onPress, DEFAULT_NARRATION);
        }

        @Override
        public void renderWidget(GuiGraphics g, int mouseX, int mouseY, float partialTick) {
            int fill = ga(selected ? 0xE04C6BE8 : !active ? 0x70181A28 : isHoveredOrFocused() ? 0xE03F57B5 : 0xC02A2E4A);
            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), selected ? 0xFF8FA3FF : ga(LINE));
            g.fill(getX() + 1, getY() + 1, getX() + getWidth() - 1, getY() + getHeight() - 1, fill);
            Font font = Minecraft.getInstance().font;
            int color = active || selected ? 0xFFFFFFFF : 0xFF6E7088;
            int ty = getY() + (getHeight() - 8) / 2;
            if (font.width(getMessage()) <= getWidth() - 4) {
                g.drawCenteredString(font, getMessage(), getX() + getWidth() / 2, ty, color);
            } else {
                String s = font.plainSubstrByWidth(getMessage().getString(), getWidth() - 12) + "..";
                g.drawCenteredString(font, s, getX() + getWidth() / 2, ty, color);
            }
        }
    }

    private FlatButton flat(String label, Button.OnPress press, int x, int y, int w, int h) {
        FlatButton b = new FlatButton(Component.literal(label), press, x, y, w, h);
        addRenderableWidget(b);
        return b;
    }

    // ---- layout ----

    @Override
    protected void init() {
        panelW = Math.min(330, this.width - 12);
        panelH = Math.min(300, this.height - 8);
        panelX = (this.width - panelW) / 2;
        panelY = (this.height - panelH) / 2;
        int x = panelX + 8;
        int w = panelW - 16;
        notePos.clear();
        noteText.clear();
        labelY = -1;
        chanLabelY = -1;
        previewY = -1;
        countY = -1;

        flat("X", b -> onClose(), panelX + panelW - 22, panelY + 3, 18, 13);

        tabsY = panelY + 22;
        boolean settings = tab == Tab.SETTINGS;
        int arrows = settings ? 48 : 0;
        int tabW = (w - arrows - 12) / 4;
        if (single) { // the app's own name instead of the tabs
            FlatButton title = flat(tabName(), b -> { }, x, tabsY, w - arrows, 20);
            title.selected = true;
        } else {
            addTab("YouTube", Tab.YOUTUBE, x, tabsY, tabW);
            addTab("Videos", Tab.VIDEOS, x + tabW + 4, tabsY, tabW);
            addTab("Images", Tab.IMAGES, x + 2 * (tabW + 4), tabsY, tabW);
            addTab("Settings", Tab.SETTINGS, x + 3 * (tabW + 4), tabsY, tabW);
        }

        viewTop = tabsY + 26;
        viewBottom = panelY + panelH - 6;
        if (settings) buildSettings(x, w);
        else buildBrowser(x, viewTop, w);
    }

    private static String tabName() {
        return switch (tab) {
            case YOUTUBE -> "YouTube";
            case VIDEOS -> "Videos";
            case IMAGES -> "Images";
            case SETTINGS -> "Settings";
        };
    }

    private void addTab(String label, Tab target, int x, int y, int w) {
        FlatButton button = flat(label, b -> {
            if (tab == target) return;
            tab = target;
            page = 0;
            scroll = 0;
            rebuildWidgets();
        }, x, y, w, 20);
        button.selected = tab == target;
    }

    // ---- Videos / Images ----

    private void buildBrowser(int x, int y, int w) {
        boolean youtube = tab == Tab.YOUTUBE;
        files = youtube ? new ArrayList<>() : scanFiles(tab);
        pageSize = youtube ? 0 : Math.max(1, Math.min(6, (viewBottom - viewTop - 116) / 20));
        int pages = Math.max(1, (files.size() + Math.max(1, pageSize) - 1) / Math.max(1, pageSize));
        if (page >= pages) page = pages - 1;

        sourceBox = new EditBox(this.font, x, y, w, 20, Component.literal("Link or file"));
        sourceBox.setMaxLength(1024);
        sourceBox.setHint(Component.literal(youtube ? "Paste a YouTube link" : tab == Tab.IMAGES ? "Image link or file name" : "Video link or file name"));
        sourceBox.setValue(lastSource);
        sourceBox.setResponder(value -> lastSource = value);
        addRenderableWidget(sourceBox);
        y += 24;

        int quarter = (w - 12) / 4;
        if (tab == Tab.IMAGES) {
            flat("Show", b -> play(), x, y, (w - 4) / 2, 20);
            flat("Clear", b -> stopPressed(), x + (w - 4) / 2 + 4, y, (w - 4) / 2, 20);
        } else {
        flat("Play", b -> play(), x, y, quarter, 20);
        flat(pauseLabel(), b -> {
            if (ClientPlayback.isPaused()) ClientPlayback.resume();
            else ClientPlayback.pause();
            b.setMessage(Component.literal(pauseLabel()));
        }, x + quarter + 4, y, quarter, 20);
        flat("Stop", b -> stopPressed(), x + 2 * (quarter + 4), y, quarter, 20);
        flat(loopLabel(), b -> {
            lastLoop = !lastLoop;
            ClientPlayback.setLoop(lastLoop);
            b.setMessage(Component.literal(loopLabel()));
        }, x + 3 * (quarter + 4), y, quarter, 20);
        }
        y += 24;
        labelY = y;
        y += 14;

        if (youtube) {
            notePos.add(new int[] {x, y, w, 1});
            noteText.add("Experimental: works while YouTube allows it.");
            y += 13;
            notePos.add(new int[] {x, y, w, 1});
            noteText.add("If it fails, use a direct .mp4 link or a file.");
            y += 22;
        }
        String prefix = tab == Tab.IMAGES ? "images/" : "";
        int start = page * pageSize;
        for (int i = 0; i < pageSize; i++) {
            int index = start + i;
            if (index >= files.size()) break;
            String name = files.get(index);
            flat(shorten(name, w), b -> {
                sourceBox.setValue(prefix + name);
                lastSource = prefix + name;
            }, x, y + i * 20, w, 19);
        }
        y += pageSize * 20 + 2;

        int navW = 34;
        if (!youtube) {
        FlatButton prev = flat("<", b -> {
            page = Math.max(0, page - 1);
            rebuildWidgets();
        }, x, y, navW, 18);
        prev.active = page > 0;
        FlatButton next = flat(">", b -> {
            page++;
            rebuildWidgets();
        }, x + w - navW, y, navW, 18);
        next.active = page + 1 < pages;
        flat("Page " + (page + 1) + "/" + pages + "   Refresh", b -> rebuildWidgets(), x + navW + 4, y, w - 2 * navW - 8, 18);
        y += 22;
        }

        // channels: Shift + 1..9 with the remote plays them
        chanLabelY = y;
        y += 12;
        int cw = (w - 16) / 9;
        for (int n = 1; n <= 9; n++) {
            final int ch = n;
            boolean has = !Channels.get(n).isEmpty();
            Component label = has ? Component.literal(String.valueOf(n)).withStyle(ChatFormatting.GREEN)
                    : Component.literal(String.valueOf(n));
            FlatButton b = new FlatButton(label, btn -> assignChannel(ch), x + (n - 1) * (cw + 2), y, cw, 18);
            addRenderableWidget(b);
        }
    }

    private void assignChannel(int n) {
        String value = sourceBox.getValue().trim();
        if (value.isEmpty()) {
            ClientAccess.toast("Pick a file or type a link first, then press the channel number.");
            return;
        }
        Channels.set(n, value);
        ClientAccess.toast("Channel " + n + " = " + Channels.label(value) + "  (Shift + " + n + " with the remote)");
        rebuildWidgets();
    }

    // ---- Settings (scrollable) ----

    private boolean vis(int y, int h) {
        return y >= viewTop && y + h <= viewBottom;
    }

    private int section(int x, int y, int w, String title) {
        notePos.add(new int[] {x, y, w, 0});
        noteText.add(title);
        return y + 14;
    }

    private int info(int x, int y, int w, String text) {
        notePos.add(new int[] {x, y, w, 1});
        noteText.add(text);
        return y + 13;
    }

    private void buildSettings(int x, int w) {
        int half = (w - 4) / 2;
        int y = viewTop - scroll;

        String state = switch (ScreenContent.mode()) {
            case VIDEO -> "Playing";
            case PATTERN -> "Test pattern";
            case IDLE -> "Stopped";
        };
        y = info(x, y, w, "Status: " + state + (ClientPlayback.isPaused() ? " (paused)" : ""));

        y = section(x, y, w, "Picture");
        if (vis(y, 20)) flat(fillLabel(), b -> {
            ScreenContent.setFill(!ScreenContent.fill());
            b.setMessage(Component.literal(fillLabel()));
        }, x, y, w, 20);
        y += ROW;
        if (vis(y, 20)) {
            flat(smoothLabel(), b -> {
                ScreenContent.setSmooth(!ScreenContent.smooth());
                b.setMessage(Component.literal(smoothLabel()));
            }, x, y, half, 20);
            flat(loopLabel(), b -> {
                lastLoop = !lastLoop;
                ClientPlayback.setLoop(lastLoop);
                b.setMessage(Component.literal(loopLabel()));
            }, x + half + 4, y, half, 20);
        }
        y += ROW;
        if (vis(y, 20)) addRenderableWidget(new BrightnessSlider(x, y, w, 20));
        y += ROW;
        if (vis(y, 20)) flat(glassLabel(), b -> {
            glass = (glass + 1) % 3;
            rebuildWidgets();
        }, x, y, w, 20);
        y += ROW + 4;

        y = section(x, y, w, "Sound");
        if (vis(y, 20)) {
            flat(soundLabel(), b -> {
                ScreenContent.setSound(!ScreenContent.sound());
                if (ScreenContent.sound()) ClientPlayback.soundTurnedOn();
                b.setMessage(Component.literal(soundLabel()));
            }, x, y, half, 20);
            flat(spatialLabel(), b -> {
                ScreenContent.setSpatial(!ScreenContent.spatial());
                b.setMessage(Component.literal(spatialLabel()));
            }, x + half + 4, y, half, 20);
        }
        y += ROW;
        if (vis(y, 20)) addRenderableWidget(new VolumeSlider(x, y, w, 20));
        y += ROW + 4;

        y = section(x, y, w, "Playback");
        if (vis(y, 20)) flat(modeLabel(), b -> {
            shareMode = !shareMode;
            b.setMessage(Component.literal(modeLabel()));
        }, x, y, w, 20);
        y += ROW;
        if (vis(y, 20)) {
            flat("Test pattern", b -> ClientPlayback.play("pattern", false), x, y, half, 20);
            flat("Stop", b -> ClientPlayback.stop(), x + half + 4, y, half, 20);
        }
        y += ROW + 4;

        com.vyndra.player.block.ScreenBlockEntity be = targetBe();
        y = section(x, y, w, "Screen");
        if (be != null) y = info(x, y, w, "Owner: " + (be.ownerName().isEmpty() ? "nobody yet" : be.ownerName()));
        if (vis(y, 18)) {
            nameBox = new EditBox(this.font, x, y, w - 70, 18, Component.literal("Screen name"));
            nameBox.setMaxLength(24);
            nameBox.setHint(Component.literal("Screen name"));
            nameBox.setValue(nameText != null ? nameText : (be == null ? "" : be.name()));
            nameBox.setResponder(value -> nameText = value);
            addRenderableWidget(nameBox);
            flat("Rename", b -> renamePressed(), x + w - 66, y, 66, 18);
        }
        y += 22;
        y = buildSizeSection(x, y, w, be);

        maxScroll = Math.max(0, (y + scroll) - viewBottom);
        if (scroll > maxScroll) {
            scroll = maxScroll;
            rebuildWidgets();
            return;
        }
        FlatButton up = flat("^", b -> scrollBy(-ROW * 2), x + w - 44, tabsY, 20, 20);
        up.active = scroll > 0;
        FlatButton down = flat("v", b -> scrollBy(ROW * 2), x + w - 22, tabsY, 20, 20);
        down.active = scroll < maxScroll;
    }

    // ---- Size: resize / remove a whole screen, with a 2D preview ----

    private boolean mayModify(com.vyndra.player.block.ScreenBlockEntity be) {
        Minecraft mc = Minecraft.getInstance();
        if (be == null || mc.player == null) return false;
        return be.owner() == null || be.owner().equals(mc.player.getUUID())
                || com.vyndra.player.block.ScreenAccess.clientIsOp.getAsBoolean();
    }

    private EditBox numberBox(int x, int y, int w, int value, java.util.function.IntConsumer setter) {
        EditBox box = new EditBox(this.font, x, y, w, 18, Component.literal("number"));
        box.setMaxLength(2);
        box.setFilter(text -> text.matches("\\d{0,2}"));
        box.setValue(String.valueOf(value));
        box.setResponder(text -> {
            try {
                setter.accept(text.isEmpty() ? 0 : Integer.parseInt(text));
            } catch (NumberFormatException ignored) {
                setter.accept(0);
            }
        });
        addRenderableWidget(box);
        return box;
    }

    private int buildSizeSection(int x, int y, int w, com.vyndra.player.block.ScreenBlockEntity be) {
        int curW = ClientAccess.tuMax - ClientAccess.tuMin + 1;
        int curH = ClientAccess.tvMax - ClientAccess.tvMin + 1;
        boolean haveRect = be != null && ClientAccess.targetPos != null && curW > 0 && curH > 0;
        boolean mine = mayModify(be);
        y = section(x, y, w, "Size");
        if (!haveRect) return info(x, y, w, "Open this menu from a screen to resize it.");
        y = info(x, y, w, "Now: " + curW + " x " + curH + "  (width x height)");
        if (vis(y, 18)) {
            numberBox(x, y, 40, newW, v -> newW = v);
            notePos.add(new int[] {x + 46, y + 4, 10, 1});
            noteText.add("x");
            numberBox(x + 58, y, 40, newH, v -> newH = v);
            FlatButton apply = flat("Apply", b -> applyResize(curW, curH), x + w - 72, y, 72, 18);
            apply.active = mine;
        }
        y += 22;
        if (vis(y, 18)) {
            flat("Keep this corner: " + anchorLabel(), b -> {
                anchor = (anchor + 1) % 4;
                rebuildWidgets();
            }, x, y, w, 18);
        }
        y += 22;
        previewY = y;
        y += 66;
        countY = y;
        y += 15;
        if (vis(y, 20)) {
            FlatButton remove = flat(removeArmed ? "CONFIRM: remove the whole screen" : "Remove whole screen",
                    b -> removePressed(), x, y, w, 20);
            remove.active = mine;
        }
        return y + ROW;
    }

    private static String anchorLabel() {
        return ((anchor & 2) == 0 ? "bottom" : "top") + "-" + ((anchor & 1) == 0 ? "left" : "right");
    }

    private void applyResize(int curW, int curH) {
        int max = com.vyndra.player.block.ScreenBuilder.MAX_SIDE;
        if (newW < 1 || newH < 1 || newW > max || newH > max || newW * newH > com.vyndra.player.block.ScreenBuilder.MAX_CELLS) {
            ClientAccess.toast("Size must be 1 to " + max + " (at most " + com.vyndra.player.block.ScreenBuilder.MAX_CELLS + " panels).");
            return;
        }
        if (newW == curW && newH == curH) {
            ClientAccess.toast("That is already the size.");
            return;
        }
        sendBuild(com.vyndra.player.block.ScreenBuilder.OP_RESIZE, newW, newH);
        onClose();
    }

    private void removePressed() {
        if (!removeArmed) {
            removeArmed = true;
            rebuildWidgets();
            return;
        }
        sendBuild(com.vyndra.player.block.ScreenBuilder.OP_REMOVE, 0, 0);
        onClose();
    }

    private static void sendBuild(int op, int w, int h) {
        if (ClientAccess.targetPos == null) return;
        net.neoforged.neoforge.network.PacketDistributor.sendToServer(new com.vyndra.player.network.ScreenBuildPayload(
                op, ClientAccess.targetPos, ClientAccess.targetPos, anchor,
                ClientAccess.tuMin, ClientAccess.tuMax, ClientAccess.tvMin, ClientAccess.tvMax, w, h));
    }

    /** The 2D preview: green = stays, red = will be removed (the screen comes back to you), blue = new panel. */
    private void drawSizePreview(GuiGraphics g) {
        if (previewY < 0) return;
        int oUMin = ClientAccess.tuMin, oUMax = ClientAccess.tuMax, oVMin = ClientAccess.tvMin, oVMax = ClientAccess.tvMax;
        int curW = oUMax - oUMin + 1, curH = oVMax - oVMin + 1;
        int nw = Math.max(0, newW), nh = Math.max(0, newH);
        int nUMin = (anchor & 1) == 0 ? oUMin : oUMax - nw + 1;
        int nUMax = nUMin + nw - 1;
        int nVMin = (anchor & 2) == 0 ? oVMin : oVMax - nh + 1;
        int nVMax = nVMin + nh - 1;
        int uLo = Math.min(oUMin, nUMin), uHi = Math.max(oUMax, nUMax);
        int vLo = Math.min(oVMin, nVMin), vHi = Math.max(oVMax, nVMax);
        int cols = uHi - uLo + 1, rows = vHi - vLo + 1;
        int x = panelX + 8, w = panelW - 16;
        int areaH = 62;
        int cell = Math.max(1, Math.min(10, Math.min(w / Math.max(1, cols), areaH / Math.max(1, rows))));
        int ox = x + (w - cols * cell) / 2;
        g.enableScissor(panelX + 2, viewTop, panelX + panelW - 2, viewBottom);
        g.fill(x, previewY, x + w, previewY + areaH + 2, 0x60000000);
        int keep = 0, remove = 0, add = 0;
        for (int u = uLo; u <= uHi; u++) {
            for (int v = vLo; v <= vHi; v++) {
                boolean old = u >= oUMin && u <= oUMax && v >= oVMin && v <= oVMax;
                boolean fresh = nw > 0 && nh > 0 && u >= nUMin && u <= nUMax && v >= nVMin && v <= nVMax;
                int color;
                if (old && fresh) { color = 0xFF3FBF5F; keep++; }
                else if (old) { color = 0xFFE04848; remove++; }
                else if (fresh) { color = 0xFF4C8BFF; add++; }
                else continue;
                int px = ox + (u - uLo) * cell, py = previewY + 1 + (vHi - v) * cell; // top row = highest v
                g.fill(px, py, px + cell, py + cell, color);
                if (cell >= 4) g.fill(px, py, px + cell, py + 1, 0x40000000);
            }
        }
        Minecraft mc = Minecraft.getInstance();
        boolean creative = mc.player != null && mc.player.getAbilities().instabuild;
        int have = mc.player == null ? 0 : com.vyndra.player.block.ScreenBuilder.countItems(mc.player);
        boolean enough = creative || have + remove >= add;
        String text = "Keep " + keep + "   Remove " + remove + (creative ? "" : " (+" + remove + " back)")
                + "   Add " + add + (creative ? "" : " (have " + have + ")");
        if (countY >= viewTop && countY + 10 <= viewBottom) {
            g.drawString(this.font, shorten(text, w), x, countY + 2, enough ? 0xFFAAB0C8 : 0xFFFF7777);
        }
        g.disableScissor();
    }

    private void scrollBy(int delta) {
        int next = Math.max(0, Math.min(maxScroll, scroll + delta));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == Tab.SETTINGS && maxScroll > 0 && scrollY != 0.0) {
            scrollBy(scrollY > 0 ? -ROW : ROW);
            return true;
        }
        return super.mouseScrolled(mouseX, mouseY, scrollX, scrollY);
    }

    private com.vyndra.player.block.ScreenBlockEntity targetBe() {
        Minecraft mc = Minecraft.getInstance();
        if (mc.level == null || ClientAccess.targetPos == null) return null;
        return ClientAccess.entity(mc.level, ClientAccess.targetPos);
    }

    private void renamePressed() {
        com.vyndra.player.block.ScreenBlockEntity be = targetBe();
        if (be == null) {
            ClientAccess.toast("Open this menu from a screen to rename it.");
            return;
        }
        if (!ClientAccess.canControl(be)) {
            ClientAccess.denied(be);
            return;
        }
        ClientAccess.sendTarget(com.vyndra.player.block.ScreenAccess.ACTION_RENAME, nameBox.getValue());
    }

    private static String modeLabel() {
        return shareMode ? "Mode: SHARED (everyone sees it)" : "Mode: LOCAL (only me)";
    }

    private static final class VolumeSlider extends AbstractSliderButton {
        VolumeSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty(), ScreenContent.volume());
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal("Volume: " + Math.round(this.value * 100) + "%"));
        }

        @Override
        protected void applyValue() {
            ScreenContent.setVolume((float) this.value);
        }
    }

    private static final class BrightnessSlider extends AbstractSliderButton {
        BrightnessSlider(int x, int y, int w, int h) {
            super(x, y, w, h, Component.empty(), (ScreenContent.brightness() - 0.2) / 0.8);
            updateMessage();
        }

        @Override
        protected void updateMessage() {
            setMessage(Component.literal("Brightness: " + Math.round((0.2 + this.value * 0.8) * 100) + "%"));
        }

        @Override
        protected void applyValue() {
            ScreenContent.setBrightness((float) (0.2 + this.value * 0.8));
        }
    }

    // ---- actions / labels ----

    private void play() {
        String value = sourceBox.getValue().trim();
        if (value.isEmpty()) return;
        lastSource = value;
        if (shareMode) {
            String lower = value.toLowerCase(Locale.ROOT);
            if (!lower.startsWith("http://") && !lower.startsWith("https://")) {
                Minecraft.getInstance().player.displayClientMessage(
                        Component.literal("[VYNDRA] Shared mode needs a link (http/https)."), false);
                return;
            }
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    new com.vyndra.player.network.ShareRequestPayload(value, lastLoop));
            return;
        }
        ClientPlayback.play(value, lastLoop);
    }

    private static void stopPressed() {
        if (shareMode) {
            net.neoforged.neoforge.network.PacketDistributor.sendToServer(
                    com.vyndra.player.network.ShareStopPayload.INSTANCE);
        }
        ClientPlayback.stop();
    }

    private static String pauseLabel() {
        return ClientPlayback.isPaused() ? "Resume" : "Pause";
    }

    private static String loopLabel() {
        return lastLoop ? "Loop: ON" : "Loop: OFF";
    }

    private static String fillLabel() {
        return ScreenContent.fill() ? "Picture: fill whole screen" : "Picture: keep aspect ratio";
    }

    private static String glassLabel() {
        return "Menu look: " + (glass == 0 ? "Glass (see through)" : glass == 1 ? "Semi" : "Solid");
    }

    private static String soundLabel() {
        return ScreenContent.sound() ? "Sound: ON" : "Sound: OFF";
    }

    private static String spatialLabel() {
        return ScreenContent.spatial() ? "3D sound (next play)" : "Flat stereo (next play)";
    }

    private static String smoothLabel() {
        return ScreenContent.smooth() ? "Smooth" : "Pixelated";
    }

    // ---- drawing ----

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        float t = Math.min(1f, (System.currentTimeMillis() - openedAt) / 220f);
        float eased = 1f - (1f - t) * (1f - t) * (1f - t);
        graphics.pose().pushPose();
        graphics.pose().translate(0f, (1f - eased) * 14f, 0f);
        renderPanel(graphics, mouseX, mouseY, partialTick);
        graphics.pose().popPose();
    }

    private void renderPanel(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, LINE);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, bg());
        graphics.fill(panelX, panelY, panelX + panelW, panelY + 19, bar());
        graphics.fill(panelX, panelY + 19, panelX + panelW, panelY + 20, ACCENT);

        com.vyndra.player.block.ScreenBlockEntity owner = targetBe();
        String heading = owner == null ? "VYNDRA Screen" : owner.title();
        graphics.drawString(this.font, shorten(heading, panelW - 40), panelX + 8, panelY + 6, 0xFFFFFFFF);

        int x = panelX + 8;
        for (int i = 0; i < notePos.size(); i++) {
            int[] p = notePos.get(i);
            if (p[1] < viewTop || p[1] + 11 > viewBottom) continue;
            String text = noteText.get(i);
            if (p[3] == 0) {
                graphics.drawString(this.font, text, p[0], p[1] + 2, 0xFF8FA3FF);
                graphics.fill(p[0] + this.font.width(text) + 6, p[1] + 6, p[0] + p[2], p[1] + 7, LINE);
            } else {
                graphics.drawString(this.font, shorten(text, p[2]), p[0], p[1] + 1, 0xFFAAB0C8);
            }
        }
        if (tab == Tab.SETTINGS) drawSizePreview(graphics);
        if (tab != Tab.SETTINGS) {
            String state = switch (ScreenContent.mode()) {
                case VIDEO -> "Playing";
                case PATTERN -> "Test pattern";
                case IDLE -> "Stopped";
            };
            String current = ClientPlayback.currentSource();
            String label = (tab == Tab.YOUTUBE ? "YouTube" : tab == Tab.IMAGES ? "Images (" + files.size() + ")" : "Videos (" + files.size() + ")") + " - " + state
                    + (current.isEmpty() ? "" : ": " + current);
            if (labelY >= 0) graphics.drawString(this.font, shorten(label, panelW - 16), x, labelY + 3, 0xFF77DD77);
            if (chanLabelY >= 0) {
                graphics.drawString(this.font, shorten("Save as channel (Shift + 1-9 with the remote):", panelW - 16),
                        x, chanLabelY + 1, 0xFFAAB0C8);
            }
        }
        super.render(graphics, mouseX, mouseY, partialTick);
    }

    // ---- helpers ----

    private String shorten(String name, int width) {
        int max = Math.max(10, width / 6 - 2);
        return name.length() <= max ? name : name.substring(0, max - 3) + "...";
    }

    private static List<String> scanFiles(Tab which) {
        List<String> result = new ArrayList<>();
        String[] extensions = which == Tab.IMAGES ? IMAGE_EXT : VIDEO_EXT;
        Path base = Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video");
        Path dir = base.resolve(which == Tab.IMAGES ? "images" : "videos");
        try {
            Files.createDirectories(base.resolve("videos"));
            Files.createDirectories(base.resolve("images"));
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .filter(name -> {
                            String lower = name.toLowerCase(Locale.ROOT);
                            for (String ext : extensions) if (lower.endsWith(ext)) return true;
                            return false;
                        })
                        .sorted(String.CASE_INSENSITIVE_ORDER)
                        .forEach(result::add);
            }
        } catch (IOException | RuntimeException ignored) {
            // folder unreadable: show an empty list
        }
        return result;
    }
}
