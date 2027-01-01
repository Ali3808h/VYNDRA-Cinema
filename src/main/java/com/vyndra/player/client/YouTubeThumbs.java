package com.vyndra.player.client;

import com.ibm.icu.text.ArabicShaping;
import com.ibm.icu.text.Bidi;
import com.mojang.blaze3d.platform.NativeImage;
import com.vyndra.player.VyndraPlayer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.locale.Language;
import net.minecraft.resources.ResourceLocation;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryUtil;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared by both YouTube pages: video pictures (JPEG, decoded with STB) and text that reads right in Arabic. */
final class YouTubeThumbs {
    static final int W = 320, H = 180; // mqdefault.jpg
    private static final int MAX = 80;

    private static final class Thumb {
        ResourceLocation location;
        boolean evicted;
        long failedAt;
    }

    private static final Map<String, Thumb> cache = new LinkedHashMap<>(32, 0.75f, true);
    private static final ExecutorService loader = Executors.newFixedThreadPool(3, r -> {
        Thread t = new Thread(r, "vyndra-yt-thumb");
        t.setDaemon(true);
        return t;
    });
    private static int serial;

    private YouTubeThumbs() {}

    /** Render thread only: the picture of a video, or null while it is loading. */
    static ResourceLocation get(String id) {
        Thumb t = cache.get(id);
        if (t != null && (t.failedAt == 0 || System.currentTimeMillis() - t.failedAt < 30_000L)) return t.location;
        Thumb created = new Thumb();
        cache.put(id, created);
        if (cache.size() > MAX) {
            var oldest = cache.values().iterator();
            Thumb gone = oldest.next();
            oldest.remove();
            gone.evicted = true;
            if (gone.location != null) Minecraft.getInstance().getTextureManager().release(gone.location);
        }
        ResourceLocation location = ResourceLocation.fromNamespaceAndPath(VyndraPlayer.MOD_ID, "yt/" + (serial++));
        loader.execute(() -> load(id, created, location));
        return null;
    }

    private static void load(String id, Thumb target, ResourceLocation location) {
        ByteBuffer file = null;
        try {
            HttpURLConnection c = (HttpURLConnection) URI.create("https://i.ytimg.com/vi/" + id + "/mqdefault.jpg").toURL().openConnection();
            c.setConnectTimeout(8000);
            c.setReadTimeout(10000);
            byte[] data;
            try (InputStream in = c.getInputStream()) {
                data = in.readNBytes(1_000_000);
            } finally {
                c.disconnect();
            }
            file = MemoryUtil.memAlloc(data.length);
            file.put(data).flip();
            int[] w = new int[1], h = new int[1], channels = new int[1];
            ByteBuffer rgba = STBImage.stbi_load_from_memory(file, w, h, channels, 4);
            if (rgba == null) throw new java.io.IOException("not a picture");
            NativeImage image = new NativeImage(NativeImage.Format.RGBA, W, H, false);
            IntBuffer pixels = rgba.order(java.nio.ByteOrder.LITTLE_ENDIAN).asIntBuffer();
            for (int y = 0; y < H; y++) {
                for (int x = 0; x < W; x++) image.setPixelRGBA(x, y, pixels.get((y * h[0] / H) * w[0] + x * w[0] / W));
            }
            STBImage.stbi_image_free(rgba);
            Minecraft.getInstance().execute(() -> {
                if (target.evicted) {
                    image.close();
                    return;
                }
                DynamicTexture texture = new DynamicTexture(image);
                texture.setFilter(true, false);
                Minecraft.getInstance().getTextureManager().register(location, texture);
                target.location = location;
            });
        } catch (Exception failed) {
            Minecraft.getInstance().execute(() -> target.failedAt = System.currentTimeMillis());
        } finally {
            if (file != null) MemoryUtil.memFree(file);
        }
    }

    // ---- text ----

    /** Joins and orders Arabic letters (Minecraft only does this itself when the game language is right-to-left). */
    static String visual(String text) {
        if (text.chars().noneMatch(ch -> ch >= 0x0590 && ch <= 0x08FF)) return text;
        try {
            if (Language.getInstance().isDefaultRightToLeft()) return text;
            String shaped = new ArabicShaping(8).shape(text); // 8 = join letters
            return new Bidi(shaped, 126).writeReordered(2); // 126 = direction of the first strong letter
        } catch (Exception | LinkageError unavailable) {
            return text;
        }
    }

    static String fit(Font font, String text, int width) {
        if (font.width(text) <= width) return visual(text);
        return visual(font.plainSubstrByWidth(text, Math.max(0, width - font.width("..."))) + "...");
    }

    /** The text broken into at most two lines; the second ends with ... when there is more. */
    static List<String> twoLines(Font font, String text, int width) {
        List<String> lines = new ArrayList<>();
        if (font.width(text) <= width) {
            lines.add(visual(text));
            return lines;
        }
        String first = font.plainSubstrByWidth(text, width);
        int space = first.lastIndexOf(' ');
        if (space > first.length() / 2) first = first.substring(0, space);
        lines.add(visual(first));
        lines.add(fit(font, text.substring(first.length()).trim(), width));
        return lines;
    }
}
