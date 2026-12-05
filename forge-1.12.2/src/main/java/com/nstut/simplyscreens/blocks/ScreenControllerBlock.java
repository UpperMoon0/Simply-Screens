package com.nstut.simplyscreens.blocks;

import com.nstut.simplyscreens.blocks.entities.ScreenControllerBlockEntity;
import com.nstut.simplyscreens.forge.SimplyScreensForge;
import net.minecraft.block.Block;
import net.minecraft.block.SoundType;
import net.minecraft.block.material.Material;
import net.minecraft.block.properties.PropertyDirection;
import net.minecraft.block.state.BlockStateContainer;
import net.minecraft.block.state.IBlockState;
import net.minecraft.entity.EntityLivingBase;
import net.minecraft.entity.player.EntityPlayer;
import net.minecraft.item.ItemStack;
import net.minecraft.tileentity.TileEntity;
import net.minecraft.util.EnumFacing;
import net.minecraft.util.EnumHand;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.World;

/** Native metadata, tile creation and sided interaction; gameplay is generated. */
public final class ScreenControllerBlock extends Block {
    public static final PropertyDirection FACING = PropertyDirection.create("facing", EnumFacing.Plane.HORIZONTAL);
    public ScreenControllerBlock() {
        super(Material.IRON);
        setRegistryName("simply_screens", "screen_controller");
        setTranslationKey("simply_screens.screen_controller");
        setHardness(3.5F); setResistance(10); setSoundType(SoundType.METAL);
        setCreativeTab(com.nstut.simplyscreens.creative_tabs.CreativeTabRegistries.CREATIVE_TAB);
        setDefaultState(blockState.getBaseState().withProperty(FACING, EnumFacing.NORTH));
    }
    @Override protected BlockStateContainer createBlockState() { return new BlockStateContainer(this, FACING); }
    @Override public int getMetaFromState(IBlockState state) { return state.getValue(FACING).getIndex(); }
    @Override public IBlockState getStateFromMeta(int metadata) {
        EnumFacing face = EnumFacing.byIndex(metadata % 6);
        return getDefaultState().withProperty(FACING, face.getAxis().isHorizontal() ? face : EnumFacing.NORTH);
    }
    @Override public boolean hasTileEntity(IBlockState state) { return true; }
    @Override public TileEntity createTileEntity(World world, IBlockState state) { return new ScreenControllerBlockEntity(); }
    @Override public IBlockState getStateForPlacement(World world, BlockPos pos, EnumFacing face, float x, float y, float z, int meta, EntityLivingBase placer, EnumHand hand) {
        return getDefaultState().withProperty(FACING, placer.getHorizontalFacing().getOpposite());
    }
    @Override public void onBlockPlacedBy(World world, BlockPos pos, IBlockState state, EntityLivingBase placer, ItemStack stack) {
        super.onBlockPlacedBy(world, pos, state, placer, stack);
        if (!world.isRemote && world.getTileEntity(pos) instanceof ScreenControllerBlockEntity)
            ((ScreenControllerBlockEntity)world.getTileEntity(pos)).placed(placer instanceof EntityPlayer ? placer.getUniqueID() : null);
    }
    @Override public boolean onBlockActivated(World world, BlockPos pos, IBlockState state, EntityPlayer player, EnumHand hand, EnumFacing face, float x, float y, float z) {
        if (world.isRemote) SimplyScreensForge.proxy.openController(pos);
        return true;
    }
    @Override public void neighborChanged(IBlockState state, World world, BlockPos pos, Block block, BlockPos from) {
        if (!world.isRemote && world.getTileEntity(pos) instanceof ScreenControllerBlockEntity)
            ((ScreenControllerBlockEntity)world.getTileEntity(pos)).observeSignal(world.getRedstonePowerFromNeighbors(pos));
    }
}
