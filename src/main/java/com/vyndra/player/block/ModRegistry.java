package com.vyndra.player.block;

import com.vyndra.player.VyndraPlayer;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.minecraft.world.level.material.MapColor;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredItem;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

public final class ModRegistry {
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(VyndraPlayer.MOD_ID);
    public static final DeferredRegister.Items ITEMS = DeferredRegister.createItems(VyndraPlayer.MOD_ID);
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(Registries.BLOCK_ENTITY_TYPE, VyndraPlayer.MOD_ID);

    public static final DeferredBlock<ScreenBlock> SCREEN = BLOCKS.registerBlock(
            "screen",
            ScreenBlock::new,
            BlockBehaviour.Properties.of()
                    .mapColor(MapColor.COLOR_BLACK)
                    .strength(1.5F, 6.0F)
                    .sound(SoundType.METAL)
                    .noOcclusion());

    public static final DeferredItem<BlockItem> SCREEN_ITEM =
            ITEMS.register("screen", () -> new BlockItem(SCREEN.get(), new Item.Properties()));

    public static final DeferredItem<RemoteItem> REMOTE =
            ITEMS.register("remote", () -> new RemoteItem(new Item.Properties().stacksTo(1)));

    public static final Supplier<BlockEntityType<ScreenBlockEntity>> SCREEN_BE =
            BLOCK_ENTITIES.register("screen",
                    () -> BlockEntityType.Builder.of(ScreenBlockEntity::new, SCREEN.get()).build(null));

    private ModRegistry() {}

    public static void register(IEventBus bus) {
        BLOCKS.register(bus);
        ITEMS.register(bus);
        BLOCK_ENTITIES.register(bus);
        bus.addListener(ModRegistry::capabilities);
    }

    /** Lets cables, generators and batteries of any energy mod connect to a screen panel. */
    private static void capabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(Capabilities.EnergyStorage.BLOCK, SCREEN_BE.get(), (be, side) -> be.energyInput());
    }
}
