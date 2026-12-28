package com.vyndra.player.client;

import net.minecraft.client.Minecraft;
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

/** Right-click menu of a VYNDRA Screen: Videos / Images / Settings tabs. */
public class ScreenGui extends Screen {
    private enum Tab { VIDEOS, IMAGES, SETTINGS }

    private static final int PAGE_SIZE = 4;
    private static final String[] VIDEO_EXT = {".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".gif"};
    private static final String[] IMAGE_EXT = {".png", ".jpg", ".jpeg", ".webp", ".bmp"};
    static final int[][] QUALITIES = {{640, 360}, {854, 480}, {1280, 720}, {1920, 1080}};

    private static Tab tab = Tab.VIDEOS;
    private static String lastSource = "";
    static boolean lastLoop = false;
    private static boolean shareMode = false;
    private static int page = 0;

    private EditBox sourceBox;
    private EditBox nameBox;
    private int chanLabelY = -1;
    private List<String> files = new ArrayList<>();
    private int panelX, panelY, panelW, panelH;

    public ScreenGui() {
        super(Component.literal("VYNDRA Screen"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        panelW = Math.min(320, this.width - 16);
        panelH = 304;
        panelX = (this.width - panelW) / 2;
        panelY = Math.max(4, (this.height - panelH) / 2);
        int x = panelX + 8;
        int w = panelW - 16;
        int y = panelY + 16;

        // tabs
        int tabW = (w - 8) / 3;
        addTab("Videos", Tab.VIDEOS, x, y, tabW);
        addTab("Images", Tab.IMAGES, x + tabW + 4, y, tabW);
        addTab("Settings", Tab.SETTINGS, x + 2 * (tabW + 4), y, tabW);
        y += 26;

        if (tab == Tab.SETTINGS) {
            buildSettings(x, y, w);
        } else {
            buildBrowser(x, y, w);
        }

        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(x, panelY + panelH - 28, w, 20).build());
    }

    private void addTab(String label, Tab target, int x, int y, int w) {
        Button button = Button.builder(Component.literal(label), b -> {
            tab = target;
            page = 0;
            rebuildWidgets();
        }).bounds(x, y, w, 20).build();
        button.active = tab != target;
        addRenderableWidget(button);
    }

    // ---- Videos / Images ----

    private void buildBrowser(int x, int y, int w) {
        files = scanFiles(tab);
        int pages = Math.max(1, (files.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= pages) page = pages - 1;

        sourceBox = new EditBox(this.font, x, y, w, 20, Component.literal("Link or file"));
        sourceBox.setMaxLength(1024);
        sourceBox.setHint(Component.literal(tab == Tab.IMAGES ? "Image link or file name" : "Video link or file name"));
        sourceBox.setValue(lastSource);
        sourceBox.setResponder(value -> lastSource = value);
        addRenderableWidget(sourceBox);
        y += 24;

        int quarter = (w - 12) / 4;
        addRenderableWidget(Button.builder(Component.literal("Play"), b -> play())
                .bounds(x, y, quarter, 20).build());
        addRenderableWidget(Button.builder(pauseLabel(), b -> {
                    if (ClientPlayback.isPaused()) ClientPlayback.resume();
                    else ClientPlayback.pause();
                    b.setMessage(pauseLabel());
                })
                .bounds(x + quarter + 4, y, quarter, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Stop"), b -> stopPressed())
                .bounds(x + 2 * (quarter + 4), y, quarter, 20).build());
        addRenderableWidget(Button.builder(loopLabel(), b -> {
                    lastLoop = !lastLoop;
                    b.setMessage(loopLabel());
                })
                .bounds(x + 3 * (quarter + 4), y, quarter, 20).build());
        y += 34; // room for the list label

        String prefix = tab == Tab.IMAGES ? "images/" : "";
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = start + i;
            if (index >= files.size()) break;
            String name = files.get(index);
            addRenderableWidget(Button.builder(Component.literal(shorten(name, w)), b -> {
                        sourceBox.setValue(prefix + name);
                        lastSource = prefix + name;
                    })
                    .bounds(x, y + i * 20, w, 19).build());
        }
        y += PAGE_SIZE * 20 + 2;

        int navW = 34;
        Button prev = Button.builder(Component.literal("<"), b -> {
            page = Math.max(0, page - 1);
            rebuildWidgets();
        }).bounds(x, y, navW, 18).build();
        prev.active = page > 0;
        addRenderableWidget(prev);
        Button next = Button.builder(Component.literal(">"), b -> {
            page++;
            rebuildWidgets();
        }).bounds(x + w - navW, y, navW, 18).build();
        next.active = page + 1 < pages;
        addRenderableWidget(next);
        addRenderableWidget(Button.builder(Component.literal("Refresh"), b -> rebuildWidgets())
                .bounds(x + navW + 4, y, w - 2 * navW - 8, 18).build());

        // channels: Shift + 1..9 with the remote plays them
        y += 24;
        chanLabelY = y;
        y += 11;
        int cw = (w - 16) / 9;
        for (int n = 1; n <= 9; n++) {
            final int ch = n;
            boolean has = !Channels.get(n).isEmpty();
            addRenderableWidget(Button.builder(Component.literal(has ? "\u00a7a" + n : String.valueOf(n)), b -> assignChannel(ch))
                    .bounds(x + (n - 1) * (cw + 2), y, cw, 18).build());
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

    // ---- Settings ----

    private void buildSettings(int x, int y, int w) {
        int half = (w - 4) / 2;
        addRenderableWidget(Button.builder(qualityLabel(), b -> {
                    int i = (qualityIndex() + 1) % QUALITIES.length;
                    ClientPlayback.setResolution(QUALITIES[i][0], QUALITIES[i][1]);
                    b.setMessage(qualityLabel());
                })
                .bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(fillLabel(), b -> {
                    ScreenContent.setFill(!ScreenContent.fill());
                    b.setMessage(fillLabel());
                })
                .bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(smoothLabel(), b -> {
                    ScreenContent.setSmooth(!ScreenContent.smooth());
                    b.setMessage(smoothLabel());
                })
                .bounds(x, y, half, 20).build());
        addRenderableWidget(Button.builder(loopLabel(), b -> {
                    lastLoop = !lastLoop;
                    b.setMessage(loopLabel());
                })
                .bounds(x + half + 4, y, half, 20).build());
        y += 24;
        addRenderableWidget(new BrightnessSlider(x, y, w, 20));
        y += 24;
        addRenderableWidget(new VolumeSlider(x, y, w, 20));
        y += 24;
        addRenderableWidget(Button.builder(soundLabel(), b -> {
                    ScreenContent.setSound(!ScreenContent.sound());
                    b.setMessage(soundLabel());
                })
                .bounds(x, y, half, 20).build());
        addRenderableWidget(Button.builder(spatialLabel(), b -> {
                    ScreenContent.setSpatial(!ScreenContent.spatial());
                    b.setMessage(spatialLabel());
                })
                .bounds(x + half + 4, y, half, 20).build());
        y += 28;
        addRenderableWidget(Button.builder(modeLabel(), b -> {
                    shareMode = !shareMode;
                    b.setMessage(modeLabel());
                })
                .bounds(x, y, w, 20).build());
        y += 24;
        addRenderableWidget(Button.builder(Component.literal("Test pattern"), b -> ClientPlayback.play("pattern", false))
                .bounds(x, y, half, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Stop"), b -> ClientPlayback.stop())
                .bounds(x + half + 4, y, half, 20).build());
        y += 24;
        com.vyndra.player.block.ScreenBlockEntity be = targetBe();
        nameBox = new EditBox(this.font, x, y, w - 70, 18, Component.literal("Screen name"));
        nameBox.setMaxLength(24);
        nameBox.setHint(Component.literal("Screen name"));
        nameBox.setValue(be == null ? "" : be.name());
        addRenderableWidget(nameBox);
        addRenderableWidget(Button.builder(Component.literal("Rename"), b -> renamePressed())
                .bounds(x + w - 66, y, 66, 18).build());
    }

    private static Component modeLabel() {
        return Component.literal(shareMode ? "Mode: SHARED (everyone sees it)" : "Mode: LOCAL (only me)");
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
            String lower = value.toLowerCase(java.util.Locale.ROOT);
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

    private static Component pauseLabel() {
        return Component.literal(ClientPlayback.isPaused() ? "Resume" : "Pause");
    }

    private static Component loopLabel() {
        return Component.literal(lastLoop ? "Loop:ON" : "Loop:OFF");
    }

    static int qualityIndex() {
        int best = 1;
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i][1] == ClientPlayback.height()) best = i;
        return best;
    }

    private static Component qualityLabel() {
        return Component.literal("Quality (applies on next Play): " + QUALITIES[qualityIndex()][1] + "p");
    }

    private static Component fillLabel() {
        return Component.literal(ScreenContent.fill() ? "Picture: fill whole screen" : "Picture: keep aspect ratio");
    }

    private static Component soundLabel() {
        return Component.literal(ScreenContent.sound() ? "Sound: ON" : "Sound: OFF");
    }

    private static Component spatialLabel() {
        return Component.literal(ScreenContent.spatial() ? "3D sound (next play)" : "Flat stereo (next play)");
    }

    private static Component smoothLabel() {
        return Component.literal(ScreenContent.smooth() ? "Smooth" : "Pixelated");
    }

    // ---- drawing ----

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        // panel background with a thin border
        graphics.fill(panelX - 1, panelY - 1, panelX + panelW + 1, panelY + panelH + 1, 0xFF5A5A66);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + panelH, 0xE6121218);
        graphics.fill(panelX, panelY, panelX + panelW, panelY + 14, 0xFF23233A);

        super.render(graphics, mouseX, mouseY, partialTick);

        com.vyndra.player.block.ScreenBlockEntity owner = targetBe();
        String heading = owner == null ? "VYNDRA Screen" : "VYNDRA - " + owner.title();
        graphics.drawCenteredString(this.font, shorten(heading, panelW - 16), this.width / 2, panelY + 3, 0xFFFFFFFF);

        int x = panelX + 8;
        String state = switch (ScreenContent.mode()) {
            case VIDEO -> "Playing";
            case PATTERN -> "Test pattern";
            case IDLE -> "Stopped";
        };
        String current = ClientPlayback.currentSource();
        if (tab == Tab.SETTINGS) {
            graphics.drawString(this.font, "Status: " + state + (ClientPlayback.isPaused() ? " (paused)" : ""), x, panelY + panelH - 40, 0xFFAAAAAA);
        } else {
            if (chanLabelY >= 0) {
                graphics.drawString(this.font, "Save as channel (Shift + 1-9 with the remote):", x, chanLabelY, 0xFFAAAAAA);
            }
            int labelY = panelY + 16 + 26 + 24 + 24 - 2;
            String label = (tab == Tab.IMAGES ? "Images" : "Videos") + " (" + files.size() + ")  -  " + state;
            graphics.drawString(this.font, label, x, labelY + 4, 0xFFAAAAAA);
            if (!current.isEmpty()) {
                graphics.drawString(this.font, shorten("Now: " + current, panelW - 16), x, panelY + panelH - 38, 0xFF77DD77);
            }
        }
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
