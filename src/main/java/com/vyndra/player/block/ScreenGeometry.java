package com.vyndra.player.block;

import net.minecraft.core.Direction;

/** Orientation helpers: for a screen facing F, which world directions are its right and up on the picture. */
public final class ScreenGeometry {
    private ScreenGeometry() {}

    /** World direction that points to the RIGHT for a viewer looking at the front of the screen. */
    public static Direction right(Direction facing) {
        return switch (facing) {
            case NORTH -> Direction.WEST;
            case SOUTH -> Direction.EAST;
            case EAST -> Direction.NORTH;
            case WEST -> Direction.SOUTH;
            case UP -> Direction.EAST;
            case DOWN -> Direction.WEST;
        };
    }

    /** World direction that points UP on the picture. For floor/ceiling screens the top of the picture is north. */
    public static Direction up(Direction facing) {
        return (facing == Direction.UP || facing == Direction.DOWN) ? Direction.NORTH : Direction.UP;
    }

    public static int coord(net.minecraft.core.BlockPos pos, Direction axis) {
        return pos.getX() * axis.getStepX() + pos.getY() * axis.getStepY() + pos.getZ() * axis.getStepZ();
    }
}
