package com.vyndra.player.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.block.ScreenBlock;
import com.vyndra.player.block.ScreenBuilder;
import com.vyndra.player.block.ScreenGeometry;
import com.vyndra.player.network.ScreenBuildPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.network.PacketDistributor;

import java.util.ArrayList;
import java.util.List;

/**
 * Build a whole screen with two corners. Hold screens, Shift + right-click = first corner, aim at the opposite corner
 * (a preview shows green = ok / red = cannot), right-click = build, attack = cancel.
 */
final class BuildMode {
    private static boolean active;
    private static BlockPos start;
    private static Direction facing = Direction.NORTH;
    private static BlockPos end;
    private static int lastTick;

    private BuildMode() {}

    static boolean isActive() {
        return active;
    }

    static boolean holdingScreens(Player player) {
        return player != null && (player.getMainHandItem().is(ModRegistry.SCREEN_ITEM.get())
                || player.getOffhandItem().is(ModRegistry.SCREEN_ITEM.get()));
    }

    static void cancel(boolean tell) {
        if (!active) return;
        active = false;
        if (tell) ClientAccess.toast("Building cancelled.");
    }

    /** Shift + right-click with screens: remember the first corner. */
    static void begin(BlockHitResult hit, Level level) {
        BlockState s = level.getBlockState(hit.getBlockPos());
        if (s.is(ModRegistry.SCREEN.get())) {
            start = hit.getBlockPos();
            facing = s.getValue(ScreenBlock.FACING);
        } else {
            start = hit.getBlockPos().relative(hit.getDirection());
            facing = hit.getDirection();
        }
        end = start;
        active = true;
        ClientAccess.toast("First corner set. Aim at the opposite corner, right-click = build, attack = cancel.");
    }

    /** The cell on the screen's plane that the player is looking at (the ray meets the plane of the first corner). */
    private static BlockPos aim(Player player, float partial) {
        Vec3 eye = player.getEyePosition(partial);
        Vec3 look = player.getViewVector(partial);
        Direction.Axis axis = facing.getAxis();
        double l = look.get(axis);
        if (Math.abs(l) < 1.0E-4) return null;
        double t = (start.get(axis) + 0.5 - eye.get(axis)) / l;
        if (t <= 0 || t > 48) return null;
        Vec3 p = eye.add(look.scale(t));
        int x = (int) Math.floor(p.x), y = (int) Math.floor(p.y), z = (int) Math.floor(p.z);
        switch (axis) {
            case X -> x = start.getX();
            case Y -> y = start.getY();
            case Z -> z = start.getZ();
        }
        return new BlockPos(x, y, z);
    }

    private record Plan(List<BlockPos> fresh, int w, int h, String problem) {}

    private static Plan plan(Level level, Player player) {
        Direction right = ScreenGeometry.right(facing);
        Direction up = ScreenGeometry.up(facing);
        int du = ScreenGeometry.coord(end, right) - ScreenGeometry.coord(start, right);
        int dv = ScreenGeometry.coord(end, up) - ScreenGeometry.coord(start, up);
        int w = Math.abs(du) + 1, h = Math.abs(dv) + 1;
        List<BlockPos> fresh = new ArrayList<>();
        String problem = null;
        if (w > ScreenBuilder.MAX_SIDE || h > ScreenBuilder.MAX_SIDE || w * h > ScreenBuilder.MAX_CELLS) {
            return new Plan(fresh, w, h, "too big (max " + ScreenBuilder.MAX_SIDE + " x " + ScreenBuilder.MAX_SIDE + ")");
        }
        for (int i = Math.min(0, du); i <= Math.max(0, du); i++) {
            for (int j = Math.min(0, dv); j <= Math.max(0, dv); j++) {
                BlockPos cell = start.relative(right, i).relative(up, j);
                BlockState s = level.getBlockState(cell);
                if (s.is(ModRegistry.SCREEN.get()) && s.getValue(ScreenBlock.FACING) == facing) continue;
                fresh.add(cell);
                if (problem == null && !s.canBeReplaced()) problem = "something is in the way";
            }
        }
        boolean creative = player.getAbilities().instabuild;
        int have = ScreenBuilder.countItems(player);
        if (problem == null && !creative && have < fresh.size()) problem = "need " + fresh.size() + ", you have " + have;
        if (problem == null && fresh.isEmpty()) problem = "already a screen";
        return new Plan(fresh, w, h, problem);
    }

    static void tick() {
        Minecraft mc = Minecraft.getInstance();
        if (!active) return;
        if (mc.player == null || mc.level == null || !holdingScreens(mc.player)) {
            cancel(false);
            return;
        }
        BlockPos b = aim(mc.player, 1.0f);
        if (b != null) end = b;
        if (++lastTick % 4 == 0) {
            Plan plan = plan(mc.level, mc.player);
            String text = plan.w + " x " + plan.h + " = " + plan.fresh.size() + " new panels"
                    + (plan.problem == null ? "  -  right-click to build" : "  -  " + plan.problem.toUpperCase());
            mc.player.displayClientMessage(Component.literal(text), true);
        }
    }

    /** Right-click while a first corner is set: ask the server to build. */
    static void confirm() {
        Minecraft mc = Minecraft.getInstance();
        if (!active || mc.player == null || mc.level == null) return;
        Plan plan = plan(mc.level, mc.player);
        if (plan.problem != null) {
            ClientAccess.toast("Cannot build: " + plan.problem + ".");
            return;
        }
        PacketDistributor.sendToServer(new ScreenBuildPayload(ScreenBuilder.OP_BUILD, start, end, facing.get3DDataValue(),
                0, 0, 0, 0, 0, 0));
        ScreenEffects.click(1.0f);
        active = false;
    }

    /** Draws the preview boxes (green = fine, red = cannot build). */
    static void render(PoseStack poseStack, Vec3 camera) {
        Minecraft mc = Minecraft.getInstance();
        if (!active || mc.player == null || mc.level == null) return;
        Plan plan = plan(mc.level, mc.player);
        boolean ok = plan.problem == null;
        float r = ok ? 0.2f : 1.0f, g = ok ? 1.0f : 0.15f, b = ok ? 0.3f : 0.15f;
        MultiBufferSource.BufferSource buffers = mc.renderBuffers().bufferSource();
        VertexConsumer lines = buffers.getBuffer(RenderType.lines());
        poseStack.pushPose();
        poseStack.translate(-camera.x, -camera.y, -camera.z);
        List<BlockPos> cells = plan.fresh.isEmpty() ? List.of(start) : plan.fresh;
        for (BlockPos cell : cells) {
            AABB box = new AABB(cell).inflate(0.002);
            LevelRenderer.renderLineBox(poseStack, lines, box, r, g, b, 0.9f);
        }
        poseStack.popPose();
        buffers.endBatch(RenderType.lines());
    }
}
