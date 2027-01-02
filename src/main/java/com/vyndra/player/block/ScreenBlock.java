package com.vyndra.player.block;

import com.mojang.serialization.MapCodec;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.ItemInteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.BlockPlaceContext;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BaseEntityBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.RenderShape;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityTicker;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.StateDefinition;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.state.properties.DirectionProperty;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;

/**
 * A 2/16-thick screen panel. FACING is the direction the front (screen side) points to;
 * the panel sits against the wall it was placed on. Adjacent panels with the same FACING
 * form one big screen (the merge is computed by the renderer).
 */
public class ScreenBlock extends BaseEntityBlock {
    public static final MapCodec<ScreenBlock> CODEC = simpleCodec(ScreenBlock::new);
    public static final DirectionProperty FACING = BlockStateProperties.FACING;
    public static final net.minecraft.world.level.block.state.properties.BooleanProperty POWERED = BlockStateProperties.POWERED;

    /** Screens only light up with a redstone signal (lever, button, torch...). Start the game with -Dvyndra.requirePower=false to disable. */
    public static final boolean REQUIRE_POWER = Boolean.parseBoolean(System.getProperty("vyndra.requirePower", "true"));

    public static boolean isOn(BlockState state) {
        if (!state.hasProperty(POWERED)) return false; // the panel was just broken (air): nothing to draw
        return !REQUIRE_POWER || state.getValue(POWERED);
    }

    /** A panel is lit by redstone or by energy from other mods, unless it was switched off with the remote. */
    public static boolean panelOn(net.minecraft.world.level.Level level, BlockPos pos, BlockState state) {
        if (!state.hasProperty(POWERED)) return false;
        if (!(level.getBlockEntity(pos) instanceof ScreenBlockEntity be)) return isOn(state);
        return (isOn(state) || be.isFed()) && !be.isForcedOff();
    }

    private static final VoxelShape NORTH = Block.box(0, 0, 14, 16, 16, 16);
    private static final VoxelShape SOUTH = Block.box(0, 0, 0, 16, 16, 2);
    private static final VoxelShape EAST = Block.box(0, 0, 0, 2, 16, 16);
    private static final VoxelShape WEST = Block.box(14, 0, 0, 16, 16, 16);
    private static final VoxelShape UP = Block.box(0, 0, 0, 16, 2, 16);
    private static final VoxelShape DOWN = Block.box(0, 14, 0, 16, 16, 16);

    public ScreenBlock(Properties properties) {
        super(properties);
        registerDefaultState(stateDefinition.any().setValue(FACING, Direction.NORTH).setValue(POWERED, false));
    }

    @Override
    protected MapCodec<? extends BaseEntityBlock> codec() {
        return CODEC;
    }

    @Override
    protected void createBlockStateDefinition(StateDefinition.Builder<Block, BlockState> builder) {
        builder.add(FACING, POWERED);
    }

    @Override
    public BlockState getStateForPlacement(BlockPlaceContext context) {
        // The screen faces away from the surface that was clicked.
        return defaultBlockState().setValue(FACING, context.getClickedFace())
                .setValue(POWERED, context.getLevel().hasNeighborSignal(context.getClickedPos()));
    }

    @Override
    protected VoxelShape getShape(BlockState state, BlockGetter level, BlockPos pos, CollisionContext context) {
        return switch (state.getValue(FACING)) {
            case NORTH -> NORTH;
            case SOUTH -> SOUTH;
            case EAST -> EAST;
            case WEST -> WEST;
            case UP -> UP;
            case DOWN -> DOWN;
        };
    }

    @Override
    protected RenderShape getRenderShape(BlockState state) {
        return RenderShape.MODEL;
    }

    @Override
    protected ItemInteractionResult useItemOn(ItemStack stack, BlockState state, Level level, BlockPos pos,
                                              Player player, InteractionHand hand, BlockHitResult hit) {
        // The remote handles its own click exactly once (no second pass through the block / the item).
        if (stack.is(ModRegistry.REMOTE.get())) {
            if (level.isClientSide) com.vyndra.player.client.ClientGui.remoteUse(level);
            return ItemInteractionResult.sidedSuccess(level.isClientSide);
        }
        // Holding a block (for example more screens): keep building instead of opening the menu.
        if (stack.getItem() instanceof BlockItem) return ItemInteractionResult.SKIP_DEFAULT_BLOCK_INTERACTION;
        return ItemInteractionResult.PASS_TO_DEFAULT_BLOCK_INTERACTION;
    }

    @Override
    protected InteractionResult useWithoutItem(BlockState state, Level level, BlockPos pos, Player player, BlockHitResult hit) {
        // Plain right-click does not open the settings any more (sneak + attack does). It only presses buttons of an
        // open on-screen menu, and gives a one-time hint otherwise.
        if (level.isClientSide) {
            com.vyndra.player.client.ClientGui.screenUse(level, pos, state, hit);
            return ScreenUiHook.menuOpen() ? InteractionResult.sidedSuccess(true) : InteractionResult.PASS;
        }
        return InteractionResult.PASS;
    }

    @Override
    protected void neighborChanged(BlockState state, Level level, BlockPos pos, Block neighborBlock,
                                   BlockPos neighborPos, boolean movedByPiston) {
        if (level.isClientSide) return;
        boolean signal = level.hasNeighborSignal(pos);
        if (signal != state.getValue(POWERED)) {
            level.setBlock(pos, state.setValue(POWERED, signal), 2);
            ScreenGroups.invalidate();
        }
    }

    @Override
    public void setPlacedBy(Level level, BlockPos pos, BlockState state, net.minecraft.world.entity.LivingEntity placer, ItemStack stack) {
        super.setPlacedBy(level, pos, state, placer, stack);
        if (level.isClientSide || !(placer instanceof Player player)) return;
        if (!(level.getBlockEntity(pos) instanceof ScreenBlockEntity be)) return;
        be.setOwner(player.getUUID(), player.getGameProfile().getName());
        // join the screen next to it: same name (and the same switch state) so it merges into one picture
        Direction f = state.getValue(FACING);
        Direction[] around = {ScreenGeometry.right(f), ScreenGeometry.right(f).getOpposite(), ScreenGeometry.up(f), ScreenGeometry.up(f).getOpposite()};
        for (Direction d : around) {
            BlockPos np = pos.relative(d);
            BlockState ns = level.getBlockState(np);
            if (ns.is(this) && ns.getValue(FACING) == f && level.getBlockEntity(np) instanceof ScreenBlockEntity other
                    && player.getUUID().equals(other.owner())) {
                be.setName(other.name());
                if (other.isForcedOff()) be.setForcedOff(true);
                break;
            }
        }
    }

    @Override
    public BlockState playerWillDestroy(Level level, BlockPos pos, BlockState state, Player player) {
        if (level.isClientSide) com.vyndra.player.client.ScreenEffects.broken(level, pos, state);
        return super.playerWillDestroy(level, pos, state, player);
    }

    @Override
    protected void onPlace(BlockState state, Level level, BlockPos pos, BlockState oldState, boolean movedByPiston) {
        super.onPlace(state, level, pos, oldState, movedByPiston);
        ScreenGroups.invalidate();
    }

    @Override
    protected void onRemove(BlockState state, Level level, BlockPos pos, BlockState newState, boolean movedByPiston) {
        super.onRemove(state, level, pos, newState, movedByPiston);
        ScreenGroups.invalidate();
    }

    @Override
    public <T extends BlockEntity> BlockEntityTicker<T> getTicker(Level level, BlockState state, BlockEntityType<T> type) {
        return level.isClientSide ? null
                : createTickerHelper(type, ModRegistry.SCREEN_BE.get(), ScreenBlockEntity::serverTick);
    }

    @Override
    public BlockEntity newBlockEntity(BlockPos pos, BlockState state) {
        return new ScreenBlockEntity(pos, state);
    }
}
