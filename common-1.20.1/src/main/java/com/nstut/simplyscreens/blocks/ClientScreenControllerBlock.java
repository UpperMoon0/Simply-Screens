package com.nstut.simplyscreens.blocks;

import com.nstut.simplyscreens.client.screens.ScreenControllerScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;

public final class ClientScreenControllerBlock extends ScreenControllerBlock {

    @Override public InteractionResult use(BlockState state, Level level, BlockPos pos, Player player, net.minecraft.world.InteractionHand hand, BlockHitResult hit) {
        if (level.isClientSide) Minecraft.getInstance().setScreen(new ScreenControllerScreen(pos));
        return InteractionResult.SUCCESS;
    }
}
