package io.github.resetsai.witherstorm.flex;

import com.mojang.logging.LogUtils;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.Container;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.phys.Vec3;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** Stock repair must wait for a severed arm to be rerooted with real blocks. */
@GameTestHolder("witherstorm")
@PrefixGameTestTemplate(false)
public final class TissueDisconnectRepairTests {
    private static final int CUT = 21;
    private static final BlockPos DISTAL = new BlockPos(23,1,4);
    private static final BlockPos DISTAL_TISSUE = new BlockPos(24,1,4);
    private static final BlockPos ROOTED = new BlockPos(19,1,1);
    private static final BlockPos ROOT_CHEST = new BlockPos(8,1,4);
    private static final BlockPos DISTAL_CHEST = new BlockPos(32,1,4);

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void severedStockRejected(GameTestHelper h) { exercise(h,482,false); }

    @GameTest(template = "joint", timeoutTicks = 500)
    public static void rerootedStockRepaired(GameTestHelper h) { exercise(h,483,true); }

    private static void exercise(GameTestHelper h,int index,boolean reroot) {
        new StormIntakeTests.Test(h,index) {
            final List<BlockPos> gap = new ArrayList<>();
            int age;
            int leftover;

            ChestBlockEntity box(BlockPos local) {
                return (ChestBlockEntity) grid.getBlockEntity(origin.offset(local));
            }

            void inventory() {
                h.assertTrue(box(ROOT_CHEST).countItem(Items.DIAMOND)==3
                        && box(DISTAL_CHEST).countItem(Items.DIAMOND)==5,
                        "Root and detached inventories changed");
                int diamonds = 0;
                for (var cell : rig.projected().cells.occupied()) {
                    if (cell.state().hasBlockEntity()
                            && grid.getBlockEntity(origin.offset(cell.pos())) instanceof Container c)
                        diamonds += c.countItem(Items.DIAMOND);
                }
                h.assertTrue(diamonds==8,"Unexpected extra inventory in logical grid");
                var display = BlockPos.containing(rig.projected().map.project(Vec3.atCenterOf(DISTAL_CHEST)));
                h.assertTrue(world.getBlockEntity(display)==null,"Duplicate inventory in display world");
            }

            void refresh() {
                ledger.read(rig.growth.save(),rig);
                while (ledger.stock().size()>0) {
                    var held = ledger.stock().peekNatural();
                    if (held==null) break;
                    ledger.stock().take(held);
                }
                if (leftover>0) ledger.stock().add(Blocks.CALCITE.defaultBlockState(),leftover);
            }

            void sever() {
                gap.clear();
                for (int y = Workshop.MIN.getY(); y <= Workshop.MAX.getY(); y++)
                    for (int z = Workshop.MIN.getZ(); z <= Workshop.MAX.getZ(); z++) {
                        var local = new BlockPos(CUT,y,z);
                        var at = origin.offset(local);
                        if (grid.isEmptyBlock(at)) continue;
                        gap.add(local);
                        grid.removeBlock(at,false);
                        if (rig.growth.tissue.registered(local)) rig.growth.reserve(rig,local,local);
                    }
                h.assertTrue(gap.size()>=8,"Cut plane missed the load path");
            }

            void placeStone() {
                for (var local : gap)
                    h.assertTrue(grid.setBlockAndUpdate(origin.offset(local),Blocks.STONE.defaultBlockState()),
                            "Cannot reroot "+local.toShortString());
            }

            @Override boolean step(VolumeAccess ctx,int frame) {
                if (frame==0) {
                    refresh();
                    look();
                    h.assertTrue(rig.connectivity().driveable() && ledger.tissue.registered(DISTAL)
                            && ledger.tissue.registered(ROOTED),"Fresh arm is not intact tissue");
                    grid.setBlockAndUpdate(origin.offset(ROOT_CHEST),Blocks.CHEST.defaultBlockState());
                    grid.setBlockAndUpdate(origin.offset(DISTAL_CHEST),Blocks.CHEST.defaultBlockState());
                    box(ROOT_CHEST).setItem(0,new ItemStack(Items.DIAMOND,3));
                    box(DISTAL_CHEST).setItem(0,new ItemStack(Items.DIAMOND,5));
                    return false;
                }
                if (frame==1) {
                    inventory();
                    sever();
                    grid.removeBlock(origin.offset(DISTAL),false);
                    rig.growth.protect(DISTAL);
                    return false;
                }
                if (frame==2) {
                    refresh();
                    inventory();
                    var links = rig.connectivity();
                    h.assertTrue(!links.driveable() && links.rooted(ROOT_CHEST) && !links.rooted(DISTAL_TISSUE)
                            && !links.rooted(DISTAL_CHEST),"Cut did not isolate the distal wound");
                    h.assertTrue(ledger.tissue.damaged(DISTAL) && grid.isEmptyBlock(origin.offset(DISTAL))
                            && ledger.front(rig,DISTAL).reason()==WoundFront.Reason.DISCONNECTED,
                            "Distal wound was not disconnected");
                    var source = distalSource();
                    h.assertTrue(source!=null && !links.rooted(source),"Unrooted neighbour missing");
                    leftover = 1;
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(DISTAL))
                            && ledger.stock().size()==1 && ledger.tissue.damaged(DISTAL),
                            "Disconnected wound consumed leftover");
                    if (!reroot) {
                        LogUtils.getLogger().info(
                                "FLEX_DISCONNECT_REPAIR severed=DISCONNECTED stock=1 wound=empty inventory=3+5");
                        return true;
                    }
                    grid.removeBlock(origin.offset(ROOTED),false);
                    rig.growth.protect(ROOTED);
                    return false;
                }
                if (!reroot) return false;
                switch (age++) {
                    case 0 -> {
                        refresh();
                        inventory();
                        h.assertTrue(ledger.front(rig,ROOTED).reason()==WoundFront.Reason.READY
                                && ledger.front(rig,DISTAL).reason()==WoundFront.Reason.DISCONNECTED,
                                "Rooted wound and distal wound were not split");
                        h.assertTrue(ledger.stock().size()==1,"Leftover disappeared before rooted repair");
                        h.assertTrue(ledger.healFromStock(ctx),"Rooted wound refused leftover");
                        leftover = 0;
                        h.assertTrue(grid.getBlockState(origin.offset(ROOTED)).is(Blocks.CALCITE)
                                && grid.isEmptyBlock(origin.offset(DISTAL)) && ledger.stock().size()==0
                                && ledger.tissue.damaged(DISTAL),
                                "Rooted repair filled the disconnected distal wound");
                        leftover = 1;
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        rig.growth.read(ledger.save(),rig);
                        placeStone();
                    }
                    case 1 -> {
                        refresh();
                        inventory();
                        var links = rig.connectivity();
                        h.assertTrue(links.driveable() && links.rooted(DISTAL_TISSUE) && links.rooted(DISTAL_CHEST),
                                "Stone reroot did not restore the distal half");
                        for (var local : gap)
                            h.assertTrue(grid.getBlockState(origin.offset(local)).is(Blocks.STONE)
                                    && !ledger.tissue.assimilated(local) && ledger.tissue.damaged(local),
                                    "Player stone became tissue "+local.toShortString());
                        h.assertTrue(ledger.front(rig,DISTAL).reason()==WoundFront.Reason.READY,
                                "Rerooted distal wound was not ready");
                        var source = ledger.front(rig,DISTAL).source().orElseThrow();
                        var backing = DISTAL.relative(source);
                        h.assertTrue(backing.getX()>CUT && ledger.tissue.registered(backing)
                                && !ledger.tissue.damaged(backing) && links.rooted(backing),
                                "Repair source was not rerooted tissue");
                        h.assertTrue(ledger.stock().size()==1,"Leftover missing before distal repair");
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(origin.offset(DISTAL)).is(Blocks.CALCITE)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(DISTAL)
                                && !ledger.tissue.damaged(DISTAL),"Rerooted wound did not take leftover");
                        leftover = 0;
                        rig.growth.read(ledger.save(),rig);
                    }
                    case 2 -> {
                        inventory();
                        h.assertTrue(rig.projected().cells.getBlockState(DISTAL).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(DISTAL).is(ShellBlocks.STORM.get())
                                && rig.growth.tissue.assimilated(DISTAL) && rig.growth.stock().size()==0,
                                "Repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_DISCONNECT_REPAIR rerooted=READY stock=consumed wound=filled assimilated=1 inventory=3+5 shell=storm_block");
                        return true;
                    }
                    default -> h.fail("Unexpected reroot step");
                }
                return false;
            }

            BlockPos distalSource() {
                for (var face : Direction.values()) {
                    var p = DISTAL.relative(face);
                    if (ledger.tissue.registered(p) && !ledger.tissue.damaged(p)
                            && Connectivity.structural(rig.projected().cells,p,rig.projected().cells.getBlockState(p)))
                        return p;
                }
                return null;
            }
        }.run(465);
    }
}
