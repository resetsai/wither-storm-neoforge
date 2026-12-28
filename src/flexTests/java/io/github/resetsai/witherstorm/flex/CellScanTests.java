package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class CellScanTests {
    // All three axes cross section boundaries. The arm spans four negative chunk columns.
    private static final BlockPos ORIGIN = new BlockPos(-2052,176,-1);
    private static final int SILENT = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    private static CellGrid checked(GameTestHelper h, ServerLevel grid, CellGrid last, boolean changed) {
        var next = CellGrid.capture(grid,ORIGIN,last,true);
        h.assertTrue((next != last) == changed && next.current(grid,ORIGIN), "Wrong snapshot or stale world data");
        h.assertTrue(CellGrid.capture(grid,ORIGIN,next,true) == next,"Unchanged grid was rebuilt");
        return next;
    }

    private static void boundaries(GameTestHelper h, ServerLevel grid, CellGrid empty) {
        var prior = empty;
        int n = 0;
        for (int x : new int[]{-1,3,4,19,20,35,36,47}) {
            var local = new BlockPos(x,n==0 ? -2 : x==47 ? 8 : n%2-1,x==47 ? 5 : n%2);
            var pos = ORIGIN.offset(local);
            var chunk = grid.getChunkAt(pos);
            var section = chunk.getSection(chunk.getSectionIndex(pos.getY()));
            int sx = pos.getX() & 15, sy = pos.getY() & 15, sz = pos.getZ() & 15;
            var old = section.getBlockState(sx,sy,sz);
            h.assertTrue(old.isAir(),"Occupied section fixture");
            try {
                // A section mutation without a block event or dirty-chunk notification.
                var rock = Blocks.COBBLESTONE.defaultBlockState();
                section.setBlockState(sx,sy,sz,rock);
                var added = checked(h,grid,prior,true);
                h.assertTrue(added.getBlockState(local) == rock && prior.getBlockState(local).isAir()
                        && !prior.current(grid,ORIGIN),"Missed cross-section addition " + local);
                section.setBlockState(sx,sy,sz,old);
                prior = checked(h,grid,added,true);
                h.assertTrue(prior.getBlockState(local).isAir() && added.getBlockState(local) == rock,
                        "Lost previous state at " + local);
                if (n == 0) {
                    // A palette can contain CAVE_AIR while the empty section reads as AIR.
                    section.setBlockState(sx,sy,sz,Blocks.CAVE_AIR.defaultBlockState());
                    var air = checked(h,grid,null,true);
                    h.assertTrue(air.getBlockState(local) == grid.getBlockState(pos),"Wrong empty-section state");
                }
            } finally {
                section.setBlockState(sx,sy,sz,old);
            }
            n++;
        }
    }

    @GameTest(template = "grid")
    public static void liveAuthority(GameTestHelper h) {
        var server = h.getLevel().getServer();
        h.assertTrue(server instanceof GameTestServer,"GameTestServer only");
        var grid = server.getLevel(Level.END);
        var empty = checked(h,grid,null,true);
        boundaries(h,grid,empty);
        var room = CellGrid.capture(grid,ORIGIN,null,false);
        h.assertTrue(room.current(grid,ORIGIN) && CellGrid.capture(grid,ORIGIN,room,false)==room,
                "Invalid small volume");
        var low = new BlockPos(ORIGIN.getX(),grid.getMinBuildHeight(),ORIGIN.getZ());
        h.assertTrue(CellGrid.capture(grid,low,null,false).current(grid,low),"Lost build-height semantics");

        var lamp = ORIGIN.offset(4,0,1);
        var chest = ORIGIN.offset(20,0,1);
        var piston = ORIGIN.offset(36,0,1);
        for (var pos : new BlockPos[]{lamp,chest,piston})
            h.assertTrue(grid.isEmptyBlock(pos) && grid.getBlockEntity(pos)==null,"Occupied lab fixture");
        try {
            var dark = Blocks.REDSTONE_LAMP.defaultBlockState();
            grid.setBlock(lamp,dark,SILENT);
            var a = checked(h,grid,empty,true);
            grid.setBlock(lamp,dark.setValue(RedstoneLampBlock.LIT,true),SILENT);
            var b = checked(h,grid,a,true);
            h.assertTrue(!a.current(grid,ORIGIN) && b.getBlockState(lamp.subtract(ORIGIN)).getValue(RedstoneLampBlock.LIT),
                    "Missed a property-only edit");

            grid.setBlock(chest,Blocks.CHEST.defaultBlockState(),SILENT);
            var c = checked(h,grid,b,true);
            var box = (ChestBlockEntity)grid.getBlockEntity(chest);
            box.setItem(0,new ItemStack(Items.GOLD_INGOT,3));
            checked(h,grid,c,false);
            h.assertTrue(grid.getBlockEntity(chest)==box && box.countItem(Items.GOLD_INGOT)==3
                    && c.getBlockEntity(chest.subtract(ORIGIN))==null,"Copied or lost inventory");

            var state = Blocks.MOVING_PISTON.defaultBlockState().setValue(PistonBaseBlock.FACING,Direction.EAST);
            grid.setBlock(piston,state,SILENT);
            var part = new PistonSample(piston,Blocks.STONE.defaultBlockState(),Direction.EAST,true,false,0)
                    .shapeReader(state);
            grid.setBlockEntity(part);
            var start = checked(h,grid,c,true);
            var halfway = new PistonSample(piston,Blocks.STONE.defaultBlockState(),Direction.EAST,true,false,.5f)
                    .shapeReader(state);
            part.loadCustomOnly(halfway.saveWithoutMetadata(grid.registryAccess()),grid.registryAccess());
            var moved = checked(h,grid,start,true);
            h.assertTrue(start.motion.size()==1 && start.motion.getFirst().progress()==0 && moved.motion.size()==1
                    && moved.motion.getFirst().progress()==.5f && !start.current(grid,ORIGIN),"Lost piston progress");
            grid.removeBlockEntity(piston);
            h.assertTrue(checked(h,grid,moved,true).motion.isEmpty(),"Retained deleted piston entity");
            LogUtils.getLogger().info("SCAN_AUTH negativeXZ=ok directSection=8 property=ok inventory=live piston=0/.5/removed");
        } finally {
            if (grid.getBlockEntity(chest) instanceof ChestBlockEntity box) box.clearContent();
            grid.removeBlockEntity(piston);
            grid.removeBlock(piston,false);
            grid.removeBlock(chest,false);
            grid.removeBlock(lamp,false);
        }
        h.succeed();
    }
}
