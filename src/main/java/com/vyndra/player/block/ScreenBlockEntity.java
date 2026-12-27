package com.vyndra.player.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

/** One screen panel. Group/rectangle information is computed by {@link ScreenGroups}. */
public class ScreenBlockEntity extends BlockEntity {
    public ScreenBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.SCREEN_BE.get(), pos, state);
    }

    public Direction facing() {
        return getBlockState().hasProperty(ScreenBlock.FACING) ? getBlockState().getValue(ScreenBlock.FACING) : net.minecraft.core.Direction.NORTH;
    }

    private boolean lastPowered = false;

    /** Client render thread: true when the power state of this panel changed since the last call. */
    public boolean powerChanged() {
        if (!getBlockState().hasProperty(ScreenBlock.POWERED)) return false;
        boolean now = getBlockState().getValue(ScreenBlock.POWERED);
        if (now != lastPowered) {
            lastPowered = now;
            return true;
        }
        return false;
    }
}
