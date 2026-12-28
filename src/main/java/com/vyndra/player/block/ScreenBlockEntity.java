package com.vyndra.player.block;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import java.util.UUID;

/** One screen panel: owner, screen name and the remote on/off switch. Group/rectangle info is in {@link ScreenGroups}. */
public class ScreenBlockEntity extends BlockEntity {
    private UUID owner;
    private String ownerName = "";
    private String name = "";
    private boolean forcedOff;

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
    }

    @Override
    protected void loadAdditional(CompoundTag tag, HolderLookup.Provider registries) {
        super.loadAdditional(tag, registries);
        owner = tag.hasUUID("Owner") ? tag.getUUID("Owner") : null;
        ownerName = tag.getString("OwnerName");
        name = tag.getString("Name");
        forcedOff = tag.getBoolean("Off");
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
        boolean now = ScreenBlock.isOn(getBlockState()) && !forcedOff;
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
