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
 * Touch menu drawn ON the screen itself. While something plays, a tap on empty space shows or hides the controls and
 * two quick taps on the left / right side skip 10 seconds back / forward. Small / tall screens and unpowered screens open the normal menu.
 * The menu is per player (client side), like the playback.
 */
final class ScreenUi {
    enum Action { NONE, PLAY_PAUSE, BACK, FWD, SEEK, LOOP, FIT, VOL_DOWN, VOL_UP, SOUND, QUALITY, QUALITY_PICK, SETTINGS, RESULTS, HOME, POWER }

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

    /** Never narrower than the buttons need: tall and small screens get the canvas fitted inside them. */
    static float canvasWidth(ScreenGroups.Rect r) {
        return CH * Math.max(1.5f, Math.min(3.2f, r.width() / (float) r.height()));
    }

    /** Blocks per canvas unit. */
    static float scale(ScreenGroups.Rect r) {
        return Math.min(r.height() / CH, r.width() / canvasWidth(r));
    }

    /** Where the canvas starts inside the screen, in blocks from its left / top edge. */
    static float offsetX(ScreenGroups.Rect r) { return (r.width() - canvasWidth(r) * scale(r)) / 2f; }

    static float offsetY(ScreenGroups.Rect r) { return (r.height() - CH * scale(r)) / 2f; }

    // ---- layout (shared by drawing and clicking) ----

    /** Margin of the player overlay and the progress bar geometry (shared by drawing and clicking). */
    static final float M = 8f, BAR_Y = 150f;

    static List<Btn> layout(float cw) {
        List<Btn> list = new ArrayList<>();
        boolean still = ClientPlayback.isStill();
        boolean video = !still && ClientPlayback.active();
        // top row: where to go
        list.add(new Btn(Action.RESULTS, "< Back", M, 5f, 40f, 16f));
        list.add(new Btn(Action.HOME, "Home", M + 44f, 5f, 34f, 16f));
        list.add(new Btn(Action.SETTINGS, "Settings", cw - M - 48f, 5f, 48f, 16f));
        list.add(new Btn(Action.POWER, "Off", cw - M - 78f, 5f, 26f, 16f));
        // centre: back / play-pause / forward
        if (video && qualityMenu) { // the choices take the place of the play buttons
            float left = cw / 2f - 74f;
            int i = 0;
            for (int q : ClientPlayback.QUALITIES) {
                if (q <= ClientConfig.maxHeight()) {
                    list.add(new Btn(Action.QUALITY_PICK, q + "p", left + (i % 3) * 50f, 62f + (i / 3) * 24f, 48f, 20f));
                    i++;
                }
            }
        } else if (video) {
            list.add(new Btn(Action.BACK, "-10", cw / 2f - 72f, 72f, 36f, 36f));
            list.add(new Btn(Action.PLAY_PAUSE, "", cw / 2f - 22f, 68f, 44f, 44f));
            list.add(new Btn(Action.FWD, "+10", cw / 2f + 36f, 72f, 36f, 36f));
        }
        // under the progress bar: sound on the left, picture on the right
        float y = 161f, h = 14f, g = 3f;
        if (video) {
            list.add(new Btn(Action.VOL_DOWN, "Vol-", M, y, 24f, h));
            list.add(new Btn(Action.VOL_UP, "Vol+", M + 24f + g, y, 24f, h));
            list.add(new Btn(Action.SOUND, ScreenContent.sound() && !ScreenContent.muted() ? "Sound" : "Muted", M + 2 * (24f + g), y, 38f, h));
        }
        float x = cw - M;
        if (video) {
            x -= 34f;
            list.add(new Btn(Action.QUALITY, ClientPlayback.height() + "p", x, y, 34f, h));
            x -= g;
        }
        x -= 26f;
        list.add(new Btn(Action.FIT, ScreenContent.fill() ? "Fill" : "Fit", x, y, 26f, h));
        if (video) {
            x -= g + 32f;
            list.add(new Btn(Action.LOOP, "Loop", x, y, 32f, h));
        }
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

    /** True when the screen can show the home screen and the on-screen controls: any powered screen. */
    static boolean suitable(ScreenGroups.Rect r) {
        return r.powered;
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
        double blocksX = u - r.uMin + a + 0.5;
        double blocksY = r.vMax - v + 0.5 - b;
        return new double[] {(blocksX - offsetX(r)) / scale(r), (blocksY - offsetY(r)) / scale(r)};
    }

    private static Btn buttonAt(double cx, double cy, ScreenGroups.Rect r) {
        for (Btn b : layout(canvasWidth(r))) {
            if (cx >= b.x() && cx <= b.x() + b.w() && cy >= b.y() && cy <= b.y() + b.h()) return b;
        }
        return null;
    }

    private static void pickQuality(String label) {
        ScreenEffects.click(1.0f);
        qualityMenu = false;
        pendingSeek = 0;
        ClientPlayback.setQuality(Integer.parseInt(label.substring(0, label.length() - 1)));
        ClientPlayback.restartHere();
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
            if (turnOnWithRemote(level, pos)) return;
            if (!r.powered) { // no electricity: no menu and no playback
                close();
                ClientAccess.toast("The screen has no power");
                return;
            }
            ClientAccess.claimIfFree(level, pos, r);
            ClientAccess.setTarget(pos, r);
            close();
            if (ScreenContent.mode() == ScreenContent.Mode.IDLE) {
                // smart-TV home screen: click an app tile
                if (hit.getDirection() != f) return;
                double[] c = canvasPoint(pos, f, hit.getLocation(), r);
                if (YouTubeScreen.viewOpen()) { // the YouTube results page is on the screen
                    ScreenEffects.click(1.0f);
                    YouTubeScreen.click(c[0], c[1], canvasWidth(r));
                    return;
                }
                if (homePowerHit(c[0], c[1], canvasWidth(r))) {
                    ScreenEffects.click(1.0f);
                    switchOff(level, pos);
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
        }
        if (hit.getDirection() != f) return; // clicked an edge or the back
        double[] c = canvasPoint(pos, f, hit.getLocation(), r);
        lastActive = System.currentTimeMillis();
        // hidden buttons cannot be pressed, and the second tap of a skip never presses what the first one revealed
        boolean secondTap = System.currentTimeMillis() - tapAt < DOUBLE_TAP_MS && tapSide != 0
                && tapSide == side(c[0], canvasWidth(r));
        Btn pressed = here && !secondTap ? buttonAt(c[0], c[1], r) : null;
        Action action = pressed == null ? Action.NONE : pressed.action();
        if (action != Action.NONE) {
            tapAt = 0;
            if (action == Action.QUALITY_PICK) pickQuality(pressed.label());
            else handle(action, c[0], canvasWidth(r));
        } else if (here && qualityMenu) {
            qualityMenu = false; // a tap beside the choices only closes them
        } else {
            tapEmpty(f, pos, r, c[0]);
        }
    }

    // ---- the screen's own power switch ----

    /** The "Off" button on the home screen, bottom right. */
    static final float POWER_W = 30f, POWER_H = 16f, POWER_Y = CH - 19f;

    static float powerX(float cw) { return cw - POWER_W - 5f; }

    static boolean homePowerHit(double cx, double cy, float cw) {
        return cx >= powerX(cw) && cx <= powerX(cw) + POWER_W && cy >= POWER_Y && cy <= POWER_Y + POWER_H;
    }

    private static long switchedAt;

    /** A switched-off screen uses no energy; only this press is sent. */
    private static void switchOff(Level level, BlockPos pos) {
        switchedAt = System.currentTimeMillis();
        pendingSeek = 0;
        close();
        ClientPlayback.stop();
        YouTubeScreen.leave();
        RemoteKeys.togglePower(level, pos);
    }

    /** Pressing a switched-off screen with the remote turns it on again. */
    private static boolean turnOnWithRemote(Level level, BlockPos pos) {
        Minecraft mc = Minecraft.getInstance();
        com.vyndra.player.block.ScreenBlockEntity be = ClientAccess.entity(level, pos);
        if (mc.player == null || be == null || !be.isForcedOff() || !RemotePointer.holding(mc.player)) return false;
        if (System.currentTimeMillis() - switchedAt > 600L) { // not twice before the server has answered
            switchedAt = System.currentTimeMillis();
            RemoteKeys.togglePower(level, pos);
        }
        return true;
    }

    // ---- taps on empty space, and skipping ----

    private static final long DOUBLE_TAP_MS = 500L;
    private static long tapAt;
    private static int tapSide;
    private static boolean tapChain, openBeforeTap;
    private static double pendingSeek;
    private static long seekAt;
    private static boolean qualityMenu;

    static boolean qualityMenu() { return qualityMenu; }
    private static String pendingSource = "";

    /** True when a powered, big enough screen is showing something: then a plain tap controls it. */
    static boolean showsPlayer(Level level, BlockPos pos, BlockState state) {
        if (!state.hasProperty(ScreenBlock.FACING) || ScreenContent.mode() == ScreenContent.Mode.IDLE) return false;
        com.vyndra.player.block.ScreenBlockEntity be = ClientAccess.entity(level, pos);
        if (!ClientPlayback.isShared() && be != null && !ClientAccess.canControl(be)) return false;
        return suitable(ScreenGroups.rectFor(level, pos, state.getValue(ScreenBlock.FACING)));
    }

    private static int side(double cx, float cw) {
        return cx < cw * 0.38f ? -1 : cx > cw * 0.62f ? 1 : 0;
    }

    /** One tap shows / hides the controls; quick taps on a side skip 10 seconds each after the first. */
    private static void tapEmpty(Direction f, BlockPos pos, ScreenGroups.Rect r, double cx) {
        float cw = canvasWidth(r);
        boolean video = ClientPlayback.canPause();
        int side = video ? side(cx, cw) : 0;
        long now = System.currentTimeMillis();
        if (side != 0 && side == tapSide && now - tapAt < DOUBLE_TAP_MS) {
            tapAt = now;
            if (!tapChain) { // the first tap of the pair toggled the controls: put them back
                tapChain = true;
                if (openBeforeTap) openOn(f, pos, r);
                else close();
            }
            ScreenEffects.click(1.3f);
            queueSeek(side * 10.0);
            return;
        }
        tapAt = now;
        tapSide = side;
        tapChain = false;
        openBeforeTap = open;
        if (open) close();
        else openOn(f, pos, r);
    }

    /** Several quick skips become one jump, so FFmpeg is restarted only once. */
    private static void queueSeek(double delta) {
        if (!ClientPlayback.canPause()) return;
        if (pendingSeek == 0) pendingSource = ClientPlayback.currentSource();
        pendingSeek += delta;
        seekAt = System.currentTimeMillis() + 450L;
        ClientAccess.toast((pendingSeek > 0 ? "+" : "") + (int) pendingSeek + "s");
    }

    static double pendingSeek() { return pendingSeek; }

    /** Client tick: applies the skips / the new quality after the presses have stopped. */
    static void tick() {
        long now = System.currentTimeMillis();
        if (pendingSeek != 0 && now >= seekAt) {
            double delta = pendingSeek;
            pendingSeek = 0;
            if (pendingSource.equals(ClientPlayback.currentSource())) ClientPlayback.seekBy(delta);
        }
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
        if (!menuHere && !sneaking && !showsPlayer(level, pos, state)) return false; // normal breaking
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
        if (!sneaking && turnOnWithRemote(level, pos)) return true;
        if (matches(f, pos, r) || sneaking || showsPlayer(level, pos, state)) {
            use(level, pos, state, hit, true);
            return true;
        }
        return false;
    }

    private static void openOn(Direction f, BlockPos pos, ScreenGroups.Rect r) {
        open = true;
        qualityMenu = false;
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
        qualityMenu = false;
        hoverX = hoverY = -1;
        if (pausedByUi) {
            pausedByUi = false;
            ClientPlayback.resume();
        }
    }

    private static void handle(Action action, double cx, float cw) {
        if (action != Action.NONE) ScreenEffects.click(1.0f);
        switch (action) {
            case PLAY_PAUSE -> ClientPlayback.togglePause();
            case BACK -> queueSeek(-10.0);
            case FWD -> queueSeek(10.0);
            case SEEK -> {
                double frac = Math.max(0.0, Math.min(1.0, (cx - M) / (cw - 2 * M)));
                pendingSeek = 0;
                ClientPlayback.seekTo(frac * ClientPlayback.duration());
            }
            case LOOP -> {
                ScreenGui.lastLoop = !ScreenGui.lastLoop;
                ClientPlayback.setLoop(ScreenGui.lastLoop);
            }
            case FIT -> ScreenContent.setFill(!ScreenContent.fill());
            case VOL_DOWN -> ScreenContent.setVolume(Math.round(ScreenContent.volume() * 10) / 10f - 0.1f);
            case VOL_UP -> {
                ScreenContent.setMuted(false);
                ScreenContent.setVolume(Math.round(ScreenContent.volume() * 10) / 10f + 0.1f);
            }
            case SOUND -> {
                boolean on = ScreenContent.sound() && !ScreenContent.muted();
                ScreenContent.setSound(!on);
                ScreenContent.setMuted(false); // the remote's mute is undone by this button too
                if (!on) ClientPlayback.soundTurnedOn();
            }
            case QUALITY -> qualityMenu = !qualityMenu;
            case QUALITY_PICK -> { } // handled with its label
            case SETTINGS -> {
                close();
                ClientGui.openScreenControls("SETTINGS");
            }
            case RESULTS -> {
                boolean youtube = YouTubeResolver.isYouTube(ClientPlayback.currentSource());
                pendingSeek = 0;
                close();
                ClientPlayback.stop();
                if (youtube) YouTubeScreen.openView();
                else YouTubeScreen.leave();
            }
            case POWER -> {
                Minecraft mc = Minecraft.getInstance();
                if (mc.level != null) switchOff(mc.level, anchor);
            }
            case HOME -> {
                pendingSeek = 0;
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
        if (ScreenContent.mode() == ScreenContent.Mode.IDLE) { // the video ended: show the home screen again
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

    /** The title (YouTube) or file name of what plays. */
    static String sourceName() {
        String s = ClientPlayback.currentSource();
        if (s.isEmpty()) return "Nothing playing";
        String title = ClientPlayback.title();
        if (!title.isEmpty()) return title;
        int slash = Math.max(s.lastIndexOf('/'), s.lastIndexOf('\\'));
        return slash >= 0 && slash < s.length() - 1 ? s.substring(slash + 1) : s;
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
