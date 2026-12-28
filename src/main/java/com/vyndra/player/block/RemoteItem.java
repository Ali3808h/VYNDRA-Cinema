package com.vyndra.player.block;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;

/** Point at a screen from far away (a red dot shows where) and right-click to press its menu buttons. */
public class RemoteItem extends Item {
    public RemoteItem(Properties properties) {
        super(properties);
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if (level.isClientSide) {
            com.vyndra.player.client.ClientGui.remoteUse(level);
        }
        return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
    }
}
