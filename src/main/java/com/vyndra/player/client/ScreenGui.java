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
    private enum Tab { VIDEOS, IMAGES, SETTINGS }

    private static final String[] VIDEO_EXT = {".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".gif"};
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp"};
    static final int[][] QUALITIES = {{640, 360}, {854, 480}, {1280, 720}, {1920, 1080}};

    private static final int ACCENT = 0xFF4C6BE8, BG = 0xF2101119, BAR = 0xFF1B1E36, LINE = 0xFF3B4170;
    private static final int ROW = 24;

    private static Tab tab = Tab.VIDEOS;
    private static String lastSource = "";
    static boolean lastLoop = false;
    private static boolean shareMode = false;
    private static int page = 0;
    private static int scroll = 0;
    private static String nameText = null;

    private EditBox sourceBox;
    private EditBox nameBox;
    private List<String> files = new ArrayList<>();
    private int panelX, panelY, panelW, panelH, viewTop, viewBottom, pageSize, maxScroll, tabsY;
    private int labelY = -1, chanLabelY = -1;
    /** x, y, width, kind (0 = section title, 1 = info line) and their texts, drawn in render(). */
    private final List<int[]> notePos = new ArrayList<>();
    private final List<String> noteText = new ArrayList<>();

    public ScreenGui() {
        super(Component.literal("VYNDRA Screen"));
        scroll = 0;
        nameText = null;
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
            int fill = selected ? ACCENT : !active ? 0xFF181A28 : isHoveredOrFocused() ? 0xFF3F57B5 : 0xFF2A2E4A;
            g.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(), selected ? 0xFF8FA3FF : LINE);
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

        flat("X", b -> onClose(), panelX + panelW - 22, panelY + 3, 18, 13);

        tabsY = panelY + 22;
        boolean settings = tab == Tab.SETTINGS;
        int arrows = settings ? 48 : 0;
        int tabW = (w - arrows - 8) / 3;
        addTab("Videos", Tab.VIDEOS, x, tabsY, tabW);
        addTab("Images", Tab.IMAGES, x + tabW + 4, tabsY, tabW);
        addTab("Settings", Tab.SETTINGS, x + 2 * (tabW + 4), tabsY, tabW);

        viewTop = tabsY + 26;
        viewBottom = panelY + panelH - 6;
        if (settings) buildSettings(x, w);
        else buildBrowser(x, viewTop, w);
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
        files = scanFiles(tab);
        pageSize = Math.max(1, Math.min(6, (viewBottom - viewTop - 116) / 20));
        int pages = Math.max(1, (files.size() + pageSize - 1) / pageSize);
        if (page >= pages) page = pages - 1;

        sourceBox = new EditBox(this.font, x, y, w, 20, Component.literal("Link or file"));
        sourceBox.setMaxLength(1024);
        sourceBox.setHint(Component.literal(tab == Tab.IMAGES ? "Image link or file name" : "Video link or file name"));
        sourceBox.setValue(lastSource);
        sourceBox.setResponder(value -> lastSource = value);
        addRenderableWidget(sourceBox);
        y += 24;

        int quarter = (w - 12) / 4;
        flat("Play", b -> play(), x, y, quarter, 20);
        flat(pauseLabel(), b -> {
            if (ClientPlayback.isPaused()) ClientPlayback.resume();
            else ClientPlayback.pause();
            b.setMessage(Component.literal(pauseLabel()));
        }, x + quarter + 4, y, quarter, 20);
        flat("Stop", b -> stopPressed(), x + 2 * (quarter + 4), y, quarter, 20);
        flat(loopLabel(), b -> {
            lastLoop = !lastLoop;
            b.setMessage(Component.literal(loopLabel()));
        }, x + 3 * (quarter + 4), y, quarter, 20);
        y += 24;
        labelY = y;
        y += 14;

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
        if (vis(y, 20)) flat(qualityLabel(), b -> {
            int i = (qualityIndex() + 1) % QUALITIES.length;
            ClientPlayback.setResolution(QUALITIES[i][0], QUALITIES[i][1]);
            b.setMessage(Component.literal(qualityLabel()));
        }, x, y, w, 20);
        y += ROW;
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
                b.setMessage(Component.literal(loopLabel()));
            }, x + half + 4, y, half, 20);
        }
        y += ROW;
        if (vis(y, 20)) addRenderableWidget(new BrightnessSlider(x, y, w, 20));
        y += ROW + 4;

        y = section(x, y, w, "Sound");
        if (vis(y, 20)) {
            flat(soundLabel(), b -> {
                ScreenContent.setSound(!ScreenContent.sound());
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

    private void scrollBy(int delta) {
        int next = Math.max(0, Math.min(maxScroll, scroll + delta));
        if (next != scroll) {
            scroll = next;
            rebuildWidgets();
        }
    }

    @Override
    public boolean mouseScrolled(double mouseX, double mouseY, double scrollX, double scrollY) {
        if (tab == Tab.SETTINGS && maxScroll > 0) {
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

    static int qualityIndex() {
        int best = 1;
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i][1] == ClientPlayback.height()) best = i;
        return best;
    }

    private static String qualityLabel() {
        return "Quality: " + QUALITIES[qualityIndex()][1] + "p (next Play)";
    }

    private static String fillLabel() {
        return ScreenContent.fill() ? "Picture: fill whole screen" : "Picture: keep aspect ratio";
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
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, LINE);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, BG);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + 19, BAR);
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
        if (tab != Tab.SETTINGS) {
            String state = switch (ScreenContent.mode()) {
                case VIDEO -> "Playing";
                case PATTERN -> "Test pattern";
                case IDLE -> "Stopped";
            };
            String current = ClientPlayback.currentSource();
            String label = (tab == Tab.IMAGES ? "Images" : "Videos") + " (" + files.size() + ") - " + state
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
