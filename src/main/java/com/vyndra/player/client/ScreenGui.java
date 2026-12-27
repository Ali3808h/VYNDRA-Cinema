package com.vyndra.player.client;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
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

/** Right-click menu of a VYNDRA Screen: link or local file, play / stop / loop, list of local videos. */
public class ScreenGui extends Screen {
    private static final int PAGE_SIZE = 3;
    private static final String[] EXTENSIONS = {".mp4", ".mkv", ".webm", ".mov", ".avi", ".m4v", ".gif", ".png", ".jpg", ".jpeg", ".webp", ".bmp"};

    private static String lastSource = "";
    private static boolean lastLoop = false;
    private static int page = 0;

    private EditBox sourceBox;
    private List<String> files = new ArrayList<>();
    private int top;

    public ScreenGui() {
        super(Component.literal("VYNDRA Screen"));
    }

    @Override
    public boolean isPauseScreen() {
        return false;
    }

    @Override
    protected void init() {
        files = scanFiles();
        int pages = Math.max(1, (files.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        if (page >= pages) page = pages - 1;

        int w = Math.min(300, this.width - 20);
        int x = (this.width - w) / 2;
        top = Math.max(4, (this.height - 265) / 2);
        int y = top + 14;

        sourceBox = new EditBox(this.font, x, y, w, 20, Component.literal("Video link or file name"));
        sourceBox.setMaxLength(1024);
        sourceBox.setHint(Component.literal("http://link.mp4  or  file name"));
        sourceBox.setValue(lastSource);
        sourceBox.setResponder(value -> lastSource = value);
        addRenderableWidget(sourceBox);
        setInitialFocus(sourceBox);

        y += 24;
        int third = (w - 8) / 3;
        addRenderableWidget(Button.builder(Component.literal("Play"), b -> play())
                .bounds(x, y, third, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Stop"), b -> ClientPlayback.stop())
                .bounds(x + third + 4, y, third, 20).build());
        addRenderableWidget(Button.builder(loopLabel(), b -> {
                    lastLoop = !lastLoop;
                    b.setMessage(loopLabel());
                })
                .bounds(x + 2 * (third + 4), y, third, 20).build());

        y += 24;
        int half = (w - 4) / 2;
        addRenderableWidget(Button.builder(Component.literal("Test pattern"), b -> ClientPlayback.play("pattern", false))
                .bounds(x, y, half, 20).build());
        addRenderableWidget(Button.builder(Component.literal("Refresh files"), b -> rebuildWidgets())
                .bounds(x + half + 4, y, half, 20).build());

        y += 24;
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

        y += 30; // room for the "Local videos" label
        int start = page * PAGE_SIZE;
        for (int i = 0; i < PAGE_SIZE; i++) {
            int index = start + i;
            if (index >= files.size()) break;
            String name = files.get(index);
            addRenderableWidget(Button.builder(Component.literal(shorten(name, w)), b -> {
                        sourceBox.setValue(name);
                        lastSource = name;
                    })
                    .bounds(x, y, w, 20).build());
            y += 21;
        }
        y = top + 14 + 24 + 24 + 24 + 24 + 30 + PAGE_SIZE * 21 + 2;

        Button prev = Button.builder(Component.literal("<"), b -> {
            page = Math.max(0, page - 1);
            rebuildWidgets();
        }).bounds(x, y, 40, 20).build();
        prev.active = page > 0;
        addRenderableWidget(prev);
        Button next = Button.builder(Component.literal(">"), b -> {
            page = page + 1;
            rebuildWidgets();
        }).bounds(x + w - 40, y, 40, 20).build();
        next.active = page + 1 < pages;
        addRenderableWidget(next);
        addRenderableWidget(Button.builder(Component.literal("Close"), b -> onClose())
                .bounds(x + 44, y, w - 88, 20).build());
    }

    private static final int[][] QUALITIES = {{640, 360}, {854, 480}, {1280, 720}, {1920, 1080}};

    private static int qualityIndex() {
        int best = 1;
        for (int i = 0; i < QUALITIES.length; i++) if (QUALITIES[i][1] == ClientPlayback.height()) best = i;
        return best;
    }

    private static Component qualityLabel() {
        return Component.literal("Quality (next Play): " + QUALITIES[qualityIndex()][1] + "p");
    }

    private static Component fillLabel() {
        return Component.literal(ScreenContent.fill() ? "Picture: fill whole screen" : "Picture: keep aspect ratio");
    }

    private static Component loopLabel() {
        return Component.literal(lastLoop ? "Loop: ON" : "Loop: OFF");
    }

    private void play() {
        String value = sourceBox.getValue().trim();
        if (value.isEmpty()) return;
        lastSource = value;
        ClientPlayback.play(value, lastLoop);
    }

    @Override
    public void render(GuiGraphics graphics, int mouseX, int mouseY, float partialTick) {
        super.render(graphics, mouseX, mouseY, partialTick);
        int cx = this.width / 2;
        graphics.drawCenteredString(this.font, this.title, cx, top, 0xFFFFFFFF);

        String status = switch (ScreenContent.mode()) {
            case VIDEO -> "Status: playing";
            case PATTERN -> "Status: test pattern";
            case IDLE -> "Status: stopped";
        };
        int w = Math.min(300, this.width - 20);
        int x = (this.width - w) / 2;
        int labelY = top + 14 + 24 + 24 + 24 + 24 + 20;
        graphics.drawString(this.font, "Local videos (" + files.size() + ")   " + status, x, labelY, 0xFFAAAAAA);
    }

    // ---- helpers ----

    private String shorten(String name, int width) {
        int max = Math.max(10, width / 6 - 2);
        return name.length() <= max ? name : name.substring(0, max - 3) + "...";
    }

    private static List<String> scanFiles() {
        List<String> result = new ArrayList<>();
        Path dir = Minecraft.getInstance().gameDirectory.toPath().resolve("vyndra_video").resolve("videos");
        try {
            Files.createDirectories(dir);
            try (Stream<Path> stream = Files.list(dir)) {
                stream.filter(Files::isRegularFile)
                        .map(p -> p.getFileName().toString())
                        .filter(name -> {
                            String lower = name.toLowerCase(Locale.ROOT);
                            for (String ext : EXTENSIONS) if (lower.endsWith(ext)) return true;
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
