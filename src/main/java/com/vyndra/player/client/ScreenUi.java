package com.vyndra.player.client;

import com.vyndra.player.block.ScreenBlock;
import com.vyndra.player.block.ScreenGeometry;
import com.vyndra.player.block.ScreenGroups;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Touch menu drawn ON the screen itself. Right-click a powered screen (3x2 or bigger): the video pauses and the
 * menu appears; right-click a button to use it. Small / tall screens and unpowered screens open the normal menu.
 * The menu is per player (client side), like the playback.
 */
final class ScreenUi {
    enum Action { NONE, PLAY_PAUSE, BACK, FWD, SEEK, CLOSE, STOP, LOOP, FIT, VOL_DOWN, VOL_UP, SOUND, SETTINGS, FILES, HOME }

    /** Apps on the smart-TV home screen. */
    enum Tile { YOUTUBE, VIDEOS, IMAGES, SETTINGS }

    record HomeTile(Tile tile, String label, float x, float y, float w, float h) {}

    record Btn(Action action, String label, float x, float y, float w, float h) {}

    /** Height of the virtual canvas; the width follows the screen's shape. */
    static final float CH = 180f;

    private static boolean open;
    private static Direction facing = Direction.NORTH;
    private static int plane, uMin, uMax, vMin, vMax;
    private static BlockPos anchor = BlockPos.ZERO;
    private static boolean pausedByUi;
    private static long lastActive;
    private static double hoverX = -1, hoverY = -1;

    private ScreenUi() {}

    static boolean isOpen() { return open; }

    static double hoverX() { return hoverX; }

    static double hoverY() { return hoverY; }

    static boolean matches(Direction f, BlockPos pos, ScreenGroups.Rect r) {
        return open && f == facing && ScreenGeometry.coord(pos, f) == plane
                && r.uMin == uMin && r.uMax == uMax && r.vMin == vMin && r.vMax == vMax;
    }

    static float canvasWidth(ScreenGroups.Rect r) {
        return CH * r.width() / (float) r.height();
    }

    // ---- layout (shared by drawing and clicking) ----

    /** Margin of the player overlay and the progress bar geometry (shared by drawing and clicking). */
    static final float M = 8f, BAR_Y = 162f;

    static List<Btn> layout(float cw) {
        List<Btn> list = new ArrayList<>();
        boolean still = ClientPlayback.isStill();
        boolean video = !still && ClientPlayback.active();
        // top row: settings, apps, close
        list.add(new Btn(Action.SETTINGS, "Settings", M, 6f, 48f, 16f));
        list.add(new Btn(Action.FILES, "Apps", M + 52f, 6f, 32f, 16f));
        list.add(new Btn(Action.HOME, "Home", M + 88f, 6f, 36f, 16f));
        list.add(new Btn(Action.CLOSE, "X", cw - M - 16f, 6f, 16f, 16f));
        // centre: back / play-pause / forward
        if (video) {
            list.add(new Btn(Action.BACK, "-10", cw / 2f - 72f, 72f, 36f, 36f));
            list.add(new Btn(Action.PLAY_PAUSE, "", cw / 2f - 22f, 68f, 44f, 44f));
            list.add(new Btn(Action.FWD, "+10", cw / 2f + 36f, 72f, 36f, 36f));
        }
        // control row
        float x = M, y = 122f, h = 14f, g = 4f;
        list.add(new Btn(Action.VOL_DOWN, "Vol-", x, y, 26f, h)); x += 26f + g;
        list.add(new Btn(Action.VOL_UP, "Vol+", x, y, 26f, h)); x += 26f + g;
        list.add(new Btn(Action.SOUND, ScreenContent.sound() ? "Snd ON" : "Snd OFF", x, y, 40f, h)); x += 40f + g;
        list.add(new Btn(Action.LOOP, ScreenGui.lastLoop ? "Loop ON" : "Loop OFF", x, y, 44f, h)); x += 44f + g;
        list.add(new Btn(Action.FIT, ScreenContent.fill() ? "Fill" : "Fit", x, y, 28f, h)); x += 28f + g;
        list.add(new Btn(Action.STOP, "Stop", x, y, 28f, h));
        // progress bar (only when the length is known)
        if (video && ClientPlayback.duration() > 0) {
            list.add(new Btn(Action.SEEK, "", M, BAR_Y - 6f, cw - 2 * M, 16f));
        }
        return list;
    }

    static String clock(double seconds) {
        int t = (int) Math.max(0, seconds);
        int h = t / 3600, m = (t / 60) % 60, sec = t % 60;
        return h > 0 ? String.format(Locale.ROOT, "%d:%02d:%02d", h, m, sec) : String.format(Locale.ROOT, "%d:%02d", m, sec);
    }

    /** True when the whole screen is big enough (and powered) for the on-screen menu and the home screen. */
    static boolean suitable(ScreenGroups.Rect r) {
        float aspect = r.width() / (float) r.height();
        return r.powered && r.width() >= 3 && r.height() >= 2 && aspect >= 1.2f && aspect <= 3.2f;
    }

    static List<HomeTile> homeTiles(float cw) {
        float gap = 10f;
        float size = Math.min(56f, (cw * 0.9f - 3 * gap) / 4f);
        float total = 4 * size + 3 * gap;
        float x = (cw - total) / 2f;
        float y = 58f;
        String[] labels = {"YouTube", "Videos", "Images", "Settings"};
        Tile[] tiles = Tile.values();
        List<HomeTile> list = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            list.add(new HomeTile(tiles[i], labels[i], x + i * (size + gap), y, size, size + 14f));
        }
        return list;
    }

    private static Tile homeHit(double cx, double cy, ScreenGroups.Rect r) {
        for (HomeTile t : homeTiles(canvasWidth(r))) {
            if (cx >= t.x() && cx <= t.x() + t.w() && cy >= t.y() && cy <= t.y() + t.h()) return t.tile();
        }
        return null;
    }

    /** Where the player (or the remote) is pointing on the home screen, in canvas units, or null. */
    static double[] aimedCanvas(Level level, BlockPos self, Direction f, ScreenGroups.Rect rect) {
        Minecraft mc = Minecraft.getInstance();
        if (mc.player == null) return null;
        HitResult hr = RemotePointer.holding(mc.player) ? RemotePointer.current() : mc.hitResult;
        if (!(hr instanceof BlockHitResult bhr) || hr.getType() != HitResult.Type.BLOCK) return null;
        BlockState s = level.getBlockState(bhr.getBlockPos());
        if (!s.hasProperty(ScreenBlock.FACING) || s.getValue(ScreenBlock.FACING) != f || bhr.getDirection() != f) return null;
        ScreenGroups.Rect r2 = ScreenGroups.rectFor(level, bhr.getBlockPos(), f);
        if (r2.uMin != rect.uMin || r2.uMax != rect.uMax || r2.vMin != rect.vMin || r2.vMax != rect.vMax) return null;
        if (ScreenGeometry.coord(bhr.getBlockPos(), f) != ScreenGeometry.coord(self, f)) return null;
        return canvasPoint(bhr.getBlockPos(), f, bhr.getLocation(), r2);
    }


    // ---- geometry: where on the canvas did the player point? ----

    static double[] canvasPoint(BlockPos pos, Direction f, Vec3 loc, ScreenGroups.Rect r) {
        Direction right = ScreenGeometry.right(f);
        Direction up = ScreenGeometry.up(f);
        double dx = loc.x - (pos.getX() + 0.5);
        double dy = loc.y - (pos.getY() + 0.5);
        double dz = loc.z - (pos.getZ() + 0.5);
        double a = dx * right.getStepX() + dy * right.getStepY() + dz * right.getStepZ();
        double b = dx * up.getStepX() + dy * up.getStepY() + dz * up.getStepZ();
        int u = ScreenGeometry.coord(pos, right);
        int v = ScreenGeometry.coord(pos, up);
        double su = (u - r.uMin + a + 0.5) / r.width();
        double sy = (r.vMax - v + 0.5 - b) / r.height();
        return new double[] {su * canvasWidth(r), sy * CH};
    }

    private static Action hitTest(double cx, double cy, ScreenGroups.Rect r) {
        for (Btn b : layout(canvasWidth(r))) {
            if (cx >= b.x() && cx <= b.x() + b.w() && cy >= b.y() && cy <= b.y() + b.h()) return b.action();
        }
        return Action.NONE;
    }

    // ---- interaction ----

    /**
     * A click on a screen. allowOpen = true (remote, shift+attack) may open the menu; false (plain right-click)
     * only presses buttons of a menu that is already open.
     */
    static void use(Level level, BlockPos pos, BlockState state, BlockHitResult hit, boolean allowOpen) {
        if (!state.hasProperty(ScreenBlock.FACING)) return;
        Direction f = state.getValue(ScreenBlock.FACING);
        ScreenGroups.Rect r = ScreenGroups.rectFor(level, pos, f);
        boolean here = matches(f, pos, r);
        if (!here) {
            if (!allowOpen) return;
            com.vyndra.player.block.ScreenBlockEntity owned = ClientAccess.entity(level, pos);
            if (owned != null && !ClientAccess.canControl(owned)) {
                ClientAccess.denied(owned);
                return;
            }
            ClientAccess.claimIfFree(level, pos, r);
            ClientAccess.setTarget(pos, r);
            boolean suitable = suitable(r);
            close();
            if (suitable && ScreenContent.mode() == ScreenContent.Mode.IDLE) {
                // smart-TV home screen: click an app tile
                if (hit.getDirection() != f) return;
                double[] c = canvasPoint(pos, f, hit.getLocation(), r);
                if (YouTubeScreen.viewOpen()) { // the YouTube results page is on the screen
                    ScreenEffects.click(1.0f);
                    YouTubeScreen.click(c[0], c[1], canvasWidth(r));
                    return;
                }
                Tile tile = homeHit(c[0], c[1], r);
                if (tile == Tile.YOUTUBE) {
                    ScreenEffects.click(1.2f);
                    YouTubeScreen.openView();
                } else if (tile != null) {
                    ScreenEffects.click(1.2f);
                    ClientGui.openScreenControls(tile.name());
                }
                return;
            }
            if (!suitable) {
                ClientGui.openScreenControls();
                return;
            }
            if (hit.getDirection() != f) return; // clicked an edge or the back
            openOn(f, pos, r);
            return;
        }
        if (hit.getDirection() != f) return;
        double[] c = canvasPoint(pos, f, hit.getLocation(), r);
        lastActive = System.currentTimeMillis();
        handle(hitTest(c[0], c[1], r), c[0], canvasWidth(r));
    }

    private static boolean hinted;

    /** Plain right-click on a closed screen does nothing, so remind the player once how to open the settings. */
    static void hint() {
        if (hinted || open) return;
        hinted = true;
        Minecraft mc = Minecraft.getInstance();
        if (mc.player != null) {
            mc.player.displayClientMessage(net.minecraft.network.chat.Component.literal(
                    "[VYNDRA] Sneak + attack on the screen opens its menu (or right-click with the Remote). Then just click the buttons."), true);
        }
    }

    /**
     * Attack button on a screen. Returns true when the event must be cancelled (so the block is not broken):
     * sneaking opens the settings, and while the menu is open the attack button presses its buttons.
     */
    static boolean attack(Level level, BlockPos pos, boolean sneaking, boolean fresh) {
        BlockState state = level.getBlockState(pos);
        if (!state.hasProperty(ScreenBlock.FACING)) return false;
        com.vyndra.player.block.ScreenBlockEntity owned = ClientAccess.entity(level, pos);
        if (owned != null && !ClientAccess.canControl(owned)) { // somebody else's screen: no opening, no breaking
            if (fresh) ClientAccess.denied(owned);
            return true;
        }
        Direction f = state.getValue(ScreenBlock.FACING);
        ScreenGroups.Rect r = ScreenGroups.rectFor(level, pos, f);
        boolean menuHere = matches(f, pos, r);
        if (!menuHere && !sneaking) return false; // normal breaking
        if (!fresh) return true;                  // button still held down from before: ignore, do not break
        HitResult hr = Minecraft.getInstance().hitResult;
        if (hr instanceof BlockHitResult bhr && hr.getType() == HitResult.Type.BLOCK && bhr.getBlockPos().equals(pos)) {
            use(level, pos, state, bhr, true);
        }
        return true;
    }

    /**
     * The attack key was pressed while aiming at a screen (called before the game turns it into a block break).
     * Returns true when the press was used (button pressed / menu opened) and must not break anything.
     */
    static boolean attackKey(Level level, BlockPos pos, BlockState state, BlockHitResult hit, boolean sneaking) {
        com.vyndra.player.block.ScreenBlockEntity owned = ClientAccess.entity(level, pos);
        if (owned != null && !ClientAccess.canControl(owned)) {
            ClientAccess.denied(owned);
            return true;
        }
        Direction f = state.getValue(ScreenBlock.FACING);
        ScreenGroups.Rect r = ScreenGroups.rectFor(level, pos, f);
        if (matches(f, pos, r) || sneaking) {
            use(level, pos, state, hit, true);
            return true;
        }
        return false;
    }

    private static void openOn(Direction f, BlockPos pos, ScreenGroups.Rect r) {
        open = true;
        facing = f;
        plane = ScreenGeometry.coord(pos, f);
        uMin = r.uMin;
        uMax = r.uMax;
        vMin = r.vMin;
        vMax = r.vMax;
        anchor = pos;
        pausedByUi = false;
        lastActive = System.currentTimeMillis();
    }

    static void close() {
        if (!open) return;
        open = false;
        hoverX = hoverY = -1;
        if (pausedByUi) {
            pausedByUi = false;
            ClientPlayback.resume();
        }
    }

    private static void handle(Action action, double cx, float cw) {
        if (action != Action.NONE) ScreenEffects.click(1.0f);
        switch (action) {
            case CLOSE -> close();
            case PLAY_PAUSE -> ClientPlayback.togglePause();
            case BACK -> ClientPlayback.seekBy(-10.0);
            case FWD -> ClientPlayback.seekBy(10.0);
            case SEEK -> {
                double frac = Math.max(0.0, Math.min(1.0, (cx - M) / (cw - 2 * M)));
                ClientPlayback.seekTo(frac * ClientPlayback.duration());
            }
            case STOP -> {
                pausedByUi = false;
                ClientPlayback.stop();
                ClientAccess.toast("Stopped");
            }
            case LOOP -> {
                ScreenGui.lastLoop = !ScreenGui.lastLoop;
                ClientPlayback.setLoop(ScreenGui.lastLoop);
            }
            case FIT -> ScreenContent.setFill(!ScreenContent.fill());
            case VOL_DOWN -> ScreenContent.setVolume(Math.round(ScreenContent.volume() * 10) / 10f - 0.1f);
            case VOL_UP -> ScreenContent.setVolume(Math.round(ScreenContent.volume() * 10) / 10f + 0.1f);
            case SOUND -> {
                ScreenContent.setSound(!ScreenContent.sound());
                if (ScreenContent.sound()) ClientPlayback.soundTurnedOn();
            }
            case SETTINGS -> {
                close();
                ClientGui.openScreenControls("SETTINGS");
            }
            case FILES -> {
                close();
                ClientGui.openScreenControls();
            }
            case HOME -> {
                close();
                ClientPlayback.stop();
                YouTubeScreen.leave();
            }
            case NONE -> { }
        }
    }

    /** Called every frame by the menu's master panel: auto-close and hover highlight. */
    static void update(Level level, ScreenGroups.Rect rect) {
        if (!open) return;
        Minecraft mc = Minecraft.getInstance();
        double limit = mc.player != null && RemotePointer.holding(mc.player) ? 80 : 48;
        if (mc.player == null || mc.level != level || !rect.powered
                || mc.player.distanceToSqr(anchor.getX() + 0.5, anchor.getY() + 0.5, anchor.getZ() + 0.5) > limit * limit) {
            close();
            return;
        }
        hoverX = hoverY = -1;
        HitResult hr = RemotePointer.holding(mc.player) ? RemotePointer.current() : mc.hitResult;
        if (hr instanceof BlockHitResult bhr && hr.getType() == HitResult.Type.BLOCK) {
            BlockState s = level.getBlockState(bhr.getBlockPos());
            if (s.hasProperty(ScreenBlock.FACING) && s.getValue(ScreenBlock.FACING) == facing
                    && bhr.getDirection() == facing) {
                ScreenGroups.Rect r2 = ScreenGroups.rectFor(level, bhr.getBlockPos(), facing);
                if (matches(facing, bhr.getBlockPos(), r2)) {
                    double[] c = canvasPoint(bhr.getBlockPos(), facing, bhr.getLocation(), r2);
                    hoverX = c[0];
                    hoverY = c[1];
                    lastActive = System.currentTimeMillis();
                }
            }
        }
        // like YouTube: the controls fade away when nobody is pointing at the screen
        if (hoverX < 0 && ClientPlayback.active() && System.currentTimeMillis() - lastActive > 5000L) close();
    }

    static String shortSource(int maxChars) {
        String s = ClientPlayback.currentSource();
        if (s.isEmpty()) return "Nothing playing";
        String title = ClientPlayback.title();
        if (!title.isEmpty()) {
            return YouTubeThumbs.visual(title.length() > maxChars ? title.substring(0, Math.max(1, maxChars - 3)) + "..." : title);
        }
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        String name = slash >= 0 && slash < s.length() - 1 ? s.substring(slash + 1) : s;
        if (name.length() > maxChars) name = name.substring(0, Math.max(1, maxChars - 3)) + "...";
        return name;
    }

    static String status() {
        if (ClientPlayback.isPaused()) return String.format(Locale.ROOT, "Paused at %ds", (int) ClientPlayback.pausedSeconds());
        return switch (ScreenContent.mode()) {
            case VIDEO -> "Playing";
            case PATTERN -> "Test pattern";
            case IDLE -> "Stopped";
        };
    }
}
