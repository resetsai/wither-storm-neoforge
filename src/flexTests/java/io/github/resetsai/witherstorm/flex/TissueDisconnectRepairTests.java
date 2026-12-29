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
    // Farther from the operator than DISTAL, so a wrongly READY distal wound would be chosen first.
    private static final BlockPos ROOTED = new BlockPos(12,1,4);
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

            ChestBlockEntity box(BlockPos local) {
                return (ChestBlockEntity) grid.getBlockEntity(origin.offset(local));
            }

            void inventory() {
                int root = box(ROOT_CHEST).countItem(Items.DIAMOND);
                int distal = box(DISTAL_CHEST).countItem(Items.DIAMOND);
                h.assertTrue(root==3,"Root chest inventory changed: "+root);
                h.assertTrue(distal==5,"Detached chest inventory changed: "+distal);
                int diamonds = 0;
                for (var cell : rig.projected().cells.occupied()) {
                    if (cell.state().hasBlockEntity()
                            && grid.getBlockEntity(origin.offset(cell.pos())) instanceof Container c)
                        diamonds += c.countItem(Items.DIAMOND);
                }
                h.assertTrue(diamonds==8,"Unexpected extra inventory in logical grid: "+diamonds);
                var rootDisplay = BlockPos.containing(rig.projected().map.project(Vec3.atCenterOf(ROOT_CHEST)));
                h.assertTrue(world.getBlockEntity(rootDisplay)==null,"Duplicate root inventory in display world");
                var distalDisplay = BlockPos.containing(rig.projected().map.project(Vec3.atCenterOf(DISTAL_CHEST)));
                h.assertTrue(world.getBlockEntity(distalDisplay)==null,"Duplicate distal inventory in display world");
            }

            void refresh() {
                ledger.read(rig.growth.save(),rig);
            }

            void persist() {
                rig.growth.read(ledger.save(),rig);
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
                    ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                    persist();
                    refresh();
                    h.assertTrue(ledger.stock().size()==1,
                            "Leftover did not survive ledger roundtrip: "+ledger.stock().size());
                    h.assertTrue(!ledger.healFromStock(ctx) && grid.isEmptyBlock(origin.offset(DISTAL))
                            && ledger.stock().size()==1 && ledger.tissue.damaged(DISTAL),
                            "Disconnected wound consumed leftover");
                    persist();
                    refresh();
                    h.assertTrue(ledger.stock().size()==1,
                            "Rejected leftover did not survive ledger roundtrip: "+ledger.stock().size());
                    inventory();
                    if (!reroot) {
                        LogUtils.getLogger().info(
                                "FLEX_DISCONNECT_REPAIR severed={} stock={} wound={} inventory={}+{}",
                                ledger.front(rig,DISTAL).reason(),ledger.stock().size(),
                                grid.isEmptyBlock(origin.offset(DISTAL))?"empty":"filled",
                                box(ROOT_CHEST).countItem(Items.DIAMOND),
                                box(DISTAL_CHEST).countItem(Items.DIAMOND));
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
                        h.assertTrue(ledger.front(rig,ROOTED).reason()==WoundFront.Reason.READY,
                                "Rooted wound was not ready: "+ledger.front(rig,ROOTED).reason());
                        h.assertTrue(ledger.front(rig,DISTAL).reason()==WoundFront.Reason.DISCONNECTED,
                                "Distal wound was not disconnected: "+ledger.front(rig,DISTAL).reason());
                        h.assertTrue(ledger.stock().size()==1,
                                "Leftover disappeared before rooted repair: "+ledger.stock().size());
                        h.assertTrue(ctx.center(DISTAL).distanceToSqr(player.getEyePosition())
                                        < ctx.center(ROOTED).distanceToSqr(player.getEyePosition()),
                                "Rooted wound is closer to the operator than the distal wound");
                        h.assertTrue(ledger.healFromStock(ctx),"Rooted wound refused leftover");
                        h.assertTrue(grid.getBlockState(origin.offset(ROOTED)).is(Blocks.CALCITE),
                                "Rooted wound was not filled");
                        h.assertTrue(grid.isEmptyBlock(origin.offset(DISTAL)),
                                "Rooted repair filled the disconnected distal wound");
                        h.assertTrue(ledger.stock().size()==0,
                                "Rooted repair did not consume leftover: "+ledger.stock().size());
                        h.assertTrue(ledger.tissue.damaged(DISTAL),"Distal wound lost damage after rooted repair");
                        ledger.stock().add(Blocks.CALCITE.defaultBlockState(),1);
                        persist();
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
                                "Rerooted distal wound was not ready: "+ledger.front(rig,DISTAL).reason());
                        var source = ledger.front(rig,DISTAL).source().orElseThrow();
                        var backing = DISTAL.relative(source);
                        h.assertTrue(ledger.tissue.registered(backing) && !ledger.tissue.damaged(backing)
                                        && links.rooted(backing),
                                "Repair source was not rerooted tissue");
                        h.assertTrue(ledger.stock().size()==1,
                                "Leftover missing before distal repair: "+ledger.stock().size());
                        h.assertTrue(ledger.healFromStock(ctx) && grid.getBlockState(origin.offset(DISTAL)).is(Blocks.CALCITE)
                                && ledger.stock().size()==0 && ledger.tissue.assimilated(DISTAL)
                                && !ledger.tissue.damaged(DISTAL),"Rerooted wound did not take leftover");
                        persist();
                    }
                    case 2 -> {
                        refresh();
                        inventory();
                        h.assertTrue(rig.projected().cells.getBlockState(DISTAL).is(Blocks.CALCITE)
                                && rig.projected().cells.surface().getBlockState(DISTAL).is(ShellBlocks.STORM.get())
                                && rig.growth.tissue.assimilated(DISTAL) && rig.growth.stock().size()==0,
                                "Repair missing after refresh");
                        LogUtils.getLogger().info(
                                "FLEX_DISCONNECT_REPAIR rerooted={} stock={} wound={} assimilated={} inventory={}+{} shell={}",
                                ledger.front(rig,DISTAL).reason(),ledger.stock().size(),
                                grid.getBlockState(origin.offset(DISTAL)).is(Blocks.CALCITE)?"filled":"empty",
                                ledger.tissue.assimilated(DISTAL)?1:0,
                                box(ROOT_CHEST).countItem(Items.DIAMOND),
                                box(DISTAL_CHEST).countItem(Items.DIAMOND),
                                rig.projected().cells.surface().getBlockState(DISTAL).getBlock());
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
