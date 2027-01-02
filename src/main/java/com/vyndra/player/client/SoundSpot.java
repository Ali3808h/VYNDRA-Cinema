package com.vyndra.player.client;

import com.vyndra.player.block.ModRegistry;
import com.vyndra.player.block.ScreenBlock;
import com.vyndra.player.block.ScreenBlockEntity;
import com.vyndra.player.block.ScreenGeometry;
import com.vyndra.player.block.ScreenGroups;
import com.vyndra.player.block.ScreenRegistry;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;

/**
 * Where the sound comes from: the centre of the nearest powered screen you can hear. Updated on the client tick;
 * the audio thread reads the result (direction in listener space for left/right/front/back, and a distance fade).
 */
final class SoundSpot {
    static final double FULL = 5.0, SILENT = 40.0;

    static volatile boolean valid;
    static volatile float rx, ry, rz, factor = 1f;
    /** The same place in the world, a little in front of the screen (for the sound physics link). */
    static volatile double wx, wy, wz;

    private static double sx, sy, sz;
    private static boolean have;
    private static int counter;

    private SoundSpot() {}

    static void update(Minecraft mc) {
        if (mc.level == null || mc.player == null) {
            valid = false;
            return;
        }
        Camera cam = mc.gameRenderer.getMainCamera();
        Vec3 cp = cam.getPosition();
        if (counter++ % 10 == 0) search(mc.level, cp);
        if (!have) {
            valid = false;
            return;
        }
        double dx = sx - cp.x, dy = sy - cp.y, dz = sz - cp.z;
        double dist = Math.sqrt(dx * dx + dy * dy + dz * dz);
        float nx = 0, ny = 0, nz = -1;
        if (dist > 1.0e-3) {
            nx = (float) (dx / dist);
            ny = (float) (dy / dist);
            nz = (float) (dz / dist);
        }
        Vector3f look = cam.getLookVector();
        Vector3f up = cam.getUpVector();
        Vector3f left = cam.getLeftVector();
        // OpenAL listener space: +x right, +y up, -z forward
        rx = -(nx * left.x() + ny * left.y() + nz * left.z());
        ry = nx * up.x() + ny * up.y() + nz * up.z();
        rz = -(nx * look.x() + ny * look.y() + nz * look.z());
        factor = dist <= FULL ? 1f : (float) Math.pow(Math.max(0.0, (SILENT - dist) / (SILENT - FULL)), 1.5);
        valid = true;
    }

    private static void search(Level level, Vec3 cp) {
        double best = Double.MAX_VALUE;
        have = false;
        for (BlockPos pos : ScreenRegistry.all()) {
            if (pos.distToCenterSqr(cp.x, cp.y, cp.z) > 100.0 * 100.0) continue;
            BlockState st = level.getBlockState(pos);
            if (!st.is(ModRegistry.SCREEN.get())) continue;
            Direction f = st.getValue(ScreenBlock.FACING);
            ScreenGroups.Rect r = ScreenGroups.rectFor(level, pos, f);
            if (!r.powered) continue;
            if (!ClientPlayback.isShared() && level.getBlockEntity(pos) instanceof ScreenBlockEntity be
                    && !ClientAccess.canControl(be)) continue;
            Direction right = ScreenGeometry.right(f);
            Direction up = ScreenGeometry.up(f);
            double du = (r.uMin + r.uMax) / 2.0 - ScreenGeometry.coord(pos, right);
            double dv = (r.vMin + r.vMax) / 2.0 - ScreenGeometry.coord(pos, up);
            double cx = pos.getX() + 0.5 + right.getStepX() * du + up.getStepX() * dv - f.getStepX() * 0.3;
            double cy = pos.getY() + 0.5 + right.getStepY() * du + up.getStepY() * dv - f.getStepY() * 0.3;
            double cz = pos.getZ() + 0.5 + right.getStepZ() * du + up.getStepZ() * dv - f.getStepZ() * 0.3;
            double d2 = (cx - cp.x) * (cx - cp.x) + (cy - cp.y) * (cy - cp.y) + (cz - cp.z) * (cz - cp.z);
            if (d2 < best) {
                best = d2;
                sx = cx;
                sy = cy;
                sz = cz;
                // in front of the panel, so the screen itself does not muffle its own sound
                wx = cx + f.getStepX() * 0.6;
                wy = cy + f.getStepY() * 0.6;
                wz = cz + f.getStepZ() * 0.6;
                have = true;
            }
        }
    }
}
