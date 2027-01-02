package com.vyndra.player.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.energy.IEnergyStorage;

import java.util.UUID;

/** One screen panel: owner, screen name and the remote on/off switch. Group/rectangle info is in {@link ScreenGroups}. */
public class ScreenBlockEntity extends BlockEntity {
    private UUID owner;
    private String ownerName = "";
    private String name = "";
    private boolean forcedOff;

    /** Forge Energy from other mods: a small buffer that the panel empties while it is lit. */
    public static final int USE_PER_TICK = 10;
    private static final int CAPACITY = 1000, MAX_INPUT = 200;
    private int energy;
    /** True while the panel runs on that energy (synced to clients). */
    private boolean fed;

    private final IEnergyStorage input = new IEnergyStorage() {
        @Override
        public int receiveEnergy(int amount, boolean simulate) {
            if (forcedOff) return 0; // switched off: takes nothing, so nothing is wasted
            int taken = Math.max(0, Math.min(amount, Math.min(MAX_INPUT, CAPACITY - energy)));
            if (!simulate) energy += taken;
            return taken;
        }

        @Override
        public int extractEnergy(int amount, boolean simulate) { return 0; }

        @Override
        public int getEnergyStored() { return energy; }

        @Override
        public int getMaxEnergyStored() { return CAPACITY; }

        @Override
        public boolean canExtract() { return false; }

        @Override
        public boolean canReceive() { return !forcedOff; }
    };

    public IEnergyStorage energyInput() { return input; }

    public boolean isFed() { return fed; }

    /** Server, every tick. Cables and generators push by themselves; a battery touching the panel is drawn from. */
    public static void serverTick(Level level, BlockPos pos, BlockState state, ScreenBlockEntity be) {
        if (!be.forcedOff && be.energy < CAPACITY / 2 && (level.getGameTime() + pos.asLong()) % 5 == 0) be.pullFromNeighbours(level, pos);
        boolean now = !be.forcedOff && be.energy >= USE_PER_TICK;
        if (now) be.energy -= USE_PER_TICK;
        if (now != be.fed) {
            be.fed = now;
            be.sync();
        }
    }

    private void pullFromNeighbours(Level level, BlockPos pos) {
        for (Direction side : Direction.values()) {
            BlockPos next = pos.relative(side);
            if (!level.isLoaded(next) || level.getBlockState(next).is(ModRegistry.SCREEN.get())) continue;
            IEnergyStorage other = level.getCapability(Capabilities.EnergyStorage.BLOCK, next, side.getOpposite());
            if (other == null || !other.canExtract()) continue;
            int got = other.extractEnergy(Math.min(MAX_INPUT, CAPACITY - energy), false);
            energy += Math.max(0, got);
            if (energy >= CAPACITY) return;
        }
    }

    public ScreenBlockEntity(BlockPos pos, BlockState state) {
        super(ModRegistry.SCREEN_BE.get(), pos, state);
    }

    public UUID owner() { return owner; }

    public String ownerName() { return ownerName; }

    public String name() { return name; }

    /** True when the remote switched this screen off (redstone power alone does not turn it on then). */
    public boolean isForcedOff() { return forcedOff; }

    public String title() {
        String n = name.isEmpty() ? "Screen" : name;
        return ownerName.isEmpty() ? n : n + " - " + ownerName;
    }

    public void setOwner(UUID id, String playerName) {
        owner = id;
        ownerName = playerName == null ? "" : playerName;
        sync();
    }

    public void setName(String value) {
        name = value == null ? "" : value;
        sync();
    }

    public void setForcedOff(boolean value) {
        forcedOff = value;
        sync();
    }

    private void sync() {
        setChanged();
        if (level != null) level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), 3);
        ScreenGroups.invalidate();
    }

    @Override
    protected void saveAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.saveAdditional(tag, registries);
        if (owner != null) tag.putUUID("Owner", owner);
        tag.putString("OwnerName", ownerName);
        tag.putString("Name", name);
        tag.putBoolean("Off", forcedOff);
        tag.putBoolean("Fed", fed);
        tag.putInt("Energy", energy);
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        ownerName = tag.getString("OwnerName");
        name = tag.getString("Name");
        forcedOff = tag.getBoolean("Off");
        fed = tag.getBoolean("Fed");
        energy = tag.getInt("Energy");
        ScreenGroups.invalidate();
    }

    @Override
    public CompoundTag getUpdateTag(HolderLookup.Provider registries) {
        return saveWithoutMetadata(registries);
    }

    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }

    public Direction facing() {
        return getBlockState().hasProperty(ScreenBlock.FACING) ? getBlockState().getValue(ScreenBlock.FACING) : net.minecraft.core.Direction.NORTH;
    }

    /** Remember loaded panels on the client (no @Override on purpose: harmless if the method does not exist). */
    public void onLoad() {
        super.onLoad();
        if (level != null && level.isClientSide) ScreenRegistry.add(worldPosition);
    }

    @Override
    public void setRemoved() {
        super.setRemoved();
        if (level != null && level.isClientSide) ScreenRegistry.remove(worldPosition);
    }

    private boolean lastPowered = false;

    /** Client render thread: true when the effective power state of this panel changed since the last call. */
    public boolean powerChanged() {
        if (!getBlockState().hasProperty(ScreenBlock.POWERED)) return false;
        boolean now = (ScreenBlock.isOn(getBlockState()) || fed) && !forcedOff;
        if (now != lastPowered) {
            lastPowered = now;
            return true;
        }
        return false;
    }

    /** Not annotated on purpose: a bigger box while the on-screen menu is open, so it never gets culled by its first block. */
    public net.minecraft.world.phys.AABB getRenderBoundingBox() {
        net.minecraft.world.phys.AABB box = new net.minecraft.world.phys.AABB(getBlockPos());
        return com.vyndra.player.block.ScreenUiHook.menuOpen() ? box.inflate(48) : box;
    }
}
