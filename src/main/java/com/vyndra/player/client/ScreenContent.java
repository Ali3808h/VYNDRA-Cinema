package com.vyndra.player.client;

import com.mojang.blaze3d.platform.NativeImage;
import com.vyndra.player.VyndraPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.ResourceLocation;

/** What the screens currently show. Stage A: a static orientation test pattern (no video yet). */
public final class ScreenContent {
    private static final int W = 640, H = 360;
    private static final ResourceLocation ID =
            ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "screen_test_pattern");
    private static DynamicTexture texture;

    public enum Mode { IDLE, PATTERN, VIDEO }

    private static volatile Mode mode = Mode.IDLE;

    private ScreenContent() {}

    /** true: the picture fills the whole block rectangle (stretched); false: keep the video's aspect ratio with black bars. */
    private static volatile boolean fill = true;

    private static volatile float volume = 1.0f;
    private static volatile boolean sound = true;

    /** 3D sound: mono, comes from the screen (left/right/distance). false = flat stereo. Applies to the next Play. */
    private static volatile boolean spatial = true;

    public static boolean spatial() { return spatial; }

    public static void setSpatial(boolean value) { spatial = value; }

    private static volatile boolean muted;

    public static boolean muted() { return muted; }

    public static void setMuted(boolean value) { muted = value; }

    /** What the speakers use: 0 while muted. */
    public static float effectiveVolume() { return muted || !sound ? 0f : volume; }

    public static float volume() { return volume; }

    public static void setVolume(float value) { volume = Math.max(0f, Math.min(1f, value)); }

    public static boolean sound() { return sound; }

    public static void setSound(boolean value) { sound = value; }

    private static volatile float brightness = 1.0f;
    private static volatile boolean smooth = true;

    public static float brightness() { return brightness; }

    public static void setBrightness(float value) { brightness = Math.max(0.2f, Math.min(1.0f, value)); }

    public static boolean smooth() { return smooth; }

    public static void setSmooth(boolean value) {
        smooth = value;
        ClientPlayback.applyFilter();
    }

    public static boolean fill() { return fill; }

    public static void setFill(boolean value) { fill = value; }

    public static Mode mode() {
        return mode;
    }

    public static void setMode(Mode newMode) {
        mode = newMode;
    }

    public static float aspect() {
        return mode == Mode.VIDEO ? ClientPlayback.aspect() : (float) W / (float) H;
    }

    /** The texture the screens should draw right now, or null when nothing should be shown. */
    public static ResourceLocation current() {
        return switch (mode) {
            case PATTERN -> pattern();
            case VIDEO -> ClientPlayback.texture();
            case IDLE -> null;
        };
    }

    private static ResourceLocation pattern() {
        if (texture == null) {
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, W, H, true);
            draw(image);
            texture = new DynamicTexture(image);
            Minecraft.getInstance().getTextureManager().register(ID, texture);
        }
        return ID;
    }

    private static int abgr(int r, int g, int b) {
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    private static void draw(NativeImage img) {
        int[][] bars = {{235, 235, 235}, {235, 235, 16}, {16, 235, 235}, {16, 235, 16},
                {235, 16, 235}, {235, 16, 16}, {16, 16, 235}, {16, 16, 16}};
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                int c;
                if (y < 200) {
                    int[] bar = bars[x * 8 / W];
                    c = abgr(bar[0], bar[1], bar[2]);
                } else {
                    int g = 20 + (x * 200 / W);
                    c = abgr(g, g, g);
                    if (x % 40 == 0 || y % 40 == 0) c = abgr(255, 140, 0);
                }
                img.setPixelRGBA(x, y, c);
            }
        }
        // circle in the middle: must look round, otherwise the picture is stretched
        int cx = W / 2, cy = H / 2;
        for (int y = 0; y < H; y++) {
            for (int x = 0; x < W; x++) {
                double d = Math.hypot(x - cx, y - cy);
                if (d > 84 && d < 92) img.setPixelRGBA(x, y, abgr(255, 255, 255));
            }
        }
        // orientation squares: TL red, TR green, BL blue, BR yellow
        fill(img, 0, 0, 56, 56, abgr(255, 0, 0));
        fill(img, W - 56, 0, W, 56, abgr(0, 255, 0));
        fill(img, 0, H - 56, 56, H, abgr(0, 0, 255));
        fill(img, W - 56, H - 56, W, H, abgr(255, 255, 0));
        // white border
        fill(img, 0, 0, W, 4, abgr(255, 255, 255));
        fill(img, 0, H - 4, W, H, abgr(255, 255, 255));
        fill(img, 0, 0, 4, H, abgr(255, 255, 255));
        fill(img, W - 4, 0, W, H, abgr(255, 255, 255));
    }

    private static void fill(NativeImage img, int x0, int y0, int x1, int y1, int color) {
        for (int y = y0; y < y1; y++) {
            for (int x = x0; x < x1; x++) img.setPixelRGBA(x, y, color);
        }
    }
}
